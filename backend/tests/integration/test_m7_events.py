"""M7 signed events: canonical identity, idempotency, and atomic enqueue."""

from __future__ import annotations

import asyncio
import hashlib
import json
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from app.main import create_app
from app.security.event_signature import (
    SignedEvent,
    canonical_event_bytes,
    event_payload_digest,
    metadata_digest,
)
from app.services.notification_planner import NotificationPlanner
from tests.conftest import (
    DeviceKeypair,
    access_token_headers,
    enroll_test_device,
    invite_contact,
    signed_event,
    unique_email,
)

EVENTS = "/api/v1/protection/events"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))


def _setup(client: TestClient) -> tuple[dict[str, str], dict[str, Any], DeviceKeypair, str, str]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, token = invite_contact(client, client.app.state.settings, headers)  # type: ignore[attr-defined]
    return headers, device, key, contact_id, token


def _count(engine: Engine, statement: str, **params: object) -> int:
    with engine.connect() as conn:
        return int(conn.execute(text(statement), params).scalar_one())


_VECTORS = [
    (
        "V1",
        "11111111-1111-4111-8111-111111111111",
        "22222222-2222-4222-8222-222222222222",
        "33333333-3333-4333-8333-333333333333",
        "policy_tampered",
        "2026-11-08T12:00:00Z",
        "degraded",
        7,
        {"kind": "policy_hash_mismatch", "layer": "vpn"},
        "dbb7e71d3c2575c31ebf0462acaa29b84ace7de3d1114647e6d5b641e7bd3b93",
        "4ce2e96b39877a1970c8cbbb713635feeba2a75359cd6c5499d61dd1a71821c2",
    ),
    (
        "V2",
        "44444444-4444-4444-8444-444444444444",
        "55555555-5555-4555-8555-555555555555",
        "66666666-6666-4666-8666-666666666666",
        "filtering_unavailable",
        "2026-11-08T12:05:00Z",
        "protected",
        3,
        {},
        "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a",
        "06ead3b56ce8ec740a0bb792d87d10e2a2f803eec75e876ae0ee2922c7e5d5f0",
    ),
    (
        "V3",
        "77777777-7777-4777-8777-777777777777",
        "88888888-8888-4888-8888-888888888888",
        "99999999-9999-4999-8999-999999999999",
        "protection_disabled",
        "2026-11-08T12:10:00Z",
        "disabled",
        0,
        {"error_code": "user_toggle"},
        "303f4dbf14bf7a766758b12f2bfd5f58c0a6ceb5dc704349daef318053da1c49",
        "c290f87d95f8fec75a0a792a606734100c8c0015e3c4593713176767936a7bbc",
    ),
]


def _independent_vector(
    device_id: str,
    key_id: str,
    client_event_id: str,
    event_type: str,
    timestamp: str,
    protection_state: str,
    policy_version: int,
    evidence: dict[str, object],
) -> tuple[str, str, str]:
    """Calculate the agreed layout without importing the production encoder."""
    metadata = json.dumps(
        evidence, sort_keys=True, separators=(",", ":"), ensure_ascii=True
    )
    metadata_hash = hashlib.sha256(metadata.encode("ascii")).hexdigest()
    canonical = "\n".join(
        [
            "guardrail-event-v1",
            device_id,
            key_id,
            client_event_id,
            event_type,
            timestamp,
            protection_state,
            str(policy_version),
            metadata_hash,
        ]
    )
    payload_hash = hashlib.sha256(canonical.encode("ascii")).hexdigest()
    return metadata_hash, canonical, payload_hash


@pytest.mark.parametrize(
    "name,device_id,key_id,client_event_id,event_type,timestamp,state,version,evidence,metadata_hash,payload_hash",
    _VECTORS,
)
def test_all_three_vectors_match_independent_calculation(
    name: str,
    device_id: str,
    key_id: str,
    client_event_id: str,
    event_type: str,
    timestamp: str,
    state: str,
    version: int,
    evidence: dict[str, object],
    metadata_hash: str,
    payload_hash: str,
) -> None:
    independent_metadata, independent_canonical, independent_payload = (
        _independent_vector(
            device_id,
            key_id,
            client_event_id,
            event_type,
            timestamp,
            state,
            version,
            evidence,
        )
    )
    event = SignedEvent(
        device_id=uuid.UUID(device_id),
        key_id=uuid.UUID(key_id),
        client_event_id=uuid.UUID(client_event_id),
        event_type=event_type,
        timestamp=timestamp,
        protection_state=state,
        policy_version=version,
        metadata_digest=metadata_digest(evidence),
    )
    canonical = canonical_event_bytes(event)

    assert name in {"V1", "V2", "V3"}
    assert independent_metadata == metadata_hash
    assert independent_payload == payload_hash
    assert canonical.decode("ascii") == independent_canonical
    assert metadata_digest(evidence) == metadata_hash
    assert event_payload_digest(canonical).hex() == payload_hash


def test_v1_canonical_bytes_and_digests_are_fixed() -> None:
    evidence = {"kind": "policy_hash_mismatch", "layer": "vpn"}
    assert metadata_digest(evidence) == (
        "dbb7e71d3c2575c31ebf0462acaa29b84ace7de3d1114647e6d5b641e7bd3b93"
    )
    event = SignedEvent(
        device_id=uuid.UUID("11111111-1111-4111-8111-111111111111"),
        key_id=uuid.UUID("22222222-2222-4222-8222-222222222222"),
        client_event_id=uuid.UUID("33333333-3333-4333-8333-333333333333"),
        event_type="policy_tampered",
        timestamp="2026-11-08T12:00:00Z",
        protection_state="degraded",
        policy_version=7,
        metadata_digest=metadata_digest(evidence),
    )
    canonical = canonical_event_bytes(event)
    assert len(canonical) == 242
    assert canonical.startswith(b"guardrail-event-v1\n")
    assert not canonical.endswith(b"\n")
    assert event_payload_digest(canonical).hex() == (
        "4ce2e96b39877a1970c8cbbb713635feeba2a75359cd6c5499d61dd1a71821c2"
    )


