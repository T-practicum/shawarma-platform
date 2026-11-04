# Спецификация REST API Клиентского контура

**Базовый URL:** `http://localhost:8080/api/v1`  
**Формат данных:** `application/json; charset=utf-8`  
**Версия документа:** 1.1 (04.11.2026)

> Все пути в документе указаны **относительно базового URL**. Полный путь запроса: `/api/v1<путь>`.  
> Пример: `POST /auth/register` → `POST http://localhost:8080/api/v1/auth/register`.

## 1. Модуль авторизации (`AuthController`)

### 1.1. Регистрация клиента
* **Метод:** `POST /auth/register`
  * **Тело запроса:**
```json
{
  "name": "Иван",
  "phone": "+79991234567",
  "password": "StrongPass123"
}
```
* **Валидация DTO:**
  * `name`: `@NotBlank`, `@Size(min = 2, max = 100)`
  * `phone`: `@NotBlank`, формат `+7` и 10 цифр, уникальный
  * `password`: `@NotBlank`, `@Size(min = 8, max = 72)`
* **Ответ `201 Created`:**
```json
{
  "user_id": 7,
  "name": "Иван",
  "phone": "+79991234567",
  "created_at": "2026-10-21T12:00:00Z"
}
```

### 1.2. Вход клиента
* **Метод:** `POST /auth/login`
* **Тело запроса:**
```json
{
  "phone": "+79991234567",
  "password": "StrongPass123"
}
```
* **Валидация DTO:** `phone` и `password` — `@NotBlank`.
* **Ответ `200 OK`:**
```json
{
  "access_token": "<jwt>",
  "token_type": "Bearer",
  "expires_in": 3600
}
```

---

## 2. Модуль каталога и меню (`CatalogController`)

Данные принадлежат Бизнес-контуру (Команда №2). Клиентский контур только читает их.

### 2.1. Получение списка точек
* **Метод:** `GET /business/places`
* **Доступ:** публичный.
* **Ответ `200 OK`:**
```json
[
  {
    "id": 1,
    "name": "Шаурма у Вуза",
    "address": "ул. Заки Валиди, 32",
    "status": "OPEN",
    "paused_until": null,
    "opening_time": "10:00",
    "closing_time": "22:00"
  }
]
```
* **Коды ответов:** `200 OK`.

### 2.1а. Получение карточки точки
* **Метод:** `GET /business/places/{placeId}`
* **Доступ:** публичный.
* **Path-параметр:** `placeId` (Long) — идентификатор точки питания.
* **Ответ `200 OK`:**
```json
{
  "id": 1,
  "name": "Шаурма у Вуза",
  "address": "ул. Заки Валиди, 32",
  "status": "OPEN",
  "paused_until": null,
  "opening_time": "10:00",
  "closing_time": "22:00"
}
```
* **Коды ответов:** `200 OK`, `404 Not Found` (точка с указанным `placeId` не существует).

### 2.2. Получение меню точки
* **Метод:** `GET /business/places/{placeId}/menu`
* **Доступ:** публичный (чтение).
* **Используемые клиентом поля ответа** (структура из спецификации Бизнес-контура, п. 5.1): `id`, `name`, `description`, `base_price`, `category`, `is_available`, `modifiers[]` (`id`, `name`, `price`, `type`, `is_available`).
* **Правило отображения:** позиции и модификаторы с `is_available = false` отображаются серыми с пометкой «Закончилось» и недоступны для добавления в корзину.


---

## 3. Модуль корзины (`CartController`)

Доступ: `ROLE_CUSTOMER`. У клиента одна активная корзина, и она относится к одной точке.

### 3.1. Получение корзины
* **Метод:** `GET /cart`
* **Ответ `200 OK`:**
```json
{
  "cart_id": 3,
  "place_id": 1,
  "items": [
    {
      "item_id": 21,
      "menu_item_id": 12,
      "dish_name": "Шаурма Классическая",
      "quantity": 1,
      "selected_modifiers": [
        { "modifier_id": 102, "type": "ADDON", "name": "Халапеньо", "price": 30.00 },
        { "modifier_id": 103, "type": "EXCLUSION", "name": "Без лука", "price": 0.00 }
      ],
      "subtotal": 300.00
    }
  ],
  "total_amount": 300.00,
  "updated_at": "2026-10-21T12:05:00Z"
}
```
* **Пустая корзина:** `items` — пустой список, `place_id` — `null`, `total_amount` — `0.00`.

