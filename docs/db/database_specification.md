# Спецификация базы данных (Database Specification)
 
**СУБД:** PostgreSQL 17  
**Архитектурный контекст:** [Общая спецификация предметной области и интеграционный контракт](../requirements/shared/platform_specification.md)

---

## 1. Единые системные перечисления

Обе команды обязаны использовать одинаковые строковые значения этих перечислений в коде (Java Enums) и миграциях PostgreSQL:

### 1.1. Статусы заказа (`OrderStatus`)
* `CREATED` — заказ сформирован клиентом, ожидает подтверждения или проведения онлайн-оплаты (Команда 1).
* `ACCEPTED` — заказ принят точкой (оплачен онлайн или ожидает оплаты на кассе), передан в очередь кухни (Стык контуров).
* `COOKING` — повар нажал кнопку «В работу», блюдо готовится (Команда 2).
* `READY` — блюдо приготовлено, клиент уведомлен о необходимости забрать заказ (Команда 2).
* `COMPLETED` — блюдо физически выдано клиенту (Финальный успешный статус).
* `CANCELLED` — заказ отменен клиентом, кухней или системой по таймауту (Финальный неуспешный статус).

> Примечание для MVP: заказы создаются сразу в статусе `ACCEPTED`. Статус `CREATED` зарезервирован под будущую интеграцию платежного шлюза. Заказ своей точки отменяет повар (`COOK`) или менеджер (`MANAGER`, Команда 2). Самостоятельной отмены через клиентский API и автоматической отмены по таймауту нет; просьбу клиента и неявку при необходимости фиксирует сотрудник по правилам п. 1.2.

### 1.2. Причины отмены заказа (`CancellationReason`)
* `OUT_OF_STOCK` — на кухне закончились заготовки/ингредиенты.
* `KITCHEN_OVERLOADED` — пиковая нагрузка, кухня не успевает приготовить заказ вовремя.
* `TECHNICAL_FAILURE` — поломка оборудования, авария на точке (отключение света, поломка гриля).
* `CLIENT_CANCELLED` — отмена по инициативе клиента до начала готовки.
* `CLIENT_NO_SHOW` — клиент не явился за готовым блюдом в течение 30 минут.

**Условия ручной отмены в MVP** (одинаковы для `COOK` и `MANAGER` своей точки):

| Причина | Текущий статус | Дополнительное условие |
|---|---|---|
| `OUT_OF_STOCK`, `KITCHEN_OVERLOADED`, `TECHNICAL_FAILURE` | `ACCEPTED`, `COOKING`, `READY` | Сотрудник подтверждает соответствующую причину. |
| `CLIENT_CANCELLED` | Только `ACCEPTED` | Сотрудник фиксирует просьбу клиента до начала приготовления. Клиентский эндпоинт отмены не предусмотрен. |
| `CLIENT_NO_SHOW` | Только `READY` | `ready_at` заполнено и по времени сервера прошло не менее 30 минут с `ready_at`. Ровно 30 минут — отмена разрешена. |

Из `CREATED`, `COMPLETED` и `CANCELLED` отмена в MVP недопустима. Причина обязательна и не равна `null`, комментарий необязателен. Проверка текущего статуса и времени согласована с записью: К2 в одной транзакции проверяет условия и сохраняет `CANCELLED`, причину, комментарий и `cancelled_at`. Конкурирующий переход не должен позволять отменить уже выданный заказ. При нарушении условий изменений нет. Неизвестная/отсутствующая причина — `400`; известная причина, не подходящая текущему статусу или сроку, — `409`. Сведения об отмене передаются только при целевом статусе `CANCELLED`; в остальных запросах их присутствие, включая `null`, — `400`.

### 1.3. Статусы точки питания (`PlaceStatus`)
* `OPEN` — точка открыта, прием заказов ведется в штатном режиме.
* `PAUSED` — точка временно приостановила прием заказов (санитарный перерыв, смена заготовок).
* `CLOSING_SOON` — точка работает, но скоро закрывается, поэтому не принимает новые заказы.
* `CLOSED` — точка закрыта по расписанию. Ручная приостановка приёма заказов представлена статусом `PAUSED`.

**Переходы рабочего статуса в MVP:**

Расписание обеих точек задаётся по времени Уфы: `Asia/Yekaterinburg` (UTC+05:00). Поля `opening_time` и `closing_time` — местное время; для проверки расписания сервер переводит текущий момент в этот пояс независимо от часового пояса своего окружения. В MVP `opening_time < closing_time`: работа через полночь и круглосуточный график не поддерживаются. Тип `TIMESTAMPTZ` для временных меток не меняется.

Статус по расписанию — `OPEN` в интервале приёма заказов (не раньше открытия и не менее 15 минут до закрытия), `CLOSING_SOON` при работающей точке, когда до закрытия осталось меньше 15 минут, и `CLOSED` вне рабочего времени. Сохраняется существующая граница: ровно за 15 минут приём ещё разрешён. Ручной техперерыв представлен `PAUSED` только в интервале приёма заказов.

| Событие | Исходный статус | Результат |
|---|---|---|
| Начало интервала приёма по расписанию | `CLOSED` | `OPEN`. |
| `POST /business/places/{placeId}/pause` от менеджера своей точки | `OPEN` в интервале приёма | `PAUSED`; `paused_until` = время сервера + длительность, либо `null`, если длительность не задана. |
| Повторный `/pause` или пауза вне интервала приёма | `PAUSED`, `CLOSING_SOON`, `CLOSED` | `409`; запрос не меняет и не продлевает паузу. |
| `POST /business/places/{placeId}/resume` от менеджера своей точки | `PAUSED` | Статус по текущему расписанию: `OPEN`, `CLOSING_SOON` или `CLOSED`; `paused_until = null`. |
| `/resume`, когда паузы уже нет | `OPEN`, `CLOSING_SOON`, `CLOSED` | `200` с актуальным статусом по расписанию; повтор безопасен и не открывает точку вне интервала приёма. |
| Наступление `paused_until` | `PAUSED` с заданным сроком | Автоматическое снятие паузы, статус по расписанию, `paused_until = null`. |
| Завершение интервала приёма до закрытия | `OPEN` или `PAUSED` | `CLOSING_SOON`; `paused_until = null`. |
| Наступление закрытия | `OPEN`, `PAUSED`, `CLOSING_SOON` | `CLOSED`; `paused_until = null`. |

