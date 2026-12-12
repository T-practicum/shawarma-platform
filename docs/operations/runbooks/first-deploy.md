# Runbook: Первое размещение Shawarma Platform на сервере (Rootless Docker + GitHub CD)

Пошаговый сценарий развёртывания стенда с нуля на чистом Linux-сервере (Ubuntu 24.04 LTS / Debian 12): подготовка пользователя и rootless Docker, автоматическая генерация секретов и `production.env`, настройка `DEPLOY_ENV_FILE` в GitHub Actions Variables, подключение self-hosted runner и проверка первого деплоя.

## Состав серверного стенда

Из [compose.server.yaml](../../../compose.server.yaml) с профилем `server` и именем проекта `shawarma-platform` поднимаются **11 сервисов**:

| Контур | Сервисы | Порты на хосте |
| --- | --- | --- |
| Публичный вход (TLS / ACME) | `caddy` | `80/tcp`, `443/tcp` (наружу) |
| Приложение и БД | `app` (Spring Boot), `db` (PostgreSQL 17), `admin`, `client` | `127.0.0.1:8080`, `127.0.0.1:5432` |
| Мониторинг и алерты | `prometheus`, `alertmanager`, `grafana`, `postgres-exporter`, `node-exporter`, `cadvisor` | `127.0.0.1:9090`, `127.0.0.1:9093`, `127.0.0.1:3000` |

## Требования до начала работ

- **Сервер:** Ubuntu 24.04 LTS (или 22.04 LTS / Debian 12), минимум **2 vCPU / 4 GB RAM / 20 GB диска** (нужен запас для сборки Java/Node-образов в Docker), статический публичный IPv4.
- **Доступ:** SSH-доступ с правами `root` (или `sudo`) для первичной подготовки хоста.
- **Домены:** два доменных имени (или поддомена) — для основного сайта (`SITE_DOMAIN`, например `shawarma.mooo.com`) и для Grafana (`GRAFANA_DOMAIN`, например `grafana-shawarma.mooo.com`).
- **Права в GitHub:** права администратора репозитория `T-practicum/shawarma-platform` (раздел **Settings → Secrets and variables** и **Settings → Actions → Runners**).

## План действий

1. Настроить DNS и firewall (`22`, `80`, `443`).
2. Подготовить сервер и создать отдельного пользователя Docker (под `root`).
3. Установить rootless Docker и сгенерировать `production.env` скриптом (под пользователем деплоя).
4. Прописать путь к файлу в GitHub Actions Variables (`DEPLOY_ENV_FILE`).
5. Установить GitHub Self-Hosted Runner с меткой `shawarma-deploy` и связать его с rootless Docker.
6. Выполнить первый деплой (через CD или вручную).
7. Настроить внешний Uptime, Dead Man's Switch и доставку алертов в Telegram через **Grafana Cloud IRM**.
8. Пройти чек-лист проверки стенда после первого размещения.
9. При необходимости — воспользоваться разделом диагностики типовых проблем.

---

## Шаг 1. Настройка DNS и firewall

### 1.1. DNS-записи

Создайте две `A`-записи, указывающие на публичный IPv4 сервера:

- `shawarma.mooo.com` → `<SERVER_IP>`
- `grafana-shawarma.mooo.com` → `<SERVER_IP>`

Проверьте, что записи уже распространились (Caddy использует ACME HTTP-01 на порту `80` — при неверном DNS выпуск TLS-сертификата завершится ошибкой):

```bash
dig +short shawarma.mooo.com
dig +short grafana-shawarma.mooo.com
```

### 1.2. Firewall на сервере и в облаке

В панели облачного провайдера (Security Group / Cloud Firewall) и на самом сервере должны быть открыты **только** `22/tcp` (SSH), `80/tcp` (HTTP + ACME) и `443/tcp` (HTTPS). Внутренние порты (`5432`, `8080`, `3000`, `9090`, `9093`) в `compose.server.yaml` привязаны к `127.0.0.1` и наружу не публикуются.

Пример настройки `ufw` на сервере (выполнять под `root`; если у вас нестандартный SSH-порт, замените `OpenSSH` на нужный порт до включения `ufw`):

```bash
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable
ufw status verbose
```

---

## Шаг 2. Подготовка сервера и пользователя Docker (выполнять под `root`)

Этот шаг устанавливает Docker Engine, Docker Compose plugin, `docker-ce-rootless-extras` и зависимости для rootless-режима, отключает системный rootful Docker, создаёт выделенного непривилегированного пользователя `runner`, разрешает ему занимать порты `80`/`443` через `sysctl`, настраивает AppArmor для `rootlesskit` (актуально для Ubuntu 24.04+) и включает `linger`.

Подключитесь к серверу под `root` (или выполните `sudo -i`), при необходимости измените `DEPLOY_USER` в начале блока и вставьте скрипт целиком в терминал:

