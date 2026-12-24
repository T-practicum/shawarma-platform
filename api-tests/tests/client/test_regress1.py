"""Только для изолированного dev. Запускать последовательно, без xdist.
pip install pytest requests
BASE_URL по умолчанию http://localhost:8080. Для стенда из Test IT задайте порт 8088.
Каждый обычный сценарий регистрирует отдельного клиента. Записи остаются на стенде.
По умолчанию PLACE_ID=2, блюдо 4, добавка 4 (Соус, 0.10 ₽). DEV_PASSWORD задаёт пароль сотрудников dev.
ALLOW_PLACE_CHANGES=1 разрешает временные изменения выделенной точки.
Проверки только для операций из openapi.json от 24.12.2026.
Регресс включает отдельные проверки по схеме сверх кейсов Test IT.
Для REG-015,018,019,022 нужны управляемые часы (см. control).
"""

import os
import subprocess
import sys
import secrets
from contextlib import contextmanager
from datetime import datetime
from decimal import Decimal as D

import pytest
import requests

pytestmark = pytest.mark.regress


BASE = os.getenv("BASE_URL", "http://localhost:8080").rstrip("/")
API = BASE + "/api/v1"
PLACES = "/business/places"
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
    assert profile["created_at"]
    assert profile["user_id"] and profile["name"] == name
    assert profile["phone"] == creds["phone"]
    assert not any(
        "password" in key.lower() or "hash" in key.lower() for key in profile
    )
    return profile


def login(creds):
    data = api(None, "POST", "/auth/login", 200, creds)
    assert data["access_token"]
    return data["access_token"]


@pytest.fixture
def client_account():
    creds = credentials()
    register(creds, "Test User")
    return creds, login(creds)


@pytest.fixture
def client(client_account):
    return client_account[1]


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
    rows = get(None, f"/places/{pid}/menu")
    assert isinstance(rows, list), rows
    return rows


def dish(pid, price):
    rows = menu(pid)
    if pid == 2 and D(price) == 250:
        rows.sort(key=lambda r: r["id"] != 4)
    for row in rows:
        if row["is_available"] and row["base_price"] == D(price):
            return row["id"]
    pytest.skip(f"В точке {pid} нужно доступное блюдо за {price} ₽")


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
    # Swagger указывает 200. Для первой вставки ожидаем 201 по Test IT и фактическому ответу dev.
    return api(token, "POST", ITEMS, expected, line(a, qty, mods))


def single(cart, a, qty, amount, mods=()):
    assert cart["total_amount"] == amount
    (item,) = cart["items"]
    assert item["menu_item_id"] == a and item["quantity"] == qty
    assert [m["modifier_id"] for m in item["selected_modifiers"]] == list(mods)
    return item["item_id"]


def order(token, expected=201, code=None):
    return api(token, "POST", "/orders", expected, PICKUP, code)


def accepted(data, total):
    assert data["status"] == "ACCEPTED" and data["order_type"] == "PICKUP"
    assert data["total_amount"] == total
    return data["order_id"]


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


def empty(client):
    cart = get(client, "/cart")
    assert cart["items"] == [] and cart["total_amount"] == 0


def fill(client, point, price=250, count=1):
    a = dish(point, price)
    single(add(client, a, count), a, count, D(price) * count)
    return a


def create(client, point):
    fill(client, point)
    return accepted(order(client), 250)


@pytest.mark.parametrize("bad,good", [(7, 8), (65, 64)], ids=["001", "002"])
def test_reg_password(bad, good):
    creds = credentials()
    creds["password"] = "Aa1!" + "x" * (bad - 4)
    api(
        None,
        "POST",
        "/auth/register",
        400,
        dict(creds, name="Анна"),
        "VALIDATION_ERROR",
    )
    creds["password"] = "Aa1!" + "x" * (good - 4)
    register(creds)
    login(creds)


def test_login_again_keeps_cart(point, client_account):
    """Повторный вход проверяем через сохранённую корзину."""
    creds, token = client_account
    a = dish(point, 250)
    x = single(add(token, a), a, 1, 250)
    second = login(creds)
    assert single(get(second, "/cart"), a, 1, 250) == x
    api(second, "DELETE", "/cart", 204)


