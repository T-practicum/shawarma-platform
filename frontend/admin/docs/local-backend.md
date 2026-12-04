# Локальный стенд с настоящим API

Из корня платформы выполните `make init` и задайте `SPRING_PROFILES_ACTIVE=dev` в `.env`.
`make dev APP=admin` запустит Vite с настоящим API. `make up` поднимет общий
контейнерный стенд с локальным профилем Caddy и админкой на `http://127.0.0.1:8088/admin/`.

## Изолированный стенд

Для совместной проверки фронтенда и бэкенда из одного репозитория подготовлен
отдельный Docker Compose проект `shawarma-web-test` с профилем Spring `dev`.

- Фронтенд: `http://127.0.0.1:5173`.
- Backend: `http://127.0.0.1:8081`.
- Readiness: `http://127.0.0.1:8081/actuator/health/readiness`.
- Swagger: `http://127.0.0.1:8081/swagger-ui/index.html`.
- PostgreSQL: `127.0.0.1:5433`, отдельная БД `shawarma_web_test` и volume
  `shawarma-web-test_postgres_data`.

Существующий стенд на `8080/5432` работает отдельно. Исходники backend не меняются;
образ собирается из текущего checkout платформы.

## Учётные записи

| Точка | Повар | Менеджер |
| --- | --- | --- |
| у Вуза | `dev_vuz_cook` | `dev_vuz_manager` |
| у Т-Хаба | `dev_hub_cook` | `dev_hub_manager` |

Пароль всех dev-сотрудников: `shawarma-dev`. Данные сохраняются в PostgreSQL после
перезагрузки страницы и перезапуска контейнеров. Начальные заказы и меню загружает
Liquibase; повторный запуск не возвращает изменённые заказы в исходное состояние.
Время работы точек рассчитывается сервером в `Asia/Yekaterinburg`.
Начальная дата создания dev-заказов фиксирована в миграции: 15 января 2026.
Поэтому интерфейс показывает большой возраст заказа; новые этапы приготовления
получают текущее серверное время.

## Запуск из PowerShell

Нужен запущенный Docker Desktop с Linux-контейнерами. Все команды ниже выполняются из `frontend/admin` внутри checkout платформы.

Если файл `.env.integration.local` уже есть, используйте его. Для первого
запуска создайте этот файл. Для существующего файла добавьте `SITE_DOMAIN` и
`ACME_EMAIL`, если их ещё нет. Compose подставляет эти переменные при чтении общего файла,
даже когда в этом стенде запускаются только Spring и PostgreSQL.

```dotenv
APP_PORT=8081
SPRING_PROFILES_ACTIVE=dev
DB_PORT=5433
DB_NAME=shawarma_web_test
DB_USER=shawarma_web_test
DB_PASSWORD=ваш-пароль-тестовой-базы
JWT_SECRET=сгенерированный-ключ
SITE_DOMAIN=localhost
ACME_EMAIL=local@example.invalid
REFRESH_COOKIE_SECURE=false
```

Задайте пароль тестовой БД, а ключ для `JWT_SECRET` сгенерируйте командой:

```powershell
$testKeyBytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($testKeyBytes)
[Convert]::ToBase64String($testKeyBytes)
```

Вставьте полученную строку вместо `сгенерированный-ключ`. Файл исключён из Git.
Сохраняйте его для повторного запуска существующей БД; не заменяйте пароль
при каждом старте.

```powershell
$testCompose = 'C:\Program Files\Docker\Docker\resources\cli-plugins\docker-compose.exe'
& $testCompose --project-directory ../.. -f ../../compose.server.yaml --env-file .env.integration.local -p shawarma-web-test up -d --build --wait --wait-timeout 180 app
```

Если Docker Compose доступен как плагин CLI, можно использовать `docker compose`
вместо `& $testCompose`. Локальная JDK для контейнерной сборки не нужна.

Во фронтенде `.env.local` содержит:

```dotenv
VITE_API_BASE_URL=/api/v1
API_PROXY_TARGET=http://127.0.0.1:8081
VITE_ENABLE_MOCKS=false
```

Запустите `npm run dev` с Node.js 24. Запросы `/api/v1` проходят через Vite proxy
к backend. После переключения с демо обновите страницу и войдите dev-логином;
демонстрационные и настоящие сессии хранятся отдельно.

## Состояние и остановка

```powershell
& $testCompose --project-directory ../.. -f ../../compose.server.yaml --env-file .env.integration.local -p shawarma-web-test ps
& $testCompose --project-directory ../.. -f ../../compose.server.yaml --env-file .env.integration.local -p shawarma-web-test logs --tail 100 app
& $testCompose --project-directory ../.. -f ../../compose.server.yaml --env-file .env.integration.local -p shawarma-web-test stop
```

`stop` сохраняет тестовую БД. После остановки фронтенд покажет ошибку связи;
возобновить работу можно командой `up` выше. Демо запускается отдельно через
`npm run dev:demo` и не использует PostgreSQL.
