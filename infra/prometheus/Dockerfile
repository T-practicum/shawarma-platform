FROM prom/prometheus:v3.4.1

# Конфиг и доменные правила алертов входят в образ и проверяются при сборке.
COPY prometheus.yml /etc/prometheus/prometheus.yml
COPY rules/ /etc/prometheus/rules/

RUN /bin/promtool check config /etc/prometheus/prometheus.yml \
	&& /bin/promtool check rules /etc/prometheus/rules/*.yml
