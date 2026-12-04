"""Signed heartbeat behaviour end to end (M6).

Every test enrolls a real device with a software P-256 key, signs the canonical
byte string the way a client must, and asserts the database as well as the API.
The database is the source of truth for sequence, digest, and evaluated state.
"""

from __future__ import annotations

import asyncio
import logging
import uuid
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.exc import OperationalError

from app.config import Settings
from app.main import create_app
from app.models.devices import Device
from app.repositories.devices import DeviceRepository
from app.schemas.heartbeat import MAX_SEQUENCE
from tests.conftest import (
    DeviceKeypair,
    access_token_headers,
    enroll_test_device,
    policy_document,
    publish_policy,
    signed_heartbeat,
    unique_email,
)

HEARTBEAT = "/api/v1/protection/heartbeat"
STATUS = "/api/v1/protection/status"
DEVICES = "/api/v1/devices"

_ROW = text(
    "SELECT protection_state, policy_version, last_sequence, last_heartbeat_at, "
    "last_heartbeat_digest, updated_at, revoked_at FROM devices WHERE id = :id"
)


def _setup(
    client: TestClient, *, email: str | None = None, key: DeviceKeypair | None = None
) -> tuple[dict[str, str], dict[str, Any], DeviceKeypair]:
    headers = access_token_headers(client, email or unique_email())
    device, resolved = enroll_test_device(client, headers, key=key)
    return headers, device, resolved


def _row(engine: Engine, device_id: str) -> Any:
    with engine.connect() as conn:
        return conn.execute(_ROW, {"id": device_id}).mappings().one()


def _backdate(engine: Engine, device_id: str, *, seconds: int) -> None:
    with engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET last_heartbeat_at = now() - make_interval(secs => :age) "
                "WHERE id = :id"
            ),
            {"age": seconds, "id": device_id},
        )


def _disable_account(engine: Engine, device_id: str) -> None:
    with engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE users SET account_status = 'disabled' "
                "WHERE id = (SELECT user_id FROM devices WHERE id = :id)"
            ),
            {"id": device_id},
        )


# --- Acceptance -----------------------------------------------------------


def test_valid_heartbeat_updates_state_and_sequence(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["protection_state"] == "PROTECTED"
    assert body["sequence"] == 1
    assert body["duplicate"] is False
    row = _row(db_engine, device["device_id"])
    assert row["last_sequence"] == 1
    assert row["protection_state"] == "PROTECTED"
    assert row["last_heartbeat_at"] is not None
    assert len(row["last_heartbeat_digest"]) == 32


def test_protected_without_vpn_is_downgraded(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)

    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1, vpn_state="disconnected"),
        headers=headers,
    )

    assert response.status_code == 200
    assert response.json()["protection_state"] == "DEGRADED"
    assert _row(db_engine, device["device_id"])["protection_state"] == "DEGRADED"


def test_unknown_policy_version_downgrades_protected(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)

    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1, policy_version=5),
        headers=headers,
    )

    assert response.status_code == 200
    assert response.json()["protection_state"] == "UNVERIFIED"
    row = _row(db_engine, device["device_id"])
    # An unknown version is never stored: it would fake compliance.
    assert row["policy_version"] == 0
    assert row["protection_state"] == "UNVERIFIED"


def test_offline_state_cannot_be_reported(client: TestClient) -> None:
    headers, device, key = _setup(client)

    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, protection_state="offline_or_unreachable"),
        headers=headers,
    )

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


def test_policy_acknowledgement_is_monotonic(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=True))
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=False))

    first = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1, policy_version=2),
        headers=headers,
    )
    second = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=2, policy_version=1),
        headers=headers,
    )

    assert first.status_code == second.status_code == 200
    assert first.json()["policy_version"] == 2
    # A decreasing acknowledgement cannot roll the stored value back.
    assert second.json()["policy_version"] == 2
    assert _row(db_engine, device["device_id"])["policy_version"] == 2


# --- Sequence identity ----------------------------------------------------