def test_event_is_persisted_and_enqueued_atomically(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    body = signed_event(device, key)

    response = client.post(EVENTS, json=body, headers=headers)

    assert response.status_code == 200, response.text
    payload = response.json()
    assert payload["duplicate"] is False
    assert payload["notification_enqueued"] is True
    event = _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    )
    outbox = _count(
        db_engine,
        "SELECT count(*) FROM notification_outbox WHERE event_id = :id",
        id=payload["event_id"],
    )
    assert event == 1
    assert outbox == 1
    state = _count(
        db_engine,
        "SELECT count(*) FROM devices WHERE id = :id AND protection_state = 'UNVERIFIED'",
        id=device["device_id"],
    )
    assert state == 1


def test_same_event_and_digest_is_duplicate(client: TestClient, db_engine: Engine) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    body = signed_event(device, key)
    first = client.post(EVENTS, json=body, headers=headers)
    assert first.status_code == 200

    duplicate = client.post(EVENTS, json=body, headers=headers)

    assert duplicate.status_code == 200
    assert duplicate.json()["duplicate"] is True
    assert duplicate.json()["notification_enqueued"] is False
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    ) == 1


def test_unaccepted_contact_gets_no_event_alert(
    client: TestClient, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    pending = client.post(
        "/api/v1/accountability/contacts",
        json={
            "contact_name": "Not Yet Trusted",
            "contact_email": f"pending-{uuid.uuid4().hex[:10]}@example.test",
        },
        headers=headers,
    )
    assert pending.status_code == 201

    response = client.post(
        EVENTS, json=signed_event(device, key), headers=headers
    )

    assert response.status_code == 200
    event_id = response.json()["event_id"]
    assert _count(
        db_engine,
        "SELECT count(*) FROM notification_outbox WHERE event_id = :id",
        id=event_id,
    ) == 0
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events "
        "WHERE id = :id AND notification_status = 'suppressed'",
        id=event_id,
    ) == 1


def test_same_event_id_with_different_bytes_conflicts(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    body = signed_event(device, key)
    assert client.post(EVENTS, json=body, headers=headers).status_code == 200
    conflicting = signed_event(
        device,
        key,
        client_event_id=str(body["client_event_id"]),
        event_type="filtering_unavailable",
        protection_state="protected",
        policy_version=3,
        evidence={},
    )

    response = client.post(EVENTS, json=conflicting, headers=headers)

    assert response.status_code == 409
    assert response.json()["error"]["code"] == "event_conflict"
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    ) == 1


def test_invalid_or_revoked_key_writes_nothing(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE device_keys SET revoked_at = now() WHERE key_id = :id"),
            {"id": device["key_id"]},
        )

    response = client.post(EVENTS, json=signed_event(device, key), headers=headers)

    assert response.status_code == 401
    assert response.json()["error"]["code"] == "invalid_signature"
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    ) == 0


def test_new_event_outside_timestamp_window_is_refused(client: TestClient) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    stale = (datetime.now(UTC) - timedelta(minutes=10)).strftime("%Y-%m-%dT%H:%M:%SZ")

    response = client.post(
        EVENTS, json=signed_event(device, key, timestamp=stale), headers=headers
    )

    assert response.status_code == 409
    assert response.json()["error"]["code"] == "timestamp_out_of_window"


def test_event_rolls_back_if_alert_planning_fails(
    client: TestClient,
    api_settings: Settings,
    db_engine: Engine,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)

    async def boom(*_args: object, **_kwargs: object) -> int:
        raise RuntimeError("planner unavailable")

    monkeypatch.setattr(NotificationPlanner, "enqueue_for_class", boom)
    with TestClient(create_app(api_settings), raise_server_exceptions=False) as failing:
        response = failing.post(
            EVENTS, json=signed_event(device, key), headers=headers
        )

    assert response.status_code == 500
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    ) == 0
    assert _count(
        db_engine,
        "SELECT count(*) FROM notification_outbox WHERE event_id IS NOT NULL",
    ) == 0


def test_tamper_without_evidence_is_downgraded(
    client: TestClient, db_engine: Engine
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)

    response = client.post(
        EVENTS,
        json=signed_event(device, key, evidence={"kind": "unknown"}),
        headers=headers,
    )

    assert response.status_code == 200
    row = _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE event_type = 'FILTERING_UNAVAILABLE' "
        "AND device_id = :id",
        id=device["device_id"],
    )
    assert row == 1


async def _concurrent(
    app: object, headers: dict[str, str], body: dict[str, object]
) -> list[httpx.Response]:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),  # type: ignore[arg-type]
        base_url="http://test",
    ) as async_client:
        return list(
            await asyncio.gather(
                *[async_client.post(EVENTS, json=body, headers=headers) for _ in range(2)]
            )
        )


def test_concurrent_identical_events_write_one_row(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact_id, _token = _setup(client)
    body = signed_event(device, key)

    responses = asyncio.run(_concurrent(create_app(api_settings), headers, body))

    assert sorted(response.status_code for response in responses) == [200, 200]
    assert sorted(response.json()["duplicate"] for response in responses) == [False, True]
    assert _count(
        db_engine,
        "SELECT count(*) FROM protection_events WHERE device_id = :id",
        id=device["device_id"],
    ) == 1
