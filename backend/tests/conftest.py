"""Shared test fixtures.

Tests never call live third-party services. Database-backed tests use a local
PostgreSQL database named by TEST_DATABASE_URL; rate-limit tests use a local
Redis database and skip when it is unreachable.
"""

from __future__ import annotations

import base64
import os
import uuid
from collections.abc import Iterator
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

import pytest
from alembic import command
from alembic.config import Config
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, text
from sqlalchemy.engine import Engine

from app.config import Settings
from app.main import create_app

TEST_DATABASE_URL = os.environ.get(
    "TEST_DATABASE_URL", "postgresql+psycopg://localhost:5432/guardrail_test"
)
# Separate Redis database so tests cannot disturb development rate-limit state.
TEST_REDIS_URL = os.environ.get("TEST_REDIS_URL", "redis://localhost:6379/15")

# Deliberately not a placeholder value from the docs: config rejects those.
_TEST_SECRET = "test-secret-4f9b2c7d1e8a6350b4c9d2e7f1a8b3c6"
_TEST_ENCRYPTION_KEY = base64.b64encode(bytes(range(32))).decode("ascii")
TEST_CONTACT_TOKEN_KEY = _TEST_ENCRYPTION_KEY

# Configuration is read from the real environment, so a developer's exported
# DATABASE_URL (or a CI secret) would otherwise leak into these tests.
_ENV_KEYS = (
    "DATABASE_URL",
    "JWT_SECRET",
    "CONTACT_TOKEN_ENCRYPTION_KEY",
    "CONTACT_TOKEN_ENCRYPTION_PREVIOUS_KEYS",
    "JWT_ALGORITHM",
    "JWT_ISSUER",
    "JWT_AUDIENCE",
    "REDIS_URL",
    "GUARDRAIL_ENV",
    "LOG_LEVEL",
    "LOG_FORMAT",
    "API_BASE_URL",
    "API_PATH_PREFIX",
    "ACCESS_TOKEN_TTL_SECONDS",
    "REFRESH_TOKEN_TTL_DAYS",
    "PASSWORD_HASH_SCHEME",
    "PASSWORD_MIN_LENGTH",
    "PASSWORD_MAX_LENGTH",
    "ARGON2_TIME_COST",
    "ARGON2_MEMORY_COST_KIB",
    "ARGON2_PARALLELISM",
    "DEVICE_SIGNATURE_ALGORITHM",
    "HEARTBEAT_CLOCK_SKEW_SECONDS",
    "HEARTBEAT_INTERVAL_SECONDS",
    "HEARTBEAT_WARN_AFTER_SECONDS",
    "HEARTBEAT_ALERT_AFTER_SECONDS",
    "INVITATION_TOKEN_TTL_HOURS",
    "ACCOUNTABILITY_ALERT_DEDUP_WINDOW_MINUTES",
    "EVENT_RETENTION_DAYS",
    "AUDIT_RETENTION_DAYS",
    "AUTH_RATE_LIMIT_WINDOW_SECONDS",
    "AUTH_LOGIN_LIMIT_PER_ACCOUNT",
    "AUTH_LOGIN_LIMIT_PER_IP",
    "AUTH_REGISTER_LIMIT_PER_IP",
    "AUTH_REFRESH_LIMIT_PER_IP",
    "PASSWORD_RESET_CODE_TTL_MINUTES",
    "PASSWORD_RESET_MAX_ATTEMPTS",
    "PASSWORD_RESET_REQUEST_LIMIT_PER_ACCOUNT",
    "PASSWORD_RESET_REQUEST_LIMIT_PER_IP",
    "PASSWORD_RESET_CONFIRM_LIMIT_PER_ACCOUNT",
    "PASSWORD_RESET_CONFIRM_LIMIT_PER_IP",
    "ACCOUNT_DELETE_LIMIT_PER_ACCOUNT",
    "RATE_LIMIT_ENABLED",
    "MAX_DEVICES_PER_ACCOUNT",
    "DEVICE_ENROLL_LIMIT_PER_ACCOUNT",
    "DEVICE_KEY_MAX_BYTES",
    "POLICY_READ_LIMIT_PER_ACCOUNT",
    "HEARTBEAT_RATE_LIMIT_PER_DEVICE",
    "HEARTBEAT_RATE_LIMIT_WINDOW_SECONDS",
    "POLICY_STALENESS_TOLERANCE_SECONDS",
    "STALENESS_SWEEP_BATCH_SIZE",
    "STALENESS_SWEEP_ENABLED",
)


