"""m7-db-6: current state-entry timestamp

Q-73. One timestamp on the current device row, overwritten on every state change.
It is not a transition log and cannot reconstruct history.

Revision ID: a3b6f7c8d9e0
Revises: f2a5e6b7c8d9
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "a3b6f7c8d9e0"
down_revision: str | None = "f2a5e6b7c8d9"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "devices", sa.Column("state_changed_at", sa.DateTime(timezone=True), nullable=True)
    )
    op.execute(
        "UPDATE devices SET state_changed_at = COALESCE(last_heartbeat_at, created_at)"
    )


def downgrade() -> None:
    op.drop_column("devices", "state_changed_at")
