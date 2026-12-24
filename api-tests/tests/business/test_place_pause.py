"""Функциональные API-тесты управления паузой точки 1.

Автоматизированы только кейсы Test IT:
  TC-PL-001, TC-PL-002, TC-PL-003,
  TC-PL-006, TC-PL-007.
"""

from datetime import datetime, timedelta, timezone

import pytest
from conftest import OTHER_PLACE_ID, PLACE_ID, db_sql

PAUSE = f"/business/places/{PLACE_ID}/pause"
RESUME = f"/business/places/{PLACE_ID}/resume"
ERROR_FIELDS = ("timestamp", "status", "error", "code", "message", "path")


def current_place_status(place_id=PLACE_ID):
    """Считывает фактическое состояние точки напрямую из PostgreSQL."""
    return str(db_sql(f"SELECT status FROM places WHERE id = {int(place_id)};")).strip()


def current_paused_until(place_id=PLACE_ID):
    """Возвращает строковое представление поля: для сравнения до/после."""
    return str(db_sql(
        f"SELECT COALESCE(paused_until::text, '<NULL>') "
        f"FROM places WHERE id = {int(place_id)};"
    )).strip()


def require_open_window(min_remaining_minutes=21):
    """Пропускает тест вне рабочего окна Уфы, не меняя расписание."""
    eligible = str(db_sql(f"""
        SELECT CASE WHEN status = 'OPEN'
          AND paused_until IS NULL
          AND (NOW() AT TIME ZONE 'Asia/Yekaterinburg')::time >= opening_time
          AND (NOW() AT TIME ZONE 'Asia/Yekaterinburg')::time
                < closing_time - INTERVAL '{int(min_remaining_minutes)} minutes'
          THEN 1 ELSE 0 END
        FROM places WHERE id = {int(PLACE_ID)};
    """)).strip()
    if eligible != "1":
        pytest.skip(
            f"Точка {PLACE_ID} должна быть OPEN без паузы; "
            f"до закрытия требуется > {min_remaining_minutes} минут."
        )


def pause(api, token, body, place_id=PLACE_ID):
    return api("POST", f"/business/places/{place_id}/pause", token=token, json=body)


def resume(api, token):
    return api("POST", RESUME, token=token)


def assert_place(response, status, paused_until_is_null):
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["place_id"] == PLACE_ID, body
    assert body["status"] == status, body
    if paused_until_is_null:
        assert body["paused_until"] is None, body
    else:
        assert body["paused_until"] is not None, body
    return body


def assert_api_error(response, http_status, code):
    assert response.status_code == http_status, response.text
    body = response.json()
    assert isinstance(body, dict), response.text
    assert body.get("status") == http_status, body
    assert body.get("code") == code, body
    for field in ERROR_FIELDS:
        assert field in body, f"Нет поля {field}: {body}"


def assert_paused_until_near(iso_value, before, after, duration_minutes):
    """Сверяет срок с временем запроса (UTC), допуск 10 секунд."""
    parsed = datetime.fromisoformat(iso_value.replace("Z", "+00:00"))
    assert parsed.tzinfo is not None, iso_value
    expected_min = before + timedelta(minutes=duration_minutes, seconds=-10)
    expected_max = after + timedelta(minutes=duration_minutes, seconds=10)
    assert expected_min <= parsed <= expected_max, (
        f"Неверное paused_until={iso_value}; ожидалось "
        f"между {expected_min.isoformat()} и {expected_max.isoformat()}"
    )


def restore_open(api, token):
    """Снимает установленную тестом паузу и подтверждает восстановление."""
    response = resume(api, token)
    assert_place(response, "OPEN", paused_until_is_null=True)
    assert current_place_status() == "OPEN"
    assert current_paused_until() == "<NULL>"


def restore_if_paused(api, token):
    """Не отправляет повторный resume, если точка уже OPEN."""
    if current_place_status() == "PAUSED":
        restore_open(api, token)


