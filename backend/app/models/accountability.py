"""Trusted contacts and the durable notification outbox."""

from __future__ import annotations

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import (
    CheckConstraint,
    DateTime,
    ForeignKey,
    ForeignKeyConstraint,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
    Uuid,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin
from app.models.constants import CONTACT_VERIFICATION_STATUSES as _CONTACT_STATUSES
from app.models.constants import NOTIFICATION_CHANNELS as _CHANNELS
from app.models.constants import NOTIFICATION_KINDS as _KINDS
from app.models.constants import NOTIFICATION_STATUSES as _OUTBOX_STATUSES
from app.models.constants import sql_in


class AccountabilityContact(Base, TimestampMixin):
    """A trusted contact, invited without creating a Guardrail account.

    Invitations are bearer credentials: stored only as a hash, single use, and
    expiring.
    """

    __tablename__ = "accountability_contacts"
    __table_args__ = (
        CheckConstraint(
            sql_in("verification_status", _CONTACT_STATUSES), name="verification_status"
        ),
        CheckConstraint("notification_channel = 'email'", name="notification_channel"),
        CheckConstraint(
            "jsonb_typeof(contact_consents) = 'object'", name="contact_consents_object"
        ),
        CheckConstraint(
            "jsonb_typeof(owner_permissions) = 'object'", name="owner_permissions_object"
        ),
        UniqueConstraint(
            "user_id",
            "contact_email_normalized",
            name="uq_accountability_contacts_user_id_contact_email_normalized",
        ),
        Index("ix_accountability_contacts_user_id", "user_id"),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    contact_name: Mapped[str] = mapped_column(String(100), nullable=False)
    # The original address is preserved for delivery; the normalized form is the
    # duplicate-detection key only (Q-71/Q-79).
    contact_email: Mapped[str] = mapped_column(String(320), nullable=False)
    contact_email_normalized: Mapped[str] = mapped_column(String(320), nullable=False)
    contact_phone: Mapped[str | None] = mapped_column(String(32))
    notification_channel: Mapped[str] = mapped_column(
        String(16), nullable=False, server_default="email"
    )
    contact_consents: Mapped[dict[str, object]] = mapped_column(
        JSONB, nullable=False, server_default=text("'{}'::jsonb")
    )
    owner_permissions: Mapped[dict[str, object]] = mapped_column(
        JSONB, nullable=False, server_default=text("'{}'::jsonb")
    )
    verification_status: Mapped[str] = mapped_column(
        String(32), nullable=False, server_default="pending"
    )
    consent_timestamp: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    invite_token_hash: Mapped[str | None] = mapped_column(String(64), unique=True)
    invite_expires_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    # Random unsubscribe bearer token: hash for verification, encrypted copy for
    # the delivery worker, and an explicit expiry. All three are cleared when
    # the contact withdraws, is revoked, or is removed.
    unsubscribe_token_hash: Mapped[str | None] = mapped_column(String(64), unique=True)
    unsubscribe_token_expires_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True)
    )
    unsubscribe_token_ciphertext: Mapped[str | None] = mapped_column(Text)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class NotificationOutbox(Base):
    """Durable outbound notification queue.

    The table, not the broker, is the queue of record: retries, backoff, and
    dead-lettering are state transitions here, so a Redis flush costs promptness
    rather than notifications.
    """

    __tablename__ = "notification_outbox"
    __table_args__ = (
        CheckConstraint(sql_in("channel", _CHANNELS), name="channel"),
        CheckConstraint(sql_in("status", _OUTBOX_STATUSES), name="status"),
        CheckConstraint(sql_in("kind", _KINDS), name="kind"),
        CheckConstraint(
            "(kind = 'event_alert' AND event_id IS NOT NULL AND device_id IS NOT NULL "
            "AND contact_id IS NOT NULL) OR "
            "(kind = 'device_alert' AND event_id IS NULL AND device_id IS NOT NULL "
            "AND contact_id IS NOT NULL) OR "
            "(kind = 'invitation' AND event_id IS NULL AND device_id IS NULL "
            "AND contact_id IS NOT NULL) OR "
            "(kind = 'relationship_notice' AND event_id IS NULL AND device_id IS NULL "
            "AND contact_id IS NULL) OR "
            "(kind = 'password_reset' AND event_id IS NULL AND device_id IS NULL "
            "AND contact_id IS NULL)",
            name="kind_refs",
        ),
        ForeignKeyConstraint(
            ["event_id", "device_id"],
            ["protection_events.id", "protection_events.device_id"],
            name="fk_notification_outbox_event_device",
            ondelete="CASCADE",
        ),
        Index("ix_notification_outbox_event_id", "event_id"),
        Index("ix_notification_outbox_contact_id", "contact_id"),
        Index("ix_notification_outbox_device_id", "device_id"),
        # Deduplication is contact-scoped: one alert per contact, device, class,
        # and stable anchor window, no matter how many workers race.
        Index("ix_notification_outbox_dedup_key", "dedup_key", unique=True),
        Index(
            "ix_notification_outbox_ready",
            "status",
            "next_attempt_at",
            postgresql_where=text("status IN ('pending', 'retrying')"),
        ),
        Index(
            "ix_notification_outbox_handoff",
            "status",
            "handoff_started_at",
            postgresql_where=text("status = 'handed_off'"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    kind: Mapped[str] = mapped_column(String(32), nullable=False, server_default="event_alert")
    event_id: Mapped[UUID | None] = mapped_column(Uuid, nullable=True)
    device_id: Mapped[UUID | None] = mapped_column(
        Uuid, ForeignKey("devices.id", ondelete="CASCADE"), nullable=True
    )
    # NULL only for relationship notices: they must survive the contact row's
    # deletion (removal is a hard delete), so they carry the recipient and the
    # owner/contact ids in the payload instead of a cascading reference.
    contact_id: Mapped[UUID | None] = mapped_column(
        Uuid,
        ForeignKey("accountability_contacts.id", ondelete="CASCADE"),
        nullable=True,
    )
    channel: Mapped[str] = mapped_column(String(16), nullable=False)
    recipient: Mapped[str] = mapped_column(String(320), nullable=False)
    payload_json: Mapped[dict[str, object]] = mapped_column(
        JSONB, nullable=False, server_default=text("'{}'::jsonb")
    )
    status: Mapped[str] = mapped_column(String(16), nullable=False, server_default="pending")
    attempt_count: Mapped[int] = mapped_column(Integer, nullable=False, server_default="0")
    next_attempt_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, server_default=func.now()
    )
    last_error: Mapped[str | None] = mapped_column(String(500))
    dedup_key: Mapped[str] = mapped_column(String(64), nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, server_default=func.now()
    )
    delivered_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    handoff_started_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    handoff_token: Mapped[UUID | None] = mapped_column(Uuid)
    # Authenticated-encrypted raw invitation token, only for the worker's one
    # permitted link. Cleared on acceptance, expiry, suppression, or delivery.
    token_ciphertext: Mapped[str | None] = mapped_column(Text)


class NotificationQuota(Base):
    """Durable flood-control counter. PostgreSQL is authoritative; Redis is not."""

    __tablename__ = "notification_quotas"
    __table_args__ = (CheckConstraint("count >= 0", name="count_non_negative"),)

    scope: Mapped[str] = mapped_column(String(16), primary_key=True)
    scope_id: Mapped[UUID] = mapped_column(Uuid, primary_key=True)
    window_start: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), primary_key=True
    )
    count: Mapped[int] = mapped_column(Integer, nullable=False, server_default="0")
