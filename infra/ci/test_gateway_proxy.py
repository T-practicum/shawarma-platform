import pathlib
import subprocess
import unittest


CADDYFILE = pathlib.Path(__file__).resolve().parents[1] / "proxy" / "Caddyfile"
TOKEN = "a" * 43
CUSTOMER = "__Host-shawarma_customer_refresh=" + TOKEN
EMPLOYEE = "__Host-shawarma_employee_refresh=" + TOKEN
COOKIE_ATTRIBUTES = (
    "; Path=/; Max-Age=604800; Expires=Fri, 18 Dec 2026 17:00:00 GMT"
    "; Secure; HttpOnly; SameSite=Strict"
)
MOCK_GATEWAY = f"""
http://:9089 {{
    @customer query cookie=customer
    @employee query cookie=employee
    @mixed query cookie=mixed
    header @customer +Set-Cookie "{CUSTOMER + COOKIE_ATTRIBUTES}"
    header @employee +Set-Cookie "{EMPLOYEE + COOKIE_ATTRIBUTES}"
    header @mixed +Set-Cookie "{CUSTOMER + COOKIE_ATTRIBUTES}"
    header @mixed +Set-Cookie "{EMPLOYEE + COOKIE_ATTRIBUTES}"
    respond "{{header.Cookie}}"
}}
"""

PROBE_GATEWAY = """
get() {
    wget -S -O - --post-data='' --header "Cookie: $2" "http://localhost:8088$1" 2>&1
}
reject() {
    if echo "$result" | grep -Eq "$1"; then
        echo "$result" >&2
        exit 1
    fi
}
session=/integrations/v1/auth/miniapp/session
result=$(get "$session?cookie=customer" "$EMPLOYEE; $CUSTOMER; unrelated=value")
echo "$result" | grep -F "$CUSTOMER" | grep -v 'Set-Cookie:'
echo "$result" | grep -F "Set-Cookie: $CUSTOMER"
reject 'shawarma_employee_refresh|unrelated='

result=$(get "$session?cookie=employee" "$EMPLOYEE")
reject 'Set-Cookie:|shawarma_employee_refresh'

result=$(get "$session?cookie=mixed" "$CUSTOMER")
reject 'Set-Cookie: .*shawarma_employee_refresh'

result=$(get '/integrations/v1/me/bot-channels?cookie=customer' "$CUSTOMER; $EMPLOYEE")
reject 'Set-Cookie:|shawarma_(customer|employee)_refresh'
"""

PROBE_DISABLED_GATEWAY = """
for path in /internal/v1 /internal/v1/order-events /integrations/v1 /integrations/v1/auth/miniapp/session; do
    result=$(wget -S -O /dev/null "http://localhost:8088$path" 2>&1 || true)
    echo "$result" | grep -F "HTTP/1.1 404"
done
"""


class GatewayProxyTest(unittest.TestCase):
    def run_proxy(self, upstream, probe):
        cmd = [
            "docker", "run", "--rm", "-i",
            "-e", "SITE_SCHEME=http", "-e", "SITE_DOMAIN=localhost", "-e", "SITE_PORT=8088",
            "-e", "ACME_EMAIL=test@example.com",
            "-e", "GRAFANA_SCHEME=http", "-e", "GRAFANA_DOMAIN=localhost",
            "-e", "GRAFANA_PORT=8089",
            "-e", f"INTEGRATION_GATEWAY_UPSTREAM={upstream}",
            "-e", f"CUSTOMER={CUSTOMER}", "-e", f"EMPLOYEE={EMPLOYEE}",
            "caddy:2-alpine", "sh", "-ec",
            "cat > /tmp/test.Caddyfile; caddy start --config /tmp/test.Caddyfile --adapter caddyfile >&2;\n"
            + probe,
        ]
        config = CADDYFILE.read_text(encoding="utf-8") + MOCK_GATEWAY
        result = subprocess.run(cmd, input=config, capture_output=True, text=True, timeout=180, check=False)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_gateway_only_receives_and_sets_customer_cookie_on_login(self):
        self.run_proxy("127.0.0.1:9089", PROBE_GATEWAY)

    def test_disabled_gateway_and_service_paths_return_not_found(self):
        self.run_proxy("disabled", PROBE_DISABLED_GATEWAY)


if __name__ == "__main__":
    unittest.main()
