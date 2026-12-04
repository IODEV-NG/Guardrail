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
