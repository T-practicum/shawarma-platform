// Generated from docs/api/client_api.yaml; do not edit.
// Backend: 53e03728ae912e89f78f6ee8dd918135b1dc39a4

export interface paths {
    "/auth/register": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Регистрация клиента
         * @description Проверяет уникальность телефона. В `password_hash` сохраняет только Argon2id-хэш пароля.
         *     До хеширования проверяет пароль: корректный Unicode без непарных суррогатов UTF-16, от 8 до 64 символов (кодовых точек).
         *     Нарушение этих ограничений - `400 VALIDATION_ERROR`.
         */
        post: operations["registerCustomer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/auth/login": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Вход клиента
         * @description Находит клиента по телефону и проверяет пароль через Argon2id по `password_hash`.
         *     Отсутствующий или пустой пароль отклоняется с `400 VALIDATION_ERROR` до проверки учётных данных.
         *     Непарные суррогаты UTF-16 в пароле отклоняются с `400 VALIDATION_ERROR` до проверки длины и вычисления Argon2id.
         *     Пароль длиннее 64 символов Unicode (кодовых точек) отклоняется с `401 AUTHENTICATION_FAILED` до вычисления Argon2id, без усечения.
         *     При успехе возвращает Bearer JWT и устанавливает refresh-cookie клиента.
         *     Предыдущая клиентская сессия из cookie запроса отзывается.
         */
        post: operations["loginCustomer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/auth/refresh": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Обновить сессию клиента
         * @description Запрос с того же origin передаёт refresh-cookie, без тела и заголовка Authorization.
         *     При успехе сервер возвращает новый JWT и заменяет cookie. Повторное использование
         *     предыдущего refresh-токена отзывает сессию целиком.
         */
        post: operations["refreshCustomerSession"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/auth/logout": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Завершить сессию клиента
         * @description Запрос с того же origin передаёт refresh-cookie, без тела и заголовка Authorization.
         *     Сервер отзывает сессию из cookie. Выданный access JWT действует до своего `exp`.
         */
        post: operations["logoutCustomerSession"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/auth/me": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /** Получить идентификатор владельца клиентского access JWT */
        get: operations["getCurrentCustomer"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/media/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /** Получить опубликованное фото */
        get: operations["getPublishedPhoto"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/business/places": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Список точек
         * @description Публичный каталог точек питания.
         */
        get: operations["listPlaces"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/business/places/{placeId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /** Карточка точки */
        get: operations["getPlace"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/places/{placeId}/menu": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Меню точки
         * @description Публичное меню из общей БД, без авторизации. Архивные блюда исключены.
         *     Блюда и модификаторы с `is_available = false` видны серыми с пометкой
         *     «Закончилось»; добавить их в корзину нельзя.
         *     Меню менеджера — `GET /business/places/{placeId}/menu` (backend_api.yaml).
         */
        get: operations["getPublicMenu"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/places/{placeId}/reviews": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Отзывы о точке
         * @description Возвращает авторизованному клиенту отзывы о заказах точки, включая оценки без комментария.
         *     Принадлежность к точке определяется по `orders.place_id`.
         *     В ответ входят оценка, комментарий и время сохранения отзыва.
         *     Порядок — `reviews.created_at DESC, reviews.id DESC`.
         */
        get: operations["listCustomerPlaceReviews"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/favorites": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Список избранных точек
         * @description Возвращает актуальные карточки точек из избранного текущего клиента.
         *     Закрытые и временно недоступные точки сохраняются в списке. Последние
         *     добавленные точки идут первыми; при одинаковом времени порядок
         *     определяется по убыванию идентификатора записи избранного.
         */
        get: operations["listFavorites"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/favorites/{placeId}": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        get?: never;
        /**
         * Добавление точки в избранное
         * @description Сохраняет точку для текущего клиента при любом статусе точки.
         *     Повторный запрос возвращает `204` и сохраняет исходную дату добавления.
         *     Тело запроса не требуется.
         */
        put: operations["addFavorite"];
        post?: never;
        /**
         * Удаление точки из избранного
         * @description Удаляет точку из списка текущего клиента и возвращает `204`, даже если записи уже нет.
         */
        delete: operations["removeFavorite"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/cart": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Корзина клиента
         * @description У клиента одна активная корзина для одной точки. Если корзины нет,
         *     возвращает пустую: `cart_id`, `place_id`, `updated_at` — `null`,
         *     `items = []`, `total_amount = 0.00`.
         *     GET не создает запись в БД; она появляется при первом успешном добавлении блюда.
         *     При каждом чтении пересчитывает цены и доступность по правилам схемы `Cart`.
         *     Недоступные позиции сохраняются и возвращаются с пометкой; чтение не меняет `updated_at`.
         */
        get: operations["getCart"];
        put?: never;
        post?: never;
        /**
         * Очистка корзины
         * @description Удаляет корзину клиента и каскадно ее позиции. Возвращает `204`, даже если
         *     корзины нет. Следующий `GET /cart` вернет пустую корзину.
         *     Очистка нужна в том числе перед сменой точки.
         */
        delete: operations["clearCart"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/cart/promo-code/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Предварительный расчёт скидки по промокоду
         * @description Проверяет промокод, точку и актуальный состав корзины на момент запроса.
         *     При `once_per_user` повторное применение после любого заказа с этим кодом
         *     возвращает `PROMO_CODE_NOT_APPLICABLE`, включая случай отмены.
         *     Лимиты оформления проверяются только при создании заказа.
         *     Скидка может покрыть всю сумму корзины, тогда `total_amount` равен `0.00`.
         *     Корзина не меняется, использование не резервируется. При оформлении
         *     передайте код снова в `POST /orders`, чтобы сервер повторил проверки.
         */
        post: operations["previewPromoCode"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/cart/items": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Добавление блюда в корзину
         * @description Проверяет данные в БД: блюдо должно существовать, быть доступным и неархивным;
         *     модификаторы — существовать, принадлежать блюду и быть доступными.
         *     Повтор `modifier_id` возвращает `400`. Отсутствующий список и `[]` означают
         *     пустой набор модификаторов; порядок идентификаторов не важен.
         *
         *     Если корзины нет, создает ее для точки блюда. Корзина другой точки —
         *     `409` без автоматической очистки.
         *     Совпадение `menu_item_id` и набора `modifier_id` увеличивает количество
         *     на `quantity`, сохраняя `item_id` (`200`). Имена и цены не участвуют
         *     в сравнении; сохраненные `null` и `[]` в `selected_modifiers` равнозначны.
         *     Иначе создает отдельную позицию (`201`).
         *
         *     Для каждого выбранного модификатора сохраняет в `selected_modifiers` его
         *     `modifier_id`, `type`, `name`, `price` из БД — для отображения, если модификатор удалят.
         *
         *     Создание корзины, поиск совпадения и добавление атомарны для клиента,
         *     включая одновременные запросы. Количество после объединения больше
         *     `2147483647` — `409`. При ошибке корзина не меняется, пустая запись
         *     не создается. При успехе обновляется `carts.updated_at`.
         */
        post: operations["addCartItem"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/cart/items/{itemId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        /**
         * Удаление позиции из корзины
         * @description Удаляет позицию своей корзины. Если она последняя, удаляет и запись `carts`,
         *     возвращая пустую корзину. Иначе обновляет `carts.updated_at` и возвращает оставшуюся.
         */
        delete: operations["deleteCartItem"];
        options?: never;
        head?: never;
        /**
         * Изменение количества
         * @description Задает количество позиции в своей корзине, минимум 1, и обновляет `carts.updated_at`.
         *     Для удаления позиции используйте DELETE.
         */
        patch: operations["updateCartItem"];
        trace?: never;
    };
    "/orders": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Оформление заказа из корзины
         * @description Создает заказ в `ACCEPTED` и неизменяемые снимки позиций `order_items`.
         *     При ненулевой сумме клиент платит на кассе при получении (`CASH`).
         *     Оформление не подтверждает оплату и не создает запись в `payments`.
         *     Этап `CREATED` и платежи через API отложены.
         *
         *     `user_id` и `customer_name` берет из профиля клиента, `place_id` и состав —
         *     из корзины. Сервер рассчитывает `total_amount` по ценам на момент оформления.
         *     При наличии `promo_code` сервер проверяет его заново и сохраняет итог со скидкой.
         *     Фиксированная скидка ограничена суммой заказа. Если скидка покрывает всю сумму,
         *     `total_amount` равен `0.00`, заказ выдаётся без оплаты.
         *     Успешное создание заказа расходует одно использование. Отмена его не возвращает.
         *
         *     Перед созданием повторно читает БД и проверяет:
         *     1. Корзина не пуста. Точка в `OPEN`; прием заказов уже начался,
         *        до закрытия осталось не менее 15 минут.
         *     2. Блюда существуют, принадлежат точке корзины, доступны и неархивны.
         *     3. Модификаторы существуют, принадлежат выбранным блюдам и доступны.
         *        Названия и цены в JSONB корзины не заменяют проверку существования.
         *     4. `subtotal` каждой позиции и `subtotal_amount` заказа до скидки не превышают
         *        `99999999.99` (`NUMERIC(10,2)`). Расчет — в точной десятичной арифметике
         *        до записи в БД, без округления или обрезания превышений до лимита.
         *     5. К корзине прибавляются активные заказы (ACCEPTED, COOKING, READY) по всем
         *        точкам, созданные менее 24 часов назад. Ровно через 24 часа заказ перестаёт
         *        учитываться во всех трёх лимитах и сохраняет свой статус. Вместе с новым
         *        заказом допускается до 30 единиц товара. До первого COMPLETED разрешён
         *        один заказ до 4 000 ₽, затем два на общую сумму до 35 000 ₽. Суммы до скидок.
         *     6. Интервал после создания последнего заказа, даже отменённого, не меньше 60 секунд.
         *        Две неявки с интервалом меньше 30 суток запрещают оформление на 72 часа
         *        со второй неявки. В одной точке за один день готовности по Уфе учитывается
         *        только первая отмена CLIENT_NO_SHOW. Отмены до начала учёта не влияют на лимит.
         *        Повтор успешной команды с тем же ключом
         *        возвращает прежний заказ без повторной проверки лимитов.
         *
         *     Проверки, списание использования промокода, фиксация цен и состава, создание `orders`/`order_items`
         *     и удаление корзины с позициями выполняются в одной транзакции.
         *     Изменения доступности до оформления учитываются без гонки между проверкой и записью.
         *     Пустая корзина — `400`; неподходящий статус точки или время, недоступный состав
         *     или превышение суммы — `409`. При ошибке заказ и снимки не создаются, корзина сохраняется.
         *     При успехе `GET /cart` вернет пустую корзину, а К2 прочитает заказ из очереди в БД.
         *     Отдельного вызова для передачи на кухню нет.
         *
         *     Если ответ потерян, клиент восстанавливает экран через `GET /orders/latest`
         *     и `GET /orders/active`, затем читает найденный заказ по `order_id`.
         *     С `Idempotency-Key` повтор той же нормализованной команды для этого клиента
         *     возвращает тот же заказ с актуальным статусом. Без ключа эту гарантию операция не предоставляет.
         */
        post: operations["createOrder"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/orders/active": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Активные заказы клиента
         * @description Возвращает все заказы авторизованного клиента в `ACCEPTED`, `COOKING`, `READY`.
         *     `user_id` берётся только из JWT, чужие заказы не включаются.
         *     Порядок — `created_at DESC, id DESC`; при одинаковом времени создания
         *     больший `order_id` идёт первым. Если активных заказов нет — `200` и `[]`.
         *     У клиента может быть несколько активных заказов, в том числе из разных точек;
         *     ограничение одной точки относится к корзине, а не ко всем заказам клиента.
         *     Восстанавливает экран отслеживания без сохранённых `order_id`.
         *     Для заказа, который уже стал финальным, используйте `/orders/latest`
         *     или чтение по известному `order_id`. Операция только читает общую БД.
         */
        get: operations["getActiveOrders"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/orders/latest": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Последний созданный заказ клиента
         * @description Возвращает один последний по созданию заказ авторизованного клиента
         *     независимо от текущего статуса, включая `COMPLETED` и `CANCELLED`.
         *     `user_id` берётся только из JWT. Выбор — `created_at DESC, id DESC`, первая запись.
         *     Переход статуса не меняет порядок. Если заказов ещё нет — `204` без тела.
         *
         *     Позволяет найти заказ после потери ответа на оформление, даже если кухня
         *     уже отменила или завершила его и `/orders/active` вернул пустой список.
         *     Последующее отслеживание — через `GET /orders/{orderId}`.
         *     Пока транзакция оформления не завершена, виден предыдущий заказ либо `204`;
         *     это не доказывает отказ оформления. При неопределённом результате клиент
         *     повторяет чтение, а не автоматически отправляет новую корзину на оформление.
         *     При нескольких оформлениях с одного аккаунта возвращается последнее из них;
         *     эндпоинт не сопоставляет заказ конкретной попытке POST и не заменяет идемпотентность.
         *     Операция только читает общую БД; полной истории заказов в MVP нет.
         */
        get: operations["getLatestOrder"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/orders/completed": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Завершённые заказы текущего клиента
         * @description Возвращает свои заказы в статусе COMPLETED, с отзывами и без них.
         *     Порядок — `created_at DESC, id DESC`. Если заказов нет, `items` пуст.
         */
        get: operations["getCompletedOrders"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/orders/{orderId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Заказ и его статус
         * @description Читает состояние, снимок состава и сохранённый отзыв своего заказа из общей БД. Статусы и временные метки
         *     изменяет только К2, без обратного вызова в К1.
         *     При `READY` клиент показывает «Заберите заказ»; при `CANCELLED` получает
         *     причину и время отмены. Автоматического возврата нет: оплата — на кассе,
         *     онлайн-платежи в MVP не проводятся.
         */
        get: operations["getOrder"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/orders/{orderId}/review": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Оценить завершённый заказ
         * @description Только владелец заказа может сохранить один неизменяемый отзыв для статуса COMPLETED.
         *     Повтор с той же оценкой и комментарием возвращает уже сохранённый отзыв.
         *     Отсутствующий, пустой или пробельный комментарий считается null.
         */
        post: operations["submitOrderReview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        RegisterRequest: {
            /** @example Иван */
            name: string;
            /**
             * @description Уникальный номер в формате `+7` и 10 цифр.
             * @example +79991234567
             */
            phone: string;
            /**
             * Format: password
             * @description От 8 до 64 символов Unicode (кодовых точек) после декодирования JSON.
             *     Пароль используется без обрезания пробелов, Unicode-нормализации и усечения.
             *     Непарные суррогаты UTF-16 отклоняются до хеширования с 400 VALIDATION_ERROR.
             *     Нарушение ограничений длины - 400 VALIDATION_ERROR.
             * @example StrongPass123
             */
            password: string;
        };
        RegisterResponse: {
            /**
             * Format: int64
             * @example 7
             */
            user_id: number;
            /** @example Иван */
            name: string;
            /** @example +79991234567 */
            phone: string;
            /**
             * Format: date-time
             * @example 2026-10-21T12:00:00Z
             */
            created_at: string;
        };
        LoginRequest: {
            /** @example +79991234567 */
            phone: string;
            /**
             * Format: password
             * @description Не более 64 символов Unicode (кодовых точек) после декодирования JSON.
             *     Пароль используется без обрезания пробелов, Unicode-нормализации и усечения.
             *     Отсутствующий пароль или пустая строка - 400 VALIDATION_ERROR.
             *     Непарные суррогаты UTF-16 - 400 VALIDATION_ERROR до проверки длины и вычисления Argon2id.
             *     Превышение лимита - 401 AUTHENTICATION_FAILED до вычисления Argon2id.
             * @example StrongPass123
             */
            password: string;
        };
        TokenResponse: {
            /** @example <jwt> */
            access_token: string;
            /**
             * @example Bearer
             * @enum {string}
             */
            token_type: "Bearer";
            /**
             * @description Срок жизни токена в секундах.
             * @example 900
             */
            expires_in: number;
        };
        /** @description Профиль клиента без `password_hash`. */
        UserDTO: {
            /**
             * Format: int64
             * @example 7
             */
            user_id: number;
            /**
             * @description Имя для повара при выдаче заказа.
             * @example Иван
             */
            name: string;
            /**
             * @description Номер телефона клиента (уникальный логин).
             * @example +79991234567
             */
            phone: string;
            /**
             * Format: email
             * @description Электронная почта для чеков.
             * @example ivan@example.com
             */
            email?: string | null;
            /**
             * Format: date-time
             * @example 2026-10-21T12:00:00Z
             */
            created_at: string;
        };
        Place: {
            coordinates: components["schemas"]["PlaceCoordinates"];
            photo: components["schemas"]["Photo"];
            /**
             * Format: int64
             * @example 1
             */
            id: number;
            /** @example Шаурма у Вуза */
            name: string;
            /** @example ул. Заки Валиди, 32 */
            address: string;
            status: components["schemas"]["PlaceStatus"];
            /**
             * Format: date-time
             * @example null
             */
            paused_until?: string | null;
            /**
             * @description Местное время открытия в Asia/Yekaterinburg (Уфа, UTC+05:00).
             * @example 10:00
             */
            opening_time: string;
            /**
             * @description Местное время закрытия в Asia/Yekaterinburg; в MVP позже opening_time в тот же день.
             * @example 22:00
             */
            closing_time: string;
        };
        /** @description Блюдо в публичном меню. */
        PublicMenuItem: {
            photo: components["schemas"]["Photo"];
            /**
             * Format: int64
             * @example 12
             */
            id: number;
            /** @example Шаурма Классическая */
            name: string;
            /** @example Куриное филе, капуста, огурцы, томаты, чесночный соус */
            description?: string | null;
            /**
             * Format: double
             * @example 270
             */
            base_price: number;
            category: components["schemas"]["MenuCategory"];
            /** @description `false` — блюдо в стоп-листе, показано серым, заказ недоступен. */
            is_available: boolean;
            modifiers?: components["schemas"]["PublicModifier"][];
        };
        PublicModifier: {
            /**
             * Format: int64
             * @example 102
             */
            id: number;
            /** @example Халапеньо */
            name: string;
            /**
             * Format: double
             * @example 30
             */
            price: number;
            type: components["schemas"]["ModifierType"];
            is_available: boolean;
        } & ({
            /** @enum {string} */
            type?: "ADDON";
        } | {
            /** @enum {string} */
            type?: "EXCLUSION";
            /** @enum {number} */
            price?: 0;
        });
        /**
         * @description Пустая корзина без записи в `carts` либо сохраненная непустая корзина одной точки.
         *     Все операции, возвращающие `Cart`, читают текущие имена, цены и доступность
         *     из `menu_items` и `modifiers`; сохранённые в JSONB цены не фиксируют стоимость.
         *     Для доступной позиции `subtotal = quantity * (base_price + сумма цен модификаторов)`.
         *     `total_amount` — сумма `subtotal`, если доступны все позиции; для пустой корзины — 0.00.
         *     Расчёт выполняется в точной десятичной арифметике.
         *
         *     Блюдо в стоп-листе/архиве либо позиция с недоступным, удалённым или чужим
         *     модификатором остаётся в `items` с `is_available = false` и `subtotal = null`.
         *     При наличии такой позиции `total_amount = null`: частичная сумма не выдаётся за итог.
         *     Выбранные модификаторы возвращаются с собственным `is_available`; для удалённого
         *     `type`, `name`, `price` берутся из JSONB только для отображения, `is_available = false`.
         *     Доступность состава не учитывает расписание и паузу точки: они проверяются при оформлении.
         *     Чтение не меняет состав, JSONB и `updated_at`; позиции не удаляются автоматически.
         *     Клиент может удалить недоступную позицию и добавить блюдо заново с другими опциями.
         *     При оформлении сервер снова проверяет состав и цены; недоступный состав —
         *     `409` с `code = ITEM_UNAVAILABLE`. Сумма корзины до оформления предварительная.
         * @example {
         *       "cart_id": null,
         *       "place_id": null,
         *       "items": [],
         *       "total_amount": 0,
         *       "updated_at": null
         *     }
         */
        Cart: {
            /**
             * Format: int64
             * @description ID корзины; `null`, если она пуста.
             * @example 3
             */
            cart_id: number | null;
            /**
             * Format: int64
             * @description null для пустой корзины.
             * @example 1
             */
            place_id: number | null;
            items: components["schemas"]["CartItem"][];
            /**
             * Format: double
             * @description Сумма позиций, когда весь состав доступен; 0.00 для пустой корзины. Если хотя бы одна позиция недоступна — null.
             * @example 300
             */
            total_amount: number | null;
            /**
             * Format: date-time
             * @description Время изменения корзины; `null`, если она пуста.
             * @example 2026-10-21T12:05:00Z
             */
            updated_at: string | null;
        } & ({
            /** @enum {integer|null} */
            cart_id?: null;
            /** @enum {integer|null} */
            place_id?: null;
            /** @enum {string|null} */
            updated_at?: null;
            items?: unknown[];
            /** @enum {number} */
            total_amount?: 0;
        } | {
            /** Format: int64 */
            cart_id?: number;
            /** Format: int64 */
            place_id?: number;
            /** Format: date-time */
            updated_at?: string;
            items?: unknown[];
        });
        CartItem: {
            /**
             * Format: int64
             * @example 21
             */
            item_id: number;
            /**
             * Format: int64
             * @example 12
             */
            menu_item_id: number;
            /** @example Шаурма Классическая */
            dish_name: string;
            /**
             * Format: int32
             * @example 1
             */
            quantity: number;
            selected_modifiers: components["schemas"]["SelectedModifier"][] | null;
            /** @description Блюдо доступно, не архивировано и все выбранные модификаторы существуют, принадлежат ему и доступны. */
            is_available: boolean;
            /**
             * Format: double
             * @description Сумма по текущим ценам; null при is_available = false.
             * @example 300
             */
            subtotal: number | null;
        } & ({
            /** @enum {boolean} */
            is_available?: true;
            subtotal?: number;
        } | {
            /** @enum {boolean} */
            is_available?: false;
            /** @enum {number|null} */
            subtotal?: null;
        });
        /** @description Актуальные данные модификатора; для удалённого — сохранённые в JSONB данные с is_available = false. */
        SelectedModifier: {
            /**
             * Format: int64
             * @example 102
             */
            modifier_id: number;
            /** @description Модификатор существует, принадлежит блюду позиции и доступен. Для удалённого — false. */
            is_available: boolean;
            type: components["schemas"]["ModifierType"];
            /** @example Халапеньо */
            name: string;
            /**
             * Format: double
             * @example 30
             */
            price: number;
        } & ({
            /** @enum {string} */
            type?: "ADDON";
        } | {
            /** @enum {string} */
            type?: "EXCLUSION";
            /** @enum {number} */
            price?: 0;
        });
        AddCartItemRequest: {
            /**
             * Format: int64
             * @example 12
             */
            menu_item_id: number;
            /**
             * Format: int32
             * @example 1
             */
            quantity: number;
            /** @description Уникальные `modifier_id` блюда. Порядок не важен; отсутствие поля равно `[]`. */
            selected_modifiers?: components["schemas"]["ModifierRef"][];
        };
        ModifierRef: {
            /**
             * Format: int64
             * @example 102
             */
            modifier_id: number;
        };
        UpdateCartItemRequest: {
            /**
             * Format: int32
             * @example 2
             */
            quantity: number;
        };
        CreateOrderRequest: {
            order_type?: components["schemas"]["OrderType"];
            promo_code?: components["schemas"]["PromoCode"];
        };
        OrderReviewRequest: {
            /** @description Целое JSON-число от 1 до 5. Строки и числа с дробной частью отклоняются. */
            rating: number;
            /** @description Необязательный текст до 500 кодовых точек Unicode. Пробельный текст сохраняется как null. */
            comment?: string | null;
        };
        OrderReview: {
            rating: number;
            comment: string | null;
            /** Format: date-time */
            created_at: string;
        };
        CustomerPlaceReviews: {
            items: components["schemas"]["OrderReview"][];
            /** @description Курсор следующей страницы, если остались отзывы. */
            next_cursor: string | null;
        };
        /** @description Отзыв клиента или null, если отзыва нет. */
        NullableOrderReview: components["schemas"]["OrderReview"] | (never | null);
        CompletedOrders: {
            items: components["schemas"]["CompletedOrder"][];
            next_cursor: string | null;
        };
        CompletedOrder: {
            /** Format: int64 */
            order_id: number;
            /** Format: int64 */
            place_id: number;
            /** Format: double */
            total_amount: number;
            /** Format: date-time */
            created_at: string;
            /** Format: date-time */
            completed_at: string | null;
            review: components["schemas"]["NullableOrderReview"];
        };
        /**
         * @description Заказ из общей БД. При `CANCELLED` причина и время отмены обязательны
         *     и не равны `null`; в остальных статусах `null` допустим.
         *     К2 сохраняет их вместе со статусом, К1 только читает.
         */
        Order: {
            /**
             * Format: int64
             * @example 105
             */
            order_id: number;
            /**
             * Format: int64
             * @example 1
             */
            place_id: number;
            status: components["schemas"]["OrderStatus"];
            order_type: components["schemas"]["OrderType"];
            /** @example Иван */
            customer_name: string;
            /**
             * Format: double
             * @description Итог с учётом скидки. Ноль означает выдачу без оплаты.
             * @example 300
             */
            total_amount: number;
            /** @description Сохранённая сумма заказа до скидки. */
            subtotal_amount: number;
            /** @description Сохранённая скидка по промокоду. Для заказов без промокода равна 0. */
            discount_amount: number;
            /** @description Причина отмены; при `CANCELLED` обязательна, `null` запрещен. */
            cancellation_reason?: components["schemas"]["CancellationReason"] | (null);
            /** @example Закончился фирменный соус */
            cancellation_comment?: string | null;
            /**
             * Format: date-time
             * @example 2026-10-21T12:08:00Z
             */
            created_at: string;
            /**
             * Format: date-time
             * @example 2026-10-21T12:15:00Z
             */
            cooking_started_at?: string | null;
            /**
             * Format: date-time
             * @example null
             */
            ready_at?: string | null;
            /**
             * Format: date-time
             * @example null
             */
            completed_at?: string | null;
            /**
             * Format: date-time
             * @description Время отмены; при `CANCELLED` обязательно, `null` запрещен.
             * @example null
             */
            cancelled_at?: string | null;
            review: components["schemas"]["NullableOrderReview"];
            items: components["schemas"]["OrderItemSnapshot"][];
        } & ({
            /** @enum {string} */
            status?: "CREATED" | "ACCEPTED" | "COOKING" | "READY" | "COMPLETED";
        } | {
            /** @enum {string} */
            status?: "CANCELLED";
            /** Format: date-time */
            cancelled_at: string;
            cancellation_reason: components["schemas"]["CancellationReason"];
        });
        OrderItemSnapshot: {
            /** @example Шаурма Классическая */
            dish_name: string;
            /**
             * Format: double
             * @example 270
             */
            base_price: number;
            /**
             * Format: int32
             * @example 1
             */
            quantity: number;
            /**
             * Format: double
             * @example 300
             */
            subtotal: number;
            modifiers_snapshot?: components["schemas"]["OrderModifier"][] | null;
        };
        OrderModifier: {
            type: components["schemas"]["ModifierType"];
            /** @example Халапеньо */
            name: string;
            /**
             * Format: double
             * @example 30
             */
            price: number;
        } & ({
            /** @enum {string} */
            type?: "ADDON";
        } | {
            /** @enum {string} */
            type?: "EXCLUSION";
            /** @enum {number} */
            price?: 0;
        });
        /**
         * @description Стабильный код причины ошибки для обоих контуров. Клиент и тесты используют
         *     `code`, а не текст `message`. Коды не меняют HTTP-статусы и правила операций.
         *
         *     | Код | HTTP | Когда возвращается |
         *     |---|---|---|
         *     | VALIDATION_ERROR | 400 | Некорректные параметры или тело: неизвестные значения, пропущенные обязательные поля, дубли идентификаторов, недопустимая цена или количество, непарные суррогаты UTF-16 в пароле. |
         *     | AUTHENTICATION_FAILED | 401 | Нет действительного JWT или refresh-сессии; неверные учётные данные или пароль длиннее 64 символов Unicode (кодовых точек) при входе; отсутствующая или отключённая учётная запись при входе, чтении профиля сотрудника или управлении персоналом. |
         *     | ACCESS_DENIED | 403 | Недостаточно прав или обращение сотрудника к чужой точке. |
         *     | RESOURCE_NOT_FOUND | 404 | Ресурс не найден; также чужой заказ или позиция корзины при клиентском чтении/изменении. |
         *     | PHONE_ALREADY_REGISTERED | 409 | Телефон уже занят при регистрации. |
         *     | EMPLOYEE_USERNAME_ALREADY_REGISTERED | 409 | Логин уже занят в employees, включая отключённые записи и сотрудников других точек. |
         *     | EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED | 409 | Менеджер пытается отключить себя или понизить собственную роль до COOK. |
         *     | CART_EMPTY | 400 | Оформление пустой корзины. |
         *     | CART_PLACE_CONFLICT | 409 | Добавление блюда другой точки в непустую корзину. |
         *     | ITEM_UNAVAILABLE | 409 | Добавление отсутствующего, архивного или недоступного блюда либо отсутствующего, недоступного или относящегося к другому блюду модификатора; при оформлении — отсутствующий, недоступный или не принадлежащий точке/блюду состав. |
         *     | CART_QUANTITY_LIMIT_EXCEEDED | 409 | Количество после объединения позиций корзины больше 2147483647. |
         *     | PLACE_NOT_ACCEPTING_ORDERS | 409 | Оформление заказа при неподходящем статусе точки или вне интервала приёма. |
         *     | ORDER_AMOUNT_LIMIT_EXCEEDED | 409 | Сумма корзины после добавления или изменения количества либо сумма позиции или заказа до скидки при оформлении превышает 99999999.99. |
         *     | ORDER_TEMPORARILY_RESTRICTED | 409 | Из-за повторной неявки приостановлено оформление новых заказов. В сообщении указано время окончания ограничения по Уфе. |
         *     | ACTIVE_ORDER_LIMIT_EXCEEDED | 409 | Достигнут лимит активных заказов, созданных за последние 24 часа по всем точкам. |
         *     | ORDER_COOLDOWN_ACTIVE | 409 | С момента оформления предыдущего заказа прошло меньше 60 секунд. |
         *     | ORDER_QUANTITY_LIMIT_EXCEEDED | 409 | В корзине и активных заказах за последние 24 часа суммарно больше 30 единиц товара. |
         *     | ORDER_VALUE_LIMIT_EXCEEDED | 409 | Общая стоимость корзины и активных заказов за последние 24 часа до скидок превышает лимит клиента. |
         *     | EXTERNAL_IDENTITY_NOT_LINKED | 404 | Внешняя идентичность не привязана. |
         *     | EXTERNAL_IDENTITY_CONFLICT | 409 | Внешняя идентичность уже занята. |
         *     | ORDER_EVENT_CURSOR_AHEAD | 409 | Курсор потребителя опережает текущий журнал событий. |
         *     | ORDER_EVENT_CURSOR_STALE | 409 | Событие на позиции курсора отсутствует или изменилось. |
         *     | ORDER_IDEMPOTENCY_CONFLICT | 409 | Ключ оформления уже использован для другой команды. |
         *     | ORDER_STATUS_TRANSITION_NOT_ALLOWED | 409 | Пропуск этапа, обратный переход, повтор статуса или переход из финального статуса заказа. |
         *     | ORDER_NOT_REVIEWABLE | 409 | Клиент пытается оценить заказ в статусе, отличном от COMPLETED. |
         *     | ORDER_ALREADY_REVIEWED | 409 | На заказ уже сохранён отзыв с другой оценкой или комментарием. |
         *     | PROMO_CODE_ALREADY_EXISTS | 409 | Нормализованный промокод уже выпущен. |
         *     | PROMO_CODE_NOT_APPLICABLE | 409 | Код отсутствует, отключён, вне срока действия, исчерпан или не подходит клиенту, точке либо сумме. |
         *     | CANCELLATION_NOT_ALLOWED | 409 | При допустимом переходе к CANCELLED известная причина не подходит текущему статусу или сроку. |
         *     | PLACE_PAUSE_NOT_ALLOWED | 409 | Пауза точки из статуса, отличного от OPEN, или вне интервала приёма. |
         *     | PLACE_COORDINATES_CONFLICT | 409 | При записи или сбросе текущие координаты отличаются от ожидаемых и от запрошенных. |
         *     | PHOTO_TOO_LARGE | 413 | Файл фотографии или размер изображения превышает установленный лимит. |
         *     | PHOTO_UNSUPPORTED_FORMAT | 415 | Файл не является изображением JPEG или PNG. |
         *     | PHOTO_STORAGE_UNAVAILABLE | 503 | Хранилище фотографий недоступно. |
         *     | PHOTO_UPLOAD_EXPIRED | 409 | Время загрузки фотографии истекло. |
         *     | REQUEST_ERROR | 4xx | Техническая ошибка запроса без подходящего бизнес-кода: например, неподдерживаемый метод (405), формат ответа (406) или тела запроса (415). Исходный HTTP-статус сохраняется. |
         *     | INTERNAL_ERROR | 5xx | Внутренняя ошибка сервера. |
         *
         *     Для 400 используется VALIDATION_ERROR, кроме явно указанного CART_EMPTY.
         *     Для бизнес-ошибок 409 выбирается код соответствующего условия. Если одновременно нарушено
         *     несколько независимых условий, допускается любой из применимых кодов.
         * @enum {string}
         */
        ErrorCode: "VALIDATION_ERROR" | "AUTHENTICATION_FAILED" | "ACCESS_DENIED" | "RESOURCE_NOT_FOUND" | "EXTERNAL_IDENTITY_NOT_LINKED" | "EXTERNAL_IDENTITY_CONFLICT" | "ORDER_IDEMPOTENCY_CONFLICT" | "ORDER_EVENT_CURSOR_AHEAD" | "ORDER_EVENT_CURSOR_STALE" | "PHONE_ALREADY_REGISTERED" | "EMPLOYEE_USERNAME_ALREADY_REGISTERED" | "EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED" | "CART_EMPTY" | "CART_PLACE_CONFLICT" | "ITEM_UNAVAILABLE" | "CART_QUANTITY_LIMIT_EXCEEDED" | "PLACE_NOT_ACCEPTING_ORDERS" | "ORDER_AMOUNT_LIMIT_EXCEEDED" | "ORDER_TEMPORARILY_RESTRICTED" | "ACTIVE_ORDER_LIMIT_EXCEEDED" | "ORDER_COOLDOWN_ACTIVE" | "ORDER_QUANTITY_LIMIT_EXCEEDED" | "ORDER_VALUE_LIMIT_EXCEEDED" | "ORDER_STATUS_TRANSITION_NOT_ALLOWED" | "ORDER_NOT_REVIEWABLE" | "ORDER_ALREADY_REVIEWED" | "PROMO_CODE_ALREADY_EXISTS" | "PROMO_CODE_NOT_APPLICABLE" | "CANCELLATION_NOT_ALLOWED" | "PLACE_PAUSE_NOT_ALLOWED" | "PLACE_COORDINATES_CONFLICT" | "PHOTO_TOO_LARGE" | "PHOTO_UNSUPPORTED_FORMAT" | "PHOTO_STORAGE_UNAVAILABLE" | "PHOTO_UPLOAD_EXPIRED" | "REQUEST_ERROR" | "INTERNAL_ERROR";
        /**
         * @description Унифицированное тело ответа при ошибках 4xx/5xx. `code` — стабильная причина
         *     из ErrorCode; `status` — HTTP-статус, `error` — его название.
         *     `message` предназначен для человека и может меняться без изменения `code`.
         *     Ошибки возвращаются как application/json, в том числе при неподдерживаемом Accept.
         * @example {
         *       "timestamp": "2026-10-19T14:32:00Z",
         *       "status": 409,
         *       "error": "Conflict",
         *       "code": "ORDER_STATUS_TRANSITION_NOT_ALLOWED",
         *       "message": "Невозможно перевести заказ из статуса COMPLETED в COOKING",
         *       "path": "/api/v1/kitchen/orders/105/status"
         *     }
         */
        ErrorResponse: {
            /**
             * Format: date-time
             * @example 2026-10-19T14:32:00Z
             */
            timestamp: string;
            /** @example 409 */
            status: number;
            /** @example Conflict */
            error: string;
            code: components["schemas"]["ErrorCode"];
            /** @example Невозможно перевести заказ из статуса COMPLETED в COOKING */
            message: string;
            /** @example /api/v1/kitchen/orders/105/status */
            path: string;
        };
        /** @description Пара координат WGS 84 в десятичных градусах с точностью до шести знаков. Null означает, что координаты не заданы. */
        PlaceCoordinates: {
            latitude: number;
            longitude: number;
        } | null;
        Photo: {
            /**
             * Format: uri-reference
             * @description Относительный адрес фото на текущем домене.
             * @example /api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98
             */
            url: string;
            width: number;
            height: number;
        } | null;
        /**
         * @description Статус работы точки питания. OPEN — интервал приёма заказов; PAUSED — ручная
         *     пауза внутри этого интервала; CLOSING_SOON — точка ещё работает, до закрытия меньше 15 минут;
         *     CLOSED — вне рабочего времени. Ровно за 15 минут приём ещё разрешён.
         *     Расписание — по времени Уфы, Asia/Yekaterinburg (UTC+05:00), независимо от настроек
         *     сервера. В MVP opening_time < closing_time; ночной и круглосуточный график не поддерживаются.
         *     Снятие паузы возвращает статус по расписанию. Пауза автоматически заканчивается
         *     при наступлении paused_until или завершении интервала приёма, что наступит раньше.
         * @enum {string}
         */
        PlaceStatus: "OPEN" | "PAUSED" | "CLOSING_SOON" | "CLOSED";
        /**
         * @description Категория блюда.
         * @enum {string}
         */
        MenuCategory: "SHAWARMA" | "DRINKS" | "SNACKS";
        /**
         * @description Тип модификатора:
         *     - ADDON — платная добавка (цена >= 0);
         *     - EXCLUSION — исключение ингредиента (цена всегда 0).
         * @enum {string}
         */
        ModifierType: "ADDON" | "EXCLUSION";
        /**
         * @description От 3 до 32 латинских букв, цифр, дефисов или подчёркиваний. Регистр и пробелы по краям не учитываются.
         * @example SHAWARMA10
         */
        PromoCode: string;
        /**
         * @description Тип заказа. В MVP поддерживается строго самовывоз (PICKUP) со значением по умолчанию.
         * @enum {string}
         */
        OrderType: "PICKUP";
        /**
         * @description Причина ручной отмены сотрудником COOK или MANAGER своей точки.
         *     OUT_OF_STOCK, KITCHEN_OVERLOADED, TECHNICAL_FAILURE — из ACCEPTED, COOKING, READY.
         *     CLIENT_CANCELLED — просьба клиента, зафиксированная сотрудником только из ACCEPTED.
         *     CLIENT_NO_SHOW — только из READY при заполненном ready_at и не ранее чем через
         *     30 минут после него по времени сервера. Автоматической отмены и клиентского
         *     эндпоинта отмены в MVP нет. Условия проверяет сервер по текущему заказу.
         * @enum {string}
         */
        CancellationReason: "OUT_OF_STOCK" | "KITCHEN_OVERLOADED" | "TECHNICAL_FAILURE" | "CLIENT_CANCELLED" | "CLIENT_NO_SHOW";
        /**
         * @description Статус заказа.
         *     - CREATED — сформирован клиентом, ожидает оплаты (в MVP не используется, резерв под интеграцию шлюза);
         *     - ACCEPTED — начальный статус в текущем MVP: заказ создан в общей БД и виден в очереди кухни, оплата на кассе при получении;
         *     - COOKING — готовится поваром;
         *     - READY — готов к выдаче;
         *     - COMPLETED — выдан клиенту (финальный успешный);
         *     - CANCELLED — отменён (финальный неуспешный).
         * @enum {string}
         */
        OrderStatus: "CREATED" | "ACCEPTED" | "COOKING" | "READY" | "COMPLETED" | "CANCELLED";
    };
    responses: {
        /** @description Требуется роль клиента (ACCESS_DENIED). */
        CartForbidden: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Клиент не аутентифицирован (AUTHENTICATION_FAILED). */
        FavoriteUnauthorized: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Недостаточно прав (ACCESS_DENIED). */
        FavoriteForbidden: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Некорректный идентификатор точки питания (VALIDATION_ERROR). */
        FavoriteInvalidPlaceId: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Refresh-сессия недействительна или отсутствует. Cookie очищается. Код AUTHENTICATION_FAILED. */
        RefreshUnauthorized: {
            headers: {
                "Set-Cookie": components["headers"]["RefreshCookie"];
                "Cache-Control": components["headers"]["AuthCacheControl"];
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Заголовок X-Auth-Request отсутствует или имеет неверное значение. Код ACCESS_DENIED. */
        AuthRequestForbidden: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/json": components["schemas"]["ErrorResponse"];
            };
        };
        /** @description Сессия завершена или уже отсутствует. Cookie очищается. */
        SessionLoggedOut: {
            headers: {
                "Set-Cookie": components["headers"]["RefreshCookie"];
                "Cache-Control": components["headers"]["AuthCacheControl"];
                [name: string]: unknown;
            };
            content?: never;
        };
    };
    parameters: {
        /** @description Идентификатор точки питания. */
        PlaceId: number;
        /** @description Номер заказа. */
        OrderId: number;
        /** @description Идентификатор позиции корзины. */
        CartItemId: number;
        /** @description Заголовок защиты браузерных запросов обновления и выхода от CSRF. */
        AuthRequestHeader: "1";
    };
    requestBodies: never;
    headers: {
        /** @description Установка или очистка HttpOnly cookie текущего контура. */
        RefreshCookie: string;
        /** @description Запрещает кэшировать ответ аутентификации. */
        AuthCacheControl: "no-store";
    };
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    registerCustomer: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RegisterRequest"];
            };
        };
        responses: {
            /** @description Клиент зарегистрирован. */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RegisterResponse"];
                };
            };
            /** @description Некорректные данные запроса, в том числе пароль с непарными суррогатами UTF-16, короче 8 или длиннее 64 символов Unicode. Код - VALIDATION_ERROR. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Номер телефона уже зарегистрирован. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    loginCustomer: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LoginRequest"];
            };
        };
        responses: {
            /** @description Вход выполнен. */
            200: {
                headers: {
                    "Set-Cookie": components["headers"]["RefreshCookie"];
                    "Cache-Control": components["headers"]["AuthCacheControl"];
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TokenResponse"];
                };
            };
            /** @description Пустое или некорректное тело запроса, включая пустой пароль или непарные суррогаты UTF-16 в пароле. Код - VALIDATION_ERROR. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Неверный номер телефона или пароль, включая превышение 64 символов Unicode. Код - AUTHENTICATION_FAILED. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    refreshCustomerSession: {
        parameters: {
            query?: never;
            header: {
                /** @description Заголовок защиты браузерных запросов обновления и выхода от CSRF. */
                "X-Auth-Request": components["parameters"]["AuthRequestHeader"];
            };
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Новый access JWT и новая refresh-cookie. */
            200: {
                headers: {
                    "Set-Cookie": components["headers"]["RefreshCookie"];
                    "Cache-Control": components["headers"]["AuthCacheControl"];
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["TokenResponse"];
                };
            };
            401: components["responses"]["RefreshUnauthorized"];
            403: components["responses"]["AuthRequestForbidden"];
        };
    };
    logoutCustomerSession: {
        parameters: {
            query?: never;
            header: {
                /** @description Заголовок защиты браузерных запросов обновления и выхода от CSRF. */
                "X-Auth-Request": components["parameters"]["AuthRequestHeader"];
            };
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            204: components["responses"]["SessionLoggedOut"];
            403: components["responses"]["AuthRequestForbidden"];
        };
    };
    getCurrentCustomer: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Идентификатор клиента из проверенного JWT. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": {
                        /** Format: int64 */
                        user_id: number;
                    };
                };
            };
            /** @description Недействительный или отсутствующий JWT. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Требуется роль ROLE_CUSTOMER. */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getPublishedPhoto: {
        parameters: {
            query?: never;
            header?: {
                "If-None-Match"?: string;
            };
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Изображение карточки. */
            200: {
                headers: {
                    ETag?: string;
                    "Cache-Control"?: string;
                    [name: string]: unknown;
                };
                content: {
                    "image/jpeg": string;
                };
            };
            /** @description Фото по указанному ETag доступно в кэше. */
            304: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description Некорректный идентификатор. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Фото отсутствует, снято или скрыто при архивации блюда. */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Хранилище фото временно недоступно. */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    listPlaces: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Список точек. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Place"][];
                };
            };
        };
    };
    getPlace: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Карточка точки. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Place"];
                };
            };
            /** @description Точка не найдена. */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getPublicMenu: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Меню точки. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["PublicMenuItem"][];
                };
            };
            /** @description Точка не найдена. */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    listCustomerPlaceReviews: {
        parameters: {
            query?: {
                /** @description Максимальное количество отзывов на странице. */
                limit?: number;
                /** @description Значение `next_cursor` из предыдущей страницы. На первой странице параметр не передаётся. */
                cursor?: string;
            };
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Страница отзывов существующей точки. При отсутствии записей `items` пуст, на последней странице `next_cursor` равен `null`. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CustomerPlaceReviews"];
                };
            };
            /** @description Некорректный формат `placeId`, недопустимый лимит или некорректный курсор (VALIDATION_ERROR). */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Токен не передан, недействителен или истёк (AUTHENTICATION_FAILED). */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Требуется роль клиента (ACCESS_DENIED). */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Точка не найдена (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    listFavorites: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Список избранных точек или пустой массив. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Place"][];
                };
            };
            401: components["responses"]["FavoriteUnauthorized"];
            403: components["responses"]["FavoriteForbidden"];
        };
    };
    addFavorite: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Точка сохранена в избранном. */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            400: components["responses"]["FavoriteInvalidPlaceId"];
            401: components["responses"]["FavoriteUnauthorized"];
            403: components["responses"]["FavoriteForbidden"];
            /** @description Точка или клиент не найдены (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    removeFavorite: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор точки питания. */
                placeId: components["parameters"]["PlaceId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Точки нет в избранном. */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            400: components["responses"]["FavoriteInvalidPlaceId"];
            401: components["responses"]["FavoriteUnauthorized"];
            403: components["responses"]["FavoriteForbidden"];
        };
    };
    getCart: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Актуальная корзина. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Cart"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            403: components["responses"]["CartForbidden"];
        };
    };
    clearCart: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Корзина очищена. */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            403: components["responses"]["CartForbidden"];
            /** @description Клиент не найден (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    previewPromoCode: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": {
                    promo_code: components["schemas"]["PromoCode"];
                };
            };
        };
        responses: {
            /** @description Актуальная сумма до скидки, скидка и итог к оплате. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": {
                        subtotal_amount: number;
                        discount_amount: number;
                        total_amount: number;
                    };
                };
            };
            /** @description Неверный формат кода или пустая корзина. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Неприменимый промокод, недоступный состав, закрытая точка или превышение лимита суммы заказа. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    addCartItem: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AddCartItemRequest"];
            };
        };
        responses: {
            /** @description Количество увеличено. Возвращена обновленная корзина. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Cart"];
                };
            };
            /** @description Позиция добавлена. Возвращена обновленная корзина. */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Cart"];
                };
            };
            /** @description Некорректные данные или повтор `modifier_id` (VALIDATION_ERROR). */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            403: components["responses"]["CartForbidden"];
            /** @description Клиент не найден (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /**
             * @description Корзина другой точки (`CART_PLACE_CONFLICT`), блюдо отсутствует, архивное или
             *     недоступное, либо модификатор отсутствует, недоступен или относится к другому
             *     блюду (`ITEM_UNAVAILABLE`). Также возвращается при количестве после объединения
             *     свыше `2147483647` (`CART_QUANTITY_LIMIT_EXCEEDED`) или сумме корзины свыше
             *     `99999999.99` (`ORDER_AMOUNT_LIMIT_EXCEEDED`). Корзина не изменена.
             */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    deleteCartItem: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор позиции корзины. */
                itemId: components["parameters"]["CartItemId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Актуальная корзина. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Cart"];
                };
            };
            /** @description Некорректный идентификатор позиции корзины (VALIDATION_ERROR). */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            403: components["responses"]["CartForbidden"];
            /** @description Клиент, корзина или позиция не найдены (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    updateCartItem: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Идентификатор позиции корзины. */
                itemId: components["parameters"]["CartItemId"];
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["UpdateCartItemRequest"];
            };
        };
        responses: {
            /** @description Актуальная корзина. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Cart"];
                };
            };
            /** @description Некорректные данные запроса. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description JWT клиента отсутствует, недействителен или истек. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            403: components["responses"]["CartForbidden"];
            /** @description Клиент, корзина или позиция не найдены (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Сумма корзины после изменения количества превышает `99999999.99` (ORDER_AMOUNT_LIMIT_EXCEEDED). Корзина не изменена. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    createOrder: {
        parameters: {
            query?: never;
            header?: {
                "Idempotency-Key"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateOrderRequest"];
            };
        };
        responses: {
            /** @description Новый заказ создан в ACCEPTED. Повтор с тем же ключом возвращает актуальную карточку ранее созданного заказа. */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Order"];
                };
            };
            /** @description Некорректные данные запроса или пустая корзина. */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /**
             * @description Точка не принимает заказы по статусу или расписанию; блюдо отсутствует,
             *     архивировано, в стоп-листе или относится к другой точке; модификатор удален,
             *     недоступен или не принадлежит блюду.
             *     При `subtotal` позиции или сумме до скидки больше `99999999.99`
             *     поле `message` содержит превышенную сумму и лимит.
             *     Неприменимый промокод возвращает `PROMO_CODE_NOT_APPLICABLE`.
             *     Лимиты оформления возвращают первый из применимых кодов в порядке
             *     `ORDER_TEMPORARILY_RESTRICTED`, `ACTIVE_ORDER_LIMIT_EXCEEDED`,
             *     `ORDER_COOLDOWN_ACTIVE`, `ORDER_QUANTITY_LIMIT_EXCEEDED`, `ORDER_VALUE_LIMIT_EXCEEDED`.
             *     В `message` указаны срок ограничения или доступный лимит.
             *     Повтор ключа с другой командой возвращает `ORDER_IDEMPOTENCY_CONFLICT`.
             *     Заказ не создан, корзина сохранена.
             */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getActiveOrders: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Активные заказы своего клиента, новые первыми; пустой список при отсутствии. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": (components["schemas"]["Order"] & {
                        /** @enum {string} */
                        status?: "ACCEPTED" | "COOKING" | "READY";
                    })[];
                };
            };
            /** @description JWT клиента отсутствует, недействителен или истек. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getLatestOrder: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Последний созданный заказ своего клиента в его текущем статусе. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Order"];
                };
            };
            /** @description У клиента пока нет сохранённых заказов. Тело отсутствует. */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description JWT клиента отсутствует, недействителен или истек. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getCompletedOrders: {
        parameters: {
            query?: {
                limit?: number;
                /** @description Значение `next_cursor` из предыдущей страницы. Для первой страницы параметр не нужен. */
                cursor?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Страница заказов. На последней странице `next_cursor` равен null. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CompletedOrders"];
                };
            };
            /** @description Некорректный лимит или курсор (VALIDATION_ERROR). */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Нет действительного JWT. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Требуется роль клиента. */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    getOrder: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Номер заказа. */
                orderId: components["parameters"]["OrderId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Заказ. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Order"];
                };
            };
            /** @description Клиент не аутентифицирован. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Заказ не найден или принадлежит другому клиенту. */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
    submitOrderReview: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description Номер заказа. */
                orderId: components["parameters"]["OrderId"];
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OrderReviewRequest"];
            };
        };
        responses: {
            /** @description Такой отзыв уже сохранён для заказа. Возвращается исходная дата сохранения. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["OrderReview"];
                };
            };
            /** @description Отзыв сохранён. */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["OrderReview"];
                };
            };
            /** @description Некорректный идентификатор, оценка или комментарий (VALIDATION_ERROR). */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Нет действительного JWT. */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Требуется роль клиента. */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Заказ отсутствует или принадлежит другому клиенту (RESOURCE_NOT_FOUND). */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
            /** @description Заказ в другом статусе (ORDER_NOT_REVIEWABLE) или отзыв отличается (ORDER_ALREADY_REVIEWED). */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ErrorResponse"];
                };
            };
        };
    };
}
