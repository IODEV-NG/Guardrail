"""ADR-0018: deleting an account removes what it owns and tells its contacts."""

from __future__ import annotations

import asyncio

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from tests.conftest import (
    STRONG_PASSWORD,
    access_token_headers,
    enroll_test_device,
    invite_contact,
    unique_email,
)
from tests.integration.test_m7_delivery import FakeAdapter, _run

DELETE = "/api/v1/auth/account/delete"
LOGIN = "/api/v1/auth/login"
CONTACTS = "/api/v1/accountability/contacts"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))
        conn.execute(text("DELETE FROM password_reset_codes"))


def _count(engine: Engine, sql: str, **params: object) -> int:
    with engine.connect() as conn:
        return int(conn.execute(text(sql), params).scalar_one())


def _user_id(engine: Engine, email: str) -> str | None:
    with engine.connect() as conn:
        value = conn.execute(
            text("SELECT id::text FROM users WHERE email = :email"), {"email": email}
        ).scalar_one_or_none()
        return None if value is None else str(value)


def test_wrong_password_is_403_and_deletes_nothing(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)

    response = client.post(DELETE, json={"password": "not-the-password-123"}, headers=headers)

    assert response.status_code == 403
    assert response.json()["error"]["code"] == "password_incorrect"
    assert _user_id(db_engine, email) is not None


def test_bearer_token_is_required(client: TestClient) -> None:
    response = client.post(DELETE, json={"password": STRONG_PASSWORD})

    assert response.status_code == 401


def test_deletion_removes_the_account_and_everything_it_owns(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    session = client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).json()
    enroll_test_device(client, headers)
    invite_contact(client, api_settings, headers)
    user_id = _user_id(db_engine, email)

    response = client.post(DELETE, json={"password": STRONG_PASSWORD}, headers=headers)

    assert response.status_code == 204, response.text
    assert _user_id(db_engine, email) is None
    for table in ("devices", "refresh_tokens", "accountability_contacts"):
        assert _count(
            db_engine, f"SELECT count(*) FROM {table} WHERE user_id = :id", id=user_id
        ) == 0
    assert client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).status_code == 401
    refreshed = client.post(
        "/api/v1/auth/refresh", json={"refresh_token": session["refresh_token"]}
    )
    assert refreshed.status_code == 401
    # The access token still decodes until it expires, but owns nothing.
    again = client.post(DELETE, json={"password": STRONG_PASSWORD}, headers=headers)
    assert again.status_code == 401
    # The address is free to register again.
    assert access_token_headers(client, email)


def test_accepted_contact_is_told_once_and_the_owner_address_is_then_dropped(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    contact_email = "deleted-owner-contact@example.test"
    invite_contact(client, api_settings, headers, email=contact_email)
    # A pending invitee hears nothing; their invitation goes with the account.
    pending = client.post(
        CONTACTS,
        json={"contact_name": "Pending", "contact_email": "pending-invitee@example.test"},
        headers=headers,
    )
    assert pending.status_code == 201

    deleted = client.post(DELETE, json={"password": STRONG_PASSWORD}, headers=headers)
    assert deleted.status_code == 204
    adapter = FakeAdapter()
    result = asyncio.run(_run(api_settings, adapter))

    assert result.sent == 1
    assert adapter.calls[0]["recipient"] == contact_email
    assert email in adapter.calls[0]["body"]
    assert "deleted their Guardrail account" in adapter.calls[0]["body"]
    with db_engine.connect() as conn:
        payload = conn.execute(
            text(
                "SELECT payload_json FROM notification_outbox "
                "WHERE kind = 'relationship_notice'"
            )
        ).scalar_one()
    assert payload["reason"] == "account_deleted"
    assert "owner_email" not in payload


def test_queued_reset_email_is_removed_with_the_account(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    client.post("/api/v1/auth/password-reset/request", json={"email": email})
    assert _count(
        db_engine, "SELECT count(*) FROM notification_outbox WHERE kind = 'password_reset'"
    ) == 1

    deleted = client.post(DELETE, json={"password": STRONG_PASSWORD}, headers=headers)
    assert deleted.status_code == 204

    assert _count(
        db_engine, "SELECT count(*) FROM notification_outbox WHERE kind = 'password_reset'"
    ) == 0
    assert _count(db_engine, "SELECT count(*) FROM password_reset_codes") == 0
