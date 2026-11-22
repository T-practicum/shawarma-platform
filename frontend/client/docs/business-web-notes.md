# Материалы из бизнес-веба

Источник — `../shawarma-business-web`, локальный HEAD
`16378fd945c8e69e6f02131b4f324a573f922278`, без незакоммиченных изменений
на момент чтения 18 ноября 2026 года. Оригиналы собраны в
[references/business-web](references/business-web/REFERENCE.md).
Документация и выбранные исходники скопированы побайтово; соответствие путей,
размеры и SHA-256 записаны в [import-map.json](references/business-web/import-map.json).

Это справочные материалы существующего бизнес-приложения. Их тексты, настройки,
код и исторические результаты проверок пока не адаптированы к клиентскому вебу.
Здесь сохранена часть репозитория, поэтому команды запуска и тестирования из
его README относятся к исходному бизнес-репозиторию.

Основной дизайн клиентского интерфейса теперь определён в [адаптированном гайдлайне](design-guidelines.md). Документы и токены бизнес-веба ниже остаются исходными материалами для сравнения.

## Дизайн и готовые ресурсы

- [Гайдлайн версии 1.2](references/business-web/docs/design-guidelines.md):
  палитра, типографика, размеры, адаптивность, доступность, состояния форм,
  загрузки и ошибок. Он написан для сотрудников кухни и менеджера.
- [Визуальная памятка PNG](references/business-web/docs/design-reference.png)
  и [редактируемый SVG](references/business-web/docs/design-reference.svg),
  исходные снимки [кухни](references/business-web/docs/screenshots/kitchen.jpg)
  и [мобильной шапки](references/business-web/docs/screenshots/mobile-header.jpg).
- [theme.css](references/business-web/src/app/theme.css): реализация токенов и
  компонентов бизнес-интерфейса; PrimeVue используется в режиме `unstyled`.
- [SVG-заглушки категорий меню](references/business-web/public/images/menu/README.md)
  и JSON-сопоставление `SHAWARMA`, `DRINKS`, `SNACKS`. Они обозначают категорию,
  а не фотографию блюда. API этого снимка не содержит поля фотографии.
- Inter подключён через `@fontsource/inter` с начертаниями 400, 500, 600, 700;
  сохранена [лицензия OFL](references/business-web/public/licenses/inter-OFL.txt).
  Файлы шрифта из зависимостей не переносились.

## Стек и организация

[package.json](references/business-web/package.json) фиксирует Vue 3.5.45,
TypeScript 5.9.3, Vite 7.3.8, Vue Router 4.6.4, Pinia 3.0.4,
Vue Query 5.107.1, PrimeVue 4.5.5, VeeValidate 4.15.1 и Zod 4.6.7.
HTTP-слой — `openapi-fetch` 0.17.0, генерация — `openapi-typescript` 7.13.0,
проверка OpenAPI — Redocly CLI 2.77.0. Проект требует Node.js 24 LTS.
Сохранены настройки Vite, TypeScript, ESLint, Prettier, Vitest, Playwright и CI.
Это зафиксированный стек соседнего приложения, а не принятое решение для нового.

Исходная структура отделяет `app`, бизнес-модули, `shared/api`, `shared/lib` и
`mocks`. [main.ts](references/business-web/src/main.ts) показывает подключение
PrimeVue, Pinia, Vue Query, локальных шрифтов и явного демо-режима.

## Полезные подходы интеграции

