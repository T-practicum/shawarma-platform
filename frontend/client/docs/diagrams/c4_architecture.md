# Архитектура платформы (C4)

```mermaid
flowchart TD
    %% Стилизация под стандарт C4 Model
    classDef person fill:#08427b,stroke:#052e56,color:#fff,stroke-width:2px
    classDef container fill:#438dd5,stroke:#2e6295,color:#fff,stroke-width:2px,rx:10,ry:10
    classDef database fill:#438dd5,stroke:#2e6295,color:#fff,stroke-width:2px
    classDef boundary fill:transparent,stroke:#666,stroke-width:2px,stroke-dasharray: 5 5
    classDef monolith fill:#eef3f8,stroke:#438dd5,stroke-width:2px,color:#333,rx:5,ry:5

    %% Внешние пользователи (встанут на один уровень)
    Client(["Клиент<br/>Студент или сотрудник"]):::person
    Staff(["Сотрудник<br/>Повар или менеджер"]):::person

    %% Граница всей системы
    subgraph System ["Платформа предзаказа (Shawarma Project)"]
        
        %% Единое приложение
        subgraph Monolith ["Монолитное приложение (Spring Boot)"]
            ClientModule("Клиентский контур<br/>(Команда 1)"):::container
            BusinessModule("Бизнес-контур<br/>(Команда 2)"):::container
        end
        class Monolith monolith
        
        %% Общая база данных
        DB[("Общая база данных<br/>[PostgreSQL]<br/>Единый источник истины: orders, menu")]:::database
        
    end
    class System boundary

    %% Связи (Mermaid сам выровняет схему благодаря симметрии стрелок)
    Client -- "Оформляет заказы<br/>[HTTPS/REST]" --> ClientModule
    Staff -- "Управляет очередью и меню<br/>[HTTPS/REST]" --> BusinessModule

    ClientModule -- "Создание / Чтение<br/>[JDBC/JPA]" --> DB
    BusinessModule -- "Чтение / Запись<br/>[JDBC/JPA]" --> DB
```
