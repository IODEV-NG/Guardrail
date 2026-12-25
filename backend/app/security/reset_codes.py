"""Password-reset codes (ADR-0017).

The code is typed by the person, so it is short: eight decimal digits. That is
too small to protect with a plain hash, so storage keeps an HMAC keyed by the
server and bound to the reset row. Guessing is bounded online by the per-code
attempt cap and the confirm rate limits, not by the code's size alone.
"""

from __future__ import annotations

import hashlib
import hmac
import secrets
from uuid import UUID

from app.config import Settings

CODE_DIGITS = 8
_DOMAIN = b"guardrail-password-reset-v1"


def generate_code() -> str:
    """Eight uniformly random digits, leading zeros kept."""
    return f"{secrets.randbelow(10**CODE_DIGITS):0{CODE_DIGITS}d}"


def normalise_code(value: str) -> str:
    """Accept what people type: spaces and hyphens between digit groups."""
    return value.replace(" ", "").replace("-", "").strip()


def _key(settings: Settings) -> bytes:
    # Derived, not reused raw, so the reset HMAC and JWT signatures never share
    # a key even though both come from the one configured secret.
    return hmac.new(
        settings.jwt_secret.get_secret_value().encode("utf-8"), _DOMAIN, hashlib.sha256
    ).digest()


def code_hash(settings: Settings, *, reset_id: UUID, code: str) -> str:
    message = f"{reset_id}|{code}".encode("ascii", errors="replace")
    return hmac.new(_key(settings), message, hashlib.sha256).hexdigest()


def code_matches(settings: Settings, *, reset_id: UUID, code: str, stored_hash: str) -> bool:
    return hmac.compare_digest(code_hash(settings, reset_id=reset_id, code=code), stored_hash)


def envelope_purpose(reset_id: UUID) -> str:
    """AES-GCM associated data for the outbox copy of the code."""
    return f"password_reset:{reset_id}"
