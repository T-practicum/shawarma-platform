# C4 — контейнерная диаграмма платформы

Актуализация: 24.12.2026, `main` (`27c8147`).

Уровень контейнеров: приложения, хранилища и внешние интеграции. К1 и К2 — модули одного Spring Boot-приложения, а не два независимых сервиса.

```mermaid
flowchart TD
    Client["Клиент"]
    Staff["Повар / менеджер"]
    Operator["Оператор платформы"]
    Messenger["Telegram / MAX"]

    subgraph Platform["Shawarma Platform"]
        Proxy["Caddy — HTTPS, маршрутизация"]
        Web["Клиентский SPA / Mini App"]
        Admin["Бизнесовый SPA / администрация"]
        subgraph Core["Spring Boot — модульный монолит"]
            C1["К1 — клиент, корзина, оформление"]
            C2["К2 — кухня, точка, меню, персонал"]
        end
        Gateway["Bots Gateway"]
        subgraph Postgres["PostgreSQL — один сервер, разные БД"]
            DB[("БД платформы")]
            GDB[("bots_gateway")]
        end
        Media[("SeaweedFS — фото")]
    end

    Client -->|Браузер| Proxy
    Staff -->|Бизнесовый интерфейс| Proxy
    Operator -->|Административный интерфейс| Proxy
    Client -->|QR / бот| Messenger
    Messenger -->|Webhook| Proxy
    Messenger -->|Запуск Mini App| Proxy
    Proxy -->|Статика| Web
    Proxy -->|Статика| Admin
    Web -->|HTTPS REST через Caddy| Proxy
    Admin -->|HTTPS REST через Caddy| Proxy
    Proxy -->|Публичный API| Core
    Proxy -->|integrations/v1| Gateway
    C1 -->|Чтение / запись| DB
    C2 -->|Чтение / запись| DB
    Core -->|Объекты фото| Media
    Gateway -->|Внутренний HTTP API| Core
    Gateway -->|API отправки сообщений| Messenger
    Gateway -->|Подписки и доставка| GDB
```

**Границы ответственности**

- К1 и К2 согласуют данные через общую БД платформы. Межконтурной HTTP-передачи заказа нет.
- Публичные запросы маршрутизируются Caddy. Служебный API `/internal/v1` не доступен через публичный прокси.
- Gateway проверяет данные внешней идентичности, использует внутренний API и читает курсорную ленту статусов. Он хранит собственные технические данные в отдельной БД и обращается к API мессенджеров для доставки сообщений.
- Фото хранятся в S3-совместимом хранилище; метаданные и привязки — в БД платформы.

Развёртывание, наблюдаемость и зависимости сервисов см. [SRE](../operations/README.md), [Compose](../../compose.server.yaml). Контракты: [клиентский](../api/client_api.yaml), [бизнесовый](../api/backend_api.yaml), [служебный](../api/integration_api.yaml), [Gateway](../api/bots_gateway.yaml).
