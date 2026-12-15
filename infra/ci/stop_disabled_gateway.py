"""После сборки, до compose up остановить оставшийся от старого профиля шлюз."""

import json
import subprocess


def stop_disabled_gateway(compose=("docker", "compose")):
    # Без --profile '*': нужен фактический состав следующего запуска.
    config = json.loads(subprocess.check_output([*compose, "config", "--format", "json"], timeout=30))
    if "bots-gateway" in config["services"]:
        return

    # При откате на версию до ботов Compose уже не знает имя сервиса.
    project = config["name"]
    if not project or "app" not in config["services"]:
        raise RuntimeError("Не удалось определить проект платформы")
    query = ["docker", "ps", "--quiet", "--no-trunc",
             "--filter", f"label=com.docker.compose.project={project}",
             "--filter", "label=com.docker.compose.service=bots-gateway"]
    running = subprocess.check_output(query, text=True, timeout=30).split()
    if running:
        subprocess.run(["docker", "stop", "-t", "30", *running], check=True, timeout=60)
        if subprocess.check_output(query, timeout=30).strip():
            raise RuntimeError("Отключённый bots-gateway продолжает работать")


if __name__ == "__main__":
    stop_disabled_gateway()