Расписание имеет приоритет над паузой: она заканчивается не позднее завершения текущего интервала приёма. Без длительности пауза действует до `/resume` или этой границы, на следующий рабочий день не переносится. Переходы по времени выполняет К2; перед `/pause` и `/resume` он учитывает актуальное расписание и истечение паузы, даже если фоновое обновление задержалось. Актуализация по времени независима от команды: `409` на `/pause` не отменяет уже наступившее закрытие. Проверка и изменение `status`/`paused_until` согласованы в одной транзакции. Вне `PAUSED` поле `paused_until` равно `null`. Статус точки не отменяет и не изменяет ранее принятые заказы.

Для восстановления после простоя К2 сохраняет `pause_started_at` — тот же серверный момент, от которого рассчитан срок паузы. Пауза действительна только в рабочий день своего начала по `Asia/Yekaterinburg`. При любом снятии паузы обе метки (`paused_until`, `pause_started_at`) очищаются. Метка начала не входит в публичный API. Если у паузы `pause_started_at = null`, первый пересчёт снимает её и устанавливает статус по расписанию; дата создания точки не используется как дата паузы.

### 1.4. Типы модификаторов (`ModifierType`)
* `ADDON` — платная добавка (сыр, соус, халапеньо). Выбор от 0 до N.
* `EXCLUSION` — исключение ингредиента (без лука, без майонеза). Выбор от 0 до N, цена всегда 0.

### 1.5. Статусы оплаты (`PaymentStatus`)
* `PENDING` — платеж инициирован, ожидает ответа от шлюза или оплаты на кассе.
* `SUCCEEDED` — средства успешно списаны / получены.
* `FAILED` — ошибка списания (недостаточно средств, отказ банка).
* `REFUNDED` — выполнен возврат средств клиенту.

### 1.6. Роли сотрудников (`EmployeeRole`)
* `COOK` — повар точки питания: доступ к кухонному терминалу, очереди кухни своей точки, перевод заказов по этапам приготовления и оперативное управление стоп-листом блюд.
* `MANAGER` — управляющий / менеджер точки питания: управление меню заведения, графиком работы, временной приостановкой работы (пауза) и просмотр операционных данных своей точки. Также имеет доступ к очереди, стоп-листу и переходам заказов своей точки, включая отмену на тех же условиях, что и `COOK` (п. 1.2).

### 1.7. Типы заказа (`OrderType`)
* `PICKUP` — самовывоз клиентом у окна точки питания (в рамках MVP единственный поддерживаемый тип со значением по умолчанию `'PICKUP'`).

### 1.8. Категории блюд (`MenuCategory`)
* `SHAWARMA` — шаурма.
* `DRINKS` — напитки.
* `SNACKS` — закуски.

### 1.9. Способы оплаты (`PaymentMethod`)
* `SBP` — система быстрых платежей.
* `CARD` — банковская карта.
* `CASH` — оплата наличными на кассе точки.

---

## 2. Детальная спецификация всех сущностей (Data Dictionary)

Первичные ключи всех таблиц — `BIGINT` с автоинкрементом (`IDENTITY`).

### 2.1. Сущности Клиентского контура (Владелец: Команда №1)

#### Таблица `users` (Профиль клиента)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK), автоинкремент (IDENTITY). |
| `phone` | `VARCHAR(20)` | YES | Уникальный логин при регистрации по телефону. У внешнего аккаунта может отсутствовать. |
| `password_hash` | `VARCHAR(255)` | YES | Хэш пароля клиента (Argon2id). У внешнего аккаунта может отсутствовать. |
| `name` | `VARCHAR(100)`| NO | Имя клиента (отображается повару при выдаче). |
| `email` | `VARCHAR(255)`| YES | Email для отправки чеков. |
| `created_at` | `TIMESTAMPTZ` | NO | Дата регистрации. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `UNIQUE (phone)` — уникальность номера телефона для регистрации и входа.

#### Таблица `customer_external_identities` (Внешние идентичности)

| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `issuer` | `VARCHAR(128)` | NO | Идентификатор доверенной интеграции. |
| `subject` | `VARCHAR(255)` | NO | Стабильный идентификатор пользователя с пространством имён провайдера. |
| `user_id` | `BIGINT` | NO | FK на `users.id` с каскадным удалением. |
| `created_at` | `TIMESTAMPTZ` | NO | Время создания привязки. |

Первичный ключ `(issuer, subject)` закрепляет одну внешнюю идентичность за одним клиентом.
Индекс по `user_id` позволяет найти все его привязки.
Частичный уникальный индекс `uq_customer_messenger_owner` допускает один профиль
`telegram:` и один `max:` на клиента у каждого `issuer`.

#### Таблица `order_creation_requests` (Повторное создание заказа)

Для запроса с заголовком `Idempotency-Key` К1 сохраняет результат в транзакции создания заказа.
Первичный ключ `(user_id, idempotency_key)` позволяет разным клиентам независимо использовать один UUID.
При повторе К1 сравнивает `request_hash` (SHA-256 от типа заказа и нормализованного промокода)
и возвращает актуальную карточку заказа по `order_id`. При несовпадении возвращает `ORDER_IDEMPOTENCY_CONFLICT`.
Поле `order_id` индексировано, при удалении заказа запись удаляется каскадно.