def test_duplicate_sequence_is_idempotent_200(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200
    before = _row(db_engine, device["device_id"])

    duplicate = client.post(HEARTBEAT, json=body, headers=headers)

    assert duplicate.status_code == 200
    assert duplicate.json()["duplicate"] is True
    after = _row(db_engine, device["device_id"])
    assert after["last_sequence"] == before["last_sequence"] == 1
    assert after["last_heartbeat_digest"] == before["last_heartbeat_digest"]
    assert after["last_heartbeat_at"] == before["last_heartbeat_at"]


def test_same_sequence_different_payload_is_refused(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200
    before = _row(db_engine, device["device_id"])

    conflicting = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=1, protection_state="disabled"),
        headers=headers,
    )

    assert conflicting.status_code == 409
    assert conflicting.json()["error"]["code"] == "sequence_conflict"
    after = _row(db_engine, device["device_id"])
    assert after["protection_state"] == before["protection_state"]
    assert after["last_heartbeat_digest"] == before["last_heartbeat_digest"]


def test_older_sequence_is_refused(client: TestClient, db_engine: Engine) -> None:
    headers, device, key = _setup(client)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=2), headers=headers
        ).status_code
        == 200
    )

    replay = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert replay.status_code == 409
    assert replay.json()["error"]["code"] == "sequence_replayed"
    assert _row(db_engine, device["device_id"])["last_sequence"] == 2


def test_sequence_exhaustion_is_explicit(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    accepted = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=MAX_SEQUENCE),
        headers=headers,
    )
    exhausted = client.post(
        HEARTBEAT,
        json=signed_heartbeat(
            device, key, sequence=MAX_SEQUENCE, protection_state="degraded"
        ),
        headers=headers,
    )
    wrapped = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=MAX_SEQUENCE + 1),
        headers=headers,
    )

    assert accepted.status_code == 200
    # No wraparound: the same sequence with new bytes is a conflict, and the
    # next integer does not exist as a valid sequence.
    assert exhausted.status_code == 409
    assert exhausted.json()["error"]["code"] == "sequence_conflict"
    assert wrapped.status_code == 422
    assert _row(db_engine, device["device_id"])["last_sequence"] == MAX_SEQUENCE


# --- Ownership, revocation, keys -----------------------------------------


def test_foreign_and_unknown_devices_are_404(client: TestClient) -> None:
    _owner_headers, device, key = _setup(client)
    stranger = access_token_headers(client, unique_email())
    body = signed_heartbeat(device, key, sequence=1)

    foreign = client.post(HEARTBEAT, json=body, headers=stranger)
    unknown_body = {**body, "device_id": str(uuid.uuid4())}
    unknown = client.post(HEARTBEAT, json=unknown_body, headers=_owner_headers)

    assert foreign.status_code == unknown.status_code == 404
    assert foreign.json() == unknown.json()
    assert foreign.json()["error"]["code"] == "device_not_found"


def test_revoked_device_is_404(client: TestClient) -> None:
    headers, device, key = _setup(client)
    assert client.delete(f"{DEVICES}/{device['device_id']}", headers=headers).status_code == 204

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "device_revoked"


def test_disabled_account_is_403(client: TestClient, db_engine: Engine) -> None:
    headers, device, key = _setup(client)
    _disable_account(db_engine, device["device_id"])
    before = _row(db_engine, device["device_id"])

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 403
    assert response.json()["error"]["code"] == "account_disabled"
    after = _row(db_engine, device["device_id"])
    # Suspension is authorization, not a protection state.
    assert after["protection_state"] == before["protection_state"]
    assert after["last_sequence"] == 0


def test_unknown_key_id_is_invalid_signature(client: TestClient) -> None:
    headers, device, key = _setup(client)
    body = {**signed_heartbeat(device, key, sequence=1), "key_id": str(uuid.uuid4())}

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"


def test_revoked_key_is_invalid_signature(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE device_keys SET revoked_at = now() WHERE key_id = :id"),
            {"id": device["key_id"]},
        )

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"


