# Runbook: Первое размещение Shawarma Platform (Terraform + Ansible + Infisical)

Основной автоматизированный сценарий развёртывания стенда с нуля с помощью **Terraform** (внешняя инфраструктура: Cloudflare DNS, Grafana Cloud IRM и Synthetic Monitoring, state в Cloudflare R2), **Infisical** (единое хранилище секретов), **Ansible** (провижининг VPS и генерация `production.env`) и **GitHub Actions CD** (деплой по SSH с `ubuntu-24.04`).

> [!NOTE]
> **Связанные runbook’и:**
> - **Ручное развёртывание без Terraform и Ansible (legacy):** [first-deploy-manual.md](first-deploy-manual.md)
> - **Генерация криптостойких секретов приложения (`/app` или `.env`):** [generate-secrets.md](generate-secrets.md)
> - **Обновление `production.env` (через Ansible/Infisical и напрямую на сервере):** [update-env.md](update-env.md)
> - **Резервное копирование и восстановление хранилища фотографий (SeaweedFS):** [photo-storage-backup.md](photo-storage-backup.md)

## Состав серверного стенда

Из [compose.server.yaml](../../../compose.server.yaml) с профилем `server` и именем проекта `shawarma-platform` поднимаются **14 базовых сервисов** (плюс `bots-gateway` и одноразовый `bots-db-init` при `BOTS_COMPOSE_PROFILE=server`, включённом по умолчанию в `group_vars/prod.yml`):

| Контур | Сервисы | Порты на хосте |
| --- | --- | --- |
| Публичный вход (TLS / ACME) | `caddy` | `80/tcp`, `443/tcp` (наружу) |
| Приложение, БД, S3 и боты | `app` (Spring Boot), `db` (PostgreSQL 17), `photo-storage` (SeaweedFS), `admin`, `client`, опционально `bots-gateway` + `bots-db-init` | `127.0.0.1:8080`, `127.0.0.1:5432`, `127.0.0.1:8333` |
| Мониторинг и алерты | `prometheus`, `alertmanager`, `grafana`, `postgres-exporter`, `node-exporter`, `cadvisor` | `127.0.0.1:9090`, `127.0.0.1:9093`, `127.0.0.1:3000` |
| Централизованные логи | `loki`, `alloy` | Внутренняя сеть `logging` (наружу не публикуются) |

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
4. Запустить **Ansible** (`Actions → Ansible`) — подготовить VPS и сгенерировать `/home/deploy/shawarma/production.env`.
5. Выполнить первый деплой через **CD** (push в `main`).
6. Проверить стенд, TLS, мониторинг и доставку алертов.

---

## Шаг 1. Заполнение секретов в Infisical (окружение `prod`)

Создайте в Infisical (проект `shawarma-platform`, окружение `prod`) четыре каталога и заполните ключи:

