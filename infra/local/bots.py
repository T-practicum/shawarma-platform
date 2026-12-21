"""Локальные команды и мини-приложения Telegram и MAX. Только для тестовых ботов."""

import argparse
import http.client
import json
import os
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import tempfile
import time
from contextlib import ExitStack
from functools import cache
from pathlib import Path

from dev import COMPOSE, DOTENV, ROOT, wait_for_backend
from max_polling import WEBHOOK as MAX_WEBHOOK, MaxPolling

BUILD = ROOT / "build"
GATEWAY = ROOT / "services" / "bots-gateway"
ADMIN_PASSWORD_FILE = BUILD / "local-admin-password.txt"
TUNNEL_LOG = BUILD / "telegram-tunnel.log"
STOP = BUILD / "local-bots.stop"
BACKEND_PORT, GATEWAY_PORT, PROXY_PORT, BUSINESS_PORT = 18080, 18081, 18082, 5175
PROVIDERS = {"telegram": ("TELEGRAM",), "max": ("MAX",), "all": ("TELEGRAM", "MAX")}


@cache
def compose_command():
    plugin = subprocess.run(["docker", "compose", "version"], capture_output=True, check=False)
    if plugin.returncode == 0:
        return COMPOSE
    if os.name == "nt" and (docker := shutil.which("docker.exe")):
        desktop_compose = Path(docker).resolve().parent.parent / "cli-plugins" / "docker-compose.exe"
        if desktop_compose.is_file():
            return [str(desktop_compose), *COMPOSE[2:]]
    raise RuntimeError("Docker Compose недоступен. Проверьте установку Docker Desktop или плагина Compose.")


def compose(*args, capture_output=False):
    if not DOTENV.is_file():
        raise RuntimeError("Запустите make init, чтобы подготовить .env.")
    env = dict(os.environ)
    # Compose подставляет переменные по всему файлу, даже если запускаем только db и photo-storage.
    for key, value in {
        "SITE_DOMAIN": "localhost",
        "ACME_EMAIL": "local@example.invalid",
        "GRAFANA_PASSWORD": "unused-by-local-bots",
    }.items():
        if not env.get(key):
            env[key] = value
    return subprocess.run(
        [*compose_command(), *args], cwd=ROOT, env=env, check=True, text=True,
        stdout=subprocess.PIPE if capture_output else None,
    ).stdout


def local_url(port):
    return f"http://127.0.0.1:{port}"


def preflight(ports):
    for port in ports:
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", port))


def stop_process(child):
    if child.poll() is not None:
        return
    child.terminate()
    try:
        child.wait(timeout=10)
    except subprocess.TimeoutExpired:
        child.kill()
        child.wait(timeout=5)


def start_process(resources, argv, *, cwd=ROOT, env=None, **options):
    child = subprocess.Popen(argv, cwd=cwd, env=env, **options)
    resources.callback(stop_process, child)
    return child


def build_archives():
    wrapper = "gradlew.bat" if os.name == "nt" else "gradlew"
    subprocess.run([ROOT / wrapper, ":bootJar", ":services:bots-gateway:bootJar"], cwd=ROOT, check=True)
    app_jar, = (BUILD / "libs").glob("shawarma-*.jar")
    return app_jar, GATEWAY / "build" / "libs" / "bots-gateway.jar"


def frontend(name, override):
    path = Path(os.environ.get(override, ROOT.parent / name)).resolve()
    if not (path / "node_modules" / "vite" / "bin" / "vite.js").is_file():
        raise RuntimeError(f"Установите зависимости в {path} или задайте {override}.")
    return path


def java_executable():
    java = shutil.which("java")
    if not java:
        raise RuntimeError("Добавьте Java 25 в PATH.")
    return java


def node_executable():
    if shutil.which("fnm"):
        return subprocess.check_output(
            ["fnm", "exec", "--using=24", "node", "-p", "process.execPath"], text=True
        ).strip()
    return "node"