| Материал | Что уже решено в бизнес-вебе |
|---|---|
| [client.ts](references/business-web/src/shared/api/client.ts) | Префикс `/api/v1` добавляется один раз; Bearer JWT, timeout и AbortController; проверяются Content-Type, JSON и ожидаемый HTTP-статус; команды не повторяются автоматически |
| [errors.ts](references/business-web/src/shared/api/errors.ts) | Различаются отказ API, сеть, timeout, неверный ответ и неизвестный результат команды; сообщения зависят от контекста |
| [models.ts](references/business-web/src/shared/api/models.ts) и [operations.ts](references/business-web/src/shared/api/operations.ts) | Типы DTO берутся из OpenAPI, полученный JSON отдельно проверяется Zod; проверяются безопасные числовые ID, даты и предметные ограничения |
| [session.ts](references/business-web/src/modules/auth/session.ts) | Токен хранится в `sessionStorage`, учитывается `exp`; demo/live разнесены; поколение сессии защищает от позднего ответа предыдущего пользователя |
| [query.ts](references/business-web/src/app/query.ts) и [main.ts](references/business-web/src/main.ts) | Ключи кэша включают поколение сессии и точку; кэш очищается при выходе; опрос замедляется после ошибок и останавливается при определённых отказах |
| [commandState.ts](references/business-web/src/modules/kitchen/commandState.ts) и [useOrderActions.ts](references/business-web/src/modules/kitchen/useOrderActions.ts) | Защита от повторного действия и сохранение маркера команды с потерянным ответом; состояние уточняется последующим чтением |
| [LoginPage.vue](references/business-web/src/modules/auth/LoginPage.vue) и [CancelOrderDialog.vue](references/business-web/src/modules/kitchen/CancelOrderDialog.vue) | Примеры форм, подписей, ошибок, доступных кнопок и диалога |
| [format.ts](references/business-web/src/shared/lib/format.ts) | Единое форматирование рублей и времени; в исходнике явно закреплены `ru-RU` и `Asia/Yekaterinburg` |
| [описание моков](references/business-web/src/mocks/README.md) | Моки включаются только явно в dev; сеть не подменяется демо после ошибки; описаны управляемые часы и сценарий «команда выполнена, ответ потерян» |

Рядом с примерами сохранены существующие тесты транспорта, сессии, опроса и
восстановления команд. Они служат справочными сценариями и не запускались как
тесты клиентского приложения: полного бизнес-приложения и зависимостей здесь нет.

## Контрактная инфраструктура и границы переноса

В [contracts](references/business-web/contracts/README.md) сохранён полный
исторический снимок API, который использует бизнес-веб: backend commit
`e21dfac39d428e0c516cbe99cb0574eb273256e5`, импорт 11 ноября 2026 года.
Его `source-lock.json`, `upstream` и `patches` оставлены вместе для сохранения
ссылок и контекста. **Текущий контракт для разработки клиентского веба находится
в [docs/api](api/client_api.yaml) и взят непосредственно из текущего backend.**
Два снимка имеют разное происхождение; исторический lock не описывает новый API.

[Скрипты контрактов](references/business-web/scripts/contract.mjs) показывают
проверку хешей, генерацию и проверку воспроизводимости типов. Синхронизация
читает байты выбранного Git-коммита. Поправка внешнего `nullable` у
`KitchenOrder.cancellation_reason` применяется только к временной копии;
её применимость и lock нужно пересматривать при смене источника.
Скрипты здесь справочные: сгенерированные TypeScript-типы и зависимости не
скопированы, запуск `api:sync` в этом каталоге не является настроенным workflow
клиентского приложения.

Сессия, runtime-схемы, тексты ошибок, маршруты и формы исходников рассчитаны
на сотрудников (`employee_id`, `place_id`, `COOK`/`MANAGER`, `/business/auth/me`).
У клиентского API свои DTO, права и сценарии. В частности, перенос проверки
профиля сотрудника нельзя автоматически считать реализацией клиентского входа.
Кухонные интервалы опроса, восстановление команд и настройки времени также
требуют отдельного решения при последующей адаптации.

[Планы](references/business-web/docs/implementation-plan.md),
[интеграция](references/business-web/docs/business-contract-integration-plan.md)
и [прогресс](references/business-web/docs/progress.md) содержат исторические
границы API и результаты проверок; это не подтверждение готовности нового веба.
[local-backend.md](references/business-web/docs/local-backend.md) сохранён как
пример совместного стенда. В нём указан `docker-compose.yaml`, которого нет
в текущем backend checkout: там `compose.app.yml` и `compose.server.yaml`.
Перед использованием команды нужно сверить с текущими файлами бэкенда.
