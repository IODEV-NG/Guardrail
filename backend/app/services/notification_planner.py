"""Notification eligibility, contact-scoped deduplication, and enqueueing.

Eligibility is intentionally evaluated in one place. The planner is called in
the same transaction as the event/state/contact change, so a failed enqueue
rolls the originating fact back rather than leaving a silent gap.
"""

from __future__ import annotations

import hashlib
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.logging import get_logger
from app.models.accountability import AccountabilityContact
from app.models.constants import (
    CONTACT_CONSENT_DEFAULTS,
    NOTIFICATION_CLASS_WINDOWS_SECONDS,
    RELATIONSHIP_NOTICE_REASONS,
)
from app.models.devices import Device
from app.repositories.contacts import ContactRepository
from app.repositories.notifications import NotificationRepository, QuotaDenied
from app.repositories.users import UserRepository
from app.security.contact_tokens import encrypt_token
from app.security.reset_codes import envelope_purpose

logger = get_logger(__name__)

# Wire event -> (stored internal type, severity, notification class).
_EVENT_RULES: dict[str, tuple[str, str, str | None]] = {
    "protection_disabled": ("PROTECTION_DISABLED", "warning", "disabled"),
    "vpn_disconnected": ("VPN_DISCONNECTED", "info", None),
    "filtering_unavailable": ("FILTERING_UNAVAILABLE", "warning", "filtering_unavailable"),
    "policy_tampered": ("POLICY_TAMPERED", "critical", "tampered"),
    "protection_restored": ("PROTECTION_RESTORED", "info", "recovery"),
}


@dataclass(frozen=True)
class EventEffect:
    stored_type: str
    severity: str
    class_: str | None
    downgraded: bool = False


def event_effect(event_type: str, evidence: dict[str, object]) -> EventEffect:
    """Derive severity and class; never accept either from the client."""
    if event_type == "policy_tampered" and not (
        evidence.get("kind") and evidence.get("layer")
    ):
        # A tamper claim without the required evidence is not sent as a tamper
        # alert. The observation is retained as a weaker filtering event.
        return EventEffect(
            stored_type="FILTERING_UNAVAILABLE",
            severity="warning",
            class_="filtering_unavailable",
            downgraded=True,
        )
    stored, severity, class_ = _EVENT_RULES[event_type]
    return EventEffect(stored, severity, class_)


def consent_key(class_: str) -> str:
    return "filtering" if class_ == "filtering_unavailable" else class_


def contact_eligible(contact: AccountabilityContact, class_: str) -> bool:
    """Both-sided consent plus verification/revocation state."""
    if contact.verification_status != "accepted" or contact.revoked_at is not None:
        return False
    if contact.notification_channel != "email":
        return False
    key = consent_key(class_)
    default = CONTACT_CONSENT_DEFAULTS.get(key, False)
    consent = bool(contact.contact_consents.get(key, default))
    permission = bool(contact.owner_permissions.get(key, default))
    return consent and permission


def notice_eligible(contact: AccountabilityContact) -> bool:
    """A relationship notice goes to every contact who accepted and is still active.

    Per-class consent, owner permissions and the owner's pause are deliberately
    not consulted: the notice exists to tell the contact that monitoring changed.
    """
    return (
        contact.verification_status == "accepted"
        and contact.revoked_at is None
        and contact.notification_channel == "email"
    )


def dedup_key(
    *,
    kind: str,
    contact_id: UUID,
    device_id: UUID | None,
    class_: str,
    anchor: datetime,
) -> str:
    window = NOTIFICATION_CLASS_WINDOWS_SECONDS.get(class_, 3600)
    bucket = int(anchor.timestamp()) // window
    value = f"{kind}|{contact_id}|{device_id}|{class_}|{bucket}"
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def transition_class(previous: str, current: str) -> str | None:
    if current == "DISABLED" and previous != "DISABLED":
        return "disabled"
    if current == "PROTECTED" and previous in (
        "OFFLINE_OR_UNREACHABLE",
        "DEGRADED",
        "DISABLED",
    ):
        return "recovery"
    return None


