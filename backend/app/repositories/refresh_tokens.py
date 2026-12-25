"""Refresh-token persistence, including the atomic rotation gate.

Rotation is a single conditional UPDATE. Two concurrent refreshes of the same
token therefore cannot both succeed: the second blocks on the row lock, then
re-evaluates the predicate and finds `rotated_at` already set.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.identity import RefreshToken


@dataclass(frozen=True)
class ConsumedToken:
    id: UUID
    user_id: UUID
    family_id: UUID
    device_id: UUID | None


class RefreshTokenRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def create(
        self,
        *,
        user_id: UUID,
        token_hash: str,
        family_id: UUID,
        expires_at: datetime,
        device_id: UUID | None = None,
    ) -> RefreshToken:
        token = RefreshToken(
            user_id=user_id,
            token_hash=token_hash,
            family_id=family_id,
            expires_at=expires_at,
            device_id=device_id,
        )
        self._session.add(token)
        await self._session.flush()
        return token

    async def get_by_hash(self, token_hash: str) -> RefreshToken | None:
        result = await self._session.execute(
            select(RefreshToken).where(RefreshToken.token_hash == token_hash)
        )
        return result.scalar_one_or_none()

    async def consume(self, token_hash: str) -> ConsumedToken | None:
        """Mark a live token as rotated, atomically. None means "not usable"."""
        statement = (
            update(RefreshToken)
            .where(
                RefreshToken.token_hash == token_hash,
                RefreshToken.rotated_at.is_(None),
                RefreshToken.revoked_at.is_(None),
                RefreshToken.expires_at > func.now(),
            )
            .values(rotated_at=func.now())
            .returning(
                RefreshToken.id,
                RefreshToken.user_id,
                RefreshToken.family_id,
                RefreshToken.device_id,
            )
            .execution_options(synchronize_session=False)
        )
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return ConsumedToken(
            id=row.id, user_id=row.user_id, family_id=row.family_id, device_id=row.device_id
        )

    async def revoke_for_device(self, device_id: UUID) -> int:
        """Revoke sessions bound to a device.

        No-op today: M3 issues refresh tokens with `device_id = NULL`. The path
        exists so device revocation is already correct once sessions are bound.
        """
        statement = (
            update(RefreshToken)
            .where(
                RefreshToken.device_id == device_id,
                RefreshToken.revoked_at.is_(None),
            )
            .values(revoked_at=func.now())
            .execution_options(synchronize_session=False)
        )
        result = await self._session.execute(statement)
        return int(getattr(result, "rowcount", 0) or 0)

    async def revoke_family(self, family_id: UUID, *, reuse_detected: bool) -> int:
        """Revoke every token in a rotation chain.

        Reuse revokes the family because a consumed token has reappeared: either
        the token leaked or the client is buggy, and in both cases the safe
        assumption is that the whole chain is attacker-controlled.
        """
        values: dict[str, object] = {"revoked_at": func.now()}
        if reuse_detected:
            values["reuse_detected_at"] = func.coalesce(RefreshToken.reuse_detected_at, func.now())

        statement = (
            update(RefreshToken)
            .where(RefreshToken.family_id == family_id, RefreshToken.revoked_at.is_(None))
            .values(**values)
            .execution_options(synchronize_session=False)
        )
        result = await self._session.execute(statement)
        return int(getattr(result, "rowcount", 0) or 0)

    async def revoke_all_for_user(self, user_id: UUID) -> int:
        """Revoke every live session of an account (password reset, ADR-0017)."""
        statement = (
            update(RefreshToken)
            .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=func.now())
            .execution_options(synchronize_session=False)
        )
        result = await self._session.execute(statement)
        return int(getattr(result, "rowcount", 0) or 0)
