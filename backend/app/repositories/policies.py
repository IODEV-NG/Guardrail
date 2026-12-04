"""Policy persistence.

Only queries live here. Versions are append-only: no method updates or deletes a
policy row, so a device's history cannot be rewritten and a published version
stays enforceable.
"""

from __future__ import annotations

from typing import Any
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.protection import ProtectionPolicy
from app.repositories.constraints import is_unique_violation

POLICY_VERSION_UNIQUE_CONSTRAINT = "uq_protection_policies_device_version"


class PolicyRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def latest_for_device(self, device_id: UUID) -> ProtectionPolicy | None:
        """Newest version for one device; served by `ix_protection_policies_device_version`."""
        statement = (
            select(ProtectionPolicy)
            .where(ProtectionPolicy.device_id == device_id)
            .order_by(ProtectionPolicy.version.desc())
            .limit(1)
        )
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def version_exists(self, device_id: UUID, version: int) -> bool:
        """Whether this device has that policy version (append-only table)."""
        statement = (
            select(ProtectionPolicy.version)
            .where(
                ProtectionPolicy.device_id == device_id,
                ProtectionPolicy.version == version,
            )
            .limit(1)
        )
        return (await self._session.execute(statement)).first() is not None

    async def create(
        self, *, device_id: UUID, version: int, policy_json: dict[str, Any]
    ) -> ProtectionPolicy | None:
        """Insert exactly one version; `None` means that version already exists.

        The savepoint keeps a duplicate-version collision from poisoning the
        surrounding transaction, and only that constraint is classified as a
        duplicate — any other integrity error stays visible.
        """
        policy = ProtectionPolicy(
            device_id=device_id, version=version, policy_json=policy_json
        )
        try:
            async with self._session.begin_nested():
                self._session.add(policy)
                await self._session.flush()
        except IntegrityError as exc:
            if is_unique_violation(exc, POLICY_VERSION_UNIQUE_CONSTRAINT):
                return None
            raise
        return policy
