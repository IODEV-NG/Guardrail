"""Signed heartbeat acceptance, replay identity, and protection-state evaluation.

The pipeline follows the approved order exactly (``docs/m6-plan.md`` §3.4):

.. code-block:: text

    1. schema validation                 (route/schema, no database)
    2. bearer authentication             (dependency, no database)
    3. account status                    -> 403
    4. device ownership                  -> 404 device_not_found
    5. device revocation                 -> 404 device_revoked
    6. per-device rate limit             -> 429 (Redis, fail-open)
    7. key lookup and validity           -> 401 invalid_signature
    8. signature verification            -> 401 invalid_signature
    9. sequence identity classification  -> 409 conflict/replay, or 200 duplicate
    10. timestamp window                 (only for a new sequence)
    11. atomic sequence gate UPDATE      -> 200

Two orderings are deliberate. The rate limiter runs **after** ownership and
revocation, because keying a quota on a body-supplied ``device_id`` before the
caller is authenticated lets a stranger exhaust a victim's budget and induce a
false ``OFFLINE_OR_UNREACHABLE``. And duplicate/replay classification runs
**before** the timestamp window, because an identical retry of an accepted
heartbeat is provably the same message and must not be reported as a clock
error.

What an accepted heartbeat asserts: this device holds the private key registered
as ``key_id``, and at sequence ``N`` it declared the following state and applied
policy version. It asserts nothing about what the device displayed, blocked, or
filtered. ``PROTECTED`` is the server's evaluation of the evidence available; a
missing heartbeat is ``OFFLINE_OR_UNREACHABLE`` and never tampering.
"""

from __future__ import annotations

import hashlib
import hmac
from dataclasses import dataclass
from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import RATE_LIMITED, ApiError
from app.logging import get_logger
from app.models.constants import WIRE_TO_PROTECTION_STATE
from app.models.devices import DeviceKey
from app.repositories.devices import DeviceRepository, HeartbeatIdentity
from app.repositories.policies import PolicyRepository
from app.repositories.users import UserRepository
from app.schemas.heartbeat import (
    HeartbeatRequest,
    HeartbeatResponse,
    ProtectionStatusResponse,
)
from app.security.device_signature import (
    SignatureError,
    SignedHeartbeat,
    canonical_signing_bytes,
    verify_heartbeat_signature,
)
from app.security.rate_limit import RateLimiter
from app.services.notification_planner import NotificationPlanner

logger = get_logger(__name__)

PROTECTED = "PROTECTED"
DEGRADED = "DEGRADED"
UNVERIFIED = "UNVERIFIED"
DISABLED = "DISABLED"
OFFLINE_OR_UNREACHABLE = "OFFLINE_OR_UNREACHABLE"

DEVICE_NOT_FOUND_MESSAGE = "Device not found."
DEVICE_REVOKED_MESSAGE = "This device has been revoked."
INVALID_SIGNATURE_MESSAGE = "The device signature is not valid."


@dataclass(frozen=True)
class StateEvaluation:
    """One evaluated state plus a log-only reason. Never an upgrade."""

    state: str
    reason: str | None = None


@dataclass(frozen=True)
class SignedClaim:
    """The parts of a verified heartbeat that can influence the state value."""

    protection_state: str
    vpn_state: str
    applied_policy_version: int
    applied_version_exists: bool


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def evaluate_effective_state(
    *,
    stored_state: str,
    applied_policy_version: int,
    last_heartbeat_at: datetime | None,
    created_at: datetime,
    now: datetime,
    settings: Settings,
    claim: SignedClaim | None = None,
    latest_policy_version: int | None = None,
    latest_policy_at: datetime | None = None,
) -> StateEvaluation:
    """The single evaluator used by the heartbeat, the status read, and the sweep.

    ``claim`` is present only on the heartbeat path, where the signed payload is
    available. On the read paths the stored state already reflects the last
    accepted claim (including any R3/R4 downgrade applied before it was written),
    so the same rules produce the same answer without inventing inputs.

    Precedence (first match wins): stale heartbeat, VPN contradiction, unknown
    applied policy version, policy drift. Nothing here promotes a state; an
    upgrade requires a new signed heartbeat.
    """
    current = _as_utc(now)
    state = claim.protection_state if claim is not None else stored_state

    # An accepted heartbeat is fresh by definition; judging it by the previous
    # report would flip a device to OFFLINE for recovering.
    observed_at = current if claim is not None else (last_heartbeat_at or created_at)
    if (current - _as_utc(observed_at)).total_seconds() > settings.heartbeat_warn_after_seconds:
        return StateEvaluation(OFFLINE_OR_UNREACHABLE, "stale_heartbeat")

    reason: str | None = None
    effective_version = applied_policy_version

    if claim is not None:
        if claim.applied_version_exists and claim.applied_policy_version > effective_version:
            effective_version = claim.applied_policy_version
        if state == PROTECTED and claim.vpn_state != "connected":
            state, reason = DEGRADED, "vpn_state"
        if (
            state == PROTECTED
            and claim.applied_policy_version != 0
            and not claim.applied_version_exists
        ):
            state, reason = UNVERIFIED, "unknown_policy_version"

    if (
        reason is None
        and state in (PROTECTED, UNVERIFIED)
        and latest_policy_version is not None
        and latest_policy_at is not None
        and effective_version < latest_policy_version
        and (current - _as_utc(latest_policy_at)).total_seconds()
        > settings.policy_staleness_tolerance_seconds
    ):
        state, reason = DEGRADED, "policy_drift"

    return StateEvaluation(state, reason)


