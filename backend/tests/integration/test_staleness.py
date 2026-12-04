"""The bounded staleness and policy-drift sweep (M6).

The sweep is run directly rather than through ARQ: the database effects are what
matter, and the worker wrapper only builds an engine around this function.
"""

from __future__ import annotations

import asyncio
from typing import Any

from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import Settings
from app.workers.jobs import (
    _POLICY_DRIFT,
    _STALE_DEVICES,
    SweepResult,
    WorkerSettings,
    deliver_notifications,
    run_sweep,
    sweep_stale_devices,
)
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
DEVICES = "/api/v1/devices"


def _setup(
    client: TestClient,
) -> tuple[dict[str, str], dict[str, Any], DeviceKeypair]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    return headers, device, key


def _protect(
    client: TestClient, *, policy_version: int = 0, claim: str = "protected"
) -> tuple[dict[str, str], dict[str, Any], DeviceKeypair]:
    headers, device, key = _setup(client)
    response = client.post(
        HEARTBEAT,
        json=signed_heartbeat(
            device,
            key,
            sequence=1,
            protection_state=claim,
            policy_version=policy_version,
        ),
        headers=headers,
    )
    assert response.status_code == 200, response.text
    return headers, device, key


def _backdate_heartbeat(engine: Engine, device_id: str, *, seconds: int) -> None:
    with engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET last_heartbeat_at = now() - make_interval(secs => :age) "
                "WHERE id = :id"
            ),
            {"age": seconds, "id": device_id},
        )


def _state(engine: Engine, device_id: str) -> str:
    with engine.connect() as conn:
        return conn.execute(
            text("SELECT protection_state FROM devices WHERE id = :id"),
            {"id": device_id},
        ).scalar_one()


def _run(
    api_settings: Settings, *, batch: int | None = None, tolerance: int | None = None
) -> SweepResult:
    overrides: dict[str, object] = {}
    if batch is not None:
        overrides["staleness_sweep_batch_size"] = batch
    if tolerance is not None:
        overrides["policy_staleness_tolerance_seconds"] = tolerance
    settings = api_settings.model_copy(update=overrides) if overrides else api_settings

    async def scenario() -> SweepResult:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            return await run_sweep(
                engine=engine, session_factory=factory, settings=settings
            )
        finally:
            await engine.dispose()

    return asyncio.run(scenario())


