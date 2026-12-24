"""Только для изолированного dev. Запускать последовательно, без xdist.
pip install pytest requests
BASE_URL по умолчанию http://localhost:8080. Для стенда из Test IT задайте порт 8088.
Каждый обычный сценарий регистрирует отдельного клиента. Записи остаются на стенде.
По умолчанию PLACE_ID=2, блюдо 4, добавка 4 (Соус, 0.10 ₽). DEV_PASSWORD задаёт пароль сотрудников dev.
ALLOW_PLACE_CHANGES=1 разрешает временные изменения выделенной точки.
"""

import os
import secrets
from contextlib import contextmanager
from datetime import datetime
from decimal import Decimal as D

import pytest
import requests

pytestmark = pytest.mark.smoke
BASE = os.getenv("BASE_URL", "http://localhost:8080").rstrip("/")
API = BASE + "/api/v1"
PLACES = "/business/places"
QUEUE = "/kitchen/orders"
ITEMS = "/cart/items"
PICKUP = {"order_type": "PICKUP"}


def api(token, method, path, expected=200, body=None, code=None, **kwargs):
    headers = dict(kwargs.pop("headers", {}))
    if token:
        headers["Authorization"] = "Bearer " + token
    r = requests.request(
        method,
        API + path,
        headers=headers,
        json=body,
        timeout=10,
        allow_redirects=False,
        **kwargs,
    )
    if r.status_code != expected:
        detail = r.text[:600] if "/auth/" not in path else ""
        if "/auth/" in path and r.status_code >= 400:
            try:
                err = r.json()
                if isinstance(err, dict):
                    detail = str(
                        {k: err[k] for k in ("code", "message", "path") if k in err}
                    )
            except ValueError:
                pass
        pytest.fail(
            f"{method} /api/v1{path}: ожидался HTTP {expected}, получен {r.status_code}. {detail}"
        )
    if expected == 204:
        assert not r.content
        return
    if not r.content and not code:
        return None
    data = r.json(parse_float=D)
    if code:
        assert data["code"] == code, data
    return data


def get(token, path, **kwargs):
    return api(token, "GET", path, **kwargs)


def credentials():
    return dict(
        phone=f"+79{secrets.randbelow(10**9):09d}", password=secrets.token_hex(6)
    )


def register(creds, name="Анна"):
    profile = api(None, "POST", "/auth/register", 201, dict(creds, name=name))
    assert profile["user_id"] and profile["name"] == name
    assert profile["phone"] == creds["phone"]
    assert not any("password" in key.lower() for key in profile)
    return profile


def login(creds):
    data = api(None, "POST", "/auth/login", 200, creds)
    assert data["access_token"]
    return data["access_token"]


@pytest.fixture
def client():
    creds = credentials()
    register(creds, "Test User")
    return login(creds)


def employee(role):
    name = places()[0]["name"].lower()
    login_name = os.getenv(role.upper() + "_LOGIN")
    if not login_name:
        assert (
            "хаб" in name or "вуз" in name
        ), f"Задайте {role.upper()}_LOGIN для {name}"
        site = "hub" if "хаб" in name else "vuz"
        login_name = f"dev_{site}_{role}"
    body = dict(
        username=login_name,
        password=os.getenv("DEV_PASSWORD", "shawarma-dev"),
    )
    return api(None, "POST", "/business/auth/login", 200, body)["access_token"]


@pytest.fixture
def cook():
    return employee("cook")


@pytest.fixture
def manager():
    if os.getenv("ALLOW_PLACE_CHANGES") != "1":
        pytest.skip("Нужна выделенная точка и ALLOW_PLACE_CHANGES=1")
    return employee("manager")


def places():
    rows = get(None, PLACES)
    assert len(rows) == 2 and len({p["id"] for p in rows}) == 2
    pid = int(os.getenv("PLACE_ID", "2"))
    matches = [p for p in rows if p["id"] == pid]
    assert len(matches) == 1, f"Нет PLACE_ID={pid} в {rows}"
    p = matches[0]
    return p, next(q for q in rows if q != p)


