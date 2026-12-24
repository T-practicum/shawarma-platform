"""Функциональные API-тесты «Меню / Блюда», TC-MENU-001—012.
"""

from decimal import Decimal
from uuid import uuid4

import pytest
from conftest import OTHER_PLACE_ID, PLACE_ID, db_sql

MENU_PATH = f"/business/places/{PLACE_ID}/menu"
ERROR_FIELDS = ("timestamp", "status", "error", "code", "message", "path")


def menu_get(api, token, place_id=PLACE_ID):
    return api("GET", f"/business/places/{place_id}/menu", token=token)


def menu_post(api, token, payload, place_id=PLACE_ID):
    return api("POST", f"/business/places/{place_id}/menu",
               token=token, json=payload)


def menu_patch(api, token, item_id, payload, place_id=PLACE_ID):
    return api("PATCH", f"/business/places/{place_id}/menu/{item_id}",
               token=token, json=payload)


def menu_modifier_post(api, token, dish_id, payload):
    return api("POST", f"{MENU_PATH}/{dish_id}/modifiers",
               token=token, json=payload)


def stop_list(api, token, object_id, object_type, available):
    return api("POST", f"/business/places/{PLACE_ID}/stop-list",
               token=token, json={"items": [{
                   "id": object_id, "type": object_type,
                   "is_available": available,
               }]})


def assert_http_error(response, status, code="VALIDATION_ERROR"):
    assert response.status_code == status, response.text
    data = response.json()
    assert data.get("status") == status, data
    assert data.get("code") == code, data
    for name in ERROR_FIELDS:
        assert name in data, f"В ErrorResponse отсутствует {name}: {data}"


def all_dishes(api, manager_token):
    response = menu_get(api, manager_token)
    assert response.status_code == 200, response.text
    items = response.json()
    assert isinstance(items, list), response.text
    return items


def dish_by_id(api, manager_token, dish_id):
    return next((d for d in all_dishes(api, manager_token)
                 if d.get("id") == dish_id), None)


def assert_dish_in_menu(api, manager_token, dish_id):
    dish = dish_by_id(api, manager_token, dish_id)
    assert dish is not None, f"Блюдо {dish_id} отсутствует в меню"
    return dish


def assert_fields_unchanged(before, after, except_fields=()):
    """Проверяем только поля модели блюда, не порядок вложенных полей JSON."""
    fields = (
        "id", "place_id", "name", "description", "base_price",
        "category", "cooking_time", "is_available", "is_archived",
        "modifiers",
    )
    for key in fields:
        if key not in except_fields:
            assert after.get(key) == before.get(key), (
                f"Поле {key} изменилось: {before.get(key)!r} -> "
                f"{after.get(key)!r}"
            )


def dish_payload(**changes):
    payload = {
        "name": "AUTO_MENU_" + uuid4().hex[:12],
        "description": "Тестовое блюдо — автоматическая проверка",
        "base_price": 270.0,
        "category": "SHAWARMA",
        "cooking_time": 5,
    }
    payload.update(changes)
    return payload


def next_missing_id(table):
    if table not in ("places", "menu_items"):
        raise ValueError(f"Неожиданная таблица: {table}")
    return int(db_sql(f"SELECT COALESCE(MAX(id), 0) + 100000 "
                      f"FROM {table};"))


