"""Central log redaction: secrets must never reach a log record."""

from __future__ import annotations

import pytest

from app.logging import redact_sensitive


@pytest.mark.parametrize(
    "key",
    [
        "password",
        "new_password",
        "current_password",
        "password_hash",
        "token",
        "access_token",
        "refresh_token",
        "authorization",
        "jwt_secret",
        "client_secret",
        "invite_token",
    ],
)
def test_sensitive_keys_are_redacted(key: str) -> None:
    processed = redact_sensitive(None, "info", {"event": "x", key: "sup3r-secret-value"})

    assert processed[key] == "[REDACTED]"
    assert "sup3r-secret-value" not in str(processed)


def test_case_insensitive_redaction() -> None:
    processed = redact_sensitive(None, "info", {"event": "x", "Password": "hunter2hunter2"})

    assert processed["Password"] == "[REDACTED]"


def test_non_sensitive_fields_survive() -> None:
    processed = redact_sensitive(
        None, "info", {"event": "auth.login_succeeded", "user_id": "abc", "status": "ok"}
    )

    assert processed["user_id"] == "abc"
    assert processed["status"] == "ok"