```bash
bash -euo pipefail <<'EOF'
# === Настройка имени серверного пользователя проекта ===
DEPLOY_USER="runner"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Ошибка: запустите этот блок от имени root (например, через sudo -i)." >&2
  exit 1
fi

export DEBIAN_FRONTEND=noninteractive

# 1. Зависимости для rootless Docker и утилит развёртывания
apt-get update
apt-get install -y --no-install-recommends \
  ca-certificates curl git gnupg openssl \
  uidmap dbus-user-session slirp4netns fuse-overlayfs systemd-container

# 2. Подключение официального репозитория Docker CE (Ubuntu / Debian)
# shellcheck disable=SC1091
. /etc/os-release
install -m 0755 -d /etc/apt/keyrings
if [[ ! -f /etc/apt/keyrings/docker.asc ]]; then
  curl -fsSL "https://download.docker.com/linux/${ID}/gpg" -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
fi

cat > /etc/apt/sources.list.d/docker.list <<REPO
deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/${ID} ${VERSION_CODENAME} stable
REPO

apt-get update
apt-get install -y --no-install-recommends \
  docker-ce docker-ce-cli containerd.io \
  docker-buildx-plugin docker-compose-plugin \
  docker-ce-rootless-extras

# 3. Отключаем системный rootful Docker, чтобы не путать сокеты и не расходовать ресурсы
systemctl disable --now docker.service docker.socket 2>/dev/null || true
rm -f /var/run/docker.sock

# 4. Создаём непривилегированного пользователя для rootless Docker и GitHub Runner
if ! id -u "$DEPLOY_USER" >/dev/null 2>&1; then
  useradd -m -s /bin/bash "$DEPLOY_USER"
fi

# Выделяем 65536 subordinate UID/GID, если для пользователя их ещё нет
next_sub_start() {
  local file="$1"
  if [[ -f "$file" ]]; then
    awk -F: 'BEGIN{max=100000} ($2+$3)>max {max=$2+$3} END{print max}' "$file"
  else
    echo 100000
  fi
}

if ! grep -q "^${DEPLOY_USER}:" /etc/subuid 2>/dev/null; then
  START_UID="$(next_sub_start /etc/subuid)"
  usermod --add-subuids "${START_UID}-$((START_UID + 65535))" "$DEPLOY_USER"
fi
if ! grep -q "^${DEPLOY_USER}:" /etc/subgid 2>/dev/null; then
  START_GID="$(next_sub_start /etc/subgid)"
  usermod --add-subgids "${START_GID}-$((START_GID + 65535))" "$DEPLOY_USER"
fi

# 5. Разрешаем непривилегированным процессам (Caddy в rootless) занимать порты 80 и 443.
# sysctl переживает обновления пакетов Docker (в отличие от setcap на rootlesskit).
cat > /etc/sysctl.d/99-rootless-docker-ports.conf <<'SYSCTL'
net.ipv4.ip_unprivileged_port_start=80
SYSCTL
sysctl --system >/dev/null

# 6. На Ubuntu 24.04+ разрешаем userns для rootlesskit в AppArmor
if [[ -d /etc/apparmor.d && -x /usr/bin/rootlesskit ]] \
   && [[ "$(sysctl -n kernel.apparmor_restrict_unprivileged_userns 2>/dev/null || echo 0)" == "1" ]]; then
  cat > /etc/apparmor.d/usr.bin.rootlesskit <<'APPARMOR'
abi <abi/4.0>,
include <tunables/global>

/usr/bin/rootlesskit flags=(unconfined) {
  userns,

  include if exists <local/usr.bin.rootlesskit>
}
APPARMOR
  systemctl restart apparmor.service
fi

# 7. Включаем linger: rootless Docker и контейнеры продолжат работать после выхода из SSH и перезагрузки
loginctl enable-linger "$DEPLOY_USER"

# 8. Копируем SSH-ключ root, чтобы можно было подключаться напрямую под DEPLOY_USER
DEPLOY_HOME="$(getent passwd "$DEPLOY_USER" | cut -d: -f6)"
if [[ -f /root/.ssh/authorized_keys && ! -f "${DEPLOY_HOME}/.ssh/authorized_keys" ]]; then
  install -d -m 0700 -o "$DEPLOY_USER" -g "$DEPLOY_USER" "${DEPLOY_HOME}/.ssh"
  install -m 0600 -o "$DEPLOY_USER" -g "$DEPLOY_USER" /root/.ssh/authorized_keys "${DEPLOY_HOME}/.ssh/authorized_keys"
fi

echo "================================================================"
echo "Хост подготовлен для rootless Docker."
echo "Пользователь: ${DEPLOY_USER} (UID=$(id -u "$DEPLOY_USER"), HOME=${DEPLOY_HOME})"
echo "ip_unprivileged_port_start = $(sysctl -n net.ipv4.ip_unprivileged_port_start)"
echo "Следующий шаг: войдите под пользователем через SSH или командой:"
echo "  machinectl shell ${DEPLOY_USER}@"
echo "================================================================"
EOF
```

> [!IMPORTANT]
> Переходите в сессию пользователя `runner` **только через `ssh runner@<SERVER_IP>` или `machinectl shell runner@`**.
> Не используйте `su - runner` или `sudo -u runner -i`: они не инициализируют `XDG_RUNTIME_DIR=/run/user/<uid>` и пользовательский D-Bus, из-за чего `dockerd-rootless-setuptool.sh` и `systemctl --user` завершатся с ошибкой.

---

## Шаг 3. Установка rootless Docker и автогенерация `production.env` (выполнять под `runner`)

Войдите на сервер под пользователем `runner`:

```bash
ssh runner@<SERVER_IP>
# либо из root-сессии:
# machinectl shell runner@
```

### 3.1. Установка и запуск rootless Docker

Скрипт проверяет пользовательскую systemd-сессию, включает rootless Docker, добавляет переменные сокета в `~/.bashrc` и `~/.profile` и выбирает контекст `rootless`:

```bash
bash -euo pipefail <<'EOF'
if [[ "$(id -u)" -eq 0 ]]; then
  echo "Ошибка: запустите блок под непривилегированным пользователем (runner), а не под root." >&2
  exit 1
fi

EXPECTED_RUNTIME_DIR="/run/user/$(id -u)"
if [[ "${XDG_RUNTIME_DIR:-}" != "$EXPECTED_RUNTIME_DIR" || ! -d "$EXPECTED_RUNTIME_DIR" ]]; then
  echo "Ошибка: войдите через 'ssh $(id -un)@<SERVER_IP>' или 'machinectl shell $(id -un)@', а не через 'su'." >&2
  exit 1
fi

if [[ ! -f "$HOME/.config/systemd/user/docker.service" ]]; then
  dockerd-rootless-setuptool.sh install
fi
systemctl --user daemon-reload
systemctl --user enable --now docker.service

MARKER="# >>> shawarma-platform rootless docker >>>"
for rc in "$HOME/.bashrc" "$HOME/.profile"; do
  touch "$rc"
  if ! grep -Fq "$MARKER" "$rc"; then
    cat >> "$rc" <<'PROFILE'

# >>> shawarma-platform rootless docker >>>
export PATH="/usr/bin:$HOME/bin:$PATH"
export XDG_RUNTIME_DIR="/run/user/$(id -u)"
export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/docker.sock"
# <<< shawarma-platform rootless docker <<<
PROFILE
  fi
done

export PATH="/usr/bin:$HOME/bin:$PATH"
export DOCKER_HOST="unix://${EXPECTED_RUNTIME_DIR}/docker.sock"
docker context use rootless >/dev/null 2>&1 || true

if ! docker info --format '{{.SecurityOptions}}' | grep -q 'rootless'; then
  echo "Ошибка: Docker CLI подключился не к rootless-демону." >&2
  exit 1
fi
echo "Rootless Docker готов: $(docker --version)"
EOF
```

Примените обновлённые переменные окружения в текущей SSH-сессии:

```bash
source ~/.bashrc
docker info --format 'Rootless={{.SecurityOptions}} RootDir={{.DockerRootDir}}'
```

