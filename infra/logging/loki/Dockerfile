FROM grafana/loki:3.7.3
COPY --from=busybox:1.37.0-musl /bin/busybox /bin/wget
COPY loki.yaml /etc/loki/loki.yaml
CMD ["-config.file=/etc/loki/loki.yaml"]
