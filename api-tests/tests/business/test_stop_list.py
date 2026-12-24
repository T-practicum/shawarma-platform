"""Функциональные API-тесты «04. Бизнес-контур / Стоп-лист».
"""

from uuid import uuid4

import pytest

from conftest import OTHER_PLACE_ID, PLACE_ID, db_sql

STOP_LIST = "/business/places/{place_id}/stop-list"
MENU = "/business/places/{place_id}/menu"
ERROR_FIELDS = ("timestamp", "status", "error", "code", "message", "path")


def stop_list(api, token, items, place_id=PLACE_ID):
    """Обновление стоп-листа. items — готовый JSON-массив элементов."""
    return api(
        "POST", STOP_LIST.format(place_id=place_id),
        token=token, json={"items": items},
    )


def item(object_id, item_type="MENU_ITEM", available=False):
    return {"id": object_id, "type": item_type, "is_available": available}


def assert_success(response, expected_items, place_id=PLACE_ID):
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["place_id"] == place_id
    assert body.get("updated_at"), "В ответе нет updated_at"
    assert isinstance(body.get("items"), list), body
    assert len(body["items"]) == len(expected_items), body
    actual = {(row["type"], row["id"]): row for row in body["items"]}
    for expected in expected_items:
        key = (expected["type"], expected["id"])
        assert key in actual, f"Элемент {key} отсутствует в ответе"
        assert actual[key]["is_available"] is expected["is_available"]
    return body


def assert_error(response, status, code):
    assert response.status_code == status, response.text
    body = response.json()
    assert isinstance(body, dict), response.text
    assert body.get("status") == status, body
    assert body.get("code") == code, body
    for field in ERROR_FIELDS:
        assert field in body, f"Нет поля {field}: {body}"


def managed_menu(api, manager_token):
    response = api(
        "GET", MENU.format(place_id=PLACE_ID), token=manager_token,
    )
    assert response.status_code == 200, response.text
    data = response.json()
    assert isinstance(data, list), response.text
    return data


def dish_in_menu(api, manager_token, dish_id):
    return next(
        (dish for dish in managed_menu(api, manager_token)
         if dish["id"] == dish_id),
        None,
    )


def modifier_in_menu(api, manager_token, dish_id, modifier_id):
    dish = dish_in_menu(api, manager_token, dish_id)
    assert dish is not None, f"Блюдо {dish_id} не найдено"
    modifier = next(
        (row for row in dish["modifiers"] if row["id"] == modifier_id),
        None,
    )
    assert modifier is not None, f"Модификатор {modifier_id} не найден"
    return modifier


def assert_dish_available(api, manager_token, dish_id, available, archived=None):
    dish = dish_in_menu(api, manager_token, dish_id)
    assert dish is not None, f"Блюдо {dish_id} не найдено"
    assert dish["is_available"] is available, dish
    if archived is not None:
        assert dish["is_archived"] is archived, dish
    return dish


def assert_modifier_available(api, manager_token, dish_id, modifier_id, available):
    modifier = modifier_in_menu(api, manager_token, dish_id, modifier_id)
    assert modifier["is_available"] is available, modifier


def assert_unchanged(api, manager_token, dish_id, dish_before, modifier_id=None, modifier_before=None):
    """Проверяем, что ошибочный пакет ничего не изменил."""
    now = dish_in_menu(api, manager_token, dish_id)
    assert now is not None
    assert now["is_available"] is dish_before["is_available"]
    assert now["is_archived"] is dish_before["is_archived"]
    if modifier_id is not None:
        mod = modifier_in_menu(api, manager_token, dish_id, modifier_id)
        assert mod["is_available"] is modifier_before["is_available"]


def missing_id(table_name):
    """Число выше всех текущих ID таблицы; без фиксированного ID."""
    assert table_name in {"places", "menu_items", "modifiers"}
    return int(db_sql(f"SELECT COALESCE(MAX(id), 0) + 100000 FROM {table_name};"))


@pytest.fixture
def other_place_entities(allow_changes, temp_modifier):
    """Создаёт блюдо и модификатор другой точки (2) и очищает их.

    Выполняется только на локальном тестовом стенде. Создаются независимые
    записи через SQL, чтобы не требовать JWT менеджера второй точки.
    """
    own_dish, own_mod = temp_modifier
    name = "AUTOTEST_OTHER_" + uuid4().hex[:12]
    other_dish_id = None
    other_mod_id = None
    try:
        other_dish_id = int(db_sql(f"""
            INSERT INTO menu_items (
                place_id, name, description, base_price, category,
                cooking_time, is_available, is_archived
            )
            SELECT {int(OTHER_PLACE_ID)}, '{name}', description, base_price,
                   category, cooking_time, TRUE, FALSE
            FROM menu_items
            WHERE id = {int(own_dish['id'])} AND place_id = {int(PLACE_ID)}
            RETURNING id;
        """))
        other_mod_id = int(db_sql(f"""
            INSERT INTO modifiers (
                menu_item_id, name, price, type, is_available
            )
            SELECT {other_dish_id}, 'AUTOTEST_OTHER_MOD', price, type, TRUE
            FROM modifiers
            WHERE id = {int(own_mod['id'])}
            RETURNING id;
        """))
        yield other_dish_id, other_mod_id
    finally:
        if other_mod_id is not None:
            db_sql(f"""
                DELETE FROM modifiers
                WHERE id = {int(other_mod_id)}
                  AND menu_item_id = {int(other_dish_id)};
            """)
        if other_dish_id is not None:
            db_sql(f"""
                DELETE FROM menu_items
                WHERE id = {int(other_dish_id)}
                  AND place_id = {int(OTHER_PLACE_ID)}
                  AND name = '{name}';
            """)


