# Жизненный цикл и отмена заказа

Актуализация: 24.12.2026, `main` (`27c8147`).

Заказ создаётся сразу в `ACCEPTED`. Статус `CREATED` зарезервирован, не участвует в текущем потоке. Оплата — на кассе при выдаче; платёжная запись и автоматический возврат не создаются.

```mermaid
stateDiagram-v2
    [*] --> ACCEPTED: Клиент оформил заказ
    ACCEPTED --> COOKING: Сотрудник начал готовку
    COOKING --> READY: Сотрудник отметил готовность
    READY --> COMPLETED: Сотрудник выдал заказ
    ACCEPTED --> CANCELLED: Допустимая причина / просьба клиента
    COOKING --> CANCELLED: Допустимая причина
    READY --> CANCELLED: Допустимая причина / неявка спустя 30 мин
    COMPLETED --> [*]
    CANCELLED --> [*]
```

| Причина отмены | Из ACCEPTED | Из COOKING | Из READY |
|---|---|---|---|
| OUT_OF_STOCK | Да | Да | Да |
| KITCHEN_OVERLOADED | Да | Да | Да |
| TECHNICAL_FAILURE | Да | Да | Да |
| CLIENT_CANCELLED | Да | Нет | Нет |
| CLIENT_NO_SHOW | Нет | Нет | Да, не ранее чем через 30 минут после ready_at |

Команду выполняет `COOK` или `MANAGER` своей точки. Причину указывают обязательно, комментарий — по желанию. Самостоятельной отмены клиентом, отмены по таймеру или по результату онлайн-платежа нет. Финальные состояния неизменяемы.

Источники: [правила переходов в коде](../../src/main/java/shawarma/business/kitchen/domain/OrderStatusRules.java), [общая спецификация](../requirements/shared/platform_specification.md), [спецификация БД](../db/database_specification.md#12-причины-отмены-заказа-cancellationreason).