| Путь в Infisical | Ключи | Кто использует |
| --- | --- | --- |
| `/beget` | `TF_VAR_server_ip`, `SSH_PRIVATE_KEY`, опционально `ANSIBLE_USER` (по умолчанию `root`) | Terraform (IP), Ansible и CD (SSH к серверу) |
| `/app` | `DB_PASSWORD`, `JWT_SECRET`, `ADMIN_PASSWORD`, `MEDIA_S3_ACCESS_KEY`, `MEDIA_S3_SECRET_KEY`, `GRAFANA_PASSWORD`; при `bots_compose_profile: "server"` дополнительно `GATEWAY_DB_PASSWORD`, `INTEGRATION_IDENTITY_TOKEN`, `INTEGRATION_ORDER_EVENTS_TOKEN` и реквизиты активных ботов (`MAX_BOT_TOKEN`, `MAX_WEBHOOK_SECRET` / `TELEGRAM_BOT_TOKEN`, `TELEGRAM_WEBHOOK_SECRET`) | Ansible (`production.env.j2`) |
| `/cloudflare` | `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `AWS_ENDPOINT_URL_S3`, `TF_STATE_BUCKET`, `TF_VAR_cloudflare_api_token`, `TF_VAR_cloudflare_zone_id`, `TF_VAR_site_domain`, `TF_VAR_grafana_domain` | Terraform (R2 state + DNS), Ansible (домены) |
| `/grafana` | `TF_VAR_grafana_url`, `TF_VAR_grafana_auth_token`, `TF_VAR_grafana_sm_access_token`, опционально `TF_VAR_grafana_sm_url`, `TF_VAR_grafana_telegram_channel_id` (critical и Synthetics), `TF_VAR_grafana_telegram_warning_channel_id` (warning) | Terraform (IRM + Synthetics); сюда же Terraform **сам запишет** `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` |

> [!TIP]
> Для генерации криптостойких секретов раздела `/app` (включая секреты Bots Gateway) без спецсимволов, ломающих `.env` и JDBC/S3, используйте готовый скрипт из [runbooks/generate-secrets.md](generate-secrets.md).

Несекретные параметры приложения (`app_port`, `db_name`, `db_user`, `media_s3_bucket`, `acme_email`, `grafana_user` и т.д.) хранятся в Git в [infra/ansible/group_vars/prod.yml](../../../infra/ansible/group_vars/prod.yml).

---

## Шаг 2. Настройка GitHub Actions Secrets и Variables

Откройте в репозитории `T-practicum/shawarma-platform` раздел **Settings → Environments → production**. В **Deployment branches and tags** выберите **Selected branches and tags** и разрешите только ветку `main` без тегов. Все ручные запуски выполняйте из этой ветки.

1. В разделе **Environment secrets** добавьте два обязательных секрета Machine Identity из Infisical:
   - `INFISICAL_CLIENT_ID`
   - `INFISICAL_CLIENT_SECRET`
2. В **Environment variables** задайте `SSH_KNOWN_HOSTS`. Через доверенную консоль VPS прочитайте `cat /etc/ssh/ssh_host_ed25519_key.pub`. Соберите строку вида `203.0.113.10 ssh-ed25519 AAAA…`, подставив IP из `TF_VAR_server_ip` и полный публичный ключ. При смене сервера перепроверьте ключ через консоль. Приватный ключ сюда не помещайте.
3. Уберите дубли этих секретов из **Repository secrets**. В **Settings → Secrets and variables → Actions → Variables** при необходимости переопределите значения по умолчанию (обычно не требуется):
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
   - `grafana_oncall_escalation_chain.default`, `grafana_oncall_integration.alertmanager`, опционально `grafana_oncall_route.telegram` (critical) и `grafana_oncall_route.telegram_warning` (warning), а также `grafana_oncall_integration.synthetics`, `grafana_contact_point.synthetics` и `grafana_notification_policy.default` (подробная схема — в [docs/operations/grafana.md](../grafana.md));
   - 4 проверки `grafana_synthetic_monitoring_check.uptime` (`Client Frontend`, `Admin Frontend`, `Backend Readiness`, `Grafana UI`) и их алерты `grafana_synthetic_monitoring_check_alerts.uptime`;
   - синхронизация `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` в Infisical (`/grafana`).
3. Запустите **Run workflow** повторно с `apply = true`. После первого `apply` один раз вручную включите тумблер **Heartbeat (15 min)** в Grafana Cloud UI (интеграция `Shawarma Production` → Heartbeat Settings).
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

Порядок запуска (workflow принимает параметры `mode` (`check` / `apply`) и `tags` (`all`, `base`, `docker`, `deploy_prep`) и выполняется в кэшируемом образе `ansible-tools` из [.github/workflows/tools.yaml](../../../.github/workflows/tools.yaml)):
1. Откройте **Actions → Ansible → Run workflow** на ветке `main` с `mode = check` и `tags = all` (сухой прогон `--check --diff`) и убедитесь, что секреты из Infisical валидируются, а подключение к серверу работает.
2. Запустите **Run workflow** повторно с `mode = apply` и `tags = all`. В дальнейшем для обновления одного только `production.env` достаточно запускать с `tags = deploy_prep`.

---

## Шаг 5. Первый деплой стенда через CD

1. После push в `main` [CI](../../../.github/workflows/ci.yaml) проверяет проект и собирает все 10 Docker-образов параллельно, публикуя их в GHCR под тегами `sha-<короткий SHA>` и `latest`. У репозитория должен быть доступ к пакетам GHCR.
2. Отдельная джоба `provision` в `CI` вызывает [Ansible](../../../.github/workflows/ansible.yaml) (`--tags deploy_prep`) и обновляет `/home/deploy/shawarma/production.env` из Infisical.
3. Джоба `deploy` вызывает [CD](../../../.github/workflows/cd.yaml): доставляет `compose.server.yaml` и вспомогательные файлы в `/home/deploy/shawarma/src`, проверяет Compose, скачивает образы из GHCR и выполняет `docker compose up -d --no-build --wait --wait-timeout 180`.
4. Для повторного деплоя или отката на предыдущий образ откройте **Actions → CD → Run workflow** на `main` и укажите нужный `image_tag` (например `sha-abc1234` из Summary деплоя). При исправлении кода проведите обычный PR в `main` (Roll Forward).

### Совместимость при ручном восстановлении версии без `once_per_user`

Старый бэкенд проверяет общий лимит промокода и игнорирует ограничение на аккаунт. Если такие акции нужно сохранить, выберите для отката версию с поддержкой `once_per_user`.

1. До восстановления приостановите выпуск промокодов у администраторов и менеджеров. Проверьте общие акции и акции каждой точки. При проверке через API прочитайте все страницы `GET /api/v1/admin/promo-codes` и `GET /api/v1/business/places/{placeId}/promo-codes` до `next_cursor = null`.
2. Найдите коды с `once_per_user = true` и `disabled_at = null`, у которых срок ещё не истёк и общий лимит допускает повторное применение (`max_uses = null` либо `max_uses > 1` и `used_count < max_uses`). Включите будущие акции и персональные коды со статусом «Исчерпан». Старая версия может снова принять такой код.
3. Согласуйте отключение этих акций с владельцами. Отключение необратимо, повторно выпустить код с тем же именем нельзя. Скидки в оформленных заказах сохраняются.
4. В текущей админке выберите «Отключить» для каждого согласованного кода. Повторно проверьте списки и убедитесь, что у всех таких кодов заполнено `disabled_at`. Если остались доступные коды или проверить все точки не удалось, используйте для отката совместимую версию.

---

## Шаг 6. Чек-лист проверки после первого размещения

### 6.1. Состояние контейнеров на сервере

Подключитесь под `deploy` (`ssh deploy@<SERVER_IP>`):

```bash
docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
```

Ожидаются запущенные (`Up`, для сервисов с healthcheck — `(healthy)`) все 14 базовых контейнеров: `db`, `photo-storage`, `app`, `admin`, `client`, `caddy`, `postgres-exporter`, `node-exporter`, `cadvisor`, `alertmanager`, `prometheus`, `loki`, `alloy`, `grafana` (плюс `bots-gateway` при `BOTS_COMPOSE_PROFILE=server`; одноразовый `bots-db-init` завершается с кодом 0).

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
| Grafana | `https://shawarma-grafana.liexer.tech/` | Вход с `GRAFANA_USER` / `GRAFANA_PASSWORD` (из Infisical `/app`), видны 4 дашборда в папке **Shawarma** (включая `04 · Shawarma — Logs`) |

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
| `Файл /home/deploy/shawarma/production.env не найден` в джобе CD | На сервере ещё не прогонялся Ansible | Запустите workflow **Ansible** с `mode = apply` |
| Caddy не выпускает TLS-сертификат | DNS в Cloudflare проксируется (`proxied = true`) или порт `80/tcp` закрыт в облачном firewall | Убедитесь, что в Cloudflare «серое облако», порт `80/tcp` открыт, и проверьте `docker logs shawarma-platform-caddy-1` |
| `app` падает с `password authentication failed for user "shawarma"` | `DB_PASSWORD` изменили в Infisical после инициализации тома `postgres_data` | Смените пароль внутри PostgreSQL согласно [runbooks/update-env.md](update-env.md) и пересоздайте контейнеры |
| `Heartbeat` в Grafana IRM не переходит в `Receiving` | `DMS_WEBHOOK_URL` пуст в `/grafana` или `alertmanager` не пересоздался после обновления `.env` | Примените Terraform (`apply = true`), затем `Ansible (mode: apply)` и `CD`, проверьте `docker logs shawarma-platform-alertmanager-1` |

