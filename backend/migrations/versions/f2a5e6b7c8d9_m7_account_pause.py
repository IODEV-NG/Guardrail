"""m7-db-5: account-wide notification pause

Q-77. Checked at the final handoff gate, so a pause suppresses every queued row
that has not been handed to the provider.

Revision ID: f2a5e6b7c8d9
Revises: e1f4d5a6b7c8
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "f2a5e6b7c8d9"
down_revision: str | None = "e1f4d5a6b7c8"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "users",
        sa.Column(
            "notifications_paused",
            sa.Boolean(),
            server_default=sa.text("false"),
            nullable=False,
        ),
    )


def downgrade() -> None:
    op.drop_column("users", "notifications_paused")
