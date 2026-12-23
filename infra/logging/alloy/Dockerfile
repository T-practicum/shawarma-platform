FROM grafana/alloy:v1.21.0
# куда покласть маленький бинарник wget
COPY --from=busybox:1.37.0-musl /bin/busybox /bin/wget
# куда покласть конфиг
COPY config.alloy /etc/alloy/config.alloy
# команда запуска
CMD ["run", "--storage.path=/var/lib/alloy/data", "--disable-reporting", "/etc/alloy/config.alloy"]
