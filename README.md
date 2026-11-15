# Shawarma Platform

Учебный проект проектного практикума Т-Банка — цифровой сервис для точек продажи шаурмы рядом с университетом и ИТ-хабом Т-Банка в Уфе.

> **Статус:** разработка MVP / Дедлайн 2.

## Цель и возможности

Клиентский контур: регистрация и вход, просмотр точек и меню, корзина, заказ на самовывоз с оплатой на кассе, просмотр активных и последнего заказа.

Бизнес-контур: реализованы вход и профиль сотрудников, управление персоналом, очередь и карточка заказа, смена статусов и отмена, управление меню, модификаторами, чтение и обновление стоп-листа, статус, расписание и пауза точки.

Объём MVP закреплён в [общей спецификации](docs/requirements/shared/platform_specification.md). История заказов, отзывы, избранное, платежи через API и складской учёт отложены.

Также реализованы список и карточка точек, работа по расписанию, JWT, единый формат ошибок, миграции БД и интеграционные тесты. Клиентские сценарии и сквозная интеграция остаются в работе.

## Команды

| Команда | Основная ответственность |
|---|---|
| **1 - клиентский контур** | Регистрация и вход клиентов, каталог, корзина, оформление и просмотр заказов |
| **2 - бизнес-контур** | Вход сотрудников, очередь кухни, статусы заказов, меню и доступность, пауза точки |

Направления **Java, SA, QA и SRE** работают в обеих командах. Модель заказа и границы владения данными согласуются **совместно**.

## Технологии

- **Java 25 LTS**
- **Spring Boot 4.1.1**
- **Gradle (Groovy DSL)**
- **PostgreSQL** — запускается через Docker Compose.
- **Spring Data JPA**; **Liquibase** — миграции в `src/main/resources/db/changelog`.
- **Spring Security** - проверка JWT и прав доступа.
- **Lombok** - сокращение шаблонного кода; правила использования в [структуре проекта](docs/architecture/project_structure.md).

## Быстрый старт

Все команды выполняются из корня проекта. Makefile — обёртка над Gradle и Docker Compose; `make help` показывает доступные команды.

**Java-приложение:** нужны JDK 25 и GNU Make. В IntelliJ IDEA выберите JDK 25 для **Project SDK** и **Gradle JVM**. Сборка включает тесты.

```bash
make build
make test
make run
```

Для тестов нужен Docker с Linux-контейнерами: Testcontainers запускает временную PostgreSQL 17.11; при первом запуске скачивает образ. Для `make run` передайте `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` и `DB_PASSWORD`. Spring Boot сам не читает `.env`. Команды Gradle без Make приведены ниже.

**Контейнерный стенд:** нужны Docker Engine/Desktop с Compose v2.20+ и GNU Make. Приложение и PostgreSQL запускаются в контейнерах; локальная JDK не требуется.

