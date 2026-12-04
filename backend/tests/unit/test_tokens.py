"""Access-token claims and validation, refresh-token entropy and hashing."""

from __future__ import annotations

import base64
import hashlib
import uuid
from datetime import UTC, datetime, timedelta

import jwt
import pytest

from app.config import Settings
from app.security.tokens import (
    TokenError,
    decode_access_token,
    hash_refresh_token,
    issue_access_token,
    new_refresh_token,
)
from tests.conftest import TEST_CONTACT_TOKEN_KEY

SECRET = "unit-test-secret-9a1c4e7b2d5f80316b9e2a4c7d0f3582"


def make_settings(**overrides: object) -> Settings:
    return Settings(
        _env_file=None,
        database_url="postgresql+psycopg://localhost:5432/guardrail_test",
        jwt_secret=SECRET,
        contact_token_encryption_key=TEST_CONTACT_TOKEN_KEY,
        **overrides,
    )


@pytest.fixture(scope="module")
def settings() -> Settings:
    return make_settings()


def test_access_token_lifetime_is_fifteen_minutes(settings: Settings) -> None:
    user_id = uuid.uuid4()
    now = datetime.now(UTC)

    token = issue_access_token(user_id, settings, now=now)
    payload = jwt.decode(
        token,
        SECRET,
        algorithms=["HS256"],
        # Assert the issued lifetime, not whether wall-clock time has passed.
        options={"verify_exp": False},
        audience="guardrail-client",
    )

    assert payload["exp"] - payload["iat"] == 900
    assert payload["typ"] == "access"


def test_access_token_claims_are_minimal(settings: Settings) -> None:
    user_id = uuid.uuid4()
    token = issue_access_token(user_id, settings)
    claims = jwt.decode(
        token,
        SECRET,
        algorithms=["HS256"],
        audience=settings.jwt_audience,
        issuer=settings.jwt_issuer,
    )

    assert set(claims) == {"sub", "jti", "iat", "exp", "typ", "iss", "aud"}
    assert claims["sub"] == str(user_id)
    # No personal data in the token: it is readable by anyone holding it.
    assert "@" not in token
    assert "email" not in claims


def test_decode_returns_the_subject(settings: Settings) -> None:
    user_id = uuid.uuid4()
    decoded = decode_access_token(issue_access_token(user_id, settings), settings)

    assert decoded.user_id == user_id


def test_expired_token_is_rejected(settings: Settings) -> None:
    stale = issue_access_token(
        uuid.uuid4(), settings, now=datetime.now(UTC) - timedelta(hours=2)
    )

    with pytest.raises(TokenError) as excinfo:
        decode_access_token(stale, settings)

    assert excinfo.value.kind == "expired"


def test_token_signed_with_another_secret_is_rejected(settings: Settings) -> None:
    forged = jwt.encode(
        {
            "sub": str(uuid.uuid4()),
            "jti": "x",
            "iat": int(datetime.now(UTC).timestamp()),
            "exp": int((datetime.now(UTC) + timedelta(minutes=5)).timestamp()),
            "typ": "access",
            "iss": settings.jwt_issuer,
            "aud": settings.jwt_audience,
        },
        "some-other-secret-4f9b2c7d1e8a6350b4c9d2e7f1a8b3c6",
        algorithm="HS256",
    )

    with pytest.raises(TokenError) as excinfo:
        decode_access_token(forged, settings)

    assert excinfo.value.kind == "invalid_signature"


def test_unsigned_token_is_rejected(settings: Settings) -> None:
    # Algorithm confusion guard: `alg: none` must never be accepted.
    unsigned = jwt.encode(
        {
            "sub": str(uuid.uuid4()),
            "jti": "x",
            "iat": int(datetime.now(UTC).timestamp()),
            "exp": int((datetime.now(UTC) + timedelta(minutes=5)).timestamp()),
            "typ": "access",
            "iss": settings.jwt_issuer,
            "aud": settings.jwt_audience,
        },
        key="",
        algorithm="none",
    )

    with pytest.raises(TokenError):
        decode_access_token(unsigned, settings)


def test_refresh_token_type_is_rejected_as_access_token(settings: Settings) -> None:
    wrong_type = jwt.encode(
        {
            "sub": str(uuid.uuid4()),
            "jti": "x",
            "iat": int(datetime.now(UTC).timestamp()),
            "exp": int((datetime.now(UTC) + timedelta(minutes=5)).timestamp()),
            "typ": "refresh",
            "iss": settings.jwt_issuer,
            "aud": settings.jwt_audience,
        },
        SECRET,
        algorithm="HS256",
    )

    with pytest.raises(TokenError) as excinfo:
        decode_access_token(wrong_type, settings)

    assert excinfo.value.kind == "invalid_type"


def test_wrong_audience_is_rejected(settings: Settings) -> None:
    other = make_settings(jwt_audience="some-other-service")

    with pytest.raises(TokenError):
        decode_access_token(issue_access_token(uuid.uuid4(), other), settings)


def test_refresh_tokens_are_32_random_bytes() -> None:
    token = new_refresh_token()
    raw = base64.urlsafe_b64decode(token + "=" * (-len(token) % 4))

    assert len(raw) == 32
    assert new_refresh_token() != new_refresh_token()


def test_refresh_token_hash_is_sha256_hex() -> None:
    token = new_refresh_token()
    digest = hash_refresh_token(token)

    assert digest == hashlib.sha256(token.encode()).hexdigest()
    assert len(digest) == 64
    assert token not in digest
