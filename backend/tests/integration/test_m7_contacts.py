"""M7 trusted-contact lifecycle, consent, and owner isolation."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from tests.conftest import (
    access_token_headers,
    enroll_test_device,
    invitation_token_for_contact,
    signed_event,
    unique_email,
    unsubscribe_token_for_contact,
)

CONTACTS = "/api/v1/accountability/contacts"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))


def _invite(
    client: TestClient,
    settings: Settings,
    headers: dict[str, str],
    *,
    email: str | None = None,
) -> tuple[str, str, str]:
    address = email or f"contact-{uuid.uuid4().hex[:10]}@example.test"
    response = client.post(
        CONTACTS,
        json={"contact_name": "Trusted Person", "contact_email": address},
        headers=headers,
    )
    assert response.status_code == 201, response.text
    body = response.json()
    expires = datetime.fromisoformat(body["expires_at"])
    token = invitation_token_for_contact(settings, body["contact_id"])
    return body["contact_id"], token, expires.isoformat()


def _accept(client: TestClient, contact_id: str, token: str, **consents: bool) -> Any:
    return client.post(
        f"{CONTACTS}/{contact_id}/accept",
        json={"token": token, "consents": consents},
    )


def _contact_row(engine: Engine, contact_id: str) -> Any:
    with engine.connect() as conn:
        return conn.execute(
            text("SELECT * FROM accountability_contacts WHERE id = :id"),
            {"id": contact_id},
        ).mappings().one()


def test_invitation_token_is_never_returned_and_is_hashed(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        CONTACTS,
        json={"contact_name": "Person", "contact_email": "person@example.test"},
        headers=headers,
    )

    assert response.status_code == 201
    assert set(response.json()) == {"contact_id", "status", "expires_at"}
    contact_id, token, _ = _invite(client, api_settings, headers)
    row = _contact_row(db_engine, contact_id)
    assert row["invite_token_hash"] != token
    assert len(row["invite_token_hash"]) == 64
    assert token not in response.text


def test_accept_is_single_use_and_wrong_token_is_generic(
    client: TestClient, api_settings: Settings
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_id, token, _ = _invite(client, api_settings, headers)

    wrong = _accept(client, contact_id, "not-the-token")
    first = _accept(client, contact_id, token)
    reuse = _accept(client, contact_id, token)

    assert wrong.status_code == 400
    assert first.status_code == 200
    assert reuse.status_code == 400
    assert wrong.json()["error"]["code"] == "invalid_token"
    assert reuse.json()["error"]["code"] == "invalid_token"


def test_normalized_email_is_unique_and_original_is_preserved(
    client: TestClient, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    first = client.post(
        CONTACTS,
        json={"contact_name": "First", "contact_email": "Mixed.Case@Example.test"},
        headers=headers,
    )
    second = client.post(
        CONTACTS,
        json={"contact_name": "Second", "contact_email": "mixed.case@example.test"},
        headers=headers,
    )

    assert first.status_code == 201
    assert second.status_code == 409
    assert second.json()["error"]["code"] == "contact_exists"
    row = _contact_row(db_engine, first.json()["contact_id"])
    assert row["contact_email"] == "Mixed.Case@Example.test"
    assert row["contact_email_normalized"] == "mixed.case@example.test"


def test_same_email_on_another_account_is_independent(
    client: TestClient, api_settings: Settings
) -> None:
    first_headers = access_token_headers(client, unique_email())
    second_headers = access_token_headers(client, unique_email())

    first = client.post(
        CONTACTS,
        json={"contact_name": "A", "contact_email": "shared@example.test"},
        headers=first_headers,
    )
    second = client.post(
        CONTACTS,
        json={"contact_name": "B", "contact_email": "shared@example.test"},
        headers=second_headers,
    )

    assert first.status_code == second.status_code == 201
    assert first.json()["contact_id"] != second.json()["contact_id"]


def test_owner_scope_hides_other_accounts_contacts(
    client: TestClient, api_settings: Settings
) -> None:
    owner = access_token_headers(client, unique_email())
    stranger = access_token_headers(client, unique_email())
    contact_id, _token, _ = _invite(client, api_settings, owner)

    listing = client.get(CONTACTS, headers=stranger)
    removed = client.delete(f"{CONTACTS}/{contact_id}", headers=stranger)
    revoked = client.post(f"{CONTACTS}/{contact_id}/revoke", headers=stranger)

    assert listing.status_code == 200
    assert listing.json()["contacts"] == []
    assert removed.status_code == revoked.status_code == 404


def test_expired_invitation_cannot_be_accepted(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_id, token, _ = _invite(client, api_settings, headers)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE accountability_contacts SET invite_expires_at = now() - interval '1 hour' "
                "WHERE id = :id"
            ),
            {"id": contact_id},
        )

    response = _accept(client, contact_id, token)

    assert response.status_code == 400
    assert response.json()["error"]["code"] == "invalid_token"


def test_acceptance_records_defaults_and_per_class_consent(
    client: TestClient, api_settings: Settings
) -> None:
    headers = access_token_headers(client, unique_email())
    accepted_id, token, _ = _invite(client, api_settings, headers)
    assert _accept(client, accepted_id, token, disabled=True, filtering=True).status_code == 200

    response = client.get("/api/v1/notifications/preferences", headers=headers)

    assert response.status_code == 200
    contact = response.json()["contacts"][0]
    assert contact["consents"]["offline"] is True
    assert contact["consents"]["tampered"] is True
    assert contact["consents"]["disabled"] is True
    assert contact["consents"]["filtering"] is True
    assert contact["consents"]["recovery"] is False


def test_account_pause_and_owner_permissions_are_persisted(
    client: TestClient, api_settings: Settings
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_id, token, _ = _invite(client, api_settings, headers)
    assert _accept(client, contact_id, token).status_code == 200

    response = client.put(
        "/api/v1/notifications/preferences",
        json={
            "paused": True,
            "contacts": [{"contact_id": contact_id, "permissions": {"recovery": True}}],
        },
        headers=headers,
    )

    assert response.status_code == 200
    body = response.json()
    assert body["paused"] is True
    assert body["contacts"][0]["permissions"]["recovery"] is True


def test_withdrawal_deletes_queued_notifications_and_revokes(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, invite, _ = _invite(client, api_settings, headers)
    assert _accept(client, contact_id, invite).status_code == 200
    assert (
        client.post(
            "/api/v1/protection/events",
            json=signed_event(device, key),
            headers=headers,
        ).status_code
        == 200
    )
    withdrawal = unsubscribe_token_for_contact(api_settings, contact_id)

    response = client.post(
        "/api/v1/accountability/unsubscribe", json={"token": withdrawal}
    )

    assert response.status_code == 204
    row = _contact_row(db_engine, contact_id)
    assert row["verification_status"] == "revoked"
    with db_engine.connect() as conn:
        remaining = conn.execute(
            text(
                "SELECT count(*) FROM notification_outbox "
                "WHERE contact_id = :id AND status IN ('pending', 'retrying')"
            ),
            {"id": contact_id},
        ).scalar_one()
    assert remaining == 0


def test_owner_remove_deletes_contact_and_outbox(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_id, token, _ = _invite(client, api_settings, headers)
    assert _accept(client, contact_id, token).status_code == 200

    response = client.delete(f"{CONTACTS}/{contact_id}", headers=headers)

    assert response.status_code == 204
    with db_engine.connect() as conn:
        assert conn.execute(
            text("SELECT count(*) FROM accountability_contacts WHERE id = :id"),
            {"id": contact_id},
        ).scalar_one() == 0
        assert conn.execute(
            text("SELECT count(*) FROM notification_outbox WHERE contact_id = :id"),
            {"id": contact_id},
        ).scalar_one() == 0