#### Таблица `carts` (Корзина клиента)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `user_id` | `BIGINT` | NO | FK на `users.id` (один клиент — одна активная корзина). |
| `place_id` | `BIGINT` | NO | FK на `places.id` (нельзя смешивать блюда из разных точек). |
| `updated_at` | `TIMESTAMPTZ` | NO | Время последнего изменения корзины. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id)`
  * `UNIQUE (user_id)` — один клиент может иметь не более одной активной корзины.

#### Таблица `cart_items` (Позиции в корзине)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `cart_id` | `BIGINT` | NO | FK на `carts.id`. |
| `menu_item_id` | `BIGINT` | NO | FK на `menu_items.id`. |
| `quantity` | `INT` | NO | Количество порций (минимум 1). |
| `selected_modifiers` | `JSONB` | YES | Список выбранных модификаторов: `modifier_id`, `type`, `name`, `price`. К1 сохраняет тип, имя и цену из `modifiers` при добавлении в корзину; `null` и `[]` означают отсутствие модификаторов. |

При чтении корзины имена, цены и доступность берутся из актуальных `menu_items` и `modifiers`. Сохранённые в JSONB тип, имя и цена нужны для отображения удалённого модификатора как недоступного; они не используются для расчёта заказа. Позиции автоматически не удаляются. Поля ответа API `is_available`, `subtotal`, `total_amount` вычисляются и в таблицах корзины не хранятся. Чтение не меняет JSONB и `carts.updated_at`; изменение меню также не меняет время изменения корзины.

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (cart_id) REFERENCES carts(id) ON DELETE CASCADE` — каскадное удаление позиций корзины при удалении корзины.
  * `FOREIGN KEY (menu_item_id) REFERENCES menu_items(id)` — без каскада (`NO ACTION`): блюдо, лежащее в корзине, нельзя удалить физически; из меню блюда убираются архивацией (п. 3.3).
  * `CHECK (quantity >= 1)` — количество порций не может быть меньше 1 (`quantity >= 1`).
  * `INDEX idx_cart_items_cart_id (cart_id)` — индекс на `cart_id` для загрузки позиций корзины и ускорения каскадного удаления.

#### Таблица `payments` (Транзакции оплаты)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | FK на `orders.id`. |
| `amount` | `NUMERIC(10,2)`| NO | Сумма к оплате в рублях. |
| `status` | `VARCHAR(30)` | NO | Статус транзакции (`PaymentStatus`). |
| `payment_method` | `VARCHAR(50)` | NO | Метод оплаты (`PaymentMethod`: `SBP`, `CARD`, `CASH`). |
| `transaction_id` | `VARCHAR(100)`| YES | Внешний ID транзакции шлюза. |
| `created_at` | `TIMESTAMPTZ` | NO | Время проведения транзакции. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE RESTRICT` — запрет удаления заказа при наличии зарегистрированных финансовых транзакций (платежей).
  * `UNIQUE (order_id)` — одна оплата на один заказ.
  * `CHECK (amount > 0)` — сумма транзакции должна быть строго больше нуля (`amount > 0`).
  * `CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED'))` — допустимые значения `PaymentStatus` (п. 1.5).
  * `CHECK (payment_method IN ('SBP', 'CARD', 'CASH'))` — допустимые значения `PaymentMethod` (п. 1.9).

#### Таблица `reviews` (Отзывы) — Post-MVP
> Функция Post-MVP ([общая спецификация](../requirements/shared/platform_specification.md), п. 2.1). К1 сохраняет отзывы клиентов на заказы в статусе `COMPLETED` и показывает отзывы о точке авторизованным клиентам. К2 читает отзывы для менеджера своей точки.

| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | FK на `orders.id` (1 заказ — максимум 1 отзыв). |
| `user_id` | `BIGINT` | NO | FK на `users.id`. |
| `place_id` | `BIGINT` | NO | FK на `places.id`. |
| `rating` | `INT` | NO | Оценка от 1 до 5. |
| `comment` | `TEXT` | YES | Текст отзыва до 500 кодовых точек Unicode. Пустой или пробельный комментарий хранится как `NULL`. |
| `created_at` | `TIMESTAMPTZ` | NO | Время сохранения отзыва, передаётся из общего `Clock`. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id)`
  * `UNIQUE (order_id)` — не более одного отзыва на заказ.
  * `CHECK (rating BETWEEN 1 AND 5)` — допустимый рейтинг от 1 до 5 звезд (`rating BETWEEN 1 AND 5`).

#### Таблица `favorites` (Избранные точки) — Post-MVP
К1 использует таблицу для [операций с избранным](../api/client_api.yaml#/paths/~1favorites).

| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `user_id` | `BIGINT` | NO | FK на `users.id`. |
| `place_id` | `BIGINT` | NO | FK на `places.id`. |
| `created_at` | `TIMESTAMPTZ` | NO | Дата добавления. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id)`
  * `UNIQUE (user_id, place_id)` — составное ограничение для запрета дублирования точек в избранном у пользователя.

---

### 2.2. Сущности Бизнес-контура (Владелец: Команда №2)

#### Таблица `places` (Точки питания)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `name` | `VARCHAR(150)`| NO | Название точки («Шаурма на Ленина»). |
| `address` | `VARCHAR(255)`| NO | Адрес точки. |
| `latitude` | `NUMERIC(9,6)` | YES | Широта точки WGS 84 в десятичных градусах, от −90 до 90. |
| `longitude` | `NUMERIC(9,6)` | YES | Долгота точки WGS 84 в десятичных градусах, от −180 до 180. |
| `status` | `VARCHAR(30)` | NO | Текущий статус работы (`PlaceStatus`). |
| `rating` | `NUMERIC(2,1)`| YES | Базовый рейтинг (например 4.8). |
| `paused_until` | `TIMESTAMPTZ` | YES | До какого времени точка на паузе (если `PAUSED`). |
| `pause_started_at` | `TIMESTAMPTZ` | YES | Начало текущей паузы; определяет её рабочий день. Вне `PAUSED` — `null`. |
| `opening_time` | `TIME` | NO | Время планового открытия (например, `10:00`). |
| `closing_time` | `TIME` | NO | Время закрытия (например, `22:00`). |
| `created_at` | `TIMESTAMPTZ` | NO | Дата создания точки. |
| `photo_id` | `UUID` | YES | Текущая обложка точки в `media_assets`. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `CHECK (rating BETWEEN 1 AND 5)` — базовый рейтинг точки питания от 1 до 5 звезд (`rating BETWEEN 1 AND 5`).
  * `CHECK (status IN ('OPEN', 'PAUSED', 'CLOSING_SOON', 'CLOSED'))` — допустимые значения `PlaceStatus` (п. 1.3).
  * `chk_places_coordinates` — обе координаты отсутствуют либо обе заданы в допустимых диапазонах.

