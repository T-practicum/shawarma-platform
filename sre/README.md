# Дедлайн 1

## Запуск на чистой машине

1. Установите Docker Engine с Compose v2.20+ либо Docker Desktop. На Windows включите WSL 2 и Linux containers. Запустите Docker и дождитесь готовности Engine. Для первого запуска нужен доступ к Docker Hub; JDK и Python на машине не нужны.
2. Склонируйте репозиторий и откройте терминал в его корне.
3. Создайте локальный файл настроек и замените пример пароля. Он не должен попадать в Git.

PowerShell:

```powershell
Copy-Item sre/.env.example sre/.env
notepad sre/.env
./sre/stand.ps1 start
./sre/stand.ps1 status
Invoke-RestMethod http://localhost:8080/actuator/health/readiness
./sre/stand.ps1 stop
```

Linux/macOS или Git Bash:

```bash
cp sre/.env.example sre/.env
# Отредактируйте sre/.env: задайте свой DB_PASSWORD.
bash sre/start.sh
curl --fail http://localhost:8080/actuator/health/readiness
bash sre/stop.sh
```

`start` ожидает готовности обоих контейнеров до 180 секунд. Если APP_PORT изменён, используйте его вместо 8080 в адресах. Остановка сохраняет данные в именованном томе. Скрипты работают независимо от текущей папки. В PowerShell при блокировке скриптов политикой организации используйте команды Docker ниже, без изменения системной политики.

Прямые команды из корня репозитория:

```bash
docker compose --env-file sre/.env -f sre/compose.yaml config --quiet
docker compose --env-file sre/.env -f sre/compose.yaml up -d --build --wait --wait-timeout 180
docker compose --env-file sre/.env -f sre/compose.yaml ps
docker compose --env-file sre/.env -f sre/compose.yaml logs --tail 100
docker compose --env-file sre/.env -f sre/compose.yaml down
```

## Проверка стенда

После запуска `/` возвращает имя заглушки; liveness и readiness должны вернуть HTTP 200 и `status: UP`. Проверка SQL отдельно подтверждает имя БД и пользователя:

```bash
docker compose --env-file sre/.env -f sre/compose.yaml exec db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT current_database(), current_user;"'
docker compose --env-file sre/.env -f sre/compose.yaml stop db
curl -i http://localhost:8080/actuator/health/readiness
curl -i http://localhost:8080/actuator/health/liveness
docker compose --env-file sre/.env -f sre/compose.yaml start db
```

При остановленной БД readiness должна вернуть 503, liveness — 200. После возврата БД readiness восстанавливается. У заглушки readiness проверяет только TCP-доступность БД, без аутентификации и SQL; `pg_isready` проверяет готовность PostgreSQL. Проверка SQL выше локальная; при замене заглушки потребуется SELECT 1 через пул приложения.

## Если запуск не удался

- Ошибка соединения с Docker API: запустите Docker Engine/Desktop, проверьте `docker info` и Linux containers.
- Порт занят: измените APP_PORT или DB_PORT в sre/.env. Внутренние порты остаются 8080 и 5432.
- Не загружается образ: проверьте интернет и доступ к Docker Hub.
- Контейнер unhealthy: посмотрите `logs` и `docker compose --env-file sre/.env -f sre/compose.yaml ps`.
- Изменение DB_NAME/DB_USER/DB_PASSWORD не обновляет существующий кластер: переменные инициализируют только пустой том. Для сохранения данных меняйте пользователя через SQL. Для полного сброса одноразовых учебных данных можно вручную выполнить `docker compose --env-file sre/.env -f sre/compose.yaml down -v`: это удалит БД без возможности отмены.

## Состав материалов

- [Договорённости с Backend](backend-contract.md): принятые настройки и дальнейшее подключение Spring Boot.
- [Схема компонентов](architecture.md): сеть, порты и хранение данных.
- [Результат проверки и соответствие заданию](verification.md).
- `compose.yaml`, `stub/`: запускаемый стенд.
- `.env.example`, `start.sh`, `stop.sh`, `stand.ps1`: настройки и управление.

Решения опираются на официальные описания [порядка запуска Compose](https://docs.docker.com/compose/how-tos/startup-order/) и [образа PostgreSQL](https://hub.docker.com/_/postgres). Версии образов зафиксированы по веткам (17-alpine и 3.13-alpine); patch-обновления могут менять содержимое. Это учебный локальный стенд, а фиксация digest и production-развёртывание относятся к следующим этапам.
