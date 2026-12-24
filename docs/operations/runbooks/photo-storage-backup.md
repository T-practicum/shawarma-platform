# Резервное копирование и восстановление фотографий

Создавайте дамп PostgreSQL и архив тома SeaweedFS в одном окне обслуживания. В томе SeaweedFS лежат и объекты, и метаданные. Храните пару и файл контрольных сумм вне сервера. Параметры подключения к бакету сохраните отдельно от архивов.

## Создание копии

Выполняйте команды в Bash из каталога проекта. Укажите фактический путь к `production.env` и новый каталог копии.

```bash
set -euo pipefail
compose=(docker compose -f compose.server.yaml --env-file /path/to/production.env --profile server)
backup="/path/to/backups/photos-$(date -u +%Y%m%dT%H%M%SZ)"
umask 077
mkdir "$backup"
storage_id=$("${compose[@]}" ps -q photo-storage)
test -n "$storage_id"
photo_volume=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}' "$storage_id")
test -n "$photo_volume"

gateway_running=$("${compose[@]}" ps --services --status running | awk '$0=="bots-gateway"')
gateway_db=$("${compose[@]}" exec -T db sh -c 'psql -XAt -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT EXISTS (SELECT FROM pg_database WHERE datname='bots_gateway');
SQL
)
if [[ -n "$gateway_running" ]]; then
  test "$gateway_db" = t
  "${compose[@]}" stop bots-gateway
fi
"${compose[@]}" stop app photo-storage
"${compose[@]}" exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$backup/database.dump"
files=(database.dump seaweedfs.tar.gz)
if [[ "$gateway_db" = t ]]; then
  "${compose[@]}" exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d bots_gateway' > "$backup/bots_gateway.dump"
  files+=(bots_gateway.dump)
fi
docker run --rm --network none -v "$photo_volume:/data:ro" --entrypoint tar postgres:17.12-alpine \
  -C /data -czf - . > "$backup/seaweedfs.tar.gz"
(cd "$backup" && sha256sum "${files[@]}" > SHA256SUMS)
"${compose[@]}" up -d --wait photo-storage app
if [[ -n "$gateway_running" ]]; then "${compose[@]}" start bots-gateway; fi
```

Если копирование прервалось, выполните последние две команды запуска и повторите в новом каталоге.
Пока идут дампы, оба приложения и остальные источники записи в эти БД должны быть остановлены.
База шлюза включается в комплект даже при временном отключении ботов. Сохраните комплект
в защищённом внешнем хранилище. Проверьте, что при наличии gateway в нём три файла данных.

## Восстановление

Используйте отдельный проект Compose с пустыми томами и свободными портами. В окружении укажите исходное имя БД и бакета, рабочие ключи и версию приложения, совместимую с дампом. Подготовьте нужный образ приложения перед запуском.

```bash
set -euo pipefail
compose=(docker compose -p shawarma-photo-restore -f compose.server.yaml --env-file /path/to/restore.env --profile server)
backup="/path/to/backups/photos-YYYYMMDDTHHMMSSZ"
(cd "$backup" && sha256sum -c SHA256SUMS)

"${compose[@]}" create photo-storage
storage_id=$("${compose[@]}" ps --all -q photo-storage)
test -n "$storage_id"
photo_volume=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}' "$storage_id")
test -n "$photo_volume"
docker run --rm --network none -v "$photo_volume:/data:ro" --entrypoint sh postgres:17.12-alpine \
  -c 'test -z "$(ls -A /data)"'
docker run --rm -i --network none -v "$photo_volume:/data" --entrypoint tar postgres:17.12-alpine \
  -C /data -xzf - < "$backup/seaweedfs.tar.gz"

"${compose[@]}" up -d --wait db photo-storage
"${compose[@]}" exec -T db sh -c 'pg_restore --exit-on-error --single-transaction -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < "$backup/database.dump"
if grep -q '  bots_gateway.dump$' "$backup/SHA256SUMS"; then
  # В restore.env задайте отдельный GATEWAY_DB_PASSWORD и BOTS_COMPOSE_PROFILE=server.
  "${compose[@]}" run --rm --no-deps bots-db-init
  "${compose[@]}" exec -T db sh -c 'pg_restore --exit-on-error --single-transaction -U "$POSTGRES_USER" -d bots_gateway' \
    < "$backup/bots_gateway.dump"
  "${compose[@]}" exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d bots_gateway' <<'SQL'
UPDATE delivery_control SET paused=true WHERE singleton;
SELECT paused FROM delivery_control;
SELECT state, count(*) FROM deliveries GROUP BY state;
SQL
fi
MEDIA_CLEANUP_ENABLED=false "${compose[@]}" up -d --wait app
```

Сверьте ключи `READY` из `media_assets` с объектами в бакете, включая фото архивных блюд. Откройте действующие ссылки из карточек по HTTP и на тестовой карточке проверьте замену и снятие обложки. После проверки запустите приложение с обычным режимом очистки.

Для проверки восстановления шлюза используйте тестовые реквизиты без доступа к рабочим ботам.
Проверьте наличие одной строки с `paused=true`, число маршрутов и подписок, сверку ленты с платформой
и ожидающие задания. На рабочем восстановлении перед снятием паузы учтите возможные отправки
между моментом копии и отказом. Порядок возобновления описан в [README gateway](../../../services/bots-gateway/README.md).
