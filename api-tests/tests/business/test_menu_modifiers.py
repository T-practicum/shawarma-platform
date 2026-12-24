"""Функциональные API-тесты «Меню / Модификаторы», TC-MOD-001—016.
"""

import copy
import json
from decimal import Decimal
from uuid import uuid4

import pytest
from conftest import OTHER_PLACE_ID, PLACE_ID, db_sql

MENU = f"/business/places/{PLACE_ID}/menu"
ERROR_FIELDS = ("timestamp", "status", "error", "code", "message", "path")


def mod_path(dish_id, modifier_id=None, place_id=PLACE_ID):
    path = f"/business/places/{place_id}/menu/{dish_id}/modifiers"
    return path if modifier_id is None else f"{path}/{modifier_id}"


def create_mod(api, token, dish_id, payload, place_id=PLACE_ID):
    return api("POST", mod_path(dish_id, place_id=place_id),
               token=token, json=payload)


def update_mod(api, token, dish_id, mod_id, payload, place_id=PLACE_ID):
    return api("PATCH", mod_path(dish_id, mod_id, place_id),
               token=token, json=payload)


def delete_mod(api, token, dish_id, mod_id, place_id=PLACE_ID):
    return api("DELETE", mod_path(dish_id, mod_id, place_id), token=token)


def assert_error(response, http_code, api_code):
    assert response.status_code == http_code, response.text
    body = response.json()
    assert isinstance(body, dict), response.text
    assert body.get("status") == http_code, body
    assert body.get("code") == api_code, body
    for field in ERROR_FIELDS:
        assert field in body, f"Нет поля {field}: {body}"


def assert_rejected(response, status=400, code="VALIDATION_ERROR"):
    assert_error(response, status, code)


def get_menu(api, token):
    response = api("GET", MENU, token=token)
    assert response.status_code == 200, response.text
    data = response.json()
    assert isinstance(data, list), data
    return data


def get_mod(api, token, dish_id, modifier_id):
    dishes = get_menu(api, token)
    dish = next((d for d in dishes if d.get("id") == dish_id), None)
    assert dish is not None, f"Блюдо {dish_id} отсутствует в меню"
    return next((m for m in dish.get("modifiers", [])
                 if m.get("id") == modifier_id), None)


def mod_data(name=None, price=30, kind="ADDON", **overrides):
    body = {"name": name or "AUTO_MOD_" + uuid4().hex[:12],
            "price": price, "type": kind}
    body.update(overrides)
    return body


def assert_same(before, after):
    assert after == before, f"Модификатор изменился: {before!r} -> {after!r}"


def assert_price(actual, expected):
    assert Decimal(str(actual)) == Decimal(str(expected)), (actual, expected)


def next_absent_dish_id():
    return int(db_sql("SELECT COALESCE(MAX(id), 0) + 100000 FROM menu_items;"))


