import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch
from urllib.parse import parse_qs, urlsplit

import bots
from max_polling import MaxPolling


class LocalBotsTest(unittest.TestCase):
    def setUp(self):
        self.backend = {
            "INTEGRATION_IDENTITY_ISSUER": "test",
            "INTEGRATION_IDENTITY_TOKEN": "identity",
            "INTEGRATION_ORDER_EVENTS_TOKEN": "events",
        }

    def configure(self, provider, credentials, max_webhook=False):
        gateway = {"GATEWAY_DB_PASSWORD": "db", "MAX_ENABLED": "false", "TELEGRAM_ENABLED": "true", **credentials}
        config = {"services": {"app": {"environment": self.backend}, "bots-gateway": {"environment": gateway}}}
        with patch.object(bots, "compose", return_value=json.dumps(config)):
            settings, _ = bots.config(provider, max_webhook)
            return settings

    def test_only_selected_bots_require_credentials(self):
        for mode, channels in (("telegram", ["TELEGRAM"]), ("max", ["MAX"]), ("all", ["MAX", "TELEGRAM"])):
            with self.subTest(mode=mode):
                credentials = {
                    f"{channel}_{key}": channel
                    for channel in channels for key in ("BOT_NAME", "BOT_TOKEN", "WEBHOOK_SECRET")
                }
                settings = self.configure(mode, credentials)
                self.assertEqual(settings["PLATFORM_IDENTITY_TOKEN"], "identity")
                self.assertEqual(settings["PLATFORM_EVENTS_TOKEN"], "events")
                self.assertEqual(settings["TELEGRAM_POLLING"], settings["TELEGRAM_ENABLED"])
                for channel in ("MAX", "TELEGRAM"):
                    self.assertEqual(settings[f"{channel}_ENABLED"], "true" if channel in channels else "false")
                    self.assertEqual(settings.get(f"{channel}_BOT_TOKEN"), credentials.get(f"{channel}_BOT_TOKEN"))

    def test_polling_generates_a_local_secret_per_run(self):
        credentials = {"MAX_BOT_NAME": "test", "MAX_BOT_TOKEN": "token"}
        first = self.configure("max", credentials)["MAX_WEBHOOK_SECRET"]
        second = self.configure("max", dict(credentials, MAX_WEBHOOK_SECRET="existing"))["MAX_WEBHOOK_SECRET"]
        self.assertRegex(first, r"^[A-Za-z0-9_-]{5,256}$")
        self.assertNotIn(second, (first, "existing"))

    def test_commands_only_rejects_conflicting_options(self):
        for options in ({"provider": "telegram"}, {"provider": "all"},
                        {"provider": "max", "admin": True}, {"provider": "max", "max_webhook": True}):
            with self.subTest(options=options), self.assertRaises(RuntimeError):
                bots.run(commands_only=True, **options)

    def test_commands_only_starts_local_polling_without_public_routes(self):
        settings = self.configure("max", {"MAX_BOT_NAME": "test_bot", "MAX_BOT_TOKEN": "token"})
        with (
            tempfile.TemporaryDirectory() as temp,
            patch.object(bots, "STOP", Path(temp) / "stop") as stop,
            patch.object(bots, "preflight") as preflight,
            patch.object(bots, "config", return_value=(settings, self.backend)),
            patch.object(bots, "build_archives", return_value=("app", "gateway")),
            patch.object(bots, "java_executable", return_value="java"),
            patch.object(bots, "start_database", return_value="5432"),
            patch.object(bots, "start_java") as java,
            patch.object(bots, "frontend") as frontend,
            patch.object(bots, "start_proxy") as proxy,
            patch.object(bots, "open_tunnel") as tunnel,
            patch.object(bots, "MaxPolling") as polling,
        ):
            java.return_value.poll.return_value = None
            polling.return_value.tick.side_effect = stop.touch
            bots.run(provider="max", commands_only=True)
            preflight.assert_called_once_with([18080, 18081])
            polling.return_value.check.assert_called_once()
            polling.return_value.tick.assert_called_once()
            frontend.assert_not_called()
            proxy.assert_not_called()
            tunnel.assert_not_called()
            self.assertFalse(stop.exists())

    def test_missing_secret_does_not_expose_credentials_or_require_inactive_provider(self):
        credentials = {"MAX_BOT_NAME": "test", "MAX_BOT_TOKEN": "sensitive", "MAX_WEBHOOK_SECRET": " "}
        with self.assertRaises(RuntimeError) as error:
            self.configure("max", credentials, max_webhook=True)
        self.assertIn("MAX_WEBHOOK_SECRET", str(error.exception))
        self.assertNotIn("sensitive", str(error.exception))
        self.assertNotIn("TELEGRAM", str(error.exception))


