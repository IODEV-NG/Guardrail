"""m7-db-1: outbox kinds, references, and event/device integrity

Approved by Q-54. The table has never had a writer, so every added reference is
NOT NULL on an empty table. The migration refuses to run if rows exist rather
than inventing a kind or contact for legacy data.

Downgrade deletes non-event rows and restores the single event FK; that is
documented data loss and is not appropriate in production.

Revision ID: b7c1a2d3e4f5
Revises: f3a91b7c2d84
Create Date: 2026-11-08
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "b7c1a2d3e4f5"
down_revision: str | None = "f3a91b7c2d84"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_OLD_EVENT_FK = "fk_notification_outbox_event_id_protection_events"
_KIND_REFS = (
    "(kind = 'event_alert' AND event_id IS NOT NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'device_alert' AND event_id IS NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'invitation' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NOT NULL)"
)


def _require_empty(table: str) -> None:
    count = op.get_bind().execute(sa.text(f"SELECT count(*) FROM {table}")).scalar_one()
    if count:
        raise RuntimeError(
            f"{table} is not empty ({count} rows); M7-DB-1 requires an empty outbox"
        )


def upgrade() -> None:
    _require_empty("notification_outbox")

    op.alter_column("notification_outbox", "event_id", nullable=True)
    op.add_column(
        "notification_outbox",
        sa.Column("kind", sa.String(length=32), server_default="event_alert", nullable=False),
    )
    op.add_column("notification_outbox", sa.Column("device_id", sa.Uuid(), nullable=True))
    op.add_column("notification_outbox", sa.Column("contact_id", sa.Uuid(), nullable=False))

    op.create_foreign_key(
        op.f("fk_notification_outbox_device_id_devices"),
        "notification_outbox",
        "devices",
        ["device_id"],
        ["id"],
        ondelete="CASCADE",
    )
    op.create_foreign_key(
        op.f("fk_notification_outbox_contact_id_accountability_contacts"),
        "notification_outbox",
        "accountability_contacts",
        ["contact_id"],
        ["id"],
        ondelete="CASCADE",
    )

    op.create_unique_constraint(
        op.f("uq_protection_events_id_device"),
        "protection_events",
        ["id", "device_id"],
    )
    op.drop_constraint(op.f(_OLD_EVENT_FK), "notification_outbox", type_="foreignkey")
    op.create_foreign_key(
        op.f("fk_notification_outbox_event_device"),
        "notification_outbox",
        "protection_events",
        ["event_id", "device_id"],
        ["id", "device_id"],
        ondelete="CASCADE",
    )

    op.create_check_constraint(
        op.f("ck_notification_outbox_kind"),
        "notification_outbox",
        "kind IN ('event_alert', 'device_alert', 'invitation')",
    )
    op.create_check_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", _KIND_REFS)
    op.create_index(
        "ix_notification_outbox_contact_id", "notification_outbox", ["contact_id"]
    )
    op.create_index(
        "ix_notification_outbox_device_id", "notification_outbox", ["device_id"]
    )


def downgrade() -> None:
    op.drop_index("ix_notification_outbox_device_id", table_name="notification_outbox")
    op.drop_index("ix_notification_outbox_contact_id", table_name="notification_outbox")
    op.drop_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", type_="check")
    op.drop_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", type_="check")
    op.drop_constraint(
        op.f("fk_notification_outbox_event_device"), "notification_outbox", type_="foreignkey"
    )
    op.drop_constraint(
        op.f("uq_protection_events_id_device"), "protection_events", type_="unique"
    )
    op.create_foreign_key(
        op.f(_OLD_EVENT_FK),
        "notification_outbox",
        "protection_events",
        ["event_id"],
        ["id"],
        ondelete="CASCADE",
    )

    # Documented data loss: invitations and server-observed alerts cannot exist
    # in the pre-M7 shape (event_id NOT NULL).
    op.execute(
        "DELETE FROM notification_outbox WHERE kind <> 'event_alert' OR event_id IS NULL"
    )
    op.alter_column("notification_outbox", "event_id", nullable=False)
    op.drop_constraint(
        op.f("fk_notification_outbox_contact_id_accountability_contacts"),
        "notification_outbox",
        type_="foreignkey",
    )
    op.drop_constraint(
        op.f("fk_notification_outbox_device_id_devices"),
        "notification_outbox",
        type_="foreignkey",
    )
    op.drop_column("notification_outbox", "contact_id")
    op.drop_column("notification_outbox", "device_id")
    op.drop_column("notification_outbox", "kind")
