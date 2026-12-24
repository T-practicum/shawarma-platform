"""02. Кухня / Очередь заказов

Test IT: TC-KQ-001, 002, 004–011.
TC-KQ-003 (пустая очередь) и TC-KQ-012 (просроченный JWT)
пока остаются для ручного тестирования.

"""
import pytest
from datetime import datetime
from decimal import Decimal

from conftest import (
    OTHER_PLACE_ID,
    PLACE_ID,
    create_order,
    db_sql,
    delete_order,
)


ACTIVE_STATUSES = {"ACCEPTED", "COOKING", "READY"}
QUEUE_PATH = "/kitchen/orders"


def get_queue(api, token, **extra_params):
    """Получить очередь своей точки с дополнительными Query-параметрами."""
    return api(
        "GET", QUEUE_PATH,
        token=token,
        params={"place_id": PLACE_ID, **extra_params},
    )


def assert_error_response(response, status, code):
    assert response.status_code == status, response.text
    body = response.json()
    assert isinstance(body, dict), response.text
    assert body.get("code") == code, response.text
    for field in ("timestamp", "status", "error", "message", "path"):
        assert field in body, f"В ответе об ошибке отсутствует поле {field}: {body}"
    assert body["status"] == status
    assert "orders" not in body, "Ошибка не должна раскрывать содержимое очереди"


def assert_kitchen_order(order):
    """Проверить минимальную структуру заказа."""
    for key in (
        "order_id", "place_id", "status", "created_at", "items",
        "total_amount", "customer_name", "order_type",
    ):
        assert key in order, f"В заказе отсутствует поле {key}: {order}"
    assert isinstance(order["order_id"], int)
    assert isinstance(order["items"], list)
    assert isinstance(order["created_at"], str)
    assert order["items"], "У заказа должен быть хотя бы один снимок позиции"


# TC-KQ-001 — Получение активной очереди кухни.
@pytest.mark.smoke
@pytest.mark.regression
def test_KQ_001_active_kitchen_queue(api, cook_token, queue_orders):
    response = get_queue(api, cook_token)
    assert response.status_code == 200, response.text

    orders = response.json()
    assert isinstance(orders, list) and orders, response.text
    assert set(queue_orders).issubset({order["order_id"] for order in orders})

    for order in orders:
        assert_kitchen_order(order)
        assert order["place_id"] == PLACE_ID
        assert order["status"] in ACTIVE_STATUSES

    # created_at по возрастанию: самые старые заказы идут первыми.
    timestamps = [
        datetime.fromisoformat(order["created_at"].replace("Z", "+00:00"))
        for order in orders
    ]
    assert timestamps == sorted(timestamps), "Заказы отсортированы не по created_at ASC"


# TC-KQ-002 — Фильтрация очереди по активным статусам.
@pytest.mark.regression
def test_KQ_002_filter_by_active_status(api, cook_token, queue_orders):
    # queue_orders создаёт по одному заказу ACCEPTED, COOKING и READY.
    created = dict(zip(("ACCEPTED", "COOKING", "READY"), queue_orders))

    for status, expected_order_id in created.items():
        response = get_queue(api, cook_token, status=status)
        assert response.status_code == 200, f"Статус {status}: {response.text}"

        orders = response.json()
        assert isinstance(orders, list), response.text
        assert expected_order_id in {order["order_id"] for order in orders}, (
            f"Заказ {expected_order_id} со статусом {status} не найден"
        )
        assert all(order["status"] == status for order in orders), (
            f"Фильтр status={status} вернул заказы с другими статусами"
        )
        assert all(order["place_id"] == PLACE_ID for order in orders)


# TC-KQ-003 — Получение пустой очереди: пока ручной тест.


# TC-KQ-004 — Запрос очереди без обязательного place_id.
def test_KQ_004_missing_place_id(api, cook_token):
    response = api("GET", QUEUE_PATH, token=cook_token)
    assert_error_response(response, 400, "VALIDATION_ERROR")


# TC-KQ-005 — Попытка получить очередь другой точки.
@pytest.mark.smoke
@pytest.mark.regression
def test_KQ_005_other_place_forbidden(api, cook_token):
    response = api(
        "GET", QUEUE_PATH,
        token=cook_token,
        params={"place_id": OTHER_PLACE_ID},
    )
    assert_error_response(response, 403, "ACCESS_DENIED")


# TC-KQ-006 — Получение очереди менеджером своей точки.
@pytest.mark.regression
def test_KQ_006_manager_gets_own_queue(api, manager_token, queue_orders):
    response = get_queue(api, manager_token)
    assert response.status_code == 200, response.text

    orders = response.json()
    assert isinstance(orders, list), response.text
    assert set(queue_orders).issubset({order["order_id"] for order in orders})
    for order in orders:
        assert_kitchen_order(order)
        assert order["place_id"] == PLACE_ID
        assert order["status"] in ACTIVE_STATUSES


