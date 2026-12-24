# Подготавливаем отдельный CI-стенд, сохраняем логи и удаляем его ресурсы.

import base64
import json
import os
import secrets
import subprocess
import tempfile
from contextlib import contextmanager
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


@contextmanager
def temporary_compose(app_image=None):
    project = "shawarma-ci-" + secrets.token_hex(6)
    password = secrets.token_urlsafe(24)
    env = dict(os.environ, DB_NAME="ci", DB_USER="ci", DB_PASSWORD=password, DB_PORT="0", APP_PORT="0",
               JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode(),
               SITE_DOMAIN="shawarma.example.com", ACME_EMAIL="ci@example.com",
               GRAFANA_PASSWORD="ci-validation")
    # Compose подставляет переменные всего файла, но в тестовый стенд берём только app и db.
    config = subprocess.run(
        ["docker", "compose", "--env-file", os.devnull, "-f", str(ROOT / "compose.server.yaml"),
         "config", "--format", "json", "app", "db"], env=env, check=True, capture_output=True, text=True, timeout=30)
    config = json.loads(config.stdout)
    config["name"] = project
    # config разворачивает имена томов/сетей; убираем их привязку к рабочему проекту.
    config["volumes"] = {"postgres_data": {}}
    config["networks"] = {"default": {}}
    config["services"]["app"]["networks"] = {"default": {}}
    for service in config["services"].values():
        service["restart"] = "no"
    config["services"]["db"]["ports"] = []
    # 0 просит Docker выбрать свободный порт; БД доступна только во внутренней сети.
    config["services"]["app"]["ports"] = [
        {"target": 8080, "published": "0", "host_ip": "127.0.0.1", "protocol": "tcp"}]
    if app_image:
        # В CI образ уже собран Buildx с GHA-кэшем и загружен в локальный Docker-демон.
        config["services"]["app"]["image"] = app_image
        config["services"]["app"].pop("build", None)

    with tempfile.TemporaryDirectory(prefix=project + "-") as directory:
        path = Path(directory) / "compose.json"
        path.write_text(json.dumps(config), encoding="utf-8")
        path.chmod(0o600)
        command = ["docker", "compose", "--project-directory", str(ROOT), "--env-file", os.devnull,
                   "-p", project, "-f", str(path)]

        def compose(*args, timeout=60, show=False):
            result = subprocess.run(command + list(args), env=env, text=True,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
            output = result.stdout.replace(password, "***").replace(env["JWT_SECRET"], "***")
            if show or result.returncode:
                print(output, end="", flush=True)
            if result.returncode:
                raise RuntimeError(f"Compose {args[0]} failed with exit code {result.returncode}")
            return output.strip()

        try:
            yield compose
        finally:
            # Сначала сохраняем логи: после down контейнеры уже нельзя опросить.
            try:
                log_dir = ROOT / "build" / "ci"
                log_dir.mkdir(parents=True, exist_ok=True)
                logs = compose("ps", "-a") + "\n" + compose("logs", "--no-color", "--tail", "200")
                (log_dir / f"{project}.log").write_text(logs, encoding="utf-8")
            finally:
                # Удаляем только ресурсы уникального проекта, включая его пустой том.
                compose("down", "--volumes", "--remove-orphans", "--rmi", "local", timeout=120, show=True)
