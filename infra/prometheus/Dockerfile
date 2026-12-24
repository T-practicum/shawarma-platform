FROM prom/prometheus:v3.4.1

USER root
# Конфиг, правила алертов и все профили целей входят в образ и проверяются при сборке.
COPY prometheus.yml /etc/prometheus/prometheus.yml
COPY rules/ /etc/prometheus/rules/
COPY targets/ /etc/prometheus/targets/
COPY entrypoint.sh /usr/local/bin/entrypoint.sh

RUN chmod +x /usr/local/bin/entrypoint.sh \
	&& /bin/promtool check config /etc/prometheus/prometheus.yml \
	&& /bin/promtool check rules /etc/prometheus/rules/*.yml

USER nobody
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
