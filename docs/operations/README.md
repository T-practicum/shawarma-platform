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
- [x] Настроить внешний uptime-контроль и Dead Man’s Switch.
- [x] Подключить технические метрики приложения, БД, хоста и контейнеров.
- [x] Согласовать с Backend и QA бизнес-метрики и пороги алертов ([metrics.md](metrics.md)).
- [x] Подключить бизнес-метрики ([metrics.md](metrics.md)).
- [x] Подготовить графики: uptime, четыре золотых сигнала, RED и USE.
- [x] Настроить алерты по метрикам.
- [x] Проверить доставку уведомлений об отказе и восстановлении.
- [x] Настроить полезное логирование приложения, сбор и просмотр логов.
- [x] Написать runbook ([алерты](runbooks/alerts.md), [доставка уведомлений](grafana.md), [развёртывание](runbooks/first-deploy.md)).

## Дедлайн 3

- [ ] Подготовить стабильный стенд для демонстрации.
- [x] Актуализировать документацию по сборке, запуску и развёртыванию.

## Дополнительные задачи

- [ ] Добавить балансировщик или разделение на сервисы с общей БД.
- [x] Добавить `restart: unless-stopped` для Java и PostgreSQL.
- [x] Добавить проверку отказа и восстановления БД без перезапуска Java.
- [x] Ограничить ожидание соединения и его проверку в HikariCP.
- [x] Добавить защиту существующих SQL-миграций от изменения, удаления и переименования.
- [x] Добавить тесты защиты истории SQL-миграций.
- [x] Описать внешнюю инфраструктуру (Cloudflare DNS, Grafana Cloud IRM и Synthetic Monitoring, state в Cloudflare R2) через Terraform (GitOps).
- [x] Автоматизировать провижининг VPS и генерацию `production.env` из Infisical через Ansible.
- [ ] Подключить линтер.
- [ ] Добавить ИИ PR ревью

## Локальная схема

`make dev` запускает Spring Boot и Vite на хосте, а PostgreSQL и SeaweedFS (`photo-storage`) — в Docker.
`make up` запускает все сервисы в Docker из `compose.server.yaml` с профилем `local` (включая хранилище фотографий, стек мониторинга и сбор логов в Loki через Alloy).
Локальный Caddy принимает запросы на `http://127.0.0.1:8088` и направляет их в клиентский сайт, админку и API; локальная Grafana (4 дашборда в папке **Shawarma**) доступна на `http://127.0.0.1:8089`.

```mermaid
flowchart LR
    user["Браузер"] -->|"127.0.0.1:5174"| client["Клиентский веб / Vite"]
    user -->|"127.0.0.1:5173"| admin["Админка / Vite"]
    client -->|"/api/v1/ в режиме dev"| app["Spring Boot / JDK 25 :8080"]
    admin -->|"/api/v1/ в режиме dev"| app
    host["IDE или psql"] -->|"127.0.0.1:5432"| db["PostgreSQL 17 :5432"]
    app -->|"127.0.0.1:5432 / JDBC"| db
    app -->|"127.0.0.1:8333 / S3"| s3["SeaweedFS · photo-storage :8333"]
    db --> volume[("postgres_data")]
    s3 --> s3data[("photo_storage_data")]
```

### Хранилище фотографий

Клиент получает снимки по относительному адресу `/api/v1/media/{id}`. Задача очистки каждые пять минут обрабатывает до 50 снятых обложек и отдельно помечает до 50 загрузок, которые ожидают привязки больше часа. Между пометкой и удалением проходит минимум пять минут. Для остановки задачи задайте `MEDIA_CLEANUP_ENABLED=false`. [Резервное копирование и восстановление](runbooks/photo-storage-backup.md).

`make init` добавляет локальные параметры SeaweedFS и генерирует ключ приложения. После этого `make backend` и `make dev` поднимают PostgreSQL и `photo-storage`, а Spring подключается к S3 через опубликованный на `127.0.0.1` порт. В `make up` Spring обращается к `http://photo-storage:8333` по отдельной сети Compose. Файлы и метаданные SeaweedFS сохраняются в томе `photo_storage_data`.

На сервере параметры SeaweedFS (`MEDIA_S3_COMPOSE_PROFILE=server`, `MEDIA_S3_ENDPOINT=http://photo-storage:8333`, бакет `shawarma-photos`) заданы в `infra/ansible/group_vars/prod.yml`, а ключи `MEDIA_S3_ACCESS_KEY` и `MEDIA_S3_SECRET_KEY` подтягиваются Ansible из Infisical (`/app`) при генерации `production.env`. При ручном размещении без Ansible те же переменные задаются напрямую в `production.env`. Compose запускает SeaweedFS и при старте создаёт приватный бакет; приложение получает право чтения и записи только в него. Порт S3 привязан к loopback, а служебные компоненты SeaweedFS находятся в отдельной сети с приложением. Пустой `MEDIA_S3_ENDPOINT` отключает загрузку фотографий. При неполной конфигурации S3 приложение запускается, пишет предупреждение в журнал и возвращает `503 PHOTO_STORAGE_UNAVAILABLE` при попытке загрузки.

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