### 3.2. Генерация файла секретов `production.env`

Скрипт один раз создаёт `~/.config/shawarma-platform/production.env` с правами `0600` и случайными паролями без символа `$` (если файл уже существует — не перезаписывает его, чтобы не сбросить пароли БД и JWT):

```bash
bash -euo pipefail <<'EOF'
# === Настройки стенда (при необходимости отредактируйте перед запуском) ===
SITE_DOMAIN="shawarma.mooo.com"
GRAFANA_DOMAIN="grafana-shawarma.mooo.com"
ACME_EMAIL="xmsad@proton.me"
GRAFANA_USER="admin"
# URL вебхуков Grafana Cloud IRM (можно оставить пустыми для первого старта и заполнить на Шаге 7)
GRAFANA_IRM_WEBHOOK_URL=""
DMS_WEBHOOK_URL=""

ENV_FILE="$HOME/.config/shawarma-platform/production.env"
if [[ -f "$ENV_FILE" ]]; then
  echo "Файл $ENV_FILE уже существует — существующие пароли сохранены без изменений."
  exit 0
fi

umask 077
mkdir -p -m 700 "$(dirname "$ENV_FILE")"

cat > "$ENV_FILE" <<ENVFILE
# Серверное окружение Shawarma Platform (вне git checkout)
# НЕ добавляйте COMPOSE_PROJECT_NAME: имя проекта задано в compose.server.yaml (shawarma-platform).

# --- Приложение и PostgreSQL ---
SPRING_PROFILES_ACTIVE=prod
APP_PORT=8080
DB_PORT=5432
DB_NAME=shawarma
DB_USER=shawarma
DB_PASSWORD=$(openssl rand -hex 32)
JWT_SECRET=$(openssl rand -base64 32 | tr -d '\n')

# --- Домены и TLS (Caddy / ACME) ---
SITE_DOMAIN=${SITE_DOMAIN}
ACME_EMAIL=${ACME_EMAIL}
GRAFANA_DOMAIN=${GRAFANA_DOMAIN}
GRAFANA_ROOT_URL=https://${GRAFANA_DOMAIN}/

# --- Grafana ---
GRAFANA_USER=${GRAFANA_USER}
GRAFANA_PASSWORD=$(openssl rand -base64 24 | tr '+/' '-_' | tr -d '=\n')

# --- Пути rootless Docker для cAdvisor ---
DOCKER_SOCK=/run/user/$(id -u)/docker.sock
DOCKER_DATA_DIR=${HOME}/.local/share/docker

# --- Внешние уведомления Alertmanager (опционально) ---
GRAFANA_IRM_WEBHOOK_URL=${GRAFANA_IRM_WEBHOOK_URL}
DMS_WEBHOOK_URL=${DMS_WEBHOOK_URL}
ENVFILE

chmod 600 "$ENV_FILE"
echo "Готов файл окружения (укажите этот путь в GitHub Actions Variable DEPLOY_ENV_FILE):"
echo "  ${ENV_FILE}"
echo "Посмотреть сгенерированный пароль Grafana:"
echo "  grep '^GRAFANA_PASSWORD=' '${ENV_FILE}'"
EOF
```

### 3.3. Справочник переменных в `production.env`

| Переменная | Обязательна | Как заполняется | Назначение |
| --- | --- | --- | --- |
| `DB_PASSWORD` | Да | Автогенерация (64 hex-символа) | Пароль пользователя PostgreSQL (`db`, `app`, `postgres-exporter`) |
| `JWT_SECRET` | Да | Автогенерация (Base64 от 32 байт) | Ключ подписи JWT в Spring Security |
| `GRAFANA_PASSWORD` | Да | Автогенерация (URL-safe) | Пароль администратора Grafana (`GRAFANA_USER`, по умолчанию `admin`) |
| `SITE_DOMAIN` | Да | Задаётся вручную | Основной домен сайта, API и админки (`shawarma.mooo.com`) |
| `ACME_EMAIL` | Да | Задаётся вручную | Email для уведомлений Let's Encrypt / ACME в Caddy |
| `GRAFANA_DOMAIN` | Нет | По умолчанию `grafana-shawarma.mooo.com` | Домен Grafana в Caddyfile |
| `GRAFANA_ROOT_URL` | Нет | `https://<GRAFANA_DOMAIN>/` | Внешний URL Grafana для ссылок и редиректов |
| `SPRING_PROFILES_ACTIVE` | Нет | `prod` | Профиль Spring (включает однократную `prod`-миграцию Liquibase) |
| `DOCKER_SOCK` | Для rootless | Автоматически `/run/user/<uid>/docker.sock` | Сокет rootless Docker для мониторинга контейнеров в cAdvisor |
| `DOCKER_DATA_DIR` | Для rootless | Автоматически `/home/<user>/.local/share/docker` | Каталог данных rootless Docker для cAdvisor |
| `GRAFANA_IRM_WEBHOOK_URL` | Нет | Опционально | Вебхук Grafana Cloud IRM для доставки алертов из Alertmanager |
| `DMS_WEBHOOK_URL` | Нет | Опционально | Вебхук Heartbeat / Dead Man's Switch (пульс `Watchdog` раз в 5 мин) |

> [!WARNING]
> - **Не задавайте `COMPOSE_PROJECT_NAME`** ни в `production.env`, ни в окружении runner: имя проекта зафиксировано в `compose.server.yaml` (`name: shawarma-platform`). Переопределение создаст новые тома и пустую БД.
> - **Не меняйте `DB_PASSWORD` после первого запуска PostgreSQL** без смены пароля внутри самой БД (`ALTER USER shawarma WITH PASSWORD ...`): образ `postgres:17-alpine` применяет `POSTGRES_PASSWORD` только при первичной инициализации пустого тома `postgres_data`.

---

### Подключение gateway для Telegram и MAX

По умолчанию публичный префикс `/integrations/v1` возвращает 404. Для запуска вместе
с сервером укажите `BOTS_COMPOSE_PROFILE=server`, `INTEGRATION_GATEWAY_UPSTREAM=bots-gateway:8080`,
`GATEWAY_DB_PASSWORD`, HTTPS-адреса `PUBLIC_APP_URL` и `SUPPORT_URL`. Сервис `bots-db-init`
создаёт роль и БД `bots_gateway` в текущем PostgreSQL. Пароль существующей роли меняется
отдельной операцией администратора PostgreSQL одновременно с обновлением `GATEWAY_DB_PASSWORD`.
Перед миграцией проверьте, что у клиента один профиль на канал в пределах одного `issuer`.
Включите БД `bots_gateway` в резервное копирование вместе с основной БД.