@pytest.fixture
def menu_factory(api, manager_token, allow_changes):
    """Создание временных блюд / модификаторов с гарантированной очисткой.

    Требует доступа db_sql к той же тестовой PostgreSQL, что использует API.
    Не удаляет исходные блюда и не затрагивает заказы пользователей.
    """
    created_dishes = []

    def create_dish(*, custom_payload=None, with_response=False, **changes):
        payload = custom_payload if custom_payload is not None else dish_payload(**changes)
        response = menu_post(api, manager_token, payload)
        assert response.status_code == 201, response.text
        data = response.json()
        assert data["id"] and data["place_id"] == PLACE_ID, data
        created_dishes.append(data["id"])
        return (data, response) if with_response else data

    def create_modifier(dish_id, **changes):
        data = {
            "name": "AUTO_MOD_" + uuid4().hex[:10],
            "price": 10.00,
            "type": "ADDON",
        }
        data.update(changes)
        response = menu_modifier_post(api, manager_token, dish_id, data)
        assert response.status_code == 201, response.text
        return response.json()

    try:
        yield create_dish, create_modifier
    finally:
        # Удаляем исключительно блюда, созданные этим тестом.
        for dish_id in reversed(created_dishes):
            db_sql(f"DELETE FROM modifiers WHERE menu_item_id = {int(dish_id)};")
            db_sql(
                f"DELETE FROM menu_items WHERE id = {int(dish_id)} "
                f"AND place_id = {int(PLACE_ID)};"
            )