---

## Подключение gateway для Telegram и MAX

Серверный профиль в [group_vars/prod.yml](../../../infra/ansible/group_vars/prod.yml) включает
только MAX (`id0245968991_2_bot`). В обычном Compose без настроек Ansible шлюз выключен.
До мерджа в `main` проверьте в Infisical (`prod`, `/app`) наличие `GATEWAY_DB_PASSWORD`,
`INTEGRATION_IDENTITY_TOKEN`, `INTEGRATION_ORDER_EVENTS_TOKEN`, `MAX_BOT_TOKEN` и `MAX_WEBHOOK_SECRET`.
Если хотя бы одно значение пустое, Ansible остановится до изменения сервера.
Для технических токенов, пароля и секрета вебхука используйте отдельные случайные значения.
Остановите локальный polling этого бота. Все пользователи бота получат доступ к боевому сайту.

Укажите `BOTS_COMPOSE_PROFILE=server`, `INTEGRATION_GATEWAY_UPSTREAM=bots-gateway:8080`,
`GATEWAY_DB_PASSWORD`, HTTPS-адреса `PUBLIC_APP_URL` и `SUPPORT_URL`. Сервис `bots-db-init`
создаёт роль и БД `bots_gateway` в текущем PostgreSQL. Пароль существующей роли меняется
отдельной операцией администратора PostgreSQL одновременно с обновлением `GATEWAY_DB_PASSWORD`.
Перед миграцией проверьте, что у клиента один профиль на канал в пределах одного `issuer`.
Включите БД `bots_gateway` в [комплект резервной копии](photo-storage-backup.md).
Перед первым включением проверьте восстановление на отдельном стенде и наличие копии вне сервера.