### 3.2. Добавление блюда в корзину
* **Метод:** `POST /cart/items`
* **Тело запроса:**
```json
{
  "menu_item_id": 12,
  "quantity": 1,
  "selected_modifiers": [
    { "modifier_id": 102 },
    { "modifier_id": 103 }
  ]
}
```
* **Валидация DTO:**
  * `menu_item_id`: `@NotNull`
  * `quantity`: `@NotNull`, `@Min(1)`
  * `selected_modifiers`: необязательный список; каждый модификатор должен принадлежать выбранному блюду. 
* **Ответ `201 Created`:** актуальная корзина (формат как в п. 4.1).

### 3.3. Изменение количества
* **Метод:** `PATCH /cart/items/{itemId}`
* **Тело запроса:**
```json
{
  "quantity": 2
}
```
* **Валидация DTO:** `quantity`: `@NotNull`, `@Min(1)`.
* **Ответ `200 OK`:** актуальная корзина.

### 3.4. Удаление позиции из корзины
* **Метод:** `DELETE /cart/items/{itemId}`
* **Ответ `200 OK`:** актуальная корзина.
* **Коды ответов:** `200 OK`, `401 Unauthorized`, `404 Not Found`.

### 3.5. Очистка корзины
* **Метод:** `DELETE /cart`
* **Назначение:** сброс корзины, например при смене точки.
* **Ответ:** `204 No Content`.

---

## 4. Модуль заказов (`OrderController`)

Доступ: `ROLE_CUSTOMER`.

### 4.1. Оформление заказа из корзины
Создаёт заказ со статусом `CREATED` и неизменяемый снимок состава (`order_items`). Оплата выполняется отдельным запросом (п. 5.1).

* **Метод:** `POST /orders`
* **Тело запроса:**
```json
{
  "receiving_method": "PICKUP"
}
```
* **Валидация DTO:** `receiving_method`: необязательное, единственное допустимое значение в MVP — `PICKUP` (самовывоз).
* **Логика бэкенда:**
  * `customer_id` и `customer_name` берутся из профиля авторизованного клиента.
  * `place_id` и состав берутся из корзины.
  * `total_amount` рассчитывается на сервере. Цены фиксируются на момент оформления (снимок).
* **Ответ `201 Created`:**
```json
{
  "order_id": 105,
  "place_id": 1,
  "status": "CREATED",
  "customer_name": "Иван",
  "total_amount": 300.00,
  "created_at": "2026-10-21T12:08:00Z",
  "items": [
    {
      "dish_name": "Шаурма Классическая",
      "base_price": 270.00,
      "quantity": 1,
      "subtotal": 300.00,
      "modifiers_snapshot": [
        { "type": "ADDON", "name": "Халапеньо", "price": 30.00 },
        { "type": "EXCLUSION", "name": "Без лука", "price": 0.00 }
      ]
    }
  ]
}
```

### 4.2. Получение заказа и его статуса
Используется на экране отслеживания.

* **Метод:** `GET /orders/{orderId}`
* **Ответ `200 OK`:**
```json
{
  "order_id": 105,
  "place_id": 1,
  "status": "COOKING",
  "customer_name": "Иван",
  "total_amount": 300.00,
  "cancellation_reason": null,
  "cancellation_comment": null,
  "created_at": "2026-10-21T12:08:00Z",
  "cooking_started_at": "2026-10-21T12:15:00Z",
  "ready_at": null,
  "completed_at": null,
  "items": [
    {
      "dish_name": "Шаурма Классическая",
      "base_price": 270.00,
      "quantity": 1,
      "subtotal": 300.00,
      "modifiers_snapshot": [
        { "type": "ADDON", "name": "Халапеньо", "price": 30.00 }
      ]
    }
  ]
}
```
* **Допустимые значения `status`:** `CREATED`, `ACCEPTED`, `COOKING`, `READY`, `COMPLETED`, `CANCELLED`.

---

## 5. Модуль оплаты (`PaymentController`)

