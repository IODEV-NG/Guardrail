"""ARQ worker: bounded staleness and policy-drift sweeps.

State lives in PostgreSQL; ARQ is only a scheduler. A missed run costs
promptness, never correctness, because the status read evaluates freshness
itself. The sweep is deliberately boring:

- **Database time only.** Every comparison is ``now()`` in SQL, never the
  worker's clock.
- **Bounded.** Each statement handles at most ``staleness_sweep_batch_size``
  rows; the loop stops as soon as a batch comes back short.
- **Overlap-safe.** A session-level advisory lock makes a second worker exit
  immediately; the statements are idempotent even without it.
- **``DISABLED`` preserved.** The staleness statement only selects
  ``PROTECTED``/``DEGRADED``/``UNVERIFIED``, so no code path here can write
  ``DISABLED`` (Q-38).
- **Account-status-agnostic.** A suspended account's device is still swept: the
  clock does not care why reports stopped. The row is simply invisible while the
  account is disabled (403 on read) and accurate when access returns.
- **No events, no outbox.** M6 writes neither ``protection_events`` nor
  ``notification_outbox``; an event row is M7's contract, and the outbox would
  additionally require one (``event_id`` is NOT NULL).

No sweep index is added: Q-41 requires ``EXPLAIN (ANALYZE, BUFFERS)`` evidence
before a supporting index migration, and the bounded batch is acceptable at
Phase 1 scale.
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Any

from arq import cron
from arq.connections import RedisSettings
from sqlalchemy import func, select, text
from sqlalchemy.ext.asyncio import AsyncEngine, AsyncSession, async_sessionmaker

from app.config import Settings, get_settings
from app.database import create_engine, create_session_factory
from app.logging import get_logger
from app.models.devices import Device
from app.services.email_adapter import SmtpEmailAdapter
from app.services.notification_delivery import NotificationDeliveryService
from app.services.notification_planner import NotificationPlanner

logger = get_logger(__name__)

# Arbitrary, stable constant: changing it would let a new worker overlap an old
# one during a rolling deploy.
SWEEP_ADVISORY_LOCK_KEY = 0x67726164

_STALE_DEVICES = text(
    """
    WITH stale AS (
      SELECT id
      FROM devices
      WHERE revoked_at IS NULL
        AND protection_state IN ('PROTECTED', 'DEGRADED', 'UNVERIFIED')
        AND COALESCE(last_heartbeat_at, created_at)
            < now() - make_interval(secs => :warn_after)
      ORDER BY COALESCE(last_heartbeat_at, created_at)
      LIMIT :batch
      FOR UPDATE SKIP LOCKED
    )
    UPDATE devices AS d
    SET protection_state = 'OFFLINE_OR_UNREACHABLE',
        state_changed_at = now(),
        updated_at = now()
    FROM stale
    WHERE d.id = stale.id
    RETURNING d.id
    """
)

_POLICY_DRIFT = text(
    """
    WITH latest AS (
      SELECT DISTINCT ON (device_id) device_id, version, created_at
      FROM protection_policies
      ORDER BY device_id, version DESC
    ),
    candidates AS (
      SELECT d.id
      FROM devices AS d
      JOIN latest ON latest.device_id = d.id
      WHERE d.revoked_at IS NULL
        AND d.protection_state IN ('PROTECTED', 'UNVERIFIED')
        AND d.policy_version < latest.version
        AND latest.created_at < now() - make_interval(secs => :tolerance)
      ORDER BY d.id
      LIMIT :batch
    )
    UPDATE devices AS d
    SET protection_state = 'DEGRADED',
        state_changed_at = now(),
        updated_at = now()
    FROM candidates
    WHERE d.id = candidates.id
    RETURNING d.id
    """
)


@dataclass(frozen=True)
class SweepResult:
    stale: int
    drifted: int
    skipped: bool
    alerts: int = 0


async def _sweep_stale(
    factory: async_sessionmaker[AsyncSession], settings: Settings
) -> int:
    batch = settings.staleness_sweep_batch_size
    total = 0
    while True:
        async with factory() as session:
            result = await session.execute(
                _STALE_DEVICES,
                {
                    "warn_after": settings.heartbeat_warn_after_seconds,
                    "batch": batch,
                },
            )
            count = len(result.scalars().all())
            # One transaction per batch: a crash leaves whole batches applied.
            await session.commit()
        total += count
        if count < batch:
            return total


async def _sweep_drift(
    factory: async_sessionmaker[AsyncSession], settings: Settings
) -> int:
    batch = settings.staleness_sweep_batch_size
    total = 0
    while True:
        async with factory() as session:
            result = await session.execute(
                _POLICY_DRIFT,
                {
                    "tolerance": settings.policy_staleness_tolerance_seconds,
                    "batch": batch,
                },
            )
            count = len(result.scalars().all())
            await session.commit()
        total += count
        if count < batch:
            return total


async def _enqueue_offline_alerts(
    factory: async_sessionmaker[AsyncSession], settings: Settings
) -> int:
    """Current-state offline alerts at the 900 s threshold.

    Selection is state-based, so a backend outage catches up without replaying
    transitions. Contact-scoped dedup makes repeated runs idempotent.
    """
    async with factory() as session:
        statement = (
            select(Device)
            .where(
                Device.revoked_at.is_(None),
                Device.protection_state == "OFFLINE_OR_UNREACHABLE",
                func.coalesce(Device.last_heartbeat_at, Device.created_at)
                < func.now()
                - func.make_interval(
                    0, 0, 0, 0, 0, 0, settings.heartbeat_alert_after_seconds
                ),
            )
            .order_by(func.coalesce(Device.last_heartbeat_at, Device.created_at))
            .limit(settings.staleness_sweep_batch_size)
        )
        devices = list((await session.execute(statement)).scalars().all())
        planner = NotificationPlanner(session, settings)
        count = 0
        for device in devices:
            count += await planner.enqueue_offline(
                device=device,
                anchor=device.last_heartbeat_at or device.created_at,
            )
        await session.commit()
    return count


async def run_sweep(
    *,
    engine: AsyncEngine,
    session_factory: async_sessionmaker[AsyncSession],
    settings: Settings,
) -> SweepResult:
    """Run one sweep. Returns counts; safe to call repeatedly."""
    if not settings.staleness_sweep_enabled:
        return SweepResult(stale=0, drifted=0, skipped=False)

    async with engine.connect() as lock_connection:
        acquired = (
            await lock_connection.execute(
                text("SELECT pg_try_advisory_lock(:key)"),
                {"key": SWEEP_ADVISORY_LOCK_KEY},
            )
        ).scalar_one()
        if not acquired:
            logger.info("heartbeat.sweep_skipped", reason="lock_held")
            return SweepResult(stale=0, drifted=0, skipped=True)
        try:
            stale = await _sweep_stale(session_factory, settings)
            drifted = await _sweep_drift(session_factory, settings)
            alerts = await _enqueue_offline_alerts(session_factory, settings)
        finally:
            await lock_connection.execute(
                text("SELECT pg_advisory_unlock(:key)"),
                {"key": SWEEP_ADVISORY_LOCK_KEY},
            )
            await lock_connection.rollback()

    logger.info("heartbeat.swept", count=stale, kind="staleness")
    logger.info("heartbeat.swept", count=drifted, kind="policy_drift")
    logger.info("notification.enqueued", count=alerts, kind="offline_sweep")
    return SweepResult(stale=stale, drifted=drifted, skipped=False, alerts=alerts)


async def sweep_stale_devices(ctx: dict[str, Any]) -> dict[str, int]:
    """ARQ entry point. Falls back to its own engine when called outside ARQ."""
    factory = ctx.get("session_factory")
    engine = ctx.get("engine")
    settings = ctx.get("settings")
    if factory is None or engine is None or settings is None:
        resolved = get_settings()
        own_engine = create_engine(resolved)
        try:
            result = await run_sweep(
                engine=own_engine,
                session_factory=create_session_factory(own_engine),
                settings=resolved,
            )
        finally:
            await own_engine.dispose()
    else:
        result = await run_sweep(
            engine=engine, session_factory=factory, settings=settings
        )
    return {"stale": result.stale, "drifted": result.drifted, "skipped": int(result.skipped)}


async def deliver_notifications(ctx: dict[str, Any]) -> dict[str, int | bool]:
    """One bounded delivery run. The outbox remains the durable queue."""
    settings = ctx.get("settings")
    factory = ctx.get("session_factory")
    adapter = ctx.get("email_adapter")
    own_engine = None
    if settings is None or factory is None:
        settings = get_settings()
        own_engine = create_engine(settings)
        factory = create_session_factory(own_engine)
    if adapter is None:
        adapter = SmtpEmailAdapter(settings)
    service = NotificationDeliveryService(
        session_factory=factory, settings=settings, adapter=adapter
    )
    try:
        result = await service.run_once()
    finally:
        await service.aclose()
        if own_engine is not None:
            await own_engine.dispose()
    return {
        "claimed": result.claimed,
        "sent": result.sent,
        "retried": result.retried,
        "dead": result.dead,
        "suppressed": result.suppressed,
        "recovered": result.recovered,
        "breaker_open": result.breaker_open,
    }


async def startup(ctx: dict[str, Any]) -> None:
    """Build the worker's own engine and sweep once, so a restart is not blind."""
    settings = get_settings()
    engine = create_engine(settings)
    ctx["settings"] = settings
    ctx["engine"] = engine
    ctx["session_factory"] = create_session_factory(engine)
    await sweep_stale_devices(ctx)


async def shutdown(ctx: dict[str, Any]) -> None:
    engine = ctx.get("engine")
    if engine is not None:
        await engine.dispose()


class WorkerSettings:
    """ARQ configuration. One minute cadence is scheduling, not correctness."""

    functions = [sweep_stale_devices, deliver_notifications]
    cron_jobs = [
        cron(sweep_stale_devices),
        cron(deliver_notifications, second={0, 30}),
    ]
    max_tries = 1
    job_timeout = 180
    on_startup = startup
    on_shutdown = shutdown
    # Read from the environment only: importing this module must not require the
    # API's secret configuration.
    redis_settings = RedisSettings.from_dsn(
        os.environ.get("REDIS_URL", "redis://localhost:6379/0")
    )
