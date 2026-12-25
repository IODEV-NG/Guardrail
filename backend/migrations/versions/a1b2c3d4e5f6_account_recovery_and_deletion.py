"""Password reset codes and the password-reset outbox kind (ADR-0017)

Adds ``password_reset_codes`` (one outstanding code per account, HMAC only) and
lets the outbox carry a ``password_reset`` row with no event, device, or
contact reference. Account deletion (ADR-0018) needs no schema change: every
owned table already cascades from ``users``.

Downgrade drops the table and deletes queued password-reset emails, which is
documented data loss: codes that were not yet used stop working.

Revision ID: a1b2c3d4e5f6
Revises: e6f7a8b9c0d1
Create Date: 2026-12-25
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "a1b2c3d4e5f6"
down_revision: str | None = "e6f7a8b9c0d1"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_OLD_KINDS = "kind IN ('event_alert', 'device_alert', 'invitation', 'relationship_notice')"
_NEW_KINDS = (
    "kind IN ('event_alert', 'device_alert', 'invitation', 'relationship_notice', "
    "'password_reset')"
)
_OLD_KIND_REFS = (
    "(kind = 'event_alert' AND event_id IS NOT NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'device_alert' AND event_id IS NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'invitation' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'relationship_notice' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NULL)"
)
_NEW_KIND_REFS = (
    _OLD_KIND_REFS
    + " OR (kind = 'password_reset' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NULL)"
)


def upgrade() -> None:
    op.create_table(
        "password_reset_codes",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("code_hash", sa.String(length=64), nullable=False),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("used_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("failed_attempts", sa.Integer(), server_default="0", nullable=False),
        sa.CheckConstraint(
            "failed_attempts >= 0",
            name=op.f("ck_password_reset_codes_failed_attempts_non_negative"),
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_password_reset_codes_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_password_reset_codes")),
    )
    op.create_index(
        "ix_password_reset_codes_user_id", "password_reset_codes", ["user_id"], unique=True
    )

    op.drop_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", type_="check")
    op.drop_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", type_="check")
    op.create_check_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", _NEW_KINDS)
    op.create_check_constraint(
        op.f("ck_notification_outbox_kind_refs"), "notification_outbox", _NEW_KIND_REFS
    )


def downgrade() -> None:
    op.execute("DELETE FROM notification_outbox WHERE kind = 'password_reset'")
    op.drop_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", type_="check")
    op.drop_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", type_="check")
    op.create_check_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", _OLD_KINDS)
    op.create_check_constraint(
        op.f("ck_notification_outbox_kind_refs"), "notification_outbox", _OLD_KIND_REFS
    )
    op.drop_index("ix_password_reset_codes_user_id", table_name="password_reset_codes")
    op.drop_table("password_reset_codes")
