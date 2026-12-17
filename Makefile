.DEFAULT_GOAL := help

# Пути вычисляются от Makefile, в том числе при вызове через make -f.
PROJECT_DIR := $(dir $(abspath $(lastword $(MAKEFILE_LIST))))
LOCAL = python3 "$(PROJECT_DIR)infra/local/dev.py"
# Compose подставляет серверные переменные даже при выключенном профиле server.
LOCAL_ENV = SITE_DOMAIN=127.0.0.1 ACME_EMAIL=local@example.invalid GRAFANA_ROOT_URL=http://127.0.0.1:8089/
COMPOSE = $(LOCAL_ENV) docker compose --project-directory "$(PROJECT_DIR)" --env-file "$(PROJECT_DIR).env" -f "$(PROJECT_DIR)compose.server.yaml" --profile local
export APP

.PHONY: traffic traffic-stop traffic-logs spike spike-stop spike-logs
traffic:
	$(COMPOSE) up -d --build traffic

traffic-stop:
	$(COMPOSE) stop traffic

traffic-logs:
	$(COMPOSE) logs --tail 20 -f traffic

spike:
	$(COMPOSE) --profile spike up -d --build --no-deps traffic-spike

spike-stop:
	$(COMPOSE) --profile spike stop traffic-spike

spike-logs:
	$(COMPOSE) --profile spike logs -f traffic-spike

.PHONY: help init backend up frontend dev down logs status build image check test lint format run ci

help:
	@printf '%s\n' \
		'Локальный запуск' \
		'init      Подготовить .env и установить npm-зависимости обоих фронтов на хосте' \
		'backend   Spring Boot на хосте, PostgreSQL и хранилище фото в Docker' \
		'up        Полный стенд в Docker: приложение, БД, фронты, Caddy и мониторинг (8088, Grafana 8089)' \
		'traffic   Запустить фоновый трафик (входит в up)' \
		'traffic-stop / traffic-logs  Остановить фон / показать статистику' \
		'spike     На запущенном стенде дать до 30 запросов/с на 3 минуты' \
		'spike-stop  Досрочно остановить нагрузку' \
		'spike-logs  Показать нагрузку и статус HighApiRequestRate' \
		'frontend  Vite на хосте с моками MSW, без Spring Boot и PostgreSQL' \
		'dev       Spring Boot и Vite на хосте, PostgreSQL и хранилище фото в Docker' \
		'run       Только Spring Boot на хосте через Gradle, нужна доступная PostgreSQL' \
		'down      Остановить контейнеры с сохранением данных и фотографий' \
		'          Для frontend и dev можно выбрать один фронт через APP=admin или APP=client' \
		'' \
		'Проверки и диагностика' \
		'build     Собрать Java-приложение и выполнить проверки Gradle' \
		'image     Собрать Docker-образ Java-приложения' \
		'check     Проверить конфигурацию локального Compose' \
		'test      Запустить Java-тесты' \
		'lint      Проверить форматирование и запустить статический анализ Java' \
		'format    Применить форматирование Java через Spotless' \
		'ci        Выполнить локальные проверки CI' \
		'status    Показать состояние контейнеров' \
		'logs      Показать последние логи контейнеров'

init:
	python3 "$(PROJECT_DIR)infra/local/init_env.py"
	cd "$(PROJECT_DIR)frontend/admin" && npm ci
	cd "$(PROJECT_DIR)frontend/client" && npm ci

backend dev:
	$(LOCAL_ENV) $(LOCAL) $@

frontend:
	$(LOCAL) $@

up:
	$(COMPOSE) up -d --build --wait --wait-timeout 180
	@printf '%s\n' 'Клиентский сайт: http://127.0.0.1:8088/' 'Админка: http://127.0.0.1:8088/admin/' 'Grafana: http://127.0.0.1:8089/'

down:
	$(COMPOSE) --profile spike down

logs:
	$(COMPOSE) logs --tail 100

status:
	$(COMPOSE) ps

build:
	cd "$(PROJECT_DIR)" && ./gradlew build

image:
	$(COMPOSE) build app

check:
	$(COMPOSE) config --quiet

test:
	cd "$(PROJECT_DIR)" && ./gradlew test

lint:
	cd "$(PROJECT_DIR)" && ./gradlew --continue spotlessCheck pmdMain pmdTest spotbugsMain spotbugsTest

format:
	cd "$(PROJECT_DIR)" && ./gradlew spotlessApply

run:
	cd "$(PROJECT_DIR)" && ./gradlew :bootRun

ci:
	python3 "$(PROJECT_DIR)infra/ci/checks.py"
