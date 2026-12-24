# Последовательность оформления, приготовления и выдачи заказа

Актуализация: 24.12.2026, `main` (`27c8147`). Сценарий одинаков для веб-клиента и Mini App. Gateway участвует в авторизации через мессенджер и доставке сообщений при доступной подписке, но не оформляет заказ вместо К1.

```mermaid
sequenceDiagram
    autonumber
    actor Client as Клиент (SPA / Mini App)
    participant Gateway as Bots Gateway
    participant C1 as К1
    participant DB as БД платформы
    participant C2 as К2
    actor Staff as Повар / менеджер

    opt Вход через мессенджер
        Client->>Gateway: Подписанные данные запуска
        Gateway->>C1: Внутренний API идентификации
        C1->>DB: Найти или связать аккаунт
        C1-->>Gateway: Клиентская сессия
        Gateway-->>Client: Сессия
    end

    Client->>C1: Работа с корзиной
    C1->>DB: Актуальное меню и наличие
    C1-->>Client: Состав и сумма

    opt Промокод
        Client->>C1: Предпросмотр скидки
        C1->>DB: Проверить применимость
        C1-->>Client: Итог без расходования лимита
    end

    Client->>C1: POST orders + Idempotency-Key
    C1->>DB: Проверить ключ, корзину, точку, цены, лимиты и код
    alt Команда отклонена
        C1-->>Client: Ошибка, корзина сохранена
    else Повтор успешной команды
        C1-->>Client: Исходный заказ и актуальный статус
    else Новое оформление
        C1->>DB: Транзакция: ACCEPTED, снимок, скидка, ключ, очистка
        C1-->>Client: Созданный заказ
    end

    Note over Client,Staff: Далее успешный заказ, оплата в системе не проводится

    opt Настройка уведомлений, доступный канал
        Client->>Gateway: Подписка на свой заказ
        Gateway->>C2: Проверка состояния заказа через служебный API
    end

    Staff->>C2: GET kitchen/orders
    C2->>DB: Активные заказы своей точки
    C2-->>Staff: ACCEPTED, COOKING, READY

    Staff->>C2: PATCH status COOKING
    C2->>DB: Транзакция: статус и событие
    C2-->>Staff: Карточка заказа

    Client->>C1: GET orders/{id} (опрос)
    C1->>DB: Статус своего заказа
    C1-->>Client: COOKING

    Staff->>C2: PATCH status READY
    C2->>DB: Транзакция: статус, ready_at и событие
    C2-->>Staff: READY

    Client->>C1: GET orders/{id} (опрос)
    C1->>DB: Статус своего заказа
    C1-->>Client: READY

    opt Доступная подписка
        Gateway->>C2: GET internal/v1/order-events (курсор)
        C2->>DB: События изменения статуса
        C2-->>Gateway: Лента
        Gateway-->>Client: Сообщение о готовности через мессенджер
    end

    Client->>Staff: Получение у окна, оплата на кассе
    Staff->>C2: PATCH status COMPLETED
    C2->>DB: Транзакция: статус, completed_at и событие
    C2-->>Staff: COMPLETED
    Client->>C1: GET orders/{id}
    C1->>DB: Чтение заказа
    C1-->>Client: COMPLETED
```

Отмена следует отдельной [статусной модели](cancelled_diagram.md); Gateway также может отправить уведомление об отмене. Периодическое чтение статуса не зависит от получения сообщения. Для связанного заказа Gateway поддерживает сверку текущего состояния через внутренний API. Подробные правила в [общей спецификации](../requirements/shared/platform_specification.md).
