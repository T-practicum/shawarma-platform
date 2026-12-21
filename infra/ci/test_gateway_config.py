"""Проверки итогового Compose без локальной .env и настоящих реквизитов ботов."""

import json
import os
import secrets
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from check_gateway import ConfigError, validate
from stop_disabled_gateway import stop_disabled_gateway


ROOT = Path(__file__).resolve().parents[2]
COMPOSE = [os.environ["COMPOSE_EXE"]] if "COMPOSE_EXE" in os.environ else ["docker", "compose"]
BASE = dict(SITE_DOMAIN="ci.example.org", ACME_EMAIL="ci@example.org", DB_PASSWORD="ci",
            JWT_SECRET="ci", GRAFANA_PASSWORD="ci")
SERVER = dict(BOTS_COMPOSE_PROFILE="server", INTEGRATION_GATEWAY_UPSTREAM="bots-gateway:8080",
              INTEGRATION_IDENTITY_ISSUER="gateway", GATEWAY_DB_PASSWORD="ci-gateway",
              INTEGRATION_IDENTITY_TOKEN="identity", INTEGRATION_ORDER_EVENTS_TOKEN="events",
              PUBLIC_APP_URL="https://ci.example.org", SUPPORT_URL="https://ci.example.org/help")


def services(**options):
    env = {k: v for k, v in os.environ.items() if k in ("PATH", "HOME", "USERPROFILE", "SystemRoot", "SYSTEMROOT",
                                                        "TEMP", "TMP", "APPDATA", "LOCALAPPDATA", "DOCKER_CONFIG")}
    output = subprocess.check_output(
        [*COMPOSE, "--env-file", os.devnull, "-f", "compose.server.yaml", "--profile", "*",
         "config", "--format", "json"], cwd=ROOT, env={**env, **BASE, **options}, timeout=30)
    return json.loads(output)["services"]


class GatewayConfigTest(unittest.TestCase):
    def test_default_does_not_require_secrets(self):
        validate(services())

    def test_enabled_providers(self):
        for channels in (("TELEGRAM",), ("MAX",), ("TELEGRAM", "MAX")):
            with self.subTest(channels=channels):
                settings = dict(SERVER, TELEGRAM_ENABLED="false")
                for channel in channels:
                    for key, value in (("ENABLED", "true"), ("BOT_TOKEN", "test-token"),
                                       ("BOT_NAME", "test_bot"), ("WEBHOOK_SECRET", "test_secret")):
                        settings[channel + "_" + key] = value
                result = services(**settings)
                validate(result)
                self.assertEqual(result["client"]["build"]["args"]["VITE_MAX_BOT_NAME"],
                                 settings.get("MAX_BOT_NAME", ""))
                for channel in channels:
                    with self.assertRaises(ConfigError):
                        result["bots-gateway"]["environment"][channel + "_BOT_TOKEN"] = ""
                        validate(result)
                    result["bots-gateway"]["environment"][channel + "_BOT_TOKEN"] = "test-token"

    def test_rejects_bad_settings(self):
        settings = dict(SERVER, TELEGRAM_ENABLED="false", MAX_ENABLED="true", MAX_BOT_NAME="test_bot",
                        MAX_BOT_TOKEN="test-token", MAX_WEBHOOK_SECRET="test_secret")
        for key, value in (("MAX_ENABLED", "false"), ("MAX_WEBHOOK_SECRET", "bad"), ("MAX_BOT_NAME", "@bot"),
                           ("INTEGRATION_ORDER_EVENTS_TOKEN", "identity"), ("INTEGRATION_GATEWAY_UPSTREAM", "disabled"),
                           ("PUBLIC_APP_URL", "http://ci.example.org"), ("SUPPORT_URL", "https://"),
                           ("GATEWAY_DB_PASSWORD", "")):
            with self.subTest(key=key), self.assertRaises(ConfigError):
                validate(services(**{**settings, key: value}))


class GatewayRollbackTest(unittest.TestCase):
    def test_only_disabled_gateway_is_stopped(self):
        project = "gateway-ci-" + secrets.token_hex(6)
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "compose.json"
            command = [*COMPOSE, "--env-file", os.devnull, "-p", project, "-f", str(path)]
            server = [*command, "--profile", "server"]
            # Контейнеры без сети, портов, реквизитов и внешних томов.
            base = dict(image="postgres:17-alpine", network_mode="none", entrypoint=["sleep", "180"],
                        init=True, stop_signal="SIGTERM", restart="unless-stopped")

            def configure(profile):
                config = {"app": base}
                if profile:
                    config["bots-gateway"] = dict(base, profiles=[profile])
                path.write_text(json.dumps({"services": config}), encoding="utf-8")

            def running(service):
                return subprocess.check_output([*command, "--profile", "*", "ps", "-q", service],
                                               timeout=30).strip()

            configure("server")
            try:
                for profile in ("bots", None):
                    with self.subTest(target=profile):
                        configure("server")
                        subprocess.run([*server, "up", "-d", "--wait"], check=True, timeout=120)
                        gateway = running("bots-gateway")
                        app = running("app")
                        self.assertTrue(gateway and app)
                        stop_disabled_gateway(server)
                        self.assertEqual(running("bots-gateway"), gateway)
                        configure(profile)
                        stop_disabled_gateway(server)
                        stop_disabled_gateway(server)
                        configure("server")
                        self.assertFalse(running("bots-gateway"))
                        self.assertEqual(running("app"), app)
            finally:
                configure("server")
                subprocess.run([*server, "down", "--volumes"], check=True, timeout=60)

    @patch("stop_disabled_gateway.subprocess.run")
    @patch("stop_disabled_gateway.subprocess.check_output")
    def test_still_running_gateway_blocks_rollout(self, output, stop):
        output.side_effect = [b'{"name":"test","services":{"app":{}}}', "id", b"id"]
        with self.assertRaisesRegex(RuntimeError, "bots-gateway"):
            stop_disabled_gateway()
        stop.assert_called_once()
