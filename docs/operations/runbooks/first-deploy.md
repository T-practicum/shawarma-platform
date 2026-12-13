# Runbook: Первое размещение Shawarma Platform (Terraform + Ansible + Infisical)

Основной автоматизированный сценарий развёртывания стенда с нуля с помощью **Terraform** (внешняя инфраструктура: Cloudflare DNS, Grafana Cloud IRM и Synthetic Monitoring, state в Cloudflare R2), **Infisical** (единое хранилище секретов), **Ansible** (провижининг VPS и генерация `production.env`) и **GitHub Actions CD** (деплой по SSH с `ubuntu-latest`).

> [!NOTE]
> **Связанные runbook’и:**
> - **Ручное развёртывание без Terraform и Ansible (legacy):** [first-deploy-manual.md](first-deploy-manual.md)
> - **Генерация криптостойких секретов приложения (`/app` или `.env`):** [generate-secrets.md](generate-secrets.md)
> - **Обновление `production.env` (через Ansible/Infisical и напрямую на сервере):** [update-env.md](update-env.md)
> - **Резервное копирование и восстановление хранилища фотографий (SeaweedFS):** [photo-storage-backup.md](photo-storage-backup.md)

## Состав серверного стенда

Из [compose.server.yaml](../../../compose.server.yaml) с профилем `server` и именем проекта `shawarma-platform` поднимаются **12 сервисов**:

| Контур | Сервисы | Порты на хосте |
| --- | --- | --- |
| Публичный вход (TLS / ACME) | `caddy` | `80/tcp`, `443/tcp` (наружу) |
| Приложение, БД и S3 | `app` (Spring Boot), `db` (PostgreSQL 17), `photo-storage` (SeaweedFS), `admin`, `client` | `127.0.0.1:8080`, `127.0.0.1:5432`, `127.0.0.1:8333` |
| Мониторинг и алерты | `prometheus`, `alertmanager`, `grafana`, `postgres-exporter`, `node-exporter`, `cadvisor` | `127.0.0.1:9090`, `127.0.0.1:9093`, `127.0.0.1:3000` |

## Требования до начала работ

- **VPS:** Ubuntu 24.04 LTS (или 22.04 LTS), минимум **2 vCPU / 4 GB RAM / 20 GB диска**, статический публичный IPv4 и доступ по SSH-ключу под `root` (или пользователем с `sudo`).
- **Cloudflare:** доменная зона для основного сайта (`SITE_DOMAIN`, например `shawarma.liexer.tech`) и Grafana (`GRAFANA_DOMAIN`, например `shawarma-grafana.liexer.tech`), API-токен с правами `Zone:DNS:Edit`, а также бакет **Cloudflare R2** для удалённого state Terraform.
- **Grafana Cloud:** аккаунт Grafana Cloud Free (API-токен для IRM/Alerting и Access Token для Synthetic Monitoring; при необходимости Telegram Channel ID для маршрута уведомлений).
- **Infisical:** проект `shawarma-platform` с окружением `prod` и Machine Identity (Universal Auth) с правами чтения `/beget`, `/app`, `/cloudflare`, `/grafana` и **записи (Create/Edit) в `/grafana`** (нужно Terraform для автозаписи вебхуков).
- **GitHub:** права администратора репозитория `T-practicum/shawarma-platform` для настройки **Settings → Secrets and variables → Actions**.

## План действий

1. Заполнить секреты в **Infisical** (`/beget`, `/app`, `/cloudflare`, `/grafana`), сгенерировав пароли приложения по [generate-secrets.md](generate-secrets.md).
2. Добавить учётные данные Infisical в **Environment secrets** окружения `production`.
3. Применить **Terraform** (`Actions → Terraform (GitOps)`) — создать DNS-записи, Grafana Cloud IRM, Synthetic Monitoring и автоматически записать вебхуки в Infisical.
4. Запустить **Ansible** (`Actions → Ansible (Server Provisioning)`) — подготовить VPS и сгенерировать `/home/deploy/shawarma/production.env`.
5. Выполнить первый деплой через **CD** (`Actions → CD` или push в `main`).
6. Проверить стенд, TLS, мониторинг и доставку алертов.

