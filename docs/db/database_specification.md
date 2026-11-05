# Спецификация базы данных (Database Specification)
 
**СУБД:** PostgreSQL 17  
**Архитектурный контекст:** [00. Общая спецификация предметной области и интеграционный контракт](../requirements/00_shared_specifications.md)  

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

### 1.2. Причины отмены заказа (`CancellationReason`)
* `OUT_OF_STOCK` — на кухне закончились заготовки/ингредиенты.
* `KITCHEN_OVERLOADED` — пиковая нагрузка, кухня не успевает приготовить заказ вовремя.
* `TECHNICAL_FAILURE` — поломка оборудования, авария на точке (отключение света, поломка гриля).
* `CLIENT_CANCELLED` — отмена по инициативе клиента до начала готовки.
* `CLIENT_NO_SHOW` — клиент не явился за готовым блюдом в течение 30 минут.

### 1.3. Статусы точки питания (`PlaceStatus`)
* `OPEN` — точка открыта, прием заказов ведется в штатном режиме.
* `PAUSED` — точка временно приостановила прием заказов (санитарный перерыв, смена заготовок).
* `CLOSING_SOON` — точка работает, но скоро закрывается, поэтому не принимает новые заказы.
* `CLOSED` — точка закрыта по расписанию или на спецобслуживание.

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
* `MANAGER` — управляющий / менеджер точки питания: управление меню заведения, графиком работы, временной приостановкой работы (пауза) и просмотр операционных данных своей точки.

### 1.7. Типы заказа (`OrderType`)
* `PICKUP` — самовывоз клиентом у окна точки питания (в рамках MVP единственный поддерживаемый тип со значением по умолчанию `'PICKUP'`).

---

## 2. Детальная спецификация всех сущностей (Data Dictionary)

### 2.1. Сущности Клиентского контура (Владелец: Команда №1)

#### Таблица `users` (Профиль клиента)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK), автоинкремент (IDENTITY). |
| `phone` | `VARCHAR(20)` | NO | Номер телефона (логин, уникальный). |
| `password_hash` | `VARCHAR(255)` | NO | Хэш пароля клиента (BCrypt). |
| `name` | `VARCHAR(100)`| NO | Имя клиента (отображается повару при выдаче). |
| `email` | `VARCHAR(255)`| YES | Email для отправки чеков. |
| `created_at` | `TIMESTAMPTZ` | NO | Дата регистрации. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `UNIQUE (phone)` — уникальность номера телефона для регистрации и входа.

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
| `selected_modifiers` | `JSONB` | YES | Список выбранных модификаторов и добавок. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (cart_id) REFERENCES carts(id) ON DELETE CASCADE` — каскадное удаление позиций корзины при удалении корзины.
  * `FOREIGN KEY (menu_item_id) REFERENCES menu_items(id)`
  * `CHECK (quantity >= 1)` — количество порций не может быть меньше 1 (`quantity >= 1`).

#### Таблица `payments` (Транзакции оплаты)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | FK на `orders.id`. |
| `amount` | `NUMERIC(10,2)`| NO | Сумма к оплате в рублях. |
| `status` | `VARCHAR(30)` | NO | Статус транзакции (`PaymentStatus`). |
| `payment_method` | `VARCHAR(50)` | NO | Метод оплаты (`SBP`, `CARD`, `CASH`). |
| `transaction_id` | `VARCHAR(100)`| YES | Внешний ID транзакции шлюза. |
| `created_at` | `TIMESTAMPTZ` | NO | Время проведения транзакции. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE RESTRICT` — запрет удаления заказа при наличии зарегистрированных финансовых транзакций (платежей).
  * `UNIQUE (order_id)` — одна оплата на один заказ.
  * `CHECK (amount > 0)` — сумма транзакции должна быть строго больше нуля (`amount > 0`).

