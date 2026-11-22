# Что уже есть в бэкенде для клиентского веба

Повторная проверка локального `shawarma-platform` от 18 ноября 2026 года: ветка `develop`, HEAD `41361b75c7cb878b5a75ba25819c8a3fcdd2e7a6`, рабочее дерево чистое. Клиентские оформление и чтение заказов теперь реализованы: в этом срезе есть все 14 операций Client API. Наблюдения получены чтением исходников и существующих тестов, без запуска HTTP-сервера или тестов. Пути к исходникам ниже указаны относительно `../shawarma-platform/`.

Этот аудит исходников предшествовал реализации клиента. Позднее выполнены реальный API smoke и браузерный путь на отдельном стенде; результаты — в [состоянии интеграции](integration-status.md) и [ходе реализации](progress.md). Наблюдения об устройстве серверного кода ниже сохраняются отдельно от этих прогонов.

Исходные спецификации скопированы без изменений в [api/client_api.yaml](api/client_api.yaml), [api/backend_api.yaml](api/backend_api.yaml) и [api/_common.yaml](api/_common.yaml). Версия OpenAPI — 3.0.3; версия Client API — 1.1.0. Наличие маршрута в коде и совпадение поведения с контрактом проверяются отдельно; обнаруженные расхождения перечислены ниже. Swagger `/v3/api-docs` показывает реализованные маршруты (`src/main/resources/application.properties`), поэтому его схемы могут отличаться от файла в `docs/api`.

## Маршруты

Базовый URL из контракта — `http://localhost:8080/api/v1`. Таблица показывает наличие обработчика в текущем коде, а не результат проверки работающего сервера.

| Метод и путь относительно `/api/v1` | Доступ | Наличие в исходниках |
| --- | --- | --- |
| `POST /auth/register` | Публичный | `customer/auth/api/CustomerAuthController.java`: `201`, профиль без JWT |
| `POST /auth/login` | Публичный | Тот же контроллер: `200`, Bearer JWT |
| `GET /business/places` | Публичный | `business/place/api/PlaceController.java`: каталог всех точек |
| `GET /business/places/{placeId}` | Публичный | Тот же контроллер: карточка точки |
| `GET /places/{placeId}/menu` | Публичный | `customer/catalog/api/CatalogController.java`: меню для покупателя |
| `GET /cart` | `ROLE_CUSTOMER` | `customer/cart/api/CartController.java`: актуальная корзина |
| `POST /cart/items` | `ROLE_CUSTOMER` | Тот же контроллер: новая позиция `201`, объединение с существующей `200` |
| `PATCH /cart/items/{itemId}` | `ROLE_CUSTOMER` | Тот же контроллер: изменение количества, `200` |
| `DELETE /cart/items/{itemId}` | `ROLE_CUSTOMER` | Тот же контроллер: обновлённая корзина, `200` |
| `DELETE /cart` | `ROLE_CUSTOMER` | Тот же контроллер: `204` без тела |
| `POST /orders` | `ROLE_CUSTOMER` | `customer/order/api/OrderController.java`: оформление из корзины, `201` |
| `GET /orders/active` | `ROLE_CUSTOMER` | Тот же контроллер: все свои `ACCEPTED`, `COOKING`, `READY`, `200` и массив |
| `GET /orders/latest` | `ROLE_CUSTOMER` | Тот же контроллер: свой последний заказ, `200` или `204` без тела |
| `GET /orders/{orderId}` | `ROLE_CUSTOMER` | Тот же контроллер: свой заказ, `200`; чужой или отсутствующий — `404` |

Полные пути исходников в таблице начинаются с `src/main/java/shawarma/`. Клиентские `/orders` обслуживают `customer/order/api/OrderController.java`, `customer/order/application/OrderCreationService.java`, `OrderQueryService.java` и репозитории `customer/order/persistence/`. Доступ проверяется в `common/security/SecurityConfiguration.java` и `@PreAuthorize` контроллера и сервисов. JWT отсутствует или недействителен — `401`; JWT сотрудника — `403`.

Публичный каталог точек действительно расположен под `/business/places`. Меню покупателя — `/places/{placeId}/menu`; `/business/places/{placeId}/menu` относится к менеджеру и требует бизнес-роль. Это разные операции.

## Авторизация и запросы из браузера

Вход возвращает `access_token`, `token_type: "Bearer"`, `expires_in: 3600`. Защищённые запросы используют заголовок `Authorization: Bearer <access_token>`. JWT клиента содержит `sub` с телефоном, `user_id`, `name`, `role: "ROLE_CUSTOMER"`, `iat`, `exp`; роль сотрудника подходит только для бизнес-контура. Проверка claims находится в `customer/auth/security/CustomerJwtPrincipalConverter.java`, выпуск токена — в `common/security/JwtTokenIssuer.java`.