Внешняя инфраструктура описывается декларативно через **Terraform** (`infra/terraform/`, state в Cloudflare R2): он управляет `A`-записями в Cloudflare DNS, интеграциями Alertmanager и Synthetic Monitoring в Grafana Cloud (с Jinja2-шаблонами Telegram и раздельными каналами `critical` / `warning` — см. [схему доставки уведомлений](grafana.md)) и 4 внешними Uptime-проверками, а выходные вебхуки (`GRAFANA_IRM_WEBHOOK_URL`, `DMS_WEBHOOK_URL`) автоматически сохраняет в **Infisical** (`/grafana`).

При первом запуске **Ansible** настраивает VPS вручную (`tags: all`). При push в `main` после тестов (использующих общий Buildx-кэш `:buildcache` в GHCR и кэшируемый `playwright-tools` для E2E) **CI** публикует все 10 Docker-образов в GHCR (`sha-<короткий SHA>` и `latest`), затем запускает джобу **Ansible** (`--tags deploy_prep`) для обновления `production.env` и джобу **CD**, которая доставляет файлы запуска по SSH и поднимает профиль `server` из GHCR без сборки на VPS. Инфраструктурные и CI workflow (`Terraform`, `Ansible`, Playwright E2E) используют кэшируемые tool-образы из [tools.yaml](../../.github/workflows/tools.yaml) и общую загрузку секретов [load-secrets](../../.github/actions/load-secrets/action.yml).
Адреса и порядок проверки внешнего доступа описаны в [разделе CI/CD](../../README.md#cicd).

```mermaid
flowchart TD
    subgraph gitops["GitOps и секреты"]
        tf["Terraform (GitHub Actions)<br/>state в Cloudflare R2"]
        infisical[("Infisical<br/>/beget · /app · /cloudflare · /grafana")]
        cf["Cloudflare DNS<br/>shawarma.liexer.tech<br/>shawarma-grafana.liexer.tech"]
        tf -->|"A-записи"| cf
        tf -->|"IRM + Synthetic Monitoring"| ext["Grafana Cloud IRM / Synthetics<br/>→ Telegram"]
        tf -->|"WEBHOOK_URL / DMS_URL"| infisical
    end

    main["Push в main<br/>бэкенд + оба импорта frontend"] --> ci["GitHub Actions CI<br/>Infra, Java, миграции и два фронтенда"]
    ci -->|"Проверки прошли"| build["CI · Build & Push образов"]
    build --> registry[("GHCR · sha-коммита / latest")]
    build --> ansible["CI · Ansible (deploy_prep)"]
    infisical -->|"секреты"| ansible
    ansible -->|"SSH / синхронизация"| deployenv["/home/deploy/shawarma/production.env"]
    ansible --> runner["CD по SSH (ubuntu-24.04)"]
    registry -->|"docker compose pull"| runner
    infisical -->|"/beget SSH"| runner

    browser["Браузер / curl"] -->|"HTTPS shawarma.liexer.tech"| caddy
    browser -->|"HTTPS shawarma-grafana.liexer.tech"| caddy
    acme["Центр сертификации"] -->|"ACME HTTP-01 :80"| caddy
    ext -.->|"Synthetic Monitoring (HTTPS)"| caddy

    subgraph server["Сервер — пользователь deploy, Docker"]
        runner -->|"rsync → compose pull → compose up --no-build --wait"| stack
        deployenv -->|"COMPOSE_ENV_FILES"| stack
        subgraph stack["compose.server.yaml · профиль server"]
            caddy["Caddy · публичные :80 и :443"] -->|"/api/v1/*, Swagger, health"| app["Spring Boot · app:8080"]
            app -->|"JDBC"| db["PostgreSQL · db:5432"]
            app -->|"S3"| s3["SeaweedFS · photo-storage:8333"]
            db --> pgdata[("postgres_data")]
            s3 --> s3data[("photo_storage_data")]
            caddy --> tlsdata[("caddy_data / caddy_config")]
            caddy -->|"/admin/* · снимает префикс"| admin["Админка · admin:80"]
            caddy -->|"Остальные маршруты сайта"| client["Клиентский сайт · client:80"]
            caddy -->|"shawarma-grafana.liexer.tech"| grafana["Grafana · grafana:3000"]
            grafana --> prom["Prometheus · prometheus:9090"]
            grafana -->|"LogQL"| loki["Loki · loki:3100"]
            alloy["Alloy · сбор логов через docker.sock"] -->|"Логи контейнеров"| loki
            prom -->|"/actuator/prometheus"| app
            prom -->|":9187"| pgexp["postgres-exporter"]
            pgexp -->|"SQL"| db
            prom -->|":9100"| nodeexp["node-exporter · хост"]
            prom -->|":8080"| cadvisor["cAdvisor · Docker-контейнеры"]
            prom -->|"алерты / Watchdog"| alertmgr["Alertmanager · alertmanager:9093"]
            alertmgr -.->|"IRM Webhook / DMS"| ext
        end
    end
```