def start_database(gateway_password):
    # PostgreSQL принадлежит локальному Compose-проекту и остаётся доступен после остановки бота.
    compose("up", "-d", "--no-recreate", "--wait", "--wait-timeout", "180", "db")
    address = compose("port", "db", "5432", capture_output=True).strip()
    host, _, port = address.rpartition(":")
    if host != "127.0.0.1" or not port.isdecimal():
        raise RuntimeError("Локальный PostgreSQL должен публиковать порт на 127.0.0.1.")
    container = compose("ps", "-q", "db", capture_output=True).strip()
    if not container:
        raise RuntimeError("Контейнер db не найден в локальном Compose-проекте.")
    subprocess.run(
        ["docker", "exec", "-i", "-e", "GATEWAY_DB_PASSWORD", container, "sh", "-ec",
         'exec psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
        input=(GATEWAY / "provision.sql").read_bytes(),
        env=dict(os.environ, GATEWAY_DB_PASSWORD=gateway_password),
        check=True,
    )
    return port


def config(provider, max_webhook=False):
    # Учитываем профиль bots-gateway только при чтении конфигурации. Сам сервис запускаем локально.
    services = json.loads(compose("--profile", "*", "config", "--format", "json", "app", "bots-gateway",
                                  capture_output=True))["services"]
    backend = services["app"]["environment"]
    gateway = services["bots-gateway"]["environment"]
    channels = PROVIDERS[provider]
    if "MAX" in channels and not max_webhook:
        # Этот секрет нужен только для локального POST из polling в gateway.
        gateway["MAX_WEBHOOK_SECRET"] = secrets.token_urlsafe(32)
    required = ["GATEWAY_DB_PASSWORD"]
    for channel in channels:
        required.extend([f"{channel}_BOT_NAME", f"{channel}_BOT_TOKEN", f"{channel}_WEBHOOK_SECRET"])
    missing = [key for key in required if not gateway.get(key, "").strip()]
    missing.extend(key for key in ("INTEGRATION_IDENTITY_ISSUER", "INTEGRATION_IDENTITY_TOKEN",
                                    "INTEGRATION_ORDER_EVENTS_TOKEN") if not backend.get(key, "").strip())
    if missing:
        raise RuntimeError("Заполните локальные настройки: " + ", ".join(missing))
    settings = {key: gateway[key] for key in required}
    settings.update(
        PLATFORM_BASE_URL=local_url(BACKEND_PORT),
        PLATFORM_IDENTITY_TOKEN=backend["INTEGRATION_IDENTITY_TOKEN"],
        PLATFORM_EVENTS_TOKEN=backend["INTEGRATION_ORDER_EVENTS_TOKEN"],
        SPRING_PROFILES_ACTIVE="default",
        TELEGRAM_ENABLED="true" if "TELEGRAM" in channels else "false",
        TELEGRAM_POLLING="true" if "TELEGRAM" in channels else "false",
        MAX_ENABLED="true" if "MAX" in channels else "false",
    )
    return settings, backend


def gateway_trust(resources, java, ca_file):
    if not ca_file:
        return []
    # Сохраняем стандартные корни JDK для Telegram. Системное хранилище не меняем.
    props = subprocess.run([java, "-XshowSettings:properties", "-version"],
                           capture_output=True, text=True, errors="replace", check=True)
    home = Path(next(line.split(" = ", 1)[1] for line in props.stderr.splitlines()
                     if line.strip().startswith("java.home = ")))
    trust = Path(resources.enter_context(tempfile.TemporaryDirectory())) / "cacerts"
    shutil.copyfile(home / "lib/security/cacerts", trust)
    keytool = home / "bin" / ("keytool.exe" if os.name == "nt" else "keytool")
    certificate = ssl.PEM_cert_to_DER_cert(ca_file.read_text(encoding="ascii").strip())
    subprocess.run([keytool, "-importcert", "-noprompt", "-alias", "local-max-ca",
                    "-keystore", trust, "-storepass", "changeit"], input=certificate, check=True)
    return [f"-Djavax.net.ssl.trustStore={trust}", "-Djavax.net.ssl.trustStorePassword=changeit"]


def start_java(resources, java, jar, port, settings, jvm_args=()):
    env = dict(os.environ, **settings)
    env.update(SERVER_ADDRESS="127.0.0.1", SERVER_PORT=str(port))
    child = start_process(resources, [java, "-Duser.timezone=UTC", *jvm_args, "-jar", jar], env=env)
    wait_for_backend(child, local_url(port))
    return child


def tunnel_urls():
    return re.findall(r"https://[a-z0-9-]+(?:\.app)?\.lhr\.life\b", TUNNEL_LOG.read_text(errors="replace"))


def open_tunnel(resources):
    with TUNNEL_LOG.open("wb") as output:
        ssh = start_process(resources, [
            "ssh", "-F", os.devnull, "-T", "-o", "BatchMode=yes", "-o", "IdentityAgent=none",
            "-o", "PubkeyAuthentication=no", "-o", "PasswordAuthentication=no",
            "-o", "StrictHostKeyChecking=accept-new", "-o", "UserKnownHostsFile=build/telegram_known_hosts",
            "-o", "ExitOnForwardFailure=yes", "-o", "ConnectTimeout=12", "-o", "ServerAliveInterval=30",
            "-o", "ServerAliveCountMax=3", "-R", f"80:127.0.0.1:{PROXY_PORT}", "nokey@localhost.run",
        ], stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT)
    for _ in range(60):
        if ssh.poll() is not None:
            break
        if urls := tunnel_urls():
            return ssh, urls[-1]
        time.sleep(0.5)
    raise RuntimeError(f"Не удалось получить HTTPS-адрес. Проверьте {TUNNEL_LOG}")


def clear_temporary_menu(token):
    def call(method, body):
        connection = http.client.HTTPSConnection("api.telegram.org", timeout=5)
        try:
            connection.request("POST", f"/bot{token}/{method}", json.dumps(body), {"Content-Type": "application/json"})
            return json.load(connection.getresponse())["result"]
        finally:
            connection.close()

    urls = tunnel_urls()
    for _ in range(3):
        try:
            current = call("getChatMenuButton", {}).get("web_app", {}).get("url", "")
            if current.rstrip("/") in urls:
                call("setChatMenuButton", {"menu_button": {"type": "commands"}})
            return
        except (OSError, http.client.HTTPException, ValueError, KeyError):
            time.sleep(1)
    print("Не удалось сбросить временную кнопку Telegram. Проверьте меню тестового бота.")


def start_proxy(resources, client, max_enabled):
    container = subprocess.check_output([
        "docker", "run", "--rm", "-d", "-p", f"127.0.0.1:{PROXY_PORT}:8080",
        "-e", f"MAX_ENABLED={max_enabled}",
        "--mount", f"type=bind,source={ROOT / 'infra/local/Telegram.Caddyfile'},target=/etc/caddy/Caddyfile,readonly",
        "--mount", f"type=bind,source={client / 'dist'},target=/srv,readonly", "caddy:2-alpine",
    ], text=True).strip()
    resources.callback(subprocess.run, ["docker", "stop", "-t", "3", container], check=False)


def show_max_setup(url):
    print(
        f"MAX Mini App: {url}\n"
        "Только для тестового бота! Туннель видит трафик. Подписками управляйте вручную.\n"
        "1. Проверьте тестового бота и его подписки через GET /me и GET /subscriptions "
        "на https://platform-api2.max.ru с заголовком Authorization: <MAX_BOT_TOKEN>.\n"
        "2. Укажите адрес Mini App в настройках бота. Не меняйте чужие подписки.\n"
        "3. Выполните POST /subscriptions с полями secret (MAX_WEBHOOK_SECRET), "
        "update_types (bot_started, bot_stopped, message_created) и url:\n"
        f"{url}{MAX_WEBHOOK}\n"
        "4. Перед остановкой снимите только эту подписку через DELETE /subscriptions?url=<адрес вебхука>.",
        flush=True,
    )


def run(admin=False, provider="telegram", *, commands_only=False, max_webhook=False, max_ca=None):
    if commands_only and (provider != "max" or admin or max_webhook):
        raise RuntimeError("--commands-only требует --provider max без --admin и --max-webhook.")
    if provider == "telegram" and (max_webhook or max_ca):
        raise RuntimeError("Выберите --provider max или all для параметров MAX.")
    ports = [BACKEND_PORT, GATEWAY_PORT] + ([] if commands_only else [PROXY_PORT])
    if admin:
        ports.append(BUSINESS_PORT)
    preflight(ports)
    gateway_settings, backend_settings = config(provider, max_webhook)
    polling = None
    if gateway_settings["MAX_ENABLED"] == "true" and not max_webhook:
        polling = MaxPolling(gateway_settings, GATEWAY_PORT, max_ca)
        polling.check()
    client = None if commands_only else frontend("shawarma-client-web", "BOTS_CLIENT_DIR")
    business = frontend("shawarma-business-web", "BOTS_BUSINESS_DIR") if admin else None
    java = java_executable()
    app_jar, gateway_jar = build_archives()
    if client:
        node = node_executable()
        subprocess.run([node, "node_modules/vite/bin/vite.js", "build"], cwd=client, check=True)
    db_port = start_database(gateway_settings["GATEWAY_DB_PASSWORD"])
    gateway_settings["GATEWAY_DB_URL"] = f"jdbc:postgresql://127.0.0.1:{db_port}/bots_gateway"
    STOP.unlink(missing_ok=True)

    with ExitStack() as resources:
        resources.callback(STOP.unlink, missing_ok=True)
        jvm_args = gateway_trust(resources, java, max_ca)
        admin_password = backend_settings.get("ADMIN_PASSWORD", "") if admin else ""
        if admin and not admin_password:
            admin_password = secrets.token_urlsafe(24)
            ADMIN_PASSWORD_FILE.write_text(admin_password, encoding="utf-8")
            resources.callback(ADMIN_PASSWORD_FILE.unlink, missing_ok=True)
        backend_settings.update(DB_HOST="127.0.0.1", DB_PORT=db_port, SPRING_PROFILES_ACTIVE="dev",
                                REFRESH_COOKIE_SECURE="true", ADMIN_PASSWORD=admin_password)
        if backend_settings.get("MEDIA_S3_ENDPOINT") == "http://photo-storage:8333":
            compose("up", "-d", "--no-recreate", "--wait", "photo-storage")
            media = compose("port", "photo-storage", "8333", capture_output=True).strip()
            backend_settings["MEDIA_S3_ENDPOINT"] = f"http://{media}"
        backend = start_java(resources, java, app_jar, BACKEND_PORT, backend_settings)
        children = [backend]
        if business:
            children.append(start_process(
                resources, [node, "node_modules/vite/bin/vite.js", "--host", "127.0.0.1",
                            "--port", str(BUSINESS_PORT), "--strictPort"],
                cwd=business, env=dict(os.environ, API_PROXY_TARGET=local_url(BACKEND_PORT)),
            ))
        if commands_only:
            url = "https://max.ru/" + gateway_settings["MAX_BOT_NAME"]
        else:
            start_proxy(resources, client, "true" if max_webhook else "false")
            ssh, url = open_tunnel(resources)
            children.append(ssh)
        if gateway_settings["TELEGRAM_ENABLED"] == "true":
            resources.callback(clear_temporary_menu, gateway_settings["TELEGRAM_BOT_TOKEN"])

        with ExitStack() as gateway_process:
            while not STOP.exists():
                settings = dict(gateway_settings, PUBLIC_APP_URL=url, SUPPORT_URL=url if commands_only else url + "/help")
                gateway = start_java(gateway_process, java, gateway_jar, GATEWAY_PORT, settings, jvm_args)
                if settings["TELEGRAM_ENABLED"] == "true":
                    print(f"Telegram Mini App: {url}", flush=True)
                if polling:
                    print("MAX Long Polling запущен. Отправьте /start в личный чат.", flush=True)
                    if not commands_only:
                        print(f"MAX Mini App: {url}", flush=True)
                elif max_webhook:
                    show_max_setup(url)
                    gateway_process.callback(print, f"Проверьте, что подписка MAX на {url}{MAX_WEBHOOK} снята.")
                while not STOP.exists():
                    if any(child.poll() is not None for child in [*children, gateway]):
                        raise RuntimeError("Один из процессов стенда завершился.")
                    if not commands_only and (urls := tunnel_urls()) and urls[-1] != url:
                        url = urls[-1]
                        gateway_process.close()
                        break
                    if polling:
                        polling.tick()
                    else:
                        time.sleep(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--provider", choices=PROVIDERS, default="telegram",
                        help="Запустить Telegram (по умолчанию), MAX или оба мессенджера")
    parser.add_argument("--admin", action="store_true", help="Запустить локальную панель сотрудников и админку")
    parser.add_argument("--commands-only", action="store_true", help="Команды MAX без клиента и HTTPS-туннеля")
    parser.add_argument("--max-webhook", action="store_true", help="Ручная настройка webhook MAX вместо polling")
    parser.add_argument("--max-ca", type=Path, help="Дополнительный доверенный корневой сертификат MAX в PEM")
    parser.add_argument("--stop", action="store_true", help="Остановить процессы стенда")
    args = parser.parse_args()
    if args.stop:
        BUILD.mkdir(parents=True, exist_ok=True)
        STOP.touch()
    else:
        try:
            run(admin=args.admin, provider=args.provider, commands_only=args.commands_only,
                max_webhook=args.max_webhook, max_ca=args.max_ca)
        except KeyboardInterrupt:
            pass
        except ssl.SSLCertVerificationError:
            raise SystemExit("Не удалось проверить TLS. Для MAX укажите доверенный корневой PEM через --max-ca.")
        except (OSError, RuntimeError, ValueError, http.client.HTTPException, subprocess.CalledProcessError) as error:
            raise SystemExit(str(error))
