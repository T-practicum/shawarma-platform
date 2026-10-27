#Договорённости с Backend

| Параметр | Принятое значение |
|---|---|
| Текущий запуск | Docker Compose, PostgreSQL + HTTP-заглушка |
| Будущее приложение | Существующий Spring Boot, порт 8080, профиль local |
| База | PostgreSQL 17, БД shawarma, пользователь shawarma |
| БД из контейнера | db:5432 |
| БД с хоста | localhost:5432; внешний порт настраивается DB_PORT |
| HTTP с хоста | localhost:8080; внешний порт настраивается APP_PORT |
| Секреты | Локальный sre/.env, в репозитории только пример |
| Миграции | Flyway; SQL и модель данных принадлежат Backend, миграции запускаются приложением до готовности |
| Схема JPA | ddl-auto=validate после появления миграций; не create/update |

## Переменные

В sre/.env: APP_PORT=8080, DB_PORT=5432, DB_NAME=shawarma, DB_USER=shawarma, DB_PASSWORD задаётся локально. Compose передаёт DB_NAME/DB_USER/DB_PASSWORD как POSTGRES_DB/POSTGRES_USER/POSTGRES_PASSWORD. DB_PORT в этом файле означает опубликованный порт хоста. У заглушки DB_HOST=db и DB_PORT=5432 заданы внутри Compose и не меняются вместе с внешним портом.

Приложению Spring Boot в контейнере передавать:

```properties
SPRING_PROFILES_ACTIVE=local
SERVER_PORT=8080
SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/shawarma
SPRING_DATASOURCE_USERNAME=shawarma
SPRING_DATASOURCE_PASSWORD=<значение DB_PASSWORD из локального файла>
```

При запуске Java с хоста в URL использовать localhost и внешний DB_PORT. При изменении имени БД в URL использовать новое DB_NAME. Spring Boot сам по себе не читает sre/.env: переменные нужно передать через IDE, оболочку или environment Compose. Корневой .env.example — прежний черновик; для этого стенда единственный источник настроек — sre/.env.example.

## Health-контракт

| Путь | Семантика | Ответ |
|---|---|---|
| /actuator/health/liveness | Процесс обслуживает HTTP; не зависит от БД | 200 UP |
| /actuator/health/readiness | Приложение готово принимать запросы; зависит от БД | 200 UP / 503 DOWN |
| /actuator/health | Общая диагностика без секретов | 200 UP / 503 DOWN |

Для Spring Boot добавить starter-actuator и включить health probes. Явно включить `readinessState,db` в readiness group и только `livenessState` в liveness group. Открыть только health, скрыть детали (`management.endpoint.health.show-details=never`). Заглушка уже предоставляет эти пути, но проверяет БД только на уровне TCP. Будущий Backend должен проверять SQL через реальный DataSource.

## Замена заглушки

1. Backend удаляет исключение DataSourceAutoConfiguration из application.properties, добавляет Actuator и Flyway с поддержкой PostgreSQL и первую миграцию.
2. Проверяет сборку существующим Gradle Wrapper с Java 25; версии Java/Spring/Gradle взяты из репозитория, их работоспособность этим стендом не подтверждается.
3. Готовит Dockerfile Java-приложения и меняет app.build в Compose; передаёт переменные Spring выше через environment, используя значения из sre/.env.
4. Повторяет запуск, SQL-проверку, проверку health и остановку БД из README. Не добавляет заглушку в бизнес-API.

В учебном стенде POSTGRES_USER является владельцем кластера с расширенными правами. Перед общим или production-стендом нужны отдельные пользователи для миграций и приложения, секреты, TLS и резервное копирование. Эти работы не входят в Дедлайн 1.