#### Таблица `menu_items` (Блюда меню)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `place_id` | `BIGINT` | NO | FK на `places.id`. |
| `name` | `VARCHAR(150)`| NO | Наименование позиции. |
| `description` | `TEXT` | YES | Состав, вес, описание блюда. |
| `base_price` | `NUMERIC(10,2)`| NO | Базовая стоимость позиции. |
| `category` | `VARCHAR(50)` | NO | Категория (`MenuCategory`: `SHAWARMA`, `DRINKS`, `SNACKS`). |
| `is_available` | `BOOLEAN` | NO | Флаг доступности (стоп-лист). По умолчанию `true`. |
| `is_archived` | `BOOLEAN` | NO | Мягкое удаление (архивация): блюда больше нет в меню. По умолчанию `false`. См. п. 3.3. |
| `cooking_time` | `INT` | NO | Базовое время приготовления в минутах (для расчета очереди). |
| `photo_id` | `UUID` | YES | Текущая обложка блюда в `media_assets`. При архивации сохраняется. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных позиций меню.
  * `CHECK (base_price >= 1.00)` — базовая цена блюда не меньше 1.00 (`base_price >= 1.00`); гарантирует, что сумма заказа всегда больше нуля.
  * `CHECK (cooking_time > 0)` — базовое время приготовления должно быть строго больше 0 минут (`cooking_time > 0`).
  * `CHECK (category IN ('SHAWARMA', 'DRINKS', 'SNACKS'))` — допустимые значения `MenuCategory` (п. 1.8).
  * `INDEX idx_menu_items_place_id (place_id)` — индекс на `place_id` для выборки меню конкретной точки и ускорения валидации внешнего ключа.

