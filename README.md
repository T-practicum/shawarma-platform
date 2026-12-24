# <img src="docs/assets/logo.svg" alt="Shawarma Platform" width="36" height="36" align="absmiddle">&nbsp; Shawarma Platform

**CI / CD:**
[![CI (develop)](https://github.com/T-practicum/shawarma-platform/actions/workflows/ci.yaml/badge.svg?branch=develop)](https://github.com/T-practicum/shawarma-platform/actions/workflows/ci.yaml?query=branch%3Adevelop)
[![CI / CD (main)](https://github.com/T-practicum/shawarma-platform/actions/workflows/ci.yaml/badge.svg?branch=main&event=push)](https://github.com/T-practicum/shawarma-platform/actions/workflows/ci.yaml?query=branch%3Amain+event%3Apush)

**Стенды:**
[![Client Stand](https://img.shields.io/website?url=https%3A%2F%2Fshawarma.liexer.tech%2F&up_message=UP&down_message=DOWN&label=Client%20Stand)](https://shawarma.liexer.tech/)
[![Admin Stand](https://img.shields.io/website?url=https%3A%2F%2Fshawarma.liexer.tech%2Fadmin%2F&up_message=UP&down_message=DOWN&label=Admin%20Stand)](https://shawarma.liexer.tech/admin/)
[![Swagger UI](https://img.shields.io/badge/Swagger_UI-OpenAPI_3-85EA2D?logo=swagger&logoColor=black)](https://shawarma.liexer.tech/swagger-ui/index.html)
[![Grafana](https://img.shields.io/website?url=https%3A%2F%2Fshawarma-grafana.liexer.tech%2F&up_message=UP&down_message=DOWN&label=Grafana)](https://shawarma-grafana.liexer.tech/)

**Backend & Frontend:**
![Java 25](https://img.shields.io/badge/Java-25_LTS-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 4.1.1](https://img.shields.io/badge/Spring_Boot-4.1.1-6DB33F?logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-JWT-6DB33F?logo=springsecurity&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-Groovy_DSL-02303A?logo=gradle&logoColor=white)
![PostgreSQL 17](https://img.shields.io/badge/PostgreSQL-17-4169E1?logo=postgresql&logoColor=white)
![Liquibase](https://img.shields.io/badge/Liquibase-Migrations-2962FF?logo=liquibase&logoColor=white)
![Vue 3](https://img.shields.io/badge/Vue.js-3-4FC08D?logo=vuedotjs&logoColor=white)

**Infrastructure & IaC:**
![Terraform](https://img.shields.io/badge/Terraform-GitOps-844FBA?logo=terraform&logoColor=white)
![Ansible](https://img.shields.io/badge/Ansible-Provisioning-EE0000?logo=ansible&logoColor=white)
![Infisical](https://img.shields.io/badge/Infisical-Secrets-BFEE50?logo=infisical&logoColor=black)
![Cloudflare](https://img.shields.io/badge/Cloudflare-DNS_%26_R2-F38020?logo=cloudflare&logoColor=white)
![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)
![Caddy 2](https://img.shields.io/badge/Caddy-2-1F88C0?logo=caddy&logoColor=white)
![SeaweedFS](https://img.shields.io/badge/SeaweedFS-S3_Storage-2E7D32?logo=amazons3&logoColor=white)
![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-CI%2FCD-2088FF?logo=githubactions&logoColor=white)

**Monitoring, Logging & Alerting:**
![Prometheus 3.4.1](https://img.shields.io/badge/Prometheus-3.4.1-E6522C?logo=prometheus&logoColor=white)
![Grafana 11.6.1](https://img.shields.io/badge/Grafana-11.6.1-F46800?logo=grafana&logoColor=white)
![Grafana Loki 3.7.3](https://img.shields.io/badge/Grafana_Loki-3.7.3-F46800?logo=grafana&logoColor=white)
![Grafana Alloy 1.21.0](https://img.shields.io/badge/Grafana_Alloy-1.21.0-F46800?logo=grafana&logoColor=white)
![Alertmanager 0.28.1](https://img.shields.io/badge/Alertmanager-0.28.1-FF6600?logo=prometheus&logoColor=white)
![Node Exporter 1.9.1](https://img.shields.io/badge/Node_Exporter-1.9.1-6DB33F?logo=prometheus&logoColor=white)
![Postgres Exporter 0.17.1](https://img.shields.io/badge/Postgres_Exporter-0.17.1-4169E1?logo=postgresql&logoColor=white)
![cAdvisor 0.57.0](https://img.shields.io/badge/cAdvisor-0.57.0-2496ED?logo=docker&logoColor=white)
![Grafana Cloud IRM](https://img.shields.io/badge/Grafana_Cloud-IRM-FF6600?logo=grafana&logoColor=white)
![Telegram Alerts](https://img.shields.io/badge/Telegram-Alerts-0088CC?logo=telegram&logoColor=white)


Цифровая платформа для точек продажи шаурмы: клиентский сервис для заказа на самовывоз и панель управления для сотрудников и кухни. Проект создан в рамках проектного практикума Т-Банка.

## Содержание

- [Цель и возможности](#цель-и-возможности)
- [Команды](#команды)
- [Быстрый старт](#быстрый-старт)
- [Обновление фронтендов](#обновление-фронтендов)
- [CI/CD](#cicd)
- [Структура репозитория](#структура-репозитория)
- [Запуск через Gradle (без Make)](#запуск-через-gradle-без-make)
- [Swagger UI](#swagger-ui)
- [Данные для разработки](#данные-для-разработки)
- [Договорённости по Git](#договорённости-по-git)

## Цель и возможности

Клиентский контур: регистрация и вход, просмотр точек и меню, корзина, заказ на самовывоз с оплатой на кассе, просмотр активных и последнего заказа.

Бизнес-контур: реализованы вход и профиль сотрудников, управление персоналом, очередь и карточка заказа, смена статусов и отмена, управление меню, модификаторами, чтение и обновление стоп-листа, статус, расписание и пауза точки.

Также реализованы список и карточка точек, работа по расписанию, JWT, единый формат ошибок, миграции БД и интеграционные тесты. Клиентские сценарии и сквозная интеграция остаются в работе.

## Команды

| Команда | Основная ответственность |
|---|---|
| **1 - клиентский контур** | Регистрация и вход клиентов, каталог, корзина, оформление и просмотр заказов |
| **2 - бизнес-контур** | Вход сотрудников, очередь кухни, статусы заказов, меню и доступность, пауза точки |

Направления **Java, SA, QA и SRE** работают в обеих командах. Модель заказа и границы владения данными согласуются **совместно**.

## Быстрый старт

Все команды выполняются из корня проекта (на Windows — через WSL).

**Требования:**
- для `init` и всех команд: GNU Make, Python 3.10+, Node.js 24 (24.22.1) с npm;
- для `up`, `backend`, `dev`, `build`, `test` и `ci`: Docker с Compose 2.24.4+;
- для `backend`, `dev`, сборки Gradle (`build`, `run`) и проверок (`test`, `ci`): JDK 25.

### 1. Первичная настройка

```bash
make init
```

Команда создаёт `.env` из шаблона, генерирует пустые локальные `DB_PASSWORD`, `JWT_SECRET` и `GRAFANA_PASSWORD` (уже заданные значения сохраняются) и ставит зависимости обоих фронтендов.

> Чтобы при первом запуске бэкенда загрузились тестовые данные, задайте в `.env` значение `SPRING_PROFILES_ACTIVE=dev` **до** запуска.

### 2. Основные команды запуска

| Команда | Что запускает |
| --- | --- |
| `make backend` | Spring Boot через Gradle + PostgreSQL в Docker. API по умолчанию: `http://127.0.0.1:8080`. |
| `make up` | Весь стенд в Docker (профиль `local`, включая мониторинг). Клиент: `http://127.0.0.1:8088/`, админка: `http://127.0.0.1:8088/admin/`, Grafana: `http://127.0.0.1:8089/`. |
| `make frontend` | Vite с моками MSW. Админка: `http://127.0.0.1:5173`, клиент: `http://127.0.0.1:5174`. |
| `make dev` | Spring Boot + PostgreSQL + оба Vite-фронта с реальным API (фронты стартуют после готовности бэкенда). |
| `make down` | Останавливает локальные контейнеры; данные PostgreSQL сохраняются. |

**Важные нюансы:**
- **Один фронтенд:** в `make frontend` и `make dev` можно передать `APP=admin` или `APP=client`.
- **Остановка:** `Ctrl+C` завершает только Vite и Spring Boot в терминале; PostgreSQL останавливается через `make down`.
- **Переключение режимов:** перед переходом с `make up` на `make backend` или `make dev` выполните `make down`.
- **Если порт `8088` занят старым `caddy`:** один раз выполните из корня `docker compose -f compose.server.yaml --profile server stop caddy` — затем `make up` запустит `caddy-local` на том же адресе и с сохранённой БД.

### 3. Вспомогательные команды и проверки

| Команда | Назначение |
| --- | --- |
| `make help` | Выводит список всех доступных команд. |
| `make status` / `make logs` | Показывает состояние контейнеров и последние логи. |
| `make check` | Проверяет конфигурацию Compose без запуска контейнеров. |
| `make image` | Собирает Docker-образ Java-приложения. |
| `make build` | Запускает сборку Gradle с проверками (нужны JDK 25 и Docker). |
| `make run` | Вызывает `./gradlew :bootRun` напрямую (требует уже настроенного PostgreSQL). |
| `make test` | Запускает Java-тесты с Testcontainers (нужны JDK 25 и Docker). |
| `make lint` | Проверяет формат Java через Spotless и запускает PMD и SpotBugs для основного кода и тестов. |
| `make format` | Применяет форматирование Java через Spotless. |
| `make check-infra` | Проверяет окружение, Compose, маршрутизацию, Caddy и мониторинг. |
| `make check-backend` | Проверяет скрипты CI, миграции, Java, образы, схему и восстановление после отказа БД. |
| `make check-frontend` | Для admin и client выполняет npm ci, проверки API, линт, тесты, сборку и E2E с установкой браузеров Playwright. |
| `make ci` | Последовательно запускает check-infra, check-backend и check-frontend. Нужны Python 3 с PyYAML, Docker, JDK 25, Node.js и npm. |

В PowerShell анализ можно запустить командой `.\gradlew.bat --continue spotlessCheck pmdMain pmdTest spotbugsMain spotbugsTest`.
PMD и SpotBugs сохраняют HTML и XML в `build/reports/pmd/` и `build/reports/spotbugs/`.
`./gradlew check` включает обязательные Spotless, PMD и SpotBugs. В CI отчёты PMD и SpotBugs доступны в артефакте `backend-static-analysis-reports`, результаты JUnit — в `backend-test-reports`, а логи runtime-проверок — в `backend-runtime-smoke-logs`.
Общие правила PMD находятся в `config/pmd/ruleset.xml`, настройки для приложения и тестов — в `main.xml` и `test.xml` в том же каталоге.

Подробное описание проверок — в [документации SRE](docs/operations/README.md#схема-проверки-миграций-в-ci).

## Обновление фронтендов

> **Важно:** делать прямые коммиты в папку `frontend/` (`frontend/admin`, `frontend/client`) **нельзя**. Все изменения кода, документации и `Dockerfile` фронтендов вносятся только в их исходные репозитории и попадают в платформу через `git subtree pull`.

Для каждого изменения фронтенда нужны два PR.

| Приложение | Исходный репозиторий | Путь в платформе |
| --- | --- | --- |
| Админка | [T-practicum/shawarma-business-web](https://github.com/T-practicum/shawarma-business-web) | `frontend/admin` |
| Клиентский сайт | [T-practicum/shawarma-client-web](https://github.com/T-practicum/shawarma-client-web) | `frontend/client` |

1. **PR в исходном репозитории.** Внесите правки в ветке фронтенда и проведите ревью.
   Если фронтенд использует промежуточную ветку, доведите изменения до его `main` по правилам этого репозитория.
   Код, документацию и Dockerfile приложения обновляем в его исходном репозитории.
2. **PR в `shawarma-platform`.** Создайте чистую ветку от актуальной `develop`, импортируйте обновлённый `main`
   нужного фронтенда одной из команд ниже и откройте PR в `develop`. В описании укажите ссылку на первый PR
   и SHA импортированного коммита. Проверьте diff и CI платформы. Для слияния используйте
   **Create a merge commit**, чтобы сохранить служебные коммиты `git subtree` для следующего импорта.

```bash
git subtree pull --prefix=frontend/admin --squash https://github.com/T-practicum/shawarma-business-web.git main
git subtree pull --prefix=frontend/client --squash https://github.com/T-practicum/shawarma-client-web.git main
```

Обычный checkout платформы уже содержит оба импорта. CI и CD берут фронтенды из того же коммита, что и бэкенд.

## CI/CD

- PR в `develop` и `main`, push в эти ветки и ручной запуск запускают CI.
- Infra CI (`infra-lint`) проверяет контракт переменных окружения (`infra/ci/env_contract.py`), оба профиля Compose, настройки шлюза ботов (`check_gateway.py`, `test_bots.py`), все варианты Caddyfile, конфигурацию и правила Prometheus, генерацию конфига Alertmanager, конфиги Loki и Alloy, JSON дашборда логов и сборку образа Grafana.
- Backend CI запускает три независимые параллельные проверки: `backend-lint` (скрипты `infra/ci`, история SQL-миграций, Spotless, PMD, SpotBugs), `backend-tests` (JUnit-тесты приложения и `bots-gateway` с Testcontainers и Liquibase) и `backend-runtime` (сборка runtime-образов через Buildx с кэшем слоёв в GHCR `:buildcache`, проверка truststore MAX в образе шлюза, схемы PostgreSQL, health и восстановления после отказа БД).
- Frontend CI запускает четыре независимые параллельные проверки для админки и клиента: `frontend-admin-checks` и `frontend-client-checks` (API-контракты, lint, модульные тесты, typecheck + production-сборка, проверка Docker-образов с GHCR-кэшем) и отдельно `frontend-admin-e2e` и `frontend-client-e2e` (Playwright E2E в кэшируемом образе `playwright-tools`).
- Перед merge в `main` изменения вручную проверяет `Radma123` или `YaiiFaii`.
- При push в `main` после проверок [CI](.github/workflows/ci.yaml) собирает (переиспользуя `:buildcache` из GHCR) и публикует в GHCR все 10 Docker-образов с тегами `sha-<короткий SHA>` и `latest`, затем вызывает [Ansible](.github/workflows/ansible.yaml) (`--tags deploy_prep`) для синхронизации `/home/deploy/shawarma/production.env` и [CD](.github/workflows/cd.yaml) для выкатки контейнеров. PR, push в `develop` и ручной CI ничего не выкатывают.
- [Tools](.github/workflows/tools.yaml) берёт из GHCR готовые образы Ansible с коллекциями, Terraform с провайдерами и Playwright (Node + Chromium/WebKit) для E2E. Тег зависит от `Dockerfile` и `.dockerignore`, для Terraform также от `versions.tf` и `.terraform.lock.hcl`. Если образ недоступен, workflow собирает его локально и после проверки публикует новый образ (`main` для Ansible/Terraform, `develop`/`main` для Playwright).
- [Ansible](.github/workflows/ansible.yaml) настраивает VPS вручную (`mode: check/apply`, `tags: all/base/docker/deploy_prep`). В автоматическом деплое из `CI` запускается только роль `deploy_prep`: она собирает `/home/deploy/shawarma/production.env` из Infisical и настроек Git. Данные PostgreSQL сохраняются между обновлениями.
- В Environment `production` разрешите только `main` и задайте секреты `INFISICAL_CLIENT_ID` и `INFISICAL_CLIENT_SECRET` (опционально переменную `SSH_KNOWN_HOSTS` с проверенным ключом сервера). См. [первый запуск](docs/operations/runbooks/first-deploy.md).
- Для повторного деплоя или отката на предыдущую версию откройте [CD](.github/workflows/cd.yaml) (`Run workflow` на `main`) и укажите нужный `image_tag` из GHCR (например `sha-abc1234`). При ошибке приложения в коде внесите исправление через новый PR в `main` (Roll Forward).
- CD запускает серверный профиль Spring `prod`; Liquibase применит подключённую prod-миграцию демонстрационных данных при следующем деплое. Она выполнится один раз. Учётные данные из миграции публичны (`dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`, клиент `+79000000001`; пароль `shawarma-dev`) — после проверки смените или отключите их.
- Имя проекта берётся из `name: shawarma-platform` в `compose.server.yaml`. Не переопределяйте его в окружении runner или файле секретов: другое имя создаст отдельные ресурсы, включая том БД. Если стенд уже запущен с другим именем, перед переходом нужно согласовать имя с существующим стендом.
- CD доставляет `compose.server.yaml` и вспомогательные runtime-файлы, проверяет профиль `server`, выполняет `docker compose pull` и `up -d --no-build --wait`. Внешний HTTPS проверяется отдельно. После выкатки выполняется `docker logout ghcr.io` и очистка неиспользуемых образов.
- Caddyfile входит в образ. При изменении конфига прокси пересоздаётся, возможен короткий перерыв запросов. Тома сертификатов сохраняются между обновлениями.
- [Запуск на develop от 15.11.2026](https://github.com/T-practicum/shawarma-platform/actions/runs/43729685151) подтвердил тогдашние проверки миграций, Java, runtime-схемы, health и восстановления БД. Серверный стенд развёрнут.

### Адреса серверного стенда

Серверный стенд развёрнут по HTTPS:

| Компонент | Адрес | Состояние |
|---|---|---|
| API | `https://shawarma.liexer.tech/api/v1/…` | Доступен |
| Swagger | `https://shawarma.liexer.tech/swagger-ui/index.html` | Доступен |
| Readiness | `https://shawarma.liexer.tech/actuator/health/readiness` | Доступен |
| Админка | `https://shawarma.liexer.tech/admin/` | Доступен |
| Клиентский сайт | `https://shawarma.liexer.tech/` | Доступен |
| Grafana | `https://shawarma-grafana.liexer.tech/` | Подключена в `compose.server.yaml` и `Caddyfile` (нужен `GRAFANA_PASSWORD` на сервере) |

### Проверка после деплоя

С внешней машины выполнить:

```bash
curl --fail --show-error --max-time 10 https://shawarma.liexer.tech/actuator/health/readiness
```

`curl` отправляет запрос; `--fail` считает HTTP-ошибку неуспехом, `--show-error` выводит причину ошибки,
`--max-time 10` ограничивает ожидание десятью секундами. Ожидаются HTTP 200 и статус `UP`
с доверенным сертификатом, без отключения проверки TLS через `-k`.
Затем открыть Swagger и выполнить запрос к API через **Try it out**.

Успешные `caddy validate` и запуск контейнера не подтверждают выпуск сертификата и внешнюю доступность.
Для этого нужны корректные DNS, доступный публичный порт 80 для ACME и успешная проверка HTTPS на 443.
CI проверяет конфиг с тестовыми значениями; реальные серверные переменные этой проверкой не охвачены.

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
├── infra/                                  # Проверки CI, локальный запуск, Caddy, мониторинг, логирование, Terraform и Ansible
├── services/
│   └── bots-gateway/                       # Интеграционный шлюз Telegram и MAX (отдельный Spring Boot сервис)
├── frontend/
│   ├── admin/                              # Импорт shawarma-business-web
│   └── client/                             # Импорт shawarma-client-web
├── Dockerfile                              # Multi-stage сборка Java
├── compose.server.yaml                     # Общий стенд с профилями local и server
├── Makefile                                # Управление стендом
├── .env.example                            # Образец переменных без секретов
├── build.gradle                            # Зависимости и задачи Gradle
├── settings.gradle                         # Имя проекта
├── gradle/wrapper/                         # Gradle Wrapper
├── gradlew                                 # Wrapper Linux/macOS
└── gradlew.bat                             # Wrapper Windows
```

## Запуск через Gradle (без Make)

`bootRun` и тесты работают в UTC; при прямом запуске из IDE или JAR задайте `-Duser.timezone=UTC`. Для `bootRun` должен быть уже настроен и запущен PostgreSQL.

| Задача | Windows (PowerShell) | Linux / macOS |
| --- | --- | --- |
| Сборка с проверками | `.\gradlew.bat clean build` | `./gradlew clean build` |
| Запуск приложения | `.\gradlew.bat :bootRun` | `./gradlew :bootRun` |
| [Gateway Telegram и MAX](docs/operations/runbooks/first-deploy.md#подключение-gateway-для-telegram-и-max) | `.\gradlew.bat :services:bots-gateway:bootRun` | `./gradlew :services:bots-gateway:bootRun` |

Сервер по умолчанию доступен на `http://localhost:8080`; запрос к `/` без токена возвращает `401`.

## Swagger UI

Запустите Docker, затем выполните `make init` и `make up` из корня проекта.
После запуска откройте [Swagger UI](http://127.0.0.1:8088/swagger-ui/index.html).
Если используете `make backend`, Swagger доступен на порту `APP_PORT` (по умолчанию `8080`).

Для закрытых запросов выполните `POST /api/v1/business/auth/login`, скопируйте
`access_token` и вставьте его в **Authorize** без слова `Bearer`.
С профилем `dev` можно войти как `dev_vuz_manager` с паролем `shawarma-dev`.

В списке **Select a definition** выберите **Client API** или **Backend API**.
Swagger UI загружает контракты из `docs/api/`, которые Gradle упаковывает в JAR и публикует под `/v3/api-docs/`.
Запросы через **Try it out** отправляются на `/api/v1` того же сервера.

### Создание точки и менеджера

1. Задайте случайный `ADMIN_PASSWORD` в `.env` для локального стенда или в серверном файле окружения и пересоздайте контейнер `app`. При прямом запуске задайте переменную в окружении процесса. При пустом значении админские операции возвращают `401`.
2. В Swagger UI выберите **Backend API**, нажмите **Authorize** и введите секрет в поле `adminPassword`. На сервере открывайте Swagger по HTTPS.
3. Вызовите `POST /api/v1/admin/places`. Возьмите `id` из ответа или возьмите ID существующей точки из `GET /api/v1/business/places`.
4. Вызовите `POST /api/v1/admin/places/{placeId}/managers` с логином, паролем и именем сотрудника. Менеджер входит в веб-интерфейс персонала с этими данными.

## Данные для разработки

При первом запуске с профилем `SPRING_PROFILES_ACTIVE=dev` Liquibase загрузит демонстрационные данные: две точки, сотрудников, меню, модификаторы, клиента и два заказа `ACCEPTED`. Повторный запуск сохраняет изменения в данных. Для тестов, которым нужен исходный набор, используйте отдельную тестовую БД.

- **Сотрудники:** `dev_vuz_cook`, `dev_vuz_manager`, `dev_hub_cook`, `dev_hub_manager`
- **Клиент:** `+79000000001`
- **Общий пароль:** `shawarma-dev` (в БД хранится в Argon2id)

Режим `make frontend` работает с моками MSW и использует демонстрационные данные из README соответствующего фронтенда.

## Договорённости по Git

- `main` — проверенная стабильная версия. `develop` — общая интеграционная ветка.
- `feature/*`, `fix/*`, `docs/*`, `chore/*` — короткие ветки от `develop`. Изменения объединяем через PR с ревью.
- Фронтенд проходит [два PR](#обновление-фронтендов): первый в исходном репозитории, второй импортирует его `main` в `develop` платформы.
- На дедлайны открываем релизный PR `develop` → `main` после проверки и ставим тег `deadline-1`, `deadline-2` или `deadline-3`. Для релизных PR с импортом тоже используем merge commit, чтобы в `main` сохранилась история `git subtree`.

Изменения в общих DTO, API, статусах заказов и миграциях БД требуют предварительного согласования с обеими командами.