class MaxPollingTest(unittest.TestCase):
    def setUp(self):
        self.polling = MaxPolling({"MAX_BOT_NAME": "test_bot", "MAX_BOT_TOKEN": "private",
                                   "MAX_WEBHOOK_SECRET": "local-secret"}, 18081)

    def test_refuses_wrong_bot_existing_webhook_or_unknown_subscription_state(self):
        for data in ([{"username": "other"}], [{"username": "test_bot"}, {"subscriptions": [{}]}],
                     [{"username": "test_bot"}, {}]):
            self.polling.get = Mock(side_effect=data)
            with self.assertRaises(RuntimeError):
                self.polling.check()

    @patch("max_polling.http.client.HTTPConnection")
    @patch("max_polling.http.client.HTTPSConnection")
    def test_separates_api_token_from_local_secret_and_passes_marker(self, https, http):
        remote = https.return_value
        remote.getresponse.return_value.status = 200
        remote.getresponse.return_value.read.side_effect = [
            b'{"username":"test_bot"}', b'{"subscriptions":[]}',
            b'{"updates":[{"update_type":"bot_started"}],"marker":0}',
            b'{"updates":[],"marker":1234567890123456789}',
        ]
        http.return_value.getresponse.return_value.status = 200
        self.polling.check()
        self.polling.poll()
        self.polling.poll()
        self.assertEqual(self.polling.marker, 1234567890123456789)
        first, second = remote.request.call_args_list[-2:]
        query = parse_qs(urlsplit(first.args[1]).query)
        self.assertNotIn("marker", query)
        self.assertEqual(query["types"], ["bot_started,bot_stopped,message_created"])
        self.assertIn("marker=0", second.args[1])
        self.assertEqual(first.kwargs["headers"], {"Authorization": "private"})
        http.assert_called_once_with("127.0.0.1", 18081, timeout=5)
        request = http.return_value.request.call_args
        self.assertEqual(request.args[:2], ("POST", "/integrations/v1/webhooks/max"))
        self.assertEqual(json.loads(request.args[2]), {"update_type": "bot_started"})
        self.assertEqual(request.args[3], {"Content-Type": "application/json", "X-Max-Bot-Api-Secret": "local-secret"})

    def test_gateway_outage_retries_same_page_before_advancing(self):
        self.polling.get = Mock(return_value={"updates": [{"n": 1}, {"n": 2}], "marker": 22})
        self.polling.forward = Mock(side_effect=[None, OSError(), None, None])
        with self.assertRaises(OSError):
            self.polling.poll()
        self.assertIsNone(self.polling.marker)
        self.polling.poll()
        self.assertEqual(self.polling.marker, 22)
        self.polling.get.assert_called_once()
        self.assertEqual([call.args[0]["n"] for call in self.polling.forward.call_args_list], [1, 2, 1, 2])

    def test_invalid_page_never_advances_marker(self):
        self.polling.marker = 10
        for page in ({"updates": [{}]}, {"updates": None, "marker": 11},
                     {"updates": [], "marker": True}, {"updates": [None], "marker": 11}):
            self.polling.get = Mock(return_value=page)
            with self.assertRaises(ValueError):
                self.polling.poll()
            self.assertEqual(self.polling.marker, 10)

    @patch("max_polling.time.sleep")
    @patch("builtins.print")
    def test_transient_errors_back_off_without_logging_payload(self, output, sleep):
        self.polling.poll = Mock(side_effect=[OSError("private"), OSError("private"), None])
        for _ in range(3):
            self.polling.tick()
        self.assertEqual([call.args[0] for call in sleep.call_args_list], [1, 2, 0.3])
        self.assertEqual(self.polling.delay, 0)
        self.assertNotIn("private", str(output.call_args_list))