#### Таблица `reviews` (Отзывы)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | FK на `orders.id` (1 заказ — максимум 1 отзыв). |
| `user_id` | `BIGINT` | NO | FK на `users.id`. |
| `place_id` | `BIGINT` | NO | FK на `places.id`. |
| `rating` | `INT` | NO | Оценка от 1 до 5. |
| `comment` | `TEXT` | YES | Текст отзыва клиента. |
| `created_at` | `TIMESTAMPTZ` | NO | Дата публикации. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id)`
  * `UNIQUE (order_id)` — не более одного отзыва на заказ.
  * `CHECK (rating BETWEEN 1 AND 5)` — допустимый рейтинг от 1 до 5 звезд (`rating BETWEEN 1 AND 5`).

#### Таблица `favorites` (Избранные точки)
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
| `status` | `VARCHAR(30)` | NO | Текущий статус работы (`PlaceStatus`). |
| `rating` | `NUMERIC(2,1)`| YES | Базовый рейтинг (например 4.8). |
| `paused_until` | `TIMESTAMPTZ` | YES | До какого времени точка на паузе (если `PAUSED`). |
| `opening_time` | `TIME` | NO | Время планового открытия (например, `10:00`). |
| `closing_time` | `TIME` | NO | Время закрытия (например, `22:00`). |
| `created_at` | `TIMESTAMPTZ` | NO | Дата создания точки. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `CHECK (rating BETWEEN 1 AND 5)` — базовый рейтинг точки питания от 1 до 5 звезд (`rating BETWEEN 1 AND 5`).

#### Таблица `menu_items` (Блюда меню)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK). |
| `place_id` | `BIGINT` | NO | FK на `places.id`. |
| `name` | `VARCHAR(150)`| NO | Наименование позиции. |
| `description` | `TEXT` | YES | Состав, вес, описание блюда. |
| `base_price` | `NUMERIC(10,2)`| NO | Базовая стоимость позиции. |
| `category` | `VARCHAR(50)` | NO | Категория (`SHAWARMA`, `DRINKS`, `SNACKS`). |
| `is_available` | `BOOLEAN` | NO | Флаг доступности (стоп-лист). По умолчанию `true`. |
| `cooking_time` | `INT` | NO | Базовое время приготовления в минутах (для расчета очереди). |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных позиций меню.
  * `CHECK (base_price >= 0)` — неотрицательная базовая цена блюда (`base_price >= 0`).
  * `CHECK (cooking_time > 0)` — базовое время приготовления должно быть строго больше 0 минут (`cooking_time > 0`).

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

#### Таблица `employees` (Сотрудники точек питания)
| Поле | Тип данных | Nullable | Описание |
|---|---|---|---|
| `id` | `BIGINT` | NO | Первичный ключ (PK), автоинкремент (IDENTITY). |
| `place_id` | `BIGINT` | NO | FK на `places.id` (ON DELETE RESTRICT, NOT NULL) — привязка сотрудника к его точке. |
| `username` | `VARCHAR(50)` | NO | Логин сотрудника для входа в терминал кухни или панель менеджера (UNIQUE). |
| `password_hash` | `VARCHAR(255)` | NO | Хэш пароля сотрудника (BCrypt). |
| `full_name` | `VARCHAR(100)` | NO | ФИО / имя сотрудника для смены. |
| `role` | `VARCHAR(30)` | NO | Перечисление роли (`COOK`, `MANAGER`). |
| `is_active` | `BOOLEAN` | NO | Флаг активности (работает / уволен). По умолчанию `true`. |
| `created_at` | `TIMESTAMPTZ` | NO | Время создания учетной записи. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `UNIQUE (username)` — запрет дублирования логинов сотрудников.
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных сотрудников.
  * `INDEX idx_employees_place_id (place_id)` — индекс на `place_id` для быстрого поиска сотрудников заведения и ускорения валидации внешнего ключа.

---

### 2.3. Сквозные сущности (Общий контур обмена данными)

#### Таблица `orders` (Заказы)
*Мастер создания:* Команда 1 (Клиент) (Только INSERT+SELECT).  
*Мастер обработки жизненного цикла:* Команда 2 (Бизнес) (Только UPDATE+SELECT).

| Поле | Тип данных | Nullable | Контур-источник | Описание |
|---|---|---|---|---|
| `id` | `BIGINT` | NO | Команда 1 | Первичный ключ (PK), номер заказа. |
| `user_id` | `BIGINT` | NO | Команда 1 | FK на `users.id`. |
| `customer_name` | `VARCHAR(100)` | NO | Команда 1 | Имя клиента для выдачи поваром. |
| `place_id` | `BIGINT` | NO | Команда 1 | FK на `places.id`. |
| `total_amount` | `NUMERIC(10,2)` | NO | Команда 1 | Итоговая стоимость чека. |
| `status` | `VARCHAR(30)` | NO | К1 $\rightarrow$ К2 | Статус заказа (`OrderStatus`). |
| `order_type` | `VARCHAR(20)` | NO | Команда 1 | Способ получения / тип заказа (`OrderType`). В MVP строго `PICKUP`. Значение по умолчанию: `'PICKUP'`. |
| `cancellation_reason`| `VARCHAR(50)` | YES | Команда 2 | Причина отмены (`CancellationReason`). |
| `cancellation_comment`| `TEXT` | YES | Команда 2 | Пояснение кухни при отмене. |
| `created_at` | `TIMESTAMPTZ` | NO | Команда 1 | Время оформления/подтверждения заказа. |
| `cooking_started_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время взятия поваром в работу. |
| `ready_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время завершения приготовления. |
| `completed_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время выдачи заказа клиенту. |
| `cancelled_at` | `TIMESTAMPTZ` | YES | Команда 2 | Время перехода заказа в статус CANCELLED (фиксируется вместе с `cancellation_reason` и `cancellation_comment`). |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT` — запрет удаления пользователя при наличии оформленных заказов.
  * `FOREIGN KEY (place_id) REFERENCES places(id) ON DELETE RESTRICT` — запрет удаления точки питания при наличии привязанных заказов.
  * `CHECK (total_amount >= 0)` — неотрицательная общая стоимость заказа (`total_amount >= 0`).
  * `order_type VARCHAR(20) NOT NULL DEFAULT 'PICKUP'` — тип заказа (в рамках MVP допустимо только значение `'PICKUP'`).
  * `INDEX idx_orders_place_status (place_id, status)` — составной индекс для быстрой выборки активных заказов кухни конкретной точки.

#### Таблица `order_items` (Снимок состава заказа / Snapshot)
> **Важное архитектурное правило:** Состав оформленного заказа сохраняется в виде неизменяемого снимка (snapshot). Если владелец точки изменит цену шаурмы в `menu_items` через час после заказа, исторические данные и сумма чека в `order_items` не должны измениться.

| Поле | Тип данных | Nullable | Контур-источник | Описание |
|---|---|---|---|---|
| `id` | `BIGINT` | NO | Команда 1 | Первичный ключ (PK). |
| `order_id` | `BIGINT` | NO | Команда 1 | FK на `orders.id`. |
| `menu_item_id` | `BIGINT` | YES | Команда 1 | Опциональная ссылка на `menu_items.id` (для аналитики и отчетов продаж по блюдам). |
| `dish_name` | `VARCHAR(150)` | NO | Команда 1 | Снимок названия блюда на момент покупки. |
| `base_price` | `NUMERIC(10,2)` | NO | Команда 1 | Снимок базовой цены на момент покупки. |
| `quantity` | `INT` | NO | Команда 1 | Количество порций. |
| `subtotal` | `NUMERIC(10,2)` | NO | Команда 1 | Итоговая сумма позиции с учетом модификаторов. |
| `modifiers_snapshot` | `JSONB` | YES | Команда 1 | Полный список выбранных допов/исключений с их ценами на момент заказа. |

* **Индексы и ограничения:**
  * `PRIMARY KEY (id)`
  * `FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE` — каскадное удаление позиций заказа при удалении заказа.
  * `FOREIGN KEY (menu_item_id) REFERENCES menu_items(id) ON DELETE SET NULL` — опциональная привязка к позиции меню для аналитики (при удалении блюда связь обнуляется, снимок цен и названий остается неизменяемым).
  * `CHECK (base_price >= 0)` — неотрицательная базовая стоимость блюда (`base_price >= 0`).
  * `CHECK (subtotal >= 0)` — неотрицательная итоговая сумма позиции (`subtotal >= 0`).
  * `CHECK (quantity >= 1)` — количество порций не может быть меньше 1 (`quantity >= 1`).

---

## 3. Схема сущностей и связей (ER-диаграмма)

На схеме отображены сущности обоих контуров, типы полей, первичные (PK) и внешние (FK) ключи, а также кратности связей (Cardinality).

```mermaid
erDiagram
    %% ==========================================
    %% КОМАНДА 1: Клиентский контур
    %% ==========================================
    USERS ||--o{ CARTS : "имеет"
    USERS ||--o{ ORDERS : "оформляет"
    USERS ||--o{ REVIEWS : "пишет"
    USERS ||--o{ FAVORITES : "добавляет"

    CARTS ||--|{ CART_ITEMS : "содержит"
    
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
        varchar phone "UK, не пустой"
        varchar password_hash "Хэш пароля (BCrypt)"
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
        timestamptz created_at
    }

    EMPLOYEES {
        bigint id PK
        bigint place_id FK "Привязка к точке"
        varchar username "UK, логин сотрудника"
        varchar password_hash "Хэш пароля (BCrypt)"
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
        varchar category "SHAWARMA | DRINKS | etc"
        boolean is_available "Флаг стоп-листа"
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

    ORDERS {
        bigint id PK
        bigint user_id FK "Ссылка на клиента"
        bigint place_id FK "Ссылка на точку"
        varchar customer_name "Имя для выдачи"
        numeric total_amount "Итоговая сумма чека"
        varchar status "CREATED | ACCEPTED | COOKING | READY | COMPLETED | CANCELLED"
        varchar order_type "NOT NULL, DEFAULT 'PICKUP'"
        varchar cancellation_reason "OUT_OF_STOCK | OVERLOADED | etc"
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
        jsonb modifiers_snapshot "Снимок модификаторов на момент оплаты"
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
7. **`ORDERS` $\rightarrow$ `ORDER_ITEMS` (Изоляция через Snapshot):** Состав заказа (`dish_name`, `base_price`, `subtotal`, `modifiers_snapshot`) сохраняется неизменяемым снимком на момент оплаты. Наличие опционального поля `menu_item_id` (`BIGINT, NULL`, `ON DELETE SET NULL`) связывает позицию с блюдом для аналитики и отчетов продаж без нарушения неизменяемости исторических финансовых данных.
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


---

### Навигация по спецификациям проекта
* [Shared Specifications](../requirements/00_shared_specifications.md) — глоссарий предметной области, границы MVP и точки интеграции контуров
* [Client API](../api/client_api.md) — спецификация REST API Клиентского контура
* [Backend API](../api/backend_api.md) — спецификация REST API Бизнес-контура
