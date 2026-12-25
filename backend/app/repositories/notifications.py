"""Outbox and durable notification-quota persistence.

Only SQL lives here. The outbox is the queue of record; quota rows are the
authoritative flood counters. Redis is never consulted for correctness.
"""

from __future__ import annotations

from datetime import datetime
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import case, delete, func, select, text, update
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.accountability import (
    AccountabilityContact,
    NotificationOutbox,
    NotificationQuota,
)


class QuotaDenied(Exception):
    """A durable cap would be exceeded; the caller's savepoint must roll back."""

    def __init__(self, scope: str) -> None:
        super().__init__(scope)
        self.scope = scope


PRIORITY = case(
    (NotificationOutbox.payload_json["class"].astext == "tampered", 0),
    (NotificationOutbox.payload_json["class"].astext == "offline", 1),
    (NotificationOutbox.payload_json["class"].astext == "disabled", 2),
    (NotificationOutbox.payload_json["class"].astext == "relationship", 2),
    (NotificationOutbox.payload_json["class"].astext == "recovery", 3),
    (NotificationOutbox.payload_json["class"].astext == "invitation", 4),
    else_=5,
)


class NotificationRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def enqueue(
        self,
        *,
        kind: str,
        event_id: UUID | None,
        device_id: UUID | None,
        contact_id: UUID | None,
        recipient: str,
        class_: str,
        dedup_key: str,
        anchor: datetime,
        token_ciphertext: str | None = None,
        payload_extra: dict[str, str] | None = None,
    ) -> NotificationOutbox | None:
        payload: dict[str, str] = {"class": class_, "anchor": anchor.isoformat()}
        if payload_extra:
            payload.update(payload_extra)
        statement = (
            pg_insert(NotificationOutbox)
            .values(
                id=uuid4(),
                kind=kind,
                event_id=event_id,
                device_id=device_id,
                contact_id=contact_id,
                channel="email",
                recipient=recipient,
                payload_json=payload,
                status="pending",
                attempt_count=0,
                next_attempt_at=func.now(),
                dedup_key=dedup_key,
                token_ciphertext=token_ciphertext,
            )
            .on_conflict_do_nothing(index_elements=["dedup_key"])
            .returning(NotificationOutbox.id)
        )
        row = (await self._session.execute(statement)).first()
        if row is None:
            return None
        return await self._session.get(NotificationOutbox, row.id)

    async def consume_quotas(
        self,
        scopes: list[tuple[str, UUID, int]],
        *,
        window: str,
    ) -> None:
        """Atomically consume every scope or raise :class:`QuotaDenied`.

        Scopes are sorted before locking so concurrent enqueues cannot deadlock.
        Advisory locks are transaction-scoped; the caller's savepoint rolls back
        the counter updates if a later scope is denied.
        """
        for scope, scope_id, limit in sorted(scopes, key=lambda item: (item[0], str(item[1]))):
            lock_key = f"{scope}:{scope_id}:{window}"
            await self._session.execute(
                text("SELECT pg_advisory_xact_lock(hashtext(:key))"), {"key": lock_key}
            )
            window_start = func.timezone(
                "UTC", func.date_trunc(window, func.timezone("UTC", func.now()))
            )
            statement = (
                pg_insert(NotificationQuota)
                .values(
                    scope=scope,
                    scope_id=scope_id,
                    window_start=window_start,
                    count=1,
                )
                .on_conflict_do_update(
                    index_elements=["scope", "scope_id", "window_start"],
                    set_={"count": NotificationQuota.count + 1},
                    where=NotificationQuota.count < limit,
                )
                .returning(NotificationQuota.count)
            )
            row = (await self._session.execute(statement)).first()
            if row is None:
                raise QuotaDenied(scope)

    async def claim(
        self, *, batch: int, lease_seconds: int, max_attempts: int
    ) -> list[NotificationOutbox]:
        now = func.now()
        statement = (
            select(NotificationOutbox)
            .where(
                NotificationOutbox.status.in_(("pending", "retrying")),
                NotificationOutbox.next_attempt_at <= now,
                NotificationOutbox.attempt_count < max_attempts,
            )
            .order_by(PRIORITY, NotificationOutbox.next_attempt_at, NotificationOutbox.id)
            .limit(batch)
            .with_for_update(skip_locked=True)
        )
        rows = list((await self._session.execute(statement)).scalars().all())
        for row in rows:
            row.status = "retrying"
            row.attempt_count += 1
            row.next_attempt_at = now + func.make_interval(
                0, 0, 0, 0, 0, 0, lease_seconds
            )
        await self._session.commit()
        return rows

    async def recover_expired_handoffs(self, *, timeout_seconds: int, max_attempts: int) -> int:
        cutoff = func.now() - func.make_interval(0, 0, 0, 0, 0, 0, timeout_seconds)
        candidates = (
            select(NotificationOutbox.id, NotificationOutbox.attempt_count)
            .where(
                NotificationOutbox.status == "handed_off",
                NotificationOutbox.handoff_started_at < cutoff,
            )
            .with_for_update(skip_locked=True)
        )
        rows = list((await self._session.execute(candidates)).all())
        for row in rows:
            outbox = await self._session.get(NotificationOutbox, row.id)
            if outbox is None:
                continue
            outbox.handoff_started_at = None
            outbox.handoff_token = None
            if row.attempt_count < max_attempts:
                outbox.status = "retrying"
                outbox.next_attempt_at = func.now()
                outbox.last_error = "handoff_unconfirmed"
            else:
                outbox.status = "dead"
                outbox.last_error = "handoff_unconfirmed"
                outbox.recipient = "redacted@invalid"
                outbox.token_ciphertext = None
        await self._session.commit()
        return len(rows)

    async def handoff(self, *, outbox_id: UUID, token: UUID) -> None:
        statement = (
            update(NotificationOutbox)
            .where(
                NotificationOutbox.id == outbox_id,
                NotificationOutbox.status == "retrying",
            )
            .values(
                status="handed_off",
                handoff_started_at=func.now(),
                handoff_token=token,
            )
            .execution_options(synchronize_session=False)
        )
        await self._session.execute(statement)
        await self._session.commit()

    async def settle(
        self,
        *,
        outbox_id: UUID,
        token: UUID,
        status: str,
        next_attempt_at: datetime | None = None,
        last_error: str | None = None,
        reset_attempt: bool = False,
    ) -> bool:
        values: dict[str, Any] = {
            "status": status,
            "handoff_started_at": None,
            "handoff_token": None,
            "last_error": last_error,
        }
        if next_attempt_at is not None:
            values["next_attempt_at"] = next_attempt_at
        if status == "sent":
            values["last_error"] = None
            values["token_ciphertext"] = None
        if status == "dead":
            values["recipient"] = "redacted@invalid"
            values["token_ciphertext"] = None
        if status in ("sent", "dead"):
            # An account-deletion notice carries the deleted owner's address
            # only until it is delivered or given up on (ADR-0018).
            values["payload_json"] = NotificationOutbox.payload_json.op("-")("owner_email")
        if reset_attempt:
            values["attempt_count"] = NotificationOutbox.attempt_count - 1
        statement = (
            update(NotificationOutbox)
            .where(
                NotificationOutbox.id == outbox_id,
                NotificationOutbox.handoff_token == token,
                NotificationOutbox.status == "handed_off",
            )
            .values(**values)
            .execution_options(synchronize_session=False)
        )
        result = await self._session.execute(statement)
        await self._session.commit()
        return bool(getattr(result, "rowcount", 0))

    async def suppress(self, *, outbox_id: UUID, reason: str) -> None:
        await self._session.execute(
            update(NotificationOutbox)
            .where(NotificationOutbox.id == outbox_id)
            .values(
                status="dead",
                last_error=reason,
                recipient="redacted@invalid",
                handoff_started_at=None,
                handoff_token=None,
                token_ciphertext=None,
                payload_json=NotificationOutbox.payload_json.op("-")("owner_email"),
            )
            .execution_options(synchronize_session=False)
        )
        await self._session.commit()

    async def defer(self, *, outbox_id: UUID, reason: str, seconds: int) -> None:
        """Retry without a provider handoff, preserving encrypted material."""
        await self._session.execute(
            update(NotificationOutbox)
            .where(
                NotificationOutbox.id == outbox_id,
                NotificationOutbox.status.in_(("pending", "retrying")),
            )
            .values(
                status="retrying",
                last_error=reason,
                next_attempt_at=func.now() + func.make_interval(0, 0, 0, 0, 0, 0, seconds),
                attempt_count=func.greatest(NotificationOutbox.attempt_count - 1, 0),
            )
            .execution_options(synchronize_session=False)
        )
        await self._session.commit()

    async def clear_token_material_for_contact(self, contact_id: UUID) -> None:
        """Drop temporary invitation ciphertext after use/withdrawal/revocation."""
        await self._session.execute(
            update(NotificationOutbox)
            .where(NotificationOutbox.contact_id == contact_id)
            .values(token_ciphertext=None)
            .execution_options(synchronize_session=False)
        )

    async def clear_expired_invitation_tokens(self) -> None:
        """Best-effort hygiene for invitations that expired before delivery."""
        await self._session.execute(
            text(
                "UPDATE notification_outbox AS o SET token_ciphertext = NULL "
                "FROM accountability_contacts AS c "
                "WHERE o.contact_id = c.id AND o.kind = 'invitation' "
                "AND c.invite_expires_at IS NOT NULL AND c.invite_expires_at < now()"
            )
        )
        await self._session.commit()

    async def clear_expired_unsubscribe_tokens(self) -> None:
        """Remove expired random unsubscribe material; the next alert rotates it."""
        await self._session.execute(
            text(
                "UPDATE accountability_contacts "
                "SET unsubscribe_token_hash = NULL, "
                "unsubscribe_token_expires_at = NULL, "
                "unsubscribe_token_ciphertext = NULL "
                "WHERE unsubscribe_token_expires_at IS NOT NULL "
                "AND unsubscribe_token_expires_at < now()"
            )
        )
        await self._session.commit()

    async def delete_queued_for_contact(self, contact_id: UUID) -> int:
        statement = delete(NotificationOutbox).where(
            NotificationOutbox.contact_id == contact_id,
            NotificationOutbox.status.in_(("pending", "retrying")),
        )
        result = await self._session.execute(statement)
        return int(getattr(result, "rowcount", 0) or 0)

    async def list_status(self, *, user_id: UUID, limit: int = 100) -> list[NotificationOutbox]:
        statement = (
            select(NotificationOutbox)
            .join(
                AccountabilityContact,
                NotificationOutbox.contact_id == AccountabilityContact.id,
            )
            .where(AccountabilityContact.user_id == user_id)
            .order_by(NotificationOutbox.created_at.desc())
            .limit(limit)
        )
        return list((await self._session.execute(statement)).scalars().all())