class LocalProxyTest(unittest.TestCase):
    def test_server_proxy_exposes_only_enabled_webhook_and_keeps_metrics_private(self):
        config = (bots.ROOT / "infra/proxy/Caddyfile").read_text(encoding="utf-8") + """
:18081 {
    respond "handled-{header.X-Max-Bot-Api-Secret}"
}
"""
        probe = """
cat > /tmp/Caddyfile
caddy start --config /tmp/Caddyfile >&2
base=http://127.0.0.1:8088
reject() {
    result=$(wget -SO /dev/null "$@" 2>&1 || true)
    echo "$result" | grep -F 'HTTP/1.1 404'
}
reject "$base/actuator/prometheus"
reject "$base/internal/v1/order-events"
if [ "$INTEGRATION_GATEWAY_UPSTREAM" = disabled ]; then
    reject --post-data='{}' "$base/integrations/v1/webhooks/max"
else
    test "$(wget -qO- --post-data='{}' --header 'X-Max-Bot-Api-Secret: mock' \
      "$base/integrations/v1/webhooks/max")" = handled-mock
fi
"""
        for upstream in ("disabled", "127.0.0.1:18081"):
            with self.subTest(upstream=upstream):
                result = subprocess.run(
                    ["docker", "run", "--rm", "-i", "--network", "none",
                     "-e", "SITE_DOMAIN=127.0.0.1", "-e", "ACME_EMAIL=ci@example.org",
                     "-e", "SITE_SCHEME=http", "-e", "SITE_PORT=8088", "-e", "GRAFANA_SCHEME=http",
                     "-e", "GRAFANA_DOMAIN=127.0.0.1", "-e", "GRAFANA_PORT=8089",
                     "-e", f"INTEGRATION_GATEWAY_UPSTREAM={upstream}", "caddy:2-alpine", "sh", "-ec", probe],
                    input=config, text=True, encoding="utf-8", capture_output=True, timeout=90,
                )
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_public_tunnel_only_allows_selected_routes(self):
        config = (bots.ROOT / "infra/local/Telegram.Caddyfile").read_text(encoding="utf-8")
        config = config.replace("host.docker.internal", "127.0.0.1") + """
:18081 {
    respond "gateway-{header.X-Max-Bot-Api-Secret}"
}
"""
        probe = """
cat > /tmp/Caddyfile
echo client >/srv/index.html
caddy start --config /tmp/Caddyfile >&2
base=http://127.0.0.1:8080
api=/integrations/v1
pair=$api/auth/miniapp/pairings
id=9c15436e-d501-448c-bb40-025356cb8607
post() {
    wget -qO- --post-data='{}' --header 'X-Max-Bot-Api-Secret: test' "$base$1"
}
reject() {
    result=$(wget -SO /dev/null "$@" 2>&1 || true)
    echo "$result" | grep -F 'HTTP/1.1 404'
}
test "$(wget -qO- "$base/connect")" = client
for path in "$pair" "$pair/claim" "$pair/$id/confirm" "$api/auth/miniapp/session"; do
    test "$(post "$path")" = gateway-test
done
test "$(wget -qO- "$base$pair/$id")" = gateway-
reject "$base/internal/v1/order-events"
reject "$base$pair/$id/other"
reject "$base$api/webhooks/max"
reject --post-data='{}' "$base$api/webhooks/telegram"
if [ "$MAX_ENABLED" = true ]; then
    test "$(post "$api/webhooks/max")" = gateway-test
else
    reject --post-data='{}' "$base$api/webhooks/max"
fi
"""
        for enabled in ("false", "true"):
            with self.subTest(max_enabled=enabled):
                result = subprocess.run(
                    ["docker", "run", "--rm", "-i", "--network", "none", "-e", f"MAX_ENABLED={enabled}",
                     "caddy:2-alpine", "sh", "-ec", probe],
                    input=config, text=True, encoding="utf-8", capture_output=True, timeout=90,
                )
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
