"""Review C1/H1: the trusted contact hears when protection stops.

Two parts are covered here:

* C1: a clean ``protection_state="disabled"`` heartbeat alerts an accepted
  contact by default, with no extra opt-in from either side.
* H1: device revocation, an alert pause, and the owner revoking or removing a
  contact each send the contact one fixed notice. These notices skip the
  owner's pause and per-class consent, and are deduplicated per subject.
"""

from __future__ import annotations

import asyncio
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from tests.conftest import (
    access_token_headers,
    enroll_test_device,
    invite_contact,
    signed_heartbeat,
    unique_email,
)
from tests.integration.test_m7_delivery import FakeAdapter, _run

HEARTBEAT = "/api/v1/protection/heartbeat"
CONTACTS = "/api/v1/accountability/contacts"
PREFERENCES = "/api/v1/notifications/preferences"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))


def _notices(engine: Engine) -> list[dict[str, Any]]:
    with engine.connect() as conn:
        rows = conn.execute(
            text(
                "SELECT payload_json->>'reason' AS reason, contact_id, recipient, status "
                "FROM notification_outbox WHERE kind = 'relationship_notice' "
                "ORDER BY created_at"
            )
        ).mappings()
        return [dict(row) for row in rows]


def _pause(client: TestClient, headers: dict[str, str], paused: bool) -> None:
    response = client.put(PREFERENCES, json={"paused": paused}, headers=headers)
    assert response.status_code == 200, response.text


def test_clean_disabled_heartbeat_alerts_contact_by_default(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    # No consents sent at acceptance and no owner permissions changed.
    invite_contact(client, api_settings, headers)
    assert client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    ).status_code == 200

    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=2, protection_state="disabled"),
        headers=headers,
    )

    assert response.status_code == 200, response.text
    assert response.json()["protection_state"] == "DISABLED"
    with db_engine.connect() as conn:
        classes = list(
            conn.execute(
                text(
                    "SELECT payload_json->>'class' FROM notification_outbox "
                    "WHERE kind = 'device_alert'"
                )
            ).scalars()
        )
    assert classes == ["disabled"]


def test_contact_can_still_decline_disabled_alerts(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    invite_contact(client, api_settings, headers, consents={"disabled": False})
    client.post(HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers)

    client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=2, protection_state="disabled"),
        headers=headers,
    )

    with db_engine.connect() as conn:
        assert conn.execute(
            text("SELECT count(*) FROM notification_outbox WHERE kind = 'device_alert'")
        ).scalar_one() == 0


def test_device_revocation_notifies_contact_even_when_paused(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, _key = enroll_test_device(client, headers)
    contact_email = "revoke-device@example.test"
    invite_contact(client, api_settings, headers, email=contact_email)
    _pause(client, headers, True)

    response = client.delete(f"/api/v1/devices/{device['device_id']}", headers=headers)
    assert response.status_code == 204
    adapter = FakeAdapter()
    result = asyncio.run(_run(api_settings, adapter))

    assert [n["reason"] for n in _notices(db_engine)] == [
        "notifications_paused",
        "device_revoked",
    ]
    assert result.sent == 2
    bodies = [call["body"] for call in adapter.calls]
    assert all(call["recipient"] == contact_email for call in adapter.calls)
    assert any("removed a device" in body for body in bodies)
    assert all(call["unsubscribe_url"] is None for call in adapter.calls)


def test_pause_notifies_once_and_unpause_does_not(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    invite_contact(client, api_settings, headers)

    _pause(client, headers, True)
    _pause(client, headers, True)  # already paused: no second notice
    _pause(client, headers, False)
    _pause(client, headers, True)  # same subject, same day: deduplicated

    assert [n["reason"] for n in _notices(db_engine)] == ["notifications_paused"]


def test_owner_revoke_notifies_accepted_contact(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_id, _token = invite_contact(client, api_settings, headers)

    response = client.post(f"{CONTACTS}/{contact_id}/revoke", headers=headers)
    assert response.status_code == 204
    again = client.post(f"{CONTACTS}/{contact_id}/revoke", headers=headers)
    assert again.status_code == 204

    notices = _notices(db_engine)
    assert [n["reason"] for n in notices] == ["contact_revoked"]
    # The notice does not reference the contact row, so it cannot be withdrawn
    # with the contact's other queued work.
    assert notices[0]["contact_id"] is None


def test_owner_remove_notice_survives_hard_delete(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    contact_email = "removed@example.test"
    contact_id, _token = invite_contact(client, api_settings, headers, email=contact_email)

    response = client.delete(f"{CONTACTS}/{contact_id}", headers=headers)
    assert response.status_code == 204
    adapter = FakeAdapter()
    result = asyncio.run(_run(api_settings, adapter))

    assert [n["reason"] for n in _notices(db_engine)] == ["contact_removed"]
    assert result.sent == 1
    assert adapter.calls[0]["recipient"] == contact_email
    assert "removed you as a trusted contact" in adapter.calls[0]["body"]


def test_pending_invitee_gets_no_notice(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        CONTACTS,
        json={"contact_name": "Not Yet", "contact_email": "pending@example.test"},
        headers=headers,
    )
    assert response.status_code == 201
    contact_id = response.json()["contact_id"]

    assert client.post(f"{CONTACTS}/{contact_id}/revoke", headers=headers).status_code == 204
    _pause(client, headers, True)

    assert _notices(db_engine) == []


def test_device_notice_dropped_after_contact_leaves(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, _key = enroll_test_device(client, headers)
    contact_id, _token = invite_contact(client, api_settings, headers)
    assert client.delete(
        f"/api/v1/devices/{device['device_id']}", headers=headers
    ).status_code == 204
    assert client.post(f"{CONTACTS}/{contact_id}/revoke", headers=headers).status_code == 204

    adapter = FakeAdapter()
    result = asyncio.run(_run(api_settings, adapter))

    # Only the removal notice goes out; the device notice is no longer relevant.
    assert result.sent == 1
    assert "removed you as a trusted contact" in adapter.calls[0]["body"]
    statuses = {n["reason"]: n["status"] for n in _notices(db_engine)}
    assert statuses["device_revoked"] == "dead"