def classify_sequence(
    *, last_sequence: int, stored_digest: bytes | None, sequence: int, digest: bytes
) -> str:
    """Classify a request against the accepted heartbeat identity.

    Returns ``new``, ``duplicate``, ``conflict``, or ``replay``. An equal
    sequence with no stored digest cannot be proven identical, so it is treated
    as a replay rather than granted an unverified idempotency claim.
    """
    if sequence > last_sequence:
        return "new"
    if sequence < last_sequence:
        return "replay"
    if stored_digest is None:
        return "replay"
    if hmac.compare_digest(bytes(stored_digest), digest):
        return "duplicate"
    return "conflict"


def _parse_canonical_timestamp(value: str) -> datetime:
    # Schema validation already pinned the exact form; this never "guesses" UTC.
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)


def _outside_skew_window(timestamp: str, now: datetime, skew_seconds: int) -> bool:
    delta = abs((_as_utc(now) - _parse_canonical_timestamp(timestamp)).total_seconds())
    return delta > skew_seconds


def _device_rate_key(device_id: UUID) -> str:
    """Rate-limit key: a digest, so Redis holds no raw device identifier."""
    return f"heartbeat:{hashlib.sha256(str(device_id).encode('utf-8')).hexdigest()}"


def _unauthorised() -> ApiError:
    return ApiError(
        status_code=401,
        code="invalid_token",
        message="Authentication required.",
        headers={"WWW-Authenticate": "Bearer"},
    )


