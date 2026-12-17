# Бизнес-метрики и черновик порогов алертов

Документ описывает бизнес-метрики приложения, публикуемые на внутреннем endpoint `/actuator/prometheus` (наружу через Caddy не публикуется), и стартовые пороги алертов для согласования с Backend и QA.

## Подключённые бизнес-метрики

| Метрика в Prometheus | Тип | Теги | Что измеряет | Где фиксируется |
|---|---|---|---|---|
| `shawarma_orders_created_total` | Counter | `place_id` | Успешно оформленные заказы | `OrderCreationService` (после коммита) |
| `shawarma_order_amount_rub` (`_count`, `_sum`, `_bucket`) | Summary / Histogram | `place_id` | Сумма заказа в рублях (GMV, средний чек, перцентили) | `OrderCreationService` (после коммита) |
| `shawarma_orders_rejected_total` | Counter | `reason` | Отклонённые попытки оформить заказ по коду ошибки, включая отказы по лимитам и промокодам | `OrderCreationService` |
| `shawarma_orders_status_transitions_total` | Counter | `place_id`, `status` | Переходы заказов на кухне (`COOKING`, `READY`, `COMPLETED`, `CANCELLED`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_cancelled_total` | Counter | `place_id`, `reason` | Отмены заказов по бизнес-причинам (`OUT_OF_STOCK`, `KITCHEN_OVERLOADED`, `TECHNICAL_FAILURE`, `CLIENT_CANCELLED`, `CLIENT_NO_SHOW`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_queue_wait_seconds` (`_bucket`, `_sum`, `_count`) | Timer / Histogram | `place_id` | Время ожидания заказа в очереди до начала готовки (`cooking_started_at - created_at`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_cooking_duration_seconds` (`_bucket`, `_sum`, `_count`) | Timer / Histogram | `place_id` | Длительность приготовления (`ready_at - cooking_started_at`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_place_pause_events_total` | Counter | `place_id`, `action` (`pause` / `resume`) | Постановка точки на паузу и возобновление приёма заказов | `PlaceService` |
| `shawarma_stoplist_changes_total` | Counter | `place_id`, `item_type` (`MENU_ITEM` / `MODIFIER`), `action` (`disabled` / `enabled`) | Изменения доступности позиций и модификаторов в стоп-листе | `StopListService` (после коммита) |
| `shawarma_customer_registrations_total` | Counter | — | Успешные регистрации новых клиентов | `CustomerAuthService` (после коммита) |
| `shawarma_auth_logins_total` | Counter | `actor` (`customer` / `employee`), `result` (`success` / `failure`) | Попытки входа клиентов и сотрудников | `CustomerAuthService`, `EmployeeLoginService` |

Все метрики приложения имеют общий тег `application="shawarma"` и ограниченную кардинальность (без `user_id`, `order_id`, телефонов и логинов).

Для [лимитов оформления](../requirements/shared/platform_specification.md#2а-ограничения-на-оформление) используем причины `ORDER_TEMPORARILY_RESTRICTED`, `ACTIVE_ORDER_LIMIT_EXCEEDED`, `ORDER_COOLDOWN_ACTIVE`, `ORDER_QUANTITY_LIMIT_EXCEEDED`, `ORDER_VALUE_LIMIT_EXCEEDED`. Счётчик учитывает попытки, поэтому несколько отказов могут относиться к одному клиенту. Неявки отслеживаем отдельно по `shawarma_orders_cancelled_total{reason="CLIENT_NO_SHOW"}` в разрезе точек.

## Предлагаемые пороги алертов (на согласование с Backend и QA)

| Алерт | Условие (черновик) | Уровень | Зачем нужен |
|---|---|---|---|
| Высокая доля отмен заказов | Доля `CANCELLED` от созданных > 15% за 30 мин (при ≥ 5 заказах) | Warning | Перегрузка кухни или проблемы с наличием продуктов |
| Технические отмены заказов | `increase(shawarma_orders_cancelled_total{reason="TECHNICAL_FAILURE"}[15m]) >= 1` | Critical | Технический сбой на точке или в сервисе |
| Массовые отказы на оформлении | `increase(shawarma_orders_rejected_total{reason=~"ITEM_UNAVAILABLE|PLACE_NOT_ACCEPTING_ORDERS"}[15m]) >= 10` | Warning | Потеря продаж из-за стоп-листа или пауз |
| Долгое ожидание в очереди кухни | `p95` `shawarma_orders_queue_wait_seconds` > 10 мин в течение 15 мин | Warning | Кухня не успевает брать заказы в работу |
| Долгое приготовление | `p95` `shawarma_orders_cooking_duration_seconds` > 20 мин в течение 15 мин | Warning | Нарушение SLA приготовления |
| Всплеск неудачных логинов | `increase(shawarma_auth_logins_total{result="failure"}[5m]) >= 20` | Warning | Подбор паролей или сломанный вход |
| Массовое отключение позиций | `increase(shawarma_stoplist_changes_total{action="disabled"}[15m]) >= 5` на одной точке | Info / Warning | Заканчиваются ингредиенты или случайное отключение меню |

## Дашборды Grafana

Дашборды разделены по слоям в папке **Shawarma** (`infra/grafana/dashboards/`) и связаны общей панелью переходов:

1. **`01 · Shawarma — Business & Kitchen`** (`shawarma-business.json`) — только продуктовые и кухонные метрики (KPI за 24ч, средний чек, воронка статусов, SLA очереди и готовки, отмены/отказы, паузы точек, стоп-лист, аутентификация) с фильтром по `place_id`.
2. **`02 · Shawarma — Application (Uptime, Golden Signals & RED)`** (`shawarma-application.json`) — технические метрики Spring Boot: uptime таргетов и активные алерты, HTTP RED (RPS, 4xx/5xx, доля 5xx %, latency p50/p95/p99 и p95 по маршрутам), HikariCP и JVM (Heap, потоки, GC, CPU процесса).
3. **`03 · Shawarma — Infrastructure (USE: Host, Docker & PostgreSQL)`** (`shawarma-infrastructure.json`) — инфраструктурный уровень: хост (CPU, RAM, диск `/`, Load Average раздельно), контейнеры Docker (cAdvisor) и PostgreSQL (подключения, транзакции/deadlocks, Cache Hit Ratio).