@pytest.fixture
def mod_factory(api, manager_token, allow_changes):
    """Создаёт временные объекты и удаляет только их, даже при падении теста."""
    dish_ids = []
    order_refs = []

    def dish():
        name = "AUTO_MOD_DISH_" + uuid4().hex[:12]
        response = api("POST", MENU, token=manager_token, json={
            "name": name, "description": "Временное блюдо для тестов модификаторов",
            "base_price": 250, "category": "SHAWARMA", "cooking_time": 5,
        })
        assert response.status_code == 201, response.text
        obj = response.json()
        assert obj["place_id"] == PLACE_ID and obj["id"] > 0, obj
        dish_ids.append((obj["id"], name))
        return obj

    def modifier(dish_id, *, name=None, price=30, kind="ADDON", **extra):
        payload = mod_data(name, price, kind, **extra)
        response = create_mod(api, manager_token, dish_id, payload)
        assert response.status_code == 201, response.text
        obj = response.json()
        assert isinstance(obj.get("id"), int), obj
        assert obj["name"] == payload["name"], obj
        assert obj["type"] == payload["type"], obj
        assert_price(obj["price"], payload["price"])
        return obj

    def order_with_modifier(dish_obj, modifier_obj):
        """Создаёт ACCEPTED-заказ с настоящим JSONB-снимком модификатора."""
        customer = "AUTO_MOD_ORDER_" + uuid4().hex[:12]
        snapshot = [{"name": modifier_obj["name"],
                     "type": modifier_obj["type"],
                     "price": modifier_obj["price"]}]
        # JSON-строка SQL-экранирована; идентификаторы строго int.
        snap_sql = json.dumps(snapshot, ensure_ascii=False).replace("'", "''")
        dish_id = int(dish_obj["id"])
        mod_id = int(modifier_obj["id"])
        query = f"""
            WITH dish AS (
              SELECT id, name, base_price FROM menu_items
              WHERE id = {dish_id} AND place_id = {int(PLACE_ID)}
            ), modifier AS (
              SELECT id FROM modifiers
              WHERE id = {mod_id} AND menu_item_id = {dish_id}
            ), created AS (
              INSERT INTO orders (user_id, customer_name, place_id,
                                  total_amount, status, order_type, created_at)
              SELECT 1, '{customer}', {int(PLACE_ID)},
                     dish.base_price + {Decimal(str(modifier_obj['price']))},
                     'ACCEPTED', 'PICKUP', NOW()
              FROM dish CROSS JOIN modifier RETURNING id
            )
            INSERT INTO order_items (order_id, menu_item_id, dish_name,
                  base_price, quantity, subtotal, modifiers_snapshot)
            SELECT created.id, dish.id, dish.name, dish.base_price, 1,
                   dish.base_price + {Decimal(str(modifier_obj['price']))},
                   '{snap_sql}'::jsonb
            FROM created CROSS JOIN dish
            RETURNING order_id;
        """
        order_id_raw = db_sql(query)
        assert order_id_raw, "Не создан заказ со снимком: проверь тестового users.id=1"
        order_id = int(order_id_raw)
        order_refs.append((order_id, customer))
        return order_id

    try:
        yield dish, modifier, order_with_modifier
    finally:
        # Сначала удалить созданные заказы, затем модификаторы и блюда.
        # Не удаляем никакие не созданные этим тестом сущности.
        for order_id, customer in reversed(order_refs):
            db_sql(f"DELETE FROM order_items WHERE order_id = {int(order_id)};")
            done = db_sql(f"DELETE FROM orders WHERE id = {int(order_id)} "
                          f"AND customer_name = '{customer}' "
                          f"AND place_id = {int(PLACE_ID)} RETURNING id;")
            assert done == str(order_id), f"Не очищен тестовый заказ {order_id}"
        for dish_id, name in reversed(dish_ids):
            db_sql(f"DELETE FROM modifiers WHERE menu_item_id = {int(dish_id)};")
            done = db_sql(f"DELETE FROM menu_items WHERE id = {int(dish_id)} "
                          f"AND place_id = {int(PLACE_ID)} "
                          f"AND name = '{name}' RETURNING id;")
            assert done == str(dish_id), f"Не очищено тестовое блюдо {dish_id}"


# TC-MOD-001. Создание ADDON.
@pytest.mark.smoke
@pytest.mark.regression
def test_MOD_001_create_addon(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], name="Халапеньо", price=30, kind="ADDON")
    assert mod["is_available"] is True
    stored = get_mod(api, manager_token, dish["id"], mod["id"])
    assert stored is not None
    assert stored["name"] == "Халапеньо" and stored["type"] == "ADDON"
    assert_price(stored["price"], 30)


# TC-MOD-002. Создание EXCLUSION с ценой 0.
@pytest.mark.regression
def test_MOD_002_create_exclusion(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], name="Без лука", price=0, kind="EXCLUSION")
    assert_price(mod["price"], 0)
    stored = get_mod(api, manager_token, dish["id"], mod["id"])
    assert stored is not None and stored["type"] == "EXCLUSION"
    assert_price(stored["price"], 0)


# TC-MOD-003. Ненулевая цена EXCLUSION запрещена.
@pytest.mark.regression
def test_MOD_003_exclusion_positive_price(api, manager_token, mod_factory):
    make_dish, _, _ = mod_factory
    dish = make_dish()
    before = copy.deepcopy(next(d for d in get_menu(api, manager_token)
                                if d["id"] == dish["id"])["modifiers"])
    assert_rejected(create_mod(api, manager_token, dish["id"],
                               mod_data("Без лука", 10, "EXCLUSION")))
    after = next(d for d in get_menu(api, manager_token)
                 if d["id"] == dish["id"])["modifiers"]
    assert after == before


# TC-MOD-004. Отсутствие обязательных полей, id и неизвестные поля.
def test_MOD_004_create_required_fields(api, manager_token, mod_factory):
    make_dish, _, _ = mod_factory
    dish = make_dish()
    valid = mod_data()
    invalid = [{k: v for k, v in valid.items() if k != key}
               for key in ("name", "price", "type")]
    invalid.extend([{}, dict(valid, id=next_absent_dish_id()),
                    dict(valid, unknown_field=1)])
    for payload in invalid:
        before = next(d for d in get_menu(api, manager_token)
                      if d["id"] == dish["id"])["modifiers"]
        assert_rejected(create_mod(api, manager_token, dish["id"], payload))
        after = next(d for d in get_menu(api, manager_token)
                     if d["id"] == dish["id"])["modifiers"]
        assert after == before, f"Неверный payload создал модификатор: {payload}"


