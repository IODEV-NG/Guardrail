"""Disabled-account session behaviour (Q-48, SEC-M4-07, review M1).

Refresh now reads ``users.account_status``: a disabled account cannot renew its
session, and the refresh-token family is revoked so no outstanding token in it
works either. The answer is the contract's ordinary 401 ``invalid_token``.

Access tokens already issued stay valid until they expire (15 minutes), and
device list/detail/revoke still filter by ``user_id`` only; those parts are
unchanged and still pinned here.
"""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from tests.conftest import (
    STRONG_PASSWORD,
    enroll_test_device,
    signed_heartbeat,
    unique_email,
)

HEARTBEAT = "/api/v1/protection/heartbeat"
STATUS = "/api/v1/protection/status"
POLICY = "/api/v1/protection/policy"
DEVICES = "/api/v1/devices"


def _disable(engine: Engine, user_email: str) -> None:
    with engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = 'disabled' WHERE email = :email"),
            {"email": user_email},
        )


def test_disabled_account_session_behaviour(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    client.post("/api/v1/auth/register", json={"email": email, "password": STRONG_PASSWORD})
    login = client.post(
        "/api/v1/auth/login", json={"email": email, "password": STRONG_PASSWORD}
    )
    assert login.status_code == 200, login.text
    tokens = login.json()
    headers = {"Authorization": f"Bearer {tokens['access_token']}"}
    device, key = enroll_test_device(client, headers)

    _disable(db_engine, email)

    # 1. Refresh is refused and the whole token family is revoked.
    refreshed = client.post(
        "/api/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]}
    )
    assert refreshed.status_code == 401, refreshed.text
    assert refreshed.json()["error"]["code"] == "invalid_token"
    with db_engine.connect() as conn:
        live = conn.execute(
            text(
                "SELECT count(*) FROM refresh_tokens rt JOIN users u ON u.id = rt.user_id "
                "WHERE u.email = :email AND rt.revoked_at IS NULL"
            ),
            {"email": email},
        ).scalar_one()
    assert live == 0

    # The access token issued before the account was disabled lives out its TTL.
    fresh_headers = headers

    # 2. Device list still works with a live token.
    listed = client.get(DEVICES, headers=fresh_headers)
    assert listed.status_code == 200
    assert any(item["device_id"] == device["device_id"] for item in listed.json()["devices"])

    # 3. M6 routes do enforce account status.
    heartbeat = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1),
        headers=fresh_headers,
    )
    status = client.get(
        STATUS, params={"device_id": device["device_id"]}, headers=fresh_headers
    )
    policy = client.get(
        POLICY, params={"device_id": device["device_id"]}, headers=fresh_headers
    )
    assert heartbeat.status_code == status.status_code == policy.status_code == 403
    assert heartbeat.json()["error"]["code"] == "account_disabled"

    # 4. Revocation still works while disabled.
    revoked: Any = client.delete(f"{DEVICES}/{device['device_id']}", headers=fresh_headers)
    assert revoked.status_code == 204

    # The disabled account never became the device's protection state.
    with db_engine.connect() as conn:
        state = conn.execute(
            text("SELECT protection_state FROM devices WHERE id = :id"),
            {"id": device["device_id"]},
        ).scalar_one()
    assert state == "UNVERIFIED"
