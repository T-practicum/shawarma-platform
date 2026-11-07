# Shawarma Platform

Учебный проект проектного практикума Т-Банка — цифровой сервис для точек продажи шаурмы рядом с университетом и ИТ-хабом Т-Банка в Уфе.

> **Статус:** проектирование / Дедлайн 1.

## Цель и возможности

Клиентский контур: просмотр точек и меню, оформление заказов, история заказов, отзывы и другие функции согласно утверждённому MVP.

Бизнес-контур: приём и обработка заказов, управление меню и доступностью, учёт ингредиентов и административные операции согласно утверждённому MVP.

Перечисленные функции отражают **предполагаемый объём проекта**, а не обязательный объём первой версии и не реализованный функционал. Приоритеты MVP уточняются.

## Команды

| Команда | Основная ответственность |
|---|---|
| **1 — клиентский контур** | Пользователи, профили клиентов, корзина, создание заказов, платежи, отзывы, избранное |
| **2 — бизнес-контур** | Обработка заказов, меню и доступность, склад, сотрудники, административные функции |

Направления **Java, SA, QA и SRE** работают в обеих командах. Модель заказа, статусы, общий API и границы владения данными согласуются **совместно**. Одна кодовая база не означает, что все участники вправе менять общие сущности без обсуждения.

## Технологии

- **Java 25 LTS** 
- **Spring Boot 4.1.1** 
- **Gradle (Groovy DSL)** 
- **PostgreSQL** — запускается через Docker Compose; Java-приложение получает настройки подключения из переменных окружения.
- **Spring Data JPA**; **Liquibase** — система версий схемы БД (миграции в `src/main/resources/db/changelog`).

## Быстрый старт

Все команды выполняются из корня проекта. Makefile — обёртка над Gradle и Docker Compose; `make help` показывает доступные команды.

**Java-приложение:** нужны JDK 25 и GNU Make. Сборка выполняет также проверки; `test` позволяет отдельно запустить тесты.

```bash
make build
make test
make run
```

Команды вызывают `./gradlew build`, `./gradlew test` и `./gradlew bootRun`. В проекте есть тест `contextLoads`: он поднимает Spring-контекст и требует доступной PostgreSQL. Для тестов и `make run` передайте процессу Java переменные `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` и `DB_PASSWORD`. Spring Boot сам не читает Compose-файл `.env`. Подробности — в [документации SRE](docs/operations/README.md). Прямые команды Gradle Wrapper для macOS/Linux и Windows сохранены ниже; без Make используйте их.

**Контейнерный стенд:** нужны Docker Engine/Desktop с Compose v2.20+ и GNU Make. Он запускает **Java-приложение и PostgreSQL**. JDK 25 используется внутри этапа сборки Docker; для этого способа локальная JDK не требуется.

```bash
make init
# Задайте DB_PASSWORD в созданном .env.
make check
make up
```

Readiness доступна на `http://localhost:8080/actuator/health/readiness`. `make status` показывает контейнеры, `make logs` — логи, `make down` останавливает стенд с сохранением БД. `make image` собирает multi-stage образ Java. `make init` не перезаписывает существующий `.env`; локальный `.env` исключён из Git.

Java из IDE и Java в контейнере по умолчанию используют порт 8080. Перед отдельным запуском Java остановите контейнер `app` или измените его `APP_PORT` в `.env`. Для `app` и `db` задана политика `restart: unless-stopped`: Docker перезапускает завершившийся контейнер, но сохраняет ручную остановку. Она не реагирует на статус unhealthy и не заменяет мониторинг. Параметры подключения, диагностика и прямые команды Compose без Make — в [документации SRE](docs/operations/README.md).

На Windows команды Make рассчитаны на Git Bash/WSL с установленным GNU Make; для PowerShell используйте Gradle Wrapper ниже и прямые команды Compose из документации SRE.

## Структура репозитория

Планируемое устройство Java-пакетов описано в [структуре проекта](docs/architecture/project_structure.md), подробные правила — в [руководстве по реализации](docs/architecture/implementation_guide.md).

