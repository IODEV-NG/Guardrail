"""Replay protection, duplicate identity, and what must never be logged (M6)."""

from __future__ import annotations

import hashlib
import logging
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from app.main import create_app
from app.security.device_signature import SignedHeartbeat, canonical_signing_bytes
from app.services.heartbeat_service import HeartbeatService
from tests.conftest import (
    access_token_headers,
    canonical_timestamp,
    enroll_test_device,
    signed_heartbeat,
    unique_email,
)

HEARTBEAT = "/api/v1/protection/heartbeat"

_ROW = text(
    "SELECT protection_state, last_sequence, last_heartbeat_at, last_heartbeat_digest "
    "FROM devices WHERE id = :id"
)


def _setup(client: TestClient) -> tuple[dict[str, str], dict[str, Any], Any]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    return headers, device, key


def _row(engine: Engine, device_id: str) -> Any:
    with engine.connect() as conn:
        return conn.execute(_ROW, {"id": device_id}).mappings().one()


def _digest_of(body: dict[str, object]) -> str:
    canonical = canonical_signing_bytes(
        SignedHeartbeat(
            device_id=uuid.UUID(str(body["device_id"])),
            key_id=uuid.UUID(str(body["key_id"])),
            sequence=int(str(body["sequence"])),
            timestamp=str(body["timestamp"]),
            protection_state=str(body["protection_state"]),
            vpn_state=str(body["vpn_state"]),
            network_state=str(body["network_state"]),
            policy_version=int(str(body["policy_version"])),
        )
    )
    return hashlib.sha256(canonical).hexdigest()


# --- Replay and identity --------------------------------------------------


def test_replayed_sequence_is_refused(client: TestClient, db_engine: Engine) -> None:
    headers, device, key = _setup(client)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=2), headers=headers
        ).status_code
        == 200
    )
    before = _row(db_engine, device["device_id"])

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 409
    assert response.json()["error"]["code"] == "sequence_replayed"
    assert _row(db_engine, device["device_id"]) == before


def test_same_sequence_same_payload_is_duplicate(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200
    before = _row(db_engine, device["device_id"])

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 200
    assert response.json()["duplicate"] is True
    assert _row(db_engine, device["device_id"]) == before


def test_same_sequence_different_payload_is_refused(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    before = _row(db_engine, device["device_id"])

    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1, protection_state="degraded"),
        headers=headers,
    )

    assert response.status_code == 409
    assert response.json()["error"]["code"] == "sequence_conflict"
    assert _row(db_engine, device["device_id"])["last_heartbeat_digest"] == before[
        "last_heartbeat_digest"
    ]


def test_equal_sequence_without_stored_digest_is_not_a_duplicate(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200
    # Legacy/unknown identity: the sequence was advanced but no digest exists.
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE devices SET last_heartbeat_digest = NULL WHERE id = :id"),
            {"id": device["device_id"]},
        )

    response = client.post(HEARTBEAT, json=body, headers=headers)

    # A verified duplicate cannot be claimed without proof of identity.
    assert response.status_code == 409
    assert response.json()["error"]["code"] == "sequence_replayed"


# --- Tampering ------------------------------------------------------------


@pytest.mark.parametrize(
    "override",
    [
        {"protection_state": "degraded"},
        {"vpn_state": "disconnected"},
        {"network_state": "offline"},
        {"policy_version": 3},
        {"sequence": 2},
        {"timestamp": "2026-01-01T00:00:00Z"},
    ],
)
def test_signature_over_different_bytes_is_refused(
    client: TestClient, db_engine: Engine, override: dict[str, object]
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    tampered = {**body, **override}  # signed bytes no longer match

    response = client.post(HEARTBEAT, json=tampered, headers=headers)

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"
    assert _row(db_engine, device["device_id"])["last_sequence"] == 0


def test_signature_from_another_device_key_is_refused(client: TestClient) -> None:
    headers, device, _key = _setup(client)
    _other_headers, _other_device, other_key = _setup(client)

    # Correct device identity from the victim, signed by a different real key.
    body = signed_heartbeat(device, other_key, sequence=1)

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"


# --- Timestamps -----------------------------------------------------------


def test_stale_and_future_timestamps_refused(client: TestClient) -> None:
    headers, device, key = _setup(client)
    now = datetime.now(UTC)
    stale = signed_heartbeat(
        device,
        key,
        sequence=1,
        timestamp=canonical_timestamp(now - timedelta(seconds=600)),
    )
    future = signed_heartbeat(
        device,
        key,
        sequence=1,
        timestamp=canonical_timestamp(now + timedelta(seconds=600)),
    )

    assert client.post(HEARTBEAT, json=stale, headers=headers).status_code == 409
    assert client.post(HEARTBEAT, json=future, headers=headers).status_code == 409


def test_retry_outside_skew_window_is_still_duplicate(
    client: TestClient,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200

    async def far_future(self: HeartbeatService) -> datetime:
        return datetime.now(UTC) + timedelta(seconds=600)

    # Identity classification precedes the timestamp window: an identical retry
    # is not mislabelled as a clock error.
    monkeypatch.setattr(HeartbeatService, "_db_now", far_future)
    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 200
    assert response.json()["duplicate"] is True


def test_uppercase_state_is_rejected(client: TestClient) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    body["protection_state"] = "PROTECTED"

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


# --- Restart --------------------------------------------------------------


def test_replay_after_restart_is_refused(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200

    # A fresh application instance over the same database: state is durable, not
    # process memory (and never Redis).
    with TestClient(create_app(api_settings)) as restarted:
        response = restarted.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 200
    assert response.json()["duplicate"] is True


# --- Logging --------------------------------------------------------------


def test_signature_is_not_logged(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 200
    assert str(body["signature"]) not in caplog.text
    assert "guardrail-signature-v1" not in caplog.text


def test_payload_digest_is_not_logged_or_returned(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 200
    assert _digest_of(body) not in caplog.text
    assert _digest_of(body) not in response.text
    assert "digest" not in response.text


def test_payload_is_not_logged(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1, protection_state="disabled")

    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200

    assert "guardrail-signature-v1" not in caplog.text
    assert "device_id=6f" not in caplog.text
    assert str(body["signature"]) not in caplog.text
