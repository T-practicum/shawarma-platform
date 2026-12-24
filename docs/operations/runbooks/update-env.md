# Runbook: Обновление `production.env` (через Ansible и напрямую на сервере)

Инструкция по обновлению серверного `production.env`, добавлению новых переменных и ротации секретов. Поддерживаются два способа:

1. **Через Infisical и Ansible (основной)** — для сервера, развёрнутого по [first-deploy.md](first-deploy.md). Файл `/home/deploy/shawarma/production.env` генерируется автоматически из `group_vars/prod.yml` и секретов Infisical.
2. **Напрямую на сервере (без Ansible / legacy)** — для ручного стенда по [first-deploy-manual.md](first-deploy-manual.md) или экстренной отладки.

> [!NOTE]
> Для генерации криптостойких паролей и ключей (`DB_PASSWORD`, `JWT_SECRET`, `ADMIN_PASSWORD`, `MEDIA_S3_*`, `GRAFANA_PASSWORD`) используйте [runbooks/generate-secrets.md](generate-secrets.md).

---

## Способ 1 (основной). Обновление через Infisical и Ansible

На сервере под управлением Ansible файл `/home/deploy/shawarma/production.env` рендерится из шаблона [infra/ansible/roles/deploy_prep/templates/production.env.j2](../../../infra/ansible/roles/deploy_prep/templates/production.env.j2). **Не редактируйте его вручную на сервере** — следующий прогон Ansible перезапишет локальные правки.

### 1.1. Где менять значения

- **Секреты** (`DB_PASSWORD`, `JWT_SECRET`, `ADMIN_PASSWORD`, `MEDIA_S3_ACCESS_KEY`, `MEDIA_S3_SECRET_KEY`, `GRAFANA_PASSWORD`, домены, вебхуки) — обновите в **Infisical** (окружение `prod`, пути `/app`, `/cloudflare`, `/grafana`). Для ротации паролей сгенерируйте значения по [generate-secrets.md](generate-secrets.md).
- **Несекретные параметры** (`app_port`, `db_name`, `media_s3_bucket`, `acme_email`, `grafana_user` и т.д.) — измените в [infra/ansible/group_vars/prod.yml](../../../infra/ansible/group_vars/prod.yml).
- **Новые переменные окружения** — добавьте ключ в `.env.example`, при необходимости в `group_vars/prod.yml` / Infisical и в шаблон `production.env.j2` (проверка контракта `infra/ci/env_contract.py` в CI подтвердит согласованность).

