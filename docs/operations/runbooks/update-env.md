# Runbook: Обновление `production.env` и подтягивание новых переменных

Краткий сценарий для двух задач на работающем сервере:
1. **Подтянуть новые переменные** из обновлённого `.env.example` в существующий `~/.config/shawarma-platform/production.env` без перезаписи текущих паролей.
2. **Обновить значения** в `production.env` (вебхуки, домены, ротация паролей) и применить их к контейнерам.

> Все команды выполняются под серверным пользователем деплоя (`runner`), через `ssh runner@<SERVER_IP>` или `machinectl shell runner@`.

---

## 1. Подтянуть новые переменные из обновления (скрипт для терминала)

Скрипт:
- автоматически находит серверный `.env` (`~/.config/shawarma-platform/production.env`, `~/shawarma-keys/.env` или `./.env`), а если не находит — спрашивает путь (либо принимает `ENV_FILE=...`);
- предлагает выбрать источник актуального `.env.example`: локальный файл из checkout runner (по умолчанию — не требует токена для приватного репозитория), GitHub с `GITHUB_TOKEN` (`main`, `develop`, произвольная ветка/тег/коммит) или встроенный режим без шаблона;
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
  echo "Ошибка: файл '${ENV_FILE:-<не задан>}' не найден. Передайте ENV_FILE=... или используйте runbooks/first-deploy.md." >&2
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

## 2. Ручное изменение значений (и ротация паролей)

Откройте файл:

```bash
nano ~/.config/shawarma-platform/production.env
```

Правила формата:
- без пробелов вокруг `=` и без лишних кавычек;
- не используйте символ `$` в паролях/URL (если нужен буквально `$`, экранируйте как `$$`);
- **не добавляйте `COMPOSE_PROJECT_NAME`** (имя `shawarma-platform` зафиксировано в `compose.server.yaml`).

### Особые действия при смене конкретных переменных

| Переменная | Что нужно сделать кроме правки `production.env` |
| --- | --- |
| `GRAFANA_IRM_WEBHOOK_URL`, `DMS_WEBHOOK_URL`, `ACME_EMAIL`, `SITE_DOMAIN`, `GRAFANA_DOMAIN`, `GRAFANA_ROOT_URL` | Ничего дополнительного — достаточно применить Compose (Шаг 3). |
| `JWT_SECRET` | Сгенерируйте `openssl rand -base64 32`. После перезапуска `app` прежние access JWT станут недействительны. Действующие refresh-сессии смогут получить JWT с новым ключом. |
| `GRAFANA_PASSWORD` | `GF_SECURITY_ADMIN_PASSWORD` действует только на чистом томе. Для уже работающей Grafana также смените пароль в контейнере:<br>`docker exec shawarma-platform-grafana-1 grafana cli admin reset-admin-password '<NEW_PASSWORD>'` |
| `DB_PASSWORD` | `POSTGRES_PASSWORD` действует только при первом создании БД. Сначала обновите пароль внутри PostgreSQL, затем поменяйте в `production.env` и пересоздайте контейнеры:<br>`docker exec -i shawarma-platform-db-1 psql -U shawarma -d shawarma -c "ALTER USER shawarma WITH PASSWORD '<NEW_PASSWORD>';"` |

---

## 3. Применить изменения на сервере

### Вариант А — если вместе с `.env` выходит обновление кода (штатный CD)

Обновите `production.env` **до** деплоя, затем влейте PR в `main` (или перезапустите джобу **CD** в GitHub Actions). CD подхватит файл через `DEPLOY_ENV_FILE` и пересоздаст нужные контейнеры.

### Вариант Б — применить правки `.env` сразу на сервере (без пересборки образов)

Перейдите в рабочий checkout runner (там лежит актуальный `compose.server.yaml`), проверьте конфиг и обновите только затронутые контейнеры:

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
curl --fail --show-error --max-time 10 https://shawarma.mooo.com/actuator/health/readiness
```

---

## 4. Откат при ошибке

Если после правки контейнер не стартует или конфиг не проходит `docker compose config --quiet`, верните резервную копию и повторите `up -d --no-build`:

```bash
ls -lt ~/.config/shawarma-platform/production.env.bak.*
cp -p ~/.config/shawarma-platform/production.env.bak.<TIMESTAMP> \
      ~/.config/shawarma-platform/production.env
```

---

## 5. Локальный `.env` (для разработки)

Чтобы подтянуть новые ключи из `.env.example` в локальный `.env` без перезаписи существующих настроек:

```bash
# Посмотреть, какие ключи появились в .env.example, но отсутствуют в .env
comm -23 \
  <(grep -E '^[A-Z0-9_]+=' .env.example | cut -d= -f1 | sort) \
  <(grep -E '^[A-Z0-9_]+=' .env | cut -d= -f1 | sort)

# Заполнить пустые локальные секреты (DB_PASSWORD, JWT_SECRET, GRAFANA_PASSWORD)
make init
```
