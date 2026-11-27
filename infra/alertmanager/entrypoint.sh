#!/bin/sh
# -e: остановить скрипт при любой ошибке; -u: ошибка при обращении к незаданной переменной.
set -eu

CONFIG_FILE="/tmp/alertmanager.yml"

# ${VAR:-} безопасно возвращает пустую строку, если переменная не задана (нужно из-за set -u).
# За один проход выбираем имя получателя для route и сразу собираем его YAML-блок для receivers.
# Если URL не передан (например, локально), используется «null», чтобы Alertmanager запустился без ошибок.
DEFAULT_RECEIVER="null"
WATCHDOG_RECEIVER="null"
EXTRA_RECEIVERS=""

if [ -n "${GRAFANA_IRM_WEBHOOK_URL:-}" ]; then
  DEFAULT_RECEIVER="grafana_irm"
  EXTRA_RECEIVERS="${EXTRA_RECEIVERS}
  - name: 'grafana_irm'
    webhook_configs:
      - url: '${GRAFANA_IRM_WEBHOOK_URL}'
        send_resolved: true
        max_alerts: 100"
fi

if [ -n "${DMS_WEBHOOK_URL:-}" ]; then
  WATCHDOG_RECEIVER="deadmansswitch"
  EXTRA_RECEIVERS="${EXTRA_RECEIVERS}
  - name: 'deadmansswitch'
    webhook_configs:
      - url: '${DMS_WEBHOOK_URL}'
        send_resolved: false"
fi

# Here-doc (<<EOF ... EOF) целиком записывает итоговый конфиг в /tmp/alertmanager.yml за один раз.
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
    # Отдельный маршрут для Watchdog: шлёт пульс каждые 5 минут только в DMS, не засоряя обычные алерты.
    - matchers:
        - alertname = "Watchdog"
      receiver: '${WATCHDOG_RECEIVER}'
      group_wait: 0s
      group_interval: 5m
      repeat_interval: 5m

# Если по одному alertname одновременно горят critical и warning, warning подавляется.
# Пример: при критической ошибке БД не придёт лишнее предупреждение с тем же именем.
inhibit_rules:
  - source_matchers:
      - severity = "critical"
    target_matchers:
      - severity = "warning"
    equal: ['alertname']

receivers:
  - name: 'null'${EXTRA_RECEIVERS}
EOF

# ${1:-} — первый аргумент запуска скрипта (или пустая строка, если аргументов нет, чтобы set -u не упал).
# Пример: CI запускает «entrypoint.sh --validate-only» → проверяем конфиг через amtool и выходим без старта сервера.
if [ "${1:-}" = "--validate-only" ]; then
  /bin/amtool check-config "$CONFIG_FILE"
  rm -f "$CONFIG_FILE"
  exit 0
fi

# exec заменяет shell-процесс на alertmanager, чтобы Docker корректно передавал сигнал остановки SIGTERM.
exec /bin/alertmanager \
  --config.file="$CONFIG_FILE" \
  --storage.path=/alertmanager \
  "$@"
