"""Signed event ingestion.

Pipeline order is the security contract: schema, bearer auth, account, device
ownership, revocation, rate limit, key validity, signature, identity, timestamp,
then one transaction for event + notification status + outbox.
"""

from __future__ import annotations

import hashlib
from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import RATE_LIMITED, ApiError
from app.logging import get_logger
from app.models.devices import DeviceKey
from app.repositories.devices import DeviceRepository
from app.repositories.events import EventRepository
from app.repositories.users import UserRepository
from app.schemas.events import EventRequest, EventResponse
from app.security.device_signature import SignatureError, verify_signature
from app.security.event_signature import (
    SignedEvent,
    canonical_event_bytes,
    event_payload_digest,
    metadata_digest,
)
from app.security.rate_limit import RateLimiter
from app.services.notification_planner import NotificationPlanner, event_effect

logger = get_logger(__name__)

EVENT_NOT_FOUND_MESSAGE = "Device not found."
EVENT_REVOKED_MESSAGE = "This device has been revoked."
INVALID_SIGNATURE_MESSAGE = "The device signature is not valid."


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def _parse_timestamp(value: str) -> datetime:
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)


def _device_key(device_id: UUID) -> str:
    return "event:" + hashlib.sha256(str(device_id).encode("utf-8")).hexdigest()