@pytest.fixture
def point():
    p, _ = places()
    if p["status"] != "OPEN":
        pytest.skip(
            f"Точка {p['name']} (ID {p['id']}) должна быть OPEN, сейчас {p['status']}"
        )
    return p["id"]


def menu(pid):
    return get(None, f"/places/{pid}/menu")


def addon(pid):
    rows = menu(pid)
    if pid == 2:
        row = next((r for r in rows if r["id"] == 4), None)
        assert (
            row is not None
        ), f"Нет блюда 4 в меню точки 2. ID: {[r['id'] for r in rows]}"
        assert row["is_available"] and row["base_price"] == 250, row
        # Если список не включён в публичное меню, проверяем связь по ответу корзины.
        expected = dict(
            modifier_id=4, name="Соус", type="ADDON", price=D("0.10"), is_available=True
        )
        mods = row.get("modifiers")
        if mods:
            actual = next((m for m in mods if mid(m) == 4), None)
            assert actual is not None, f"У блюда 4 нет добавки 4: {mods}"
            for key in ("type", "price", "name", "is_available"):
                assert actual[key] == expected[key], actual
        return row, expected
    for row in rows:
        if row["is_available"]:
            for mod in row.get("modifiers") or []:
                if mod["type"] == "ADDON" and mod["is_available"] and mod["price"] > 0:
                    return row, mod
    pytest.fail(f"Нет доступного платного ADDON в меню точки {pid}")


def check_addon(token, pid, row, mod):
    cart = add(token, row["id"], 1, [mid(mod)])
    assert cart["place_id"] == pid, cart
    item_id = single(cart, row["id"], 1, row["base_price"] + mod["price"], [mid(mod)])
    actual = cart["items"][0]["selected_modifiers"][0]
    for key in ("type", "price", "name", "is_available"):
        assert actual[key] == mod[key], actual
    return item_id


def mid(mod):
    return mod.get("id") or mod["modifier_id"]


def line(a, qty=1, mods=()):
    return dict(
        menu_item_id=a,
        quantity=qty,
        selected_modifiers=[dict(modifier_id=m) for m in mods],
    )


def add(token, a, qty=1, mods=(), expected=201):
    return api(token, "POST", ITEMS, expected, line(a, qty, mods))


def single(cart, a, qty, amount, mods=()):
    assert cart["total_amount"] == amount
    (item,) = cart["items"]
    assert item["menu_item_id"] == a and item["quantity"] == qty
    assert [m["modifier_id"] for m in item["selected_modifiers"]] == list(mods)
    return item["item_id"]


def order(token, expected=201, code=None, key=None, promo=None):
    body = PICKUP.copy()
    if promo:
        body["promo_code"] = promo
    headers = {"Idempotency-Key": key} if key else {}
    return api(token, "POST", "/orders", expected, body, code, headers=headers)


def accepted(data, total):
    assert data["status"] == "ACCEPTED" and data["order_type"] == "PICKUP"
    assert data["total_amount"] == total
    return data["order_id"]


def change(token, oid, status, **fields):
    result = api(
        token, "PATCH", f"{QUEUE}/{oid}/status", 200, dict(status=status, **fields)
    )
    assert result["status"] == status
    return result


def ids(rows):
    return [x["order_id"] for x in rows]


@contextmanager
def pause(manager, pid):
    path = f"{PLACES}/{pid}"
    assert get(None, path)["status"] == "OPEN"
    try:
        api(manager, "POST", path + "/pause", body={})
        assert get(None, path)["status"] == "PAUSED"
        yield
    finally:
        api(manager, "POST", path + "/resume")
        assert get(None, path)["status"] == "OPEN"


def availability(manager, pid, kind, ident, enabled):
    body = {"items": [dict(type=kind, id=ident, is_available=enabled)]}
    api(manager, "POST", f"{PLACES}/{pid}/stop-list", body=body)


