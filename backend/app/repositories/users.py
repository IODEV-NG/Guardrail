"""User persistence. Repositories are the only layer that issues SQL."""

from __future__ import annotations

from uuid import UUID

from sqlalchemy import delete, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.identity import User
from app.repositories.constraints import is_unique_violation

USER_EMAIL_UNIQUE_CONSTRAINT = "uq_users_email"


class UserRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get_by_email(self, email: str) -> User | None:
        result = await self._session.execute(select(User).where(User.email == email))
        return result.scalar_one_or_none()

    async def get_by_id(self, user_id: UUID, *, for_update: bool = False) -> User | None:
        """Load a user; `for_update` locks the row for a check-then-write decision."""
        statement = select(User).where(User.id == user_id)
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def create(self, *, email: str, password_hash: str) -> User | None:
        """Insert a user, or return None when the address is already registered.

        The unique constraint decides, not a prior SELECT: a check-then-insert
        races, and the race is exactly when two registrations collide.
        """
        user = User(email=email, password_hash=password_hash)
        try:
            async with self._session.begin_nested():
                self._session.add(user)
                await self._session.flush()
        except IntegrityError as exc:
            if is_unique_violation(exc, USER_EMAIL_UNIQUE_CONSTRAINT):
                return None
            raise
        return user

    async def update_password_hash(self, user: User, password_hash: str) -> None:
        user.password_hash = password_hash
        await self._session.flush()

    async def delete(self, user_id: UUID) -> bool:
        """Hard-delete an account. Every owned row cascades (ADR-0018)."""
        result = await self._session.execute(
            delete(User).where(User.id == user_id).execution_options(synchronize_session=False)
        )
        return bool(getattr(result, "rowcount", 0))
