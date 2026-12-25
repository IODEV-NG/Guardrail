"""Durable notification delivery worker.

The handoff boundary is the important part: the gate transaction commits a
``handed_off`` marker and token *before* SMTP, and settlement is fenced by that
token. No database transaction or row lock is held across the network call.
"""

from __future__ import annotations

import asyncio
import random
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import UUID, uuid4

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.config import Settings
from app.logging import get_logger
from app.models.accountability import AccountabilityContact, NotificationOutbox
from app.models.devices import Device
from app.repositories.contacts import ContactRepository
from app.repositories.devices import DeviceRepository
from app.repositories.notifications import NotificationRepository
from app.repositories.password_resets import PasswordResetRepository
from app.repositories.users import UserRepository
from app.security.contact_tokens import (
    TokenDecryptionError,
    decrypt_token,
    encrypt_token,
    generate_token,
    invitation_purpose,
    token_hash,
    unsubscribe_purpose,
)
from app.security.reset_codes import envelope_purpose
from app.services.email_adapter import (
    ConfigurationEmailError,
    EmailAdapter,
    PermanentEmailError,
    TransientEmailError,
)
from app.services.email_templates import (
    render_alert,
    render_invitation,
    render_password_reset,
    render_relationship_notice,
)
from app.services.notification_planner import contact_eligible, notice_eligible

logger = get_logger(__name__)


@dataclass
class CircuitBreaker:
    threshold: int = 10
    open_seconds: int = 300
    failures: int = 0
    open_until: float = 0.0

    def record_success(self) -> None:
        self.failures = 0

    def record_failure(self) -> None:
        self.failures += 1
        if self.failures >= self.threshold:
            self.open_until = time.monotonic() + self.open_seconds
            self.failures = 0

    def is_open(self) -> bool:
        return time.monotonic() < self.open_until


@dataclass(frozen=True)
class Handoff:
    outbox_id: UUID
    token: UUID
    recipient: str
    subject: str
    body: str
    unsubscribe_url: str | None
    attempt: int
    class_: str


@dataclass
class DeliveryResult:
    claimed: int = 0
    sent: int = 0
    retried: int = 0
    dead: int = 0
    suppressed: int = 0
    skipped: int = 0
    recovered: int = 0
    breaker_open: bool = False


def _as_utc(value: datetime) -> datetime:
    if value.tzinfo is None:
        return value.replace(tzinfo=UTC)
    return value.astimezone(UTC)


def _backoff(attempt: int) -> timedelta:
    base = min(3600, 60 * (2 ** max(0, attempt - 1)))
    return timedelta(seconds=base * random.uniform(0.8, 1.2))


def _anchor(payload: dict[str, Any]) -> datetime:
    raw = payload.get("anchor")
    if not isinstance(raw, str):
        return datetime.now(UTC) - timedelta(days=365)
    return _as_utc(datetime.fromisoformat(raw))