---

## Шаг 1. Заполнение секретов в Infisical (окружение `prod`)

Создайте в Infisical (проект `shawarma-platform`, окружение `prod`) четыре каталога и заполните ключи:

| Путь в Infisical | Ключи | Кто использует |
| --- | --- | --- |
| `/beget` | `TF_VAR_server_ip`, `SSH_PRIVATE_KEY`, опционально `ANSIBLE_USER` (по умолчанию `root`) | Terraform (IP), Ansible и CD (SSH к серверу) |
| `/app` | `DB_PASSWORD`, `JWT_SECRET`, `ADMIN_PASSWORD`, `MEDIA_S3_ACCESS_KEY`, `MEDIA_S3_SECRET_KEY`, `GRAFANA_PASSWORD` | Ansible (`production.env.j2`) |
| `/cloudflare` | `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `AWS_ENDPOINT_URL_S3`, `TF_STATE_BUCKET`, `TF_VAR_cloudflare_api_token`, `TF_VAR_cloudflare_zone_id`, `TF_VAR_site_domain`, `TF_VAR_grafana_domain` | Terraform (R2 state + DNS), Ansible (домены) |
| `/grafana` | `TF_VAR_grafana_url`, `TF_VAR_grafana_auth_token`, `TF_VAR_grafana_sm_access_token`, опционально `TF_VAR_grafana_sm_url`, `TF_VAR_grafana_telegram_channel_id` | Terraform (IRM + Synthetics); сюда же Terraform **сам запишет** `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` |

> [!TIP]
> Для генерации всех 6 криптостойких секретов раздела `/app` без спецсимволов, ломающих `.env` и JDBC/S3, используйте готовый скрипт из [runbooks/generate-secrets.md](generate-secrets.md).

Несекретные параметры приложения (`app_port`, `db_name`, `db_user`, `media_s3_bucket`, `acme_email`, `grafana_user` и т.д.) хранятся в Git в [infra/ansible/group_vars/prod.yml](../../../infra/ansible/group_vars/prod.yml).

---

## Шаг 2. Настройка GitHub Actions Secrets и Variables

Откройте в репозитории `T-practicum/shawarma-platform` раздел **Settings → Environments → production**. В **Deployment branches and tags** выберите **Selected branches and tags** и разрешите только ветку `main` без тегов. Все ручные запуски выполняйте из этой ветки.

1. В разделе **Environment secrets** добавьте два обязательных секрета Machine Identity из Infisical:
   - `INFISICAL_CLIENT_ID`
   - `INFISICAL_CLIENT_SECRET`
2. Уберите дубли этих секретов из **Repository secrets**. В **Settings → Secrets and variables → Actions → Variables** при необходимости переопределите значения по умолчанию (обычно не требуется):
   - `INFISICAL_DOMAIN` (по умолчанию `https://app.infisical.com`)
   - `INFISICAL_PROJECT_SLUG` (по умолчанию `shawarma-platform`)
   - `DEPLOY_ENV_FILE` (по умолчанию `/home/deploy/shawarma/production.env`)
   - `TF_STATE_BUCKET` и `AWS_ENDPOINT_URL_S3` (если не заданы в Infisical `/cloudflare`)

> [!IMPORTANT]
> Убедитесь, что в облачном firewall провайдера VPS открыты порты `22/tcp`, `80/tcp` и `443/tcp`. На самом сервере UFW и Fail2ban настроит Ansible на Шаге 4.

---

## Шаг 3. Развёртывание внешней инфраструктуры через Terraform (GitOps)

Конфигурация находится в [infra/terraform/](../../../infra/terraform/README.md) и запускается через [.github/workflows/terraform.yaml](../../../.github/workflows/terraform.yaml).

