.DEFAULT_GOAL := help

# Resolve paths relative to this file, including when invoked with make -f.
PROJECT_DIR := $(dir $(abspath $(lastword $(MAKEFILE_LIST))))
COMPOSE = docker compose --project-directory "$(PROJECT_DIR)" --env-file "$(PROJECT_DIR).env" -f "$(PROJECT_DIR)docker-compose.yaml"

.PHONY: help init build image up down status logs check test run check-stub

help:
	@echo "init        Create local .env (preserves an existing file)"
	@echo "build       Build the Java application and run checks"
	@echo "image       Build the current stub Docker image"
	@echo "up / down   Start / stop stub + PostgreSQL (keeps database data)"
	@echo "status      Show container status"
	@echo "logs        Show the last 100 log lines"
	@echo "check       Validate Compose configuration"
	@echo "test        Run Java tests (requires the project's JDK)"
	@echo "run         Run the Java application"
	@echo "check-stub  Run stub contract checks (requires Python 3)"

init:
	@if [ -e "$(PROJECT_DIR).env" ]; then \
		echo ".env already exists; unchanged."; \
	else \
		(umask 077; set -C; cat "$(PROJECT_DIR).env.example" > "$(PROJECT_DIR).env") && \
		echo "Created .env. Set DB_PASSWORD before starting the stand."; \
	fi

build:
	cd "$(PROJECT_DIR)" && ./gradlew build

image:
	$(COMPOSE) build

up:
	$(COMPOSE) up -d --build --wait --wait-timeout 180
	$(COMPOSE) ps

down:
	$(COMPOSE) down

status:
	$(COMPOSE) ps

logs:
	$(COMPOSE) logs --tail 100

check:
	$(COMPOSE) config --quiet

test:
	cd "$(PROJECT_DIR)" && ./gradlew test

run:
	cd "$(PROJECT_DIR)" && ./gradlew bootRun

check-stub:
	cd "$(PROJECT_DIR)" && python3 -B infra/stub/check_stub.py
