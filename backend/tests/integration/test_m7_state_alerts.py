"""M7 device-state alerts from heartbeat transitions and the offline sweep."""

from __future__ import annotations

import asyncio
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import Settings
from app.services.email_templates import render_alert
from app.workers.jobs import run_sweep
from tests.conftest import (
    access_token_headers,
    enroll_test_device,
    invite_contact,
    signed_heartbeat,
    unique_email,
)

HEARTBEAT = "/api/v1/protection/heartbeat"


@pytest.fixture(autouse=True)
def clean_notifications(db_engine: Engine) -> None:
    with db_engine.begin() as conn:
        conn.execute(text("DELETE FROM notification_outbox"))
        conn.execute(text("DELETE FROM notification_quotas"))
        conn.execute(text("DELETE FROM accountability_contacts"))


def _setup(
    client: TestClient, settings: Settings, *, recovery: bool = False
) -> tuple[dict[str, str], dict[str, Any], Any, str]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    contact_id, _token = invite_contact(
        client,
        settings,
        headers,
        consents={"disabled": True, "recovery": recovery},
    )
    permissions: dict[str, bool] = {"disabled": True}
    if recovery:
        permissions["recovery"] = True
    response = client.put(
        "/api/v1/notifications/preferences",
        json={"contacts": [{"contact_id": contact_id, "permissions": permissions}]},
        headers=headers,
    )
    assert response.status_code == 200
    return headers, device, key, contact_id


def _classes(engine: Engine) -> list[str]:
    with engine.connect() as conn:
        return list(
            conn.execute(
                text(
                    "SELECT payload_json->>'class' FROM notification_outbox "
                    "WHERE kind = 'device_alert' ORDER BY created_at"
                )
            ).scalars()
        )


def _state(engine: Engine, device_id: str) -> str:
    with engine.connect() as conn:
        return str(
            conn.execute(
                text("SELECT protection_state FROM devices WHERE id = :id"),
                {"id": device_id},
            ).scalar_one()
        )


async def _sweep(settings: Settings) -> Any:
    engine = create_async_engine(settings.database_url)
    factory = async_sessionmaker(engine, expire_on_commit=False)
    try:
        return await run_sweep(
            engine=engine, session_factory=factory, settings=settings
        )
    finally:
        await engine.dispose()


def test_disabled_and_recovery_transitions_enqueue(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact = _setup(client, api_settings, recovery=True)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    assert _classes(db_engine) == []

    disabled = client.post(
        HEARTBEAT,
        json=signed_heartbeat(
            device, key, sequence=2, protection_state="disabled"
        ),
        headers=headers,
    )
    assert disabled.status_code == 200
    assert disabled.json()["protection_state"] == "DISABLED"
    assert _classes(db_engine) == ["disabled"]

    recovered = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=3), headers=headers
    )
    assert recovered.status_code == 200
    assert recovered.json()["protection_state"] == "PROTECTED"
    assert _classes(db_engine) == ["disabled", "recovery"]


def test_state_changed_at_is_current_metadata_only(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact = _setup(client, api_settings)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    with db_engine.connect() as conn:
        first = conn.execute(
            text("SELECT state_changed_at FROM devices WHERE id = :id"),
            {"id": device["device_id"]},
        ).scalar_one()
    assert first is not None

    assert (
        client.post(
            HEARTBEAT,
            json=signed_heartbeat(device, key, sequence=2, protection_state="disabled"),
            headers=headers,
        ).status_code
        == 200
    )
    with db_engine.connect() as conn:
        second = conn.execute(
            text("SELECT state_changed_at FROM devices WHERE id = :id"),
            {"id": device["device_id"]},
        ).scalar_one()
    assert second > first


def test_offline_alert_fires_at_900_after_sweep_flips_state(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact = _setup(client, api_settings)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET last_heartbeat_at = now() - interval '1000 seconds' "
                "WHERE id = :id"
            ),
            {"id": device["device_id"]},
        )

    result = asyncio.run(_sweep(api_settings))

    assert result.stale >= 1
    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"
    assert _classes(db_engine) == ["offline"]


def test_offline_selection_catches_up_after_downtime_without_storm(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact = _setup(client, api_settings)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET protection_state = 'OFFLINE_OR_UNREACHABLE', "
                "last_heartbeat_at = now() - interval '1 day' WHERE id = :id"
            ),
            {"id": device["device_id"]},
        )

    first = asyncio.run(_sweep(api_settings))
    second = asyncio.run(_sweep(api_settings))

    assert first.alerts == 1
    assert second.alerts == 0
    assert _classes(db_engine) == ["offline"]


def test_recovery_does_not_replay_offline_alerts(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, key, _contact = _setup(client, api_settings)
    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
        ).status_code
        == 200
    )
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET last_heartbeat_at = now() - interval '1000 seconds' "
                "WHERE id = :id"
            ),
            {"id": device["device_id"]},
        )
    asyncio.run(_sweep(api_settings))
    assert _classes(db_engine) == ["offline"]

    assert (
        client.post(
            HEARTBEAT, json=signed_heartbeat(device, key, sequence=2), headers=headers
        ).status_code
        == 200
    )
    asyncio.run(_sweep(api_settings))

    assert _classes(db_engine) == ["offline"]


def test_offline_copy_does_not_assert_tampering() -> None:
    _subject, body = render_alert("offline")

    assert "does not confirm" in body
    assert "tamper" not in body.lower()
    assert "protection was removed" in body
