# Runbook: Генерация секретов приложения

Генерация криптостойких секретов приложения для **Infisical (`/app`)** или серверного файла `production.env` перед первичным развёртыванием или плановой ротацией.

## Что генерируется

| Переменная | Формат | Назначение |
| --- | --- | --- |
| `DB_PASSWORD` | 40 символов (`A-Za-z0-9`) | Пароль пользователя PostgreSQL (`db`, `app`, `postgres-exporter`) |
| `JWT_SECRET` | Стандартный Base64 от 48 случайных байт | Ключ подписи JWT в Spring Security |
| `ADMIN_PASSWORD` | 40 символов (`A-Za-z0-9`) | Секрет заголовка `X-Admin-Password` для `/api/v1/admin/**` |
| `MEDIA_S3_ACCESS_KEY` | 24 символа (`A-Za-z0-9`) | Ключ доступа приложения к бакету SeaweedFS S3 |
| `MEDIA_S3_SECRET_KEY` | 40 символов (`A-Za-z0-9`) | Секретный ключ приложения для SeaweedFS S3 |
| `GRAFANA_PASSWORD` | 32 символа (`A-Za-z0-9`) | Пароль администратора Grafana (`GRAFANA_USER`) |

Ограничение алфавита `A-Za-z0-9` для паролей и ключей S3 гарантирует, что значения не содержат `$`, кавычек и спецсимволов URL, поэтому не ломают Docker Compose, `.env`, bash и строки подключения JDBC/S3.

## Скрипт генерации

Мини-скрипт на стандартном Python 3 (без внешних зависимостей, использует криптостойкий модуль `secrets`) выводит готовый набор переменных в формате `KEY=VALUE`:

```bash
python3 - <<'EOF'
import base64, secrets, string

ALPHABET = string.ascii_letters + string.digits
gen = lambda n: "".join(secrets.choice(ALPHABET) for _ in range(n))

items = {
    "DB_PASSWORD": gen(40),
    "JWT_SECRET": base64.b64encode(secrets.token_bytes(48)).decode(),
    "ADMIN_PASSWORD": gen(40),
    "MEDIA_S3_ACCESS_KEY": gen(24),
    "MEDIA_S3_SECRET_KEY": gen(40),
    "GRAFANA_PASSWORD": gen(32),
}

for k, v in items.items():
    print(f"{k}={v}")
EOF
```

## Куда переносить и меры предосторожности

1. Перенесите сгенерированные значения сразу в менеджер секретов (**Infisical**, окружение `prod`, путь `/app`) либо в серверный `production.env` с правами `0600`.
2. Очистите буфер обмена и терминал/историю после переноса; **никогда не сохраняйте вывод в Git**.
3. После обновления секретов в Infisical примените конфигурацию на сервере (workflow `Ansible` или ручное обновление `production.env`).

> [!WARNING]
> При ротации секретов на **уже работающем** стенде одной замены значений в Infisical / `production.env` недостаточно для `DB_PASSWORD` и `GRAFANA_PASSWORD` — требуется также сменить пароли внутри PostgreSQL и Grafana. Порядок действий при ротации описан в [runbooks/update-env.md](update-env.md).
