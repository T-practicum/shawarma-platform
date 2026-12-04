# Резервное копирование и восстановление фотографий

Создавайте дамп PostgreSQL и архив тома SeaweedFS в одном окне обслуживания. В томе SeaweedFS лежат и объекты, и метаданные. Храните пару и файл контрольных сумм вне сервера. Параметры подключения к бакету сохраните отдельно от архивов.

## Создание копии

Выполняйте команды в Bash из каталога проекта. Укажите фактический путь к `production.env` и новый каталог копии.

```bash
set -euo pipefail
compose=(docker compose -f compose.server.yaml --env-file /path/to/production.env --profile server)
backup="/path/to/backups/photos-$(date -u +%Y%m%dT%H%M%SZ)"
umask 077
mkdir -p "$backup"
storage_id=$("${compose[@]}" ps -q photo-storage)
test -n "$storage_id"
photo_volume=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}' "$storage_id")
test -n "$photo_volume"

"${compose[@]}" stop app photo-storage
"${compose[@]}" exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$backup/database.dump"
docker run --rm --network none -v "$photo_volume:/data:ro" --entrypoint tar postgres:17-alpine \
  -C /data -czf - . > "$backup/seaweedfs.tar.gz"
(cd "$backup" && sha256sum database.dump seaweedfs.tar.gz > SHA256SUMS)
"${compose[@]}" up -d --wait photo-storage app
```

Если команда завершилась ошибкой после остановки сервисов, восстановите работу командой `up -d --wait photo-storage app` и повторите копирование в новый каталог.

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
docker run --rm --network none -v "$photo_volume:/data:ro" --entrypoint sh postgres:17-alpine \
  -c 'test -z "$(ls -A /data)"'
docker run --rm -i --network none -v "$photo_volume:/data" --entrypoint tar postgres:17-alpine \
  -C /data -xzf - < "$backup/seaweedfs.tar.gz"

"${compose[@]}" up -d --wait db photo-storage
"${compose[@]}" exec -T db sh -c 'pg_restore --exit-on-error --single-transaction -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < "$backup/database.dump"
MEDIA_CLEANUP_ENABLED=false "${compose[@]}" up -d --wait app
```

Сверьте ключи `READY` из `media_assets` с объектами в бакете, включая фото архивных блюд. Откройте действующие ссылки из карточек по HTTP и на тестовой карточке проверьте замену и снятие обложки. После проверки запустите приложение с обычным режимом очистки.