1. Откройте **Actions → Terraform (GitOps) → Run workflow** на ветке `main` с параметром `apply = false`.
2. Дождитесь завершения и просмотрите **Terraform Plan** в **Job Summary**:
   - `cloudflare_dns_record.site` и `cloudflare_dns_record.grafana` (`proxied = false`, чтобы Caddy мог выпустить сертификаты Let's Encrypt по HTTP-01);
   - `grafana_oncall_escalation_chain.default`, `grafana_oncall_integration.alertmanager`, опционально `grafana_oncall_route.telegram`;
   - 4 проверки `grafana_synthetic_monitoring_check.uptime` (`Client Frontend`, `Admin Frontend`, `Backend Readiness`, `Grafana UI`);
   - синхронизация `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` в Infisical (`/grafana`).
3. Запустите **Run workflow** повторно с `apply = true`.
4. Проверьте, что DNS-записи распространились, а в Infisical (`/grafana`) появились `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL`:
   ```bash
   dig +short shawarma.liexer.tech
   dig +short shawarma-grafana.liexer.tech
   ```

---

## Шаг 4. Провижининг VPS и генерация `production.env` через Ansible

Плейбук находится в [infra/ansible/playbook.yml](../../../infra/ansible/playbook.yml) и запускается через [.github/workflows/ansible.yaml](../../../.github/workflows/ansible.yaml).

Что выполняют роли:
- `base` — базовые пакеты (`curl`, `git`, `rsync`, `ufw`, `fail2ban`, `htop`), пользователь `deploy` с SSH-ключами от `root`, правила UFW (`22`, `80`, `443`, default deny), запуск Fail2ban и swap-файл (`2048` МБ).
- `docker` — установка официального Docker Engine и Docker Compose plugin, добавление `deploy` в группу `docker`.
- `deploy_prep` — создание `/home/deploy/shawarma` и генерация `/home/deploy/shawarma/production.env` (`0600`) из `group_vars/prod.yml` и секретов Infisical (`/app`, `/cloudflare`, `/grafana`).

Порядок запуска:
1. Откройте **Actions → Ansible (Server Provisioning) → Run workflow** на ветке `main` с `mode = check` (сухой прогон `--check --diff`) и убедитесь, что секреты из Infisical валидируются, а подключение к серверу работает.
2. Запустите **Run workflow** повторно с `mode = apply`.

---

## Шаг 5. Первый деплой стенда через CD

Деплой выполняется workflow [.github/workflows/cd.yaml](../../../.github/workflows/cd.yaml) с GitHub-hosted runner (`ubuntu-latest`) по SSH под пользователем `deploy`: `rsync` в `/home/deploy/shawarma/src` → `docker compose config --quiet` → `docker compose build` → `docker compose up -d --no-build --wait --wait-timeout 180` → очистка неиспользуемых образов и кеша сборки старше 7 дней.

- **Штатный путь:** при каждом `push` в `main` (после merge релизного PR) workflow `CI` автоматически выполняет проверки, затем вызывает `Ansible (mode: apply)` и после него `CD`.
- **Ручной запуск (или откат на конкретный коммит):** откройте **Actions → CD → Run workflow** и оставьте `ref` пустым (для текущего `main`) либо укажите полный 40-символьный SHA коммита из истории `main`.

---

## Шаг 6. Чек-лист проверки после первого размещения

### 6.1. Состояние контейнеров на сервере

Подключитесь под `deploy` (`ssh deploy@<SERVER_IP>`):

```bash
docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
```

Ожидаются запущенные (`Up`, для сервисов с healthcheck — `(healthy)`) все 12 контейнеров: `db`, `photo-storage`, `app`, `admin`, `client`, `caddy`, `postgres-exporter`, `node-exporter`, `cadvisor`, `alertmanager`, `prometheus`, `grafana`.

### 6.2. Внешняя проверка HTTPS, TLS и сервисов

С локальной машины:

```bash
curl --fail --show-error --max-time 10 https://shawarma.liexer.tech/actuator/health/readiness
```

Ожидается HTTP `200` и `{"status":"UP"}` с доверенным сертификатом Let's Encrypt (без `-k`).

| Компонент | Адрес | Что проверить |
| --- | --- | --- |
| Клиентский сайт | `https://shawarma.liexer.tech/` | Загружается список точек и меню, отображаются фото |
| Админка | `https://shawarma.liexer.tech/admin/` | Загружается экран входа сотрудников |
| Swagger UI | `https://shawarma.liexer.tech/swagger-ui/index.html` | Открывается OpenAPI UI, работает **Try it out** |
| Grafana | `https://shawarma-grafana.liexer.tech/` | Вход с `GRAFANA_USER` / `GRAFANA_PASSWORD` (из Infisical `/app`), видны 3 дашборда в папке **Shawarma** |

### 6.3. Безопасность и мониторинг

1. Внутренние метрики недоступны снаружи (ожидается HTTP `404`):
   ```bash
   curl -s -o /dev/null -w '%{http_code}\n' https://shawarma.liexer.tech/actuator/prometheus
   ```
2. После проверки смените пароли или отключите публичные демо-учётки (`dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`, клиент `+79000000001`).
3. В Grafana Cloud IRM статус **Heartbeat** (Dead Man's Switch) должен перейти в **Receiving** в течение 1–5 минут, а в **Synthetic Monitoring** — все 4 проверки зелёные.
4. Для end-to-end проверки доставки алертов (`Firing` и `Resolved`) на сервере под `deploy`:
   ```bash
   docker stop shawarma-platform-postgres-exporter-1
   # Через 1–2 мин должно прийти уведомление Firing (PostgresDown)
   docker start shawarma-platform-postgres-exporter-1
   # Через ~1 мин должно прийти уведомление Resolved
   ```

---

## Шаг 7. Обновление `.env`, ротация секретов и диагностика

- **Обновление переменных и ротация секретов** (через Infisical + Ansible либо напрямую на сервере): см. [runbooks/update-env.md](update-env.md).
- **Генерация новых секретов:** см. [runbooks/generate-secrets.md](generate-secrets.md).
- **Бэкап и восстановление фотографий (SeaweedFS):** см. [runbooks/photo-storage-backup.md](photo-storage-backup.md).

### Типовые проблемы

| Симптом | Причина | Как исправить |
| --- | --- | --- |
| Ошибка `Добавь <VAR> в Infisical (...)` в Terraform / Ansible / CD | Отсутствует секрет в нужном пути Infisical или у Machine Identity нет прав доступа | Проверьте наличие ключа в `/beget`, `/app`, `/cloudflare` или `/grafana` (окружение `prod`) и права Machine Identity |
| Terraform падает при записи `GRAFANA_IRM_WEBHOOK_URL` в Infisical | У Machine Identity есть только права на чтение | Выдайте права **Create / Edit** на путь `/grafana` в Infisical |
| `Файл /home/deploy/shawarma/production.env не найден` в джобе CD | На сервере ещё не прогонялся Ansible | Запустите workflow **Ansible (Server Provisioning)** с `mode = apply` |
| Caddy не выпускает TLS-сертификат | DNS в Cloudflare проксируется (`proxied = true`) или порт `80/tcp` закрыт в облачном firewall | Убедитесь, что в Cloudflare «серое облако», порт `80/tcp` открыт, и проверьте `docker logs shawarma-platform-caddy-1` |
| `app` падает с `password authentication failed for user "shawarma"` | `DB_PASSWORD` изменили в Infisical после инициализации тома `postgres_data` | Смените пароль внутри PostgreSQL согласно [runbooks/update-env.md](update-env.md) и пересоздайте контейнеры |
| `Heartbeat` в Grafana IRM не переходит в `Receiving` | `DMS_WEBHOOK_URL` пуст в `/grafana` или `alertmanager` не пересоздался после обновления `.env` | Примените Terraform (`apply = true`), затем `Ansible (mode: apply)` и `CD`, проверьте `docker logs shawarma-platform-alertmanager-1` |