# TC-MOD-005. Длина названия от 1 до 100.
def test_MOD_005_name_length(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    for name in ("А", "А" * 100):
        obj = make_mod(dish["id"], name=name)
        assert obj["name"] == name
    for name in ("", "А" * 101):
        assert_rejected(create_mod(api, manager_token, dish["id"],
                                   {"name": name, "price": 30, "type": "ADDON"}))


# TC-MOD-006. Границы цены ADDON.
def test_MOD_006_price_boundaries(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    for price in (0, 99999999.99):
        obj = make_mod(dish["id"], price=price)
        assert_price(obj["price"], price)
    for price in (-0.01, 100000000, 1.001):
        assert_rejected(create_mod(api, manager_token, dish["id"],
                                   mod_data(price=price)))


# TC-MOD-007. Начальная недоступность при создании.
def test_MOD_007_create_unavailable(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], name="Недоступная добавка", price=5,
                   is_available=False)
    assert mod["is_available"] is False
    assert get_mod(api, manager_token, dish["id"], mod["id"])["is_available"] is False


# TC-MOD-008. Права доступа и существование блюда.
@pytest.mark.regression
def test_MOD_008_create_access(api, manager_token, cook_token, mod_factory):
    make_dish, _, _ = mod_factory
    own = make_dish()
    payload = mod_data()
    assert_rejected(create_mod(api, cook_token, own["id"], payload),
                    403, "ACCESS_DENIED")

    foreign_id = int(db_sql(
        f"SELECT COALESCE((SELECT id FROM menu_items WHERE place_id = "
        f"{int(OTHER_PLACE_ID)} ORDER BY id LIMIT 1), 0);"
    ))
    assert foreign_id > 0, (
        f"Для TC-MOD-008 в БД должно быть блюдо точки {OTHER_PLACE_ID}"
    )
    before_foreign = db_sql(
        f"SELECT count(*) FROM modifiers WHERE menu_item_id={foreign_id};")
    assert_rejected(create_mod(api, manager_token, foreign_id, payload),
                    403, "ACCESS_DENIED")
    assert db_sql(f"SELECT count(*) FROM modifiers WHERE menu_item_id={foreign_id};") == before_foreign

    absent_id = next_absent_dish_id()
    assert_rejected(create_mod(api, manager_token, absent_id, payload),
                    404, "RESOURCE_NOT_FOUND")
    assert next(d for d in get_menu(api, manager_token)
                if d["id"] == own["id"])["modifiers"] == []


# TC-MOD-009. Частичное редактирование.
@pytest.mark.smoke
@pytest.mark.regression
def test_MOD_009_partial_patch(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], name="Халапеньо")
    before = get_mod(api, manager_token, dish["id"], mod["id"])
    r = update_mod(api, manager_token, dish["id"], mod["id"],
                   {"name": "Острый халапеньо"})
    assert r.status_code == 200, r.text
    one = get_mod(api, manager_token, dish["id"], mod["id"])
    assert one["name"] == "Острый халапеньо"
    assert_price(one["price"], 30)
    assert one["type"] == "ADDON" and one["is_available"] == before["is_available"]

    r = update_mod(api, manager_token, dish["id"], mod["id"], {"price": 40})
    assert r.status_code == 200, r.text
    two = get_mod(api, manager_token, dish["id"], mod["id"])
    assert two["name"] == "Острый халапеньо" and two["type"] == "ADDON"
    assert_price(two["price"], 40)
    assert two["is_available"] == before["is_available"]


# TC-MOD-010. Смена типа с одновременным обнулением цены.
def test_MOD_010_change_type_to_exclusion(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], price=30)
    before = get_mod(api, manager_token, dish["id"], mod["id"])
    r = update_mod(api, manager_token, dish["id"], mod["id"],
                   {"type": "EXCLUSION", "price": 0})
    assert r.status_code == 200, r.text
    after = get_mod(api, manager_token, dish["id"], mod["id"])
    assert after["type"] == "EXCLUSION"
    assert_price(after["price"], 0)
    assert after["name"] == before["name"]
    assert after["is_available"] == before["is_available"]


# TC-MOD-011. Нельзя сменить тип, не обнулив цену.
def test_MOD_011_type_without_price_zero(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], price=30)
    before = copy.deepcopy(get_mod(api, manager_token, dish["id"], mod["id"]))
    assert_rejected(update_mod(api, manager_token, dish["id"], mod["id"],
                               {"type": "EXCLUSION"}))
    assert_same(before, get_mod(api, manager_token, dish["id"], mod["id"]))


