"""Security-relevant audit trail.

An addition to the specification (which defines no audit table), required by the
approved Phase 1 scope. Append-only in intent. Never contains secrets, tokens,
key material, or browsing data.
"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID, uuid4

from sqlalchemy import CheckConstraint, DateTime, Index, String, Uuid, desc, func, text
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.constants import AUDIT_ACTOR_TYPES as _ACTOR_TYPES
from app.models.constants import AUDIT_RESULTS as _RESULTS
from app.models.constants import sql_in


class AuditLog(Base):
    __tablename__ = "audit_logs"
    __table_args__ = (
        CheckConstraint(sql_in("actor_type", _ACTOR_TYPES), name="actor_type"),
        CheckConstraint(sql_in("result", _RESULTS), name="result"),
        Index("ix_audit_logs_created_at", desc("created_at")),
        Index("ix_audit_logs_actor", "actor_type", "actor_id"),
    )

    id: Mapped[UUID] = mapped_column(Uuid, primary_key=True, default=uuid4)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), nullable=False, server_default=func.now()
    )
    actor_type: Mapped[str] = mapped_column(String(16), nullable=False)
    actor_id: Mapped[UUID | None] = mapped_column(Uuid)
    action: Mapped[str] = mapped_column(String(64), nullable=False)
    target_type: Mapped[str | None] = mapped_column(String(32))
    target_id: Mapped[UUID | None] = mapped_column(Uuid)
    result: Mapped[str] = mapped_column(String(16), nullable=False)
    request_id: Mapped[str | None] = mapped_column(String(64))
    metadata_json: Mapped[dict[str, object]] = mapped_column(
        JSONB, nullable=False, server_default=text("'{}'::jsonb")
    )