def test_key_from_another_device_is_invalid_signature(client: TestClient) -> None:
    headers, first, _first_key = _setup(client)
    _other, second, second_key = _setup(client, email=None)

    # A real key that does not belong to the device named in the payload.
    body = signed_heartbeat(first, second_key, sequence=1)
    body["key_id"] = second["key_id"]

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"


# --- Rate limiting --------------------------------------------------------


def test_heartbeat_is_rate_limited(
    api_settings: Settings, redis_available: str
) -> None:
    limited = api_settings.model_copy(update={"heartbeat_rate_limit_per_device": 2})
    with TestClient(create_app(limited)) as client:
        headers, device, key = _setup(client)
        responses = [
            client.post(
                HEARTBEAT,
                json=signed_heartbeat(device, key, sequence=sequence),
                headers=headers,
            )
            for sequence in (1, 2, 3)
        ]

    assert [response.status_code for response in responses[:2]] == [200, 200]
    assert responses[2].status_code == 429
    assert responses[2].json()["error"]["code"] == "rate_limited"
    assert responses[2].headers["retry-after"] == "60"


def test_foreign_device_does_not_consume_rate_limit(
    api_settings: Settings, redis_available: str
) -> None:
    limited = api_settings.model_copy(update={"heartbeat_rate_limit_per_device": 1})
    with TestClient(create_app(limited)) as client:
        owner, device, key = _setup(client)
        stranger = access_token_headers(client, unique_email())
        body = signed_heartbeat(device, key, sequence=1)

        foreign = [
            client.post(HEARTBEAT, json=body, headers=stranger) for _ in range(3)
        ]
        accepted = client.post(HEARTBEAT, json=body, headers=owner)

    assert [response.status_code for response in foreign] == [404, 404, 404]
    # The victim's quota was never touched by the stranger.
    assert accepted.status_code == 200


def test_revoked_device_does_not_consume_rate_limit(
    api_settings: Settings, redis_available: str
) -> None:
    limited = api_settings.model_copy(update={"heartbeat_rate_limit_per_device": 1})
    with TestClient(create_app(limited)) as client:
        headers, device, key = _setup(client)
        client.delete(f"{DEVICES}/{device['device_id']}", headers=headers)
        body = signed_heartbeat(device, key, sequence=1)

        responses = [client.post(HEARTBEAT, json=body, headers=headers) for _ in range(2)]

    # If the limiter ran first, the second response would be 429.
    assert [response.status_code for response in responses] == [404, 404]


def test_heartbeat_fails_open_when_limiter_unavailable(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    headers, device, key = _setup(client)
    real_limiter = client.app.state.rate_limiter  # type: ignore[union-attr]

    class FlakyLimiter:
        async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
            if key.startswith("heartbeat:"):
                raise ConnectionError("redis unavailable")
            return await real_limiter.hit(key, limit=limit, window_seconds=window_seconds)

    client.app.state.rate_limiter = FlakyLimiter()  # type: ignore[union-attr]
    caplog.set_level(logging.WARNING)

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 200
    assert "rate_limit_unavailable" in caplog.text


def test_database_failure_is_not_reported_as_auth_failure(
    api_settings: Settings, monkeypatch: pytest.MonkeyPatch
) -> None:
    app = create_app(api_settings)
    with TestClient(app, raise_server_exceptions=False) as client:
        headers, device, key = _setup(client)

        async def boom(*_args: object, **_kwargs: object) -> Device:
            raise OperationalError("SELECT 1", {}, Exception("database down"))

        monkeypatch.setattr(DeviceRepository, "get_for_user", boom)
        response = client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        )

    # Q-51: infrastructure failure is 503, never an auth/protocol answer.
    assert response.status_code == 503
    assert response.json()["error"]["code"] == "service_unavailable"
    assert response.status_code not in (401, 403, 404, 409, 422, 429)


# --- Status ---------------------------------------------------------------