На стороне платформы задайте `INTEGRATION_IDENTITY_ISSUER` и два раздельных секрета
`INTEGRATION_IDENTITY_TOKEN` и `INTEGRATION_ORDER_EVENTS_TOKEN`.
Gateway обращается к служебным ручкам по `http://app:8080/internal/v1` из той же сети.
Публичный HTTPS-origin используется для входа мини-приложения и установки клиентской cookie.

1. Выпустите версию `shawarma-client-web` с поддержкой Mini App через штатный импорт клиента.
   Задайте `TELEGRAM_ENABLED=true`, `TELEGRAM_BOT_NAME` без `@`, `TELEGRAM_BOT_TOKEN`
   и `TELEGRAM_WEBHOOK_SECRET`. В BotFather настройте Main Mini App с адресом `PUBLIC_APP_URL`.
2. Разверните Compose и проверьте `docker compose ps -a`. У `bots-db-init` ожидается код 0,
   у `bots-gateway` состояние `healthy`. Выполните `setWebhook` с URL
   `https://<домен>/integrations/v1/webhooks/telegram`, указанным `secret_token`
   и `allowed_updates` со значениями `message`, `my_chat_member`.
3. Проверьте `/start` в личном чате, вход, повторный вход, заказ с уведомлением,
   смену статуса на кухне и переход в карточку по кнопке. Повторите с отказом от уведомлений.
4. Для MAX укажите `MAX_ENABLED=true`, `MAX_BOT_NAME`, `MAX_BOT_TOKEN`, `MAX_WEBHOOK_SECRET`.
   Настройте тот же HTTPS-адрес в кабинете MAX. Проверьте доверие JVM к цепочке сертификатов
   `platform-api2.max.ru`. Через `POST /subscriptions` зарегистрируйте
   `https://<домен>/integrations/v1/webhooks/max` с `secret` и `update_types`
   `bot_started`, `bot_stopped`, `message_created`. Проверьте привязку через «Ваши заказы».
5. Метрики `bots_feed_age_seconds`, `bots_queue_age_seconds` и `bots_delivery_total`
   доступны внутри Compose на `http://bots-gateway:8080/actuator/prometheus`.
   При росте задержки ленты проверьте доступность платформы и `INTEGRATION_ORDER_EVENTS_TOKEN`.
   При потере подтверждения провайдера возможна повторная отправка.

