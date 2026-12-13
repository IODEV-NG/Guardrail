"""M7 outbox delivery: handoff boundary, retries, fencing, and suppression."""

from __future__ import annotations

import asyncio
import base64
import threading
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any
from urllib.parse import parse_qs, urlsplit
from uuid import UUID

import pytest
from fastapi.testclient import TestClient
from pydantic import SecretStr
from sqlalchemy import create_engine, text
from sqlalchemy.engine import Engine
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import Settings
from app.repositories.notifications import NotificationRepository
from app.services.email_adapter import (
    ConfigurationEmailError,
    PermanentEmailError,
    TransientEmailError,
)
from app.services.notification_delivery import NotificationDeliveryService
from tests.conftest import (
    access_token_headers,
    enroll_test_device,
    invite_contact,
    signed_event,
    signed_heartbeat,
    unique_email,
)

EVENTS = "/api/v1/protection/events"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))


@dataclass
class FakeAdapter:
    error: Exception | None = None
    on_send: Callable[[], None] | None = None
    calls: list[dict[str, Any]] = field(default_factory=list)
    thread_ids: list[int] = field(default_factory=list)

    def send(
        self,
        *,
        recipient: str,
        subject: str,
        body: str,
        unsubscribe_url: str | None,
    ) -> None:
        self.thread_ids.append(threading.get_ident())
        if self.on_send is not None:
            self.on_send()
        if self.error is not None:
            raise self.error
        self.calls.append(
            {
                "recipient": recipient,
                "subject": subject,
                "body": body,
                "unsubscribe_url": unsubscribe_url,
            }
        )


async def _run(
    settings: Settings,
    adapter: FakeAdapter,
    **overrides: object,
) -> Any:
    merged = settings.model_copy(update=overrides)
    engine = create_async_engine(settings.database_url)
    factory = async_sessionmaker(engine, expire_on_commit=False)
    service = NotificationDeliveryService(
        session_factory=factory, settings=merged, adapter=adapter
    )
    try:
        return await service.run_once()
    finally:
        await service.aclose()
        await engine.dispose()


def _setup(client: TestClient, settings: Settings) -> tuple[dict[str, str], dict[str, Any], str]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, _token = invite_contact(client, settings, headers)
    response = client.post(
        EVENTS, json=signed_event(device, key), headers=headers
    )
    assert response.status_code == 200, response.text
    return headers, device, contact_id


def _invitation_outbox(engine: Engine, contact_id: str) -> Any:
    with engine.connect() as conn:
        return conn.execute(
            text(
                "SELECT id, status, attempt_count, token_ciphertext "
                "FROM notification_outbox "
                "WHERE kind = 'invitation' AND contact_id = :id "
                "ORDER BY created_at DESC LIMIT 1"
            ),
            {"id": contact_id},
        ).mappings().one()


def _outbox(engine: Engine, event_id: str | None = None) -> Any:
    with engine.connect() as conn:
        if event_id is None:
            return conn.execute(
                text(
                    "SELECT id, status, attempt_count, delivered_at, recipient, "
                    "handoff_token FROM notification_outbox "
                    "WHERE kind = 'event_alert' ORDER BY created_at DESC LIMIT 1"
                )
            ).mappings().one()
        return conn.execute(
            text(
                "SELECT id, status, attempt_count, delivered_at, recipient, "
                "handoff_token FROM notification_outbox WHERE event_id = :id"
            ),
            {"id": event_id},
        ).mappings().one()


def test_success_means_relay_acceptance_not_delivery(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, _device, _contact = _setup(client, api_settings)
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    assert result.sent == 1
    row = _outbox(db_engine)
    assert row["status"] == "sent"
    assert row["delivered_at"] is None
    assert row["handoff_token"] is None
    assert adapter.calls
    assert threading.get_ident() not in adapter.thread_ids


def test_worker_recovers_random_invitation_token_from_encrypted_copy(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "worker-link@example.test"},
        headers=headers,
    )
    assert response.status_code == 201
    contact_id = response.json()["contact_id"]
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    assert result.sent == 1
    assert adapter.calls
    body = str(adapter.calls[0]["body"])
    url = body.split("Open this link to review and accept: ", 1)[1]
    token = parse_qs(urlsplit(url).query)["token"][0]
    accepted = client.post(
        f"/api/v1/accountability/contacts/{contact_id}/accept",
        json={"token": token},
    )
    assert accepted.status_code == 200
    assert _invitation_outbox(db_engine, contact_id)["token_ciphertext"] is None


