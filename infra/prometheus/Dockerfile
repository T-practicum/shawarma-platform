FROM prom/prometheus:v3.4.1
ARG BOTS_COMPOSE_PROFILE=bots

# Конфиг и доменные правила алертов входят в образ и проверяются при сборке.
COPY prometheus.yml /etc/prometheus/prometheus.yml
COPY rules/ /etc/prometheus/rules/
COPY targets/${BOTS_COMPOSE_PROFILE}.json /etc/prometheus/bots.json

RUN /bin/promtool check config /etc/prometheus/prometheus.yml \
	&& /bin/promtool check rules /etc/prometheus/rules/*.yml
