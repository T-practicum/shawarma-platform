# Состояние реальной интеграции

18 ноября 2026 года. Отдельный backend/PostgreSQL и production-клиент через Nginx запущены. Реальный API smoke, браузерный путь до выданного заказа и проверка маршрутов/кеширования **пройдены**. Текущие результаты и пределы приёмки — в [progress.md](progress.md).

Стенд использует Docker Desktop 4.98, Engine 29.9.2 и контекст `desktop-linux`; установленная локально Java 25 не нужна для запуска образа. На этой машине команда `docker compose` не зарегистрирована, но standalone Compose executable присутствует в `C:\Program Files\Docker\Docker\resources\cli-plugins\docker-compose.exe`. Helpers поддерживают прямой вызов этого файла без изменения Docker config.

Основной агент запустил отдельный `shawarma-client-integration` и выполнил `smoke.mjs --kitchen` на `http://127.0.0.1:18080/api/v1`. Отчёт `artifacts/integration-smoke.json`: `passed: true`, 30 HTTP-запросов, все 14 клиентских операций, заказ №3 и последовательность `COOKING → READY → COMPLETED`, прочитанная клиентом после каждого перехода. Прогон завершён 18 ноября 2026 в 16:13:13 UTC. Соседние backend-исходники и общие БД не изменялись.

У подготовленных helpers прошли Node syntax check, ESLint и разбор PowerShell AST без ошибок. Compose YAML разобран `js-yaml`, проверены отдельное имя проекта и привязка loopback-порта. Реальный smoke выполнен на свежем изолированном аккаунте; повторяемые временные/граничные сценарии ещё не приняты.

## Подготовленные файлы и запуск

- [compose.integration.yml](../compose.integration.yml) использует отдельный проект `shawarma-client-integration`, отдельный том PostgreSQL и только loopback-порт `18080`. Backend build context читается из `../shawarma-platform`; исходники не меняются.
- [stand.ps1](../scripts/integration/stand.ps1) создаёт отдельные случайные локальные credentials в игнорируемом `.env.integration.local`, запускает/останавливает этот проект и явно сбрасывает только его том. Обычный повтор `up` не сбрасывает fixtures; свежая БД требует `reset` и нового `up`.
- [smoke.mjs](../scripts/integration/smoke.mjs) проверяет compose-принадлежность сервера и фиксированный локальный URL до любых мутаций, регистрирует уникального клиента и проходит каталог, опции, корзину, количество, удаление/очистку, оформление, active/latest и чтение по ID. Ни один POST не повторяется автоматически. Отчёт без токенов/паролей/телефона записывается в `artifacts/integration-smoke.json`.

В PowerShell из корня клиента, после доступности Docker Engine:

```powershell
./scripts/integration/stand.ps1 init
./scripts/integration/stand.ps1 up
node scripts/integration/smoke.mjs
node scripts/integration/smoke.mjs --kitchen
./scripts/integration/stand.ps1 stop
```

`--kitchen` использует dev-сотрудника только проверенного изолированного compose-проекта и проводит заказ через `COOKING → READY → COMPLETED`, затем перечитывает результат клиентом. Чтобы полностью пересоздать данные этого стенда, отдельно выполните `./scripts/integration/stand.ps1 reset` и `up`. Не применяйте reset к общему dev/production-окружению.

На Windows helpers автоматически используют существующий executable Docker Desktop, если он найден по указанному выше пути; на других системах используется `docker compose`. Для явного выбора другого standalone Compose задайте `CLIENT_INTEGRATION_COMPOSE_BIN` абсолютным путём к executable. Настройки Docker не редактируются.

Vite proxy указывает на `http://127.0.0.1:18080`. Браузерный защищённый поток принят отдельно от HTTP smoke на production-клиенте через `18081`: новый аккаунт, явное добавление, оформление, reload и кухонные переходы до выдачи. Второй реальный заказ отменён кухней: клиент показывает причину, комментарий и метку отмены, сохраняет статус после reload и отображает последний заказ без дубликата.

## Production-сборка клиента на локальном стенде

[compose.preview.yml](../compose.preview.yml) создаёт отдельный проект `shawarma-client-preview`, собирает существующий [Dockerfile](../Dockerfile), публикует Nginx на `127.0.0.1:18081` и подключается к уже созданной внешней сети `shawarma-client-integration_default`. Переменная `API_UPSTREAM=shawarma-client-integration-app-1:8080` соответствует [Nginx template](../infra/nginx/default.conf.template): `/api/` проксируется в backend, а SPA и hashed assets обслуживаются клиентским контейнером.

[verify-preview.mjs](../scripts/integration/verify-preview.mjs) выполняет только GET на фиксированном loopback-origin `18081`. Проверка пройдена: пять прямых маршрутов и перепроверка HTML, immutable-кеш hashed JS/CSS, gzip JS, три настоящих `404` отсутствующих assets и сохранение JSON/статуса backend-ошибки. Отчёт — `artifacts/preview-verification.json`. Это не заменяет HTTPS и выпуск на публичном адресе, тест старой вкладки после deploy/rollback или пользовательскую приёмку.

[client-live.spec.ts](../tests/integration/client-live.spec.ts) проверяет принадлежность backend отдельному Compose-проекту и проходит интерфейс мобильного Vue-клиента без моков. Команда — `npm run test:e2e:live`, конфигурация — [playwright.live.config.ts](../playwright.live.config.ts). Реальные HTTP-запросы кухни выполняются только в этом проверенном изолированном стенде. Снимки и traces сохраняются в игнорируемом `artifacts/live-test-results`.

```powershell
# Обычная команда; при отсутствии регистрации Docker Compose используйте standalone executable из раздела выше.
docker compose -p shawarma-client-preview -f compose.preview.yml up -d --build --wait
node scripts/integration/verify-preview.mjs
```

## Незакрытые зависимости приёмки

Текущие dev-данные задают реальные часы точек. Статус пересчитывается сервером; новая БД и seed `OPEN` не делают оформление независимым от часа запуска. Smoke выбирает реально открытую точку и завершится ошибкой, если её нет. Управляемый `Clock` в отдельном тестовом профиле для оформления, расписания и валидации временных сценариев — отдельная серверная задача; этот стенд не имитирует её выполнение. Требуются повторяемые прогоны ночью и на границах расписания.

В текущем контракте отсутствует серверная идемпотентность/корреляция попытки оформления. После сохранения заказа возможна ошибка повторного чтения для ответа. Frontend сохраняет `unknown` и предотвращает автоматический дубль, но самостоятельное достоверное разрешение конкретной попытки остаётся обязательной зависимостью полноценного выпуска из [плана 1.2](implementation-plan.md). Предложения и критерии описаны в [серверных задачах](backend-release-tasks.md).

Реальный API smoke, браузерный путь и production-preview пройдены. Allowlist отказов до commit с управляемыми серверными сбоями, Clock и серверное разрешение попытки остаются отдельными пунктами приёмки. Проверки с моками относятся к поведению frontend и не закрывают эти зависимости.
