FROM grafana/grafana:11.6.1

# Источник данных и дашборды поставляются вместе с образом вне постоянного тома /var/lib/grafana.
# provisioning/ содержит конфиги источников данных и дашбордов
# dashboards/ — JSON-дашборды.

COPY provisioning/ /etc/grafana/provisioning/
COPY dashboards/ /etc/grafana/dashboards/