def test_reg_006_duplicate_modifier(point, client):
    a, s = addon(point)
    add(client, a["id"], 1, [mid(s)] * 2, 400)
    empty(client)
    # Контрольный запрос исключает 400 из-за неверной пары ID.
    x = check_addon(client, point, a, s)
    api(client, "DELETE", f"{ITEMS}/{x}")


def test_reg_007_omitted_modifiers(point, client):
    a = dish(point, 250)
    cart = api(client, "POST", ITEMS, 201, dict(menu_item_id=a, quantity=1))
    x = single(cart, a, 1, 250)
    assert single(add(client, a, expected=200), a, 2, 500) == x


@pytest.mark.parametrize(
    "price,n,new,status,code",
    [
        (250, 2, 0, 400, None),
        (50000000, 1, 2, 409, "ORDER_AMOUNT_LIMIT_EXCEEDED"),
    ],
    ids=["008", "010"],
)
def test_reg_quantity(point, client, price, n, new, status, code):
    a = dish(point, price)
    x = single(add(client, a, n), a, n, price * n)
    api(client, "PATCH", f"{ITEMS}/{x}", status, {"quantity": new}, code)
    assert single(get(client, "/cart"), a, n, price * n) == x


def test_reg_009_change_place(point, client):
    q = places()[1]["id"]
    other = [i for i in menu(q) if i["is_available"]]
    if not other:
        pytest.skip("Нет доступного блюда во второй точке")
    row = next((i for i in other if i["base_price"] == 180), other[0])
    b = row["id"]
    assert add(client, dish(point, 250))["place_id"] == point
    for _ in range(2):
        api(client, "DELETE", "/cart", 204)
    cart = add(client, b)
    assert cart["place_id"] == q
    single(cart, b, 1, row["base_price"])


def test_reg_011_first_order_over_limit(point, client):
    price = D("4000.01")
    a = fill(client, point, price)
    order(client, 409, "ORDER_VALUE_LIMIT_EXCEEDED")
    single(get(client, "/cart"), a, 1, price)
    get(client, "/orders/latest", expected=204)


def test_reg_016_first_order_limit(point, client):
    # На dev та же граница достигается 16 порциями по 250 ₽.
    if any(i["is_available"] and i["base_price"] == 1000 for i in menu(point)):
        fill(client, point, 1000, 4)
    else:
        fill(client, point, 250, 16)
    accepted(order(client), 4000)
    empty(client)


def test_reg_024_no_orders(client):
    assert get(client, "/orders/active") == []
    get(client, "/orders/latest", expected=204)


def test_reg_028_stop_list(manager, point, client):
    a = fill(client, point)
    b = dish(point, 120)
    add(client, b)
    try:
        availability(manager, point, "MENU_ITEM", b, False)
        cart = get(client, "/cart")
        assert cart["total_amount"] is None and len(cart["items"]) == 2
        assert {i["menu_item_id"]: i["is_available"] for i in cart["items"]} == {
            a: True,
            b: False,
        }
    finally:
        availability(manager, point, "MENU_ITEM", b, True)
    cart = get(client, "/cart")
    assert cart["total_amount"] == 370 and len(cart["items"]) == 2
    assert {i["menu_item_id"] for i in cart["items"]} == {a, b}
    assert all(i["is_available"] and i["quantity"] == 1 for i in cart["items"])


# Дополнительные проверки API по кейсам без тега. SQL-журнал не проверяется.
def test_tc_015_duplicate_phone():
    creds = credentials()
    register(creds)
    other = dict(creds, password=secrets.token_hex(6))
    api(
        None,
        "POST",
        "/auth/register",
        409,
        dict(other, name="Анна"),
        "PHONE_ALREADY_REGISTERED",
    )
    error = api(None, "POST", "/auth/login", 401, other, "AUTHENTICATION_FAILED")
    assert "access_token" not in error
    empty(login(creds))


def test_tc_001_amount(point, client):
    a, b = dish(point, "33333333.33"), dish(point, "0.01")
    total = D("99999999.99")
    single(add(client, a, 3), a, 3, total)
    api(client, "POST", ITEMS, 409, line(b), "ORDER_AMOUNT_LIMIT_EXCEEDED")
    single(get(client, "/cart"), a, 3, total)
    order(client, 409, "ORDER_VALUE_LIMIT_EXCEEDED")
    single(get(client, "/cart"), a, 3, total)


