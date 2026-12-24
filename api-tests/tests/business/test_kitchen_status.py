"""Функциональные API-тесты «03. Кухня / Статусы и отмена заказов».

TC-KS-017 и TC-KS-018 не включены в автоматизацию (проверки границы 30 минут).
"""

from itertools import count

import pytest
from conftest import PLACE_ID, OTHER_PLACE_ID, create_order, delete_order, db_sql

STATUS_PATH = "/kitchen/orders/{order_id}/status"
QUEUE_PATH = "/kitchen/orders"
ERROR_FIELDS = ("timestamp", "status", "error", "code", "message", "path")
CANCEL_FIELDS = ("cancelled_at", "cancellation_reason", "cancellation_comment")
TIME_FIELDS = ("cooking_started_at", "ready_at", "completed_at", "cancelled_at")
STANDARD_REASONS = ("OUT_OF_STOCK", "KITCHEN_OVERLOADED", "TECHNICAL_FAILURE")


def patch_status(api, token, order_id, body):
    """PATCH заказа; body=None означает отсутствие JSON-тела запроса."""
    path = STATUS_PATH.format(order_id=order_id)
    if body is None:
        return api("PATCH", path, token=token)
    return api("PATCH", path, token=token, json=body)


def queue(api, token):
    response = api("GET", QUEUE_PATH, token=token, params={"place_id": PLACE_ID})
    assert response.status_code == 200, response.text
    result = response.json()
    assert isinstance(result, list), response.text
    return result


def order_in_queue(api, token, order_id):
    return next((order for order in queue(api, token) if order["order_id"] == order_id), None)


def expect_error(response, status, code):
    assert response.status_code == status, response.text
    result = response.json()
    assert isinstance(result, dict), response.text
    assert result.get("code") == code, response.text
    assert result.get("status") == status, response.text
    assert all(field in result for field in ERROR_FIELDS), result


def expect_success(response, order_id, status):
    assert response.status_code == 200, response.text
    result = response.json()
    assert result["order_id"] == order_id
    assert result["place_id"] == PLACE_ID
    assert result["status"] == status
    return result


def expect_unchanged_active(api, token, order_id, before):
    """Убедиться, что отклонённый запрос не изменил активный заказ."""
    after = order_in_queue(api, token, order_id)
    assert after is not None, f"Заказ {order_id} пропал из активной очереди"
    for key in ("status", *TIME_FIELDS, "cancellation_reason", "cancellation_comment"):
        assert after[key] == before[key], f"Заказ {order_id}: изменилось поле {key}"


def expect_cancelled(api, token, order_id, response, reason, comment=None):
    body = expect_success(response, order_id, "CANCELLED")
    assert body["cancellation_reason"] == reason
    assert body["cancelled_at"] is not None
    assert body["cancellation_comment"] == comment
    assert body["completed_at"] is None
    assert order_in_queue(api, token, order_id) is None
    return body


@pytest.fixture
def make_test_order(allow_changes):
    """Создаёт изолированные тестовые заказы и удаляет их в конце теста.

    create_order(status, age_minutes) — уже имеющийся helper проекта.
    Использование age_minutes гарантирует различное время created_at у заказов.
    """
    created = []
    minutes = count(1)

    def factory(status="ACCEPTED"):
        order_id, customer_name = create_order(status, next(minutes))
        created.append((order_id, customer_name))
        return order_id

    try:
        yield factory
    finally:
        for order_id, customer_name in reversed(created):
            delete_order(order_id, customer_name)


def prepare_ready_at(order_id, minutes_ago):
    """Изменяет ready_at только у созданного тестового заказа."""
    db_sql(f"""
        UPDATE orders
        SET ready_at = NOW() - INTERVAL '{int(minutes_ago)} minutes',
            cooking_started_at = NOW() - INTERVAL '{int(minutes_ago) + 1} minutes'
        WHERE id = {int(order_id)} AND place_id = {int(PLACE_ID)}
          AND status = 'READY';
    """)


# TC-KS-001. Полная обработка заказа (3 основных перехода).
@pytest.mark.smoke
@pytest.mark.regression
def test_KS_001_complete_order_lifecycle(api, cook_token, make_test_order):
    order_id = make_test_order("ACCEPTED")
    before = order_in_queue(api, cook_token, order_id)
    assert before is not None and before["status"] == "ACCEPTED"

    cooking = expect_success(
        patch_status(api, cook_token, order_id, {"status": "COOKING"}),
        order_id, "COOKING",
    )
    assert cooking["cooking_started_at"] is not None
    assert cooking["ready_at"] is None
    assert cooking["completed_at"] is None
    assert cooking["cancelled_at"] is None

    ready = expect_success(
        patch_status(api, cook_token, order_id, {"status": "READY"}),
        order_id, "READY",
    )
    assert ready["ready_at"] is not None
    assert ready["cooking_started_at"] == cooking["cooking_started_at"]
    assert ready["completed_at"] is None
    assert ready["cancelled_at"] is None

    completed = expect_success(
        patch_status(api, cook_token, order_id, {"status": "COMPLETED"}),
        order_id, "COMPLETED",
    )
    assert completed["completed_at"] is not None
    assert completed["cooking_started_at"] == ready["cooking_started_at"]
    assert completed["ready_at"] == ready["ready_at"]
    assert completed["cancelled_at"] is None
    assert order_in_queue(api, cook_token, order_id) is None