Доступ: `ROLE_CUSTOMER`. В MVP используется тестовый шлюз (Mock), реальный банк не подключается.

### 5.1. Оплата заказа
* **Метод:** `POST /orders/{orderId}/payments`
* **Тело запроса:**
```json
{
  "payment_method": "CARD"
}
```
* **Валидация DTO:** `payment_method`: `@NotNull`, допустимые значения `SBP`, `CARD`.
* **Логика бэкенда (по порядку):**
  1. Проверка: заказ принадлежит клиенту и находится в статусе `CREATED`.
  2. Валидация перед оплатой (по контракту):
     * точка имеет статус `OPEN`;
     * ни одна позиция и ни один модификатор заказа не попали в стоп-лист;
     * до закрытия точки осталось не менее 15 минут.
  3. Создание платежа (`PENDING`), проведение тестового списания, платёж `SUCCEEDED`.
  4. Заказ переходит в статус `ACCEPTED`.
  5. Передача заказа на кухню: `POST /kitchen/orders` (раздел 7.1).
  6. Очистка корзины клиента.
* **Ответ `201 Created`:**
```json
{
  "payment_id": 55,
  "order_id": 105,
  "status": "SUCCEEDED",
  "amount": 300.00,
  "payment_method": "CARD",
  "transaction_id": "mock-7f3a91",
  "order_status": "ACCEPTED",
  "created_at": "2026-10-21T12:10:00Z"
}
```
---

## 6. Взаимодействие с Бизнес-контуром (стык контуров)

### 6.1. Передача оплаченного заказа на кухню (вызов Клиентского контура)
После успешной оплаты Клиентский контур вызывает эндпоинт Бизнес-контура (спецификация Команды №2, п. 2.3).

* **Метод:** `POST /kitchen/orders`
* **Тело запроса** формируется из снимка заказа:
```json
{
  "order_id": 105,
  "place_id": 1,
  "customer_name": "Иван",
  "total_amount": 300.00,
  "items": [
    {
      "dish_name": "Шаурма Классическая",
      "base_price": 270.00,
      "quantity": 1,
      "subtotal": 300.00,
      "modifiers_snapshot": [
        { "type": "ADDON", "name": "Халапеньо", "price": 30.00 }
      ]
    }
  ]
}
```
* **Ожидаемый ответ:** `201 Created`. 

### 6.2. Получение обновлённого статуса заказа (предложение)
Бизнес-контур меняет статус через `PATCH /kitchen/orders/{orderId}/status`. Чтобы клиент видел актуальный статус, предлагается внутренний эндпоинт Клиентского контура, который вызывает Бизнес-контур после каждой смены статуса.

* **Метод:** `PATCH /internal/orders/{orderId}/status`
* **Доступ:** только внутренний вызов Бизнес-контура.
* **Тело запроса:**
```json
{
  "status": "CANCELLED",
  "cancellation_reason": "OUT_OF_STOCK",
  "cancellation_comment": "Закончился фирменный соус"
}
```
* **Валидация DTO:** `status`: `@NotNull`, значения `COOKING`, `READY`, `COMPLETED`, `CANCELLED`. При `CANCELLED` поле `cancellation_reason` обязательно.
* **Логика бэкенда:**
  * При `READY` клиенту отправляется оповещение «Заберите заказ».
  * При `CANCELLED` автоматически инициируется возврат платежа (`REFUNDED`).
* **Альтернатива:** общая база данных (таблица `orders`), как допускает контракт. Вариант необходимо выбрать совместно.

---

## 7. Эндпоинты после MVP (Post-MVP)

Подробная спецификация будет добавлена после согласования границ MVP.

* `GET /orders` — история заказов клиента.
* `POST /orders/{orderId}/repeat` — повтор заказа (сборка корзины из прошлого заказа).
* `POST /orders/{orderId}/review` — отзыв (оценка 1–5 и комментарий) по завершённому заказу, один отзыв на заказ.
* `GET /business/places/{placeId}/reviews` — отзывы о точке.
* `GET /favorites` — список избранных точек.
* `POST /favorites` — добавить точку в избранное.
* `DELETE /favorites/{placeId}` — убрать точку из избранного.

