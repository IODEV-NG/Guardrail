"""m7-db-3: canonical event payload digest

Q-78. SHA-256 of ``guardrail-event-v1`` canonical bytes, exactly 32 bytes. No
event writer has existed, so the column is NOT NULL on an empty table; the
migration refuses otherwise rather than inventing identity.

Revision ID: d9e3c4f5a6b7
Revises: c8d2b3e4f5a6
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "d9e3c4f5a6b7"
down_revision: str | None = "c8d2b3e4f5a6"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    count = op.get_bind().execute(
        sa.text("SELECT count(*) FROM protection_events")
    ).scalar_one()
    if count:
        raise RuntimeError(
            f"protection_events is not empty ({count} rows); M7-DB-3 cannot backfill identity"
        )
    op.add_column(
        "protection_events",
        sa.Column("payload_digest", sa.LargeBinary(), nullable=False),
    )
    op.create_check_constraint(
        op.f("ck_protection_events_payload_digest_len"),
        "protection_events",
        "octet_length(payload_digest) = 32",
    )


def downgrade() -> None:
    op.drop_constraint(
        op.f("ck_protection_events_payload_digest_len"),
        "protection_events",
        type_="check",
    )
    op.drop_column("protection_events", "payload_digest")