```text
.
├── src/
│   ├── main/
│   │   ├── java/shawarma/                  # Код Spring Boot
│   │   │     ├── ShawarmaApplication.java    
│   │   │     ├── customer/                 # Команда 1 — клиенты, каталог, корзина, заказы
│   │   │     ├── business/                 # Команда 2 — сотрудники, точки, меню, кухня
│   │   │     ├── shared/                   # Общие типы данных и перечисления
│   │   │     └── common/                   # Общие технические компоненты
│   │   │     
│   │   └── resources/                      # Настройки и миграции Liquibase
│   └── test/                               # Тесты
├── docs/
│   ├── architecture/                       # Структура проекта и правила реализации
│   ├── requirements/                       # MVP, роли, сценарии, backlog
│   ├── api/                                # REST и OpenAPI-контракт
│   ├── diagrams/                           # ER и архитектурные схемы
│   ├── qa/                                 # Тест-план, кейсы, шаблон баг-репорта
│   └── operations/                         # Документация SRE
├── infra/                                  # Заготовки мониторинга и логирования
├── Dockerfile                              # Multi-stage сборка Java
├── docker-compose.yaml                     # Локальный стенд Java + PostgreSQL
├── Makefile                                # Управление стендом
├── .env.example                            # Образец переменных без секретов
├── build.gradle                            # Зависимости и задачи Gradle
├── settings.gradle                         # Имя проекта
├── gradle/wrapper/                         # Gradle Wrapper
├── gradlew                                 # Wrapper Linux/macOS
└── gradlew.bat                             # Wrapper Windows
```

Документация SRE: [требования, схема и запуск стенда](docs/operations/README.md).

## Подготовка окружения

1. Установите JDK, согласованный командой; проверьте `java -version` и `javac -version`.
2. Склонируйте репозиторий и откройте его в IntelliJ IDEA.
3. Проверьте, что IntelliJ использует нужную JDK как **Project SDK** и **Gradle JVM**.
4. Для PostgreSQL используйте контейнерный стенд выше; настройки подключения Java описаны в документации SRE. Spring Boot сам по себе не читает `.env`.

## Сборка и тесты

Windows (PowerShell):

```powershell
.\gradlew.bat clean build
```

Linux/macOS:

```bash
./gradlew clean build
```

## Запуск

`bootRun` и тесты работают в UTC. Для прямого запуска из IDE или JAR задайте `-Duser.timezone=UTC`.

Windows:

```powershell
.\gradlew.bat bootRun
```

Linux/macOS:

```bash
./gradlew bootRun
```

При успешном старте сервер по умолчанию доступен на `http://localhost:8080`. Ответ `404` на `/` **нормален**, пока не создан контроллер. Если включены JPA и PostgreSQL, старт может завершиться ошибкой без настроенной БД; используйте PostgreSQL из Compose и настройки подключения из документации SRE.

## Данные для разработки

На отдельной dev-БД запустите `bootRun --args='--spring.profiles.active=dev'`. Liquibase один раз добавит две точки, сотрудников, меню с доступными, недоступными и архивными блюдами, модификаторы, тестового клиента и два заказа `ACCEPTED`. Без профиля или явно заданного контекста `dev` эти данные не загружаются; повторный запуск их не сбрасывает.

Логины сотрудников: `dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`. Телефон клиента: `+79000000001`. Общий пароль: `shawarma-dev` (в БД — BCrypt).

Для `BusinessPersistenceTest` задайте `TEST_DATABASE_URL`, `TEST_DATABASE_USER` и при необходимости `TEST_DATABASE_PASSWORD` для отдельной пустой PostgreSQL 17. Запуск: `./gradlew test --tests 'shawarma.integration.BusinessPersistenceTest'` (Windows: `./gradlew.bat`). Тест сам применяет миграции и dev-данные; без `TEST_DATABASE_URL` пропускается.

## Договорённости по Git (предложение)

- `main` — проверенная стабильная версия;
- `develop` — общая интеграционная ветка;
- `feature/*`, `fix/*`, `docs/*`, `chore/*` — короткие ветки от `develop`;
- объединение — через Pull Request с ревью;
- на дедлайны — PR `develop` → `main` после проверки и тег `deadline-1`, `deadline-2` или `deadline-3`.

Изменения в общих DTO, API, статусах заказов и миграциях БД требуют предварительного согласования с обеими командами.
