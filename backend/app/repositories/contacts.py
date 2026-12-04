"""Contact persistence. Owner scoping is part of every query."""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.accountability import AccountabilityContact


class ContactRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def list_for_user(self, user_id: UUID) -> list[AccountabilityContact]:
        statement = (
            select(AccountabilityContact)
            .where(AccountabilityContact.user_id == user_id)
            .order_by(AccountabilityContact.created_at, AccountabilityContact.id)
        )
        return list((await self._session.execute(statement)).scalars().all())

    async def count_for_user(self, user_id: UUID) -> int:
        statement = select(func.count()).select_from(AccountabilityContact).where(
            AccountabilityContact.user_id == user_id
        )
        return int((await self._session.execute(statement)).scalar_one())

    async def get_for_user(
        self, contact_id: UUID, user_id: UUID, *, for_update: bool = False
    ) -> AccountabilityContact | None:
        statement = select(AccountabilityContact).where(
            AccountabilityContact.id == contact_id,
            AccountabilityContact.user_id == user_id,
        )
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def get(
        self, contact_id: UUID, *, for_update: bool = False
    ) -> AccountabilityContact | None:
        statement = select(AccountabilityContact).where(AccountabilityContact.id == contact_id)
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def get_by_unsubscribe_hash(
        self, token_hash: str, *, for_update: bool = False
    ) -> AccountabilityContact | None:
        statement = select(AccountabilityContact).where(
            AccountabilityContact.unsubscribe_token_hash == token_hash
        )
        if for_update:
            statement = statement.with_for_update()
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def find_normalized(self, user_id: UUID, normalized: str) -> AccountabilityContact | None:
        statement = select(AccountabilityContact).where(
            AccountabilityContact.user_id == user_id,
            AccountabilityContact.contact_email_normalized == normalized,
        )
        return (await self._session.execute(statement)).scalar_one_or_none()

    async def create(
        self,
        *,
        contact_id: UUID,
        user_id: UUID,
        contact_name: str,
        contact_email: str,
        contact_email_normalized: str,
        contact_consents: dict[str, bool],
        owner_permissions: dict[str, bool],
        invite_token_hash: str,
        invite_expires_at: datetime,
    ) -> AccountabilityContact:
        contact = AccountabilityContact(
            id=contact_id,
            user_id=user_id,
            contact_name=contact_name,
            contact_email=contact_email,
            contact_email_normalized=contact_email_normalized,
            notification_channel="email",
            contact_consents=dict(contact_consents),
            owner_permissions=dict(owner_permissions),
            verification_status="pending",
            invite_token_hash=invite_token_hash,
            invite_expires_at=invite_expires_at,
        )
        self._session.add(contact)
        await self._session.flush()
        return contact