#### Таблица `modifiers` (Модификаторы и добавки)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `menu_item_id` | `BIGINT` | NO | FK на `menu_items.id` (к какому блюду привязан). |
| `name` | `VARCHAR(100)`| NO | Название опции («Сырный соус», «Халапеньо»). |
| `price` | `NUMERIC(10,2)`| NO | Добавочная стоимость (0.00 для исключений). |
| `type` | `VARCHAR(30)` | NO | Тип модификатора (`ModifierType`). |
| `is_available` | `BOOLEAN` | NO | Доступность модификатора в стоп-листе точки. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (menu_item_id) REFERENCES menu_items(id) ON DELETE CASCADE` — каскадное удаление всех модификаторов при удалении блюда меню.
  * `CHECK (price >= 0)` — неотрицательная цена модификатора (`price >= 0`).
  * `CHECK ((type = 'EXCLUSION' AND price = 0) OR (type = 'ADDON' AND price >= 0))` — для `type = 'EXCLUSION'` цена `price = 0`; для `type = 'ADDON'` цена `price >= 0`.
  * `INDEX idx_modifiers_menu_item_id (menu_item_id)` — индекс на `menu_item_id` для загрузки модификаторов блюда и ускорения каскадного удаления.

#### Таблица `employees` (Сотрудники точек питания)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK), автоинкремент (IDENTITY). |
| `place_id` | `BIGINT` | NO | FK на `places.id` (ON DELETE RESTRICT, NOT NULL) — привязка сотрудника к его точке. |
| `username` | `VARCHAR(50)` | NO | Логин сотрудника для входа в терминал кухни или панель менеджера (UNIQUE). |
| `password_hash` | `VARCHAR(255)` | NO | Хэш пароля сотрудника (Argon2id, строка `$argon2id$v=19$…` с параметрами и солью). |
| `full_name` | `VARCHAR(100)` | NO | ФИО / имя сотрудника для смены. |
| `role` | `VARCHAR(30)` | NO | Перечисление роли (`COOK`, `MANAGER`). |
| `is_active` | `BOOLEAN` | NO | Флаг активности (работает / уволен). По умолчанию `true`. |
| `created_at` | `TIMESTAMPTZ` | NO | Время создания учетной записи. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `UNIQUE (username)` — запрет дублирования логинов сотрудников.
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных сотрудников.
  * `INDEX idx_employees_place_id (place_id)` — индекс на `place_id` для быстрого поиска сотрудников заведения и ускорения валидации внешнего ключа.
  * `CHECK (role IN ('COOK', 'MANAGER'))` — допустимые значения `EmployeeRole` (п. 1.6).

#### Таблица `media_assets` (Обложки точек и блюд)

| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `UUID` | NO | Первичный ключ новой версии фотографии. |
| `place_id` | `BIGINT` | NO | Точка-владелец. |
| `menu_item_id` | `BIGINT` | YES | Блюдо этой точки. Для фото самой точки поле пустое. |
| `cover_place_id` | `BIGINT` | YES | Вычисляемый столбец для внешнего ключа обложки точки. Равен `place_id` у записей без блюда. |
| `uploaded_by_employee_id` | `BIGINT` | NO | Сотрудник, загрузивший фото. |
| `object_key` | `VARCHAR(1024)` | NO | Уникальный ключ файла в приватном бакете. |
| `content_type` | `VARCHAR(30)` | NO | Формат сохранённого файла (`image/jpeg` или `image/png`). |
| `size_bytes` | `BIGINT` | NO | Размер сохранённого файла в байтах. |
| `width`, `height` | `INTEGER` | NO | Размеры сохранённого изображения в пикселях. |
| `status` | `VARCHAR(20)` | NO | `PENDING` при резервировании, `READY` после привязки, `DELETE_PENDING` после снятия обложки или отказа загрузки. |
| `created_at`, `updated_at` | `TIMESTAMPTZ` | NO | Время резервирования и последней смены состояния. |

Составные внешние ключи привязывают `photo_id` только к фотографии этой точки или блюда. Приложение обновляет привязку и состояния файлов одной транзакцией. Частичный индекс по `status` и `updated_at` покрывает записи для последующей очистки.

#### Таблицы `order_status_events` и `order_status_event_cursor` (Журнал статусов)

К2 записывает переход в `COOKING`, `READY`, `COMPLETED` или `CANCELLED` в той же транзакции,
что и изменение заказа. Поле `cancellation_reason` заполнено только для отмены и обязательно при ней.
Для поиска по заказу есть индекс на `order_id`.

Единственная строка счётчика (`id = 1`) хранит последний `event_id`. Обновление счётчика удерживает
блокировку до фиксации транзакции, чтобы читатель не пропустил более раннее событие.
Курсор чтения содержит номер и уникальный `event_uuid`, по которому платформа обнаруживает
замену события с тем же номером после восстановления базы.

---

### 2.3. Сквозные сущности (Общий контур обмена данными)

#### Таблица `orders` (Заказы)
*Мастер создания:* Команда 1 (Клиент) (Только INSERT+SELECT).  
*Мастер обработки жизненного цикла:* Команда 2 (Бизнес) (Только UPDATE+SELECT).

| Поле | Тип данных | Nullable | Контур-источник | Описание |
|---|---|---|---|---|
| `id` | `BIGINT` | NO | Команда 1 | Первичный ключ (PK), номер заказа. |
| `user_id` | `BIGINT` | NO | Команда 1 | FK на `users.id`. |
| `customer_name` | `VARCHAR(100)` | NO | Команда 1 | Имя клиента для выдачи: К1 копирует `users.name` при оформлении. После создания заказа имя в нём не меняется. |
| `place_id` | `BIGINT` | NO | Команда 1 | FK на `places.id`. |
| `total_amount` | `NUMERIC(10,2)` | NO | Команда 1 | Итог к оплате с учётом скидки. |
| `discount_amount` | `NUMERIC(10,2)` | NO | Команда 1 | Неизменяемая скидка. По умолчанию `0.00`. Сумма до скидки равна `total_amount + discount_amount`. |
| `promo_code_id` | `BIGINT` | YES | Команда 1 | Применённый промокод, FK на `promo_codes.id`. |
| `status` | `VARCHAR(30)` | NO | К1 $\rightarrow$ К2 | Статус заказа (`OrderStatus`). |
| `order_type` | `VARCHAR(20)` | NO | Команда 1 | Способ получения / тип заказа (`OrderType`). В MVP строго `PICKUP`. Значение по умолчанию: `'PICKUP'`. |
| `cancellation_reason`| `VARCHAR(50)` | YES | Команда 2 | Причина отмены (`CancellationReason`). |
| `cancellation_comment`| `TEXT` | YES | Команда 2 | Пояснение кухни при отмене. При записи через API — не более 500 символов Unicode (кодовых точек); лимит проверяет приложение. Значение сохраняется без обрезания и нормализации. |
| `no_show_date` | `DATE` | YES | Команда 2 | Календарная дата `ready_at` по Уфе. Заполняется при новой отмене с причиной `CLIENT_NO_SHOW`. Старые отмены сохраняют `NULL` и не ограничивают клиента. Для одной точки и даты учитывается первая отмена клиента. |
| `created_at` | `TIMESTAMPTZ` | NO | Команда 1 | Время оформления/подтверждения заказа. |
| `cooking_started_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время взятия поваром в работу. |
| `ready_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время завершения приготовления. |
| `completed_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время выдачи заказа клиенту. |
| `cancelled_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время перехода заказа в статус CANCELLED (фиксируется вместе с `cancellation_reason` и `cancellation_comment`). |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT` — запрет удаления пользователя при наличии оформленных заказов.
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных заказов.
  * `CHECK (total_amount > 0 OR (total_amount = 0 AND promo_code_id IS NOT NULL))` — нулевой итог допустим для заказа со скидкой по промокоду. Такой заказ выдаётся без платежа.
  * `CHECK (status IN ('CREATED', 'ACCEPTED', 'COOKING', 'READY', 'COMPLETED', 'CANCELLED'))` — допустимые значения `OrderStatus` (п. 1.1).
  * `CHECK (cancellation_reason IS NULL OR cancellation_reason IN ('OUT_OF_STOCK', 'KITCHEN_OVERLOADED', 'TECHNICAL_FAILURE', 'CLIENT_CANCELLED', 'CLIENT_NO_SHOW'))` — допустимые значения `CancellationReason` (п. 1.2).
  * `CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancellation_reason IS NOT NULL))` — отменённый заказ всегда содержит время и причину отмены.
  * `order_type VARCHAR(20) NOT NULL DEFAULT 'PICKUP'` — тип заказа (в рамках MVP допустимо только значение `'PICKUP'`).
  * `CHECK (order_type = 'PICKUP')` — в рамках MVP допустим только самовывоз (п. 1.7).
  * `INDEX idx_orders_place_status_created (place_id, status, created_at)` — очередь кухни конкретной точки: активные заказы по статусу в порядке поступления.
  * `INDEX idx_orders_user_created (user_id, created_at DESC)` ускоряет выборку заказов клиента и проверку внешнего ключа по `user_id`. Последний заказ определяется по `created_at DESC, id DESC` независимо от статуса. Чтение возвращает все активные заказы (`ACCEPTED`, `COOKING`, `READY`) в том же порядке. При оформлении лимиты на число активных заказов, количество товаров и сумму учитывают только заказы с `created_at > now - 24 часа`.

#### Таблица `order_items` (Снимок состава заказа / Snapshot)
> **Важное архитектурное правило:** Состав оформленного заказа сохраняется в виде неизменяемого снимка (snapshot). Если владелец точки изменит цену шаурмы в `menu_items` через час после заказа, исторические данные и сумма чека в `order_items` не должны измениться.

| Поле | Тип данных | Nullable | Контур-источник | Описание |
|---|---|---|---|---|
| `id` | `BIGINT` | NO | Команда 1 | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | Команда 1 | FK на `orders.id`. |
| `menu_item_id` | `BIGINT` | YES | Команда 1 | Опциональная ссылка на `menu_items.id` (для аналитики и отчетов продаж по блюдам). |
| `dish_name` | `VARCHAR(150)` | NO | Команда 1 | Снимок названия блюда на момент оформления. |
| `base_price` | `NUMERIC(10,2)` | NO | Команда 1 | Снимок базовой цены на момент оформления. |
| `quantity` | `INT` | NO | Команда 1 | Количество порций. |
| `subtotal` | `NUMERIC(10,2)` | NO | Команда 1 | Итоговая сумма позиции с учетом модификаторов. |
| `modifiers_snapshot` | `JSONB` | YES | Команда 1 | Окончательный снимок выбранных добавок и исключений: `type`, `name`, `price` на момент оформления; `null`, если модификаторов нет. |

