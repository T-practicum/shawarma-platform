# Запускаем основные тесты тут: Java, общая схема БД, health и отказ/восстановление.

import argparse
import json
import signal
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener

from prepare_stand import temporary_compose
from migrations import check_migration_checksums


ROOT = Path(__file__).resolve().parents[2]

# --- ГРУППА 1. JAVA-ТЕСТЫ: МОДУЛЬНЫЕ И ИНТЕГРАЦИОННЫЕ --- 
# Gradle запускает существующие JUnit-тесты; Testcontainers поднимает PostgreSQL,
# а Liquibase применяет общий changelog перед проверками работы с данными.
def check_java_tests():
    print("Running Java tests, Testcontainers and Liquibase...", flush=True)
    subprocess.run(["./gradlew", "--no-daemon", "check"], cwd=ROOT, check=True, timeout=600)


# --- ГРУППА 2. БАЗА ДАННЫХ: ОБЩАЯ СХЕМА И МИГРАЦИИ С НУЛЯ ---
def database_tables(compose):
    output = compose("exec", "-T", "db", "psql", "-U", "ci", "-d", "ci", "-At", "-v", "ON_ERROR_STOP=1",
                     "-c", "SELECT tablename FROM pg_tables WHERE schemaname = 'public'")
    return set(output.splitlines())


def check_empty_database(compose):
    # До запуска приложения таблиц быть не должно: иначе миграции проверяются на старой БД.
    if database_tables(compose):
        raise RuntimeError("The test database must be empty before the application starts")


def check_schema(compose):
    # Проверяем таблицы обоих контуров: JPA validate видит только описанные Java-сущности.
    expected = {"places", "users", "employees", "menu_items", "modifiers", "carts", "cart_items",
                "orders", "order_items", "payments", "reviews", "favorites",
                "databasechangelog", "databasechangeloglock"}
    missing = expected - database_tables(compose)
    if missing:
        raise RuntimeError(f"Common schema is incomplete: {sorted(missing)}")
    # В runtime не включаем dev-контекст: демонстрационные данные сюда попасть не должны.
    count = compose("exec", "-T", "db", "psql", "-U", "ci", "-d", "ci", "-At", "-v", "ON_ERROR_STOP=1",
                    "-c", "SELECT count(*) FROM databasechangelog WHERE contexts LIKE '%dev%'")
    if count != "0":
        raise RuntimeError("Dev fixtures were applied without an explicit dev context")
    print("PASS: the common schema was created from scratch without dev fixtures.", flush=True)


# --- ГРУППА 3. HEALTH И ОТКАЗОУСТОЙЧИВОСТЬ ---
def wait_health(base, probe, expected_code, timeout=90, required_successes=1, request_timeout=4):
    deadline = time.monotonic() + timeout
    successes = 0
    last = "no response"
    expected_status = "UP" if expected_code == 200 else "DOWN"
    # Локальный HTTP идёт напрямую: системный прокси не должен менять результат теста.
    opener = build_opener(ProxyHandler({}))
    while time.monotonic() < deadline:
        try:
            started = time.monotonic()
            request = Request(f"{base}/actuator/health/{probe}")
            try:
                response = opener.open(request, timeout=min(request_timeout, deadline - time.monotonic()))
            except HTTPError as error:
                # 503 — ожидаемый HTTP-ответ при отказе БД, читаем и его JSON.
                response = error
            with response:
                code = response.code
                status = json.load(response).get("status")
            last = f"HTTP {code}, status={status}"
            successes = successes + 1 if (code, status) == (expected_code, expected_status) else 0
            if successes >= required_successes:
                elapsed = time.monotonic() - started
                print(f"PASS: {probe} {last} ({successes} consecutive, last response {elapsed:.2f}s)", flush=True)
                return
        except (URLError, OSError, ValueError) as error:
            # Обрыв сети сбрасывает серию успехов; повторы ограничены общим таймаутом.
            successes = 0
            last = str(error)
        time.sleep(min(1, max(0, deadline - time.monotonic())))
    raise RuntimeError(f"{probe}: expected HTTP {expected_code}/{expected_status}; last: {last}")


