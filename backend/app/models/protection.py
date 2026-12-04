"""Versioned policy documents and protection events."""

from __future__ import annotations

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import (
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    LargeBinary,
    String,
    UniqueConstraint,
    Uuid,
    desc,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin


class ProtectionPolicy(Base, TimestampMixin):
    """One policy document per (device, version).

    Versions are append-only and monotonic per device: a "rollback" publishes a
    new version carrying the old content, so history is never rewritten.
    """

    __tablename__ = "protection_policies"
    __table_args__ = (
        UniqueConstraint("device_id", "version", name="uq_protection_policies_device_version"),
        Index(
            "ix_protection_policies_device_version",
            "device_id",
            desc("version"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    device_id: Mapped[UUID] = mapped_column(
        Uuid, ForeignKey("devices.id", ondelete="CASCADE"), nullable=False
    )
    version: Mapped[int] = mapped_column(Integer, nullable=False)
    policy_json: Mapped[dict[str, object]] = mapped_column(JSONB, nullable=False)


class ProtectionEvent(Base):
    """A protection state transition or failure reported by a device.

    `client_event_id` is an addition required by the idempotency requirement; the
    unique (device_id, client_event_id) pair is the mechanism, so a retried
    submission can never double-count.
    """

    __tablename__ = "protection_events"
    __table_args__ = (
        UniqueConstraint("device_id", "client_event_id", name="uq_protection_events_client"),
        # Required as the parent key of the outbox's composite event/device FK.
        UniqueConstraint("id", "device_id", name="uq_protection_events_id_device"),
        CheckConstraint(
            "octet_length(payload_digest) = 32", name="payload_digest_len"
        ),
        Index("ix_protection_events_device_time", "device_id", desc("event_timestamp")),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    device_id: Mapped[UUID] = mapped_column(
        Uuid, ForeignKey("devices.id", ondelete="CASCADE"), nullable=False
    )
    client_event_id: Mapped[UUID] = mapped_column(Uuid, nullable=False)
    # SHA-256 of the canonical signed event bytes; identity, not authentication.
    payload_digest: Mapped[bytes] = mapped_column(LargeBinary, nullable=False)
    event_type: Mapped[str] = mapped_column(String(64), nullable=False)
    severity: Mapped[str] = mapped_column(String(16), nullable=False, server_default="info")
    event_timestamp: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    received_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, server_default=func.now()
    )
    # Bounded, allowlisted keys only. No domains, URLs, titles, SSIDs, or IPs.
    metadata_json: Mapped[dict[str, object]] = mapped_column(
        JSONB, nullable=False, server_default=text("'{}'::jsonb")
    )
    notification_status: Mapped[str] = mapped_column(
        String(32), nullable=False, server_default="pending"
    )
