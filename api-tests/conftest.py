"""Общие настройки, API-запросы и тестовые данные для 16 smoke-тестов."""

import base64
import json
import os
import subprocess
from pathlib import Path
from uuid import uuid4

import pytest
import requests
from dotenv import load_dotenv


# Читаем локальные настройки и при запуске кнопкой в VS Code.
load_dotenv(Path(__file__).parent / ".env.test", override=False)

BASE_URL = os.getenv("SMOKE_BASE_URL", "http://localhost:8080/api/v1").rstrip("/")
PLACE_ID = int(os.getenv("SMOKE_PLACE_ID", "1"))
OTHER_PLACE_ID = int(os.getenv("SMOKE_OTHER_PLACE_ID", "2"))

COOK_USERNAME = os.getenv("SMOKE_COOK_USERNAME", "dev_vuz_cook")
COOK_PASSWORD = os.getenv("SMOKE_COOK_PASSWORD", "shawarma-dev")
MANAGER_USERNAME = os.getenv("SMOKE_MANAGER_USERNAME", "dev_vuz_manager")
MANAGER_PASSWORD = os.getenv("SMOKE_MANAGER_PASSWORD", "shawarma-dev")

# Для локального Docker-проекта, с которым ты уже работала.
DB_CONTAINER = "shawarma-platform-db-1"
DB_NAME = "shawarma"
DB_USER = "shawarma"
MENU_ITEM_ID = 1  # Существующая «Шаурма классическая», доступность не важна


def jwt_data(token):
    """Прочитать JWT payload; подпись этим способом НЕ проверяется."""
    parts = token.split(".")
    assert len(parts) == 3, "JWT должен содержать три части"
    payload = parts[1] + "=" * (-len(parts[1]) % 4)
    return json.loads(base64.urlsafe_b64decode(payload))


@pytest.fixture
def api():
    """Отправляем запрос к Backend, как в Postman."""
    def send(method, path, token=None, **kwargs):
        headers = {"Authorization": f"Bearer {token}"} if token else {}
        return requests.request(
            method, BASE_URL + path, headers=headers, timeout=15, **kwargs
        )
    return send


@pytest.fixture
def cook_token(api):
    response = api("POST", "/business/auth/login", json={
        "username": COOK_USERNAME, "password": COOK_PASSWORD
    })
    assert response.status_code == 200, response.text
    token = response.json().get("access_token")
    assert isinstance(token, str) and token
    return token


@pytest.fixture
def manager_token(api):
    response = api("POST", "/business/auth/login", json={
        "username": MANAGER_USERNAME, "password": MANAGER_PASSWORD
    })
    assert response.status_code == 200, response.text
    token = response.json().get("access_token")
    assert isinstance(token, str) and token
    return token


@pytest.fixture
def allow_changes():
    """Защита: изменяющие тесты разрешены только на локальном стенде."""
    if os.getenv("SMOKE_ALLOW_WRITES") != "1":
        pytest.skip("Изменяющий тест выключен: SMOKE_ALLOW_WRITES=1")
    if BASE_URL not in (
        "http://localhost:8080/api/v1", "http://127.0.0.1:8080/api/v1"
    ) or PLACE_ID != 1:
        pytest.skip("Изменяющие тесты разрешены только для локальной точки 1")


def db_sql(sql):
    """Выполняем SQL через docker exec, т.к. порт Postgres не открыт в Windows."""
    # Используем только для подготовленных тестовых данных и их удаления.
    if os.getenv("SMOKE_ALLOW_WRITES") != "1":
        raise RuntimeError("SQL-изменения запрещены")
    command = [
        "docker", "exec", "-i", DB_CONTAINER, "psql", "-X", "-q", "-t", "-A",
        "-v", "ON_ERROR_STOP=1", "-U", DB_USER, "-d", DB_NAME,
    ]
    try:
        result = subprocess.run(
            command,
            input=sql,
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=True,
        )
    except subprocess.CalledProcessError as error:
        print("Ошибка PostgreSQL:")
        print(error.stderr)
        raise
    return result.stdout.strip()