# TC-MOD-012. Валидация полей PATCH.
def test_MOD_012_patch_validation(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"])
    before = copy.deepcopy(get_mod(api, manager_token, dish["id"], mod["id"]))
    for payload in ({}, {"name": None}, {"price": None}, {"type": None},
                    {"unknown_field": 1}, {"is_available": False}):
        assert_rejected(update_mod(api, manager_token, dish["id"],
                                   mod["id"], payload))
        assert_same(before, get_mod(api, manager_token, dish["id"], mod["id"]))


# TC-MOD-013. Модификатор другого блюда той же точки.
def test_MOD_013_modifier_dish_membership(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    first = make_dish()
    second = make_dish()
    foreign_mod = make_mod(second["id"])
    before = copy.deepcopy(get_mod(api, manager_token,
                                   second["id"], foreign_mod["id"]))
    assert_rejected(update_mod(api, manager_token, first["id"],
                               foreign_mod["id"], {"name": "Тест"}),
                    404, "RESOURCE_NOT_FOUND")
    assert_rejected(delete_mod(api, manager_token, first["id"], foreign_mod["id"]),
                    404, "RESOURCE_NOT_FOUND")
    assert_same(before, get_mod(api, manager_token,
                                second["id"], foreign_mod["id"]))


# TC-MOD-014. Удаление модификатора.
@pytest.mark.smoke
@pytest.mark.regression
def test_MOD_014_delete_modifier(api, manager_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"])
    response = delete_mod(api, manager_token, dish["id"], mod["id"])
    assert response.status_code == 204, response.text
    assert not response.content, response.text
    assert get_mod(api, manager_token, dish["id"], mod["id"]) is None
    assert db_sql(f"SELECT count(*) FROM modifiers WHERE id={int(mod['id'])};") == "0"


# TC-MOD-015. Исторический снимок в заказе после удаления.
@pytest.mark.regression
def test_MOD_015_order_snapshot_after_delete(
    api, manager_token, cook_token, mod_factory
):
    make_dish, make_mod, make_order = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"], name="AUTO_SNAPSHOT_" + uuid4().hex[:8])
    order_id = make_order(dish, mod)

    def order_in_queue():
        response = api("GET", "/kitchen/orders", token=cook_token,
                       params={"place_id": PLACE_ID})
        assert response.status_code == 200, response.text
        found = next((row for row in response.json()
                      if row.get("order_id") == order_id), None)
        assert found is not None, f"Заказ {order_id} отсутствует в активной очереди"
        return found

    before = order_in_queue()
    assert before["items"], before
    snapshot = before["items"][0]["modifiers_snapshot"]
    assert isinstance(snapshot, list) and snapshot, before
    assert any(x.get("name") == mod["name"] and
               x.get("type") == "ADDON" and
               Decimal(str(x.get("price"))) == Decimal(str(mod["price"]))
               for x in snapshot), before

    response = delete_mod(api, manager_token, dish["id"], mod["id"])
    assert response.status_code == 204, response.text
    assert get_mod(api, manager_token, dish["id"], mod["id"]) is None

    after = order_in_queue()
    assert after["items"] == before["items"], (
        "Удаление модификатора изменило снимок оформленного заказа"
    )
    assert db_sql(
        f"SELECT modifiers_snapshot::text FROM order_items "
        f"WHERE order_id={int(order_id)} ORDER BY id LIMIT 1;"
    )


# TC-MOD-016. Запрет PATCH/DELETE повару и для чужой точки.
@pytest.mark.regression
def test_MOD_016_patch_delete_access(api, manager_token, cook_token, mod_factory):
    make_dish, make_mod, _ = mod_factory
    dish = make_dish()
    mod = make_mod(dish["id"])
    before = copy.deepcopy(get_mod(api, manager_token, dish["id"], mod["id"]))
    operations = (
        lambda: update_mod(api, cook_token, dish["id"], mod["id"],
                           {"name": "Запрещено"}),
        lambda: delete_mod(api, cook_token, dish["id"], mod["id"]),
        lambda: update_mod(api, manager_token, dish["id"], mod["id"],
                           {"name": "Запрещено"}, place_id=OTHER_PLACE_ID),
        lambda: delete_mod(api, manager_token, dish["id"], mod["id"],
                           place_id=OTHER_PLACE_ID),
    )
    for operation in operations:
        assert_rejected(operation(), 403, "ACCESS_DENIED")
        assert_same(before, get_mod(api, manager_token, dish["id"], mod["id"]))
