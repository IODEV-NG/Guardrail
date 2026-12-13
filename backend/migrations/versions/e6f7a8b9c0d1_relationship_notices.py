"""review C1/H1: relationship notices to trusted contacts

Adds the ``relationship_notice`` outbox kind. These rows tell a contact that the
owner ended or reduced monitoring (device revoked, alerts paused, contact
revoked or removed). Removing a contact is a hard delete, so a notice row keeps
no reference to the contact: ``contact_id`` becomes nullable, and ``kind_refs``
allows NULL only for this kind.

Downgrade deletes relationship notices, which is documented data loss.

Revision ID: e6f7a8b9c0d1
Revises: c5d8b9e0f1a2
Create Date: 2026-12-13
"""

from __future__ import annotations

from collections.abc import Sequence

from alembic import op

revision: str = "e6f7a8b9c0d1"
down_revision: str | None = "c5d8b9e0f1a2"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

_OLD_KINDS = "kind IN ('event_alert', 'device_alert', 'invitation')"
_NEW_KINDS = "kind IN ('event_alert', 'device_alert', 'invitation', 'relationship_notice')"
_OLD_KIND_REFS = (
    "(kind = 'event_alert' AND event_id IS NOT NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'device_alert' AND event_id IS NULL AND device_id IS NOT NULL "
    "AND contact_id IS NOT NULL) OR "
    "(kind = 'invitation' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NOT NULL)"
)
_NEW_KIND_REFS = (
    _OLD_KIND_REFS
    + " OR (kind = 'relationship_notice' AND event_id IS NULL AND device_id IS NULL "
    "AND contact_id IS NULL)"
)


def upgrade() -> None:
    op.drop_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", type_="check")
    op.drop_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", type_="check")
    op.alter_column("notification_outbox", "contact_id", nullable=True)
    op.create_check_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", _NEW_KINDS)
    op.create_check_constraint(
        op.f("ck_notification_outbox_kind_refs"), "notification_outbox", _NEW_KIND_REFS
    )


def downgrade() -> None:
    op.execute("DELETE FROM notification_outbox WHERE kind = 'relationship_notice'")
    op.drop_constraint(op.f("ck_notification_outbox_kind_refs"), "notification_outbox", type_="check")
    op.drop_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", type_="check")
    op.alter_column("notification_outbox", "contact_id", nullable=False)
    op.create_check_constraint(op.f("ck_notification_outbox_kind"), "notification_outbox", _OLD_KINDS)
    op.create_check_constraint(
        op.f("ck_notification_outbox_kind_refs"), "notification_outbox", _OLD_KIND_REFS
    )