На стороне платформы задайте `INTEGRATION_IDENTITY_ISSUER` и два раздельных секрета
`INTEGRATION_IDENTITY_TOKEN` и `INTEGRATION_ORDER_EVENTS_TOKEN`.
Gateway обращается к служебным ручкам по `http://app:8080/internal/v1` из той же сети.
Публичный HTTPS-origin используется для входа мини-приложения и установки клиентской cookie.

1. Выпустите версию `shawarma-client-web` с поддержкой Mini App через штатный импорт клиента.
   Задайте `TELEGRAM_ENABLED=true`, `TELEGRAM_BOT_NAME` без `@`, `TELEGRAM_BOT_TOKEN`
   и `TELEGRAM_WEBHOOK_SECRET`. В BotFather настройте Main Mini App с адресом `PUBLIC_APP_URL`.
2. Запустите Ansible и CD по шагам 4 и 5. Проверьте `docker ps -a` на сервере.
   У `bots-db-init` ожидается код 0, у `bots-gateway` состояние `healthy`. Выполните `setWebhook` с URL
   `https://<домен>/integrations/v1/webhooks/telegram`, указанным `secret_token`
   и `allowed_updates` со значениями `message`, `my_chat_member`.
3. Проверьте `/start` в личном чате, вход, повторный вход, заказ с уведомлением,
   смену статуса на кухне и переход в карточку по кнопке. Повторите с отказом от уведомлений.
