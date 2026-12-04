"""Configuration must fail closed.

Security-sensitive: a process that starts with a missing or placeholder secret is
worse than one that refuses to start.
"""

from __future__ import annotations

import base64
from typing import Any

import pytest
from pydantic import ValidationError

from app.config import Settings

DB_URL = "postgresql+psycopg://localhost:5432/guardrail_test"
VALID_SECRET = "unit-test-secret-9a1c4e7b2d5f80316b9e2a4c7d0f3582"
VALID_ENCRYPTION_KEY = base64.b64encode(bytes(range(32))).decode("ascii")


def make_settings(**overrides: Any) -> Settings:
    """Build settings from explicit values only, ignoring `.env` and the environment."""
    overrides.setdefault("contact_token_encryption_key", VALID_ENCRYPTION_KEY)
    return Settings(_env_file=None, **overrides)


def test_missing_jwt_secret_is_rejected() -> None:
    with pytest.raises(ValidationError):
        make_settings(database_url=DB_URL)


def test_missing_database_url_is_rejected() -> None:
    with pytest.raises(ValidationError):
        make_settings(jwt_secret=VALID_SECRET)


def test_missing_contact_token_encryption_key_is_rejected() -> None:
    with pytest.raises(ValidationError):
        Settings(
            _env_file=None,
            database_url=DB_URL,
            jwt_secret=VALID_SECRET,
        )


@pytest.mark.parametrize(
    "placeholder",
    [
        "replace-with-64-hex-characters",
        "change-me-change-me-change-me-change-me",
        "secret",
        "changemechangemechangemechangeme",
    ],
)
def test_documented_placeholder_secret_is_rejected(placeholder: str) -> None:
    with pytest.raises(ValidationError):
        make_settings(database_url=DB_URL, jwt_secret=placeholder)


def test_short_secret_is_rejected() -> None:
    with pytest.raises(ValidationError):
        make_settings(database_url=DB_URL, jwt_secret="abc")


def test_low_entropy_secret_is_rejected() -> None:
    with pytest.raises(ValidationError):
        make_settings(database_url=DB_URL, jwt_secret="a" * 64)


def test_valid_configuration_applies_safe_defaults() -> None:
    settings = make_settings(database_url=DB_URL, jwt_secret=VALID_SECRET)

    assert settings.api_path_prefix == "/api/v1"
    assert settings.access_token_ttl_seconds == 900
    assert settings.device_signature_algorithm == "ES256-DER"
    assert settings.heartbeat_interval_seconds < settings.heartbeat_warn_after_seconds
    assert settings.heartbeat_warn_after_seconds < settings.heartbeat_alert_after_seconds


def test_alert_threshold_below_warn_threshold_is_rejected() -> None:
    # Ordering is correctness: alerting before "stale" would be incoherent.
    with pytest.raises(ValidationError):
        make_settings(
            database_url=DB_URL,
            jwt_secret=VALID_SECRET,
            heartbeat_warn_after_seconds=900,
            heartbeat_alert_after_seconds=300,
        )


def test_m6_defaults_are_the_approved_values() -> None:
    settings = make_settings(database_url=DB_URL, jwt_secret=VALID_SECRET)

    assert settings.heartbeat_rate_limit_per_device == 20
    assert settings.heartbeat_rate_limit_window_seconds == 60
    assert settings.policy_staleness_tolerance_seconds == 86400
    assert settings.staleness_sweep_batch_size == 500
    assert settings.staleness_sweep_enabled is True


@pytest.mark.parametrize(
    "field,value",
    [
        ("heartbeat_rate_limit_per_device", 0),
        ("heartbeat_rate_limit_per_device", 1001),
        ("heartbeat_rate_limit_window_seconds", 9),
        ("heartbeat_rate_limit_window_seconds", 3601),
        ("policy_staleness_tolerance_seconds", 299),
        ("policy_staleness_tolerance_seconds", 2592001),
        ("staleness_sweep_batch_size", 0),
        ("staleness_sweep_batch_size", 5001),
    ],
)
def test_m6_settings_bounds_are_enforced(field: str, value: int) -> None:
    with pytest.raises(ValidationError):
        make_settings(database_url=DB_URL, jwt_secret=VALID_SECRET, **{field: value})


def test_retention_defaults_to_unset_not_infinite() -> None:
    # Q-6 is unresolved; a None must not be silently treated as "keep forever".
    settings = make_settings(database_url=DB_URL, jwt_secret=VALID_SECRET)
    assert settings.event_retention_days is None
    assert settings.audit_retention_days is None
