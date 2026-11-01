#Дедлайн 1

| Требование | Результат |
|---|---|
| Способ запуска, PostgreSQL, окружение | backend-contract.md; Docker Compose, PostgreSQL 17 |
| .env.example без секретов | sre/.env.example с демонстрационным паролем; .env исключён локальным .gitignore |
| Краткая инструкция запуска | README.md: чистая машина, запуск, остановка, диагностика |
| Порты и будущие health-эндпоинты | backend-contract.md: 8080/5432, liveness/readiness/health |
| Compose с БД и заглушкой | compose.yaml и stub/; конфигурация проверена, полный запуск требует доступного Docker Engine |
| Bash-команды и скрипты | start.sh и stop.sh; дополнительно stand.ps1 для Windows |
| Самостоятельное развёртывание | README.md; есть команды SQL-проверки и проверки отказа БД |
| Схема компонентов | architecture.md, Mermaid и текстовое описание |

