# SRE

Приложение — монолит. Локальный стенд пока запускает PostgreSQL и Python-заглушку (`infra/stub/`) вместо Java-приложения. Настройки будущего мониторинга находятся в `infra/`.

## Требования дедлайна 2

- [ ] Развернуть серверный стенд с приложением и PostgreSQL.
- [ ] Подготовить диаграмму серверного развёртывания монолита — первый приоритет.
  - [x] Описать текущую локальную схему ниже.
- [x] Добавить [Makefile](../../Makefile) для запуска, остановки, сборки и проверок.
- [ ] Подключить линтер.
- [ ] Сделать multi-stage Docker-сборку Java-приложения. Текущий Dockerfile одноэтапный, для заглушки.
- [ ] Настроить uptime в Grafana или другом инструменте и Dead Man’s Switch — уведомление при исчезновении регулярного контрольного сигнала.
- [ ] Собирать технические и бизнес-метрики: четыре золотых сигнала (задержка, трафик, ошибки, насыщение), RED (частота, ошибки, длительность), USE (использование, насыщение, ошибки ресурсов; можно для БД).
- [ ] Подготовить графики, алерты по метрикам и проверить доставку уведомлений.
- [ ] Настроить полезное логирование приложения, сбор и просмотр логов (предлагаю через Grafana Loki).
- [ ] Обеспечить качество и стабильность: сборка/тесты Java, корректные health checks, проверка отказа БД и восстановления.
  - [x] Описать health-контракт и проверить ответы заглушки с mock-соединением к БД.
- [ ] Написать runbook’и: расположение компонентов, диагностика сбоев и восстановление.

Необязательно: балансировщик или разделение на сервисы с единой БД. Конкретный линтер, бизнес-метрики и пороги алертов согласуются с командой.

## Текущая схема

```mermaid
flowchart LR
    user[Браузер или curl] -->|localhost:8080| app[HTTP-заглушка :8080]
    host[IDE или psql] -->|localhost:5432| db[PostgreSQL :5432]
    app -->|db:5432, PostgreSQL-readiness| db
    db --> volume[(postgres_data)]
```

Приложение и БД находятся в сети Compose `shawarma-sre_default`. Порты опубликованы только на `127.0.0.1`; внутри контейнеров адрес БД — `db:5432`. БД хранится в именованном томе. `app` запускается после успешного healthcheck БД; статус unhealthy сам по себе не перезапускает контейнер.

## Настройки и запуск

Быстрый старт через Make и прямые команды Gradle приведены в [корневом README](../../README.md#быстрый-старт). Здесь — конфигурация стенда, прямые команды Compose и диагностика. Для первого запуска нужен доступ к Docker Hub; `make up` ждёт готовности контейнеров до 180 секунд.

| Переменная | Значение |
|---|---|
| `APP_PORT` | HTTP-порт хоста, по умолчанию 8080 |
| `DB_PORT` | Порт БД на хосте, по умолчанию 5432 |
| `DB_NAME`, `DB_USER` | По умолчанию `shawarma` |
| `DB_PASSWORD` | Каждый задаёт локально; в шаблоне пусто |

Без Make создайте `.env` из `.env.example` (`cp` в Bash, `Copy-Item` в PowerShell), задайте пароль и используйте Compose напрямую:

```bash
docker compose --env-file .env -f docker-compose.yaml config --quiet
docker compose --env-file .env -f docker-compose.yaml up -d --build --wait --wait-timeout 180
docker compose --env-file .env -f docker-compose.yaml logs --tail 100
docker compose --env-file .env -f docker-compose.yaml down
```

## Проверки и подключение Backend

| Endpoint | Ожидаемое поведение |
|---|---|
| `/actuator/health/liveness` | 200 UP, независимо от БД |
| `/actuator/health/readiness` | 200 UP при готовой БД, 503 DOWN при отказе |
| `/actuator/health` | Общая диагностика: 200 UP / 503 DOWN |

```bash
curl --fail http://localhost:8080/actuator/health/readiness
make check-stub
# SQL-проверка (команда для Bash):
docker compose --env-file .env -f docker-compose.yaml exec db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT current_database(), current_user;"'
```

`make check-stub` требует Python 3 и проверяет ответы заглушки с mock-объектами; `make test` запускает Java-тесты через Gradle, но самих Java-тестов пока нет. После переноса прошли десять проверок заглушки, проверка конфигурации Compose и `make init` (права `.env` — `0600`, существующий файл сохраняется). В отдельном временном Compose-проекте проверены сборка образа, запуск контейнеров, SQL-запрос, отказ PostgreSQL (readiness 503, liveness 200) и восстановление readiness до 200. Проверка `make build` остановилась из-за локальной Java 8; проекту требуется JDK 25. Серверный деплой не проверялся.

Readiness заглушки отправляет [PostgreSQL SSLRequest](https://www.postgresql.org/docs/current/protocol-flow.html#PROTOCOL-FLOW-SSL) и требует ответ сервера: одного TCP-соединения оказалось недостаточно для обнаружения остановленной БД в проверенном Docker-окружении. Это проверка протокола, без аутентификации и SQL; после подключения Java нужна проверка через настоящий DataSource.

Для подключения настоящего Backend:

- Заменить заглушку Java-приложением и multi-stage Dockerfile. В Compose передать `SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/shawarma`, `SPRING_DATASOURCE_USERNAME` и `SPRING_DATASOURCE_PASSWORD` из настроек БД; при другом `DB_NAME` изменить URL. С хоста использовать `localhost` и внешний `DB_PORT`. Spring Boot сам не читает `.env`.
- Удалить исключение `DataSourceAutoConfiguration`, подключить Actuator и миграции. В прежнем контракте указан Flyway; окончательный выбор согласовать с Backend. SQL-миграции пишет Backend, `ddl-auto=validate` — после их появления.
- Для readiness включить `readinessState,db`, для liveness — только `livenessState`; скрыть детали health. Проверить БД через настоящий DataSource.
- При отдельном запуске Java освободить порт 8080: остановить заглушку через `docker compose --env-file .env -f docker-compose.yaml stop app` либо изменить её `APP_PORT`.

При проблемах сначала проверьте `docker info`, `make status` и `make logs`. При занятом порте измените `APP_PORT`/`DB_PORT`. Изменение учётных данных в `.env` не меняет уже созданный кластер PostgreSQL: его настройки обновляются отдельно через SQL.
