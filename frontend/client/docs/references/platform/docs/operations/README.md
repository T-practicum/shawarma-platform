# SRE

## Дедлайн 1

- [x] Согласовать с Backend запуск, PostgreSQL и переменные окружения.
- [x] Поднять Docker Compose с приложением и PostgreSQL.
- [x] Добавить `.env.example` без секретов.
- [x] Подготовить команды запуска и остановки стенда.
- [x] Написать инструкцию по локальному запуску.

## Дедлайн 2

- [x] Добавить Makefile для запуска, остановки, сборки и проверок.
- [x] Сделать multi-stage Docker-сборку приложения.
- [x] Настроить запуск Java без root и передачу сигналов остановки.
- [x] Обеспечить хранение секретов вне Git.
- [x] Настроить liveness и readiness с проверкой подключения к БД.
- [x] Добавить воспроизводимую команду `make ci`.
- [x] Подключить запуск Java-тестов с Testcontainers в CI.
- [x] Проверять Docker-образ, миграции и схему на отдельном Compose-стенде.
- [x] Добавить workflow GitHub Actions со сборкой и проверками.
- [x] Настроить сохранение отчётов и логов CI, очистку тестовых ресурсов.
- [x] Подтвердить успешный запуск workflow на GitHub: [CI на develop, 15.11.2026](https://github.com/T-practicum/shawarma-platform/actions/runs/43729685151).
- [x] Развернуть серверный стенд.
- [x] Подготовить диаграмму серверного развёртывания.
- [ ] Настроить внешний uptime-контроль и Dead Man’s Switch.
- [x] Подключить технические метрики приложения, БД, хоста и контейнеров.
- [ ] Согласовать с Backend и QA бизнес-метрики и пороги алертов (черновик: [metrics.md](metrics.md)).
- [x] Подключить бизнес-метрики ([metrics.md](metrics.md)).
- [x] Подготовить графики: uptime, четыре золотых сигнала, RED и USE.
- [x] Настроить алерты по метрикам.
- [ ] Проверить доставку уведомлений об отказе и восстановлении.
- [ ] Настроить полезное логирование приложения, сбор и просмотр логов.
- [ ] Написать runbook’и: компоненты, диагностика и восстановление (первое размещение: [runbooks/first-deploy.md](runbooks/first-deploy.md), обновление `.env`: [runbooks/update-env.md](runbooks/update-env.md)).

## Дедлайн 3

- [ ] Подготовить стабильный стенд для демонстрации.
- [ ] Актуализировать документацию по сборке, запуску и развёртыванию.

## Дополнительные задачи

- [ ] Добавить балансировщик или разделение на сервисы с общей БД.
- [x] Добавить `restart: unless-stopped` для Java и PostgreSQL.
- [x] Добавить проверку отказа и восстановления БД без перезапуска Java.
- [x] Ограничить ожидание соединения и его проверку в HikariCP.
- [x] Добавить защиту существующих SQL-миграций от изменения, удаления и переименования.
- [x] Добавить тесты защиты истории SQL-миграций.
- [ ] Подключить линтер.
- [ ] Добавить ИИ PR ревью

## Локальная схема

`make dev` запускает Spring Boot и Vite на хосте, PostgreSQL — в Docker.
`make up` запускает все сервисы в Docker из `compose.server.yaml` с профилем `local`.
Локальный Caddy принимает запросы на `http://127.0.0.1:8088` и направляет их в клиентский сайт, админку и API.

```mermaid
flowchart LR
    user[Браузер] -->|127.0.0.1:5174| client[Клиентский веб / Vite]
    user -->|127.0.0.1:5173| admin[Админка / Vite]
    client -->|/api/v1/ в режиме dev| app[Spring Boot / JDK 25 :8080]
    admin -->|/api/v1/ в режиме dev| app
    host[IDE или psql] -->|127.0.0.1:5432| db[PostgreSQL 17 :5432]
    app -->|127.0.0.1:5432 / JDBC| db
    db --> volume[(postgres_data)]
```

### Хранилище фотографий

Клиент получает снимки по относительному адресу `/api/v1/media/{id}`. Задача очистки каждые пять минут обрабатывает до 50 снятых обложек и отдельно помечает до 50 загрузок, которые ожидают привязки больше часа. Между пометкой и удалением проходит минимум пять минут. Для остановки задачи задайте `MEDIA_CLEANUP_ENABLED=false`. [Резервное копирование и восстановление](runbooks/photo-storage-backup.md)

`make init` добавляет локальные параметры SeaweedFS и генерирует ключ приложения. После этого `make backend` и `make dev` поднимают PostgreSQL и `photo-storage`, а Spring подключается к S3 через опубликованный на `127.0.0.1` порт. В `make up` Spring обращается к `http://photo-storage:8333` по отдельной сети Compose. Файлы и метаданные SeaweedFS сохраняются в томе `photo_storage_data`.

Для включения на сервере добавьте в `production.env` `MEDIA_S3_COMPOSE_PROFILE=server`, `MEDIA_S3_ENDPOINT=http://photo-storage:8333`, имя бакета `MEDIA_S3_BUCKET` и отдельные `MEDIA_S3_ACCESS_KEY` / `MEDIA_S3_SECRET_KEY`. Например, ключ и секрет можно сгенерировать с помощью `openssl rand -hex 12` и `openssl rand -hex 32`. Compose запускает SeaweedFS, при старте создаётся приватный бакет. Приложение получает право чтения и записи только в этот бакет. Порт S3 привязан к loopback, а служебные компоненты SeaweedFS находятся в отдельной сети с приложением. Пустой `MEDIA_S3_ENDPOINT` отключает загрузку фотографий. При неполной конфигурации S3 приложение запускается, пишет предупреждение в журнал и возвращает `503 PHOTO_STORAGE_UNAVAILABLE` при попытке загрузки.

## Схема проверки миграций в CI

```mermaid
flowchart TD
    baseline[Исходный Git-коммит] --> history{Старые SQL сохранены без изменений?}
    sql[Текущие SQL-миграции] --> history
    history -->|Нет: изменены, удалены или переименованы| fail[CI завершается с ошибкой]
    history -->|Да| tests[Java-тесты с PostgreSQL и Liquibase]
    tests --> image[Сборка runtime-образа]
    image --> empty[Отдельная пустая PostgreSQL]
    empty --> app[Запуск приложения]
    changelog[Master-changelog] --> liquibase[Liquibase применяет миграции]
    app --> liquibase
    liquibase --> journal[(DATABASECHANGELOG: применённые changeset-ы)]
    journal --> validate[Hibernate проверяет схему JPA]
    validate --> schema{Все ожидаемые таблицы есть, dev-миграции не применены?}
    schema -->|Нет| fail
    schema -->|Да| health[Далее: health и отказ / восстановление БД]
```

## Схема серверного развёртывания

На схеме показан профиль `server` из общего `compose.server.yaml`. Workflow CD
получает тот же коммит `main`, который прошёл CI, и собирает из него образы приложения, фронтендов, прокси и стека мониторинга.
Адреса и порядок проверки внешнего доступа описаны в [разделе CI/CD](../../README.md#cicd).

```mermaid
flowchart TD
    main["Push в main<br/>бэкенд + оба импорта frontend"] --> ci["GitHub Actions CI<br/>Java, миграции, Compose, Caddy, мониторинг и два фронтенда"]
    ci -->|"Все проверки прошли"| runner
    browser["Браузер / curl"] -->|"HTTPS shawarma.mooo.com"| caddy
    browser -->|"HTTPS grafana-shawarma.mooo.com"| caddy
    acme["Центр сертификации"] -->|"ACME HTTP-01 :80"| caddy

    subgraph server["Сервер — пользователь проекта, rootless Docker"]
        runner["Self-hosted runner / CD"] -->|"compose build → compose up --wait"| stack
        deployenv["Серверный env-файл вне checkout"] -->|"DEPLOY_ENV_FILE → COMPOSE_ENV_FILES"| runner
        subgraph stack["compose.server.yaml · профиль server"]
            caddy["Caddy · публичные :80 и :443"] -->|"/api/v1/*, Swagger, health"| app["Spring Boot · app:8080"]
            app -->|"JDBC"| db["PostgreSQL · db:5432"]
            db --> pgdata[("postgres_data")]
            caddy --> tlsdata[("caddy_data / caddy_config")]
            caddy -->|"/admin/* · снимает префикс"| admin["Админка · admin:80"]
            caddy -->|"Остальные маршруты сайта"| client["Клиентский сайт · client:80"]
            caddy -->|"grafana-shawarma.mooo.com"| grafana["Grafana · grafana:3000"]
            grafana --> prom["Prometheus · prometheus:9090"]
            prom -->|"/actuator/prometheus"| app
            prom -->|":9187"| pgexp["postgres-exporter"]
            pgexp -->|"SQL"| db
            prom -->|":9100"| nodeexp["node-exporter · хост"]
            prom -->|":8080"| cadvisor["cAdvisor · Docker-контейнеры"]
            prom -->|"алерты"| alertmgr["Alertmanager · alertmanager:9093"]
            alertmgr -.->|"Grafana Cloud IRM / DMS"| ext["Внешние уведомления"]
        end
    end
```