def test_wrong_token_key_defers_without_sending_and_recovers_after_rotation(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "wrong-key@example.test"},
        headers=headers,
    )
    assert response.status_code == 201
    contact_id = response.json()["contact_id"]
    wrong = api_settings.model_copy(
        update={
            "contact_token_encryption_key": SecretStr(
                base64.b64encode(bytes(range(32, 64))).decode("ascii")
            )
        }
    )
    adapter = FakeAdapter()

    failed = asyncio.run(_run(wrong, adapter))

    assert failed.retried == 1
    assert adapter.calls == []
    row = _invitation_outbox(db_engine, contact_id)
    assert row["status"] == "retrying"
    assert row["token_ciphertext"] is not None

    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE notification_outbox SET next_attempt_at = now() "
                "WHERE id = :id"
            ),
            {"id": row["id"]},
        )
    recovered = asyncio.run(_run(api_settings, adapter))

    assert recovered.sent == 1
    assert len(adapter.calls) == 1


def test_handoff_marker_is_committed_and_unlocked_before_smtp(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)
    row = _outbox(db_engine)
    sync_engine = create_engine(api_settings.database_url)

    def _assert_unlocked_handoff() -> None:
        with sync_engine.connect() as conn:
            status = conn.execute(
                text(
                    "SELECT status FROM notification_outbox "
                    "WHERE id = :id FOR UPDATE NOWAIT"
                ),
                {"id": row["id"]},
            ).scalar_one()
            assert status == "handed_off"
        sync_engine.dispose()

    adapter = FakeAdapter(on_send=_assert_unlocked_handoff)
    result = asyncio.run(_run(api_settings, adapter))

    assert result.sent == 1


def test_transient_failure_retries_with_backoff(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)

    result = asyncio.run(
        _run(api_settings, FakeAdapter(error=TransientEmailError()))
    )

    assert result.retried == 1
    row = _outbox(db_engine)
    assert row["status"] == "retrying"
    assert row["attempt_count"] == 1
    assert row["handoff_token"] is None


def test_permanent_failure_is_dead_and_redacted(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)

    result = asyncio.run(
        _run(api_settings, FakeAdapter(error=PermanentEmailError()))
    )

    assert result.dead == 1
    row = _outbox(db_engine)
    assert row["status"] == "dead"
    assert row["recipient"] == "redacted@invalid"


def test_fifth_transient_attempt_is_dead(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)
    row = _outbox(db_engine)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE notification_outbox SET status = 'retrying', attempt_count = 4 "
                "WHERE id = :id"
            ),
            {"id": row["id"]},
        )

    result = asyncio.run(
        _run(api_settings, FakeAdapter(error=TransientEmailError()))
    )

    assert result.dead == 1
    row = _outbox(db_engine)
    assert row["status"] == "dead"
    assert row["attempt_count"] == 5


def test_configuration_failure_keeps_retrying_and_opens_breaker(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)

    result = asyncio.run(
        _run(
            api_settings,
            FakeAdapter(error=ConfigurationEmailError()),
            notification_breaker_failures=1,
        )
    )

    assert result.retried == 1
    assert result.breaker_open is True
    row = _outbox(db_engine)
    assert row["status"] == "retrying"


