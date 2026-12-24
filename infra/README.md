# Инфраструктура (`infra/`)

Единый Compose-файл стенда — [compose.server.yaml](../compose.server.yaml) (профили `server` и `local`).

```text
infra/
├── proxy/          # Caddyfile и образ обратного прокси
├── storage/        # Скрипт инициализации бакета SeaweedFS
├── prometheus/     # prometheus.yml, entrypoint.sh, профили целей (targets/), правила (rules/*.yml) и тесты (tests/)
├── alertmanager/   # Генерация конфига, правила подавления и роутинг в Grafana IRM / DMS
├── grafana/        # Провижининг datasource (Prometheus, Loki) и 4 JSON-дашборда
├── logging/        # Централизованный сбор логов: Loki (хранение 7 дней) и Alloy (сбор из Docker с маскированием секретов)
├── terraform/      # IaC: Cloudflare DNS + Grafana Cloud (state в R2), Dockerfile для tool-образа
├── ansible/        # Настройка VPS, генерация production.env из Infisical (/beget, /app, /cloudflare, /grafana), Dockerfile для tool-образа
├── playwright/     # Кэшируемый tool-образ Playwright (Node + Chromium/WebKit) для E2E в CI
├── ci/             # Скрипты CI-проверок (env-контракт, gateway, миграции, runtime-стенд, health/recovery)
└── local/          # Скрипты локальной разработки (make init / dev / backend, локальный запуск ботов)
```

## Точки входа

- **Локально**: `make up`, `make dev`, `make backend`, `make check`, `make check-infra`, `make check-backend`, `make check-frontend`, `make ci` ([Makefile](../Makefile)).
- **CI и сборка образов**: [.github/workflows/ci.yaml](../.github/workflows/ci.yaml) — проверки, публикация 10 Docker-образов в GHCR (`sha-<короткий SHA>` и `latest`), вызов Ansible (`deploy_prep`) и CD.
- **Деплой и откат приложения**: [.github/workflows/cd.yaml](../.github/workflows/cd.yaml) (`compose.server.yaml`, профиль `server`, выкатка образов из GHCR по `image_tag`).
- **GitOps инфраструктуры**: [.github/workflows/terraform.yaml](../.github/workflows/terraform.yaml) и [.github/workflows/ansible.yaml](../.github/workflows/ansible.yaml) (используют кэшируемые tool-образы из [.github/workflows/tools.yaml](../.github/workflows/tools.yaml) и загрузку секретов через [.github/actions/load-secrets/action.yml](../.github/actions/load-secrets/action.yml)).