def create_order(status="ACCEPTED", age_minutes=1):
    """Создаём заказ + позицию с существующим блюдом. Возвращаем ID и имя."""
    assert status in {"ACCEPTED", "COOKING", "READY"}
    assert isinstance(age_minutes, int) and 1 <= age_minutes <= 120
    customer = "AUTOTEST_" + uuid4().hex[:12]

    # Поля времени задаём согласно начальному статусу заказа.
    cooking = "NULL" if status == "ACCEPTED" else "NOW() - INTERVAL '30 seconds'"
    ready = "NOW() - INTERVAL '10 seconds'" if status == "READY" else "NULL"
    query = f"""
    WITH dish AS (
        SELECT id, name, base_price FROM menu_items
        WHERE id = {MENU_ITEM_ID} AND place_id = 1 AND is_archived = false
    ), new_order AS (
        INSERT INTO orders (
            user_id, customer_name, place_id, total_amount, status,
            order_type, created_at, cooking_started_at, ready_at
        )
        SELECT 1, '{customer}', 1, base_price, '{status}', 'PICKUP',
               NOW() - INTERVAL '{age_minutes} minutes', {cooking}, {ready}
        FROM dish
        RETURNING id
    )
    INSERT INTO order_items (
        order_id, menu_item_id, dish_name, base_price,
        quantity, subtotal, modifiers_snapshot
    )
    SELECT new_order.id, dish.id, dish.name, dish.base_price,
           1, dish.base_price, '[]'::jsonb
    FROM new_order CROSS JOIN dish
    RETURNING order_id;
    """
    result = db_sql(query)
    assert result, "Не удалось создать заказ: проверь блюдо №1 и user_id=1"
    return int(result), customer


def delete_order(order_id, customer_name):
    """Удаляет только созданный тестом заказ и его историю статусов."""

    order_id = int(order_id)
    place_id = int(PLACE_ID)

    # Дополнительная проверка, чтобы не удалять обычные заказы.
    assert customer_name.startswith("AUTOTEST_")

    result = db_sql(f"""
        BEGIN;

        DELETE FROM order_status_events
        WHERE order_id = {order_id}
          AND EXISTS (
              SELECT 1
              FROM orders
              WHERE id = {order_id}
                AND customer_name = '{customer_name}'
                AND place_id = {place_id}
          );

        DELETE FROM orders
        WHERE id = {order_id}
          AND customer_name = '{customer_name}'
          AND place_id = {place_id}
        RETURNING id;

        COMMIT;
    """)

@pytest.fixture
def test_order(allow_changes):
    """Каждый тест получает свой заказ ACCEPTED; потом он удаляется."""
    order_id, customer = create_order()
    try:
        yield order_id
    finally:
        delete_order(order_id, customer)


@pytest.fixture
def queue_orders(allow_changes):
    """Подготовим три активных заказа для TC-SM-03."""
    created = []
    try:
        for status, age in [("ACCEPTED", 6), ("COOKING", 4), ("READY", 2)]:
            created.append(create_order(status, age))
        yield [order_id for order_id, _ in created]
    finally:
        for order_id, customer in reversed(created):
            delete_order(order_id, customer)


@pytest.fixture
def temp_dish(api, manager_token, allow_changes):
    """Создаём временное блюдо по API, после теста удаляем через PostgreSQL."""
    name = "AUTOTEST_" + uuid4().hex[:12]
    path = f"/business/places/{PLACE_ID}/menu"
    dish = None
    try:
        response = api("POST", path, token=manager_token, json={
            "name": name, "description": "Для smoke-автотеста",
            "base_price": 250, "category": "SHAWARMA", "cooking_time": 5,
        })
        assert response.status_code == 201, response.text
        dish = response.json()
        assert dish["name"] == name
        assert isinstance(dish["id"], int)
        assert dish["is_archived"] is False
        assert dish["is_available"] is True
        assert float(dish["base_price"]) == 250
        assert response.headers.get("Location"), "Нет заголовка Location"
        yield dish
    finally:
        # Удаляем по уникальному имени и ID (если сервер вернул ID).
        # Очистка выполняется и при падении проверок на этапе подготовки.
        if isinstance(dish, dict) and isinstance(dish.get("id"), int):
            condition = f"id = {dish['id']}"
        else:
            condition = f"name = '{name}'"
        db_sql(f"""
            DELETE FROM menu_items
            WHERE {condition} AND place_id = 1
              AND name LIKE 'AUTOTEST_%';
        """)


@pytest.fixture
def temp_modifier(api, manager_token, temp_dish):
    """Создаём модификатор для теста стоп-листа вместе с временным блюдом."""
    path = f"/business/places/{PLACE_ID}/menu/{temp_dish['id']}/modifiers"
    response = api("POST", path, token=manager_token, json={
        "name": "AUTOTEST соус", "type": "ADDON", "price": 30,
    })
    assert response.status_code == 201, response.text
    modifier = response.json()
    assert modifier["is_available"] is True
    yield temp_dish, modifier
    # Отдельный DELETE не обязателен: модификатор каскадно удалится с блюдом.