# TC-MENU-001. Получение полного меню точки.
@pytest.mark.smoke
@pytest.mark.regression
def test_MENU_001_get_full_managed_menu(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    archived = create_dish(name="AUTO_ARCHIVE_" + uuid4().hex[:10])
    unavailable = create_dish(name="AUTO_UNAVAIL_" + uuid4().hex[:10])
    assert menu_patch(api, manager_token, archived["id"],
                      {"is_archived": True}).status_code == 200
    assert stop_list(api, manager_token, unavailable["id"],
                     "MENU_ITEM", False).status_code == 200

    response = menu_get(api, manager_token)
    assert response.status_code == 200, response.text
    dishes = response.json()
    assert isinstance(dishes, list)
    assert all(d["place_id"] == PLACE_ID for d in dishes)
    for d in dishes:
        for field in ("id", "place_id", "name", "base_price", "category",
                      "is_available", "is_archived", "cooking_time", "modifiers"):
            assert field in d, f"Нет поля {field}: {d}"
    by_id = {d["id"]: d for d in dishes}
    assert by_id[archived["id"]]["is_archived"] is True
    assert by_id[unavailable["id"]]["is_available"] is False


# TC-MENU-002. Доступный и недоступный модификаторы видны менеджеру.
def test_MENU_002_available_and_unavailable_modifiers(
    api, manager_token, menu_factory
):
    create_dish, create_modifier = menu_factory
    dish = create_dish()
    available = create_modifier(dish["id"], name="AUTO_AVAIL_" + uuid4().hex[:8])
    unavailable = create_modifier(dish["id"], name="AUTO_NO_" + uuid4().hex[:8])
    response = stop_list(api, manager_token, unavailable["id"], "MODIFIER", False)
    assert response.status_code == 200, response.text

    current = assert_dish_in_menu(api, manager_token, dish["id"])
    mods = {m["id"]: m for m in current["modifiers"]}
    assert mods[available["id"]]["is_available"] is True
    assert mods[unavailable["id"]]["is_available"] is False
    for mid in (available["id"], unavailable["id"]):
        assert all(field in mods[mid] for field in (
            "id", "name", "price", "type", "is_available"
        ))


# TC-MENU-003. Доступ к управляемому меню (в том числе чужая точка).
@pytest.mark.regression
def test_MENU_003_managed_menu_access(api, manager_token, cook_token):
    good = menu_get(api, manager_token)
    assert good.status_code == 200, good.text

    assert_http_error(menu_get(api, cook_token), 403, "ACCESS_DENIED")
    assert_http_error(menu_get(api, manager_token, OTHER_PLACE_ID),
                      403, "ACCESS_DENIED")

    # Для отсутствующей точки по согласованному требованию ожидается 403.
    unknown_place = next_missing_id("places")
    assert_http_error(menu_get(api, manager_token, unknown_place),
                      403, "ACCESS_DENIED")
    assert_http_error(menu_post(api, manager_token, dish_payload(),
                                place_id=unknown_place),
                      403, "ACCESS_DENIED")


# TC-MENU-004. Создание блюда со всеми полями.
@pytest.mark.smoke
@pytest.mark.regression
def test_MENU_004_create_dish_all_fields(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    name = "AUTO_ALL_" + uuid4().hex[:12]
    payload = dish_payload(name=name, description="Описание для API-теста")
    data, response = create_dish(custom_payload=payload, with_response=True)
    assert response.headers.get("Location"), response.headers
    assert data["id"] > 0 and data["place_id"] == PLACE_ID
    for field in ("name", "description", "category", "cooking_time"):
        assert data[field] == payload[field], (field, data)
    assert Decimal(str(data["base_price"])) == Decimal(str(payload["base_price"]))
    assert data["is_available"] is True
    assert data["is_archived"] is False
    current = assert_dish_in_menu(api, manager_token, data["id"])
    assert current["name"] == name


# TC-MENU-005. Создание блюда без описания и с description=null.
def test_MENU_005_optional_description(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    data = create_dish(description=None)
    assert data.get("description") is None
    assert assert_dish_in_menu(api, manager_token, data["id"]).get("description") is None

    # Поле должно быть именно отсутствующим, а не переданным как null.
    payload = dish_payload()
    payload.pop("description")
    without_description = create_dish(custom_payload=payload)
    assert without_description.get("description") is None
    assert (assert_dish_in_menu(api, manager_token,
                               without_description["id"]).get("description") is None)


# TC-MENU-006. Отсутствие обязательных полей.
def test_MENU_006_missing_required_fields(api, manager_token, allow_changes):
    payload = dish_payload()
    for missing in ("name", "base_price", "category", "cooking_time"):
        bad = {k: v for k, v in payload.items() if k != missing}
        assert_http_error(menu_post(api, manager_token, bad), 400)
    assert_http_error(menu_post(api, manager_token, {}), 400)


# TC-MENU-007. Границы длины имени.
def test_MENU_007_name_boundaries(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    for name in ("А", "А" * 150):
        data = create_dish(name=name)
        assert data["name"] == name
        assert len(data["name"]) == len(name)
    for name in ("", "А" * 151):
        assert_http_error(menu_post(api, manager_token, dish_payload(name=name)), 400)


# TC-MENU-008. Границы цены и точности до двух десятичных знаков.
@pytest.mark.regression
def test_MENU_008_price_boundaries(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    for price in (1, 99999999.99):
        data = create_dish(base_price=price)
        assert Decimal(str(data["base_price"])) == Decimal(str(price))
    for price in (0, -1, 100000000, 1.001):
        assert_http_error(menu_post(api, manager_token,
                                    dish_payload(base_price=price)), 400)


# TC-MENU-009. Проверка времени приготовления.
def test_MENU_009_cooking_time_validation(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    data = create_dish(cooking_time=1)
    assert data["cooking_time"] == 1
    for cooking_time in (0, -1, 1.5, 2147483648, "abc"):
        assert_http_error(menu_post(api, manager_token,
                                    dish_payload(cooking_time=cooking_time)), 400)


# TC-MENU-010. Допустимые и недопустимые категории.
def test_MENU_010_category_validation(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    for category in ("SHAWARMA", "DRINKS", "SNACKS"):
        data = create_dish(category=category)
        assert data["category"] == category
    for category in ("UNKNOWN", "", None):
        assert_http_error(menu_post(api, manager_token,
                                    dish_payload(category=category)), 400)


# TC-MENU-011. Частичное редактирование; прочие поля не меняются.
@pytest.mark.smoke
@pytest.mark.regression
def test_MENU_011_partial_update(api, manager_token, menu_factory):
    create_dish, _ = menu_factory
    dish = create_dish()
    original = assert_dish_in_menu(api, manager_token, dish["id"])

    new_name = "AUTO_RENAMED_" + uuid4().hex[:8]
    response = menu_patch(api, manager_token, dish["id"], {"name": new_name})
    assert response.status_code == 200, response.text
    after_name = assert_dish_in_menu(api, manager_token, dish["id"])
    assert after_name["name"] == new_name
    assert_fields_unchanged(original, after_name, except_fields=("name",))

    response = menu_patch(api, manager_token, dish["id"],
                          {"base_price": 320, "cooking_time": 7})
    assert response.status_code == 200, response.text
    after_price = assert_dish_in_menu(api, manager_token, dish["id"])
    assert Decimal(str(after_price["base_price"])) == Decimal("320")
    assert after_price["cooking_time"] == 7
    assert_fields_unchanged(after_name, after_price,
                            except_fields=("base_price", "cooking_time"))


# TC-MENU-012. Архивация и восстановление.
@pytest.mark.smoke
@pytest.mark.regression
def test_MENU_012_archive_restore(api, manager_token, menu_factory):
    create_dish, create_modifier = menu_factory
    dish = create_dish()
    modifier = create_modifier(dish["id"])
    original = assert_dish_in_menu(api, manager_token, dish["id"])
    assert original["is_archived"] is False
    assert any(m["id"] == modifier["id"] for m in original["modifiers"])

    response = menu_patch(api, manager_token, dish["id"], {"is_archived": True})
    assert response.status_code == 200, response.text
    archived = assert_dish_in_menu(api, manager_token, dish["id"])
    assert archived["is_archived"] is True
    assert_fields_unchanged(original, archived, except_fields=("is_archived",))

    response = menu_patch(api, manager_token, dish["id"], {"is_archived": False})
    assert response.status_code == 200, response.text
    restored = assert_dish_in_menu(api, manager_token, dish["id"])
    assert restored["is_archived"] is False
    assert_fields_unchanged(original, restored)


# TC-MENU-013. Проверка доступа к редактированию блюда.
@pytest.mark.smoke
@pytest.mark.regression
def test_MENU_013_edit_access(api, manager_token, cook_token, menu_factory):
    create_dish, _ = menu_factory
    own_dish = create_dish()
    own_id = own_dish["id"]
    before = assert_dish_in_menu(api, manager_token, own_id)
    payload = {"name": "AUTO_FORBIDDEN_" + uuid4().hex[:8]}

    # 1. Менеджер пытается изменить несуществующее блюдо точки 1.
    unknown_id = next_missing_id("menu_items")
    assert_http_error(
        menu_patch(api, manager_token, unknown_id, payload),
        404, "RESOURCE_NOT_FOUND",
    )

    # 2. Менеджер точки 1 пытается изменить блюдо точки 2.
    foreign_id_raw = db_sql(
        f"SELECT COALESCE((SELECT id FROM menu_items "
        f"WHERE place_id = {int(OTHER_PLACE_ID)} ORDER BY id LIMIT 1), 0);"
    )
    foreign_id = int(foreign_id_raw)
    assert foreign_id > 0, (
        f"Предусловие TC-MENU-013 не выполнено: "
        f"на точке {OTHER_PLACE_ID} нет блюда. "
        "Подготовь тестовое блюдо второй точки."
    )
    foreign_before = str(db_sql(
        f"SELECT row_to_json(t)::text FROM ("
        f"SELECT * FROM menu_items WHERE id = {foreign_id}"
        f") t;"
    )).strip()
    assert_http_error(
        menu_patch(api, manager_token, foreign_id, payload),
        403, "ACCESS_DENIED",
    )
    foreign_after = str(db_sql(
        f"SELECT row_to_json(t)::text FROM ("
        f"SELECT * FROM menu_items WHERE id = {foreign_id}"
        f") t;"
    )).strip()
    assert foreign_after == foreign_before, "Чужое блюдо изменилось"

    # 3. Повар точки 1 пытается изменить блюдо своей точки.
    assert_http_error(
        menu_patch(api, cook_token, own_id, payload),
        403, "ACCESS_DENIED",
    )

    # Ни один из отклонённых запросов не меняет блюдо точки 1.
    after = assert_dish_in_menu(api, manager_token, own_id)
    assert_fields_unchanged(before, after)