@pytest.fixture(autouse=True)
def isolated_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    for key in _ENV_KEYS:
        monkeypatch.delenv(key, raising=False)


@pytest.fixture
def settings() -> Settings:
    return Settings(
        _env_file=None,
        database_url=TEST_DATABASE_URL,
        jwt_secret=_TEST_SECRET,
        contact_token_encryption_key=_TEST_ENCRYPTION_KEY,
        guardrail_env="test",
    )


@pytest.fixture(scope="session")
def test_db_url() -> str:
    """Skip database tests when PostgreSQL is unreachable, otherwise migrate it."""
    engine = create_engine(TEST_DATABASE_URL)
    try:
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
    except Exception as exc:  # noqa: BLE001 - surfaced as a skip reason, not swallowed
        pytest.skip(f"PostgreSQL not reachable at {TEST_DATABASE_URL}: {exc}")
    finally:
        engine.dispose()

    config = Config("alembic.ini")
    config.set_main_option("script_location", "migrations")
    config.set_main_option("sqlalchemy.url", TEST_DATABASE_URL)
    config.attributes["configure_logger"] = False
    command.upgrade(config, "head")
    return TEST_DATABASE_URL


@pytest.fixture
def db_engine(test_db_url: str) -> Iterator[Engine]:
    engine = create_engine(test_db_url)
    yield engine
    engine.dispose()


@pytest.fixture
def api_settings(test_db_url: str) -> Settings:
    return Settings(
        _env_file=None,
        database_url=test_db_url,
        jwt_secret=_TEST_SECRET,
        contact_token_encryption_key=_TEST_ENCRYPTION_KEY,
        guardrail_env="test",
        redis_url=TEST_REDIS_URL,
    )


@pytest.fixture
def client(api_settings: Settings) -> Iterator[TestClient]:
    with TestClient(create_app(api_settings)) as test_client:
        yield test_client


@pytest.fixture(scope="session")
def redis_test_db() -> object | None:
    """A real Redis, or None. Rate-limit assertions must not silently pass."""
    import redis

    client = redis.Redis.from_url(TEST_REDIS_URL, socket_connect_timeout=1)
    try:
        client.ping()
    except Exception:  # noqa: BLE001 - absence is handled by the caller
        client.close()
        return None
    return client


@pytest.fixture(autouse=True)
def clear_rate_limit_state(redis_test_db: object | None) -> None:
    """Rate-limit keys are global by design, so each test starts clean."""
    if redis_test_db is None:
        return
    client = redis_test_db
    db_index = client.connection_pool.connection_kwargs.get("db", 0)  # type: ignore[attr-defined]
    if db_index == 0:
        # Never flush a Redis database that is not explicitly the test one.
        return
    try:
        client.flushdb()  # type: ignore[attr-defined]
    except Exception:  # noqa: BLE001 - best effort; assertions will show the failure
        return


@pytest.fixture(scope="session")
def redis_available(redis_test_db: object | None) -> str:
    """Rate-limit tests need a real Redis; skip loudly rather than silently pass."""
    if redis_test_db is None:
        pytest.skip(f"Redis not reachable at {TEST_REDIS_URL}")
    return TEST_REDIS_URL


