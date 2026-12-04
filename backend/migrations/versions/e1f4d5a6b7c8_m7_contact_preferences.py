"""m7-db-4: contact consent, owner permissions, delivery channel, normalized email

Q-55, Q-71, Q-79. The original address is retained for delivery; the lowercased
trimmed form is the per-account duplicate key. Existing rows are backfilled from
their original address; no contact is merged or consent transferred.

Revision ID: e1f4d5a6b7c8
Revises: d9e3c4f5a6b7
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "e1f4d5a6b7c8"
down_revision: str | None = "d9e3c4f5a6b7"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "accountability_contacts",
        sa.Column("contact_email_normalized", sa.String(length=320), nullable=True),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column(
            "notification_channel",
            sa.String(length=16),
            server_default="email",
            nullable=False,
        ),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column(
            "contact_consents",
            postgresql.JSONB(astext_type=sa.Text()),
            server_default=sa.text("'{}'::jsonb"),
            nullable=False,
        ),
    )
    op.add_column(
        "accountability_contacts",
        sa.Column(
            "owner_permissions",
            postgresql.JSONB(astext_type=sa.Text()),
            server_default=sa.text("'{}'::jsonb"),
            nullable=False,
        ),
    )

    op.execute(
        "UPDATE accountability_contacts "
        "SET contact_email_normalized = lower(btrim(contact_email))"
    )
    op.alter_column(
        "accountability_contacts", "contact_email_normalized", nullable=False
    )

    op.create_unique_constraint(
        op.f("uq_accountability_contacts_user_id_contact_email_normalized"),
        "accountability_contacts",
        ["user_id", "contact_email_normalized"],
    )
    op.create_check_constraint(
        op.f("ck_accountability_contacts_notification_channel"),
        "accountability_contacts",
        "notification_channel = 'email'",
    )
    op.create_check_constraint(
        op.f("ck_accountability_contacts_contact_consents_object"),
        "accountability_contacts",
        "jsonb_typeof(contact_consents) = 'object'",
    )
    op.create_check_constraint(
        op.f("ck_accountability_contacts_owner_permissions_object"),
        "accountability_contacts",
        "jsonb_typeof(owner_permissions) = 'object'",
    )


def downgrade() -> None:
    op.drop_constraint(
        op.f("ck_accountability_contacts_owner_permissions_object"),
        "accountability_contacts",
        type_="check",
    )
    op.drop_constraint(
        op.f("ck_accountability_contacts_contact_consents_object"),
        "accountability_contacts",
        type_="check",
    )
    op.drop_constraint(
        op.f("ck_accountability_contacts_notification_channel"),
        "accountability_contacts",
        type_="check",
    )
    op.drop_constraint(
        op.f("uq_accountability_contacts_user_id_contact_email_normalized"),
        "accountability_contacts",
        type_="unique",
    )
    op.drop_column("accountability_contacts", "owner_permissions")
    op.drop_column("accountability_contacts", "contact_consents")
    op.drop_column("accountability_contacts", "notification_channel")
    op.drop_column("accountability_contacts", "contact_email_normalized")