> Если вы меняете `DB_PASSWORD` или `GRAFANA_PASSWORD` на работающем стенде, сначала ознакомьтесь с разделом [«Особые действия при ротации конкретных переменных»](#особые-действия-при-ротации-конкретных-переменных).

### 1.2. Синхронизация `production.env` на сервере через Ansible

1. Откройте **GitHub → Actions → Ansible → Run workflow** на ветке `main`.
2. При необходимости сначала выполните сухой прогон с `mode = check` и `tags = deploy_prep` (`--check --diff`).
3. Запустите workflow с `mode = apply` и `tags = deploy_prep` — Ansible обновит `/home/deploy/shawarma/production.env` с правами `0600` без повторного прогона ролей `base` и `docker` (секреты скрыты через `no_log: true`).

> При `push` в ветку `main` workflow `CI` после проверок и публикации образов в GHCR автоматически запускает `Ansible (mode: apply, tags: deploy_prep)` и сразу после него `CD`.

### 1.3. Применение обновлённого `production.env` к контейнерам

- **Штатный вариант (через GitHub Actions):** запустите **Actions → CD → Run workflow** на `main` (с пустым `image_tag` для текущего `main` или с нужным тегом из GHCR, например `sha-abc1234`) либо дождитесь автодеплоя после merge в `main`.
- **Быстро без повторного скачивания/сборки образов (по SSH под `deploy`):**
  ```bash
  ssh deploy@<SERVER_IP>
  cd /home/deploy/shawarma/src
  DEPLOYED_TAG="$(cat /home/deploy/shawarma/.deployed-tag 2>/dev/null || echo latest)"

  COMPOSE_ENV_FILES="/home/deploy/shawarma/production.env" \
  COMPOSE_FILE="compose.server.yaml" \
  COMPOSE_PROFILES="server" \
  SPRING_PROFILES_ACTIVE="prod" \
  IMAGE_TAG="$DEPLOYED_TAG" \
  docker compose config --quiet

  COMPOSE_ENV_FILES="/home/deploy/shawarma/production.env" \
  COMPOSE_FILE="compose.server.yaml" \
  COMPOSE_PROFILES="server" \
  SPRING_PROFILES_ACTIVE="prod" \
  IMAGE_TAG="$DEPLOYED_TAG" \
  docker compose up -d --no-build --wait --wait-timeout 180
  ```

Проверьте состояние стенда:

```bash
docker ps --format 'table {{.Names}}\t{{.Status}}'
curl --fail --show-error --max-time 10 https://shawarma.liexer.tech/actuator/health/readiness
```

---

## Способ 2 (напрямую на сервере, без Ansible)

> [!WARNING]
> Используйте этот способ для стенда, развёрнутого вручную по [first-deploy-manual.md](first-deploy-manual.md). Если сервер управляется Ansible, любые ручные правки в `/home/deploy/shawarma/production.env` будут перезаписаны при следующем запуске workflow `Ansible (mode: apply)`.
> Все команды ниже выполняются под серверным пользователем деплоя (`runner` или `deploy`).

### 2.1. Подтянуть новые переменные из `.env.example` (скрипт для терминала)

Скрипт:
- автоматически находит серверный `.env` (`/home/deploy/shawarma/production.env`, `~/.config/shawarma-platform/production.env`, `~/shawarma-keys/.env` или `./.env`), а если не находит — спрашивает путь (либо принимает `ENV_FILE=...`);
- предлагает выбрать источник актуального `.env.example`: локальный файл из checkout (по умолчанию — не требует токена для приватного репозитория), GitHub с `GITHUB_TOKEN` (`main`, `develop`, произвольная ветка/тег/коммит) или встроенный режим без шаблона;
- делает резервную копию `.env` с правами `0600`;
- добавляет **только отсутствующие** ключи из `.env.example`, не трогая существующие значения;
- заполняет пустые или отсутствующие серверные параметры (`SPRING_PROFILES_ACTIVE=prod`, `DOCKER_SOCK`, `DOCKER_DATA_DIR`, `GRAFANA_ROOT_URL`) и автогенерирует пустые секреты (`DB_PASSWORD`, `JWT_SECRET`, `GRAFANA_PASSWORD`);
- выводит список добавленных ключей (без вывода секретов в терминал) и список ключей, которые остались пустыми.

```bash
bash -euo pipefail <<'EOF'
ENV_FILE="${ENV_FILE:-}"
REPO="T-practicum/shawarma-platform"
DEFAULT_LOCAL_TEMPLATE="${HOME}/actions-runner/_work/shawarma-platform/shawarma-platform/.env.example"
BRANCH="${BRANCH:-}"
TEMPLATE_FILE="${TEMPLATE_FILE:-}"
GH_AUTH_TOKEN="${GITHUB_TOKEN:-${GH_TOKEN:-}}"

# 0. Находим серверный файл с переменными (или спрашиваем путь)
if [[ -z "$ENV_FILE" ]]; then
  for candidate in \
    "/home/deploy/shawarma/production.env" \
    "${HOME}/.config/shawarma-platform/production.env" \
    "${HOME}/shawarma-keys/.env" \
    "${HOME}/shawarma-keys/production.env" \
    "./.env"; do
    if [[ -f "$candidate" ]]; then
      ENV_FILE="$candidate"
      break
    fi
  done
fi

if [[ -z "$ENV_FILE" && -r /dev/tty ]]; then
  printf 'Путь к серверному .env (не найден по стандартным путям): ' > /dev/tty
  IFS= read -r ENV_FILE < /dev/tty
fi

ENV_FILE="${ENV_FILE/#\~/$HOME}"
if [[ -z "$ENV_FILE" || ! -f "$ENV_FILE" ]]; then
  echo "Ошибка: файл '${ENV_FILE:-<не задан>}' не найден. Передайте ENV_FILE=... или используйте runbooks/first-deploy-manual.md." >&2
  exit 1
fi

umask 077

# 1. Выбираем источник актуального .env.example (если не переданы BRANCH или TEMPLATE_FILE)
TMP_TEMPLATE=""
cleanup() {
  if [[ -n "$TMP_TEMPLATE" ]]; then
    rm -f "$TMP_TEMPLATE"
  fi
}
trap cleanup EXIT

SKIP_TEMPLATE=0
if [[ -z "$TEMPLATE_FILE" && -z "$BRANCH" ]]; then
  if [[ ! -r /dev/tty ]]; then
    echo "Ошибка: нет интерактивного терминала. Передайте TEMPLATE_FILE=... или BRANCH=... (с GITHUB_TOKEN для приватного репо)." >&2
    exit 1
  fi

  cat > /dev/tty <<MENU
Найден файл: ${ENV_FILE}
Откуда взять актуальный .env.example?
  1) Локальный файл на сервере (по умолчанию, работает без токена)
  2) GitHub — ветка main (для приватного репо нужен GITHUB_TOKEN)
  3) GitHub — ветка develop (для приватного репо нужен GITHUB_TOKEN)
  4) GitHub — указать другую ветку / тег / коммит
  5) Без шаблона (заполнить только обязательные серверные ключи и секреты)
MENU
  printf 'Выбор [1-5, Enter = 1]: ' > /dev/tty
  IFS= read -r CHOICE < /dev/tty

  case "${CHOICE:-1}" in
    1)
      printf 'Путь к .env.example [Enter = %s]: ' "$DEFAULT_LOCAL_TEMPLATE" > /dev/tty
      IFS= read -r TEMPLATE_FILE < /dev/tty
      TEMPLATE_FILE="${TEMPLATE_FILE:-$DEFAULT_LOCAL_TEMPLATE}"
      ;;
    2) BRANCH="main" ;;
    3) BRANCH="develop" ;;
    4)
      printf 'Введите имя ветки, тега или SHA коммита: ' > /dev/tty
      IFS= read -r BRANCH < /dev/tty
      if [[ -z "$BRANCH" ]]; then
        echo "Ошибка: ссылка Git не указана." >&2
        exit 1
      fi
      ;;
    5) SKIP_TEMPLATE=1 ;;
    *)
      echo "Ошибка: неизвестный вариант '${CHOICE}'." >&2
      exit 1
      ;;
  esac
fi

if [[ "$SKIP_TEMPLATE" -eq 1 ]]; then
  SOURCE_LABEL="без шаблона (только серверные ключи)"
elif [[ -n "$TEMPLATE_FILE" ]]; then
  # Раскрываем ведущую тильду, если пользователь ввёл ~/...
  TEMPLATE_FILE="${TEMPLATE_FILE/#\~/$HOME}"
  if [[ ! -r "$TEMPLATE_FILE" ]]; then
    echo "Ошибка: локальный файл '${TEMPLATE_FILE}' не найден или недоступен для чтения." >&2
    exit 1
  fi
  SOURCE_LABEL="локальный файл (${TEMPLATE_FILE})"
else
  TMP_TEMPLATE="$(mktemp)"
  RAW_URL="https://raw.githubusercontent.com/${REPO}/${BRANCH}/.env.example"
  CURL_ARGS=(-fsSL)
  if [[ -n "$GH_AUTH_TOKEN" ]]; then
    CURL_ARGS+=(-H "Authorization: Bearer ${GH_AUTH_TOKEN}")
  fi
  if ! curl "${CURL_ARGS[@]}" "$RAW_URL" -o "$TMP_TEMPLATE"; then
    if [[ -z "$GH_AUTH_TOKEN" && -r /dev/tty ]]; then
      echo "GitHub вернул ошибку (для приватного репозитория нужен токен с правом Contents: Read)." >&2
      printf 'Введите GitHub PAT (скрыт, Enter — прервать): ' > /dev/tty
      IFS= read -rs GH_AUTH_TOKEN < /dev/tty
      printf '\n' > /dev/tty
      if [[ -n "$GH_AUTH_TOKEN" ]] && curl -fsSL -H "Authorization: Bearer ${GH_AUTH_TOKEN}" "$RAW_URL" -o "$TMP_TEMPLATE"; then
        :
      else
        echo "Ошибка: не удалось скачать ${RAW_URL}. Выберите вариант 1 (локальный файл) или 5 (без шаблона)." >&2
        exit 1
      fi
    else
      echo "Ошибка: не удалось скачать ${RAW_URL}. Проверьте имя ветки/токен или выберите вариант 1/5." >&2
      exit 1
    fi
  fi
  TEMPLATE_FILE="$TMP_TEMPLATE"
  SOURCE_LABEL="GitHub (${REPO}@${BRANCH})"
fi

# 2. Бэкап текущего файла с сохранением прав 0600
BACKUP_FILE="${ENV_FILE}.bak.$(date +%Y%m%d-%H%M%S)"
cp -p "$ENV_FILE" "$BACKUP_FILE"

ADDED_KEYS=()
FILLED_KEYS=()

get_var() {
  local file="$1" key="$2"
  grep -E "^${key}=" "$file" | tail -n 1 | cut -d= -f2- || true
}

set_if_empty() {
  local file="$1" key="$2" val="$3"
  local cur=""
  if grep -qE "^${key}=" "$file"; then
    cur="$(get_var "$file" "$key")"
    [[ -n "$cur" ]] && return 1
    local tmp
    tmp="$(mktemp "${file}.XXXXXX")"
    while IFS= read -r line || [[ -n "$line" ]]; do
      if [[ "$line" == "${key}="* ]]; then
        printf '%s=%s\n' "$key" "$val"
      else
        printf '%s\n' "$line"
      fi
    done < "$file" > "$tmp"
    chmod 600 "$tmp"
    mv -f "$tmp" "$file"
  else
    printf '%s=%s\n' "$key" "$val" >> "$file"
  fi
  return 0
}

ensure_key() {
  local file="$1" key="$2" default_val="$3"
  if ! grep -qE "^${key}=" "$file"; then
    printf '%s=%s\n' "$key" "$default_val" >> "$file"
    ADDED_KEYS+=("$key")
  fi
}

# 3. Дописываем отсутствующие ключи из .env.example (или базовый набор мониторинга)
if [[ "$SKIP_TEMPLATE" -eq 0 ]]; then
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ "$line" =~ ^[A-Z0-9_]+= ]] || continue
    key="${line%%=*}"
    if ! grep -qE "^${key}=" "$ENV_FILE"; then
      printf '%s\n' "$line" >> "$ENV_FILE"
      ADDED_KEYS+=("$key")
    fi
  done < "$TEMPLATE_FILE"
else
  ensure_key "$ENV_FILE" GRAFANA_DOMAIN "grafana-shawarma.mooo.com"
  ensure_key "$ENV_FILE" GRAFANA_USER "admin"
  ensure_key "$ENV_FILE" GRAFANA_PASSWORD ""
  ensure_key "$ENV_FILE" GRAFANA_IRM_WEBHOOK_URL ""
  ensure_key "$ENV_FILE" DMS_WEBHOOK_URL ""
fi

# 4. Заполняем серверные параметры и пустые секреты (не трогая уже заданные!)
DEPLOY_UID="$(id -u)"
GRAFANA_DOMAIN_VAL="$(get_var "$ENV_FILE" GRAFANA_DOMAIN)"
GRAFANA_DOMAIN_VAL="${GRAFANA_DOMAIN_VAL:-grafana-shawarma.mooo.com}"

set_if_empty "$ENV_FILE" SPRING_PROFILES_ACTIVE "prod" && FILLED_KEYS+=("SPRING_PROFILES_ACTIVE") || true
set_if_empty "$ENV_FILE" DOCKER_SOCK "/run/user/${DEPLOY_UID}/docker.sock" && FILLED_KEYS+=("DOCKER_SOCK") || true
set_if_empty "$ENV_FILE" DOCKER_DATA_DIR "${HOME}/.local/share/docker" && FILLED_KEYS+=("DOCKER_DATA_DIR") || true
set_if_empty "$ENV_FILE" GRAFANA_ROOT_URL "https://${GRAFANA_DOMAIN_VAL}/" && FILLED_KEYS+=("GRAFANA_ROOT_URL") || true

set_if_empty "$ENV_FILE" DB_PASSWORD "$(openssl rand -hex 32)" && FILLED_KEYS+=("DB_PASSWORD") || true
set_if_empty "$ENV_FILE" JWT_SECRET "$(openssl rand -base64 32 | tr -d '\n')" && FILLED_KEYS+=("JWT_SECRET") || true
set_if_empty "$ENV_FILE" GRAFANA_PASSWORD "$(openssl rand -base64 24 | tr '+/' '-_' | tr -d '=\n')" && FILLED_KEYS+=("GRAFANA_PASSWORD") || true

chmod 600 "$ENV_FILE"

# 5. Итоговый отчёт
fmt_keys() {
  if [[ $# -eq 0 ]]; then
    printf 'нет'
  else
    printf '%s' "$*"
  fi
}

echo "================================================================"
echo "Источник шаблона: ${SOURCE_LABEL}"
echo "Файл обновлён: ${ENV_FILE}"
echo "Резервная копия: ${BACKUP_FILE}"
echo "Добавлены ключи (${#ADDED_KEYS[@]}): $(fmt_keys ${ADDED_KEYS[@]+"${ADDED_KEYS[@]}"})"
echo "Автозаполнены пустые значения (${#FILLED_KEYS[@]}): $(fmt_keys ${FILLED_KEYS[@]+"${FILLED_KEYS[@]}"})"

EMPTY_KEYS=()
while IFS= read -r line || [[ -n "$line" ]]; do
  if [[ "$line" =~ ^([A-Z0-9_]+)=[[:space:]]*$ ]]; then
    EMPTY_KEYS+=("${BASH_REMATCH[1]}")
  fi
done < "$ENV_FILE"
echo "Остались пустыми (заполните вручную при необходимости): $(fmt_keys ${EMPTY_KEYS[@]+"${EMPTY_KEYS[@]}"})"
echo "================================================================"
EOF
```

Если скрипт сгенерировал новый `GRAFANA_PASSWORD`, его можно посмотреть командой:

```bash
grep '^GRAFANA_PASSWORD=' ~/.config/shawarma-platform/production.env
```

---

### 2.2. Ручное редактирование значений на сервере

Откройте файл:

```bash
nano ~/.config/shawarma-platform/production.env
```

Правила формата:
- без пробелов вокруг `=` и без лишних кавычек;
- не используйте символ `$` в паролях/URL (если нужен буквально `$`, экранируйте как `$$`);
- **не добавляйте `COMPOSE_PROJECT_NAME`** (имя `shawarma-platform` зафиксировано в `compose.server.yaml`).

### 2.3. Применение ручных правок на сервере

- **Через штатный CD:** обновите `production.env` до деплоя и запустите workflow **CD**.
- **Сразу на сервере без пересборки образов:** перейдите в рабочий checkout (например, `~/actions-runner/_work/shawarma-platform/shawarma-platform`), проверьте конфиг и обновите только затронутые контейнеры:

```bash
cd ~/actions-runner/_work/shawarma-platform/shawarma-platform

COMPOSE_ENV_FILES="$HOME/.config/shawarma-platform/production.env" \
COMPOSE_FILE="compose.server.yaml" \
COMPOSE_PROFILES="server" \
SPRING_PROFILES_ACTIVE="prod" \
docker compose config --quiet

COMPOSE_ENV_FILES="$HOME/.config/shawarma-platform/production.env" \
COMPOSE_FILE="compose.server.yaml" \
COMPOSE_PROFILES="server" \
SPRING_PROFILES_ACTIVE="prod" \
docker compose up -d --no-build --wait --wait-timeout 180
```

Проверьте состояние:

```bash
docker ps --format 'table {{.Names}}\t{{.Status}}'
curl --fail --show-error --max-time 10 https://shawarma.liexer.tech/actuator/health/readiness
```

### 2.4. Откат при ошибке

Если после ручной правки контейнер не стартует или конфиг не проходит `docker compose config --quiet`, верните резервную копию и повторите `up -d --no-build`:

```bash
ls -lt ~/.config/shawarma-platform/production.env.bak.*
cp -p ~/.config/shawarma-platform/production.env.bak.<TIMESTAMP> \
      ~/.config/shawarma-platform/production.env
```

---

## Особые действия при ротации конкретных переменных

Актуально для **обоих** способов (и через Infisical + Ansible, и при ручной правке на сервере):

| Переменная | Что нужно сделать кроме обновления Infisical / `production.env` |
| --- | --- |
| `GRAFANA_IRM_WEBHOOK_URL`, `DMS_WEBHOOK_URL`, `ACME_EMAIL`, `SITE_DOMAIN`, `GRAFANA_DOMAIN`, `GRAFANA_ROOT_URL`, `ADMIN_PASSWORD`, `MAX_ENABLED`, `MAX_BOT_NAME`, `BOTS_COMPOSE_PROFILE` | Ничего дополнительного — достаточно применить Compose (или CD); образы пересобирать не нужно. |
| `TF_VAR_grafana_telegram_channel_id`, `TF_VAR_grafana_telegram_warning_channel_id` | Обновляются в Infisical (`/grafana`) и применяются через **Terraform (GitOps)** (`apply = true`), а не через `production.env`. |
| `JWT_SECRET` | Сгенерируйте новый ключ по [generate-secrets.md](generate-secrets.md). После перезапуска `app` прежние access JWT станут недействительны; действующие refresh-сессии получат новые access JWT. |
| `MEDIA_S3_ACCESS_KEY`, `MEDIA_S3_SECRET_KEY` | После обновления ключей пересоздайте оба контейнера (`photo-storage` и `app`), чтобы SeaweedFS перечитал политику доступа к бакету. |
| `GRAFANA_PASSWORD` | `GF_SECURITY_ADMIN_PASSWORD` действует только на чистом томе. Для уже работающей Grafana также смените пароль в контейнере:<br>`docker exec shawarma-platform-grafana-1 grafana cli admin reset-admin-password '<NEW_PASSWORD>'` |
| `DB_PASSWORD` | `POSTGRES_PASSWORD` действует только при первом создании БД. Сначала обновите пароль внутри PostgreSQL, затем поменяйте в Infisical / `production.env` и пересоздайте контейнеры (`app`, `postgres-exporter`):<br>`docker exec -i shawarma-platform-db-1 psql -U shawarma -d shawarma -c "ALTER USER shawarma WITH PASSWORD '<NEW_PASSWORD>';"` |
| `GATEWAY_DB_PASSWORD` | Обновите пароль роли `bots_gateway` внутри PostgreSQL одновременно с обновлением в Infisical / `production.env` и перезапустите `bots-gateway`. |

---

## Локальный `.env` (для разработки)

Чтобы подтянуть новые ключи из `.env.example` в локальный `.env` без перезаписи существующих настроек:

```bash
# Посмотреть, какие ключи появились в .env.example, но отсутствуют в .env
comm -23 \
  <(grep -E '^[A-Z0-9_]+=' .env.example | cut -d= -f1 | sort) \
  <(grep -E '^[A-Z0-9_]+=' .env | cut -d= -f1 | sort)

# Заполнить пустые локальные секреты (DB_PASSWORD, JWT_SECRET, GRAFANA_PASSWORD)
make init
```