def test_sweep_flips_only_stale_active_devices(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, stale, _ = _protect(client)
    _fresh_headers, fresh, _ = _protect(client)
    _backdate_heartbeat(db_engine, stale["device_id"], seconds=3600)

    result = _run(api_settings)

    assert result.skipped is False
    assert _state(db_engine, stale["device_id"]) == "OFFLINE_OR_UNREACHABLE"
    assert _state(db_engine, fresh["device_id"]) == "PROTECTED"


def test_sweep_is_idempotent(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    first = _run(api_settings)
    second = _run(api_settings)

    assert first.stale >= 1
    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"
    # The second run has nothing left to change for this device.
    assert second.stale <= first.stale
    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"


def test_sweep_preserves_disabled(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client, claim="disabled")
    assert _state(db_engine, device["device_id"]) == "DISABLED"
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    _run(api_settings)

    # Q-38: protection turned off by the user is never overwritten by the sweep.
    assert _state(db_engine, device["device_id"]) == "DISABLED"


def test_sweep_skips_revoked_devices(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device, _ = _protect(client)
    assert client.delete(f"{DEVICES}/{device['device_id']}", headers=headers).status_code == 204
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    _run(api_settings)

    assert _state(db_engine, device["device_id"]) == "PROTECTED"


def test_sweep_judges_never_reported_devices_from_created_at(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _setup(client)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE devices SET created_at = now() - make_interval(secs => 3600) "
                "WHERE id = :id"
            ),
            {"id": device["device_id"]},
        )

    _run(api_settings)

    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"


def test_sweep_statements_are_bounded() -> None:
    # Each statement is bounded and lock-safe; one run loops over batches.
    assert "LIMIT :batch" in _STALE_DEVICES.text
    assert "FOR UPDATE SKIP LOCKED" in _STALE_DEVICES.text
    assert "LIMIT :batch" in _POLICY_DRIFT.text


def test_sweep_completes_all_batches_in_one_run(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, first, _ = _protect(client)
    _headers, second, _ = _protect(client)
    _backdate_heartbeat(db_engine, first["device_id"], seconds=7200)
    _backdate_heartbeat(db_engine, second["device_id"], seconds=7100)

    result = _run(api_settings, batch=1)

    # Two batches of one: the loop continues until a short batch.
    assert result.stale >= 2
    assert _state(db_engine, first["device_id"]) == "OFFLINE_OR_UNREACHABLE"
    assert _state(db_engine, second["device_id"]) == "OFFLINE_OR_UNREACHABLE"


def test_sweep_writes_no_events_or_notifications(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    _run(api_settings)

    with db_engine.connect() as conn:
        events = conn.execute(
            text("SELECT count(*) FROM protection_events WHERE device_id = :id"),
            {"id": device["device_id"]},
        ).scalar_one()
        outbox = conn.execute(
            text("SELECT count(*) FROM notification_outbox WHERE device_id = :id"),
            {"id": device["device_id"]},
        ).scalar_one()
    # M6 writes neither: no event means M9 has nothing to notify about yet.
    assert events == 0
    assert outbox == 0


def test_sweep_marks_policy_drift_degraded(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=True))
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=False))
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE protection_policies SET created_at = now() - make_interval(secs => :age) "
                "WHERE device_id = :id AND version = 2"
            ),
            {"age": 2 * 86400, "id": device["device_id"]},
        )

    _run(api_settings)

    # Reporting, just not on the newest policy: DEGRADED, not offline.
    assert _state(db_engine, device["device_id"]) == "DEGRADED"


def test_recent_policy_drift_is_tolerated(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=True))
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=False))

    _run(api_settings)

    # A freshly published policy is not a failure (24h provisional tolerance).
    assert _state(db_engine, device["device_id"]) == "PROTECTED"


def test_disabled_account_device_is_still_swept(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE users SET account_status = 'disabled' "
                "WHERE id = (SELECT user_id FROM devices WHERE id = :id)"
            ),
            {"id": device["device_id"]},
        )
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    _run(api_settings)

    # The clock does not care why reports stopped; account status is not a state.
    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"


def test_sweep_can_be_disabled(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    result = asyncio.run(_disabled_run(api_settings))

    assert result == SweepResult(stale=0, drifted=0, skipped=False)
    assert _state(db_engine, device["device_id"]) == "PROTECTED"


async def _disabled_run(api_settings: Settings) -> SweepResult:
    engine = create_async_engine(api_settings.database_url)
    factory = async_sessionmaker(engine, expire_on_commit=False)
    try:
        return await run_sweep(
            engine=engine,
            session_factory=factory,
            settings=api_settings.model_copy(update={"staleness_sweep_enabled": False}),
        )
    finally:
        await engine.dispose()


def test_concurrent_sweeps_are_safe(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device, _ = _protect(client)
    _backdate_heartbeat(db_engine, device["device_id"], seconds=3600)

    async def scenario() -> list[SweepResult]:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            return list(
                await asyncio.gather(
                    run_sweep(engine=engine, session_factory=factory, settings=api_settings),
                    run_sweep(engine=engine, session_factory=factory, settings=api_settings),
                )
            )
        finally:
            await engine.dispose()

    results = asyncio.run(scenario())

    assert any(result.stale >= 1 for result in results)
    assert _state(db_engine, device["device_id"]) == "OFFLINE_OR_UNREACHABLE"


def test_worker_settings_are_deliberately_bounded() -> None:
    assert WorkerSettings.max_tries == 1
    assert len(WorkerSettings.cron_jobs) == 2
    assert {job.name for job in WorkerSettings.cron_jobs} == {
        "cron:sweep_stale_devices",
        "cron:deliver_notifications",
    }
    assert WorkerSettings.functions == [sweep_stale_devices, deliver_notifications]
