FROM prom/alertmanager:v0.28.1

USER root
COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod +x /usr/local/bin/entrypoint.sh

USER nobody
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