def test_sm_001_readiness_and_swagger():
    for path in (
        "/actuator/health/readiness",
        "/swagger-ui/index.html",
        "/v3/api-docs",
    ):
        r = requests.get(BASE + path, timeout=10)
        assert r.status_code == 200, path
        if "health" in path:
            assert r.json()["status"] == "UP"
        elif "swagger" in path:
            assert "swagger-ui" in r.text.lower()
        else:
            assert "/api/v1/business/places" in r.json()["paths"]
    assert isinstance(get(None, PLACES), list)


def test_sm_002_customer():
    import base64
    import json

    creds = credentials()
    register(creds)
    token = login(creds)
    payload = token.split(".")[1]
    claims = json.loads(base64.urlsafe_b64decode(payload + "==="))
    roles = claims.get("roles", claims.get("authorities", [claims.get("role")]))
    if isinstance(roles, str):
        roles = roles.split()
    assert "ROLE_CUSTOMER" in roles
    assert get(token, "/cart")["items"] == []


def test_sm_003_catalog():
    p, q = places()
    names = [v["name"].lower() for v in (p, q)]
    assert any("хаб" in name for name in names) and any(
        "вуз" in name for name in names
    ), names
    assert p["status"] == "OPEN"
    for place in (p, q):
        pid = place["id"]
        detail = get(None, f"{PLACES}/{pid}")
        for field in ("id", "name", "status"):
            assert detail[field] == place[field]
        assert detail["opening_time"] and detail["closing_time"]
        rows = menu(pid)
        assert rows
        for row in rows:
            assert row["id"] and row["name"] and row["base_price"] is not None
            assert isinstance(row["is_available"], bool)
    row, mod = addon(p["id"])
    if not row.get("modifiers"):
        # Только для сокращённого ответа меню. Не трогаем корзину существующего пользователя.
        creds = credentials()
        register(creds)
        token = login(creds)
        x = check_addon(token, p["id"], row, mod)
        api(token, "DELETE", f"{ITEMS}/{x}")


def test_sm_004_cart(point, client):
    a, s = addon(point)
    price = a["base_price"] + s["price"]
    dish_id, mods = a["id"], [mid(s)]
    x = check_addon(client, point, a, s)
    # Объединение требует одинаковых ID в обоих запросах.
    assert single(add(client, dish_id, 1, mods, 200), dish_id, 2, 2 * price, mods) == x
    path = f"{ITEMS}/{x}"
    cart = api(client, "PATCH", path, body={"quantity": 1})
    assert single(cart, dish_id, 1, price, mods) == x
    api(client, "DELETE", path)
    assert get(client, "/cart")["items"] == []
    error = order(client, 400, "CART_EMPTY")
    assert error["status"] == 400 and error["path"] == "/api/v1/orders"
    get(client, "/orders/latest", expected=204)


def test_sm_008_stop_and_pause(manager, point, client):
    from contextlib import ExitStack

    a, s = addon(point)
    price = a["base_price"] + s["price"]
    mods = [mid(s)]
    x = check_addon(client, point, a, s)
    with ExitStack() as stack:
        try:
            availability(manager, point, "MODIFIER", mid(s), False)
            assert single(get(client, "/cart"), a["id"], 1, None, mods) == x
            api(client, "POST", ITEMS, 409, line(a["id"], 1, mods), "ITEM_UNAVAILABLE")
            order(client, 409, "ITEM_UNAVAILABLE")
            stack.enter_context(pause(manager, point))
            assert single(get(client, "/cart"), a["id"], 1, None, mods) == x
        finally:
            availability(manager, point, "MODIFIER", mid(s), True)
        assert single(get(client, "/cart"), a["id"], 1, price, mods) == x
        order(client, 409, "PLACE_NOT_ACCEPTING_ORDERS")
        get(client, "/orders/latest", expected=204)
    assert single(get(client, "/cart"), a["id"], 1, price, mods) == x
