"""Device and key persistence.

The enrollment insert uses a SAVEPOINT so a unique-key collision (a concurrent
enrollment of the same key) does not poison the surrounding transaction, and the
database constraint - not a prior SELECT - decides who wins the race.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

from sqlalchemy import case, func, literal, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.devices import Device, DeviceKey
from app.repositories.constraints import is_unique_violation

# The unique index that decides a duplicate-enrollment race.
DEVICE_KEY_UNIQUE_CONSTRAINT = "uq_device_keys_public_key"


@dataclass(frozen=True)
class KeyOwner:
    """Who owns a key, whether either record is revoked, and the key's algorithm.

    `key_id` and `algorithm` describe the *matched* key. They must be carried
    here rather than re-derived later: "the latest key for this device" is a
    different question once rotation exists (SEC-M4-03).
    """

    key_id: UUID
    device_id: UUID
    user_id: UUID
    algorithm: str
    key_revoked_at: datetime | None
    device_revoked_at: datetime | None


@dataclass(frozen=True)
class HeartbeatIdentity:
    """The accepted-heartbeat identity, read as columns (not via the ORM).

    A lost race must be classified against fresh data, so this never returns an
    identity-mapped ``Device`` that may predate a concurrent commit.
    """

    last_sequence: int
    last_heartbeat_digest: bytes | None
    revoked_at: datetime | None
    protection_state: str
    policy_version: int
    last_heartbeat_at: datetime | None


@dataclass(frozen=True)
class AcceptedHeartbeat:
    """Values returned by the gate UPDATE."""

    protection_state: str
    policy_version: int
    last_heartbeat_at: datetime
    state_changed_at: datetime | None


class DeviceRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def count_active(self, user_id: UUID) -> int:
        statement = (
            select(func.count())
            .select_from(Device)
            .where(Device.user_id == user_id, Device.revoked_at.is_(None))
        )
        return int((await self._session.execute(statement)).scalar_one())

    async def list_for_user(self, user_id: UUID) -> list[Device]:
        statement = (
            select(Device)
            .where(Device.user_id == user_id)
            .order_by(Device.created_at.desc(), Device.id)
        )
        return list((await self._session.execute(statement)).scalars().all())

    async def get_by_id(self, device_id: UUID, *, for_update: bool = False) -> Device | None:
        """Load by id alone, for internal callers that have no session owner.

        `for_update` serialises per-device writes (policy publication) so a
        check-then-insert cannot race another publisher or a revocation.
        """
        statement = select(Device).where(Device.id == device_id)
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def get_for_user(self, device_id: UUID, user_id: UUID) -> Device | None:
        """Ownership is part of the WHERE clause, never a follow-up check."""
        statement = select(Device).where(Device.id == device_id, Device.user_id == user_id)
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def latest_key(self, device_id: UUID) -> DeviceKey | None:
        statement = (
            select(DeviceKey)
            .where(DeviceKey.device_id == device_id)
            .order_by(DeviceKey.created_at.desc(), DeviceKey.key_id)
            .limit(1)
        )
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def find_key(self, canonical_public_key: str) -> KeyOwner | None:
        """Who owns this key, and is their device revoked? Never returns the key."""
        statement = (
            select(
                DeviceKey.key_id,
                DeviceKey.device_id,
                DeviceKey.algorithm,
                DeviceKey.revoked_at.label("key_revoked_at"),
                Device.user_id,
                Device.revoked_at.label("device_revoked_at"),
            )
            .join(Device, Device.id == DeviceKey.device_id)
            .where(DeviceKey.public_key == canonical_public_key)
        )
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return KeyOwner(
            key_id=row.key_id,
            device_id=row.device_id,
            user_id=row.user_id,
            algorithm=row.algorithm,
            key_revoked_at=row.key_revoked_at,
            device_revoked_at=row.device_revoked_at,
        )

    async def create_with_key(
        self,
        *,
        user_id: UUID,
        device_name: str,
        platform: str,
        os_version: str | None,
        app_version: str | None,
        enrollment_mode: str,
        algorithm: str,
        canonical_public_key: str,
    ) -> tuple[Device, DeviceKey] | None:
        """Insert device + key atomically; None means the key already exists.

        `devices.public_key` is deliberately left NULL: `device_keys` is the
        authoritative record, and duplicating it would create two truths.
        """
        device = Device(
            user_id=user_id,
            device_name=device_name,
            platform=platform,
            os_version=os_version,
            app_version=app_version,
            enrollment_mode=enrollment_mode,
            public_key=None,
        )
        key = DeviceKey(
            algorithm=algorithm,
            public_key=canonical_public_key,
            not_before=func.now(),
            not_after=None,
            revoked_at=None,
        )
        try:
            async with self._session.begin_nested():
                self._session.add(device)
                await self._session.flush()
                key.device_id = device.id
                self._session.add(key)
                await self._session.flush()
        except IntegrityError as exc:
            # Only the guarded uniqueness may be reported as "already exists";
            # anything else is a genuine failure and must stay visible.
            if is_unique_violation(exc, DEVICE_KEY_UNIQUE_CONSTRAINT):
                return None
            raise
        return device, key

    async def heartbeat_identity(self, device_id: UUID) -> HeartbeatIdentity | None:
        """Current replay identity, as columns, bypassing the identity map."""
        statement = select(
            Device.last_sequence,
            Device.last_heartbeat_digest,
            Device.revoked_at,
            Device.protection_state,
            Device.policy_version,
            Device.last_heartbeat_at,
        ).where(Device.id == device_id)
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return HeartbeatIdentity(
            last_sequence=row.last_sequence,
            last_heartbeat_digest=row.last_heartbeat_digest,
            revoked_at=row.revoked_at,
            protection_state=row.protection_state,
            policy_version=row.policy_version,
            last_heartbeat_at=row.last_heartbeat_at,
        )

    async def get_key_for_device(self, device_id: UUID, key_id: UUID) -> DeviceKey | None:
        """Key lookup scoped by device: another device's key is simply absent."""
        statement = select(DeviceKey).where(
            DeviceKey.key_id == key_id, DeviceKey.device_id == device_id
        )
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def advance_heartbeat(
        self,
        *,
        device_id: UUID,
        sequence: int,
        digest: bytes,
        protection_state: str,
        acknowledged_version: int,
        state_changed: bool,
    ) -> AcceptedHeartbeat | None:
        """The single-statement replay gate, extended with the identity digest.

        ``last_sequence < :sequence`` makes two concurrent *higher* heartbeats
        mutually exclusive. The digest is written in the same statement as the
        sequence, timestamp, state, and acknowledgement, so identity, ordering,
        and state can never disagree. Zero rows means the sequence moved or the
        device was revoked; the caller classifies against fresh data.
        """
        statement = (
            update(Device)
            .where(
                Device.id == device_id,
                Device.revoked_at.is_(None),
                Device.last_sequence < sequence,
            )
            .values(
                last_sequence=sequence,
                last_heartbeat_digest=digest,
                last_heartbeat_at=func.now(),
                protection_state=protection_state,
                # The acknowledgement never decreases: a legitimate rollback is
                # published as a higher version (M5 Q-31).
                policy_version=case(
                    (
                        literal(acknowledged_version) > Device.policy_version,
                        acknowledged_version,
                    ),
                    else_=Device.policy_version,
                ),
                state_changed_at=case(
                    (literal(state_changed), func.now()),
                    else_=Device.state_changed_at,
                ),
                updated_at=func.now(),
            )
            .returning(
                Device.protection_state,
                Device.policy_version,
                Device.last_heartbeat_at,
                Device.state_changed_at,
            )
            .execution_options(synchronize_session=False)
        )
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return AcceptedHeartbeat(
            protection_state=row.protection_state,
            policy_version=row.policy_version,
            last_heartbeat_at=row.last_heartbeat_at,
            state_changed_at=row.state_changed_at,
        )

    async def revoke(self, device: Device) -> None:
        """Soft revocation: timestamps only, no deletion, no state rewrite."""
        device.revoked_at = func.now()
        statement = (
            update(DeviceKey)
            .where(DeviceKey.device_id == device.id, DeviceKey.revoked_at.is_(None))
            .values(revoked_at=func.now())
            .execution_options(synchronize_session=False)
        )
        await self._session.execute(statement)
        await self._session.flush()