# TC-PL-001. Пауза на 20 минут.
@pytest.mark.smoke
@pytest.mark.regression
def test_PL_001_pause_20_minutes(api, manager_token, allow_changes):
    require_open_window()
    attempted = False
    try:
        attempted = True
        before = datetime.now(timezone.utc)
        response = pause(api, manager_token, {"pause_minutes": 20})
        after = datetime.now(timezone.utc)
        data = assert_place(response, "PAUSED", paused_until_is_null=False)
        assert_paused_until_near(data["paused_until"], before, after, 20)
        assert current_place_status() == "PAUSED"
        assert current_paused_until() != "<NULL>"
    finally:
        if attempted:
            restore_if_paused(api, manager_token)


# TC-PL-002. Пауза без времени окончания.
@pytest.mark.regression
def test_PL_002_pause_without_duration(api, manager_token, allow_changes):
    require_open_window()
    attempted = False
    try:
        attempted = True
        response = pause(api, manager_token, {})
        assert_place(response, "PAUSED", paused_until_is_null=True)
        assert current_place_status() == "PAUSED"
        assert current_paused_until() == "<NULL>"
    finally:
        if attempted:
            restore_if_paused(api, manager_token)


# TC-PL-003. Границы и некорректные значения pause_minutes.
def test_PL_003_pause_minutes_validation(api, manager_token, allow_changes):
    require_open_window()
    attempted = False
    try:
        attempted = True
        before = datetime.now(timezone.utc)
        response = pause(api, manager_token, {"pause_minutes": 1})
        after = datetime.now(timezone.utc)
        data = assert_place(response, "PAUSED", paused_until_is_null=False)
        assert_paused_until_near(data["paused_until"], before, after, 1)
    finally:
        if attempted:
            restore_if_paused(api, manager_token)

    for minutes in (0, -1, 1.5, 2147483648):
        assert current_place_status() == "OPEN"
        assert current_paused_until() == "<NULL>"
        response = pause(api, manager_token, {"pause_minutes": minutes})
        assert_api_error(response, 400, "VALIDATION_ERROR")
        assert current_place_status() == "OPEN", f"pause_minutes={minutes}"
        assert current_paused_until() == "<NULL>", f"pause_minutes={minutes}"


# TC-PL-006. Роли, чужая и отсутствующая точка.
@pytest.mark.smoke
@pytest.mark.regression
def test_PL_006_pause_access_control(api, manager_token, cook_token, allow_changes):
    before_status = current_place_status()
    before_until = current_paused_until()
    other_before_status = current_place_status(OTHER_PLACE_ID)
    other_before_until = current_paused_until(OTHER_PLACE_ID)
    assert other_before_status, f"Точка {OTHER_PLACE_ID} отсутствует"

    body = {"pause_minutes": 10}
    response = pause(api, cook_token, body)
    assert_api_error(response, 403, "ACCESS_DENIED")

    response = pause(api, manager_token, body, place_id=OTHER_PLACE_ID)
    assert_api_error(response, 403, "ACCESS_DENIED")

    missing_place_id = int(db_sql("SELECT COALESCE(MAX(id), 0) + 100000 FROM places;"))
    response = pause(api, manager_token, body, place_id=missing_place_id)
    assert_api_error(response, 403, "ACCESS_DENIED")

    assert current_place_status() == before_status
    assert current_paused_until() == before_until
    assert current_place_status(OTHER_PLACE_ID) == other_before_status
    assert current_paused_until(OTHER_PLACE_ID) == other_before_until


# TC-PL-007. Снятие установленной паузы.
@pytest.mark.smoke
@pytest.mark.regression
def test_PL_007_resume_paused_place(api, manager_token, allow_changes):
    require_open_window()
    attempted = False
    try:
        attempted = True
        response = pause(api, manager_token, {})
        assert_place(response, "PAUSED", paused_until_is_null=True)
        assert current_place_status() == "PAUSED"

        response = resume(api, manager_token)
        assert_place(response, "OPEN", paused_until_is_null=True)
        assert current_place_status() == "OPEN"
        assert current_paused_until() == "<NULL>"
    finally:
        if attempted:
            restore_if_paused(api, manager_token)
