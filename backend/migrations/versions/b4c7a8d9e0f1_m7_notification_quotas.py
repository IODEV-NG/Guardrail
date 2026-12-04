"""m7-db-7: durable notification quotas

Q-69. PostgreSQL is authoritative for account/device/contact flood caps; Redis
is at most an accelerator. The table stores UUID scope identifiers only, no
recipient PII. Cleanup is deferred.

Revision ID: b4c7a8d9e0f1
Revises: a3b6f7c8d9e0
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "b4c7a8d9e0f1"
down_revision: str | None = "a3b6f7c8d9e0"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "notification_quotas",
        sa.Column("scope", sa.String(length=16), nullable=False),
        sa.Column("scope_id", sa.Uuid(), nullable=False),
        sa.Column("window_start", sa.DateTime(timezone=True), nullable=False),
        sa.Column("count", sa.Integer(), server_default="0", nullable=False),
        sa.CheckConstraint("count >= 0", name="ck_notification_quotas_count_non_negative"),
        sa.PrimaryKeyConstraint(
            "scope", "scope_id", "window_start", name="pk_notification_quotas"
        ),
    )


def downgrade() -> None:
    op.drop_table("notification_quotas")
