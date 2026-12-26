"""Application configuration.

Secrets have no defaults: the process fails closed at startup rather than
running with a placeholder credential. `JWT_SECRET` signs access tokens;
contact token material uses a separate AES-256-GCM key so the two security
boundaries do not share a secret.
"""

from __future__ import annotations

import base64
import re
from typing import Literal

from pydantic import Field, SecretStr, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

# Values that appear in documentation or templates and must never be accepted as
# real configuration.
_PLACEHOLDER_SECRETS = {
    "replace-me",
    "change-me",
    "changeme",
    "secret",
    "test",
    "replace-with-64-hex-characters",
    "your-secret-here",
}


class Settings(BaseSettings):
    """Runtime configuration, read from the environment and an optional `.env`."""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=False,
    )

    # --- Application -------------------------------------------------------
    guardrail_env: Literal["development", "test", "production"] = "development"
    log_level: str = "INFO"
    log_format: Literal["json", "console"] = "json"
    api_base_url: str = "http://localhost:8000"
    api_path_prefix: str = "/api/v1"

    # --- Database / queue --------------------------------------------------
    database_url: str
    redis_url: str = "redis://localhost:6379/0"

    # --- Authentication ----------------------------------------------------
    jwt_secret: SecretStr = Field(min_length=32)
    jwt_algorithm: Literal["HS256"] = "HS256"
    # Validated on every access token: a token minted for another service or
    # environment must not authenticate against this one.
    jwt_issuer: str = "guardrail-api"
    jwt_audience: str = "guardrail-client"
    access_token_ttl_seconds: int = Field(default=900, ge=60, le=3600)
    refresh_token_ttl_days: int = Field(default=30, ge=1, le=365)

    # --- Authentication rate limiting --------------------------------------
    # Values are per window, per key. Keying is by hashed account and by peer IP.
    rate_limit_enabled: bool = True
    auth_rate_limit_window_seconds: int = Field(default=300, ge=10, le=3600)
    auth_login_limit_per_account: int = Field(default=5, ge=1, le=1000)
    auth_login_limit_per_ip: int = Field(default=10, ge=1, le=1000)
    auth_register_limit_per_ip: int = Field(default=5, ge=1, le=1000)
    auth_refresh_limit_per_ip: int = Field(default=30, ge=1, le=1000)

    # --- Password reset (ADR-0017) -----------------------------------------
    # Codes are eight digits, so guessing is bounded online: per code by the
    # attempt cap, per account and per IP by the confirm limits below.
    password_reset_code_ttl_minutes: int = Field(default=30, ge=5, le=240)
    password_reset_max_attempts: int = Field(default=5, ge=1, le=20)
    password_reset_request_limit_per_account: int = Field(default=3, ge=1, le=100)
    password_reset_request_limit_per_ip: int = Field(default=10, ge=1, le=1000)
    password_reset_confirm_limit_per_account: int = Field(default=10, ge=1, le=1000)
    password_reset_confirm_limit_per_ip: int = Field(default=20, ge=1, le=1000)

    # --- Account deletion (ADR-0018) ---------------------------------------
    account_delete_limit_per_account: int = Field(default=5, ge=1, le=100)

    # --- Devices (M4) ------------------------------------------------------
    # The specification defines no device limit; this is an abuse control.
    max_devices_per_account: int = Field(default=10, ge=1, le=100)
    device_enroll_limit_per_account: int = Field(default=10, ge=1, le=1000)
    device_key_max_bytes: int = Field(default=2048, ge=256, le=8192)

    # --- Policy (M5) -------------------------------------------------------
    # Q-32: reads are per account, in the shared auth window. A polling loop is
    # cheap but not free, and this keeps one account from saturating the pool.
    policy_read_limit_per_account: int = Field(default=60, ge=1, le=10000)
    # M5.4 (PO-04): version-to-container catalog for signed DNS policy
    # artifacts. Unset means no `artifact` descriptor is ever served. The host
    # allowlist is checked when the catalog loads, so a bad URL stops startup
    # instead of reaching a device.
    policy_artifact_catalog_path: str | None = None
    policy_artifact_allowed_hosts: list[str] = Field(default_factory=list)

    # --- Heartbeat authentication (M6) ------------------------------------
    # Q-42: per-device quota, applied only after bearer auth, account status,
    # ownership, and revocation. A coarse pre-authentication IP limiter is a
    # separate control and is deliberately not implemented (Q-50).
    heartbeat_rate_limit_per_device: int = Field(default=20, ge=1, le=1000)
    heartbeat_rate_limit_window_seconds: int = Field(default=60, ge=10, le=3600)
    # Q-37: provisional 24-hour tolerance before policy drift is DEGRADED.
    policy_staleness_tolerance_seconds: int = Field(
        default=86400, ge=300, le=2592000
    )

    # --- Staleness sweep (M6) ---------------------------------------------
    # Q-41: bounded batch, no index migration without query-plan evidence.
    staleness_sweep_batch_size: int = Field(default=500, ge=1, le=5000)
    staleness_sweep_enabled: bool = True

    # --- Password hashing --------------------------------------------------
    password_hash_scheme: Literal["argon2id"] = "argon2id"
    # Length policy lives here (single source of truth) and is enforced by the
    # auth service, not by request schemas.
    password_min_length: int = Field(default=12, ge=8, le=128)
    password_max_length: int = Field(default=128, ge=32, le=1024)
    argon2_time_cost: int = Field(default=3, ge=1, le=10)
    argon2_memory_cost_kib: int = Field(default=65536, ge=8192)
    argon2_parallelism: int = Field(default=4, ge=1, le=16)

    # --- Device trust (algorithm provisional; see ADR-0004) ----------------
    device_signature_algorithm: Literal["ES256-DER"] = "ES256-DER"
    heartbeat_clock_skew_seconds: int = Field(default=120, ge=5, le=600)

    # --- Heartbeat / staleness --------------------------------------------
    heartbeat_interval_seconds: int = Field(default=300, ge=30)
    heartbeat_warn_after_seconds: int = Field(default=600, ge=60)
    heartbeat_alert_after_seconds: int = Field(default=900, ge=60)

    # --- Accountability / notifications -----------------------------------
    invitation_token_ttl_hours: int = Field(default=72, ge=1, le=720)
    accountability_alert_dedup_window_minutes: int = Field(default=60, ge=1)
    max_contacts_per_account: int = Field(default=5, ge=1, le=100)
    invitation_rate_limit_per_hour: int = Field(default=10, ge=1, le=1000)
    notification_account_daily_limit: int = Field(default=20, ge=1, le=10000)
    notification_device_daily_limit: int = Field(default=10, ge=1, le=10000)
    notification_contact_daily_limit: int = Field(default=4, ge=1, le=10000)

    # --- Notification delivery (M7) ---------------------------------------
    notification_batch_size: int = Field(default=50, ge=1, le=500)
    notification_concurrency: int = Field(default=5, ge=1, le=50)
    notification_lease_seconds: int = Field(default=60, ge=10, le=3600)
    notification_handoff_timeout_seconds: int = Field(default=600, ge=30, le=86400)
    notification_max_attempts: int = Field(default=5, ge=1, le=20)
    notification_breaker_failures: int = Field(default=10, ge=1, le=100)
    notification_breaker_open_seconds: int = Field(default=300, ge=10, le=3600)
    contact_unsubscribe_token_ttl_days: int = Field(default=90, ge=1, le=365)
    # 32 raw bytes, base64 or base64url. Required and deliberately separate
    # from JWT_SECRET. `contact_token_encryption_previous_keys` is a
    # comma-separated list accepted for decryption during a rotation window;
    # new ciphertext is always written with the current key.
    contact_token_encryption_key: SecretStr
    contact_token_encryption_previous_keys: SecretStr | None = None

    # Operator-configured SMTP. Empty host means "not configured"; the adapter
    # reports a configuration error rather than inventing a provider.
    smtp_host: str | None = None
    smtp_port: int = Field(default=587, ge=1, le=65535)
    smtp_username: str | None = None
    smtp_password: SecretStr | None = None
    smtp_from_address: str = "no-reply@example.invalid"
    smtp_starttls: bool = True
    smtp_ssl: bool = False
    smtp_connect_timeout_seconds: int = Field(default=5, ge=1, le=60)
    smtp_timeout_seconds: int = Field(default=10, ge=1, le=120)

    # --- Retention ---------------------------------------------------------
    # Unresolved (Q-6). `None` means "not configured", not "keep forever":
    # no retention job may run until these are decided.
    event_retention_days: int | None = Field(default=None, ge=1)
    audit_retention_days: int | None = Field(default=None, ge=1)

    @field_validator("contact_token_encryption_key")
    @classmethod
    def _validate_token_encryption_key(cls, value: SecretStr, info: object) -> SecretStr:
        _decode_contact_key(value.get_secret_value())
        jwt = getattr(info, "data", {}).get("jwt_secret")
        if jwt is not None and jwt.get_secret_value() == value.get_secret_value():
            raise ValueError("CONTACT_TOKEN_ENCRYPTION_KEY must differ from JWT_SECRET")
        return value

    @field_validator("contact_token_encryption_previous_keys")
    @classmethod
    def _validate_previous_token_keys(cls, value: SecretStr | None) -> SecretStr | None:
        if value is None:
            return value
        parts = [part.strip() for part in value.get_secret_value().split(",") if part.strip()]
        if not parts:
            raise ValueError("CONTACT_TOKEN_ENCRYPTION_PREVIOUS_KEYS is empty")
        for part in parts:
            _decode_contact_key(part)
        return value

    @field_validator("jwt_secret")
    @classmethod
    def _reject_placeholder_secret(cls, value: SecretStr) -> SecretStr:
        raw = value.get_secret_value().strip()
        normalised = raw.lower()
        if normalised in _PLACEHOLDER_SECRETS:
            raise ValueError("JWT_SECRET is a documented placeholder, not a real secret")

        # Separator-insensitive checks: "change-me-change-me" and
        # "changemechangeme" are the same non-secret, and both must be refused.
        compact = re.sub(r"[^a-z0-9]", "", normalised)
        repeated = compact not in _PLACEHOLDER_SECRETS and (
            len(compact) >= 8 and len(set(compact)) <= 8
        )
        if repeated or len(set(compact)) < 10:
            raise ValueError("JWT_SECRET is a placeholder or has too little entropy")
        return value

    @field_validator("password_max_length")
    @classmethod
    def _max_above_min(cls, value: int, info: object) -> int:
        minimum = getattr(info, "data", {}).get("password_min_length")
        if minimum is not None and value < minimum:
            raise ValueError("PASSWORD_MAX_LENGTH must be >= PASSWORD_MIN_LENGTH")
        return value

    @field_validator("heartbeat_alert_after_seconds")
    @classmethod
    def _alert_after_warn(cls, value: int, info: object) -> int:
        # Ordering is a correctness property: an alert threshold below the warn
        # threshold would alert before the state is even considered stale.
        warn = getattr(info, "data", {}).get("heartbeat_warn_after_seconds")
        if warn is not None and value < warn:
            raise ValueError("HEARTBEAT_ALERT_AFTER_SECONDS must be >= warn threshold")
        return value


def _decode_contact_key(value: str) -> bytes:
    raw = value.strip()
    padded = raw + "=" * ((4 - len(raw) % 4) % 4)
    try:
        decoded = base64.urlsafe_b64decode(padded)
    except Exception:  # noqa: BLE001 - try standard base64 before failing closed
        try:
            decoded = base64.b64decode(padded, validate=True)
        except Exception as exc:  # noqa: BLE001 - configuration boundary
            raise ValueError("CONTACT_TOKEN_ENCRYPTION_KEY must be base64") from exc
    if len(decoded) != 32:
        raise ValueError("CONTACT_TOKEN_ENCRYPTION_KEY must decode to 32 bytes")
    return decoded


def get_settings() -> Settings:
    """Load settings, raising `ValidationError` when configuration is unusable."""
    return Settings()  # type: ignore[call-arg]