# Сценарий 1: при работающей БД liveness и readiness возвращают 200/UP.
def check_health(base):
    wait_health(base, "liveness", 200)
    wait_health(base, "readiness", 200)


def process_state(container_id):
    result = subprocess.run(["docker", "inspect", "--format", "{{json .}}", container_id],
                            check=True, capture_output=True, text=True, timeout=15)
    container = json.loads(result.stdout)
    if not container["State"]["Running"]:
        raise RuntimeError("Java container is not running")
    # StartedAt обнаружит повторный старт, даже если счётчик Docker не увеличится.
    return container["State"]["StartedAt"], container["RestartCount"]


# Сценарий 2: отказ и возврат БД меняют readiness, Java остаётся живой без перезапуска.
def check_database_recovery(compose, base, app_id):
    before = process_state(app_id)
    print("Stopping only the test database...", flush=True)
    compose("stop", "-t", "10", "db")
    wait_health(base, "liveness", 200)
    # Пул ждёт соединение 2 секунды; 4 секунды на HTTP оставляют запас на обработку.
    # Проверяем именно ответ 503, а не разрыв запроса по клиентскому таймауту.
    wait_health(base, "readiness", 503, timeout=20)
    wait_health(base, "liveness", 200)
    print("Restoring the test database...", flush=True)
    compose("start", "db")
    # Несколько успехов подряд отсекают краткое случайное восстановление.
    wait_health(base, "readiness", 200, required_successes=3)
    wait_health(base, "liveness", 200)
    if process_state(app_id) != before:
        raise RuntimeError("Java exited or restarted during database failure/recovery")


# --- ПОРЯДОК ЗАПУСКА ГРУПП И ОБРАБОТКА ОШИБОК ---
def check(runtime_only=False, migration_base=None, app_image=None):
    # Локальная make ci выполняет всё; workflow проверяет историю и Java отдельными шагами.
    if not runtime_only:
        subprocess.run([sys.executable, "-m", "unittest", "discover", "-s", "infra/ci", "-p", "test_*.py"],
                       cwd=ROOT, check=True, timeout=60)
        check_migration_checksums(migration_base)
        check_java_tests()

    # При выходе из with стенд удаляется, даже если одна из проверок упала.
    with temporary_compose(app_image=app_image) as compose:
        if app_image:
            print(f"Using pre-built runtime image: {app_image}", flush=True)
        else:
            print("Building the runtime image...", flush=True)
            compose("build", "app", timeout=600, show=True)
        print("Starting a fresh database...", flush=True)
        compose("up", "-d", "--wait", "--wait-timeout", "120", "db", timeout=150)
        check_empty_database(compose)
        print("Starting the application...", flush=True)
        compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180", "app", timeout=210)
        base = "http://" + compose("port", "app", "8080")
        app_id = compose("ps", "-q", "app")

        check_health(base)
        check_schema(compose)
        check_database_recovery(compose, base, app_id)
    print("PASS: runtime schema and database failure/recovery; Java was not restarted.", flush=True)


def interrupted(signum, frame):
    # ОС вызывает эту функцию при получении SIGTERM. Исключение прерывает проверку
    # и позволяет пройти через finally с очисткой. SIGKILL обработать таким способом нельзя.
    raise KeyboardInterrupt


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Java tests and isolated runtime checks")
    parser.add_argument("--runtime-only", action="store_true", help="Java tests already ran on the CI runner")
    parser.add_argument("--migration-base", help="Local Git baseline for migration file checksums")
    parser.add_argument("--app-image", help="Use an already built Docker image for app instead of compose build")
    args = parser.parse_args()
    # Регистрируем обработчик на будущее, а не отправляем сигнал.
    # interrupted без скобок: передаём функцию, чтобы Python вызвал её при SIGTERM.
    signal.signal(signal.SIGTERM, interrupted)
    try:
        check(runtime_only=args.runtime_only, migration_base=args.migration_base, app_image=args.app_image)
    except KeyboardInterrupt:
        # Прерывание — тоже неуспешный запуск; CI не должен показать зелёную проверку.
        raise SystemExit(130)
    except Exception as error:
        print(f"FAIL: {error}", flush=True)
        raise SystemExit(1)