def test_tc_003_count(point, client):
    a = dish(point, "0.01")
    n = 2147483647
    single(add(client, a, n), a, n, D("21474836.47"))
    api(client, "POST", ITEMS, 409, line(a), "CART_QUANTITY_LIMIT_EXCEEDED")
    single(get(client, "/cart"), a, n, D("21474836.47"))


def test_tc_009_empty_cart(client):
    empty(client)
    error = order(client, 400, "CART_EMPTY")
    assert error["status"] == 400 and error["path"] == "/api/v1/orders"
    assert error["timestamp"] and error["message"] and error["error"]
    get(client, "/orders/latest", expected=204)
    empty(client)


def test_tc_014_pickup_only(point, client):
    a = fill(client, point)
    api(client, "POST", "/orders", 400, dict(order_type="DELIVERY"), "VALIDATION_ERROR")
    single(get(client, "/cart"), a, 1, 250)
    oid = accepted(order(client), 250)
    accepted(get(client, f"/orders/{oid}"), 250)


# Условия из Test IT, которые обычный клиентский API не создаёт.
# REG_012_PHONE и REG_012_PASSWORD (аналогично 013, 014, 017, 022, 023,
# 025) — выделенные профили с историей по кейсу. Корзина пустая.
# Для 005 дополнительно REG_005_ARCHIVE_ID.
# DEV_CONTROL — путь к внешнему Python-скрипту управления стендом, если он есть.
# Вызов: python <скрипт> <номер кейса> <действие> [значение].
# begin сохраняет состояние и замораживает серверное время T по кейсу,
# offset N задаёт T+N секунд (точка остаётся открытой), restore откатывает
# настройки. Для 022 T — вторая неявка.
# status ID ЦЕЛЬ [ПРИЧИНА] подготавливает состояние заказа на стенде.
# Это интерфейс адаптера тестов. Административные URL стенда неизвестны.
def seeded(case):
    phone = os.getenv(f"REG_{case}_PHONE")
    if not phone:
        pytest.skip(f"Нужна история Test IT {case} и REG_{case}_PHONE")
    return dict(phone=phone, password=os.getenv(f"REG_{case}_PASSWORD", "shawarma-dev"))


@contextmanager
def control(case):
    script = os.getenv("DEV_CONTROL")
    if not script:
        pytest.skip(f"Для {case} нужен DEV_CONTROL, см. комментарий у control()")

    def run(action, *args):
        return subprocess.check_output(
            [sys.executable, script, case, action, *map(str, args)],
            text=True,
            timeout=30,
        ).strip()

    try:
        run("begin")
        yield run
    finally:
        run("restore")


def test_reg_004_schedule(manager, point):
    """Менеджер изменяет расписание только на выделенной точке."""
    original = get(None, f"{PLACES}/{point}")
    if (original["opening_time"][:5], original["closing_time"][:5]) != (
        "09:00",
        "22:00",
    ):
        pytest.skip("REG-004 требует расписание 09:00–22:00")
    from datetime import timezone, timedelta

    if datetime.now(timezone(timedelta(hours=5))).hour != 12:
        pytest.skip("REG-004: запуск в 12 часов по Уфе")
    path = f"{PLACES}/{point}/schedule"
    try:
        api(manager, "PATCH", path, body={"closing_time": "21:00"})
        for row in (places()[0], get(None, f"{PLACES}/{point}")):
            assert (
                row["opening_time"][:5] == "09:00"
                and row["closing_time"][:5] == "21:00"
            )
            assert row["status"] == "OPEN"
    finally:
        api(manager, "PATCH", path, body={"closing_time": "22:00"})
        assert get(None, f"{PLACES}/{point}")["closing_time"][:5] == "22:00"


