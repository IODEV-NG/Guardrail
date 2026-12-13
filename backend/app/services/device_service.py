"""Device enrollment, ownership, and revocation rules.

Three properties are deliberate and tested:

1. The owner comes from the authenticated principal only.
2. The active-device cap holds under concurrency: the owner row is locked
   (`SELECT ... FOR UPDATE`) before the count, so simultaneous enrollments
   serialize instead of racing past the limit.
3. The canonical public key is the identity and idempotency anchor - but the
   unique index, not a prior lookup, decides who wins a duplicate race.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import RATE_LIMITED, ApiError
from app.logging import get_logger
from app.models.devices import Device, DeviceKey
from app.repositories.contacts import ContactRepository
from app.repositories.devices import DeviceRepository, KeyOwner
from app.repositories.refresh_tokens import RefreshTokenRepository
from app.repositories.users import UserRepository
from app.security.device_keys import DeviceKeyError, ValidatedDeviceKey, validate_public_key
from app.security.rate_limit import RateLimiter
from app.services.notification_planner import NotificationPlanner

logger = get_logger(__name__)

DEVICE_NOT_FOUND_MESSAGE = "Device not found."
KEY_CONFLICT_MESSAGE = "This device key cannot be registered."

# Internal rejection reason -> (client code, generic client message).
_KEY_ERRORS: dict[str, tuple[str, str]] = {
    "unsupported_algorithm": (
        "unsupported_algorithm",
        "The device key algorithm is not supported.",
    ),
    "unsupported_key_type": (
        "unsupported_algorithm",
        "The device key algorithm is not supported.",
    ),
    "unsupported_curve": (
        "unsupported_algorithm",
        "The device key algorithm is not supported.",
    ),
}


@dataclass(frozen=True)
class EnrollmentResult:
    device_id: UUID
    key_id: UUID
    algorithm: str
    protection_state: str
    enrolled_at: datetime
    created: bool


def _account_key(user_id: UUID) -> str:
    """Rate-limit key: a digest, so the limiter store never holds an identity."""
    return hashlib.sha256(str(user_id).encode("utf-8")).hexdigest()


class DeviceService:
    def __init__(
        self,
        *,
        session: AsyncSession,
        settings: Settings,
        rate_limiter: RateLimiter | None = None,
    ) -> None:
        self._session = session
        self._settings = settings
        self._devices = DeviceRepository(session)
        self._users = UserRepository(session)
        self._tokens = RefreshTokenRepository(session)
        self._contacts = ContactRepository(session)
        self._planner = NotificationPlanner(session, settings)
        self._limiter = rate_limiter

    # --- Enrollment ------------------------------------------------------

    async def enroll(
        self,
        *,
        user_id: UUID,
        device_name: str,
        platform: str,
        os_version: str | None,
        app_version: str | None,
        enrollment_mode: str,
        algorithm: str,
        public_key: str,
    ) -> EnrollmentResult:
        await self._enforce(
            f"device_enroll:account:{_account_key(user_id)}",
            self._settings.device_enroll_limit_per_account,
        )

        validated = self._validate_key(public_key, algorithm)

        # Lock the owner for the whole check-then-insert: this is what makes the
        # cap correct when several enrollments arrive at once.
        user = await self._users.get_by_id(user_id, for_update=True)
        if user is None:
            raise ApiError(
                status_code=401,
                code="invalid_token",
                message="Authentication required.",
                headers={"WWW-Authenticate": "Bearer"},
            )
        if user.account_status != "active":
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot enroll devices.",
            )

        # Idempotent retry first: a retry at the cap must still succeed, because
        # it creates nothing. The unique index still adjudicates real races.
        existing = await self._devices.find_key(validated.canonical_base64)
        if existing is not None:
            return await self._existing_or_conflict(existing, user_id)

        active = await self._devices.count_active(user_id)
        if active >= self._settings.max_devices_per_account:
            raise ApiError(
                status_code=409,
                code="device_limit_reached",
                message="This account cannot add another device.",
            )

        created = await self._devices.create_with_key(
            user_id=user_id,
            device_name=device_name,
            platform=platform,
            os_version=os_version,
            app_version=app_version,
            enrollment_mode=enrollment_mode,
            algorithm=validated.algorithm,
            canonical_public_key=validated.canonical_base64,
        )
        if created is None:
            raced = await self._devices.find_key(validated.canonical_base64)
            if raced is None:
                raise ApiError(
                    status_code=409,
                    code="key_already_registered",
                    message=KEY_CONFLICT_MESSAGE,
                )
            return await self._existing_or_conflict(raced, user_id)

        device, key = created
        await self._session.commit()
        logger.info(
            "device.enrolled",
            device_id=str(device.id),
            user_id=str(user_id),
            platform=device.platform,
        )
        return EnrollmentResult(
            device_id=device.id,
            key_id=key.key_id,
            algorithm=key.algorithm,
            protection_state=device.protection_state,
            enrolled_at=device.created_at,
            created=True,
        )

    async def _existing_or_conflict(
        self, existing: KeyOwner, user_id: UUID
    ) -> EnrollmentResult:
        device = await self._devices.get_for_user(existing.device_id, user_id)
        if (
            existing.user_id == user_id
            and existing.device_revoked_at is None
            and existing.key_revoked_at is None
            and device is not None
        ):
            # Answer with the key that actually matched. A revoked key is not an
            # active enrollment even when its device is still active (SEC-M4-03),
            # and "the latest key" would become a different key after rotation.
            await self._session.commit()
            logger.info("device.enrollment_retried", device_id=str(device.id))
            return EnrollmentResult(
                device_id=device.id,
                key_id=existing.key_id,
                algorithm=existing.algorithm,
                protection_state=device.protection_state,
                enrolled_at=device.created_at,
                created=False,
            )

        # Same key, different account, or a revoked device: identical answer for
        # both, so the caller cannot tell whose key it is or what state it is in.
        await self._session.rollback()
        raise ApiError(
            status_code=409, code="key_already_registered", message=KEY_CONFLICT_MESSAGE
        )

    # --- Reads -----------------------------------------------------------

    async def list_devices(self, user_id: UUID) -> list[Device]:
        return await self._devices.list_for_user(user_id)

    async def get_device(self, *, user_id: UUID, device_id: UUID) -> Device:
        device = await self._devices.get_for_user(device_id, user_id)
        if device is None:
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )
        return device

    async def latest_key(self, device_id: UUID) -> DeviceKey | None:
        return await self._devices.latest_key(device_id)

    # --- Revocation ------------------------------------------------------

    async def revoke(self, *, user_id: UUID, device_id: UUID) -> None:
        """Soft-revoke the device, its active keys, and any device-bound sessions.

        Deliberately does **not** touch `protection_state`. Revoking a device ends
        monitoring for it, so every accepted trusted contact is told, whatever
        their alert preferences or the owner's pause (review H1; this replaces the
        M4 "no notification" decision). M3 sessions are not device-bound, so an
        account session used to enroll is unaffected.
        """
        device = await self._devices.get_for_user(device_id, user_id)
        if device is None:
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )

        if device.revoked_at is not None:
            await self._session.commit()
            logger.info("device.revoke_repeated", device_id=str(device.id))
            return

        await self._devices.revoke(device)
        revoked_sessions = await self._tokens.revoke_for_device(device.id)
        now = (await self._session.execute(select(func.now()))).scalar_one()
        await self._planner.enqueue_relationship_notice(
            owner_id=user_id,
            contacts=await self._contacts.list_for_user(user_id),
            reason="device_revoked",
            subject_id=device.id,
            anchor=now,
        )
        await self._session.commit()
        logger.info(
            "device.revoked",
            device_id=str(device.id),
            user_id=str(user_id),
            refresh_tokens_revoked=revoked_sessions,
        )

    # --- Internals -------------------------------------------------------

    def _validate_key(self, public_key: str, algorithm: str) -> ValidatedDeviceKey:
        try:
            return validate_public_key(public_key, self._settings, algorithm=algorithm)
        except DeviceKeyError as exc:
            # Only the reason is logged; the submitted material never is.
            logger.info("device.key_rejected", reason=exc.reason)
            code, message = _KEY_ERRORS.get(
                exc.reason, ("invalid_public_key", "The device key is not acceptable.")
            )
            raise ApiError(status_code=422, code=code, message=message) from exc

    async def _enforce(self, key: str, limit: int) -> None:
        if self._limiter is None:
            return
        try:
            allowed = await self._limiter.hit(
                key,
                limit=limit,
                window_seconds=self._settings.auth_rate_limit_window_seconds,
            )
        except Exception as exc:  # noqa: BLE001 - documented fail-open policy (ADR-0012)
            logger.warning("rate_limit_unavailable", reason=type(exc).__name__)
            return
        if not allowed:
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many requests. Try again later.",
                headers={"Retry-After": str(self._settings.auth_rate_limit_window_seconds)},
            )
