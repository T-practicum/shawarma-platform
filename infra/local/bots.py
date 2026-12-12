"""Локальный Telegram Mini App через HTTPS-туннель."""

import argparse
import http.client
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import time
from contextlib import ExitStack
from functools import cache
from pathlib import Path

from dev import COMPOSE, DOTENV, ROOT, wait_for_backend

BUILD = ROOT / "build"
GATEWAY = ROOT / "services" / "bots-gateway"
ADMIN_PASSWORD_FILE = BUILD / "local-admin-password.txt"
TUNNEL_LOG = BUILD / "telegram-tunnel.log"
STOP = BUILD / "local-bots.stop"
BACKEND_PORT, GATEWAY_PORT, PROXY_PORT, BUSINESS_PORT = 18080, 18081, 18082, 5175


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


def config():
    values = dict(line.split("=", 1) for line in compose("config", "--environment", capture_output=True).splitlines()
                  if "=" in line)
    required = (
        "GATEWAY_DB_PASSWORD", "TELEGRAM_BOT_NAME", "TELEGRAM_BOT_TOKEN", "TELEGRAM_WEBHOOK_SECRET",
        "INTEGRATION_IDENTITY_ISSUER", "INTEGRATION_IDENTITY_TOKEN", "INTEGRATION_ORDER_EVENTS_TOKEN",
    )
    if missing := [key for key in required if not values.get(key, "").strip()]:
        raise RuntimeError("Заполните локальные настройки: " + ", ".join(missing))
    backend = json.loads(compose("config", "--format", "json", "app", capture_output=True))
    return values, backend["services"]["app"]["environment"]


def start_java(resources, java, jar, port, settings):
    env = dict(os.environ, **settings)
    env.update(SERVER_ADDRESS="127.0.0.1", SERVER_PORT=str(port))
    child = start_process(resources, [java, "-Duser.timezone=UTC", "-jar", jar], env=env)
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


def start_proxy(resources, client):
    container = subprocess.check_output([
        "docker", "run", "--rm", "-d", "-p", f"127.0.0.1:{PROXY_PORT}:8080",
        "--mount", f"type=bind,source={ROOT / 'infra/local/Telegram.Caddyfile'},target=/etc/caddy/Caddyfile,readonly",
        "--mount", f"type=bind,source={client / 'dist'},target=/srv,readonly", "caddy:2-alpine",
    ], text=True).strip()
    resources.callback(subprocess.run, ["docker", "stop", "-t", "3", container], check=False)


def gateway_settings(values, db_port, public_url):
    return {
        "PLATFORM_BASE_URL": local_url(BACKEND_PORT),
        "PLATFORM_IDENTITY_TOKEN": values["INTEGRATION_IDENTITY_TOKEN"],
        "PLATFORM_EVENTS_TOKEN": values["INTEGRATION_ORDER_EVENTS_TOKEN"],
        "GATEWAY_DB_URL": f"jdbc:postgresql://127.0.0.1:{db_port}/bots_gateway",
        "GATEWAY_DB_PASSWORD": values["GATEWAY_DB_PASSWORD"],
        "SPRING_PROFILES_ACTIVE": "default",
        "TELEGRAM_POLLING": "true",
        "TELEGRAM_ENABLED": "true",
        "MAX_ENABLED": "false",
        "TELEGRAM_BOT_NAME": values["TELEGRAM_BOT_NAME"],
        "TELEGRAM_BOT_TOKEN": values["TELEGRAM_BOT_TOKEN"],
        "TELEGRAM_WEBHOOK_SECRET": values["TELEGRAM_WEBHOOK_SECRET"],
        "PUBLIC_APP_URL": public_url,
        "SUPPORT_URL": public_url + "/help",
    }


def run(admin=False):
    ports = [BACKEND_PORT, GATEWAY_PORT, PROXY_PORT] + ([BUSINESS_PORT] if admin else [])
    preflight(ports)
    values, backend_settings = config()
    client = frontend("shawarma-client-web", "BOTS_CLIENT_DIR")
    business = frontend("shawarma-business-web", "BOTS_BUSINESS_DIR") if admin else None
    java, node = java_executable(), node_executable()
    app_jar, gateway_jar = build_archives()
    subprocess.run([node, "node_modules/vite/bin/vite.js", "build"], cwd=client, check=True)
    db_port = start_database(values["GATEWAY_DB_PASSWORD"])
    STOP.unlink(missing_ok=True)

    with ExitStack() as resources:
        resources.callback(STOP.unlink, missing_ok=True)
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
        start_proxy(resources, client)
        ssh, url = open_tunnel(resources)
        children.append(ssh)
        resources.callback(clear_temporary_menu, values["TELEGRAM_BOT_TOKEN"])

        with ExitStack() as gateway_process:
            while not STOP.exists():
                print(f"Telegram Mini App: {url}", flush=True)
                gateway = start_java(gateway_process, java, gateway_jar, GATEWAY_PORT,
                                     gateway_settings(values, db_port, url))
                while not STOP.exists():
                    if any(child.poll() is not None for child in [*children, gateway]):
                        raise RuntimeError("Один из процессов стенда завершился.")
                    if (urls := tunnel_urls()) and urls[-1] != url:
                        url = urls[-1]
                        gateway_process.close()
                        break
                    time.sleep(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--admin", action="store_true", help="Запустить локальную панель сотрудников и админку")
    parser.add_argument("--stop", action="store_true", help="Остановить процессы стенда")
    args = parser.parse_args()
    if args.stop:
        BUILD.mkdir(parents=True, exist_ok=True)
        STOP.touch()
    else:
        try:
            run(admin=args.admin)
        except KeyboardInterrupt:
            pass
        except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
            raise SystemExit(str(error))
