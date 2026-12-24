# Метрики и алерты Shawarma

Prometheus опрашивает цели и вычисляет правила каждые 15 секунд. В таблицах окно входит в условие, а `for` показывает, сколько времени условие должно непрерывно выполняться. Прочерк означает срабатывание при первой подходящей оценке. Название открывает инструкцию дежурного.

Spring Boot отдаёт метрики на внутреннем `/actuator/prometheus`. У опционального Bots Gateway сохраняются только ряды `bots_*` и служебные метрики опроса. Отключённый профиль не создаёт цель.

## Подключённые бизнес-метрики

Micrometer регистрирует счётчики при первом событии. В Prometheus счётчик `shawarma.orders.created` называется `shawarma_orders_total`. Для новой серии без сбросов дашборд берёт текущее значение, чтобы учесть первое событие. Для серий, наблюдавшихся в течение пяти минут перед началом окна, и при сбросах используется `increase`. Это оценка. Пропуски сбора на границе окна и рестарты могут исказить результат.

При отсутствии событий панели показывают ноль только при `up{job="app"} == 1`. Для проверки cAdvisor дополнительно проверьте `count(container_memory_working_set_bytes{job="cadvisor",name!=""})`. При Docker 29 с containerd проверьте доступность сокета через `/rootfs/run/containerd/containerd.sock`, если в логах есть ошибки регистрации Docker или поиска `layerdb`.