# TC-KS-002. Запрет пропуска этапов приготовления.
@pytest.mark.smoke
@pytest.mark.regression
def test_KS_002_skip_cooking_stages_forbidden(api, cook_token, make_test_order):
    for target in ("READY", "COMPLETED"):
        order_id = make_test_order("ACCEPTED")
        before = order_in_queue(api, cook_token, order_id)
        expect_error(patch_status(api, cook_token, order_id, {"status": target}),
                     409, "ORDER_STATUS_TRANSITION_NOT_ALLOWED")
        expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-003. Запрет обратного перехода и повторного статуса.
def test_KS_003_reverse_and_repeated_status(api, cook_token, make_test_order):
    cooking_id = make_test_order("COOKING")
    ready_id = make_test_order("READY")

    for order_id in (cooking_id, ready_id):
        before = order_in_queue(api, cook_token, order_id)
        expect_error(patch_status(api, cook_token, order_id, {"status": "COOKING"}),
                     409, "ORDER_STATUS_TRANSITION_NOT_ALLOWED")
        expect_unchanged_active(api, cook_token, order_id, before)

    before = order_in_queue(api, cook_token, cooking_id)
    expect_error(patch_status(api, cook_token, cooking_id, {"status": "ACCEPTED"}),
                 400, "VALIDATION_ERROR")
    expect_unchanged_active(api, cook_token, cooking_id, before)


# TC-KS-004. Запрет изменения заказа из финального статуса.
@pytest.mark.regression
def test_KS_004_final_status_immutable(api, cook_token, make_test_order):
    completed_id = make_test_order("READY")
    expect_success(patch_status(api, cook_token, completed_id, {"status": "COMPLETED"}),
                   completed_id, "COMPLETED")
    cancelled_id = make_test_order("ACCEPTED")
    expect_cancelled(api, cook_token, cancelled_id,
                     patch_status(api, cook_token, cancelled_id,
                                  {"status": "CANCELLED", "cancellation_reason": "OUT_OF_STOCK"}),
                     "OUT_OF_STOCK")
    for order_id in (completed_id, cancelled_id):
        expect_error(patch_status(api, cook_token, order_id, {"status": "COOKING"}),
                     409, "ORDER_STATUS_TRANSITION_NOT_ALLOWED")
        assert order_in_queue(api, cook_token, order_id) is None


# TC-KS-005. Передача неизвестного статуса.
def test_KS_005_unknown_status(api, cook_token, make_test_order):
    order_id = make_test_order()
    before = order_in_queue(api, cook_token, order_id)
    expect_error(patch_status(api, cook_token, order_id, {"status": "UNKNOWN"}),
                 400, "VALIDATION_ERROR")
    expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-006. Отсутствие обязательного поля status: {} и отсутствие тела.
def test_KS_006_missing_status(api, cook_token, make_test_order):
    order_id = make_test_order()
    before = order_in_queue(api, cook_token, order_id)
    for body in ({}, None):
        expect_error(patch_status(api, cook_token, order_id, body),
                     400, "VALIDATION_ERROR")
        expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-007. Изменение статуса несуществующего заказа.
def test_KS_007_nonexistent_order(api, cook_token):
    order_id = 999999999
    expect_error(patch_status(api, cook_token, order_id, {"status": "COOKING"}),
                 404, "RESOURCE_NOT_FOUND")


# TC-KS-008. Запрет изменения заказа другой точки.
@pytest.mark.regression
def test_KS_008_other_place_forbidden(api, cook_token, make_test_order):
    order_id = make_test_order()
    # Переносится только созданная этим тестом запись.
    db_sql(f"UPDATE orders SET place_id = {int(OTHER_PLACE_ID)} "
           f"WHERE id = {int(order_id)} AND place_id = {int(PLACE_ID)};")
    try:
        expect_error(patch_status(api, cook_token, order_id, {"status": "COOKING"}),
                     403, "ACCESS_DENIED")
    finally:
        # Восстанавливаем точку даже при провале проверки.
        db_sql(f"UPDATE orders SET place_id = {int(PLACE_ID)} "
               f"WHERE id = {int(order_id)} AND place_id = {int(OTHER_PLACE_ID)};")
    unchanged = order_in_queue(api, cook_token, order_id)
    assert unchanged is not None and unchanged["status"] == "ACCEPTED"


# TC-KS-009. Менеджер своей точки может изменять статус.
def test_KS_009_manager_changes_status(api, manager_token, cook_token, make_test_order):
    order_id = make_test_order()
    body = expect_success(
        patch_status(api, manager_token, order_id, {"status": "COOKING"}),
        order_id, "COOKING",
    )
    assert body["cooking_started_at"] is not None
    assert order_in_queue(api, cook_token, order_id)["status"] == "COOKING"


