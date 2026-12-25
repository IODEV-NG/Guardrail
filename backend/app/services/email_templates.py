"""Fixed, reviewed notification templates.

No device label, domain, URL, title, query, history, or category is accepted as
input. The only template that carries a link is the invitation; alert withdrawal
is exposed through a ``List-Unsubscribe`` header, not body content.
"""

from __future__ import annotations

TEXT: dict[str, str] = {
    "offline": (
        "Guardrail: we have not received a recent report from a device you are listed "
        "as a trusted contact for. The device may be off, offline, or the app may have "
        "been closed. This does not confirm that protection was removed."
    ),
    "disabled": (
        "Guardrail: protection was turned off on a device you are listed as a trusted "
        "contact for."
    ),
    "tampered": "Guardrail: a device reported a protection integrity problem.",
    "filtering_unavailable": (
        "Guardrail: a device reported that protection is not fully active."
    ),
    "recovery": "Guardrail: the device is reporting protection again.",
}

SUBJECTS: dict[str, str] = {
    "offline": "Guardrail protection notice",
    "disabled": "Guardrail protection notice",
    "tampered": "Guardrail protection notice",
    "filtering_unavailable": "Guardrail protection notice",
    "recovery": "Guardrail protection notice",
    "invitation": "Guardrail trusted-contact invitation",
    "relationship": "Guardrail trusted-contact change",
    "password_reset": "Your Guardrail password reset code",
}

# Relationship notices (review C1/H1). Fixed text; the only input is the
# owner's account address, which the contact already saw on the invitation
# they accepted.
RELATIONSHIP_TEXT: dict[str, str] = {
    "device_revoked": (
        "Guardrail: {owner}, who listed you as a trusted contact, removed a device "
        "from Guardrail. You will no longer receive alerts about that device."
    ),
    "notifications_paused": (
        "Guardrail: {owner}, who listed you as a trusted contact, paused Guardrail "
        "alerts. You will not receive alerts until they turn alerts back on."
    ),
    "contact_revoked": (
        "Guardrail: {owner} removed you as a trusted contact. You will no longer "
        "receive Guardrail alerts from this account."
    ),
    "contact_removed": (
        "Guardrail: {owner} removed you as a trusted contact. You will no longer "
        "receive Guardrail alerts from this account."
    ),
    "account_deleted": (
        "Guardrail: {owner}, who listed you as a trusted contact, deleted their "
        "Guardrail account. You will no longer receive Guardrail alerts from this "
        "account."
    ),
}


def render_alert(class_: str) -> tuple[str, str]:
    try:
        return SUBJECTS[class_], TEXT[class_]
    except KeyError:
        raise ValueError("unknown_notification_class") from None


def render_invitation(*, inviter_email: str, accept_url: str) -> tuple[str, str]:
    body = (
        f"{inviter_email} has invited you to be a trusted contact in Guardrail. "
        f"Open this link to review and accept: {accept_url}"
    )
    return SUBJECTS["invitation"], body


def render_relationship_notice(*, reason: str, owner_email: str) -> tuple[str, str]:
    try:
        template = RELATIONSHIP_TEXT[reason]
    except KeyError:
        raise ValueError("unknown_relationship_reason") from None
    return SUBJECTS["relationship"], template.format(owner=owner_email)


def render_password_reset(*, code: str, minutes: int) -> tuple[str, str]:
    """Fixed reset text. The code is the only input; no link is sent.

    A typed code needs no web page and no deep link, and cannot be opened by a
    mail scanner that follows links.
    """
    grouped = f"{code[:4]} {code[4:]}"
    body = (
        f"Your Guardrail password reset code is {grouped}. It works once and "
        f"expires in {minutes} minutes. Enter it in the Guardrail app to choose a "
        "new password.\n\n"
        "If you did not ask to reset your password, you can ignore this email. "
        "Your password has not changed."
    )
    return SUBJECTS["password_reset"], body
