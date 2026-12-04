"""m7-db-8: random contact tokens with encrypted worker material

Invitation and unsubscribe tokens are now 32 random bytes. Only SHA-256 hashes
verify them. The worker needs the raw invitation token to build the one
permitted link, so an AES-256-GCM envelope is stored separately on the outbox;
the contact's unsubscribe envelope is stored on the contact row for reuse across
alerts. Both use a dedicated key, never ``JWT_SECRET``.

Pre-deployment note: pending invitations created by the deterministic scheme
have no encrypted copy and therefore cannot be sent by the new worker. They
remain undelivered; the owner must remove and re-invite the contact. M7 has not
been deployed, so no production rows are expected.

Revision ID: c5d8b9e0f1a2
Revises: b4c7a8d9e0f1
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "c5d8b9e0f1a2"
down_revision: str | None = "b4c7a8d9e0f1"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "notification_outbox",
        sa.Column("token_ciphertext", sa.Text(), nullable=True),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column("unsubscribe_token_hash", sa.String(length=64), nullable=True),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column(
            "unsubscribe_token_expires_at",
            sa.DateTime(timezone=True),
            nullable=True,
        ),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column("unsubscribe_token_ciphertext", sa.Text(), nullable=True),
    )
    op.create_unique_constraint(
        op.f("uq_accountability_contacts_unsubscribe_token_hash"),
        "accountability_contacts",
        ["unsubscribe_token_hash"],
    )
    # The previous deterministic invitation scheme cannot produce the required
    # encrypted copy. Invalidate those pending invitations rather than leaving a
    # usable legacy bearer token or a silently undeliverable invitation. M7 has
    # not been deployed, so this affects no production rows.
    op.execute(
        "UPDATE accountability_contacts "
        "SET invite_token_hash = NULL, invite_expires_at = NULL "
        "WHERE verification_status = 'pending'"
    )


def downgrade() -> None:
    op.drop_constraint(
        op.f("uq_accountability_contacts_unsubscribe_token_hash"),
        "accountability_contacts",
        type_="unique",
    )
    op.drop_column("accountability_contacts", "unsubscribe_token_ciphertext")
    op.drop_column("accountability_contacts", "unsubscribe_token_expires_at")
    op.drop_column("accountability_contacts", "unsubscribe_token_hash")
    op.drop_column("notification_outbox", "token_ciphertext")
