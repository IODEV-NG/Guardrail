"""add heartbeat identity digest

M6-DB-1 (approved): one nullable column and one length check on ``devices``.

- ``last_heartbeat_digest`` is SHA-256 of the canonical signed heartbeat bytes,
  written in the same UPDATE that advances ``last_sequence``. It is the only way
  to distinguish an identical retry (idempotent 200) from a conflicting reuse of
  the same sequence (409).
- No backfill and no default: no row can hold a non-zero ``last_sequence`` when
  this lands (nothing has ever written it), so there is no legacy identity to
  reconstruct, and ``ADD COLUMN`` without a default is metadata-only.
- Downgrade drops the constraint then the column. Data loss is limited to the
  digest; M6 code must be rolled back with this revision, because it writes the
  column on every heartbeat.

Revision ID: f3a91b7c2d84
Revises: d9bf0c2d5a26
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "f3a91b7c2d84"
down_revision: str | None = "d9bf0c2d5a26"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_CONSTRAINT = "ck_devices_last_heartbeat_digest_len"


def upgrade() -> None:
    op.add_column(
        "devices",
        sa.Column("last_heartbeat_digest", sa.LargeBinary(), nullable=True),
    )
    op.create_check_constraint(
        _CONSTRAINT,
        "devices",
        "last_heartbeat_digest IS NULL OR octet_length(last_heartbeat_digest) = 32",
    )


def downgrade() -> None:
    op.drop_constraint(_CONSTRAINT, "devices", type_="check")
    op.drop_column("devices", "last_heartbeat_digest")