def test_reg_005_archive(manager, point):
    archived = os.getenv("REG_005_ARCHIVE_ID")
    if not archived:
        pytest.skip("Укажите REG_005_ARCHIVE_ID архивного блюда")
    a, s = addon(point)
    b = next((i for i in menu(point) if i["id"] != a["id"] and i["is_available"]), None)
    if not b:
        pytest.skip("Нужно второе доступное блюдо")
    path = f"{PLACES}/{point}/stop-list"

    def update(flag):
        api(
            manager,
            "POST",
            path,
            body={
                "items": [
                    dict(type="MODIFIER", id=mid(s), is_available=flag),
                    dict(type="MENU_ITEM", id=b["id"], is_available=flag),
                ]
            },
        )

    def check(flag):
        rows = {i["id"]: i for i in menu(point)}
        assert int(archived) not in rows and rows[a["id"]]["is_available"]
        assert rows[b["id"]]["is_available"] is flag
        (mod,) = [m for m in rows[a["id"]]["modifiers"] if mid(m) == mid(s)]
        assert mod["is_available"] is flag

    check(True)
    try:
        update(False)
        check(False)
    finally:
        update(True)
    check(True)


@pytest.mark.parametrize(
    "case,state,total,n,price,qty,error",
    [
        ("012", "READY", 20000, 1, "15000.01", 1, "ORDER_VALUE_LIMIT_EXCEEDED"),
        ("013", "COOKING", 2900, 29, "100", 2, "ORDER_QUANTITY_LIMIT_EXCEEDED"),
        ("014", "ACCEPTED", 250, 1, "250", 1, "ACTIVE_ORDER_LIMIT_EXCEEDED"),
        ("017", None, 15000, 10, "1000", 20, None),
    ],
)
def test_reg_active_limits(case, state, total, n, price, qty, error, point):
    token = login(seeded(case))
    (active,) = get(token, "/orders/active")
    detail = get(token, f"/orders/{active['order_id']}")
    assert detail["total_amount"] == total
    assert sum(i["quantity"] for i in detail["items"]) == n
    if state:
        assert detail["status"] == state
    if case != "012":
        assert detail["place_id"] != point
    empty(token)
    a = fill(token, point, price, qty)
    if error:
        order(token, 409, error)
        single(get(token, "/cart"), a, qty, D(price) * qty)
        assert ids(get(token, "/orders/active")) == [active["order_id"]]
    else:
        accepted(order(token), 20000)
        empty(token)


def test_reg_015_active_priority():
    with control("015") as run:
        p = places()[0]["id"]
        creds = credentials()
        register(creds)
        token = login(creds)
        oid = create(token, p)
        run("offset", 10)
        a = fill(token, p)
        order(token, 409, "ACTIVE_ORDER_LIMIT_EXCEEDED")
        single(get(token, "/cart"), a, 1, 250)
        assert ids(get(token, "/orders/active")) == [oid]


def test_reg_018_cooldown():
    with control("018") as run:
        point = places()[0]["id"]
        creds = credentials()
        register(creds)
        token = login(creds)
        first = create(token, point)
        run("offset", 10)
        run("status", first, "CANCELLED", "OUT_OF_STOCK")
        cancelled = get(token, f"/orders/{first}")
        assert cancelled["status"] == "CANCELLED"
        assert cancelled["cancellation_reason"] == "OUT_OF_STOCK"
        start, end = [
            datetime.fromisoformat(cancelled[k].replace("Z", "+00:00"))
            for k in ("created_at", "cancelled_at")
        ]
        assert (end - start).total_seconds() == 10
        a = fill(token, point)
        before = get(token, "/cart")
        run("offset", 59)
        order(token, 409, "ORDER_COOLDOWN_ACTIVE")
        after = get(token, "/cart")
        assert after["items"] == before["items"]
        single(after, a, 1, 250)
        run("offset", 60)
        new = accepted(order(token), 250)
        assert new != first and ids(get(token, "/orders/active")) == [new]


@pytest.mark.parametrize(
    "case,seconds,error",
    [
        ("019", 86400, "ACTIVE_ORDER_LIMIT_EXCEEDED"),
        ("022", 259200, "ORDER_TEMPORARILY_RESTRICTED"),
    ],
)
def test_reg_expiry(case, seconds, error):
    with control(case) as run:
        point = places()[0]["id"]
        if case == "019":
            creds = credentials()
            register(creds)
            token = login(creds)
            old = create(token, point)
            run("status", old, "READY")
            assert get(token, f"/orders/{old}")["status"] == "READY"
        else:
            creds = seeded(case)
            token = login(creds)
        a = fill(token, point)
        run("offset", seconds - 1)
        token = login(creds)
        result = order(token, 409, error)
        if case == "022":
            assert any(c.isdigit() for c in result["message"])
        single(get(token, "/cart"), a, 1, 250)
        run("offset", seconds)
        token = login(creds)
        new = accepted(order(token), 250)
        if case == "019":
            active = get(token, "/orders/active")
            assert ids(active) == [new, old] and active[1]["status"] == "READY"