Регистрация принимает `name`, `phone`, `password`: имя 2–100 символов и не пустое, телефон в формате `+7` и 10 ASCII-цифр, пароль 8–64 Unicode-кодовые точки без непарных UTF-16-суррогатов. При входе пустой или некорректный Unicode-пароль даёт `400 VALIDATION_ERROR`, пароль длиннее 64 кодовых точек — `401 AUTHENTICATION_FAILED`. Пароль на сервере хешируется Argon2id. Источники: `customer/auth/api/dto/RegisterRequest.java`, `LoginRequest.java`, `customer/auth/application/CustomerPasswords.java`.

Клиентских endpoint для refresh, logout, чтения или редактирования профиля в контракте и коде нет. `POST /auth/register` не выполняет вход; для получения токена предусмотрен отдельный `POST /auth/login`.

Сервер использует stateless JWT: HTTP-сессии, Basic Auth и form login отключены. В проверенных `src/` и `infra/` не найдены `.cors(...)`, `CorsConfiguration`, `@CrossOrigin` или CORS-заголовки. Для веба на другом origin потребуется отдельно решить проксирование `/api` или настройку CORS; текущий срез сам по себе не подтверждает возможность прямого запроса из браузера с другого порта. См. `common/security/SecurityConfiguration.java`.

## Каталог, корзина и деньги

Публичное меню исключает архивные блюда, но оставляет блюда и модификаторы из стоп-листа с `is_available: false`. JSON использует snake_case там, где это задано контрактом: `base_price`, `is_available`, `menu_item_id`, `selected_modifiers`, `modifier_id`, `total_amount`, `updated_at`. DTO и SQL находятся в `customer/catalog/api/dto/` и `customer/catalog/persistence/CatalogRepository.java`. Поля изображения блюда в публичном DTO и контракте нет.

У клиента одна активная корзина одной точки. Отсутствующая корзина возвращает `cart_id`, `place_id`, `updated_at` равными `null`, `items: []`, `total_amount: 0.00`. Чтение не создаёт запись в БД. `POST /cart/items` принимает `menu_item_id`, `quantity >= 1` и `selected_modifiers: [{"modifier_id": ...}]`; отсутствие списка, `null` и `[]` в реализации трактуются как отсутствие модификаторов. Дубликаты идентификаторов модификаторов дают `400`; одинаковый набор модификаторов объединяет количество, независимо от порядка. Корзина другой точки даёт `409 CART_PLACE_CONFLICT`, автоматической очистки нет. Источники: `customer/cart/api/dto/CartRequests.java`, `customer/cart/application/CartService.java`.

Цены при чтении пересчитываются по текущим данным меню. Для доступной позиции `subtotal = quantity × (base_price + сумма цен модификаторов)`. Недоступная позиция остаётся в корзине с `is_available: false`, `subtotal: null`; если есть хотя бы одна такая позиция, весь `total_amount: null`. Снимки имён/цен удалённых модификаторов используются для отображения, а не как подтверждение доступности. Доступность корзины не проверяет расписание точки.

В JSON деньги представлены числами; бэкенд считает через `BigDecimal` с двумя десятичными знаками. Источники: `customer/cart/domain/PriceCalculator.java`, `customer/cart/application/CartService.java`. Итог сервера важен для отображения стоимости; расчёты JavaScript с обычными дробными числами могут давать погрешность. Лимит, используемый реализацией при добавлении и изменении корзины, — `99999999.99`.

## Заказы: текущее оформление и чтение

MVP поддерживает `PICKUP`, оплату на кассе при получении (`CASH`) и создание сразу в `ACCEPTED`. Код оформления не создаёт платежей; отдельного поля `payment_method` в запросе и ответе заказа нет. Онлайн-оплата, `CREATED` и полная история заказов отложены. Статусы отслеживания — `ACCEPTED`, `COOKING`, `READY`, `COMPLETED`, `CANCELLED`; при `READY` показывается предложение забрать заказ. Клиентского endpoint отмены нет: просьбу клиента фиксирует сотрудник.

`POST /orders` требует JSON-тело: `{"order_type":"PICKUP"}` или `{}`. Отсутствующее тело и JSON `null` отклоняются с `400 VALIDATION_ERROR`; отсутствующий `order_type` подставляет `PICKUP`. `user_id` и имя берутся из JWT, точка и состав — из серверной корзины; клиент не передаёт цены и итог. Запрос с `order_type: null` также фактически принимается как `PICKUP`, хотя nullable для этого поля в YAML не указан. DTO запроса — `customer/order/api/dto/CreateOrderRequest.java`.

