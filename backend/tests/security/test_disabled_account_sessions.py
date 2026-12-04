"""Q-48: pin the *current* disabled-account session behaviour, without changing it.

SEC-M4-07: account status is enforced on enrollment and policy reads, but
``AuthService.refresh`` never reads ``users.account_status``, and device
list/detail/revoke filter by ``user_id`` only. Q-48 authorises tests, not an M3
contract change, so this module records what the code actually does.

If these assertions fail after a deliberate auth change, update them with that
change; do not "fix" the auth service inside a heartbeat milestone.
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


def test_current_disabled_account_session_behaviour(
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

    # 1. Refresh still succeeds and mints a new access token (observed gap).
    refreshed = client.post(
        "/api/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]}
    )
    assert refreshed.status_code == 200, refreshed.text
    fresh_headers = {"Authorization": f"Bearer {refreshed.json()['access_token']}"}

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