При оформлении К1 заново проверяет выбранные модификаторы и формирует `modifiers_snapshot` по актуальным данным каталога. Этот снимок неизменяем; сохранённые тип, имя и цена в `selected_modifiers` нужны корзине для отображения удалённых модификаторов.

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE` — каскадное удаление позиций заказа при удалении заказа.
  * `FOREIGN KEY (menu_item_id) REFERENCES menu_items(id) ON DELETE SET NULL` — опциональная привязка к позиции меню для аналитики (при удалении блюда связь обнуляется, снимок цен и названий остается неизменяемым).
  * `CHECK (base_price >= 1.00)` — базовая цена блюда в снимке не меньше 1.00 (`base_price >= 1.00`).
  * `CHECK (subtotal >= 0)` — неотрицательная итоговая сумма позиции (`subtotal >= 0`).
  * `CHECK (quantity >= 1)` — количество порций не может быть меньше 1 (`quantity >= 1`).
  * `INDEX idx_order_items_order_id (order_id)` — индекс на `order_id` для загрузки состава заказа и ускорения каскадного удаления.

---

#### Таблица `promo_codes`

Флаг `once_per_user BOOLEAN NOT NULL DEFAULT FALSE` задаётся при выпуске. Если он включён, для повторного применения достаточно найти в `orders` пару `(user_id, promo_code_id)` независимо от точки и статуса. Отмена сохраняет использование. Для многоразовых акций такая пара может повторяться.

`code` уникален по всей платформе и хранится в верхнем регистре. Пустой `place_id` означает глобальный код, пустой `user_id` даёт доступ всем клиентам. Поля `starts_at` и `expires_at` ограничивают действие интервалом `[starts_at, expires_at)`. Пустой `max_uses` даёт неограниченный лимит. `used_count` считает оформленные заказы, включая отменённые. `discount_type` задаёт `FIXED` или `PERCENT`, `discount_value` хранит значение скидки. Для кодов точек `created_by_employee_id` указывает менеджера, `disabled_at` фиксирует окончательное отключение.

#### Таблицы `refresh_sessions` и `refresh_session_tokens`

`refresh_sessions` хранит сессию с UUID и владельцем из `users` или `employees`. В строке сессии находятся хеш текущего токена, текущий срок `expires_at`, предельный срок `absolute_expires_at` и время отзыва `revoked_at`. `refresh_session_tokens` связывает SHA-256 каждого выданного refresh-токена с его сессией, чтобы распознавать повторное использование после ротации. Удаление владельца удаляет его сессии, а удаление сессии удаляет историю её токенов. [Жизненный цикл сессии](../architecture/security.md#как-обновляется-и-завершается-сессия)

### 2.4. Разграничение доступа по таблицам между контурами

Базовое правило: **записывать в таблицу вправе только её владелец** (раздел 2.1 — Команда №1, раздел 2.2 — Команда №2). Чтение чужих таблиц разрешено только в случаях, указанных ниже. Для сквозных таблиц `orders` и `order_items` права разделены по этапам жизненного цикла заказа. Сейчас у контуров общее подключение к БД, поэтому эти ограничения нужно соблюдать в коде приложения.

| Таблица | Владелец | Клиентский контур (К1) | Бизнес-контур (К2) |
|---|---|---|---|
| `users` | К1 | SELECT, INSERT, UPDATE | SELECT `id` для проверки адресата промокода |
| `customer_external_identities` | К1 | SELECT, INSERT | — |
| `order_creation_requests` | К1 | SELECT, INSERT | — |
| `order_status_events` | К2 | — | SELECT, INSERT |
| `order_status_event_cursor` | К2 | — | SELECT, UPDATE |
| `carts` | К1 | SELECT, INSERT, UPDATE, DELETE | — |
| `cart_items` | К1 | SELECT, INSERT, UPDATE, DELETE | — |
| `payments` | К1 | SELECT, INSERT, UPDATE | — |
| `promo_codes` | Общая | SELECT, UPDATE `used_count` | SELECT, INSERT для своей точки, UPDATE `disabled_at` для своей точки |
| `reviews` (Post-MVP) | К1 | SELECT, INSERT | SELECT для менеджера своей точки |
| `favorites` (Post-MVP) | К1 | SELECT, INSERT, DELETE | — |
| `places` | К2 | SELECT | SELECT, INSERT, UPDATE |
| `menu_items` | К2 | SELECT | SELECT, INSERT, UPDATE |
| `media_assets` | К2 | — | SELECT, INSERT, UPDATE |
| `modifiers` | К2 | SELECT | SELECT, INSERT, UPDATE, DELETE |
| `employees` | К2 | — | SELECT, INSERT, UPDATE |
| `orders` | Сквозная | SELECT, INSERT | SELECT, UPDATE |
| `order_items` | Сквозная | SELECT, INSERT | SELECT |

**Пояснения:**
1. **`orders`:** К1 создаёт заказ (`INSERT`) в статусе `ACCEPTED`. К2 ведёт его жизненный цикл (`UPDATE`) и меняет только `status`, `cancellation_reason`, `cancellation_comment`, `cooking_started_at`, `ready_at`, `completed_at`, `cancelled_at` по правилам переходов статуса. Остальные поля, включая `customer_name` и `total_amount`, после создания заказа не изменяются. Физическое удаление заказов (`DELETE`) не выполняет ни один контур. Статусы MVP описаны в п. 1.1.
2. **`order_items`:** К1 сохраняет весь состав в одной транзакции с заказом. После создания заказа ни один контур не добавляет, не меняет и не удаляет его позиции. Единственное исключение — обнуление `menu_item_id` ссылочным действием `ON DELETE SET NULL` при физическом удалении блюда (п. 3.2); в штатной работе блюда не удаляются, а архивируются (п. 3.3), так что это лишь страховка.
3. **Ограничение чтения по строкам** для `orders` и `order_items`: К1 видит только заказы своего клиента (`orders.user_id`), сотрудники К2 — только заказы своей точки (`orders.place_id`). Для восстановления подписок служебный API К2 сверяет статусы по парам `(order_id, user_id)` без ограничения по точке и возвращает только совпавшие заказы.
4. **К1 только читает `places`, `menu_items` и `modifiers`** (каталог, стоп-лист, статус точки; интеграционные точки 1–2 общей спецификации). Доступа к `employees` у К1 нет. Данные читаются напрямую из общей БД. Межконтурных вызовов API нет.
5. **К2 проверяет `users.id` при выпуске персонального промокода.** Имя клиента для выдачи берётся из `orders.customer_name`.
6. **`menu_items`:** у К2 нет `DELETE` — блюдо убирается из меню мягким удалением (`is_archived = true`, п. 3.3).
7. **`reviews`:** При чтении отзывов точки оба контура используют `orders.place_id` связанного заказа. К1 отдаёт только оценку, комментарий и время сохранения. К2 также возвращает номер заказа менеджеру своей точки.

---

## 3. Схема сущностей и связей (ER-диаграмма)

На схеме отображены сущности обоих контуров, типы полей, первичные (PK) и внешние (FK) ключи, а также кратности связей (Cardinality).

```mermaid
erDiagram
    %% ==========================================
    %% КОМАНДА 1: Клиентский контур
    %% ==========================================
    USERS ||--o| CARTS : "имеет"
    USERS ||--o{ CUSTOMER_EXTERNAL_IDENTITIES : "привязывает"
    USERS ||--o{ ORDER_CREATION_REQUESTS : "отправляет"
    ORDERS ||--o{ ORDER_CREATION_REQUESTS : "результат запроса"
    ORDERS ||--o{ ORDER_STATUS_EVENTS : "меняет статус"
    USERS ||--o{ ORDERS : "оформляет"
    USERS ||--o{ REVIEWS : "пишет"
    USERS ||--o{ FAVORITES : "добавляет"

    CARTS ||--o{ CART_ITEMS : "содержит"
    
    %% ==========================================
    %% КОМАНДА 2: Бизнес-контур
    %% ==========================================
    PLACES ||--|{ MENU_ITEMS : "содержит"
    PLACES ||--o{ ORDERS : "принимает"
    PLACES ||--o{ CARTS : "привязана к"
    PLACES ||--o{ REVIEWS : "получает"
    PLACES ||--o{ FAVORITES : "сохранена в"
    PLACES ||--o{ EMPLOYEES : "работает в"

    MENU_ITEMS ||--o{ MODIFIERS : "имеет"
    MENU_ITEMS ||--o{ CART_ITEMS : "выбирается в"
    MENU_ITEMS |o--o{ ORDER_ITEMS : "ссылка для аналитики"

    %% ==========================================
    %% СКВОЗНОЙ УЗЕЛ: Заказ и оплата
    %% ==========================================
    ORDERS ||--|{ ORDER_ITEMS : "состоит из"
    ORDERS ||--o| PAYMENTS : "оплачивается через"
    ORDERS ||--o| REVIEWS : "оценивается в"

    %% ------------------------------------------
    %% Описание полей сущностей
    %% ------------------------------------------
    USERS {
        bigint id PK
        varchar phone "UK, NULL для внешнего аккаунта"
        varchar password_hash "Argon2id, NULL для внешнего аккаунта"
        varchar name "Имя клиента"
        varchar email "Опционально"
        timestamptz created_at
    }

    CARTS {
        bigint id PK
        bigint user_id FK "Один клиент - одна корзина"
        bigint place_id FK "Привязка к точке"
        timestamptz updated_at
    }

    CART_ITEMS {
        bigint id PK
        bigint cart_id FK
        bigint menu_item_id FK
        int quantity "Количество порций"
        jsonb selected_modifiers "Выбранные опции"
    }

    PLACES {
        bigint id PK
        varchar name "Название точки"
        varchar address "Адрес павильона"
        varchar status "OPEN | PAUSED | CLOSING_SOON | CLOSED"
        numeric rating "Базовый рейтинг (например 4.8)"
        time opening_time "Время открытия"
        time closing_time "Время закрытия"
        timestamptz paused_until "Окончание паузы"
        timestamptz pause_started_at "Начало паузы и её рабочий день"
        timestamptz created_at
    }

    EMPLOYEES {
        bigint id PK
        bigint place_id FK "Привязка к точке"
        varchar username "UK, логин сотрудника"
        varchar password_hash "Хэш пароля (Argon2id)"
        varchar full_name "ФИО / имя сотрудника"
        varchar role "COOK | MANAGER"
        boolean is_active "DEFAULT true"
        timestamptz created_at
    }

    MENU_ITEMS {
        bigint id PK
        bigint place_id FK "Привязка к точке"
        varchar name "Наименование блюда"
        text description "Состав блюда"
        numeric base_price "Базовая цена"
        varchar category "SHAWARMA | DRINKS | SNACKS"
        boolean is_available "Флаг стоп-листа"
        boolean is_archived "Мягкое удаление, DEFAULT false"
        int cooking_time "Время готовки, мин"
    }

    MODIFIERS {
        bigint id PK
        bigint menu_item_id FK "Привязка к блюду"
        varchar name "Название опции"
        numeric price "Добавочная цена (0.00 для исключений)"
        varchar type "ADDON | EXCLUSION"
        boolean is_available "Наличие модификатора"
    }

    CUSTOMER_EXTERNAL_IDENTITIES {
        varchar issuer PK
        varchar subject PK
        bigint user_id FK
        timestamptz created_at
    }

    ORDER_CREATION_REQUESTS {
        bigint user_id PK, FK
        uuid idempotency_key PK
        varchar request_hash
        bigint order_id FK
        timestamptz created_at
    }

    ORDER_STATUS_EVENT_CURSOR {
        smallint id PK
        bigint last_event_id
    }

    ORDER_STATUS_EVENTS {
        bigint event_id PK
        uuid event_uuid UK
        bigint order_id FK
        varchar status
        timestamptz occurred_at
        varchar cancellation_reason "NULL при отсутствии отмены"
    }

    ORDERS {
        bigint id PK
        bigint user_id FK "Ссылка на клиента"
        bigint place_id FK "Ссылка на точку"
        varchar customer_name "Имя для выдачи"
        numeric total_amount "Итоговая сумма чека"
        varchar status "CREATED | ACCEPTED | COOKING | READY | COMPLETED | CANCELLED"
        varchar order_type "NOT NULL, DEFAULT 'PICKUP'"
        varchar cancellation_reason "OUT_OF_STOCK | KITCHEN_OVERLOADED | etc"
        text cancellation_comment "Комментарий кухни"
        timestamptz created_at "Время оформления"
        timestamptz cooking_started_at "Взятие в работу"
        timestamptz ready_at "Готов к выдаче"
        timestamptz completed_at "Фактическая выдача"
        timestamptz cancelled_at "Время отмены заказа"
    }

    ORDER_ITEMS {
        bigint id PK
        bigint order_id FK "Привязка к чеку"
        bigint menu_item_id FK "Опционально (NULL) для аналитики"
        varchar dish_name "Исторический снимок названия"
        numeric base_price "Исторический снимок цены"
        int quantity "Количество"
        numeric subtotal "Сумма позиции"
        jsonb modifiers_snapshot "Снимок модификаторов на момент оформления"
    }

    PAYMENTS {
        bigint id PK
        bigint order_id FK "Уникальный заказ"
        numeric amount "Сумма списания"
        varchar status "PENDING | SUCCEEDED | FAILED | REFUNDED"
        varchar payment_method "CARD | SBP | CASH"
        varchar transaction_id "ID платежного шлюза"
        timestamptz created_at
    }

    REVIEWS {
        bigint id PK
        bigint order_id FK "1 заказ = 1 отзыв (Post-MVP)"
        bigint user_id FK
        bigint place_id FK
        int rating "Оценка 1-5"
        text comment "Текст отзыва"
        timestamptz created_at
    }

    FAVORITES {
        bigint id PK
        bigint user_id FK "(Post-MVP)"
        bigint place_id FK
        timestamptz created_at
    }
```

### 3.1. Кратности связей и реляционные правила (Кардинальность)
1. **`USERS` $\rightarrow$ `CARTS` (1 : 0..1):** У одного клиента в каждый момент времени может существовать не более одной активной корзины.
2. **`PLACES` $\rightarrow$ `CARTS` (1 : 0..N):** Корзина жестко привязана к одной точке. Добавление блюда из другого заведения требует очистки корзины.
3. **`PLACES` $\rightarrow$ `MENU_ITEMS` (1 : 1..N):** Каждое блюдо принадлежит ровно одной конкретной точке (изоляция каталогов).
4. **`MENU_ITEMS` $\rightarrow$ `MODIFIERS` (1 : 0..N):** К блюду может быть привязано несколько опций и добавок (или ни одной, например, для бутилированных напитков).
5. **`ORDERS` $\rightarrow$ `ORDER_ITEMS` (1 : 1..N):** В заказе обязана присутствовать хотя бы одна позиция.
6. **`ORDERS` $\rightarrow$ `PAYMENTS` (1 : 0..1):** Заказ связан с одной платежной транзакцией (оплата всей суммы целиком).
7. **`ORDERS` $\rightarrow$ `ORDER_ITEMS` (Изоляция через Snapshot):** Состав заказа (`dish_name`, `base_price`, `quantity`, `subtotal`, `modifiers_snapshot`) сохраняется неизменяемым снимком на момент оформления. Наличие опционального поля `menu_item_id` (`BIGINT, NULL`, `ON DELETE SET NULL`) связывает позицию с блюдом для аналитики и отчетов продаж без нарушения неизменяемости исторических финансовых данных.
8. **`PLACES` $\rightarrow$ `EMPLOYEES` (1 : 0..N):** К одной точке питания может быть привязано несколько сотрудников (повара, менеджеры). Каждый сотрудник привязан строго к одной точке (`place_id NOT NULL`, `ON DELETE RESTRICT`), что обеспечивает жесткую изоляцию прав и заказов между заведениями.

### 3.2. Правила внешних ключей (`ON DELETE`)
1. **Каскадное удаление (`ON DELETE CASCADE`) для дочерних позиций:**
   * `menu_items` $\rightarrow$ `modifiers`: при удалении блюда автоматически удаляются все его модификаторы.
   * `carts` $\rightarrow$ `cart_items`: при удалении или сбросе корзины удаляются все ее позиции.
   * `orders` $\rightarrow$ `order_items`: при удалении заказа каскадно удаляются все позиции его снимка.
2. **Запрет удаления (`ON DELETE RESTRICT`) для критических сущностей:**
   * `places` $\rightarrow$ `orders`: запрещено удалять точку питания при наличии связанных заказов.
   * `places` $\rightarrow$ `menu_items`: запрещено удалять точку питания при наличии привязанных блюд меню.
   * `users` $\rightarrow$ `orders`: запрещено удалять профиль клиента при наличии связанных заказов.
   * `orders` $\rightarrow$ `payments`: запрещено удалять заказ при наличии зарегистрированных финансовых транзакций (платежей).
3. **Без каскада (`NO ACTION`):**
   * `menu_items` $\rightarrow$ `cart_items`: блюдо, лежащее в чьей-либо корзине, нельзя удалить физически. Из меню блюдо убирается архивацией (п. 3.3).

### 3.3. Мягкое удаление (архивация) блюд
1. Блюдо убирается из меню установкой `menu_items.is_archived = true` (действие менеджера, п. 1.6). Физически блюда приложением не удаляются — у К2 нет `DELETE` на `menu_items` (п. 2.4).
2. `is_available` и `is_archived` — независимые флаги: `is_available = false` — блюдо временно в стоп-листе (его включает и выключает повар), `is_archived = true` — блюда в меню больше нет.
3. Архивные блюда не показываются в каталоге: запросы меню для К1 фильтруют `is_archived = false`. Если блюдо заархивировали, пока оно лежало в корзине, при валидации заказа ([общая спецификация](../requirements/shared/platform_specification.md), п. 4, событие 2) оно считается недоступным — так же, как позиция в стоп-листе.
4. Архивация не влияет на историю: снимки в `order_items` не меняются, `menu_item_id` в них остаётся заполненным.
5. Модификаторы можно удалять физически (`modifiers` — `DELETE` у К2). Корзина и заказ хранят модификаторы в JSONB без внешнего ключа, поэтому при валидации отсутствующий модификатор считается недоступным.
6. По аналогии для сотрудников: увольнение — `employees.is_active = false`, запись не удаляется.