class NotificationDeliveryService:
    def __init__(
        self,
        *,
        session_factory: async_sessionmaker[AsyncSession],
        settings: Settings,
        adapter: EmailAdapter,
        breaker: CircuitBreaker | None = None,
        executor: ThreadPoolExecutor | None = None,
    ) -> None:
        self._factory = session_factory
        self._settings = settings
        self._adapter = adapter
        self._breaker = breaker or CircuitBreaker(
            threshold=settings.notification_breaker_failures,
            open_seconds=settings.notification_breaker_open_seconds,
        )
        self._semaphore = asyncio.Semaphore(settings.notification_concurrency)
        self._executor = executor or ThreadPoolExecutor(
            max_workers=settings.notification_concurrency,
            thread_name_prefix="guardrail-smtp",
        )

    async def run_once(self) -> DeliveryResult:
        result = DeliveryResult()
        async with self._factory() as session:
            repo = NotificationRepository(session)
            result.recovered = await repo.recover_expired_handoffs(
                timeout_seconds=self._settings.notification_handoff_timeout_seconds,
                max_attempts=self._settings.notification_max_attempts,
            )
            await repo.clear_expired_invitation_tokens()
            await repo.clear_expired_unsubscribe_tokens()
        rows = await self._claim()
        result.claimed = len(rows)
        tasks = [self._process(row, result) for row in rows]
        await asyncio.gather(*tasks)
        result.breaker_open = self._breaker.is_open()
        return result

    async def _claim(self) -> list[NotificationOutbox]:
        async with self._factory() as session:
            return await NotificationRepository(session).claim(
                batch=self._settings.notification_batch_size,
                lease_seconds=self._settings.notification_lease_seconds,
                max_attempts=self._settings.notification_max_attempts,
            )

    async def _process(self, row: NotificationOutbox, result: DeliveryResult) -> None:
        async with self._semaphore:
            if self._breaker.is_open():
                result.skipped += 1
                return
            try:
                handoff = await self._gate(row.id)
            except TokenDecryptionError:
                # Fail closed and retryable: a missing/wrong key must not send a
                # malformed link and must not destroy the queued invitation.
                self._breaker.record_failure()
                async with self._factory() as session:
                    await NotificationRepository(session).defer(
                        outbox_id=row.id,
                        reason="token_key_unavailable",
                        seconds=self._settings.notification_breaker_open_seconds,
                    )
                result.retried += 1
                return
            if handoff is None:
                result.suppressed += 1
                return
            try:
                loop = asyncio.get_running_loop()
                await asyncio.wait_for(
                    loop.run_in_executor(
                        self._executor,
                        lambda: self._adapter.send(
                            recipient=handoff.recipient,
                            subject=handoff.subject,
                            body=handoff.body,
                            unsubscribe_url=handoff.unsubscribe_url,
                        ),
                    ),
                    timeout=(
                        self._settings.smtp_connect_timeout_seconds
                        + self._settings.smtp_timeout_seconds
                    ),
                )
            except (TransientEmailError, TimeoutError) as exc:
                self._breaker.record_failure()
                await self._settle_failure(
                    handoff, result, reason=getattr(exc, "code", "timeout")
                )
                return
            except PermanentEmailError:
                self._breaker.record_success()
                await self._settle(handoff, "dead", last_error="permanent")
                result.dead += 1
                return
            except ConfigurationEmailError:
                self._breaker.record_failure()
                # Never dead-letter an operator configuration problem.
                await self._settle(
                    handoff,
                    "retrying",
                    next_attempt_at=datetime.now(UTC) + timedelta(minutes=5),
                    last_error="configuration",
                    reset_attempt=True,
                )
                result.retried += 1
                return
            except Exception:  # noqa: BLE001 - unknown adapter failures retry
                self._breaker.record_failure()
                await self._settle_failure(handoff, result, reason="unknown")
                return
            self._breaker.record_success()
            await self._settle(handoff, "sent")
            result.sent += 1
            logger.info(
                "notification.sent",
                class_=handoff.class_,
                attempt=handoff.attempt,
            )

    async def _gate(self, outbox_id: UUID) -> Handoff | None:
        async with self._factory() as session:
            # Discover the contact without holding the outbox row. The lock
            # order below is account -> contact -> outbox -> device, matching
            # contact revocation/acceptance so the two paths cannot deadlock.
            initial = (
                await session.execute(
                    select(NotificationOutbox).where(NotificationOutbox.id == outbox_id)
                )
            ).scalar_one_or_none()
            if initial is None:
                await session.rollback()
                return None
            if initial.kind == "relationship_notice":
                return await self._gate_notice(session, initial)
            if initial.kind == "password_reset":
                return await self._gate_reset(session, initial)
            repo = NotificationRepository(session)
            if initial.contact_id is None:
                await repo.suppress(outbox_id=outbox_id, reason="contact_missing")
                return None
            contact = await ContactRepository(session).get(
                initial.contact_id, for_update=True
            )
            if contact is None:
                # The contact row is gone; its outbox rows are cascade-deleted.
                await session.rollback()
                return None
            user = await UserRepository(session).get_by_id(contact.user_id, for_update=True)
            if user is None or user.account_status != "active" or user.notifications_paused:
                await repo.suppress(outbox_id=outbox_id, reason="account_inactive")
                return None
            row = (
                await session.execute(
                    select(NotificationOutbox)
                    .where(NotificationOutbox.id == outbox_id)
                    .with_for_update()
                )
            ).scalar_one_or_none()
            if row is None or row.status != "retrying" or row.contact_id != contact.id:
                await session.rollback()
                return None

            device: Device | None = None
            if row.device_id is not None:
                device = await DeviceRepository(session).get_by_id(
                    row.device_id, for_update=True
                )
                if device is None or device.revoked_at is not None:
                    await repo.suppress(outbox_id=outbox_id, reason="device_inactive")
                    return None

            class_ = str((row.payload_json or {}).get("class", ""))
            now = (await session.execute(select(func.now()))).scalar_one()
            if class_ == "invitation":
                if (
                    contact.verification_status != "pending"
                    or contact.invite_expires_at is None
                    or _as_utc(contact.invite_expires_at) < _as_utc(now)
                ):
                    await repo.suppress(outbox_id=outbox_id, reason="invitation_obsolete")
                    return None
                if row.token_ciphertext is None:
                    # Pre-remediation invitation; the raw token is unrecoverable.
                    await repo.suppress(
                        outbox_id=outbox_id, reason="invitation_token_missing"
                    )
                    return None
                try:
                    invite_token = decrypt_token(
                        self._settings,
                        row.token_ciphertext,
                        purpose=invitation_purpose(contact.id),
                    )
                except TokenDecryptionError:
                    await session.rollback()
                    raise
                link = (
                    f"{self._settings.api_base_url}/accountability/accept"
                    f"?contact_id={contact.id}&token={invite_token}"
                )
                subject, body = render_invitation(
                    inviter_email=user.email, accept_url=link
                )
                unsubscribe_url = None
            else:
                if not contact_eligible(contact, class_):
                    await repo.suppress(outbox_id=outbox_id, reason="not_eligible")
                    return None
                if self._obsolete(
                    class_=class_, row=row, contact=contact, device=device, now=_as_utc(now)
                ):
                    await repo.suppress(outbox_id=outbox_id, reason="obsolete")
                    return None
                subject, body = render_alert(class_)
                try:
                    withdrawal = self._unsubscribe_token(contact, now=_as_utc(now))
                except TokenDecryptionError:
                    await session.rollback()
                    raise
                unsubscribe_url = (
                    f"{self._settings.api_base_url}/accountability/unsubscribe"
                    f"?token={withdrawal}"
                )

            handoff_token = uuid4()
            await repo.handoff(outbox_id=outbox_id, token=handoff_token)
            return Handoff(
                outbox_id=outbox_id,
                token=handoff_token,
                recipient=row.recipient,
                subject=subject,
                body=body,
                unsubscribe_url=unsubscribe_url,
                attempt=row.attempt_count,
                class_=class_,
            )

    async def _gate_notice(
        self, session: AsyncSession, initial: NotificationOutbox
    ) -> Handoff | None:
        """Gate a relationship notice (review C1/H1).

        The owner's pause and per-class consent do not apply. A notice about a
        device or a pause is dropped if the contact has since left the
        relationship; a notice that the contact was removed is always sent.
        Lock order matches the alert path in `_gate`: contact -> account -> outbox.
        """
        repo = NotificationRepository(session)
        payload = dict(initial.payload_json or {})
        reason = str(payload.get("reason", ""))
        try:
            owner_id = UUID(str(payload.get("owner", "")))
            contact_id = UUID(str(payload.get("contact", "")))
        except ValueError:
            await repo.suppress(outbox_id=initial.id, reason="malformed")
            return None
        if reason == "account_deleted":
            # The owner row and the contact row are already gone; the payload
            # carries the address the contact saw on their invitation.
            owner_email = payload.get("owner_email")
            if not isinstance(owner_email, str) or "@" not in owner_email:
                await repo.suppress(outbox_id=initial.id, reason="malformed")
                return None
            return await self._handoff_notice(
                session, initial, reason=reason, owner_email=owner_email
            )
        if reason in ("device_revoked", "notifications_paused"):
            contact = await ContactRepository(session).get(contact_id, for_update=True)
            if contact is None or contact.user_id != owner_id or not notice_eligible(contact):
                await repo.suppress(outbox_id=initial.id, reason="not_eligible")
                return None
        user = await UserRepository(session).get_by_id(owner_id, for_update=True)
        if user is None:
            await repo.suppress(outbox_id=initial.id, reason="account_inactive")
            return None
        return await self._handoff_notice(
            session, initial, reason=reason, owner_email=user.email
        )

    async def _handoff_notice(
        self,
        session: AsyncSession,
        initial: NotificationOutbox,
        *,
        reason: str,
        owner_email: str,
    ) -> Handoff | None:
        repo = NotificationRepository(session)
        row = (
            await session.execute(
                select(NotificationOutbox)
                .where(NotificationOutbox.id == initial.id)
                .with_for_update()
            )
        ).scalar_one_or_none()
        if row is None or row.status != "retrying":
            await session.rollback()
            return None
        try:
            subject, body = render_relationship_notice(reason=reason, owner_email=owner_email)
        except ValueError:
            await repo.suppress(outbox_id=initial.id, reason="malformed")
            return None
        handoff_token = uuid4()
        await repo.handoff(outbox_id=initial.id, token=handoff_token)
        return Handoff(
            outbox_id=initial.id,
            token=handoff_token,
            recipient=row.recipient,
            subject=subject,
            body=body,
            unsubscribe_url=None,
            attempt=row.attempt_count,
            class_="relationship",
        )

    async def _gate_reset(
        self, session: AsyncSession, initial: NotificationOutbox
    ) -> Handoff | None:
        """Gate a password-reset email (ADR-0017).

        Sent only while its code is still the account's live code: unused,
        unexpired, not locked by failed attempts, and the account active. Lock
        order is account -> reset row -> outbox, matching the confirm path.
        """
        repo = NotificationRepository(session)
        payload = dict(initial.payload_json or {})
        try:
            user_id = UUID(str(payload.get("user", "")))
            reset_id = UUID(str(payload.get("reset", "")))
        except ValueError:
            await repo.suppress(outbox_id=initial.id, reason="malformed")
            return None
        user = await UserRepository(session).get_by_id(user_id, for_update=True)
        if user is None or user.account_status != "active":
            await repo.suppress(outbox_id=initial.id, reason="account_inactive")
            return None
        reset = await PasswordResetRepository(session).get_for_user(user_id, for_update=True)
        now = _as_utc((await session.execute(select(func.now()))).scalar_one())
        if (
            reset is None
            or reset.id != reset_id
            or reset.used_at is not None
            or _as_utc(reset.expires_at) <= now
            or reset.failed_attempts >= self._settings.password_reset_max_attempts
        ):
            await repo.suppress(outbox_id=initial.id, reason="reset_obsolete")
            return None
        row = (
            await session.execute(
                select(NotificationOutbox)
                .where(NotificationOutbox.id == initial.id)
                .with_for_update()
            )
        ).scalar_one_or_none()
        if row is None or row.status != "retrying":
            await session.rollback()
            return None
        if row.token_ciphertext is None:
            await repo.suppress(outbox_id=initial.id, reason="reset_code_missing")
            return None
        try:
            code = decrypt_token(
                self._settings, row.token_ciphertext, purpose=envelope_purpose(reset_id)
            )
        except TokenDecryptionError:
            await session.rollback()
            raise
        remaining = max(1, int((_as_utc(reset.expires_at) - now).total_seconds() // 60))
        subject, body = render_password_reset(code=code, minutes=remaining)
        handoff_token = uuid4()
        await repo.handoff(outbox_id=initial.id, token=handoff_token)
        return Handoff(
            outbox_id=initial.id,
            token=handoff_token,
            recipient=row.recipient,
            subject=subject,
            body=body,
            unsubscribe_url=None,
            attempt=row.attempt_count,
            class_="password_reset",
        )

    def _unsubscribe_token(
        self, contact: AccountabilityContact, *, now: datetime
    ) -> str:
        """Recover the contact's random token, rotating it only if absent/expired."""
        expires = contact.unsubscribe_token_expires_at
        if (
            contact.unsubscribe_token_hash is None
            or contact.unsubscribe_token_ciphertext is None
            or expires is None
            or _as_utc(expires) <= now
        ):
            raw = generate_token()
            contact.unsubscribe_token_hash = token_hash(raw)
            contact.unsubscribe_token_expires_at = now + timedelta(
                days=self._settings.contact_unsubscribe_token_ttl_days
            )
            contact.unsubscribe_token_ciphertext = encrypt_token(
                self._settings,
                raw,
                purpose=unsubscribe_purpose(contact.id),
            )
            return raw
        return decrypt_token(
            self._settings,
            contact.unsubscribe_token_ciphertext,
            purpose=unsubscribe_purpose(contact.id),
        )

    def _obsolete(
        self,
        *,
        class_: str,
        row: NotificationOutbox,
        contact: AccountabilityContact,
        device: Device | None,
        now: datetime,
    ) -> bool:
        if class_ == "invitation":
            return False
        if device is None:
            return True
        if device.revoked_at is not None:
            return True
        anchor = _anchor(dict(row.payload_json or {}))
        if class_ == "offline":
            age = (now - _as_utc(device.last_heartbeat_at or device.created_at)).total_seconds()
            return device.protection_state != "OFFLINE_OR_UNREACHABLE" or age < (
                self._settings.heartbeat_alert_after_seconds
            )
        if class_ == "disabled":
            return device.protection_state != "DISABLED"
        if class_ == "recovery":
            return device.protection_state != "PROTECTED"
        if class_ == "tampered":
            return (now - anchor).total_seconds() > 24 * 60 * 60
        if class_ == "filtering_unavailable":
            newer = device.last_heartbeat_at is not None and _as_utc(
                device.last_heartbeat_at
            ) > anchor
            return newer and device.protection_state == "PROTECTED"
        return True

    async def _settle_failure(
        self, handoff: Handoff, result: DeliveryResult, *, reason: str
    ) -> None:
        if handoff.attempt >= self._settings.notification_max_attempts:
            await self._settle(handoff, "dead", last_error=reason)
            result.dead += 1
            return
        await self._settle(
            handoff,
            "retrying",
            next_attempt_at=datetime.now(UTC) + _backoff(handoff.attempt),
            last_error=reason,
        )
        result.retried += 1

    async def _settle(
        self,
        handoff: Handoff,
        status: str,
        *,
        next_attempt_at: datetime | None = None,
        last_error: str | None = None,
        reset_attempt: bool = False,
    ) -> None:
        async with self._factory() as session:
            await NotificationRepository(session).settle(
                outbox_id=handoff.outbox_id,
                token=handoff.token,
                status=status,
                next_attempt_at=next_attempt_at,
                last_error=last_error,
                reset_attempt=reset_attempt,
            )

    async def aclose(self) -> None:
        self._executor.shutdown(wait=False, cancel_futures=True)
