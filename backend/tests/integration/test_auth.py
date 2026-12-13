"""Authentication behaviour against real PostgreSQL.

Covers registration, login, rotation, reuse, logout, isolation, and log hygiene.
"""

from __future__ import annotations

import logging

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from tests.conftest import STRONG_PASSWORD, unique_email

REGISTER = "/api/v1/auth/register"
LOGIN = "/api/v1/auth/login"
REFRESH = "/api/v1/auth/refresh"
LOGOUT = "/api/v1/auth/logout"

GENERIC_LOGIN_ERROR = "Invalid email or password."


def register(client: TestClient, email: str, password: str = STRONG_PASSWORD) -> int:
    return client.post(REGISTER, json={"email": email, "password": password}).status_code


def login(client: TestClient, email: str, password: str = STRONG_PASSWORD) -> dict[str, object]:
    response = client.post(LOGIN, json={"email": email, "password": password})
    assert response.status_code == 200, response.text
    return response.json()


def refresh(client: TestClient, token: str) -> object:
    return client.post(REFRESH, json={"refresh_token": token})


# --- Registration ---------------------------------------------------------


def test_registration_creates_an_account(client: TestClient, db_engine: Engine) -> None:
    email = unique_email()

    response = client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})

    assert response.status_code == 202
    assert response.json() == {"status": "accepted"}
    # The response must not carry tokens or the password back.
    assert STRONG_PASSWORD not in response.text

    with db_engine.connect() as conn:
        row = conn.execute(
            text("SELECT password_hash FROM users WHERE email = :email"), {"email": email}
        ).one()
    assert row.password_hash.startswith("$argon2id$")
    assert STRONG_PASSWORD not in row.password_hash


def test_duplicate_registration_is_indistinguishable(
    client: TestClient, db_engine: Engine
) -> None:
    """Enumeration resistance: same status and same body whether or not it exists."""
    email = unique_email()
    first = client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})
    second = client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})

    assert first.status_code == second.status_code == 202
    assert first.json() == second.json()

    with db_engine.connect() as conn:
        count = conn.execute(
            text("SELECT count(*) FROM users WHERE email = :email"), {"email": email}
        ).scalar_one()
    assert count == 1


def test_registration_does_not_reveal_validation_details(client: TestClient) -> None:
    password = "short-pw"

    response = client.post(REGISTER, json={"email": unique_email(), "password": password})

    assert response.status_code == 422
    # Pydantic's default error body echoes the offending input; passwords must not appear.
    assert password not in response.text


def test_registration_normalises_email_case(client: TestClient, db_engine: Engine) -> None:
    email = unique_email()
    assert register(client, email.upper()) == 202

    with db_engine.connect() as conn:
        stored = conn.execute(
            text("SELECT email FROM users WHERE email = :email"), {"email": email}
        ).scalar_one_or_none()
    assert stored == email


# --- Login ----------------------------------------------------------------


def test_login_returns_access_and_refresh_tokens(client: TestClient) -> None:
    email = unique_email()
    register(client, email)

    body = login(client, email)

    assert body["token_type"] == "bearer"
    assert body["expires_in"] == 900
    assert body["access_token"].count(".") == 2
    assert len(str(body["refresh_token"])) >= 40


def test_login_with_wrong_password_fails_generically(client: TestClient) -> None:
    email = unique_email()
    register(client, email)

    response = client.post(LOGIN, json={"email": email, "password": "wrong-password-12345"})

    assert response.status_code == 401
    assert response.json()["error"]["message"] == GENERIC_LOGIN_ERROR
    assert response.headers["www-authenticate"].lower().startswith("bearer")


def test_login_with_unknown_email_fails_identically(client: TestClient) -> None:
    known = unique_email()
    register(client, known)

    wrong_password = client.post(
        LOGIN, json={"email": known, "password": "wrong-password-12345"}
    )
    unknown_email = client.post(
        LOGIN, json={"email": unique_email(), "password": STRONG_PASSWORD}
    )

    assert unknown_email.status_code == wrong_password.status_code == 401
    assert unknown_email.json() == wrong_password.json()


def test_disabled_account_cannot_log_in(client: TestClient, db_engine: Engine) -> None:
    email = unique_email()
    register(client, email)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = 'disabled' WHERE email = :email"),
            {"email": email},
        )

    response = client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD})

    assert response.status_code == 401
    assert response.json()["error"]["message"] == GENERIC_LOGIN_ERROR


