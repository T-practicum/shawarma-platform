"""Проверка итогового docker compose --profile '*' config --format json без вывода секретов."""

import json
import re
import sys
from urllib.parse import urlsplit


class ConfigError(ValueError):
    """Только имя настройки, без её значения."""


def require(condition, field):
    if not condition:
        raise ConfigError(field)


def validate(services):
    gateway = services["bots-gateway"]
    env = gateway["environment"]
    app = services["app"]["environment"]
    upstream = services["caddy"]["environment"]["INTEGRATION_GATEWAY_UPSTREAM"]
    profiles = gateway["profiles"]
    require(profiles in (["bots"], ["server"]) and profiles == services["bots-db-init"]["profiles"],
            "BOTS_COMPOSE_PROFILE")
    enabled = profiles == ["server"]
    require(upstream == ("bots-gateway:8080" if enabled else "disabled"), "INTEGRATION_GATEWAY_UPSTREAM")
    require(services["prometheus"]["build"]["args"]["BOTS_COMPOSE_PROFILE"] == profiles[0],
            "BOTS_COMPOSE_PROFILE (Prometheus)")
    issuer = app["INTEGRATION_IDENTITY_ISSUER"]
    if app["INTEGRATION_IDENTITY_TOKEN"].strip():
        require(issuer.strip() and len(issuer) <= 128, "INTEGRATION_IDENTITY_ISSUER")
        require(app["INTEGRATION_IDENTITY_TOKEN"] != app["INTEGRATION_ORDER_EVENTS_TOKEN"],
                "INTEGRATION_ORDER_EVENTS_TOKEN")
    if not enabled:
        require(env["MAX_ENABLED"] == "false", "MAX_ENABLED требует профиль server")
        return

    require(env["GATEWAY_DB_PASSWORD"].strip(), "GATEWAY_DB_PASSWORD")
    identity = env["PLATFORM_IDENTITY_TOKEN"]
    events = env["PLATFORM_EVENTS_TOKEN"]
    require(identity.strip() and identity == app["INTEGRATION_IDENTITY_TOKEN"], "INTEGRATION_IDENTITY_TOKEN")
    require(events.strip() and events == app["INTEGRATION_ORDER_EVENTS_TOKEN"],
            "INTEGRATION_ORDER_EVENTS_TOKEN")
    for key in ("PUBLIC_APP_URL", "SUPPORT_URL"):
        url = urlsplit(env[key])
        require(env[key].startswith("https://") and url.hostname and url.username is None
                and not any(c.isspace() for c in env[key]) and url.port != 0, key)
    require(urlsplit(env["PUBLIC_APP_URL"]).netloc == services["caddy"]["environment"]["SITE_DOMAIN"],
            "PUBLIC_APP_URL должен указывать на основной сайт")
    require("true" in (env["MAX_ENABLED"], env["TELEGRAM_ENABLED"]), "Включите хотя бы один канал")
    for provider in ("MAX", "TELEGRAM"):
        flag = env[provider + "_ENABLED"]
        require(flag in ("true", "false"), provider + "_ENABLED")
        if flag == "false":
            continue
        require(re.fullmatch(r"[a-zA-Z0-9_]+", env[provider + "_BOT_NAME"]), provider + "_BOT_NAME")
        require(env[provider + "_BOT_TOKEN"].strip(), provider + "_BOT_TOKEN")
        secret = env[provider + "_WEBHOOK_SECRET"]
        require(re.fullmatch(r"[A-Za-z0-9_-]{1,256}", secret) and (provider != "MAX" or len(secret) >= 5),
                provider + "_WEBHOOK_SECRET")
    if env["MAX_ENABLED"] == "true":
        require(gateway["build"]["args"]["MAX_ENABLED"] == "true", "MAX_ENABLED (сборка)")
        require(services["client"]["build"]["args"]["VITE_MAX_BOT_NAME"] == env["MAX_BOT_NAME"],
                "VITE_MAX_BOT_NAME")


if __name__ == "__main__":
    try:
        validate(json.load(sys.stdin)["services"])
    except ConfigError as error:
        sys.exit(f"Проверьте настройки gateway: {error}")
    except (ValueError, KeyError, TypeError, AttributeError):
        sys.exit("Проверьте формат настроек gateway в Compose")
    print("PASS: gateway configuration")