def unique_email() -> str:
    """Unique address per test: no test may depend on another test's leftovers."""
    return f"user-{uuid.uuid4().hex[:16]}@example.test"


# A valid, high-entropy password: length rules are enforced, so keep it long.
STRONG_PASSWORD = "correct-horse-battery-staple-42"


def access_token_headers(client: TestClient, email: str) -> dict[str, str]:
    """Register (idempotent) and log in, returning a bearer header."""
    client.post(
        "/api/v1/auth/register", json={"email": email, "password": STRONG_PASSWORD}
    )
    response = client.post(
        "/api/v1/auth/login", json={"email": email, "password": STRONG_PASSWORD}
    )
    assert response.status_code == 200, response.text
    return {"Authorization": f"Bearer {response.json()['access_token']}"}


def policy_document(**overrides: object) -> dict[str, object]:
    """A valid policy document; Q-28 keeps both domain lists empty."""
    document: dict[str, object] = {
        "adult_content": "block",
        "adult_ads": "block",
        "safe_search": True,
        "youtube_restricted_mode": True,
        "known_proxies": True,
        "custom_allowlist": [],
        "custom_blocklist": [],
        "fail_mode": "fail_closed_when_enforced",
    }
    document.update(overrides)
    return document


def publish_policy(
    settings: Settings, device_id: str, document: dict[str, object] | None = None
) -> object:
    """Publish through the internal service: M5 has no HTTP write route.

    Each call uses its own engine/session so a call can be interleaved with an
    API request (for example a concurrent revocation) without sharing state.
    """
    import asyncio
    import uuid

    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    from app.services.policy_service import PolicyService

    async def run() -> object:
        engine = create_async_engine(settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as session:
                service = PolicyService(session=session, settings=settings)
                return await service.publish(
                    device_id=uuid.UUID(device_id),
                    document=policy_document() if document is None else document,
                )
        finally:
            await engine.dispose()

    return asyncio.run(run())


@dataclass(frozen=True)
class DeviceKeypair:
    """A software P-256 key used to sign heartbeats in tests.

    This verifies the *backend contract*; it does not prove that Android
    Keystore or Apple Keychain produces these bytes (ADR-0004 remains REQUIRES
    VALIDATION).
    """

    public_key_b64: str
    private_key: Any


def new_device_key() -> DeviceKeypair:
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import ec

    key = ec.generate_private_key(ec.SECP256R1())
    der = key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    return DeviceKeypair(
        public_key_b64=base64.b64encode(der).decode("ascii"), private_key=key
    )


def canonical_timestamp(moment: datetime | None = None) -> str:
    """The exact wire form the schema accepts: UTC, seconds, trailing Z."""
    return (moment or datetime.now(UTC)).strftime("%Y-%m-%dT%H:%M:%SZ")


def heartbeat_body(
    *,
    device_id: str,
    key_id: str,
    key: DeviceKeypair,
    sequence: int = 1,
    timestamp: str | None = None,
    protection_state: str = "protected",
    vpn_state: str = "connected",
    network_state: str = "online",
    policy_version: int = 0,
) -> dict[str, object]:
    """Build a heartbeat and sign it with the production canonical layout.

    Signing with the production encoder is safe because
    ``tests/unit/test_device_signature.py`` pins the exact bytes against a fixed
    vector; a change to the layout breaks that test first.
    """
    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.asymmetric import ec

    from app.security.device_signature import SignedHeartbeat, canonical_signing_bytes

    moment = timestamp or canonical_timestamp()
    canonical = canonical_signing_bytes(
        SignedHeartbeat(
            device_id=uuid.UUID(device_id),
            key_id=uuid.UUID(key_id),
            sequence=sequence,
            timestamp=moment,
            protection_state=protection_state,
            vpn_state=vpn_state,
            network_state=network_state,
            policy_version=policy_version,
        )
    )
    signature = base64.b64encode(
        key.private_key.sign(canonical, ec.ECDSA(hashes.SHA256()))
    ).decode("ascii")
    return {
        "device_id": device_id,
        "key_id": key_id,
        "sequence": sequence,
        "timestamp": moment,
        "protection_state": protection_state,
        "vpn_state": vpn_state,
        "network_state": network_state,
        "policy_version": policy_version,
        "signature": signature,
    }


def enroll_test_device(
    client: TestClient,
    headers: dict[str, str],
    *,
    key: DeviceKeypair | None = None,
    device_name: str = "Pixel 8",
) -> tuple[dict[str, Any], DeviceKeypair]:
    """Enroll a device with a key whose private half the test keeps."""
    resolved = key or new_device_key()
    response = client.post(
        "/api/v1/devices/register",
        json={
            "device_name": device_name,
            "platform": "android",
            "os_version": "15",
            "app_version": "1.0.0",
            "enrollment_mode": "consumer",
            "algorithm": "ES256-DER",
            "public_key": resolved.public_key_b64,
        },
        headers=headers,
    )
    assert response.status_code == 201, response.text
    return response.json(), resolved


def signed_event(
    device: dict[str, Any],
    key: DeviceKeypair,
    *,
    client_event_id: str | None = None,
    event_type: str = "policy_tampered",
    timestamp: str | None = None,
    protection_state: str = "degraded",
    policy_version: int = 7,
    evidence: dict[str, object] | None = None,
) -> dict[str, object]:
    """A signed event using the production canonical layout."""
    import base64
    from uuid import UUID, uuid4

    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.asymmetric import ec

    from app.security.event_signature import (
        SignedEvent,
        canonical_event_bytes,
        metadata_digest,
    )

    resolved_evidence = (
        {"kind": "policy_hash_mismatch", "layer": "vpn"}
        if evidence is None
        else evidence
    )
    moment = timestamp or canonical_timestamp()
    event = SignedEvent(
        device_id=UUID(str(device["device_id"])),
        key_id=UUID(str(device["key_id"])),
        client_event_id=UUID(client_event_id) if client_event_id else uuid4(),
        event_type=event_type,
        timestamp=moment,
        protection_state=protection_state,
        policy_version=policy_version,
        metadata_digest=metadata_digest(resolved_evidence),
    )
    canonical = canonical_event_bytes(event)
    signature = base64.b64encode(
        key.private_key.sign(canonical, ec.ECDSA(hashes.SHA256()))
    ).decode("ascii")
    return {
        "device_id": str(event.device_id),
        "key_id": str(event.key_id),
        "client_event_id": str(event.client_event_id),
        "event_type": event.event_type,
        "timestamp": event.timestamp,
        "protection_state": event.protection_state,
        "policy_version": event.policy_version,
        "evidence": resolved_evidence,
        "signature": signature,
    }


def invitation_token_for_contact(settings: Settings, contact_id: str) -> str:
    """Read and decrypt the worker's invitation copy in a test."""
    from uuid import UUID

    from app.security.contact_tokens import decrypt_token, invitation_purpose

    engine = create_engine(settings.database_url)
    try:
        with engine.connect() as conn:
            ciphertext = conn.execute(
                text(
                    "SELECT token_ciphertext FROM notification_outbox "
                    "WHERE contact_id = :id AND kind = 'invitation' "
                    "ORDER BY created_at DESC LIMIT 1"
                ),
                {"id": contact_id},
            ).scalar_one_or_none()
    finally:
        engine.dispose()
    assert ciphertext is not None, "worker invitation ciphertext is missing"
    return decrypt_token(
        settings,
        ciphertext,
        purpose=invitation_purpose(UUID(contact_id)),
    )


def unsubscribe_token_for_contact(settings: Settings, contact_id: str) -> str:
    """Read and decrypt the accepted contact's random unsubscribe token."""
    from uuid import UUID

    from app.security.contact_tokens import decrypt_token, unsubscribe_purpose

    engine = create_engine(settings.database_url)
    try:
        with engine.connect() as conn:
            ciphertext = conn.execute(
                text(
                    "SELECT unsubscribe_token_ciphertext "
                    "FROM accountability_contacts WHERE id = :id"
                ),
                {"id": contact_id},
            ).scalar_one_or_none()
    finally:
        engine.dispose()
    assert ciphertext is not None, "unsubscribe ciphertext is missing"
    return decrypt_token(
        settings,
        ciphertext,
        purpose=unsubscribe_purpose(UUID(contact_id)),
    )


def invite_contact(
    client: TestClient,
    settings: Settings,
    headers: dict[str, str],
    *,
    email: str | None = None,
    name: str = "Trusted Person",
    consents: dict[str, bool] | None = None,
) -> tuple[str, str]:
    """Invite and accept a contact; returns (contact_id, raw token)."""

    response = client.post(
        "/api/v1/accountability/contacts",
        json={
            "contact_name": name,
            "contact_email": email or f"contact-{uuid.uuid4().hex[:10]}@example.test",
        },
        headers=headers,
    )
    assert response.status_code == 201, response.text
    body = response.json()
    contact_id = body["contact_id"]
    token = invitation_token_for_contact(settings, contact_id)
    accepted = client.post(
        f"/api/v1/accountability/contacts/{contact_id}/accept",
        json={"token": token, "consents": consents or {}},
    )
    assert accepted.status_code == 200, accepted.text
    return contact_id, token


def signed_heartbeat(
    device: dict[str, Any], key: DeviceKeypair, **overrides: object
) -> dict[str, object]:
    """A heartbeat for an enrolled device, with optional field overrides."""
    return heartbeat_body(
        device_id=str(device["device_id"]),
        key_id=str(device["key_id"]),
        key=key,
        **overrides,  # type: ignore[arg-type]
    )


def new_p256_spki_b64() -> str:
    """A fresh P-256 public key as base64(SPKI DER) - never a real device key."""
    import base64

    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import ec

    key = ec.generate_private_key(ec.SECP256R1())
    der = key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    return base64.b64encode(der).decode("ascii")


_BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"


def alternate_base64(encoded: str) -> str:
    """The same DER bytes as a *different* base64 string.

    Sets the unused trailing bits of the final quantum, which strict decoders
    accept. Used to prove that canonicalisation (not the submitted spelling) is
    what enforces public-key uniqueness. Returns the input if no unused bits
    exist, so a caller's assertion failure is visible rather than a fake pass.
    """
    import base64

    raw = base64.b64decode(encoded, validate=True)
    data_chars = len(encoded) - encoded.count("=")
    unused_bits = data_chars * 6 - len(raw) * 8
    if unused_bits <= 0:
        return encoded
    index = data_chars - 1
    value = _BASE64_ALPHABET.index(encoded[index]) | ((1 << unused_bits) - 1)
    variant = encoded[:index] + _BASE64_ALPHABET[value] + encoded[index + 1 :]
    assert variant != encoded
    assert base64.b64decode(variant, validate=True) == raw
    return variant


def _spki_b64(private_key: object) -> str:
    import base64

    from cryptography.hazmat.primitives import serialization

    der = private_key.public_key().public_bytes(  # type: ignore[attr-defined]
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )
    return base64.b64encode(der).decode("ascii")


def rsa_spki_b64() -> str:
    from cryptography.hazmat.primitives.asymmetric import rsa

    return _spki_b64(rsa.generate_private_key(public_exponent=65537, key_size=2048))


def p384_spki_b64() -> str:
    from cryptography.hazmat.primitives.asymmetric import ec

    return _spki_b64(ec.generate_private_key(ec.SECP384R1()))


def ed25519_spki_b64() -> str:
    from cryptography.hazmat.primitives.asymmetric import ed25519

    return _spki_b64(ed25519.Ed25519PrivateKey.generate())