def test_status_reports_effective_state(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device, key = _setup(client)
    publish_policy(api_settings, device["device_id"])
    assert (
        client.post(
            HEARTBEAT,
            json=signed_heartbeat(device, key, sequence=1, policy_version=1),
            headers=headers,
        ).status_code
        == 200
    )

    response = client.get(STATUS, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 200
    body = response.json()
    assert body["protection_state"] == "PROTECTED"
    assert body["policy_version"] == 1
    assert body["policy_version_latest"] == 1
    assert body["heartbeat_age_seconds"] is not None


def test_status_is_read_only(client: TestClient, db_engine: Engine) -> None:
    headers, device, key = _setup(client)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    before = _row(db_engine, device["device_id"])

    assert (
        client.get(
            STATUS, params={"device_id": device["device_id"]}, headers=headers
        ).status_code
        == 200
    )

    assert _row(db_engine, device["device_id"]) == before


def test_status_staleness_is_evaluated_without_writing(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    _backdate(db_engine, device["device_id"], seconds=3600)

    response = client.get(STATUS, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 200
    assert response.json()["protection_state"] == "OFFLINE_OR_UNREACHABLE"
    # The read path is truthful but never persists a transition.
    assert _row(db_engine, device["device_id"])["protection_state"] == "PROTECTED"


def test_status_is_ownership_scoped(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    stranger = access_token_headers(client, unique_email())

    foreign = client.get(
        STATUS, params={"device_id": device["device_id"]}, headers=stranger
    )
    unknown = client.get(
        STATUS, params={"device_id": str(uuid.uuid4())}, headers=headers
    )

    assert foreign.status_code == unknown.status_code == 404
    assert foreign.json() == unknown.json()

    client.delete(f"{DEVICES}/{device['device_id']}", headers=headers)
    revoked = client.get(
        STATUS, params={"device_id": device["device_id"]}, headers=headers
    )
    assert revoked.status_code == 404
    assert revoked.json()["error"]["code"] == "device_revoked"


# --- Concurrency ----------------------------------------------------------


async def _concurrent_posts(
    app: object, headers: dict[str, str], bodies: list[dict[str, object]]
) -> list[httpx.Response]:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),  # type: ignore[arg-type]
        base_url="http://test",
    ) as async_client:
        return list(
            await asyncio.gather(
                *[async_client.post(HEARTBEAT, json=body, headers=headers) for body in bodies]
            )
        )


def test_concurrent_identical_sequence_writes_once(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)

    # A fresh app (and therefore fresh engine) for the concurrent requests: a
    # pool created under TestClient's loop must not be reused from another one.
    responses = asyncio.run(_concurrent_posts(create_app(api_settings), headers, [body, body]))

    assert [response.status_code for response in responses] == [200, 200]
    assert sorted(response.json()["duplicate"] for response in responses) == [False, True]
    row = _row(db_engine, device["device_id"])
    assert row["last_sequence"] == 1
    assert len(row["last_heartbeat_digest"]) == 32


def test_concurrent_different_payload_same_sequence_conflicts(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    bodies = [
        signed_heartbeat(device, key, sequence=1),
        signed_heartbeat(device, key, sequence=1, protection_state="degraded"),
    ]

    responses = asyncio.run(_concurrent_posts(create_app(api_settings), headers, bodies))

    assert sorted(response.status_code for response in responses) == [200, 409]
    conflict = next(response for response in responses if response.status_code == 409)
    assert conflict.json()["error"]["code"] == "sequence_conflict"
    assert _row(db_engine, device["device_id"])["last_sequence"] == 1


def test_concurrent_increasing_sequences_are_monotonic(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key = _setup(client)
    bodies = [
        signed_heartbeat(device, key, sequence=5),
        signed_heartbeat(device, key, sequence=6),
    ]

    responses = asyncio.run(_concurrent_posts(create_app(api_settings), headers, bodies))

    assert all(response.status_code in (200, 409) for response in responses)
    assert any(response.status_code == 200 for response in responses)
    # The higher sequence either wins outright or follows a committed 5.
    assert _row(db_engine, device["device_id"])["last_sequence"] == 6