# TC-KQ-007 — Проверка состава и снимков позиций заказа.
@pytest.mark.regression
def test_KQ_007_order_items_snapshot(api, cook_token, test_order):
    # Изменяем ТОЛЬКО позицию временного заказа, созданного фикстурой test_order.
    # Дополняем её снимком модификатора и согласованной стоимостью.
    modifier_snapshot = '[{"type":"ADDON","name":"Автотест соус","price":30}]'
    db_sql(f"""
        UPDATE order_items
        SET modifiers_snapshot = '{modifier_snapshot}'::jsonb,
            subtotal = base_price + 30
        WHERE order_id = {int(test_order)};
        UPDATE orders
        SET total_amount = (
            SELECT SUM(subtotal) FROM order_items
            WHERE order_id = {int(test_order)}
        )
        WHERE id = {int(test_order)} AND place_id = {int(PLACE_ID)};
    """)

    response = get_queue(api, cook_token)
    assert response.status_code == 200, response.text
    orders = response.json()
    order = next((o for o in orders if o["order_id"] == test_order), None)
    assert order is not None, f"Тестовый заказ {test_order} отсутствует в очереди"
    assert_kitchen_order(order)
    assert order["place_id"] == PLACE_ID
    assert order["status"] == "ACCEPTED"
    assert isinstance(order["customer_name"], str) and order["customer_name"].startswith("AUTOTEST_")

    item = order["items"][0]
    for field in ("dish_name", "base_price", "quantity", "subtotal", "modifiers_snapshot"):
        assert field in item, f"В снимке позиции отсутствует поле {field}"
    assert item["quantity"] == 1
    assert isinstance(item["dish_name"], str) and item["dish_name"]
    assert Decimal(str(item["subtotal"])) == Decimal(str(item["base_price"])) + 30
    assert Decimal(str(order["total_amount"])) == Decimal(str(item["subtotal"]))

    modifiers = item["modifiers_snapshot"]
    assert isinstance(modifiers, list) and len(modifiers) == 1
    assert modifiers[0]["type"] == "ADDON"
    assert modifiers[0]["name"] == "Автотест соус"
    assert Decimal(str(modifiers[0]["price"])) == 30


# TC-KQ-008 — Завершённые и отменённые заказы не попадают в активную очередь.
def test_KQ_008_completed_cancelled_absent(api, cook_token, allow_changes):
    created = []
    try:
        for status, age in (("ACCEPTED", 8), ("ACCEPTED", 7), ("ACCEPTED", 6)):
            created.append(create_order(status, age))
        active_id, completed_id, cancelled_id = [item[0] for item in created]

        # Меняем статусы только специально созданных тестовых заказов.
        db_sql(f"""
            UPDATE orders
            SET status = 'COMPLETED',
                cooking_started_at = NOW() - INTERVAL '30 seconds',
                ready_at = NOW() - INTERVAL '20 seconds',
                completed_at = NOW() - INTERVAL '10 seconds'
            WHERE id = {int(completed_id)} AND place_id = {int(PLACE_ID)};
            UPDATE orders
            SET status = 'CANCELLED',
                cancelled_at = NOW(),
                cancellation_reason = 'OUT_OF_STOCK'
            WHERE id = {int(cancelled_id)} AND place_id = {int(PLACE_ID)};
        """)

        response = get_queue(api, cook_token)
        assert response.status_code == 200, response.text
        orders = response.json()
        assert isinstance(orders, list), response.text
        ids = {order["order_id"] for order in orders}
        assert active_id in ids, "Активный тестовый заказ не найден"
        assert completed_id not in ids, "Завершённый заказ попал в очередь"
        assert cancelled_id not in ids, "Отменённый заказ попал в очередь"
        assert all(order["status"] in ACTIVE_STATUSES for order in orders)
        assert all(order["place_id"] == PLACE_ID for order in orders)
    finally:
        for order_id, customer in reversed(created):
            delete_order(order_id, customer)


# TC-KQ-009 — Фильтрация по недопустимому статусу.
def test_KQ_009_invalid_status_filter(api, cook_token):
    response = get_queue(api, cook_token, status="UNKNOWN")
    assert_error_response(response, 400, "VALIDATION_ERROR")


# TC-KQ-010 — Запрет просмотра очереди без JWT.
@pytest.mark.smoke
@pytest.mark.regression
def test_KQ_010_queue_without_jwt(api):
    response = api("GET", QUEUE_PATH, params={"place_id": PLACE_ID})
    assert_error_response(response, 401, "AUTHENTICATION_FAILED")


# TC-KQ-011 — Запрет просмотра очереди с некорректным JWT.
@pytest.mark.regression
def test_KQ_011_queue_invalid_jwt(api):
    response = api(
        "GET", QUEUE_PATH,
        token="invalid_token_123",
        params={"place_id": PLACE_ID},
    )
    assert_error_response(response, 401, "AUTHENTICATION_FAILED")


# TC-KQ-012 — Просроченный JWT: пока ручной тест.
