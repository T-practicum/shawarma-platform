.DEFAULT_GOAL := help

# Пути вычисляются от Makefile, в том числе при вызове через make -f.
PROJECT_DIR := $(dir $(abspath $(lastword $(MAKEFILE_LIST))))
LOCAL = python3 "$(PROJECT_DIR)infra/local/dev.py"
# Compose подставляет серверные переменные даже при выключенном профиле server.
LOCAL_ENV = SITE_DOMAIN=127.0.0.1 ACME_EMAIL=local@example.invalid GRAFANA_ROOT_URL=http://127.0.0.1:8089/
COMPOSE = $(LOCAL_ENV) docker compose --project-directory "$(PROJECT_DIR)" --env-file "$(PROJECT_DIR).env" -f "$(PROJECT_DIR)compose.server.yaml" --profile local
export APP

INFRA_CHECKS := check-env check-profiles check-gateway check-routing \
	check-caddy check-prometheus check-alertmanager check-loki check-alloy check-grafana
BACKEND_CHECKS := check-scripts check-migrations lint test check-gateway-image check-runtime
FRONTEND_CHECKS := check-admin check-client

.PHONY: help init backend up frontend dev down logs status build image check format run ci \
	check-infra $(INFRA_CHECKS) check-backend $(BACKEND_CHECKS) check-frontend $(FRONTEND_CHECKS)

# Локальный запуск и диагностика
help:
	@printf '%s\n' \
		'Локальный запуск' \
		'init      Подготовить .env и установить npm-зависимости обоих фронтов на хосте' \
		'backend   Spring Boot на хосте, PostgreSQL и хранилище фото в Docker' \
		'up        Полный стенд в Docker: приложение, БД, фронты, Caddy и мониторинг (8088, Grafana 8089)' \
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
		'check-infra     Проверить инфраструктуру и мониторинг' \
		'check-backend   Проверить миграции, Java и восстановление БД' \
		'check-frontend  Проверить admin и client, включая Playwright' \
		'ci              Запустить все группы CI по порядку' \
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
	$(COMPOSE) down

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

format:
	cd "$(PROJECT_DIR)" && ./gradlew spotlessApply

run:
	cd "$(PROJECT_DIR)" && ./gradlew :bootRun

# CI — порядок групп из .github/workflows/ci.yaml
.NOTPARALLEL:
ci: check-infra check-backend check-frontend

# Infra & Monitoring Lint
check-infra: $(INFRA_CHECKS)

CI_DOMAINS := SITE_DOMAIN=shawarma.example.com ACME_EMAIL=ci@example.com GRAFANA_DOMAIN=grafana.example.com
CI_COMPOSE := $(CI_DOMAINS) GRAFANA_PASSWORD=compose-validation DB_PASSWORD=compose-validation \
	JWT_SECRET=compose-validation docker compose -f "$(PROJECT_DIR)compose.server.yaml"

check-env:
	python3 "$(PROJECT_DIR)infra/ci/env_contract.py"

check-profiles:
	$(CI_COMPOSE) --profile server config --quiet
	$(CI_COMPOSE) --profile local config --quiet

check-gateway:
	$(CI_COMPOSE) --profile '*' config --format json | python3 "$(PROJECT_DIR)infra/ci/check_gateway.py"

check-routing:
	python3 -m unittest discover -s "$(PROJECT_DIR)infra/local" -p test_bots.py

CADDY_SERVER := docker run --rm --network none $(addprefix -e ,$(CI_DOMAINS))
CADDY_VALIDATE := shawarma-caddy:ci caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile

check-caddy:
	docker build -t shawarma-caddy:ci "$(PROJECT_DIR)infra/proxy"
	$(CADDY_SERVER) -e INTEGRATION_GATEWAY_UPSTREAM=bots-gateway:8080 $(CADDY_VALIDATE)
	$(CADDY_SERVER) $(CADDY_VALIDATE)
	docker run --rm --network none $(addprefix -e ,$(LOCAL_ENV)) \
	  -e SITE_SCHEME=http -e SITE_PORT=8088 \
	  -e GRAFANA_SCHEME=http -e GRAFANA_DOMAIN=127.0.0.1 -e GRAFANA_PORT=8089 $(CADDY_VALIDATE)

check-prometheus:
	docker build -t shawarma-prometheus:ci "$(PROJECT_DIR)infra/prometheus"
	docker run --rm --network none --entrypoint /bin/promtool \
	  -v "$(PROJECT_DIR)infra/prometheus/tests:/tests:ro" shawarma-prometheus:ci test rules /tests/bots.yml

check-alertmanager:
	docker build -t shawarma-alertmanager:ci "$(PROJECT_DIR)infra/alertmanager"
	docker run --rm --network none shawarma-alertmanager:ci --validate-only
	docker run --rm --network none \
	  -e GRAFANA_IRM_WEBHOOK_URL=https://oncall.example.invalid/integrations/v1/alertmanager/test/ \
	  -e DMS_WEBHOOK_URL=https://oncall.example.invalid/integrations/v1/alertmanager/test/heartbeat/ \
	  shawarma-alertmanager:ci --validate-only

check-loki:
	docker build -t shawarma-loki:ci "$(PROJECT_DIR)infra/logging/loki"
	docker run --rm --network none shawarma-loki:ci -config.file=/etc/loki/loki.yaml -verify-config=true

check-alloy:
	docker build -t shawarma-alloy:ci "$(PROJECT_DIR)infra/logging/alloy"
	docker run --rm --network none -e PLATFORM_PROJECT=shawarma-platform shawarma-alloy:ci validate /etc/alloy/config.alloy

check-grafana:
	python3 -m json.tool "$(PROJECT_DIR)infra/grafana/dashboards/shawarma-logs.json" >/dev/null
	docker build -t shawarma-grafana:ci "$(PROJECT_DIR)infra/grafana"

# Backend Lint & Migration Check
check-backend: $(BACKEND_CHECKS)

check-scripts:
	cd "$(PROJECT_DIR)" && python3 -m unittest discover -s infra/ci

check-migrations:
	python3 "$(PROJECT_DIR)infra/ci/migrations.py"

lint:
	cd "$(PROJECT_DIR)" && ./gradlew --no-daemon --continue spotlessCheck \
	  :services:bots-gateway:spotlessCheck pmdMain pmdTest spotbugsMain spotbugsTest

# Backend Unit & Integration Tests
test:
	cd "$(PROJECT_DIR)" && ./gradlew --no-daemon --continue test :services:bots-gateway:test

# Backend Runtime & DB Recovery Smoke
check-gateway-image:
	cd "$(PROJECT_DIR)" && docker build -t shawarma-gateway:ci -f services/bots-gateway/Dockerfile .
	docker run --rm --network none --entrypoint keytool shawarma-gateway:ci \
	  -list -keystore /app/max-cacerts -storepass changeit -alias max-russian-trusted-root

check-runtime:
	python3 "$(PROJECT_DIR)infra/ci/checks.py" --runtime-only

# Frontend Lint & E2E
check-frontend: $(FRONTEND_CHECKS)

check-admin check-client:
	cd "$(PROJECT_DIR)frontend/$(@:check-%=%)" && \
	  npm ci && \
	  $(if $(filter check-admin,$@),npm run api:test &&) \
	  npm run api:lint && npm run api:check && npm run lint && npm run typecheck && npm test && \
	  $(if $(filter check-admin,$@),VITE_API_BASE_URL=/api/v1 npm run build -- --base=/admin/,npm run build) && \
	  docker build . && \
	  npx playwright install chromium $(if $(filter check-client,$@),webkit) && \
	  npm run test:e2e
