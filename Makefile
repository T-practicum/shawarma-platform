.DEFAULT_GOAL := help

# Пути вычисляются от Makefile, в том числе при вызове через make -f.
PROJECT_DIR := $(dir $(abspath $(lastword $(MAKEFILE_LIST))))
LOCAL = python3 "$(PROJECT_DIR)infra/local/dev.py"
export APP

.PHONY: help init backend up frontend dev down logs status test ci

help:
	@printf '%s\n' \
		'init      Подготовить .env и установить зависимости обоих фронтов' \
		'backend   Запустить Spring Boot напрямую, PostgreSQL — в Docker' \
		'up        Запустить полный стенд в Docker на http://127.0.0.1:8088' \
		'frontend  Запустить Vite с моками (APP=admin или APP=client для одного фронта)' \
		'dev       Запустить backend и Vite с данными из API (также поддерживает APP)' \
		'down      Остановить контейнеры с сохранением данных БД' \
		'' \
		'Проверки и диагностика' \
		'test      Запустить Java-тесты' \
		'ci        Выполнить локальные проверки CI' \
		'status    Показать состояние контейнеров' \
		'logs      Показать последние логи контейнеров'

init:
	$(LOCAL) init
	cd "$(PROJECT_DIR)frontend/admin" && npm ci
	cd "$(PROJECT_DIR)frontend/client" && npm ci

backend up frontend dev down logs status:
	$(LOCAL) $@

test:
	cd "$(PROJECT_DIR)" && ./gradlew test

ci:
	python3 "$(PROJECT_DIR)infra/ci/checks.py"
