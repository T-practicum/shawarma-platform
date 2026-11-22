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
- [ ] Развернуть серверный стенд.
- [x] Подготовить диаграмму серверного развёртывания.
- [ ] Настроить внешний uptime-контроль и Dead Man’s Switch.
- [ ] Подключить технические метрики приложения, БД, хоста и контейнеров.
- [ ] Согласовать с Backend и QA бизнес-метрики и пороги алертов.
- [ ] Подключить бизнес-метрики.
- [ ] Подготовить графики: uptime, четыре золотых сигнала, RED и USE.
- [ ] Настроить алерты по метрикам.
- [ ] Проверить доставку уведомлений об отказе и восстановлении.
- [ ] Настроить полезное логирование приложения, сбор и просмотр логов.
- [ ] Написать runbook’и: компоненты, диагностика и восстановление.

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

```mermaid
flowchart LR
    user[Браузер] -->|127.0.0.1:5174| client[Клиентский веб / Vite]
    user -->|127.0.0.1:5173| admin[Админка / Vite]
    client -->|/api/v1/ в режиме dev| app[Spring Boot / JRE 25 :8080]
    admin -->|/api/v1/ в режиме dev| app
    host[IDE или psql] -->|127.0.0.1:5432| db[PostgreSQL 17 :5432]
    app -->|db:5432 / JDBC| db
    db --> volume[(postgres_data)]
```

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

Схема подготовленной конфигурации; развёртывание на сервере ещё не проверено.
Пунктиром показаны будущие сервисы: их настройки пока закомментированы.
Адреса и проверка стенда — в [CI/CD главного README](../../README.md#cicd).

```mermaid
flowchart TD
    browser["Браузер / curl"] -->|"HTTPS :8443"| caddy
    acme["Центр сертификации"] -->|"HTTP-01 :80"| caddy
    ci["GitHub Actions: успешный CI при push в main"] --> runner

    subgraph server["Сервер — пользователь проекта, rootless Docker"]
        runner["Self-hosted runner / CD"] -->|"Сборка и обновление Compose"| stack
        subgraph stack["compose.server.yaml"]
            caddy["Caddy :8443 / :80"] -->|"/api/v1/*, Swagger, health"| app["Spring Boot :8080"]
            app -->|"JDBC / db:5432"| db["PostgreSQL :5432"]
            db --> pgdata[("postgres_data")]
            caddy --> tlsdata[("caddy_data / caddy_config")]
            caddy -->|"shawarma.mooo.com /admin/*"| admin["Админка :80"]
            caddy -->|"shawarma.mooo.com /"| client["Клиентский сайт :80"]
            caddy -.->|"grafana-shawarma.mooo.com"| grafana["Grafana :3000 — план"]
        end
    end
```
