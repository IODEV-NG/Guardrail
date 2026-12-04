"""Device registry and per-device signing keys."""

from __future__ import annotations

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    LargeBinary,
    String,
    Text,
    Uuid,
    func,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin
from app.models.constants import PLATFORMS as _PLATFORMS
from app.models.constants import PROTECTION_STATES as _PROTECTION_STATES
from app.models.constants import sql_in


class Device(Base, TimestampMixin):
    __tablename__ = "devices"
    __table_args__ = (
        CheckConstraint(sql_in("platform", _PLATFORMS), name="platform"),
        CheckConstraint(sql_in("protection_state", _PROTECTION_STATES), name="protection_state"),
        # M6-DB-1: the identity of the last accepted heartbeat is exactly 32
        # bytes (SHA-256) or absent. Enforced by the database, not just the ORM.
        CheckConstraint(
            "last_heartbeat_digest IS NULL OR octet_length(last_heartbeat_digest) = 32",
            name="last_heartbeat_digest_len",
        ),
        Index("ix_devices_user_id", "user_id"),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    device_name: Mapped[str] = mapped_column(String(100), nullable=False)
    platform: Mapped[str] = mapped_column(String(16), nullable=False)
    os_version: Mapped[str | None] = mapped_column(String(50))
    app_version: Mapped[str | None] = mapped_column(String(50))
    enrollment_mode: Mapped[str | None] = mapped_column(String(32))
    # Retained for the specification's single-column layout; the authoritative
    # active key lives in `device_keys`, which supports rotation and revocation.
    public_key: Mapped[str | None] = mapped_column(Text)

    protection_state: Mapped[str] = mapped_column(
        String(32), nullable=False, server_default="UNVERIFIED"
    )
    policy_version: Mapped[int] = mapped_column(Integer, nullable=False, server_default="0")
    last_heartbeat_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    # Monotonic heartbeat sequence; the replay gate compares against this in a
    # single conditional UPDATE, never read-modify-write.
    last_sequence: Mapped[int] = mapped_column(BigInteger, nullable=False, server_default="0")
    # SHA-256 of the canonical signed heartbeat bytes, written in the same
    # statement that advances `last_sequence`. NULL means "no heartbeat accepted
    # under M6". Never returned, never logged, never used for authentication.
    last_heartbeat_digest: Mapped[bytes | None] = mapped_column(LargeBinary)
    # Current-state metadata, NOT transition history (Q-73). Replaced on every
    # state change; used for recovery eligibility and stable dedup anchors.
    state_changed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


class DeviceKey(Base):
    """Public signing key for a device.

    An addition to the specification (which has one `devices.public_key` column):
    without key ids there is no way to rotate or revoke a key without breaking
    every other device's contract.
    """

    __tablename__ = "device_keys"
    __table_args__ = (Index("ix_device_keys_device_id", "device_id"),)

    key_id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    device_id: Mapped[UUID] = mapped_column(
        Uuid, ForeignKey("devices.id", ondelete="CASCADE"), nullable=False
    )
    algorithm: Mapped[str] = mapped_column(
        String(16), nullable=False, server_default="ES256-DER"
    )
    public_key: Mapped[str] = mapped_column(Text, nullable=False, unique=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, server_default=func.now()
    )
    not_before: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    not_after: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
