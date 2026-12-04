"""The redaction filter must hide credentials and preserve operational metrics.

SEC-M4-01: substring matching on field names missed `public_key` while turning
`refresh_tokens_revoked` (an integer) into `[REDACTED]`. These tests pin both
directions directly against the filter, so a future call site cannot regress it.
"""

from __future__ import annotations

import logging

import pytest
import structlog
from fastapi.testclient import TestClient

from app.logging import REDACTED, is_sensitive_field, redact_sensitive


@pytest.mark.parametrize(
    "field",
    [
        "password",
        "password_hash",
        "new_password",
        "jwt_secret",
        "client_secret",
        "token",
        "access_token",
        "refresh_token",
        "token_hash",
        "refresh_token_hash",
        "device_token",
        "some_token_value",
        "authorization",
        "api_key",
        "x-api-key",
        "x_api_key",
        "apikey",
        "credential",
        "credentials",
        "db_credential",
        "private_key",
        "private_key_pem",
        "public_key",
        "public_key_b64",
        "canonical_public_key",
        "spki_der",
        "key_material",
    ],
)
def test_credential_and_key_fields_are_sensitive(field: str) -> None:
    assert is_sensitive_field(field) is True


@pytest.mark.parametrize(
    "field",
    [
        "refresh_tokens_revoked",
        "tokens_issued",
        "revoked_tokens_total",
        "token_count",
        "token_ttl",
        "access_token_ttl_seconds",
        "token_expires_at",
        "device_id",
        "key_id",
        "key_algorithm",
        "user_id",
        "latency_ms",
        "status_count",
        "request_id",
        "event",
        "level",
    ],
)
def test_operational_fields_are_not_sensitive(field: str) -> None:
    assert is_sensitive_field(field) is False


def test_processor_redacts_values_and_keeps_metrics() -> None:
    event = {
        "password": "hunter2",
        "public_key": "MFkwEwYH",
        "refresh_tokens_revoked": 3,
        "tokens_issued": 5,
        "user_id": "3f1a",
        "nested": {"authorization": "Bearer abc", "count": 2, "public_key": "MFkw"},
        "items": [{"refresh_token": "opaque"}, {"status": "active"}],
    }

    out = redact_sensitive(None, "info", event)

    assert out["password"] == REDACTED
    assert out["public_key"] == REDACTED
    assert out["refresh_tokens_revoked"] == 3
    assert out["tokens_issued"] == 5
    assert out["user_id"] == "3f1a"

    nested = out["nested"]
    assert isinstance(nested, dict)
    assert nested["authorization"] == REDACTED
    assert nested["public_key"] == REDACTED
    assert nested["count"] == 2

    items = out["items"]
    assert isinstance(items, list)
    assert items[0]["refresh_token"] == REDACTED
    assert items[1]["status"] == "active"


def test_public_key_never_reaches_rendered_logs(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.INFO)
    key = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE" + "A" * 40

    structlog.get_logger("tests.redaction").info(
        "redaction.probe", public_key=key, refresh_tokens_revoked=7
    )

    assert key not in caplog.text
    assert "MFkwEwYH" not in caplog.text
    assert REDACTED in caplog.text
    # The operational value survives: the filter is precise, not blanket.
    assert "7" in caplog.text