def test_reg_023_no_shows(point):
    token = login(seeded("023"))
    fill(token, point)
    new = accepted(order(token), 250)
    assert ids(get(token, "/orders/active")) == [new]


def test_reg_025_ordering():
    token = login(seeded("025"))
    for _ in range(2):
        active = get(token, "/orders/active")
        assert ids(active) == [102, 101]
        assert active[0]["created_at"] == active[1]["created_at"]


# Дополнительные проверки опубликованного API.


@pytest.mark.parametrize(
    "field,value",
    [
        ("name", "А"),
        ("name", "А" * 101),
        ("phone", "+7999999999"),
        ("phone", "89999999999"),
        ("phone", "+799999999999"),
        ("password", ""),
    ],
)
def test_invalid_registration(field, value):
    body = dict(credentials(), name="Анна")
    body[field] = value
    api(None, "POST", "/auth/register", 400, body)


@pytest.mark.parametrize("path", ["/cart", "/orders/active", "/orders/latest"])
def test_missing_customer_token(path):
    get(None, path, expected=401)


@pytest.mark.parametrize(
    "bad",
    [
        {"quantity": 0},
        {"quantity": -1},
        {"menu_item_id": 0},
        {"selected_modifiers": [{"modifier_id": 0}]},
        {"quantity": None},
        {"menu_item_id": None},
    ],
)
def test_invalid_cart_input(point, client, bad):
    payload = line(dish(point, 250))
    payload.update(bad)
    api(client, "POST", ITEMS, 400, payload)
    empty(client)


def test_other_customer_cannot_read_order(point, client):
    creds = credentials()
    register(creds)
    other = login(creds)
    oid = create(client, point)
    path = f"/orders/{oid}"
    assert get(client, path)["order_id"] == oid
    get(other, path, expected=404)
    assert get(other, "/orders/active") == []
    get(other, "/orders/latest", expected=204)


def test_cart_variants(point, client):
    a, s = addon(point)
    ident = a["id"]
    plain = single(add(client, ident), ident, 1, a["base_price"])
    cart = add(client, ident, 1, [mid(s)])
    assert len(cart["items"]) == 2
    assert cart["total_amount"] == 2 * a["base_price"] + s["price"]
    variants = {i["item_id"]: i for i in cart["items"]}
    assert variants[plain]["selected_modifiers"] == []
    assert all(i["quantity"] == 1 and i["menu_item_id"] == ident for i in cart["items"])
    (extra,) = [i for k, i in variants.items() if k != plain]
    assert [m["modifier_id"] for m in extra["selected_modifiers"]] == [mid(s)]
    api(client, "DELETE", f"{ITEMS}/{plain}")
    assert (
        single(get(client, "/cart"), ident, 1, a["base_price"] + s["price"], [mid(s)])
        == extra["item_id"]
    )
    api(client, "DELETE", "/cart", 204)
    empty(client)


def test_order_without_required_body(point, client):
    a = fill(client, point)
    api(client, "POST", "/orders", 400, code="VALIDATION_ERROR")
    single(get(client, "/cart"), a, 1, 250)
    get(client, "/orders/latest", expected=204)


def test_dev_order_above_4000(point, client):
    """Отдельная проверка на 4000,10 ₽. REG-011 сохраняет точную границу 4000,01 ₽."""
    if point != 2:
        pytest.skip("Для этого сценария нужен набор данных точки 2")
    a, s = addon(point)
    add(client, a["id"], 15)
    before = add(client, a["id"], 1, [mid(s)])
    assert before["total_amount"] == D("4000.10")
    order(client, 409, "ORDER_VALUE_LIMIT_EXCEEDED")
    after = get(client, "/cart")
    assert (
        after["items"] == before["items"]
        and after["total_amount"] == before["total_amount"]
    )
    get(client, "/orders/latest", expected=204)
