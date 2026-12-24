#!/bin/sh
set -eu

CONFIG_FILE="/tmp/alertmanager.yml"
DEFAULT_RECEIVER="null"
WATCHDOG_RECEIVER="null"
EXTRA_RECEIVERS=""

add_webhook() {
  name="$1"
  url="$2"
  send_resolved="$3"
  max_alerts_line="${4:-}"
  EXTRA_RECEIVERS="${EXTRA_RECEIVERS}
  - name: '${name}'
    webhook_configs:
      - url: '${url}'
        send_resolved: ${send_resolved}${max_alerts_line}"
}

if [ -n "${GRAFANA_IRM_WEBHOOK_URL:-}" ]; then
  DEFAULT_RECEIVER="grafana_irm"
  add_webhook "grafana_irm" "$GRAFANA_IRM_WEBHOOK_URL" "true" "
        max_alerts: 100"
fi

if [ -n "${DMS_WEBHOOK_URL:-}" ]; then
  WATCHDOG_RECEIVER="deadmansswitch"
  add_webhook "deadmansswitch" "$DMS_WEBHOOK_URL" "false"
fi

cat > "$CONFIG_FILE" <<EOF
global:
  resolve_timeout: 5m

route:
  receiver: '${DEFAULT_RECEIVER}'
  group_by: ['alertname', 'severity']
  group_wait: 30s
  group_interval: 5m
  repeat_interval: 4h
  routes:
    - matchers:
        - alertname = "Watchdog"
      receiver: '${WATCHDOG_RECEIVER}'
      group_wait: 0s
      group_interval: 5m
      repeat_interval: 5m

inhibit_rules:
  - source_matchers: [severity = "critical"]
    target_matchers: [severity = "warning"]
    equal: ['alertname']
  - source_matchers: [alertname = "LowDiskSpace", severity = "critical"]
    target_matchers: [alertname = "LowDiskSpaceWarning", severity = "warning"]
    equal: ['resource']

receivers:
  - name: 'null'${EXTRA_RECEIVERS}
EOF

if [ "${1:-}" = "--validate-only" ]; then
  /bin/amtool check-config "$CONFIG_FILE"
  rm -f "$CONFIG_FILE"
  exit 0
fi

exec /bin/alertmanager --config.file="$CONFIG_FILE" --storage.path=/alertmanager "$@"
