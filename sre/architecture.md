# Компоненты и сеть, порты

```mermaid
flowchart LR
    user[Браузер или curl на хосте] -->|HTTP localhost:8080| app[app HTTP-заглушка :8080]
    ide[IDE или psql на хосте] -->|PostgreSQL localhost:5432| db[db PostgreSQL :5432]
    subgraph compose[Сеть Compose shawarma-sre_default]
        app -->|TCP db:5432 readiness| db
    end
    db --> volume[(postgres_data)]
```

Оба опубликованных порта привязаны к 127.0.0.1 и доступны только локально. Внутри сети Compose сервисы обращаются друг к другу по DNS-имени `db`; localhost внутри app означает сам app. Внешние порты можно менять через sre/.env. Docker создаёт сеть и том автоматически; reverse proxy на этом этапе не нужен.

Compose запускает app после успешного healthcheck БД. Данные PostgreSQL 17 хранятся в /var/lib/postgresql/data; `down` удаляет контейнеры и сеть, но сохраняет том. Readiness перепроверяет зависимость на каждом запросе. Статус unhealthy сам по себе не перезапускает контейнер — такой автоматизации в этом стенде нет.