# TC-SL-001 — Изменение и восстановление доступности блюда.
@pytest.mark.smoke
@pytest.mark.regression
def test_SL_001_dish_availability(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    assert_dish_available(api, manager_token, dish_id, True, archived=False)

    try:
        entries = [item(dish_id, available=False)]
        assert_success(stop_list(api, cook_token, entries), entries)
        assert_dish_available(api, manager_token, dish_id, False, archived=False)
    finally:
        entries = [item(dish_id, available=True)]
        assert_success(stop_list(api, cook_token, entries), entries)

    assert_dish_available(api, manager_token, dish_id, True, archived=False)


# TC-SL-002 — Изменение и восстановление доступности модификатора.
@pytest.mark.regression
def test_SL_002_modifier_availability(api, cook_token, manager_token, temp_modifier):
    dish, modifier = temp_modifier
    dish_id, modifier_id = dish["id"], modifier["id"]
    assert_modifier_available(api, manager_token, dish_id, modifier_id, True)

    try:
        entries = [item(modifier_id, "MODIFIER", False)]
        assert_success(stop_list(api, cook_token, entries), entries)
        assert_modifier_available(api, manager_token, dish_id, modifier_id, False)
    finally:
        entries = [item(modifier_id, "MODIFIER", True)]
        assert_success(stop_list(api, cook_token, entries), entries)

    assert_modifier_available(api, manager_token, dish_id, modifier_id, True)


# TC-SL-003 — Пакетное изменение блюда и модификатора.
def test_SL_003_batch_update(api, cook_token, manager_token, temp_modifier):
    dish, modifier = temp_modifier
    dish_id, modifier_id = dish["id"], modifier["id"]

    try:
        entries = [item(dish_id, available=False), item(modifier_id, "MODIFIER", True)]
        assert_success(stop_list(api, cook_token, entries), entries)
        assert_dish_available(api, manager_token, dish_id, False)
        assert_modifier_available(api, manager_token, dish_id, modifier_id, True)
    finally:
        entries = [item(dish_id, available=True), item(modifier_id, "MODIFIER", True)]
        assert_success(stop_list(api, cook_token, entries), entries)

    assert_dish_available(api, manager_token, dish_id, True)
    assert_modifier_available(api, manager_token, dish_id, modifier_id, True)


# TC-SL-004 — Обязательный непустой массив items.
def test_SL_004_required_nonempty_items(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    before = dish_in_menu(api, manager_token, dish_id)
    path = STOP_LIST.format(place_id=PLACE_ID)

    for body in ({"items": []}, {}):
        response = api("POST", path, token=cook_token, json=body)
        assert_error(response, 400, "VALIDATION_ERROR")
        assert_unchanged(api, manager_token, dish_id, before)


# TC-SL-005 — Валидация полей элемента стоп-листа.
def test_SL_005_item_fields_validation(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    before = dish_in_menu(api, manager_token, dish_id)
    scenarios = [
        {"type": "MENU_ITEM", "is_available": False},            # Нет id.
        {"id": dish_id, "is_available": False},                   # Нет type.
        {"id": dish_id, "type": "MENU_ITEM"},                    # Нет is_available.
        {"id": None, "type": "MENU_ITEM", "is_available": False},
        {"id": dish_id, "type": None, "is_available": False},
        {"id": dish_id, "type": "MENU_ITEM", "is_available": None},
        {"id": dish_id, "type": "UNKNOWN", "is_available": False},
        {"id": "abc", "type": "MENU_ITEM", "is_available": False},
    ]
    for invalid_entry in scenarios:
        response = stop_list(api, cook_token, [invalid_entry])
        assert_error(response, 400, "VALIDATION_ERROR")
        assert_unchanged(api, manager_token, dish_id, before)


# TC-SL-006 — Запрет дублирующихся элементов.
def test_SL_006_duplicate_items(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    before = dish_in_menu(api, manager_token, dish_id)
    for flags in ((False, False), (False, True)):
        entries = [item(dish_id, available=flag) for flag in flags]
        assert_error(stop_list(api, cook_token, entries), 400, "VALIDATION_ERROR")
        assert_unchanged(api, manager_token, dish_id, before)


# TC-SL-007 — Атомарность пакетного обновления.
def test_SL_007_atomic_batch(api, cook_token, manager_token, temp_modifier):
    dish, modifier = temp_modifier
    dish_id, modifier_id = dish["id"], modifier["id"]
    before_dish = dish_in_menu(api, manager_token, dish_id)
    before_mod = modifier_in_menu(api, manager_token, dish_id, modifier_id)

    entries = [
        item(modifier_id, "MODIFIER", False),
        item(dish_id, available=False),
        item(dish_id, available=True),  # Повтор пары (MENU_ITEM, dish_id).
    ]
    assert_error(stop_list(api, cook_token, entries), 400, "VALIDATION_ERROR")
    assert_unchanged(api, manager_token, dish_id, before_dish, modifier_id, before_mod)


# TC-SL-008 — Несуществующий элемент или точка.
def test_SL_008_unknown_resources(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    before = dish_in_menu(api, manager_token, dish_id)

    for unknown_id, object_type in (
        (missing_id("menu_items"), "MENU_ITEM"),
        (missing_id("modifiers"), "MODIFIER"),
    ):
        assert_error(
            stop_list(api, cook_token, [item(unknown_id, object_type, False)]),
            404, "RESOURCE_NOT_FOUND",
        )
        assert_unchanged(api, manager_token, dish_id, before)

    unknown_place = missing_id("places")
    assert_error(
        stop_list(api, cook_token, [item(dish_id, available=False)], place_id=unknown_place),
        403, "ACCESS_DENIED",
    )
    assert_unchanged(api, manager_token, dish_id, before)


# TC-SL-009 — Запрет изменения стоп-листа другой точки.
@pytest.mark.regression
def test_SL_009_other_place_forbidden(
    api, cook_token, manager_token, temp_dish, other_place_entities
):
    own_id = temp_dish["id"]
    other_dish_id, other_modifier_id = other_place_entities
    own_before = dish_in_menu(api, manager_token, own_id)

    for foreign_entry in (
        item(other_dish_id, available=False),
        item(other_modifier_id, "MODIFIER", False),
    ):
        assert_error(
            stop_list(api, cook_token, [foreign_entry]),
            403, "ACCESS_DENIED",
        )

    assert_error(
        stop_list(api, cook_token, [item(own_id, available=False)],
                  place_id=OTHER_PLACE_ID),
        403, "ACCESS_DENIED",
    )
    assert_unchanged(api, manager_token, own_id, own_before)

    # Запрашиваем состояние чужой точки непосредственно из тестовой БД.
    other = db_sql(f"""
        SELECT is_available FROM menu_items WHERE id = {int(other_dish_id)}
          AND place_id = {int(OTHER_PLACE_ID)};
        SELECT is_available FROM modifiers WHERE id = {int(other_modifier_id)}
          AND menu_item_id = {int(other_dish_id)};
    """).splitlines()
    assert other == ["t", "t"], f"Изменены данные другой точки: {other}"


# TC-SL-010 — Изменение доступности от COOK и MANAGER.
@pytest.mark.regression
def test_SL_010_both_employee_roles(api, cook_token, manager_token, temp_modifier):
    dish, modifier = temp_modifier
    dish_id, modifier_id = dish["id"], modifier["id"]
    try:
        dish_entry = [item(dish_id, available=False)]
        modifier_entry = [item(modifier_id, "MODIFIER", False)]
        assert_success(stop_list(api, cook_token, dish_entry), dish_entry)
        assert_success(stop_list(api, manager_token, modifier_entry), modifier_entry)
        assert_dish_available(api, manager_token, dish_id, False)
        assert_modifier_available(api, manager_token, dish_id, modifier_id, False)
    finally:
        restore = [item(dish_id, available=True), item(modifier_id, "MODIFIER", True)]
        assert_success(stop_list(api, manager_token, restore), restore)

    assert_dish_available(api, manager_token, dish_id, True)
    assert_modifier_available(api, manager_token, dish_id, modifier_id, True)


# TC-SL-011 — Изменение доступности архивного блюда.
def test_SL_011_archived_dish_availability(api, cook_token, manager_token, temp_dish):
    dish_id = temp_dish["id"]
    update_path = f"/business/places/{PLACE_ID}/menu/{dish_id}"

    response = api("PATCH", update_path, token=manager_token, json={"is_archived": True})
    assert response.status_code == 200, response.text
    assert_dish_available(api, manager_token, dish_id, True, archived=True)

    # Готовим отдельное состояние: архивное и недоступное блюдо.
    initially_unavailable = [item(dish_id, available=False)]
    assert_success(stop_list(api, cook_token, initially_unavailable), initially_unavailable)
    assert_dish_available(api, manager_token, dish_id, False, archived=True)

    try:
        update = [item(dish_id, available=True)]
        assert_success(stop_list(api, cook_token, update), update)
        assert_dish_available(api, manager_token, dish_id, True, archived=True)
    finally:
        restore = [item(dish_id, available=False)]
        assert_success(stop_list(api, cook_token, restore), restore)

    assert_dish_available(api, manager_token, dish_id, False, archived=True)