class EventService:
    def __init__(
        self,
        *,
        session: AsyncSession,
        settings: Settings,
        rate_limiter: RateLimiter | None = None,
    ) -> None:
        self._session = session
        self._settings = settings
        self._limiter = rate_limiter
        self._devices = DeviceRepository(session)
        self._users = UserRepository(session)
        self._events = EventRepository(session)
        self._planner = NotificationPlanner(session, settings)

    async def accept(self, *, user_id: UUID, payload: EventRequest) -> EventResponse:
        payload.validate_for_event_type()

        user = await self._users.get_by_id(user_id)
        if user is None:
            raise ApiError(
                status_code=401,
                code="invalid_token",
                message="Authentication required.",
                headers={"WWW-Authenticate": "Bearer"},
            )
        if user.account_status != "active":
            logger.info("event.rejected", reason="account_disabled")
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot submit protection events.",
            )

        device = await self._devices.get_for_user(payload.device_id, user_id)
        if device is None:
            logger.info("event.rejected", reason="device_not_found")
            raise ApiError(
                status_code=404, code="device_not_found", message=EVENT_NOT_FOUND_MESSAGE
            )
        if device.revoked_at is not None:
            logger.info("event.rejected", reason="device_revoked")
            raise ApiError(
                status_code=404, code="device_revoked", message=EVENT_REVOKED_MESSAGE
            )

        await self._enforce_limit(payload.device_id)
        now = (await self._session.execute(select(func.now()))).scalar_one()

        key = await self._devices.get_key_for_device(payload.device_id, payload.key_id)
        if key is None:
            raise self._signature_error(reason="key_not_found")
        problem = self._key_problem(key, now)
        if problem is not None:
            raise self._signature_error(reason=problem)

        digest_hex = metadata_digest(payload.evidence)
        canonical = canonical_event_bytes(
            SignedEvent(
                device_id=payload.device_id,
                key_id=payload.key_id,
                client_event_id=payload.client_event_id,
                event_type=payload.event_type,
                timestamp=payload.timestamp,
                protection_state=payload.protection_state,
                policy_version=payload.policy_version,
                metadata_digest=digest_hex,
            )
        )
        try:
            verify_signature(
                signature=payload.signature,
                canonical=canonical,
                public_key_b64=key.public_key,
                algorithm=key.algorithm,
            )
        except SignatureError as exc:
            raise self._signature_error(reason=exc.reason) from None

        digest = event_payload_digest(canonical)
        existing = await self._events.find(
            device_id=payload.device_id, client_event_id=payload.client_event_id
        )
        if existing is not None:
            # Identity precedes the timestamp window: a proven-identical retry is
            # a duplicate even when the timestamp has since aged out. Capture
            # scalars before rollback: rollback expires ORM attributes.
            existing_id = existing.id
            duplicate = await self._events.same_digest(event_id=existing_id, digest=digest)
            await self._session.rollback()
            if duplicate:
                logger.info(
                    "event.accepted",
                    event_id=str(existing_id),
                    duplicate=True,
                    notification_enqueued=False,
                )
                return EventResponse(
                    event_id=existing_id, duplicate=True, notification_enqueued=False
                )
            raise ApiError(
                status_code=409,
                code="event_conflict",
                message="This client event id was already used with different content.",
            )

        if abs((_as_utc(now) - _parse_timestamp(payload.timestamp)).total_seconds()) > (
            self._settings.heartbeat_clock_skew_seconds
        ):
            raise ApiError(
                status_code=409,
                code="timestamp_out_of_window",
                message="The event timestamp is outside the accepted window.",
            )

        effect = event_effect(payload.event_type, payload.evidence)
        created = await self._events.insert(
            device_id=payload.device_id,
            client_event_id=payload.client_event_id,
            payload_digest=digest,
            event_type=effect.stored_type,
            severity=effect.severity,
            event_timestamp=_parse_timestamp(payload.timestamp),
            metadata_json=dict(payload.evidence),
        )
        if created is None:
            # A concurrent insert won. Classify against its committed digest.
            raced = await self._events.find(
                device_id=payload.device_id, client_event_id=payload.client_event_id
            )
            if raced is not None:
                raced_id = raced.id
                if await self._events.same_digest(event_id=raced_id, digest=digest):
                    await self._session.rollback()
                    logger.info(
                        "event.accepted",
                        event_id=str(raced_id),
                        duplicate=True,
                        notification_enqueued=False,
                    )
                    return EventResponse(
                        event_id=raced_id,
                        duplicate=True,
                        notification_enqueued=False,
                    )
            await self._session.rollback()
            raise ApiError(
                status_code=409,
                code="event_conflict",
                message="This client event id was already used with different content.",
            )

        enqueued = 0
        if effect.class_ is not None:
            enqueued = await self._planner.enqueue_for_class(
                device=device,
                event_id=created.id,
                class_=effect.class_,
                anchor=_parse_timestamp(payload.timestamp),
            )
        created.notification_status = "enqueued" if enqueued else "suppressed"
        await self._session.commit()

        if effect.downgraded:
            logger.info(
                "event.tamper_downgraded",
                event_id=str(created.id),
                reason="missing_evidence",
            )
        logger.info(
            "event.accepted",
            event_id=str(created.id),
            duplicate=False,
            notification_enqueued=bool(enqueued),
        )
        return EventResponse(
            event_id=created.id,
            duplicate=False,
            notification_enqueued=bool(enqueued),
        )

    def _key_problem(self, key: DeviceKey, now: datetime) -> str | None:
        if key.algorithm != self._settings.device_signature_algorithm:
            return "unsupported_algorithm"
        if key.revoked_at is not None:
            return "key_revoked"
        if key.not_before is not None and _as_utc(key.not_before) > _as_utc(now):
            return "key_not_yet_valid"
        if key.not_after is not None and _as_utc(key.not_after) < _as_utc(now):
            return "key_expired"
        return None

    def _signature_error(self, *, reason: str) -> ApiError:
        # One client code for unknown/revoked/out-of-window/wrong keys.
        logger.info("event.rejected", reason=reason)
        return ApiError(
            status_code=401, code="invalid_signature", message=INVALID_SIGNATURE_MESSAGE
        )

    async def _enforce_limit(self, device_id: UUID) -> None:
        if self._limiter is None:
            return
        try:
            allowed = await self._limiter.hit(
                _device_key(device_id),
                limit=self._settings.heartbeat_rate_limit_per_device,
                window_seconds=self._settings.heartbeat_rate_limit_window_seconds,
            )
        except Exception as exc:  # noqa: BLE001 - documented fail-open policy (ADR-0012)
            logger.warning("rate_limit_unavailable", reason=type(exc).__name__)
            return
        if not allowed:
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many requests. Try again later.",
                headers={
                    "Retry-After": str(self._settings.heartbeat_rate_limit_window_seconds)
                },
            )
