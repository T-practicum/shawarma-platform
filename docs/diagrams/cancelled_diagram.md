```mermaid
flowchart TD
    %% Определение стилей
    classDef startEnd fill:#333,stroke:#000,color:#fff
    classDef active fill:#2196F3,stroke:#1565C0,color:#fff,rx:5,ry:5,stroke-width:2px
    classDef success fill:#4CAF50,stroke:#2E7D32,color:#fff,rx:5,ry:5,stroke-width:2px
    classDef error fill:#F44336,stroke:#C62828,color:#fff,rx:5,ry:5,stroke-width:2px

    Start((Начало)):::startEnd --> CREATED

    %% Блоки статусов
    CREATED("CREATED<br/>(Ожидает оплаты)"):::active
    PAID("ACCEPTED<br/>(В очереди кухни)"):::active
    COOKING("COOKING<br/>(В процессе готовки)"):::active
    READY("READY<br/>(Ожидает выдачи у окна)"):::active
    
    COMPLETED("COMPLETED<br/>(Выдан клиенту)"):::success
    CANCELLED("CANCELLED<br/>(Заказ отменен)"):::error

    End((Конец)):::startEnd

    %% ==========================================
    %% ПОЗИТИВНЫЙ СЦЕНАРИЙ (Сплошные стрелки)
    %% ==========================================
    CREATED -- "Команда Клиента: Оплата прошла" --> PAID
    PAID -- "Повар: Взять в работу" --> COOKING
    COOKING -- "Повар: Готов к выдаче" --> READY
    READY -- "Повар: Выдан" --> COMPLETED
    
    COMPLETED --> End
    CANCELLED --> End

    %% ==========================================
    %% СЦЕНАРИИ ОТМЕНЫ (Пунктирные стрелки)
    %% ==========================================
    CREATED -. "Система: Таймаут оплаты / Отказ банка" .-> CANCELLED
    
    PAID -. "Повар: Нет заготовок / Кухня перегружена" .-> CANCELLED
    
    COOKING -. "Повар: Форс-мажор (уронил, сломался гриль)" .-> CANCELLED
    
    READY -. "Система: Клиент не пришел" .-> CANCELLED

    %% Стилизация связей отмены (делаем их красными для наглядности)
    linkStyle 6,7,8,9,10 stroke:#F44336,stroke-width:2px,stroke-dasharray: 5 5
```