class NotificationPlanner:
    def __init__(self, session: AsyncSession, settings: Settings) -> None:
        self._session = session
        self._settings = settings
        self._contacts = ContactRepository(session)
        self._users = UserRepository(session)
        self._outbox = NotificationRepository(session)

    async def enqueue_for_event(
        self,
        *,
        device: Device,
        event_id: UUID,
        event_type: str,
        anchor: datetime,
        evidence: dict[str, object],
    ) -> tuple[EventEffect, int]:
        effect = event_effect(event_type, evidence)
        if effect.class_ is None:
            return effect, 0
        count = await self._fan_out(
            device=device,
            kind="event_alert",
            event_id=event_id,
            class_=effect.class_,
            anchor=anchor,
        )
        return effect, count

    async def enqueue_for_class(
        self,
        *,
        device: Device,
        event_id: UUID,
        class_: str,
        anchor: datetime,
    ) -> int:
        return await self._fan_out(
            device=device,
            kind="event_alert",
            event_id=event_id,
            class_=class_,
            anchor=anchor,
        )

    async def enqueue_for_transition(
        self,
        *,
        device: Device,
        previous: str,
        current: str,
        anchor: datetime,
    ) -> int:
        class_ = transition_class(previous, current)
        if class_ is None:
            return 0
        return await self._fan_out(
            device=device,
            kind="device_alert",
            event_id=None,
            class_=class_,
            anchor=anchor,
        )

    async def enqueue_offline(self, *, device: Device, anchor: datetime) -> int:
        return await self._fan_out(
            device=device,
            kind="device_alert",
            event_id=None,
            class_="offline",
            anchor=anchor,
        )

    async def enqueue_invitation(
        self,
        *,
        contact: AccountabilityContact,
        invite_token_hash: str,
        invite_token_ciphertext: str,
        expires_at: datetime,
    ) -> bool:
        user = await self._users.get_by_id(contact.user_id)
        if user is None or user.account_status != "active" or user.notifications_paused:
            return False
        key = hashlib.sha256(
            f"invitation|{contact.id}|{invite_token_hash}".encode()
        ).hexdigest()
        try:
            async with self._session.begin_nested():
                row = await self._outbox.enqueue(
                    kind="invitation",
                    event_id=None,
                    device_id=None,
                    contact_id=contact.id,
                    recipient=contact.contact_email,
                    class_="invitation",
                    dedup_key=key,
                    anchor=expires_at,
                    token_ciphertext=invite_token_ciphertext,
                )
                if row is None:
                    return False
                await self._outbox.consume_quotas(
                    [
                        (
                            "invitation_hour",
                            contact.user_id,
                            self._settings.invitation_rate_limit_per_hour,
                        )
                    ],
                    window="hour",
                )
        except QuotaDenied as exc:
            logger.info(
                "notification.suppressed",
                class_="invitation",
                reason="quota",
                scope=exc.scope,
            )
            return False
        logger.info(
            "notification.enqueued",
            class_="invitation",
            contact_digest=_digest(contact.id),
        )
        return True

    async def enqueue_relationship_notice(
        self,
        *,
        owner_id: UUID,
        contacts: Iterable[AccountabilityContact],
        reason: str,
        subject_id: UUID,
        anchor: datetime,
        owner_email: str | None = None,
    ) -> int:
        """Tell contacts that the owner ended or reduced monitoring (review C1/H1).

        Call this in the same transaction as the owner's change and *before* the
        change makes the contact ineligible. Rows carry no contact reference, so
        removing the contact does not cascade the notice away. No quota applies:
        each reason is terminal per subject or deduplicated per contact per day.
        """
        if reason not in RELATIONSHIP_NOTICE_REASONS:
            raise ValueError("unknown_relationship_reason")
        window = NOTIFICATION_CLASS_WINDOWS_SECONDS["relationship"]
        bucket = int(anchor.timestamp()) // window
        enqueued = 0
        for contact in contacts:
            if contact.user_id != owner_id or not notice_eligible(contact):
                continue
            key = hashlib.sha256(
                f"relationship_notice|{contact.id}|{reason}|{subject_id}|{bucket}".encode()
            ).hexdigest()
            row = await self._outbox.enqueue(
                kind="relationship_notice",
                event_id=None,
                device_id=None,
                contact_id=None,
                recipient=contact.contact_email,
                class_="relationship",
                dedup_key=key,
                anchor=anchor,
                payload_extra={
                    "reason": reason,
                    "owner": str(owner_id),
                    "contact": str(contact.id),
                    # Only for account deletion, where the owner row is gone by
                    # delivery time. Removed from the row once it settles.
                    **({"owner_email": owner_email} if owner_email else {}),
                },
            )
            if row is None:
                continue
            enqueued += 1
            logger.info(
                "notification.enqueued",
                class_="relationship",
                reason=reason,
                contact_digest=_digest(contact.id),
            )
        return enqueued

    async def enqueue_password_reset(
        self, *, user_id: UUID, email: str, reset_id: UUID, code: str, anchor: datetime
    ) -> bool:
        """Queue the one reset email for a code (ADR-0017).

        The code travels to the worker only inside an AES-GCM envelope bound to
        the reset row. No quota applies: requests are rate limited per account
        and per IP before this point, and only the newest code is ever mailed.
        """
        key = hashlib.sha256(f"password_reset|{reset_id}".encode()).hexdigest()
        row = await self._outbox.enqueue(
            kind="password_reset",
            event_id=None,
            device_id=None,
            contact_id=None,
            recipient=email,
            class_="password_reset",
            dedup_key=key,
            anchor=anchor,
            token_ciphertext=encrypt_token(
                self._settings, code, purpose=envelope_purpose(reset_id)
            ),
            payload_extra={"user": str(user_id), "reset": str(reset_id)},
        )
        if row is not None:
            logger.info("notification.enqueued", class_="password_reset")
        return row is not None

    async def _fan_out(
        self,
        *,
        device: Device,
        kind: str,
        event_id: UUID | None,
        class_: str,
        anchor: datetime,
    ) -> int:
        user = await self._users.get_by_id(device.user_id)
        if user is None or user.account_status != "active" or user.notifications_paused:
            return 0
        if device.revoked_at is not None:
            return 0
        contacts = await self._contacts.list_for_user(device.user_id)
        enqueued = 0
        for contact in contacts:
            if not contact_eligible(contact, class_):
                continue
            if await self._enqueue_one(
                device=device,
                contact=contact,
                kind=kind,
                event_id=event_id,
                class_=class_,
                anchor=anchor,
            ):
                enqueued += 1
        return enqueued

    async def _enqueue_one(
        self,
        *,
        device: Device,
        contact: AccountabilityContact,
        kind: str,
        event_id: UUID | None,
        class_: str,
        anchor: datetime,
    ) -> bool:
        key = dedup_key(
            kind=kind,
            contact_id=contact.id,
            device_id=device.id,
            class_=class_,
            anchor=anchor,
        )
        scopes = [
            ("account_day", device.user_id, self._settings.notification_account_daily_limit),
            ("device_day", device.id, self._settings.notification_device_daily_limit),
            ("contact_day", contact.id, self._settings.notification_contact_daily_limit),
        ]
        try:
            async with self._session.begin_nested():
                row = await self._outbox.enqueue(
                    kind=kind,
                    event_id=event_id,
                    device_id=device.id,
                    contact_id=contact.id,
                    recipient=contact.contact_email,
                    class_=class_,
                    dedup_key=key,
                    anchor=anchor,
                )
                if row is None:
                    return False
                await self._outbox.consume_quotas(scopes, window="day")
        except QuotaDenied as exc:
            logger.info(
                "notification.suppressed",
                class_=class_,
                reason="quota",
                scope=exc.scope,
                contact_digest=_digest(contact.id),
            )
            return False
        logger.info(
            "notification.enqueued",
            class_=class_,
            contact_digest=_digest(contact.id),
        )
        return True


def _digest(value: UUID) -> str:
    return hashlib.sha256(str(value).encode("utf-8")).hexdigest()[:12]
