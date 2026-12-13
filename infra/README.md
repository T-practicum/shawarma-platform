# Инфраструктура (`infra/`)

Единый Compose-файл стенда — [compose.server.yaml](../compose.server.yaml) (профили `server` и `local`).

```text
infra/
├── proxy/          # Caddyfile и образ обратного прокси
├── storage/        # Скрипт инициализации бакета SeaweedFS
├── prometheus/     # prometheus.yml и правила алертов по доменам (rules/*.yml)
├── alertmanager/   # Генерация конфига и роутинг в Grafana IRM / DMS
├── grafana/        # Провижининг datasource и JSON-дашборды
├── terraform/      # IaC: Cloudflare DNS + Grafana Cloud (state в Cloudflare R2)
├── ansible/        # Настройка VPS и генерация production.env из Infisical (/beget, /app, /cloudflare, /grafana)
├── ci/             # Скрипты CI-проверок (миграции, runtime-стенд, health/recovery)
├── local/          # Скрипты локальной разработки (make init / dev / backend)
└── logging/        # Резерв под централизованный сбор логов
```

## Точки входа

- **Локально**: `make up`, `make dev`, `make backend`, `make check`, `make ci` ([Makefile](../Makefile)).
- **Деплой приложения**: [.github/workflows/cd.yaml](../.github/workflows/cd.yaml) (`compose.server.yaml`, профиль `server`).
- **GitOps инфраструктуры**: [.github/workflows/terraform.yaml](../.github/workflows/terraform.yaml) и [.github/workflows/ansible.yaml](../.github/workflows/ansible.yaml).