| Метрика в Prometheus | Тип | Теги | Что измеряет | Где фиксируется |
|---|---|---|---|---|
| `shawarma_orders_total` | Counter | `place_id` | Успешно оформленные заказы | `OrderCreationService` (после коммита) |
| `shawarma_order_amount_rub` (`_count`, `_sum`, `_bucket`) | Summary / Histogram | `place_id` | Сумма заказа в рублях (GMV, средний чек, перцентили) | `OrderCreationService` (после коммита) |
| `shawarma_orders_rejected_total` | Counter | `reason` | Отклонённые попытки оформить заказ по коду ошибки, включая отказы по лимитам и промокодам | `OrderCreationService` |
| `shawarma_orders_status_transitions_total` | Counter | `place_id`, `status` | Переходы заказов на кухне (`COOKING`, `READY`, `COMPLETED`, `CANCELLED`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_cancelled_total` | Counter | `place_id`, `reason` | Отмены заказов по бизнес-причинам (`OUT_OF_STOCK`, `KITCHEN_OVERLOADED`, `TECHNICAL_FAILURE`, `CLIENT_CANCELLED`, `CLIENT_NO_SHOW`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_queue_wait_seconds` (`_bucket`, `_sum`, `_count`) | Timer / Histogram | `place_id` | Время ожидания заказа в очереди до начала готовки (`cooking_started_at - created_at`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_orders_cooking_duration_seconds` (`_bucket`, `_sum`, `_count`) | Timer / Histogram | `place_id` | Длительность приготовления (`ready_at - cooking_started_at`) | `KitchenOrderStatusService` (после коммита) |
| `shawarma_place_pause_events_total` | Counter | `place_id`, `action` (`pause` / `resume`) | Постановка точки на паузу и возобновление приёма заказов | `PlaceService` |
| `shawarma_stoplist_changes_total` | Counter | `place_id`, `item_type` (`MENU_ITEM` / `MODIFIER`), `action` (`disabled` / `enabled`) | Изменения доступности позиций и модификаторов в стоп-листе | `StopListService` (после коммита) |
| `shawarma_customer_registrations_total` | Counter | — | Успешные регистрации новых клиентов | `CustomerAuthService`, `ExternalAuthService` (после коммита) |
| `shawarma_auth_logins_total` | Counter | `actor` (`customer` / `employee`), `result` (`success` / `failure`) | Попытки входа клиентов и сотрудников | `CustomerAuthService`, `EmployeeLoginService` |

Все метрики приложения имеют общий тег `application="shawarma"` и ограниченную кардинальность (без `user_id`, `order_id`, телефонов и логинов).

Для [лимитов оформления](../requirements/shared/platform_specification.md#2а-ограничения-на-оформление) используем причины `ORDER_TEMPORARILY_RESTRICTED`, `ACTIVE_ORDER_LIMIT_EXCEEDED`, `ORDER_COOLDOWN_ACTIVE`, `ORDER_QUANTITY_LIMIT_EXCEEDED`, `ORDER_VALUE_LIMIT_EXCEEDED`. Счётчик учитывает попытки, поэтому несколько отказов могут относиться к одному клиенту. Неявки отслеживаем отдельно по `shawarma_orders_cancelled_total{reason="CLIENT_NO_SHOW"}` в разрезе точек.

## Доступность и приложение

| Ряды Prometheus | Назначение |
|---|---|
| `up`, `pg_up`, `ALERTS` | Доступность цели опроса, связь экспортёра с БД и состояния правил. Метки `job`, `instance` определяют источник, `alertname`, `alertstate` — алерт |
| `http_server_requests_seconds_count`, `http_server_requests_seconds_bucket` | Счётчик и гистограмма запросов по URI, методу, статусу и исходу. Из них получаем RPS, ошибки и p50/p95/p99 |
| `hikaricp_connections_active`, `hikaricp_connections_idle`, `hikaricp_connections_pending`, `hikaricp_connections_max` | Занятые и свободные соединения, ожидающие потоки и предел. Справа показано 100 × active / max |
| `jvm_memory_used_bytes`, `jvm_memory_committed_bytes`, `jvm_memory_max_bytes` | Использовано, выделено и максимум Heap. Справа отношение суммы использованных байтов к сумме положительных максимумов по JVM. Без известного предела процент отсутствует |
| `jvm_threads_live_threads`, `jvm_threads_daemon_threads`, `jvm_threads_peak_threads` | Текущие, фоновые и пиковое число потоков |
| `jvm_gc_pause_seconds_sum`, `process_cpu_usage` | Накопленное время пауз GC и доля CPU процесса |

## Bots Gateway

| Ряды | Что проверять |
|---|---|
| `bots_feed_age_seconds`, `bots_feed_ready` | Отставание ленты и готовность чтения |
| `bots_queue_age_seconds`, `bots_queue_pending`, `bots_provider_queue_age_seconds` | Возраст очереди, число ожидающих сообщений и задержка по провайдеру |
| `bots_delivery_paused` | Приостановлена ли отправка |
| `bots_delivery_total`, `bots_delivery_ambiguous_total` | Попытки по провайдеру и результату, отдельно неоднозначный исход |
| `bots_max_auth_errors_total`, `bots_max_last_auth_error_timestamp_seconds` | Число ошибок авторизации MAX и Unix-время последней |

## Инфраструктура

| Ряды | Что измеряют |
|---|---|
| `node_cpu_seconds_total`, `node_load1`, `node_load5`, `node_load15` | Время CPU по режимам и средняя нагрузка за 1, 5 и 15 минут |
| `node_memory_MemAvailable_bytes`, `node_memory_MemTotal_bytes`, `node_filesystem_avail_bytes`, `node_filesystem_size_bytes` | Доступный и полный объём RAM и файловой системы |
| `container_cpu_usage_seconds_total`, `container_memory_working_set_bytes`, `container_spec_memory_limit_bytes` | Время CPU, рабочая память контейнера и лимит |
| `container_network_receive_bytes_total`, `container_network_transmit_bytes_total` | Полученные и отправленные байты |
| `pg_stat_activity_count`, `pg_settings_max_connections` | Сессии по состоянию и предел подключений |
| `pg_stat_database_xact_commit`, `pg_stat_database_xact_rollback`, `pg_stat_database_deadlocks` | Коммиты, откаты, взаимные блокировки |
| `pg_stat_database_blks_hit`, `pg_stat_database_blks_read` | Попадания в буферный кеш и чтения блоков |

## Алерты [availability](../../infra/prometheus/rules/availability.yml)

| Правило | Условие | for | Уровень |
|---|---|---|---|
| [Watchdog](runbooks/alerts.md#watchdog) | Постоянно активен | — | none |
| [ApplicationDown](runbooks/alerts.md#applicationdown) | up приложения = 0 | 1m | critical |
| [PostgresDown](runbooks/alerts.md#postgresdown) | pg_up = 0 или экспортёр недоступен | 1m | critical |
| [TargetScrapeDown](runbooks/alerts.md#targetscrapedown) | up = 0 кроме app, postgres и bots-gateway | 2m | warning |
| [BotsGatewayDown](runbooks/alerts.md#botsgatewaydown) | up включённого шлюза = 0 | 2m | critical |

## Алерты [application](../../infra/prometheus/rules/application.yml)

| Правило | Условие | for | Уровень |
|---|---|---|---|
| [HighHttp5xxRate](runbooks/alerts.md#highhttp5xxrate) | 5xx > 5% за 5 мин при общем RPS > 0,1 | 5m | critical |
| [HttpAvailabilitySloBreach](runbooks/alerts.md#httpavailabilityslobreach) | Request-based SLO: 5xx > 1% (без 4xx и Actuator) за 3 ч при ≥ 100 запросов | 5m | critical |
| [HighHttpLatencyP95](runbooks/alerts.md#highhttplatencyp95) | p95 без Actuator > 1 с за 5 мин | 5m | warning |
| [HikariPoolExhausted](runbooks/alerts.md#hikaripoolexhausted) | Максимум pending > 0 | 2m | warning |
| [MaxBotUnauthorized](runbooks/alerts.md#maxbotunauthorized) | MAX вернул 401 менее 300 с назад | — | critical |
| [BotsFeedStale](runbooks/alerts.md#botsfeedstale) | Возраст ленты > 60 с или ready = 0 | 2m | warning |
| [BotsQueueStalled](runbooks/alerts.md#botsqueuestalled) | Очередь провайдера > 120 с при включённой отправке | 2m | warning |
| [BotsDeliveryFailures](runbooks/alerts.md#botsdeliveryfailures) | FAILED > 10% из ≥ 20 SENT и FAILED за 10 мин при активной доставке и возрасте очереди ≥ 0 | 2m | warning |

## Алерты [business](../../infra/prometheus/rules/business.yml)

| Правило | Условие | for | Уровень |
|---|---|---|---|
| [TechnicalOrderCancellations](runbooks/alerts.md#technicalordercancellations) | ≥ 1 TECHNICAL_FAILURE за 15 мин | — | critical |
| [HighOrderCancellationRatio](runbooks/alerts.md#highordercancellationratio) | Отмены / созданные > 15% за 30 мин при ≥ 5 созданных | 5m | warning |
| [AuthLoginFailureSpike](runbooks/alerts.md#authloginfailurespike) | ≥ 20 неудачных входов за 5 мин | — | warning |

Операционные метрики кухни (время ожидания в очереди, длительность готовки, отказы по стоп-листу/паузе точки) не будят дежурного алертами, а анализируются менеджером на дашборде за 24 часа.

## Алерты [infrastructure](../../infra/prometheus/rules/infrastructure.yml)

| Правило | Условие | for | Уровень |
|---|---|---|---|
| [HighHostCpuUsage](runbooks/alerts.md#highhostcpuusage) | Загрузка CPU > 90% | 15m | warning |
| [HighHostMemoryUsage](runbooks/alerts.md#highhostmemoryusage) | Занято RAM > 85% | 5m | critical |
| [LowDiskSpaceWarning](runbooks/alerts.md#lowdiskspacewarning) | На корневом разделе свободно < 30% | 10m | warning |
| [LowDiskSpace](runbooks/alerts.md#lowdiskspace) | На корневом разделе свободно < 15% | 5m | critical |
| [HighPostgresConnections](runbooks/alerts.md#highpostgresconnections) | Сессии > 80% max_connections | 5m | warning |
| [HighContainerMemoryUsage](runbooks/alerts.md#highcontainermemoryusage) | Working set > 85% положительного лимита | 5m | warning |

## Доставка и внешние проверки

Alertmanager группирует по имени и уровню. Первое ожидание 30 с, интервал группы 5 мин, повтор 4 ч. Настроены правила подавления (inhibition): `critical` подавляет `warning` с тем же `alertname`, а `LowDiskSpace` подавляет `LowDiskSpaceWarning` для того же `resource`. При настроенном `GRAFANA_IRM_WEBHOOK_URL` события и восстановления отправляются в IRM, где `critical` и внешние Synthetics идут в основной Telegram-канал (`grafana_telegram_channel_id`), а `warning` — в отдельный канал (`grafana_telegram_warning_channel_id`, при пустом значении — в основной канал). Уведомления форматируются лаконичными Jinja2-шаблонами с едиными эмодзи сервисов и прямыми ссылками на Grafana и Runbook — подробная схема в [grafana.md](grafana.md). Без вебхука уведомления этого маршрута отбрасываются.

Watchdog идёт отдельно каждые 5 минут. Внешний Heartbeat ожидает пульс в течение 15 минут по [инструкции настройки](runbooks/first-deploy-manual.md). Проверки сайта, админки, readiness и Grafana выполняет [Grafana Cloud](../../infra/terraform/grafana.tf). Их состояние проверяют отдельно от локальных правил.

В локальной конфигурации Terraform для внешних проверок указаны два дополнительных правила. Применение в облаке проверяется отдельно.

| Внешняя проверка | Настройка |
|---|---|
| [ProbeFailedExecutionsTooHigh](runbooks/alerts.md#probefailedexecutionstoohigh) | Сбои проб, threshold 1, период 15 минут |
| [TLSTargetCertificateCloseToExpiring](runbooks/alerts.md#tlstargetcertificateclosetoexpiring) | До истечения сертификата около 14 дней |
| [Heartbeat](runbooks/alerts.md#heartbeat) | Нет пульса 15 минут при настройках из инструкции |

## Дашборды Grafana

Дашборды разделены по слоям в папке **Shawarma** (`infra/grafana/dashboards/`) и связаны общей панелью переходов:

1. **`01 · Shawarma — Business & Kitchen`** (`shawarma-business.json`) — только продуктовые и кухонные метрики (KPI за 24ч, средний чек, воронка статусов, SLA очереди и готовки, отмены/отказы, паузы точек, стоп-лист, аутентификация) с фильтром по `place_id`.
2. **`02 · Shawarma — Application (Uptime, Golden Signals & RED)`** (`shawarma-application.json`) — технические метрики Spring Boot: состояние сервисов, доступность источников метрик и активные алерты, HTTP RED (RPS, 4xx/5xx, доля 5xx %, latency p50/p95/p99 и p95 по маршрутам), HikariCP и JVM (Heap, потоки, GC, CPU процесса), лента и доставка Bots Gateway.
   На панели «Состояние сервисов» PostgreSQL показывает `UP` при `pg_up = 1` и `DOWN` при `pg_up = 0`. Если Prometheus не получил метрику, отображается «НЕТ ДАННЫХ». В этом случае проверьте `postgres-exporter` на панели «Мониторинг — доступность источников метрик». Статус `UP` на этой панели означает успешный сбор метрик. Процент доступности PostgreSQL за сутки учитывает только полученные значения `pg_up`.
3. **`03 · Shawarma — Infrastructure (USE: Host, Docker & PostgreSQL)`** (`shawarma-infrastructure.json`) — инфраструктурный уровень: хост (CPU, RAM, диск `/`, Load Average раздельно), контейнеры Docker (cAdvisor) и PostgreSQL (подключения, транзакции/deadlocks, Cache Hit Ratio).
4. **`04 · Shawarma — Logs`** (`shawarma-logs.json`) — централизованный просмотр логов всех контейнеров проекта из **Loki** (`loki:3100`, срок хранения `168h` / 7 дней; локальная ротация Docker `json-file` ограничена `10m × 3`). Сбор выполняется **Grafana Alloy** через Docker socket с фильтрацией по проекту, исключением `alloy`/`loki` и маскированием токенов, паролей и секретов (`[REDACTED]`). Доступны фильтры по сервису и уровню в тексте (`ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE`), счётчики строк и `ERROR`, график активности по сервисам и поток последних записей.