# TC-KS-010. Причина или комментарий отмены запрещены при обычном переходе.
def test_KS_010_cancel_details_for_non_cancel_status(api, cook_token, make_test_order):
    scenarios = [
        ("ACCEPTED", {"status": "COOKING", "cancellation_reason": "OUT_OF_STOCK"}),
        ("COOKING", {"status": "READY", "cancellation_comment": "Лишнее поле"}),
        ("READY", {"status": "COMPLETED", "cancellation_reason": None}),
    ]
    for initial, body in scenarios:
        order_id = make_test_order(initial)
        before = order_in_queue(api, cook_token, order_id)
        expect_error(patch_status(api, cook_token, order_id, body),
                     400, "VALIDATION_ERROR")
        expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-011. Отмена без обязательной причины.
def test_KS_011_cancel_without_reason(api, cook_token, make_test_order):
    order_id = make_test_order()
    before = order_in_queue(api, cook_token, order_id)
    expect_error(patch_status(api, cook_token, order_id, {"status": "CANCELLED"}),
                 400, "VALIDATION_ERROR")
    expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-012. Неизвестная причина отмены.
def test_KS_012_unknown_cancel_reason(api, cook_token, make_test_order):
    order_id = make_test_order()
    before = order_in_queue(api, cook_token, order_id)
    expect_error(patch_status(api, cook_token, order_id,
                              {"status": "CANCELLED", "cancellation_reason": "UNKNOWN"}),
                 400, "VALIDATION_ERROR")
    expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-013. Причина отмены null.
def test_KS_013_null_cancel_reason(api, cook_token, make_test_order):
    order_id = make_test_order()
    before = order_in_queue(api, cook_token, order_id)
    expect_error(patch_status(api, cook_token, order_id,
                              {"status": "CANCELLED", "cancellation_reason": None}),
                 400, "VALIDATION_ERROR")
    expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-014. Три допустимые причины из трёх активных статусов (9 проверок).
@pytest.mark.regression
def test_KS_014_allowed_cancel_reasons(api, cook_token, make_test_order):
    for reason in STANDARD_REASONS:
        for initial in ("ACCEPTED", "COOKING", "READY"):
            order_id = make_test_order(initial)
            before = order_in_queue(api, cook_token, order_id)
            assert before is not None and before["status"] == initial
            response = patch_status(api, cook_token, order_id,
                                    {"status": "CANCELLED", "cancellation_reason": reason})
            cancelled = expect_cancelled(api, cook_token, order_id, response, reason)
            for field in ("cooking_started_at", "ready_at"):
                assert cancelled[field] == before[field], (reason, initial, field)


# TC-KS-015. CLIENT_CANCELLED допустим только из ACCEPTED.
@pytest.mark.regression
def test_KS_015_client_cancelled_only_accepted(api, cook_token, make_test_order):
    accepted_id = make_test_order("ACCEPTED")
    expect_cancelled(api, cook_token, accepted_id,
                     patch_status(api, cook_token, accepted_id,
                                  {"status": "CANCELLED", "cancellation_reason": "CLIENT_CANCELLED"}),
                     "CLIENT_CANCELLED")
    for initial in ("COOKING", "READY"):
        order_id = make_test_order(initial)
        before = order_in_queue(api, cook_token, order_id)
        expect_error(patch_status(api, cook_token, order_id,
                                  {"status": "CANCELLED", "cancellation_reason": "CLIENT_CANCELLED"}),
                     409, "CANCELLATION_NOT_ALLOWED")
        expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-016. CLIENT_NO_SHOW запрещён до истечения 30 минут.
@pytest.mark.regression
def test_KS_016_no_show_too_early(api, cook_token, make_test_order):
    order_id = make_test_order("READY")
    prepare_ready_at(order_id, minutes_ago=10)
    before = order_in_queue(api, cook_token, order_id)
    assert before is not None and before["status"] == "READY"
    expect_error(patch_status(api, cook_token, order_id,
                              {"status": "CANCELLED", "cancellation_reason": "CLIENT_NO_SHOW"}),
                 409, "CANCELLATION_NOT_ALLOWED")
    expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-019. CLIENT_NO_SHOW недопустим из ACCEPTED / COOKING.
def test_KS_019_no_show_wrong_status(api, cook_token, make_test_order):
    for initial in ("ACCEPTED", "COOKING"):
        order_id = make_test_order(initial)
        before = order_in_queue(api, cook_token, order_id)
        expect_error(patch_status(api, cook_token, order_id,
                                  {"status": "CANCELLED", "cancellation_reason": "CLIENT_NO_SHOW"}),
                     409, "CANCELLATION_NOT_ALLOWED")
        expect_unchanged_active(api, cook_token, order_id, before)


# TC-KS-020. Отмена с причиной, но без необязательного комментария.
def test_KS_020_cancel_without_comment(api, cook_token, make_test_order):
    order_id = make_test_order("ACCEPTED")
    response = patch_status(api, cook_token, order_id,
                            {"status": "CANCELLED", "cancellation_reason": "OUT_OF_STOCK"})
    expect_cancelled(api, cook_token, order_id, response, "OUT_OF_STOCK", comment=None)