4. Для MAX укажите `MAX_ENABLED=true`, `MAX_BOT_NAME` без `@`, `MAX_BOT_TOKEN`, `MAX_WEBHOOK_SECRET`.
   Для MAX без Telegram задайте `TELEGRAM_ENABLED=false`. В этом случае шаги подключения Telegram пропустите.
   На время тестирования на сервере оставьте этого бота только за сервером.
   Проверьте его имя через `GET /me` и текущие URL через `GET /subscriptions`. Не удаляйте чужие подписки.
   Примените Ansible и CD. Переменные `MAX_ENABLED`, `MAX_BOT_NAME` и `BOTS_COMPOSE_PROFILE`
   подхватываются контейнерами при запуске без пересборки образов.
   В клиент передаётся только публичное имя `MAX_BOT_NAME`. Токен и секрет вебхука нужны исключительно шлюзу.
   Настройте тот же HTTPS-адрес в кабинете MAX. Проверьте доверие JVM к цепочке сертификатов
   `platform-api2.max.ru`. Через `POST /subscriptions` зарегистрируйте
   `https://<домен>/integrations/v1/webhooks/max` с `secret` и `update_types`
   `bot_started`, `bot_stopped`, `message_created`. Требуются полная цепочка сертификатов и порт 443.
   Проверьте HTTP 403 без секрета для корректного JSON и 200 для настоящего обновления.
   Не выводите токены и заголовки в журнал. Проверьте команды, вход и повторный вход в MAX,
   привязку через «Ваши заказы», уведомления о готовности и отмене на тестовых заказах.
   До публичного запуска откройте обе кнопки в настоящем Mini App. Успешная отправка кнопки
   ещё не подтверждает правильность URL или подписи данных запуска.
5. Метрики `bots_feed_age_seconds`, `bots_queue_age_seconds` и `bots_delivery_total`
   доступны внутри Compose на `http://bots-gateway:8080/actuator/prometheus`.
   При росте задержки ленты проверьте доступность платформы и `INTEGRATION_ORDER_EVENTS_TOKEN`.
   При потере подтверждения провайдера возможна повторная отправка.

**Проверка перед выкаткой.** CD передаёт в `infra/ci/check_gateway.py` результат
`docker compose --profile '*' config --format json` по каналу stdin. Не сохраняйте этот JSON
в артефакты и не печатайте его. Проверка охватывает профиль, upstream, реквизиты активных
провайдеров, URL и технические токены. Действительность секретов проверяют отдельно.
При профиле `bots` шлюз исключён из обычной серверной выкладки и мониторинга. При профиле
`server` проверьте `up{job="bots-gateway"} == 1` и `bots_feed_ready == 1` в Prometheus.
В Grafana откройте раздел Bots Gateway дашборда Application.

**Откат MAX при работающем Telegram**

1. Сохраните текущие настройки и URL, проверьте очередь по провайдерам. Снимите только подписку
   этого MAX-бота на свой адрес через `DELETE /subscriptions?url=<URL-encoded адрес>`.
2. Оставьте профиль `server`, upstream и реквизиты Telegram. Установите `max_enabled: "false"`,
   примените Ansible и CD. При пересоздании единственной реплики возможен короткий перерыв.
   Не ставьте общую паузу в БД для отключения одного провайдера.
3. Проверьте readiness, команды Telegram и отсутствие новых попыток MAX. Задания MAX остаются
   в очереди. Начатый запрос мог завершиться. При повторном включении проверьте актуальность
   старых ответов на команды и состояние ленты, затем повторите шаг 4. Для заказов перед
   отправкой шлюз сверяет статус и получателя. Пропущенные события бота за время без подписки
   могут потребовать повторного взаимодействия с пользователем.
4. Если MAX единственный канал, снимите подписку и верните `bots_compose_profile: "bots"`,
   `integration_gateway_upstream: "disabled"` и `max_enabled: "false"` через Ansible и CD.
   После скачивания образов (`docker compose pull`) и до запуска нового стека CD остановит шлюз этого проекта и проверит остановку.
   Если нужно прекратить отправку сразу или выкатываете вручную, заранее выполните
   `docker compose --profile '*' stop bots-gateway` с текущими серверными настройками.
   Убедитесь, что шлюз остановлен и публичный путь интеграций отвечает 404. Сохраните БД и тома.
   При откате на старый образ без проверки включённых каналов сначала оцените риск отмены заданий.

