"""Подготовка локального окружения и запуск процессов разработки."""

import argparse
import base64
import json
import os
import re
import secrets
import signal
import socket
import subprocess
import tempfile
import time
from contextlib import contextmanager
from pathlib import Path
from urllib.error import URLError
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[2]
DOTENV = ROOT / ".env"
FRONTENDS = {"admin": ("Админка", 5173), "client": ("Клиентский сайт", 5174)}
COMPOSE = [
    "docker", "compose", "--env-file", str(DOTENV),
    "-f", str(ROOT / "compose.server.yaml"), "-f", str(ROOT / "compose.local.yaml"),
]
COMPOSE_ENV = {**os.environ, "SITE_DOMAIN": "127.0.0.1", "ACME_EMAIL": "local@example.invalid"}
READINESS = "/actuator/health/readiness"


def init_env():
    source = DOTENV if DOTENV.exists() else ROOT / ".env.example"
    original = source.read_text(encoding="utf-8")
    content = original

    # Заполняем пустые и отсутствующие секреты, сохраняя остальные настройки и комментарии.
    for key, value in {
        "DB_PASSWORD": secrets.token_hex(32),
        "JWT_SECRET": base64.b64encode(secrets.token_bytes(32)).decode("ascii"),
    }.items():
        assignment = rf"^([ \t]*(?:export[ \t]+)?{key}[ \t]*=)"
        if re.search(assignment, content, re.MULTILINE):
            content = re.sub(
                rf"{assignment}(?:[ \t]*(?:\"\"|''))?(?P<comment>[ \t]+#[^\n]*)?[ \t]*$",
                lambda match: match[1] + value + (match["comment"] or ""),
                content, flags=re.MULTILINE,
            )
        else:
            content = content.rstrip("\n") + f"\n{key}={value}\n"

    if source != DOTENV or content != original:
        # Временный файл имеет права 0600. Заменяем .env только после полной записи.
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=ROOT, delete=False) as file:
            temporary = Path(file.name)
            try:
                file.write(content)
                file.close()
                temporary.replace(DOTENV)
            finally:
                temporary.unlink(missing_ok=True)
        print("Окружение: .env готов, пустые локальные секреты заполнены.")
    else:
        print("Окружение: используется существующий .env.")


def compose(*args, capture_output=False):
    if not DOTENV.is_file():
        raise RuntimeError("Запусти make init, чтобы подготовить .env.")
    return subprocess.run(COMPOSE + list(args), env=COMPOSE_ENV, cwd=ROOT, check=True,
                          text=True, stdout=subprocess.PIPE if capture_output else None).stdout


@contextmanager
def processes():
    children = []
    try:
        yield children
    finally:
        # Gradle и npm запускают дочерние процессы. Останавливаем всю группу каждого запуска.
        for sig, timeout in ((signal.SIGTERM, 5), (signal.SIGKILL, 2)):
            for child in children:
                try:
                    os.killpg(child.pid, sig)
                except ProcessLookupError:
                    pass
            for child in children:
                try:
                    child.wait(timeout=timeout)
                except subprocess.TimeoutExpired:
                    pass


def start_backend(children):
    # Compose читает .env по тем же правилам, что и при контейнерном запуске.
    config = json.loads(compose("config", "--format", "json", "app", "db", capture_output=True))
    app = config["services"]["app"]
    db = config["services"]["db"]
    app_port = app["ports"][0]["published"]
    db_port = db["ports"][0]["published"]
    with socket.socket() as probe:
        if probe.connect_ex(("127.0.0.1", int(app_port))) == 0:
            raise RuntimeError(f"Порт {app_port} занят. Если запущен make up, сначала выполни make down.")

    compose("up", "-d", "--wait", "--wait-timeout", "180", "db")
    env = {**os.environ, **app["environment"], "DB_HOST": "127.0.0.1", "DB_PORT": db_port,
           "SERVER_ADDRESS": "127.0.0.1", "SERVER_PORT": app_port}
    url = f"http://127.0.0.1:{app_port}"
    profile = env["SPRING_PROFILES_ACTIVE"] or "default"
    print(f"Бэкенд: {url}. Spring: {profile}. Данные: PostgreSQL {env['DB_NAME']} в Docker.", flush=True)
    child = subprocess.Popen(["./gradlew", "--no-daemon", "bootRun"], cwd=ROOT,
                             env=env, start_new_session=True)
    children.append(child)
    return child, url


def wait_for_backend(child, url):
    # Vite запускается после readiness, которая проверяет и Spring, и соединение с БД.
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        if child.poll() is not None:
            raise RuntimeError(f"Бэкенд завершился до готовности (код {child.returncode}).")
        try:
            with urlopen(url + READINESS, timeout=2) as response:
                if response.status == 200 and json.load(response).get("status") == "UP":
                    return
        except (URLError, TimeoutError, ValueError):
            pass
        time.sleep(1)
    raise RuntimeError(f"Бэкенд не прошёл проверку {url}{READINESS} за 180 секунд.")


def start_frontends(children, apps, backend_url=None):
    for app in apps:
        label, port = FRONTENDS[app]
        env = {**os.environ, "VITE_API_BASE_URL": "/api/v1"}
        if backend_url:
            env.update(API_PROXY_TARGET=backend_url, BACKEND_PROXY_TARGET=backend_url, VITE_ENABLE_MOCKS="false")
            script, source = "dev", f"режим разработки, данные из API {backend_url} через Vite proxy"
        else:
            env["VITE_ENABLE_MOCKS"] = "true"
            script, source = "dev:demo", "режим demo, данные из локальных моков MSW"
        print(f"{label}: http://127.0.0.1:{port}. {source}.", flush=True)
        children.append(subprocess.Popen(
            ["npm", "run", script, "--", "--port", str(port), "--strictPort"],
            cwd=ROOT / "frontend" / app, env=env, start_new_session=True,
        ))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("init", "backend", "up", "frontend", "dev", "down", "logs", "status"))
    command = parser.parse_args().command
    if command == "init":
        init_env()
    elif command == "up":
        compose("up", "-d", "--build", "--wait", "--wait-timeout", "180")
        print("Контейнеры: клиентский сайт http://127.0.0.1:8088/, админка http://127.0.0.1:8088/admin/.")
        print("Данные: Spring API и PostgreSQL в Docker. Настройки: .env.")
    elif command == "down":
        compose("down")
    elif command == "logs":
        compose("logs", "--tail", "100")
    elif command == "status":
        compose("ps")
    else:
        app = os.environ.get("APP", "")
        if command in ("frontend", "dev") and app and app not in FRONTENDS:
            raise RuntimeError("APP должен быть admin или client.")
        apps = (app,) if app else FRONTENDS
        with processes() as children:
            if command == "backend":
                child, _ = start_backend(children)
                return child.wait()
            backend_url = None
            if command == "dev":
                child, backend_url = start_backend(children)
                wait_for_backend(child, backend_url)
            start_frontends(children, apps, backend_url)
            while True:
                for child in children:
                    if (code := child.poll()) is not None:
                        return code
                time.sleep(0.25)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except KeyboardInterrupt:
        raise SystemExit(130)
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
