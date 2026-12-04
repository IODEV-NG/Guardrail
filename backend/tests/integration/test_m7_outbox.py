"""M7 outbox constraints, contact-scoped dedup, quotas, and privacy."""

from __future__ import annotations

import asyncio
import logging
import uuid
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import Settings
from app.repositories.notifications import NotificationRepository, QuotaDenied
from tests.conftest import (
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


def _seed(client: TestClient, settings: Settings) -> tuple[dict[str, str], Any, str]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, _token = invite_contact(client, settings, headers)
    return headers, device, contact_id


def test_database_rejects_invalid_kind_and_kind_references(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, contact_id = _seed(client, api_settings)
    with pytest.raises(IntegrityError), db_engine.begin() as conn:
        conn.execute(
            text(
                "INSERT INTO notification_outbox "
                "(id, kind, device_id, contact_id, channel, recipient, dedup_key) "
                "VALUES (:id, 'bogus', :device, :contact, 'email', 'x@example.test', 'k1')"
            ),
            {
                "id": uuid.uuid4(),
                "device": device["device_id"],
                "contact": contact_id,
            },
        )
    with pytest.raises(IntegrityError), db_engine.begin() as conn:
        conn.execute(
            text(
                "INSERT INTO notification_outbox "
                "(id, kind, event_id, device_id, contact_id, channel, recipient, dedup_key) "
                "VALUES (:id, 'invitation', NULL, :device, :contact, 'email', "
                "'x@example.test', 'k2')"
            ),
            {
                "id": uuid.uuid4(),
                "device": device["device_id"],
                "contact": contact_id,
            },
        )


def test_composite_event_device_fk_rejects_mismatch(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, first, contact_id = _seed(client, api_settings)
    second, _second_key = enroll_test_device(client, headers, device_name="Tablet")
    response = client.post(
        EVENTS, json=signed_event(first, _second_key), headers=headers
    )
    assert response.status_code == 401  # key does not belong to the first device
    body = signed_event(second, _second_key)
    accepted = client.post(EVENTS, json=body, headers=headers)
    assert accepted.status_code == 200

    with pytest.raises(IntegrityError), db_engine.begin() as conn:
        conn.execute(
            text(
                "INSERT INTO notification_outbox "
                "(id, kind, event_id, device_id, contact_id, channel, recipient, dedup_key) "
                "VALUES (:id, 'event_alert', :event, :device, :contact, 'email', "
                "'x@example.test', 'mismatch')"
            ),
            {
                "id": uuid.uuid4(),
                "event": accepted.json()["event_id"],
                "device": first["device_id"],
                "contact": contact_id,
            },
        )


def test_dedup_is_contact_scoped(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    invite_contact(client, api_settings, headers)
    invite_contact(client, api_settings, headers)
    assert (
        client.post(
            EVENTS, json=signed_event(device, key), headers=headers
        ).status_code
        == 200
    )

    with db_engine.connect() as conn:
        rows = conn.execute(
            text(
                "SELECT contact_id, dedup_key FROM notification_outbox "
                "WHERE kind = 'event_alert'"
            )
        ).all()
    assert len(rows) == 2
    assert len({row.contact_id for row in rows}) == 2
    assert len({row.dedup_key for row in rows}) == 2


def test_durable_quota_serializes_concurrent_consumers(
    api_settings: Settings, db_engine: Engine
) -> None:
    scope_id = uuid.uuid4()

    async def consume() -> bool:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as session:
                try:
                    await NotificationRepository(session).consume_quotas(
                        [("account_day", scope_id, 1)], window="day"
                    )
                    await session.commit()
                    return True
                except QuotaDenied:
                    await session.rollback()
                    return False
        finally:
            await engine.dispose()

    async def scenario() -> list[bool]:
        return list(await asyncio.gather(consume(), consume()))

    results = asyncio.run(scenario())
    assert sorted(results) == [False, True]


def test_no_recipient_or_invitation_token_in_logs(
    client: TestClient,
    api_settings: Settings,
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.INFO)
    email = "private-recipient@example.test"
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Private", "contact_email": email},
        headers=headers,
    )
    assert response.status_code == 201
    assert (
        client.post(
            EVENTS, json=signed_event(device, key), headers=headers
        ).status_code
        == 200
    )

    assert email not in caplog.text
    assert "private-recipient" not in caplog.text