Для запуска нужен `JWT_SECRET` — Base64 от минимум 32 случайных байт (`openssl rand -base64 32`). Передайте его через окружение IDE/`bootRun` или `.env` для Compose. Правила JWT и подключение К1 — в [руководстве](docs/architecture/implementation_guide.md#jwt-и-пользователи).

Для `DB_PASSWORD` используем `openssl rand -hex 32`

```bash
make init
# Задайте DB_PASSWORD и JWT_SECRET в созданном .env.
make check
make up
```

Readiness: `http://localhost:8080/actuator/health/readiness`. Команды: `make status` — контейнеры, `make logs` — логи, `make down` — остановка с сохранением БД, `make image` — сборка образа. `make init` не перезаписывает `.env`; файл исключён из Git.

IDE и контейнер по умолчанию используют порт 8080: перед запуском из IDE остановите контейнер `app` или измените его `APP_PORT`. Чеклист SRE и схема локального стенда — в [документации SRE](docs/operations/README.md).

На Windows команды Make рассчитаны на Git Bash/WSL с установленным GNU Make; для PowerShell используйте Gradle Wrapper ниже или вызывайте `docker compose` напрямую.

**CI локально:** `make ci` требует JDK 25, Docker Compose и Python 3.10+, но не `.env`. Проверяет неизменность SQL-миграций, запускает тесты, собирает образ и проверяет схему, health и восстановление после отказа БД на изолированном стенде. Схема проверки миграций — в [документации SRE](docs/operations/README.md#схема-проверки-миграций-в-ci).

## CI/CD

- PR в `develop` и `main` запускают тесты и проверки приложения.
- Перед merge в `main` изменения вручную проверяет `Radma123` или `YaiiFaii`.
- После успешного CI в `main` CD обновляет стенд через self-hosted runner и rootless Docker.
- Runner работает под отдельным серверным пользователем: его Docker используется только для этого проекта. Rootless-контекст должен быть выбран у этого пользователя и доступен службе runner.
- Секреты хранятся на сервере вне репозитория. Данные PostgreSQL сохраняются между обновлениями.
- В GitHub Actions Variables нужно задать `DEPLOY_ENV_FILE`: абсолютный путь к доступному для чтения файлу секретов, например `/home/runner/.config/shawarma-platform/production.env` (замените `runner` на серверного пользователя). CD передаёт путь через `COMPOSE_ENV_FILES`; без доступного файла деплой остановится до сборки.
- Имя проекта берётся из `name: shawarma-platform` в `docker-compose.yaml`. Не переопределяйте его в окружении runner или файле секретов: другое имя создаст отдельные ресурсы, включая том БД. Если стенд уже запущен с другим именем, перед переходом нужно согласовать имя с существующим стендом.
- Деплой считается успешным после проверки готовности приложения. Автоматического отката нет.
- После деплоя, в том числе при ошибке, отдельный шаг удаляет неиспользуемые образы без тегов и неиспользуемый кеш сборки старше семи дней. Контейнеры и тома БД не удаляются; при принудительной остановке runner очистка не гарантируется.
- CD подготовлен; запуск на сервере ещё не проверен.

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
├── infra/                                  # Проверки CI и подготовка тестового стенда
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

Сервер по умолчанию доступен на `http://localhost:8080`; запрос к `/` без токена возвращает `401`.

## Swagger UI

Запустите Docker Desktop. Если `.env` ещё нет, скопируйте `.env.example`
и задайте `DB_PASSWORD` и `JWT_SECRET`.
Для тестовых данных добавьте `SPRING_PROFILES_ACTIVE=dev` в `.env`.
Затем из корня проекта:

```bash
docker compose up -d --build --wait
```

После запуска приложения откройте [Swagger UI](http://localhost:8080/swagger-ui/index.html).

Для закрытых запросов выполните `POST /api/v1/business/auth/login`, скопируйте
`access_token` и вставьте его в **Authorize** без слова `Bearer`.
С профилем `dev` можно войти как `dev_vuz_manager` с паролем `shawarma-dev`.

Swagger показывает только реализованные методы. YAML-контракты из `docs/api/` в UI не загружаются.

## Данные для разработки

Статусы точек рассчитываются по времени Уфы (`Asia/Yekaterinburg`). Обновление запускается при старте и через 10 секунд после каждого прохода. Менеджер управляет паузой через `POST /api/v1/business/places/{placeId}/pause` и `/resume`; команды учитывают текущее время независимо от фона. Настройки: `business.place.status-update.enabled=true`, `business.place.status-update.delay=PT10S`.

Пауза не переносится на следующий рабочий день. Подробности — в [правилах статусов](docs/db/database_specification.md#13-статусы-точки-питания-placestatus).

Для ручной проверки используйте отдельную БД и `./gradlew bootRun --args='--spring.profiles.active=dev'` (Windows: `.\gradlew.bat`). Liquibase добавит две точки, сотрудников, меню, модификаторы, клиента и два заказа `ACCEPTED`. Данные загружаются только с профилем или контекстом `dev`; повторный запуск их не сбрасывает.

Логины сотрудников: `dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`. Телефон клиента: `+79000000001`. Общий пароль: `shawarma-dev` (в БД — Argon2id).

## Договорённости по Git (предложение)

- `main` — проверенная стабильная версия;
- `develop` — общая интеграционная ветка;
- `feature/*`, `fix/*`, `docs/*`, `chore/*` — короткие ветки от `develop`;
- объединение — через Pull Request с ревью;
- на дедлайны — PR `develop` → `main` после проверки и тег `deadline-1`, `deadline-2` или `deadline-3`.

Изменения в общих DTO, API, статусах заказов и миграциях БД требуют предварительного согласования с обеими командами.