[Контракт gateway](../../api/bots_gateway.yaml) · [Telegram](https://core.telegram.org/bots/api#setwebhook) · [MAX](https://dev.max.ru/docs-api/methods/POST/subscriptions/)

Для разработки с двумя JVM задайте gateway переменные `SERVER_PORT=18081`,
`PLATFORM_BASE_URL=http://127.0.0.1:18080` и `GATEWAY_DB_URL=jdbc:postgresql://127.0.0.1:5432/bots_gateway`
с фактическими портами платформы и PostgreSQL. Отдельную БД и роль подготовьте через
`psql -X -f services/bots-gateway/provision.sql` от имени администратора PostgreSQL
с заданным `GATEWAY_DB_PASSWORD`. Передайте в `PLATFORM_IDENTITY_TOKEN` и `PLATFORM_EVENTS_TOKEN`
соответствующие технические секреты платформы. Запустите `./gradlew :services:bots-gateway:bootRun`.
В соседнем `shawarma-client-web` Vite использует эти HTTP-порты по умолчанию.
Для локальной проверки без токенов ботов выполните `./gradlew :services:bots-gateway:test` с запущенным Docker.

### Локальный запуск Telegram и MAX без домена

Используйте отдельных тестовых ботов и тестовые данные. Сервис туннеля localhost.run завершает TLS
и видит трафик, включая данные входа и секрет вебхука. Не используйте рабочие токены и секреты.
Нужны Docker Desktop, Python 3.10+ и JDK 25. Для запуска с туннелем также нужны OpenSSH,
Node 24 и установленные зависимости соседнего `shawarma-client-web`. Подготовьте локальный `.env` по README и задайте
`INTEGRATION_IDENTITY_ISSUER` и `GATEWAY_DB_PASSWORD`. Для `INTEGRATION_IDENTITY_TOKEN`
и `INTEGRATION_ORDER_EVENTS_TOKEN` используйте разные секреты. Заполните реквизиты только выбранных ботов.

| Запуск из корня платформы на Windows | Реквизиты в `.env` |
| --- | --- |
| `py infra/local/bots.py` или `py infra/local/bots.py --provider telegram` | `TELEGRAM_BOT_NAME`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_WEBHOOK_SECRET` |
| `py infra/local/bots.py --provider max --commands-only` | `MAX_BOT_NAME`, `MAX_BOT_TOKEN`, без туннеля |
| `py infra/local/bots.py --provider max` | `MAX_BOT_NAME`, `MAX_BOT_TOKEN`, с туннелем для Mini App |
| `py infra/local/bots.py --provider max --max-webhook` | Дополнительно `MAX_WEBHOOK_SECRET`, с ручной подпиской |
| `py infra/local/bots.py --provider all` | Оба комплекта для проверки привязки |

Аргумент `--provider` определяет включённые каналы независимо от флагов в `.env`.
Скрипт использует PostgreSQL из локального Compose-проекта и создаёт в нём базу `bots_gateway`.
Платформа слушает порт 18080, gateway — 18081. В режиме `--commands-only` кнопка «Помощь» ведёт
в чат бота. В остальных режимах скрипт собирает соседний клиент, запускает Caddy
на 127.0.0.1:18082 и открывает временный HTTPS-адрес. Через туннель доступны клиент и разрешённые
клиентские API. Только с `--max-webhook` доступен внешний `POST /integrations/v1/webhooks/max`.

**Mini App в Telegram.** Нужен тестовый бот со свободным `getUpdates` и пустым webhook.
Скрипт включает `TELEGRAM_POLLING=true` только для режимов с Telegram.
После строк `Telegram polling connected` и `Telegram menu configured` нажмите «Открыть приложение»
рядом с полем ввода. Отправьте `/start` один раз, чтобы убрать старую клавиатуру. Команды `/menu` и
`/orders` возвращают кнопки для заказа и истории. При первом входе выберите «Продолжить с Telegram»
или привяжите существующий аккаунт. При смене адреса скрипт перезапускает gateway и обновляет меню.
Старые сообщения сохраняют прежние ссылки. При штатной остановке скрипт убирает временную кнопку.
Если SSH-соединение прервётся, запустите команду заново. Диагностика подключения доступна в `build/telegram-tunnel.log`.

**Команды MAX.** Задайте username бота без `@`. По умолчанию в режимах `max` и `all`
локальный скрипт использует [Long Polling](https://dev.max.ru/docs-api/methods/GET/updates/).
Он проверяет имя и отсутствие webhook, не меняет подписки и передаёт события на 127.0.0.1
с одноразовым секретом. Остановите другие процессы polling этого тестового бота.
После запуска отправьте в личный чат `/start`, `/menu`, `/orders`, `/help`.
Если цепочка TLS MAX не распознаётся, добавьте `--max-ca <путь-к-PEM>` с проверенным корневым
сертификатом. Он добавляется в контекст Python и временную копию хранилища JDK для gateway.

**Мини-приложение MAX.** Для проверки открытия кнопок запустите стенд без `--commands-only`
и задайте URL из строки `MAX Mini App` в [настройках бота](https://dev.max.ru/docs/webapps/introduction/).
Для входа и заказов выполните шаг 4 ниже. При остановке уберите временный URL.

**Ручная проверка webhook MAX.** Только с `--max-webhook`. Для секрета используйте 5–256 символов
из `A–Z`, `a–z`, `0–9`, `_` и `-`. Скрипт выводит два адреса и не меняет подписки.

1. Проверьте тестового бота через `GET /me` и [текущие подписки](https://dev.max.ru/docs-api/methods/GET/subscriptions/)
   через `GET /subscriptions`. Для запросов к `https://platform-api2.max.ru` используйте заголовок
   `Authorization: <MAX_BOT_TOKEN>`. Если обнаружили чужую подписку, возьмите другого тестового бота.
2. Укажите адрес из строки `MAX Mini App` в [настройках мини-приложения](https://dev.max.ru/docs/webapps/introduction/).
3. Выполните [POST /subscriptions](https://dev.max.ru/docs-api/methods/POST/subscriptions/) с JSON ниже,
   подставив полный URL вебхука из вывода скрипта и секрет из локального окружения.

   ```json
   {
     "url": "https://<туннель>/integrations/v1/webhooks/max",
     "secret": "<MAX_WEBHOOK_SECRET>",
     "update_types": ["bot_started", "bot_stopped", "message_created"]
   }
   ```

4. Начните личный диалог, проверьте `/menu`, `/orders`, `/help` и вход через MAX.
   Если после запуска по прямой ссылке уведомления недоступны, отправьте боту `/start`,
   вернитесь к заказу, нажмите «Обновить» и выберите MAX. Проверьте готовность и отмену
   на двух заказах, включая открытие карточки по кнопке. В режиме `all` привяжите второй
   мессенджер через «Ваши заказы», сверив код в обоих окнах.
5. Перед остановкой [снимите подписку](https://dev.max.ru/docs-api/methods/DELETE/subscriptions/)
   через `DELETE /subscriptions?url=<URL-encoded адрес вебхука>` только для своего тестового URL.
   Уберите временную ссылку из настроек бота. При смене адреса туннеля снимите старую
   подписку и повторите настройку с новым адресом.

**Админка и кухня.** Добавьте `--admin` к команде запуска, например `py infra/local/bots.py --admin`.
Нужны зависимости соседнего `shawarma-business-web`. На этой же базе работают
[кухня](http://127.0.0.1:5175/kitchen), [вход сотрудников](http://127.0.0.1:5175/login)
и [админка платформы](http://127.0.0.1:5175/admin). Порт 5175 доступен только на этом компьютере.
Если в `.env` не задан `ADMIN_PASSWORD`, скрипт генерирует пароль на один запуск в
`build/local-admin-password.txt` и удаляет файл при остановке.

Для остановки используйте Ctrl+C или `py infra/local/bots.py --stop`.
Если тестовому Telegram-боту нужен webhook, установите его после остановки polling.
Контейнер PostgreSQL остаётся запущенным. Параметры `BOTS_CLIENT_DIR` и `BOTS_BUSINESS_DIR` позволяют
указать другие пути к локальным рабочим копиям фронтендов.
