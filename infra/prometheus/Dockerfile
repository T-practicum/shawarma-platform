FROM prom/prometheus:v3.4.1

# Конфиг и правила алертов входят в образ и проверяются при сборке.
COPY prometheus.yml /etc/prometheus/prometheus.yml
COPY alerts.yml /etc/prometheus/alerts.yml

RUN /bin/promtool check config /etc/prometheus/prometheus.yml \
	&& /bin/promtool check rules /etc/prometheus/alerts.yml