@pytest.mark.parametrize("status", ["disabled", "deleted"])
def test_inactive_account_cannot_refresh(
    client: TestClient, db_engine: Engine, status: str
) -> None:
    email = unique_email()
    register(client, email)
    first = login(client, email)
    rotated = refresh(client, str(first["refresh_token"]))
    assert rotated.status_code == 200
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = :status WHERE email = :email"),
            {"status": status, "email": email},
        )

    refused = refresh(client, str(rotated.json()["refresh_token"]))

    assert refused.status_code == 401
    assert refused.json()["error"]["code"] == "invalid_token"
    # Re-enabling the account does not bring the revoked session back.
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = 'active' WHERE email = :email"),
            {"email": email},
        )
    assert refresh(client, str(rotated.json()["refresh_token"])).status_code == 401


# --- Rotation -------------------------------------------------------------


def test_refresh_rotates_the_token(client: TestClient) -> None:
    email = unique_email()
    register(client, email)
    first = login(client, email)

    rotated = refresh(client, str(first["refresh_token"]))

    assert rotated.status_code == 200
    body = rotated.json()
    assert body["refresh_token"] != first["refresh_token"]
    assert body["access_token"]
    assert body["expires_in"] == 900


def test_previous_refresh_token_stops_working(client: TestClient) -> None:
    email = unique_email()
    register(client, email)
    first = login(client, email)
    refresh(client, str(first["refresh_token"]))

    replay = refresh(client, str(first["refresh_token"]))

    assert replay.status_code == 401


def test_reuse_revokes_the_whole_family(client: TestClient) -> None:
    email = unique_email()
    register(client, email)
    first = login(client, email)
    second = refresh(client, str(first["refresh_token"])).json()
    third = refresh(client, str(second["refresh_token"])).json()

    # Replaying the oldest token is reuse: every descendant must die too.
    replay = refresh(client, str(first["refresh_token"]))
    assert replay.status_code == 401
    assert replay.json()["error"]["code"] == "token_reuse_detected"

    assert refresh(client, str(third["refresh_token"])).status_code == 401


def test_refresh_with_garbage_is_rejected(client: TestClient) -> None:
    response = refresh(client, "not-a-real-token")

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_token"


# --- Logout ---------------------------------------------------------------


def test_logout_revokes_the_issued_session(client: TestClient) -> None:
    email = unique_email()
    register(client, email)
    pair = login(client, email)

    response = client.post(LOGOUT, json={"refresh_token": pair["refresh_token"]})

    assert response.status_code == 204
    assert response.content == b""
    assert refresh(client, str(pair["refresh_token"])).status_code == 401


def test_logout_is_idempotent_for_unknown_tokens(client: TestClient) -> None:
    response = client.post(LOGOUT, json={"refresh_token": "unknown-token-value"})

    assert response.status_code == 204


# --- Isolation ------------------------------------------------------------


def test_accounts_cannot_reach_each_other_sessions(
    client: TestClient, db_engine: Engine
) -> None:
    email_a, email_b = unique_email(), unique_email()
    register(client, email_a)
    register(client, email_b)
    pair_a = login(client, email_a)
    pair_b = login(client, email_b)

    rotated_a = refresh(client, str(pair_a["refresh_token"])).json()

    # A's rotation must not disturb B's independent session.
    assert refresh(client, str(pair_b["refresh_token"])).status_code == 200

    with db_engine.connect() as conn:
        user_a = conn.execute(
            text("SELECT id FROM users WHERE email = :email"), {"email": email_a}
        ).scalar_one()
        count = conn.execute(
            text("SELECT count(*) FROM refresh_tokens WHERE user_id = :id"), {"id": user_a}
        ).scalar_one()
    assert count >= 1
    assert rotated_a["refresh_token"] != pair_a["refresh_token"]


def test_logout_revokes_only_the_callers_family(client: TestClient) -> None:
    email_a, email_b = unique_email(), unique_email()
    register(client, email_a)
    register(client, email_b)
    pair_a = login(client, email_a)
    pair_b = login(client, email_b)

    client.post(LOGOUT, json={"refresh_token": pair_a["refresh_token"]})

    assert refresh(client, str(pair_a["refresh_token"])).status_code == 401
    assert refresh(client, str(pair_b["refresh_token"])).status_code == 200


# --- Log hygiene ----------------------------------------------------------


def test_credentials_never_appear_in_logs(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    email = unique_email()
    caplog.set_level(logging.DEBUG)

    register(client, email)
    pair = login(client, email)
    rotated = refresh(client, str(pair["refresh_token"])).json()

    secrets = {
        STRONG_PASSWORD,
        str(pair["access_token"]),
        str(pair["refresh_token"]),
        str(rotated["refresh_token"]),
    }
    for secret in secrets:
        assert secret not in caplog.text