class HeartbeatService:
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
        self._policies = PolicyRepository(session)
        self._planner = NotificationPlanner(session, settings)
        self._limiter = rate_limiter

    # --- Heartbeat --------------------------------------------------------

    async def accept(self, *, user_id: UUID, payload: HeartbeatRequest) -> HeartbeatResponse:
        user = await self._users.get_by_id(user_id)
        if user is None:
            raise _unauthorised()
        if user.account_status != "active":
            # Authorization only: a suspended account never rewrites the
            # device's protection state and is never rendered as DISABLED.
            logger.info(
                "heartbeat.rejected",
                device_id=str(payload.device_id),
                reason="account_disabled",
            )
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot report device protection.",
            )

        device = await self._devices.get_for_user(payload.device_id, user_id)
        if device is None:
            # Unknown and foreign devices are indistinguishable by design.
            logger.info(
                "heartbeat.rejected",
                device_id=str(payload.device_id),
                reason="device_not_found",
            )
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )
        if device.revoked_at is not None:
            logger.info(
                "heartbeat.rejected",
                device_id=str(payload.device_id),
                reason="device_revoked",
            )
            raise ApiError(
                status_code=404, code="device_revoked", message=DEVICE_REVOKED_MESSAGE
            )

        # Only now is a per-device quota spent: the caller owns this device and
        # it is still active.
        await self._enforce_device_limit(payload.device_id)

        now = await self._db_now()
        key = await self._devices.get_key_for_device(payload.device_id, payload.key_id)
        if key is None:
            raise self._signature_error(payload, reason="key_not_found", coarse="key")
        key_problem = self._key_rejection(key, now)
        if key_problem is not None:
            raise self._signature_error(payload, reason=key_problem, coarse="key")

        canonical = canonical_signing_bytes(
            SignedHeartbeat(
                device_id=payload.device_id,
                key_id=payload.key_id,
                sequence=payload.sequence,
                timestamp=payload.timestamp,
                protection_state=payload.protection_state,
                vpn_state=payload.vpn_state,
                network_state=payload.network_state,
                policy_version=payload.policy_version,
            )
        )
        try:
            digest = verify_heartbeat_signature(
                signature=payload.signature,
                canonical=canonical,
                public_key_b64=key.public_key,
                algorithm=key.algorithm,
            )
        except SignatureError as exc:
            raise self._signature_error(payload, reason=exc.reason, coarse="signature") from None

        outcome = classify_sequence(
            last_sequence=device.last_sequence,
            stored_digest=device.last_heartbeat_digest,
            sequence=payload.sequence,
            digest=digest,
        )
        if outcome == "duplicate":
            logger.info(
                "heartbeat.accepted",
                device_id=str(payload.device_id),
                sequence=payload.sequence,
                protection_state=device.protection_state,
                policy_version=device.policy_version,
                duplicate=True,
            )
            return HeartbeatResponse(
                device_id=payload.device_id,
                protection_state=device.protection_state,
                policy_version=device.policy_version,
                sequence=payload.sequence,
                last_heartbeat_at=device.last_heartbeat_at,
                duplicate=True,
            )
        if outcome == "conflict":
            raise self._protocol_error(
                payload,
                code="sequence_conflict",
                message="This sequence was already used with a different payload.",
                reason="sequence_conflict",
                coarse="conflict",
            )
        if outcome == "replay":
            raise self._protocol_error(
                payload,
                code="sequence_replayed",
                message="This heartbeat sequence has already been used.",
                reason="sequence_replayed",
                coarse="sequence",
            )

        if _outside_skew_window(
            payload.timestamp, now, self._settings.heartbeat_clock_skew_seconds
        ):
            raise self._protocol_error(
                payload,
                code="timestamp_out_of_window",
                message="The heartbeat timestamp is outside the accepted window.",
                reason="timestamp_out_of_window",
                coarse="timestamp",
            )

        latest = await self._policies.latest_for_device(payload.device_id)
        acknowledged = 0
        version_exists = False
        if payload.policy_version > 0:
            version_exists = await self._policies.version_exists(
                payload.device_id, payload.policy_version
            )
            acknowledged = payload.policy_version if version_exists else 0
            if not version_exists:
                logger.info(
                    "heartbeat.policy_version_unknown",
                    device_id=str(payload.device_id),
                    policy_version=payload.policy_version,
                )

        evaluation = evaluate_effective_state(
            stored_state=device.protection_state,
            applied_policy_version=device.policy_version,
            last_heartbeat_at=device.last_heartbeat_at,
            created_at=device.created_at,
            now=now,
            settings=self._settings,
            claim=SignedClaim(
                protection_state=WIRE_TO_PROTECTION_STATE[payload.protection_state],
                vpn_state=payload.vpn_state,
                applied_policy_version=payload.policy_version,
                applied_version_exists=version_exists,
            ),
            latest_policy_version=latest.version if latest is not None else None,
            latest_policy_at=latest.created_at if latest is not None else None,
        )
        if evaluation.reason in ("vpn_state", "unknown_policy_version", "policy_drift"):
            logger.info(
                "heartbeat.state_downgraded",
                device_id=str(payload.device_id),
                reason=evaluation.reason,
            )

        previous_state = device.protection_state
        accepted = await self._devices.advance_heartbeat(
            device_id=payload.device_id,
            sequence=payload.sequence,
            digest=digest,
            protection_state=evaluation.state,
            acknowledged_version=acknowledged,
            state_changed=evaluation.state != previous_state,
        )
        if accepted is None:
            # The gate matched no row: a concurrent heartbeat advanced the
            # sequence, or the device was revoked. Classify against fresh data.
            return await self._classify_after_race(payload=payload, digest=digest)

        # The state change and its eligible alerts share this transaction. A
        # failed enqueue rolls the state change back, so a retry re-detects it.
        if evaluation.state != previous_state:
            await self._planner.enqueue_for_transition(
                device=device,
                previous=previous_state,
                current=accepted.protection_state,
                anchor=accepted.state_changed_at or now,
            )

        await self._session.commit()
        logger.info(
            "heartbeat.accepted",
            device_id=str(payload.device_id),
            sequence=payload.sequence,
            protection_state=accepted.protection_state,
            policy_version=accepted.policy_version,
            duplicate=False,
        )
        return HeartbeatResponse(
            device_id=payload.device_id,
            protection_state=accepted.protection_state,
            policy_version=accepted.policy_version,
            sequence=payload.sequence,
            last_heartbeat_at=accepted.last_heartbeat_at,
            duplicate=False,
        )

    # --- Status -----------------------------------------------------------

    async def status(self, *, user_id: UUID, device_id: UUID) -> ProtectionStatusResponse:
        """Read-only effective state. No lock, no UPDATE, no acknowledgement."""
        user = await self._users.get_by_id(user_id)
        if user is None:
            raise _unauthorised()
        if user.account_status != "active":
            logger.info("heartbeat.status_refused", reason="account_disabled")
            raise ApiError(
                status_code=403,
                code="account_disabled",
                message="This account cannot read device protection.",
            )

        device = await self._devices.get_for_user(device_id, user_id)
        if device is None:
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )
        if device.revoked_at is not None:
            raise ApiError(
                status_code=404, code="device_revoked", message=DEVICE_REVOKED_MESSAGE
            )

        latest = await self._policies.latest_for_device(device_id)
        now = await self._db_now()
        evaluation = evaluate_effective_state(
            stored_state=device.protection_state,
            applied_policy_version=device.policy_version,
            last_heartbeat_at=device.last_heartbeat_at,
            created_at=device.created_at,
            now=now,
            settings=self._settings,
            latest_policy_version=latest.version if latest is not None else None,
            latest_policy_at=latest.created_at if latest is not None else None,
        )
        age: int | None = None
        if device.last_heartbeat_at is not None:
            age = max(0, int((_as_utc(now) - _as_utc(device.last_heartbeat_at)).total_seconds()))

        return ProtectionStatusResponse(
            device_id=device_id,
            protection_state=evaluation.state,
            last_heartbeat_at=device.last_heartbeat_at,
            heartbeat_age_seconds=age,
            policy_version=device.policy_version,
            policy_version_latest=latest.version if latest is not None else None,
            evaluated_at=now,
        )

    # --- Internals --------------------------------------------------------

    async def _classify_after_race(
        self, *, payload: HeartbeatRequest, digest: bytes
    ) -> HeartbeatResponse:
        identity: HeartbeatIdentity | None = await self._devices.heartbeat_identity(
            payload.device_id
        )
        if identity is None:
            raise ApiError(
                status_code=404, code="device_not_found", message=DEVICE_NOT_FOUND_MESSAGE
            )
        if identity.revoked_at is not None:
            raise ApiError(
                status_code=404, code="device_revoked", message=DEVICE_REVOKED_MESSAGE
            )
        outcome = classify_sequence(
            last_sequence=identity.last_sequence,
            stored_digest=identity.last_heartbeat_digest,
            sequence=payload.sequence,
            digest=digest,
        )
        if outcome == "duplicate":
            logger.info(
                "heartbeat.accepted",
                device_id=str(payload.device_id),
                sequence=payload.sequence,
                protection_state=identity.protection_state,
                policy_version=identity.policy_version,
                duplicate=True,
            )
            return HeartbeatResponse(
                device_id=payload.device_id,
                protection_state=identity.protection_state,
                policy_version=identity.policy_version,
                sequence=payload.sequence,
                last_heartbeat_at=identity.last_heartbeat_at,
                duplicate=True,
            )
        if outcome == "conflict":
            raise self._protocol_error(
                payload,
                code="sequence_conflict",
                message="This sequence was already used with a different payload.",
                reason="sequence_conflict",
                coarse="conflict",
            )
        # "new" cannot legitimately remain after a zero-row gate, so it is
        # reported as a replay rather than pretending the write happened.
        raise self._protocol_error(
            payload,
            code="sequence_replayed",
            message="This heartbeat sequence has already been used.",
            reason="sequence_replayed",
            coarse="sequence",
        )

    def _key_rejection(self, key: DeviceKey, now: datetime) -> str | None:
        """Log-only reason the key cannot verify this heartbeat, or None."""
        if key.algorithm != self._settings.device_signature_algorithm:
            return "unsupported_algorithm"
        if key.revoked_at is not None:
            return "key_revoked"
        if key.not_before is not None and _as_utc(key.not_before) > _as_utc(now):
            return "key_not_yet_valid"
        if key.not_after is not None and _as_utc(key.not_after) < _as_utc(now):
            return "key_expired"
        return None

    def _signature_error(self, payload: HeartbeatRequest, *, reason: str, coarse: str) -> ApiError:
        # One client code for unknown, revoked, out-of-window, and wrong keys:
        # the response must not confirm key existence or revocation state.
        logger.info(
            "heartbeat.rejected",
            device_id=str(payload.device_id),
            sequence=payload.sequence,
            reason=reason,
        )
        logger.info(
            "heartbeat.replay_rejected",
            device_id=str(payload.device_id),
            sequence=payload.sequence,
            reason=coarse,
        )
        return ApiError(
            status_code=401, code="invalid_signature", message=INVALID_SIGNATURE_MESSAGE
        )

    def _protocol_error(
        self,
        payload: HeartbeatRequest,
        *,
        code: str,
        message: str,
        reason: str,
        coarse: str,
    ) -> ApiError:
        logger.info(
            "heartbeat.rejected",
            device_id=str(payload.device_id),
            sequence=payload.sequence,
            reason=reason,
        )
        logger.info(
            "heartbeat.replay_rejected",
            device_id=str(payload.device_id),
            sequence=payload.sequence,
            reason=coarse,
        )
        return ApiError(status_code=409, code=code, message=message)

    async def _db_now(self) -> datetime:
        """Server time from the database: the only clock staleness trusts."""
        return (await self._session.execute(select(func.now()))).scalar_one()

    async def _enforce_device_limit(self, device_id: UUID) -> None:
        if self._limiter is None:
            return
        try:
            allowed = await self._limiter.hit(
                _device_rate_key(device_id),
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