`OrderCreationService.createOrder` выполняется в одной транзакции `READ_COMMITTED`: блокирует строку клиента и корзину, читает точку и текущий каталог с блокировками, проверяет наличие и доступность блюда, отсутствие архива, принадлежность и доступность модификаторов, количество и точную сумму. Для каждой позиции и общего итога действует лимит `99999999.99`; превышение возвращает `409 ORDER_AMOUNT_LIMIT_EXCEEDED`, а сообщение включает сумму и лимит. Сервер фиксирует имена, цены и состав в `orders`/`order_items`, устанавливает `ACCEPTED` и `PICKUP`, затем удаляет корзину с позициями. При отказе или ошибке записи транзакция откатывается и корзина сохраняется. Отдельного HTTP-вызова передачи заказа на кухню нет: бизнес-контур читает общую БД.

Точка должна иметь сохранённый статус `OPEN`; фактическое время дополнительно проверяется от открытия до закрытия минус 15 минут включительно. Расписание относится к `Asia/Yekaterinburg`, часы `opening_time`/`closing_time` имеют формат `HH:mm`, временные метки — ISO date-time. Ровно за 15 минут приём ещё разрешён. Оформление само не пересчитывает сохранённый статус или истечение паузы: это делает `business/place/application/PlaceStatusScheduler.java` с интервалом по умолчанию 10 секунд. Поэтому после автоматического открытия или окончания паузы возможен краткий отказ до обновления статуса. См. `customer/order/persistence/OrderCreationPlaceRepository.java`, `api/_common.yaml`, `common/config/TimeConfiguration.java`.

Пустая корзина даёт `400 CART_EMPTY`; неподходящие статус или время точки — `409 PLACE_NOT_ACCEPTING_ORDERS`; недоступное, удалённое или чужое блюдо/модификатор — `409 ITEM_UNAVAILABLE`. После успешного оформления `GET /cart` возвращает пустую корзину. Одновременные оформления одной корзины сериализуются: один запрос создаёт заказ, второй после очистки получает `400 CART_EMPTY`. Это защищает одну текущую корзину, но не вводит идемпотентный ключ для повторной попытки после её нового наполнения.

`OrderQueryService` читает заказы и сохранённые снимки позиций, без перерасчёта по текущему меню. `GET /orders/{orderId}` фильтрует одновременно по `id` и `user_id`, поэтому чужой и отсутствующий заказ дают одинаковый `404 RESOURCE_NOT_FOUND`. `GET /orders/active` возвращает все свои заказы в `ACCEPTED`, `COOKING`, `READY`, сортирует по `created_at DESC, id DESC`; если заказов нет — `200` и `[]`. У клиента может быть несколько активных заказов из разных точек. `GET /orders/latest` использует ту же сортировку, но выбирает один последний созданный заказ независимо от текущего статуса, включая `COMPLETED`/`CANCELLED`; если заказов нет — `204` без тела. Позиции сортируются по ID; для списка активных заказов загружаются одним дополнительным запросом. Источники: `customer/order/persistence/CustomerOrderRepository.java`, `CustomerOrderItemRepository.java`.

Ответ содержит `order_id`, `place_id`, `status`, `order_type`, `customer_name`, `total_amount`, временные метки, поля отмены и `items` со снимками `dish_name`, `base_price`, `quantity`, `subtotal`, `modifiers_snapshot`. Nullable-поля сохраняются в JSON как `null`. DTO также возвращает `items[].menu_item_id`, допускающий `null` после удаления блюда; этого поля нет в YAML `OrderItemSnapshot`. Дополнительные поля YAML не запрещает, поэтому это расширение ответа, но сгенерированный только по исходному контракту тип его не описывает. Источник: `customer/order/api/dto/CustomerOrderResponse.java`.

После потери ответа оформления доступны `GET /orders/latest` и `GET /orders/active`, затем чтение найденного заказа. `POST /orders` не обещает идемпотентности: автоматически повторять оформление для восстановления результата нельзя. Пока транзакция не завершилась, `/latest` может показывать предыдущий заказ или `204`; этот ответ не доказывает, что оформление отказало. При нескольких оформлениях аккаунта `/latest` не сопоставляет результат конкретной попытке POST. Это ограничение прямо описано в исходном контракте.

Есть важный нюанс ответа `201`: контроллер сначала завершает транзакцию создания, затем отдельным вызовом `queryService.getOrderById` перечитывает заказ. Если кухня успеет изменить статус между этими шагами, тело `201` может содержать уже `COOKING` или другой актуальный статус. Начальный статус записи остаётся `ACCEPTED`, однако ограничение YAML для тела `201` (`enum: [ACCEPTED]`) кодом не гарантируется. В существующих тестах успешного создания проверяется обычный случай `ACCEPTED`; гонка с немедленным переходом кухни там не воспроизводится.

## Ошибки и обнаруженные расхождения

