"""01. Аутентификация персонала: 7 тест-кейсов (TC-AUTH-003..006)."""

import os

import pytest
from conftest import (
    COOK_USERNAME, COOK_PASSWORD, MANAGER_USERNAME, MANAGER_PASSWORD,
    PLACE_ID, jwt_data,
)


# 1. TC-AUTH-001 Успешная авторизация повара.
@pytest.mark.smoke
@pytest.mark.regression
def test_AUTH_001_successful_cook_login(api):
    response = api("POST", "/business/auth/login", json={
        "username": COOK_USERNAME,
        "password": COOK_PASSWORD,
    })
    assert response.status_code == 200, response.text

    data = response.json()
    assert isinstance(data.get("access_token"), str) and data["access_token"]
    assert data.get("token_type") == "Bearer"
    assert data.get("expires_in") == 900
    assert "password" not in data and "password_hash" not in data

    claims = jwt_data(data["access_token"])
    for key in ("sub", "employee_id", "role", "place_id", "full_name", "iat", "exp"):
        assert key in claims
    assert claims["role"] == "COOK"
    assert int(claims["place_id"]) == PLACE_ID
    assert claims["exp"] - claims["iat"] == 900


# 2. TC-AUTH-002 Успешная авторизация менеджера.
@pytest.mark.smoke
@pytest.mark.regression
def test_AUTH_002_successful_manager_login(api):
    response = api("POST", "/business/auth/login", json={
        "username": MANAGER_USERNAME,
        "password": MANAGER_PASSWORD,
    })
    assert response.status_code == 200, response.text

    data = response.json()
    assert isinstance(data.get("access_token"), str) and data["access_token"]
    assert data.get("token_type") == "Bearer"
    assert data.get("expires_in") == 900
    assert "password" not in data and "password_hash" not in data

    claims = jwt_data(data["access_token"])
    for key in ("sub", "employee_id", "role", "place_id", "full_name", "iat", "exp"):
        assert key in claims
    assert claims["role"] == "MANAGER"
    assert int(claims["place_id"]) == PLACE_ID
    assert claims["exp"] - claims["iat"] == 900


# Вспомогательная проверка для негативных сценариев.
def assert_login_denied(response, expected_status):
    assert response.status_code == expected_status, response.text
    data = response.json()
    assert isinstance(data, dict), response.text
    assert not data.get("access_token"), "При ошибке авторизации JWT не должен выдаваться"
    assert isinstance(data.get("code"), str) and data["code"], response.text
    if expected_status == 401:
        assert data["code"] == "AUTHENTICATION_FAILED", response.text


# 3. TC-AUTH-003 Авторизация несуществующего сотрудника.
def test_AUTH_003_login_unknown_employee(api):
    response = api("POST", "/business/auth/login", json={
        "username": "user_not_found_999",
        "password": COOK_PASSWORD,
    })
    assert_login_denied(response, 401)


# 4. TC-AUTH-004 Авторизация с неправильным паролем.
@pytest.mark.regression
def test_AUTH_004_login_wrong_password(api):
    response = api("POST", "/business/auth/login", json={
        "username": COOK_USERNAME,
        "password": "WrongPassword123",
    })
    assert_login_denied(response, 401)


# 5. TC-AUTH-005 Некорректные или отсутствующие обязательные поля.
def test_AUTH_005_login_invalid_required_fields(api):
    # Каждый вариант проверяется отдельным POST-запросом.
    variants = [
        ("отсутствуют оба поля", {}),
        ("отсутствует username", {"password": COOK_PASSWORD}),
        ("отсутствует password", {"username": COOK_USERNAME}),
        ("username равен null", {"username": None, "password": COOK_PASSWORD}),
        ("username пустой", {"username": "", "password": COOK_PASSWORD}),
        ("password равен null", {"username": COOK_USERNAME, "password": None}),
        ("password пустой", {"username": COOK_USERNAME, "password": ""}),
    ]
    for case_name, payload in variants:
        response = api("POST", "/business/auth/login", json=payload)
        try:
            assert_login_denied(response, 400)
        except AssertionError as error:
            pytest.fail(f"Вариант «{case_name}», тело {payload!r}: {error}")


# 6. TC-AUTH-006 Пароль длиннее 72 байт UTF-8.
def test_AUTH_006_login_password_longer_than_72_bytes(api):
    long_password = "A" * 73  # 73 ASCII-символа = 73 байта UTF-8.
    assert len(long_password.encode("utf-8")) == 73

    response = api("POST", "/business/auth/login", json={
        "username": COOK_USERNAME,
        "password": long_password,
    })
    assert_login_denied(response, 401)