def test_breaker_stops_a_run_after_threshold(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    invite_contact(client, api_settings, headers)
    for _index in range(2):
        response = client.post(
            EVENTS,
            json=signed_event(device, key, client_event_id=str(uuid.uuid4())),
            headers=headers,
        )
        assert response.status_code == 200
    adapter = FakeAdapter(error=TransientEmailError())

    result = asyncio.run(
        _run(
            api_settings,
            adapter,
            notification_batch_size=2,
            notification_concurrency=1,
            notification_breaker_failures=1,
        )
    )

    assert result.breaker_open is True
    assert len(adapter.calls) == 0
    assert result.retried == 1
    assert result.skipped == 1


def test_withdrawal_before_handoff_suppresses_send(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, _device, contact_id = _setup(client, api_settings)
    response = client.post(f"/api/v1/accountability/contacts/{contact_id}/revoke", headers=headers)
    assert response.status_code == 204
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    # The queued tamper alert is withdrawn; the only send is the notice that
    # tells the contact they were removed (review H1).
    assert result.sent == 1
    assert len(adapter.calls) == 1
    assert adapter.calls[0]["subject"] == "Guardrail trusted-contact change"
    assert "removed you as a trusted contact" in adapter.calls[0]["body"]


def test_account_pause_suppresses_queued_work(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, _device, contact_id = _setup(client, api_settings)
    response = client.put(
        "/api/v1/notifications/preferences",
        json={"paused": True, "contacts": [{"contact_id": contact_id, "permissions": {}}]},
        headers=headers,
    )
    assert response.status_code == 200
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    # Pause silences the queued alert, but the contact is told alerts are paused.
    assert _outbox(db_engine)["status"] == "dead"
    assert result.sent == 1
    assert len(adapter.calls) == 1
    assert "paused" in adapter.calls[0]["body"]


def test_obsolete_filtering_alert_is_suppressed(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, _token = invite_contact(
        client, api_settings, headers, consents={"filtering": True}
    )
    permissions = client.put(
        "/api/v1/notifications/preferences",
        json={
            "contacts": [
                {"contact_id": contact_id, "permissions": {"filtering": True}}
            ]
        },
        headers=headers,
    )
    assert permissions.status_code == 200
    response = client.post(
        EVENTS,
        json=signed_event(
            device,
            key,
            event_type="filtering_unavailable",
            protection_state="protected",
            policy_version=0,
            evidence={},
        ),
        headers=headers,
    )
    assert response.status_code == 200
    heartbeat = client.post(
        "/api/v1/protection/heartbeat",
        json=signed_heartbeat(device, key, sequence=1),
        headers=headers,
    )
    assert heartbeat.status_code == 200
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE notification_outbox SET payload_json = jsonb_set("
                "payload_json, '{anchor}', to_jsonb((now() - interval '2 hours')::text)) "
                "WHERE event_id IS NOT NULL"
            )
        )
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    assert result.sent == 0
    assert adapter.calls == []
    assert _outbox(db_engine)["status"] == "dead"


def test_withdrawal_after_marker_cannot_recall_the_send(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, _device, contact_id = _setup(client, api_settings)
    row = _outbox(db_engine)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE notification_outbox SET status = 'retrying' WHERE id = :id"),
            {"id": row["id"]},
        )

    async def scenario() -> bool:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        adapter = FakeAdapter()
        service = NotificationDeliveryService(
            session_factory=factory, settings=api_settings, adapter=adapter
        )
        try:
            handoff = await service._gate(UUID(str(row["id"])))
            assert handoff is not None
            revoked = client.post(
                f"/api/v1/accountability/contacts/{contact_id}/revoke",
                headers=headers,
            )
            assert revoked.status_code == 204
            adapter.send(
                recipient=handoff.recipient,
                subject=handoff.subject,
                body=handoff.body,
                unsubscribe_url=handoff.unsubscribe_url,
            )
            async with factory() as session:
                return await NotificationRepository(session).settle(
                    outbox_id=handoff.outbox_id,
                    token=handoff.token,
                    status="sent",
                )
        finally:
            await service.aclose()
            await engine.dispose()

    assert asyncio.run(scenario()) is True
    assert _outbox(db_engine)["status"] == "sent"


def test_expired_handoff_is_recovered_and_resent(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)
    row = _outbox(db_engine)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE notification_outbox SET status = 'handed_off', "
                "handoff_started_at = now() - interval '20 minutes', "
                "handoff_token = gen_random_uuid(), attempt_count = 1 WHERE id = :id"
            ),
            {"id": row["id"]},
        )
    adapter = FakeAdapter()

    result = asyncio.run(_run(api_settings, adapter))

    assert result.recovered == 1
    assert result.sent == 1
    assert adapter.calls


def test_settlement_is_fenced_by_the_handoff_token(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _setup(client, api_settings)
    row = _outbox(db_engine)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE notification_outbox SET status = 'retrying' WHERE id = :id"),
            {"id": row["id"]},
        )

    async def scenario() -> tuple[bool, bool]:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        service = NotificationDeliveryService(
            session_factory=factory, settings=api_settings, adapter=FakeAdapter()
        )
        try:
            handoff = await service._gate(UUID(str(row["id"])))
            assert handoff is not None
            async with factory() as session:
                repo = NotificationRepository(session)
                wrong = await repo.settle(
                    outbox_id=handoff.outbox_id,
                    token=UUID(int=0),
                    status="sent",
                )
                right = await repo.settle(
                    outbox_id=handoff.outbox_id,
                    token=handoff.token,
                    status="sent",
                )
                return wrong, right
        finally:
            await service.aclose()
            await engine.dispose()

    wrong, right = asyncio.run(scenario())

    assert wrong is False
    assert right is True


def test_template_contains_no_device_label_or_content(
    client: TestClient, api_settings: Settings
) -> None:
    _setup(client, api_settings)
    adapter = FakeAdapter()

    asyncio.run(_run(api_settings, adapter))

    assert adapter.calls
    body = adapter.calls[0]["body"]
    assert "Pixel 8" not in body
    assert "http" not in body
    assert "domain" not in body.lower()
    assert adapter.calls[0]["unsubscribe_url"] is not None
