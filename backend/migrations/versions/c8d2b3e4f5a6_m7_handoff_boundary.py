"""m7-db-2: durable provider-handoff boundary

Q-76 requires no database transaction or row lock across SMTP. A committed
``handed_off`` marker plus a token fences settlement by the worker that made the
handoff. ``handoff_started_at`` is also the recoverable lease.

Revision ID: c8d2b3e4f5a6
Revises: b7c1a2d3e4f5
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "c8d2b3e4f5a6"
down_revision: str | None = "b7c1a2d3e4f5"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_NEW_STATUSES = "('pending', 'retrying', 'handed_off', 'sent', 'dead')"
_OLD_STATUSES = "('pending', 'retrying', 'sent', 'dead')"


def upgrade() -> None:
    op.add_column(
        "notification_outbox",
        sa.Column("handoff_started_at", sa.DateTime(timezone=True), nullable=True),
    )
    op.add_column(
        "notification_outbox", sa.Column("handoff_token", sa.Uuid(), nullable=True)
    )
    op.drop_constraint(op.f("ck_notification_outbox_status"), "notification_outbox", type_="check")
    op.create_check_constraint(
        op.f("ck_notification_outbox_status"),
        "notification_outbox",
        f"status IN {_NEW_STATUSES}",
    )
    op.create_index(
        "ix_notification_outbox_handoff",
        "notification_outbox",
        ["status", "handoff_started_at"],
        postgresql_where=sa.text("status = 'handed_off'"),
    )


def downgrade() -> None:
    op.drop_index("ix_notification_outbox_handoff", table_name="notification_outbox")
    op.execute(
        "UPDATE notification_outbox SET status = 'retrying', "
        "last_error = 'handoff_unconfirmed' WHERE status = 'handed_off'"
    )
    op.drop_constraint(op.f("ck_notification_outbox_status"), "notification_outbox", type_="check")
    op.create_check_constraint(
        op.f("ck_notification_outbox_status"),
        "notification_outbox",
        f"status IN {_OLD_STATUSES}",
    )
    op.drop_column("notification_outbox", "handoff_token")
    op.drop_column("notification_outbox", "handoff_started_at")