Единая ошибка содержит `timestamp`, `status`, `error`, `code`, `message`, `path`. При `401` добавляется `WWW-Authenticate: Bearer`; клиенту полезно ориентироваться на `code`, а не на текст сообщения. Типовые коды: `VALIDATION_ERROR` → `400`, `AUTHENTICATION_FAILED` → `401`, `ACCESS_DENIED` → `403`, `RESOURCE_NOT_FOUND` → `404`, `PHONE_ALREADY_REGISTERED`, `CART_PLACE_CONFLICT`, `ITEM_UNAVAILABLE`, `CART_QUANTITY_LIMIT_EXCEEDED`, `ORDER_AMOUNT_LIMIT_EXCEEDED` → `409`. Общие схемы — [api/_common.yaml](api/_common.yaml); реализация — `common/error/ErrorResponseFactory.java`, `ApiExceptionHandler.java`, `common/security/SecurityErrorHandler.java`.

| Сценарий | Исходный контракт | Текущий код |
| --- | --- | --- |
| Добавление несуществующего блюда | `404`, блюдо или модификатор не найден | `409 ITEM_UNAVAILABLE` в `CartCatalogService.findPlaceId` |
| Добавление несуществующего модификатора | `404` | `409 ITEM_UNAVAILABLE` в `CartService.add` |
| Добавление модификатора другого блюда | `400` | `409 ITEM_UNAVAILABLE` в `CartService.add` |
| Превышение суммы при `POST /cart/items` или `PATCH /cart/items/{itemId}` | Для POST описаны другие причины `409`; для PATCH `409` не перечислен | `409 ORDER_AMOUNT_LIMIT_EXCEEDED` при проверке `CartService.checkAmount` |
| Статус в теле успешного `POST /orders` | `201` ограничивает `status` значением `ACCEPTED` | Создание сохраняет `ACCEPTED`, но отдельное перечитывание после commit может вернуть уже изменённый кухней статус |
| Имя клиента при оформлении | Описание POST говорит, что `customer_name` берётся из профиля | Используется `customer.name()` из JWT; профиль при оформлении не перечитывается, блокировка клиента читает только его ID |
| `order_type: null` в запросе оформления | Nullable не объявлен | Принимается как `PICKUP`; `{}` также принимается и соответствует контракту |

Первое расхождение заказов связано с последовательностью транзакций и требует согласования поведения или схемы. Имя из JWT совпадает с профилем на момент входа; в MVP редактирования профиля нет, но при внешнем изменении имени токен сохранит прежнее имя до следующего входа. Дополнительный `items[].menu_item_id` — допустимое расширение ответа, а не нарушение запрета дополнительных полей.

## Что проверяют существующие тесты

При повторной проверке тесты читались, но не запускались; наличие сценария в исходниках не является подтверждением прохождения на этом компьютере.

| Источник в `src/test/java/shawarma/` | Проверяемые сценарии |
| --- | --- |
| `integration/SecurityIntegrationTest.java`, `orderRoutesRequireCustomerAndUseRealResponses` | Все четыре HTTP-маршрута заказов: `401` без JWT или с повреждённым JWT, `403` сотрудникам, создание `201`, свои ответы, чужой заказ `404`, пустая корзина `400`, `/latest` без заказов `204` |
| `customer/order/application/OrderCreationIntegrationTest.java` | Сохранение заказа и очистка корзины, обязательное тело, `{}` → `PICKUP`, текущие цены, JSONB-снимки, недоступные позиции, лимит суммы, точные десятичные значения, время через injected clock и границы 16/15/14 минут до закрытия |
| `customer/order/application/OrderCreationRollbackIntegrationTest.java` | Ошибка INSERT позиции через тестовый триггер откатывает весь заказ и сохраняет корзину |
| `customer/order/application/OrderCreationConcurrencyIntegrationTest.java` | Два оформления одной корзины дают `201` и `400 CART_EMPTY`; оформление ждёт незавершённое изменение стоп-листа и затем учитывает его |
| `customer/order/application/OrderQueryIntegrationTest.java` | Состав активных статусов, принадлежность во всех операциях чтения, `/latest` с финальным заказом и без заказов, сортировка по ID при одинаковом `created_at`, чтение нового статуса из БД |
| `customer/order/application/OrderQueryServiceTest.java`, `integration/CustomerOrderRepositoryIntegrationTest.java` | Фильтры и сортировка репозитория, снимки состава, загрузка позиций списка одним запросом |

Расхождения записаны для последующей интеграции, исходные YAML не исправлялись. Основной клиентский поток от корзины до создания и чтения заказа присутствует в `develop`; остаются перечисленные несовпадения и проверка работающего сервера. Внешние `$ref` указывают на соседний `_common.yaml`.
