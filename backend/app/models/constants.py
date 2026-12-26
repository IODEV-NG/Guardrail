"""Shared enumerations as plain tuples.

Native database ENUM types are avoided on purpose: adding a value to a Postgres
enum requires its own migration choreography, while a varchar + CHECK keeps
additive changes reviewable and reversible.
"""

from __future__ import annotations

PROTECTION_STATES: tuple[str, ...] = (
    "PROTECTED",
    "DEGRADED",
    "UNVERIFIED",
    "DISABLED",
    "OFFLINE_OR_UNREACHABLE",
)

# Lowercase wire tokens (X7) mapped to the stored internal states. The wire
# vocabulary deliberately has no `offline_or_unreachable`: that state is
# server-derived and cannot be claimed by a device that just reported.
WIRE_TO_PROTECTION_STATE: dict[str, str] = {
    "protected": "PROTECTED",
    "degraded": "DEGRADED",
    "unverified": "UNVERIFIED",
    "disabled": "DISABLED",
}

ACCOUNT_STATUSES: tuple[str, ...] = ("active", "disabled", "deleted")

PLATFORMS: tuple[str, ...] = ("android", "ios")

CONTACT_VERIFICATION_STATUSES: tuple[str, ...] = ("pending", "accepted", "revoked")

NOTIFICATION_STATUSES: tuple[str, ...] = (
    "pending",
    "retrying",
    "handed_off",
    "sent",
    "dead",
)

NOTIFICATION_CHANNELS: tuple[str, ...] = ("email", "push")

NOTIFICATION_KINDS: tuple[str, ...] = (
    "event_alert",
    "device_alert",
    "invitation",
    "relationship_notice",
    "password_reset",
)

# Why a relationship notice was sent. These tell a contact that monitoring was
# ended or reduced by the owner (review C1/H1). They bypass the owner's pause,
# per-class consent and quotas, because they are about the relationship itself.
RELATIONSHIP_NOTICE_REASONS: tuple[str, ...] = (
    "device_revoked",
    "notifications_paused",
    "contact_revoked",
    "contact_removed",
    "account_deleted",
)

# Closed wire enum for client events. Severity and notification eligibility are
# server-derived; the client never supplies either.
EVENT_TYPES: tuple[str, ...] = (
    "protection_disabled",
    "vpn_disconnected",
    "filtering_unavailable",
    "policy_tampered",
    "protection_restored",
)

NOTIFICATION_CLASSES: tuple[str, ...] = (
    "offline",
    "disabled",
    "tampered",
    "filtering_unavailable",
    "recovery",
    "invitation",
    "relationship",
    "password_reset",
)

# Per-class consent/permission defaults. Optional classes are off.
#
# ``disabled`` is on by default (review C1): a clean stop of protection sends a
# final DISABLED heartbeat, the sweep never turns DISABLED into OFFLINE (Q-38),
# so without this class the most common way to stop protection told nobody.
# Both sides can still turn it off: the contact at acceptance, the owner through
# permissions.
CONTACT_CONSENT_DEFAULTS: dict[str, bool] = {
    "offline": True,
    "tampered": True,
    "filtering": False,
    "disabled": True,
    "recovery": False,
}

NOTIFICATION_CLASS_WINDOWS_SECONDS: dict[str, int] = {
    "offline": 6 * 60 * 60,
    "disabled": 24 * 60 * 60,
    "tampered": 60 * 60,
    "filtering_unavailable": 6 * 60 * 60,
    "recovery": 6 * 60 * 60,
    "relationship": 24 * 60 * 60,
}

AUDIT_ACTOR_TYPES: tuple[str, ...] = ("user", "device", "system")

AUDIT_RESULTS: tuple[str, ...] = ("success", "failure")


def sql_in(column: str, values: tuple[str, ...]) -> str:
    """Render a CHECK expression for a closed set of lowercase tokens."""
    rendered = ", ".join(f"'{value}'" for value in values)
    return f"{column} IN ({rendered})"
