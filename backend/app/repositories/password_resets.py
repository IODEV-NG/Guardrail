"""Password-reset code persistence. One outstanding row per account."""

from __future__ import annotations

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import delete, func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.accountability import NotificationOutbox
from app.models.identity import PasswordResetCode


class PasswordResetRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def replace(
        self, *, user_id: UUID, reset_id: UUID | None = None, hash_for: str, expires_at: datetime
    ) -> PasswordResetCode:
        """Drop any earlier code for the account and store a new one.

        The unique index on ``user_id`` makes the replacement race-safe: two
        concurrent requests serialise on it and the later one wins.
        """
        await self._session.execute(
            delete(PasswordResetCode).where(PasswordResetCode.user_id == user_id)
        )
        row = PasswordResetCode(
            id=reset_id or uuid4(),
            user_id=user_id,
            code_hash=hash_for,
            expires_at=expires_at,
        )
        self._session.add(row)
        await self._session.flush()
        return row

    async def get_for_user(
        self, user_id: UUID, *, for_update: bool = False
    ) -> PasswordResetCode | None:
        statement = select(PasswordResetCode).where(PasswordResetCode.user_id == user_id)
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def get(self, reset_id: UUID) -> PasswordResetCode | None:
        return await self._session.get(PasswordResetCode, reset_id)

    async def record_failure(self, row: PasswordResetCode) -> None:
        await self._session.execute(
            update(PasswordResetCode)
            .where(PasswordResetCode.id == row.id)
            .values(failed_attempts=PasswordResetCode.failed_attempts + 1)
            .execution_options(synchronize_session=False)
        )

    async def mark_used(self, row: PasswordResetCode) -> None:
        await self._session.execute(
            update(PasswordResetCode)
            .where(PasswordResetCode.id == row.id)
            .values(used_at=func.now())
            .execution_options(synchronize_session=False)
        )

    async def delete_emails(self, user_id: UUID) -> None:
        """Remove every reset email row for the account, queued or delivered.

        Used on account deletion: the rows hold the address and, while queued,
        an encrypted live code. A row mid-handoff simply fails to settle.
        """
        await self._session.execute(
            delete(NotificationOutbox)
            .where(
                NotificationOutbox.kind == "password_reset",
                NotificationOutbox.payload_json["user"].astext == str(user_id),
            )
            .execution_options(synchronize_session=False)
        )