[Контракт gateway](../../api/bots_gateway.yaml) · [Telegram](https://core.telegram.org/bots/api#setwebhook) · [MAX](https://dev.max.ru/docs-api/methods/POST/subscriptions/)

Для разработки с двумя JVM задайте gateway переменные `SERVER_PORT=18081`,
`PLATFORM_BASE_URL=http://127.0.0.1:18080` и `GATEWAY_DB_URL=jdbc:postgresql://127.0.0.1:5432/bots_gateway`
с фактическими портами платформы и PostgreSQL. Отдельную БД и роль подготовьте через
`psql -X -f services/bots-gateway/provision.sql` от имени администратора PostgreSQL
с заданным `GATEWAY_DB_PASSWORD`. Передайте в `PLATFORM_IDENTITY_TOKEN` и `PLATFORM_EVENTS_TOKEN`
соответствующие технические секреты платформы. Запустите `./gradlew :services:bots-gateway:bootRun`.
В соседнем `shawarma-client-web` Vite использует эти HTTP-порты по умолчанию.
Для локальной проверки без токенов ботов выполните `./gradlew :services:bots-gateway:test` с запущенным Docker.

#### Локальный Telegram без домена

Для разработки используйте отдельного бота со свободным `getUpdates` и пустым webhook.
Нужны Docker, JDK 25, Node 24, установленные зависимости соседнего `shawarma-client-web`
и локальный `.env` с `DB_PASSWORD`, `JWT_SECRET`, тремя `INTEGRATION_*` для учётных данных,
`GATEWAY_DB_PASSWORD`, `TELEGRAM_BOT_NAME`, `TELEGRAM_BOT_TOKEN` и `TELEGRAM_WEBHOOK_SECRET`.
Скрипт использует PostgreSQL из локального Compose-проекта и создаёт в нём базу `bots_gateway`.
Платформа слушает порт 18080, gateway — 18081.
При `TELEGRAM_POLLING=true` gateway получает обновления через Telegram Bot API.

**Mini App в Telegram.** На Windows с Docker Desktop и OpenSSH выполните в корне платформы
`py infra/local/bots.py`. Скрипт собирает соседний клиент, запускает Caddy на 127.0.0.1:18082
и открывает временный HTTPS-адрес через localhost.run. Сервис туннеля завершает TLS и видит трафик.
Используйте только тестовые данные. Публично доступны сборка клиента и разрешённые клиентские API.
После строк `Telegram polling connected` и `Telegram menu configured` нажмите «Открыть приложение»
рядом с полем ввода. Отправьте `/start` один раз, чтобы убрать старую клавиатуру. Команды `/menu` и
`/orders` возвращают кнопки для заказа и истории. При первом входе выберите «Продолжить с Telegram»
или привяжите существующий аккаунт. При смене адреса скрипт перезапускает gateway и обновляет меню.
Старые сообщения сохраняют прежние ссылки. При штатной остановке скрипт убирает временную кнопку.
Если SSH-соединение прервётся, запустите команду заново. Диагностика подключения доступна в `build/telegram-tunnel.log`.

**Админка и кухня.** Добавьте `--admin` к команде запуска, например `py infra/local/bots.py --admin`.
Нужны зависимости соседнего `shawarma-business-web`. На этой же базе работают
[кухня](http://127.0.0.1:5175/kitchen), [вход сотрудников](http://127.0.0.1:5175/login)
и [админка платформы](http://127.0.0.1:5175/admin). Порт 5175 доступен только на этом компьютере.
Если в `.env` не задан `ADMIN_PASSWORD`, скрипт генерирует пароль на один запуск в
`build/local-admin-password.txt` и удаляет файл при остановке.

Перед установкой webhook остановите локальный запуск с помощью Ctrl+C или `py infra/local/bots.py --stop`.
Контейнер PostgreSQL остаётся запущенным. Параметры `BOTS_CLIENT_DIR` и `BOTS_BUSINESS_DIR` позволяют
указать другие пути к локальным рабочим копиям фронтендов.

## Шаг 4. Настройка пути к файлу переменных в GitHub Actions Variables

Workflow [.github/workflows/cd.yaml](../../../.github/workflows/cd.yaml) считывает путь к серверному файлу через **GitHub Repository Variable** `DEPLOY_ENV_FILE`:

```yaml
env:
  COMPOSE_ENV_FILES: ${{ vars.DEPLOY_ENV_FILE }}
```

### 4.1. Через веб-интерфейс GitHub

1. Откройте репозиторий **`T-practicum/shawarma-platform`** на GitHub.
2. Перейдите во вкладку **Settings** (верхнее меню репозитория).
3. В левом боковом меню в блоке **Security** раскройте **Secrets and variables** и выберите **Actions**.
4. Переключитесь на вкладку **Variables** (рядом с *Secrets*).
   > [!IMPORTANT]
   > Добавлять нужно именно во вкладку **Variables**, а **не** в **Secrets**: в `cd.yaml` используется `${{ vars.DEPLOY_ENV_FILE }}`. В самой переменной хранится только путь к файлу, а не пароли — сами секреты остаются на сервере.
5. Нажмите кнопку **New repository variable**.
6. Заполните поля:
   - **Name:** `DEPLOY_ENV_FILE`
   - **Value:** абсолютный путь из вывода скрипта Шага 3, например:
     ```text
     /home/runner/.config/shawarma-platform/production.env
     ```
7. Нажмите **Add variable**.

### 4.2. Проверка формата значения

- Используйте **абсолютный путь** (`/home/<user>/...`), **не** используйте тильду `~` (`~/.config/...` не раскроется внутри кавычек в проверке `[[ ! -r "$COMPOSE_ENV_FILES" ]]` в `cd.yaml`).
- Не добавляйте кавычки и лишние пробелы вокруг пути.
- Файл должен быть доступен на чтение тому же пользователю, под которым запущен self-hosted runner (`chmod 600`, владелец `runner:runner`).

### 4.3. Альтернатива через GitHub CLI (`gh`)

Если локально авторизован `gh` с правами администратора репозитория:

```bash
gh variable set DEPLOY_ENV_FILE \
  --repo T-practicum/shawarma-platform \
  --body "/home/runner/.config/shawarma-platform/production.env"

gh variable list --repo T-practicum/shawarma-platform
```

---

## Шаг 5. Установка GitHub Self-Hosted Runner и привязка к rootless Docker

Workflow `cd.yaml` запускает деплой на раннере с набором меток:

```yaml
runs-on: [self-hosted, linux, shawarma-deploy]
```

### 5.1. Получение ссылки и токена регистрации

1. В репозитории на GitHub откройте **Settings → Actions → Runners**.
2. Нажмите **New self-hosted runner**.
3. Выберите **Linux** и архитектуру сервера (обычно **x64**).
4. Скопируйте из раздела **Download** URL актуального архива `actions-runner-linux-x64-*.tar.gz` и одноразовый токен `--token ...` из раздела **Configure** (токен действует 1 час).

### 5.2. Скачивание, регистрация с меткой `shawarma-deploy` и привязка к rootless Docker (под `runner`)

Выполните на сервере под пользователем `runner` (подставьте актуальные `RUNNER_URL` и `RUNNER_TOKEN` из GitHub UI):

```bash
bash -euo pipefail <<'EOF'
# === Подставьте значения со страницы Settings -> Actions -> Runners -> New self-hosted runner ===
RUNNER_URL="https://github.com/actions/runner/releases/download/v2.323.0/actions-runner-linux-x64-2.323.0.tar.gz"
RUNNER_TOKEN="PASTE_REGISTRATION_TOKEN_HERE"
REPO_URL="https://github.com/T-practicum/shawarma-platform"

if [[ "$(id -u)" -eq 0 ]]; then
  echo "Ошибка: регистрируйте runner под пользователем деплоя (runner), не под root." >&2
  exit 1
fi
if [[ "$RUNNER_TOKEN" == "PASTE_REGISTRATION_TOKEN_HERE" ]]; then
  echo "Ошибка: подставьте реальный RUNNER_TOKEN из GitHub UI." >&2
  exit 1
fi

mkdir -p "$HOME/actions-runner"
cd "$HOME/actions-runner"

curl -fsSL "$RUNNER_URL" -o actions-runner.tar.gz
tar xzf actions-runner.tar.gz
rm -f actions-runner.tar.gz

# Регистрируем runner с обязательной меткой shawarma-deploy из .github/workflows/cd.yaml
./config.sh \
  --unattended \
  --url "$REPO_URL" \
  --token "$RUNNER_TOKEN" \
  --name "$(hostname)-shawarma" \
  --labels "shawarma-deploy" \
  --replace

# Критично для rootless Docker: служба systemd runner не читает ~/.bashrc,
# поэтому пробрасываем XDG_RUNTIME_DIR и DOCKER_HOST через .env самого runner.
DEPLOY_UID="$(id -u)"
touch "$HOME/actions-runner/.env"
grep -vE '^(XDG_RUNTIME_DIR|DOCKER_HOST)=' "$HOME/actions-runner/.env" > "$HOME/actions-runner/.env.tmp" || true
cat >> "$HOME/actions-runner/.env.tmp" <<RUNNER_ENV
XDG_RUNTIME_DIR=/run/user/${DEPLOY_UID}
DOCKER_HOST=unix:///run/user/${DEPLOY_UID}/docker.sock
RUNNER_ENV
mv -f "$HOME/actions-runner/.env.tmp" "$HOME/actions-runner/.env"

echo "Runner зарегистрирован. Установите системную службу из-под root:"
echo "  cd ${HOME}/actions-runner && ./svc.sh install $(id -un) && ./svc.sh start && ./svc.sh status"
EOF
```

### 5.3. Запуск runner как systemd-службы (под `root`)

Вернитесь в сессию `root` (или выполните с `sudo`) и установите службу для пользователя `runner`:

```bash
cd /home/runner/actions-runner
./svc.sh install runner
./svc.sh start
./svc.sh status
```

Убедитесь на GitHub (**Settings → Actions → Runners**), что runner появился со статусом **Idle** (зелёный индикатор) и метками `self-hosted`, `linux`, `shawarma-deploy`.

---

## Шаг 6. Первый деплой стенда

### Вариант А (штатный — через GitHub Actions CI/CD)

1. Убедитесь, что:
   - `DEPLOY_ENV_FILE` задан в **GitHub Actions Variables** (Шаг 4);
   - self-hosted runner в статусе **Idle** (Шаг 5);
   - DNS-записи указывают на сервер (Шаг 1).
2. Влейте релизный PR в ветку `main` (или отправьте проверенный коммит в `main`).
3. Откройте вкладку **Actions** на GitHub:
   - сначала на GitHub-hosted раннерах (`ubuntu-24.04`) пройдут джобы **Backend checks**, **Frontend checks (admin)** и **Frontend checks (client)**;
   - после их успеха автоматически запустится джоба **CD / Deploy main to server** на вашем self-hosted runner;
   - `docker compose build` соберёт образы `app`, `admin`, `client`, `caddy`, `prometheus`, `alertmanager`, `grafana`, затем `docker compose up -d --no-build --wait --wait-timeout 180` поднимет стенд и дождётся `healthy` по healthcheck.

### Вариант Б (ручной первый запуск на сервере без ожидания merge в `main`)

Если нужно проверить стенд и выпуск TLS-сертификатов сразу, выполните под пользователем `runner`:

```bash
git clone --branch main --single-branch https://github.com/T-practicum/shawarma-platform.git ~/shawarma-bootstrap
cd ~/shawarma-bootstrap

COMPOSE_ENV_FILES="$HOME/.config/shawarma-platform/production.env" \
COMPOSE_FILE="compose.server.yaml" \
COMPOSE_PROFILES="server" \
SPRING_PROFILES_ACTIVE="prod" \
docker compose build

COMPOSE_ENV_FILES="$HOME/.config/shawarma-platform/production.env" \
COMPOSE_FILE="compose.server.yaml" \
COMPOSE_PROFILES="server" \
SPRING_PROFILES_ACTIVE="prod" \
docker compose up -d --no-build --wait --wait-timeout 180
```

После проверки каталог `~/shawarma-bootstrap` можно удалить (`rm -rf ~/shawarma-bootstrap`): все последующие деплои через GitHub CD будут управлять **теми же контейнерами и томами**, так как имя проекта `shawarma-platform` жёстко задано в `compose.server.yaml`.

---

## Шаг 7. Настройка алертинга, Dead Man's Switch и внешнего Uptime (Grafana Cloud IRM → Telegram)

### 7.1. Архитектура единой точки входа

Все сигналы собираются во внешнем бесплатном стеке **Grafana Cloud Free**, чтобы уведомления приходили даже при полном падении основного VPS:

| Поток | Маршрут сигнала | Что контролирует |
| --- | --- | --- |
| Внутренние алерты (17 правил) | `Prometheus → Alertmanager → GRAFANA_IRM_WEBHOOK_URL` | `5xx`, latency `p95`, HikariCP, PostgreSQL, CPU/RAM/диск, бизнес-метрики |
| Dead Man's Switch (пульс) | `Prometheus (Watchdog) → Alertmanager (раз в 5 мин) → DMS_WEBHOOK_URL` | Жив ли сам мониторинг на VPS (тревога при отсутствии пульса > 15 мин) |
| Внешний Uptime | `Grafana Cloud Synthetic Monitoring → Grafana Alerting → Grafana IRM` | Доступность клиентского сайта, админки, `/actuator/health/readiness`, Grafana и TLS |
| Доставка в Telegram | `Grafana IRM → Outgoing Webhooks → Telegram Bot API` | Единый чат или конкретная ветка (топик форума через `message_thread_id`) |

### 7.2. Подготовка Telegram-бота и получение `chat_id` / `message_thread_id`

1. Откройте `@BotFather` в Telegram, выполните `/newbot`, задайте имя и username бота и сохраните полученный **`<BOT_TOKEN>`**.
2. Откройте созданного бота и нажмите **Start** (для личных уведомлений) либо добавьте бота администратором в нужную Telegram-группу с правом публикации сообщений.
3. Отправьте любое тестовое сообщение в целевой чат (или в нужный топик, если в группе включены темы) и откройте в браузере:
   ```text
   https://api.telegram.org/bot<BOT_TOKEN>/getUpdates
   ```
4. Скопируйте из JSON-ответа:
   - **`<CHAT_ID>`** — значение `"chat": {"id": ...}` (для супергрупп начинается с `-100...`);
   - **`<TOPIC_ID>`** (только если в группе включены темы `"is_forum": true`) — значение `"message_thread_id"`.

### 7.3. Интеграция Alertmanager и Heartbeat (DMS) в Grafana Cloud IRM

1. Зарегистрируйте бесплатный стек **Grafana Cloud Free** (рекомендуется регион **Europe / EU** — ближе к серверу) и откройте `https://<stack>.grafana.net`.
2. Перейдите в **Alerts & IRM → IRM → Integrations → Monitoring Systems** и нажмите **+ New integration**.
3. Выберите тип **Alertmanager**, задайте имя `Shawarma Production` и нажмите **Create integration**.
4. На странице созданной интеграции скопируйте **HTTP Endpoint URL** — это значение для **`GRAFANA_IRM_WEBHOOK_URL`**.
5. На этой же странице откройте **Heartbeat Settings** (в блоке Heartbeat или меню `...`):
   - включите Heartbeat и выберите интервал **15 minutes** (трёхкратный запас к 5-минутному периоду `Watchdog`);
   - скопируйте **Heartbeat URL** — это значение для **`DMS_WEBHOOK_URL`**.

### 7.4. Отправка уведомлений в Telegram через Outgoing Webhooks (`Firing` и `Resolved`)

1. Перейдите в **Alerts & IRM → IRM → Integrations → Outgoing Webhooks** и нажмите **+ Create webhook** (выберите **Advanced webhook**).
2. Создайте первый вебхук для срабатываний (**Firing**):
   - **Name:** `Telegram — Firing`
   - **Enabled:** включён
   - **Trigger Type:** `Alert Group Created`
   - **Integrations:** оставьте пустым (*All integrations*), чтобы ловить все источники (Alertmanager, Heartbeat, Synthetic Monitoring)
   - **HTTP Method:** `POST`
   - **Webhook URL:** `https://api.telegram.org/bot<BOT_TOKEN>/sendMessage`
   - **Webhook Headers:**
     ```json
     {
       "Content-Type": "application/json"
     }
     ```
   - Обязательно переключите режим тела с *Forward whole payload data* на **Customise forwarded data** и вставьте в **Data** (уберите строку `"message_thread_id"`, если отправляете не в топик форума):
     ```json
     {
       "chat_id": <CHAT_ID>,
       "message_thread_id": <TOPIC_ID>,
       "text": {{ (
         "🔴 [FIRING] " ~ (alert_group.title | default("Alert"))
         ~ "\nИсточник: " ~ (integration.name | default("Grafana IRM"))
         ~ "\nУровень: " ~ ((alert_payload.commonLabels | default({})).severity | default("—"))
         ~ ("\nСуть: " ~ (alert_payload.commonAnnotations | default({})).summary if (alert_payload.commonAnnotations | default({})).summary else "")
         ~ ("\nДетали: " ~ (alert_payload.commonAnnotations | default({})).description if (alert_payload.commonAnnotations | default({})).description else "")
         ~ "\n\n" ~ (alert_group.permalinks.web | default(""))
       )[:3800] | tojson }}
     }
     ```
   - Нажмите **Save / Create**.
3. Создайте второй вебхук для восстановлений (**Resolved**) с теми же URL, Headers и режимом **Customise forwarded data**:
   - **Name:** `Telegram — Resolved`
   - **Enabled:** включён
   - **Trigger Type:** `Resolved`
   - **Data:**
     ```json
     {
       "chat_id": <CHAT_ID>,
       "message_thread_id": <TOPIC_ID>,
       "text": {{ (
         "🟢 [RESOLVED] " ~ (alert_group.title | default("Alert"))
         ~ "\nИсточник: " ~ (integration.name | default("Grafana IRM"))
         ~ "\nУровень: " ~ ((alert_payload.commonLabels | default({})).severity | default("—"))
         ~ ("\nЗакрыл: " ~ user.username if user and user.username else "\nЗакрыт автоматически (источник восстановился)")
         ~ ("\nСуть: " ~ (alert_payload.commonAnnotations | default({})).summary if (alert_payload.commonAnnotations | default({})).summary else "")
         ~ "\n\n" ~ (alert_group.permalinks.web | default(""))
       )[:3800] | tojson }}
     }
     ```
4. Проверьте оба вебхука на интеграции `Shawarma Production`:
   - откройте интеграцию и нажмите **Send demo alert**;
   - в карточке создавшегося демо-алерта проверьте в **Escalation timeline**, что вебхук `Telegram — Firing` завершился со `status 200`, а в Telegram пришло сообщение;
   - нажмите **Resolve** на этой демо-карточке и убедитесь, что в Telegram пришло `🟢 [RESOLVED] ...`.

### 7.5. Подключение `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` на сервере

На сервере под пользователем `runner` проверьте исходящую доступность Grafana Cloud, добавьте оба URL в `~/.config/shawarma-platform/production.env` и обновите контейнер `alertmanager`:

```bash
curl -I --max-time 5 https://grafana.com

# Впишите реальные URL, скопированные на шаге 7.3:
cat >> ~/.config/shawarma-platform/production.env <<'EOF'
GRAFANA_IRM_WEBHOOK_URL=https://oncall-prod-.../integrations/v1/alertmanager/<key>/
DMS_WEBHOOK_URL=https://oncall-prod-.../integrations/v1/alertmanager/<key>/heartbeat/
EOF
```

Если переменные добавлены уже после первого деплоя, пересоздайте `alertmanager` (или запустите повторный CD):

```bash
COMPOSE_ENV_FILES="$HOME/.config/shawarma-platform/production.env" \
COMPOSE_FILE="compose.server.yaml" \
COMPOSE_PROFILES="server" \
docker compose up -d alertmanager
```

В течение 1–5 минут на странице интеграции `Shawarma Production` в Grafana Cloud IRM статус **Heartbeat** должен стать зелёным (**Receiving**).

### 7.6. Настройка внешнего Uptime (Synthetic Monitoring)

1. В Grafana Cloud перейдите в **Testing & synthetics → Synthetics → Checks** и нажмите **+ Add new check** (**API Endpoint** / **HTTP**).
2. Создайте 4 проверки с частотой `1m`–`3m` и 1–2 европейскими локациями (например, *Frankfurt*, *Amsterdam*), чтобы не расходовать бесплатную квоту впустую:
   - **Client Frontend:** `https://shawarma.mooo.com/` (ожидается HTTP `200`, проверять валидность TLS-сертификата);
   - **Admin Frontend:** `https://shawarma.mooo.com/admin/` (ожидается HTTP `200`);
   - **Backend Readiness:** `https://shawarma.mooo.com/actuator/health/readiness` (ожидается HTTP `200` и наличие строки `"UP"` в теле ответа — проверяет и Spring Boot, и PostgreSQL);
   - **Grafana:** `https://grafana-shawarma.mooo.com/` (ожидается HTTP `200` или `302`).
3. В каждой проверке включите алертинг на падение пробы, а в **Alerts & IRM → Alerting → Contact points** убедитесь, что политика по умолчанию (**Notification policies**) направляет алерты в контакт типа **Grafana IRM** (тогда внешние падения пойдут в те же вебхуки Telegram из п. 7.4).

### 7.7. Проверка доставки отказа и восстановления (End-to-End)

Выполните живую проверку полного цикла под `runner` на сервере:

```bash
# 1. Имитируем отказ экспортера БД:
docker stop shawarma-platform-postgres-exporter-1
# Ждём 1–2 минуты → в Telegram должно прийти 🔴 [FIRING] PostgresDown

# 2. Возвращаем экспортер в работу:
docker start shawarma-platform-postgres-exporter-1
# Ждём ~1 минуту → в Telegram должно прийти 🟢 [RESOLVED] PostgresDown
```

---

## Шаг 8. Чек-лист проверки после первого размещения

### 8.1. Состояние контейнеров на сервере (под `runner`)

```bash
docker ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
```

Ожидаются запущенные (`Up`, для сервисов с healthcheck — `(healthy)`) все 11 контейнеров: `db`, `app`, `admin`, `client`, `caddy`, `postgres-exporter`, `node-exporter`, `cadvisor`, `alertmanager`, `prometheus`, `grafana`.

### 8.2. Внешняя проверка HTTPS и TLS (со своей рабочей машины)

```bash
curl --fail --show-error --max-time 10 https://shawarma.mooo.com/actuator/health/readiness
```

Ожидается HTTP `200` и тело `{"status":"UP"}` с доверенным сертификатом Let's Encrypt (без флага `-k`).

Откройте в браузере и проверьте:

| Компонент | Адрес | Что проверить |
| --- | --- | --- |
| Клиентский сайт | `https://shawarma.mooo.com/` | Загружается список точек и меню |
| Админка | `https://shawarma.mooo.com/admin/` | Загружается экран входа сотрудников |
| Swagger UI | `https://shawarma.mooo.com/swagger-ui/index.html` | Открывается OpenAPI UI, работает **Try it out** |
| Grafana | `https://grafana-shawarma.mooo.com/` | Вход с `GRAFANA_USER` / `GRAFANA_PASSWORD`, видны 3 дашборда в папке **Shawarma** |

### 8.3. Проверка безопасности

1. Внутренние endpoint-ы недоступны снаружи (ожидается HTTP `404`):
   ```bash
   curl -s -o /dev/null -w '%{http_code}\n' https://shawarma.mooo.com/actuator/prometheus
   ```
2. После первой проверки **смените пароли или отключите публичные демо-учётки**, созданные `prod`-миграцией Liquibase (`dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`, клиент `+79000000001`; пароль по умолчанию `shawarma-dev`).

### 8.4. Проверка метрик мониторинга (включая cAdvisor в rootless Docker)

Откройте Grafana → папка **Shawarma**:
- `01 · Shawarma — Business & Kitchen` — бизнес-метрики;
- `02 · Shawarma — Application (Uptime, Golden Signals & RED)` — все 6 таргетов Prometheus (`app`, `postgres`, `node`, `cadvisor`, `prometheus`, `alertmanager`) должны быть `UP`;
- `03 · Shawarma — Infrastructure (USE: Host, Docker & PostgreSQL)` — отображаются графики CPU/RAM контейнеров из `cadvisor` (подтверждает, что `DOCKER_SOCK` и `DOCKER_DATA_DIR` настроены верно).

Для прямой отладки Prometheus/Alertmanager с локального компьютера используйте SSH-туннель (не открывайте их наружу):

```bash
ssh -L 9090:127.0.0.1:9090 -L 9093:127.0.0.1:9093 runner@<SERVER_IP>
# Далее локально: http://127.0.0.1:9090/targets и http://127.0.0.1:9093
```

### 8.5. Проверка переживания перезагрузки (рекомендуется сразу после первого деплоя)

```bash
# Под root:
reboot
```

Через 1–2 минуты повторите проверку `curl https://shawarma.mooo.com/actuator/health/readiness` и убедитесь, что:
- rootless Docker стартовал сам (работает `loginctl enable-linger`);
- все контейнеры поднялись (`restart: unless-stopped`);
- GitHub self-hosted runner снова в статусе **Idle**.

---

## Шаг 9. Частые проблемы и диагностика

| Симптом | Причина | Как исправить |
| --- | --- | --- |
| `::error::Set DEPLOY_ENV_FILE to a readable server environment file` | Не задана переменная `DEPLOY_ENV_FILE`, она добавлена в *Secrets* вместо *Variables*, указана с `~` или файл недоступен пользователю runner | Проверьте **Settings → Secrets and variables → Actions → Variables**; задайте абсолютный путь `/home/runner/.config/shawarma-platform/production.env`; на сервере проверьте `ls -la /home/runner/.config/shawarma-platform/production.env` |
| `Cannot connect to the Docker daemon` в джобе CD | В `~/actions-runner/.env` не проброшены `XDG_RUNTIME_DIR` и `DOCKER_HOST`, или не включён `linger` | Проверьте `cat ~/actions-runner/.env`, `loginctl show-user runner -p Linger`, перезапустите службу runner (`./svc.sh restart`) |
| `bind: permission denied` на портах `80` или `443` у Caddy | Не применена настройка `ip_unprivileged_port_start=80` | Под `root`: `sysctl -n net.ipv4.ip_unprivileged_port_start` (должно быть `<= 80`); повторите п. 5 Шага 2 |
| `unshare(CLONE_NEWUSER): Operation not permitted` при установке rootless на Ubuntu 24.04 | AppArmor ограничивает unprivileged user namespaces | Под `root` создайте `/etc/apparmor.d/usr.bin.rootlesskit` и выполните `systemctl restart apparmor.service` (п. 6 Шага 2) |
| `Failed to connect to bus` при `dockerd-rootless-setuptool.sh` | Вход выполнен через `su - runner` без пользовательской systemd-сессии | Войдите заново через `ssh runner@<SERVER_IP>` или `machinectl shell runner@` |
| Нет метрик контейнеров в дашборде `03 · Infrastructure` | В `production.env` не заданы `DOCKER_SOCK` / `DOCKER_DATA_DIR` под UID пользователя | Проверьте `grep '^DOCKER_' ~/.config/shawarma-platform/production.env` и логи `docker logs shawarma-platform-cadvisor-1` |
| Caddy не выпускает TLS-сертификат | DNS не указывает на сервер или порт `80/tcp` закрыт в облачном firewall | Проверьте `dig +short <SITE_DOMAIN>`, доступность порта `80` снаружи и логи `docker logs shawarma-platform-caddy-1` |
| `app` падает с `password authentication failed for user "shawarma"` | `DB_PASSWORD` в `production.env` поменяли после того, как том `postgres_data` уже был инициализирован | Верните прежний пароль или обновите его внутри PostgreSQL (`docker exec -it shawarma-platform-db-1 psql -U shawarma -c "ALTER USER shawarma WITH PASSWORD '...';"`), затем перезапустите `app` и `postgres-exporter` |
| `Heartbeat` в Grafana IRM не переходит в `Receiving` | Не задан или неверный `DMS_WEBHOOK_URL`, `alertmanager` не пересоздавался после правки `.env`, либо нет доступа к `grafana.com` | Проверьте `grep -E '^(GRAFANA_IRM|DMS)_' ~/.config/shawarma-platform/production.env`, `curl -I https://grafana.com` и логи `docker logs shawarma-platform-alertmanager-1` |
| Демо-алерт в IRM есть, но в Telegram пусто | Не выбран режим **Customise forwarded data**, ошибка в `chat_id` / `message_thread_id` или у бота нет прав в группе | Откройте **Event details** в настройках вебхука и посмотрите ответ Telegram (обычно `400 Bad Request` с описанием причины) |
| При нажатии `Resolve` не приходит `🟢 [RESOLVED]` | Не создан второй Outgoing Webhook с **Trigger Type: `Resolved`** или у него выключен флаг **Enabled** | Создайте/включите вебхук `Telegram — Resolved` согласно п. 7.4 |
