"""Access-token issuing/validation and refresh-token generation.

Access tokens are short-lived HS256 JWTs carrying identity only. Refresh tokens
are opaque 32-byte secrets, stored as SHA-256: they are high-entropy, so a fast
hash is correct and keeps lookup cheap (Argon2 is for human passwords).
"""

from __future__ import annotations

import base64
import hashlib
import secrets
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Literal
from uuid import UUID

import jwt

from app.config import Settings

ACCESS_TOKEN_TYPE = "access"
REQUIRED_CLAIMS = ("exp", "iat", "sub", "jti", "typ", "iss", "aud")

TokenErrorKind = Literal[
    "expired", "invalid_signature", "invalid_type", "missing_claim", "invalid"
]


class TokenError(Exception):
    """A token failed validation. `kind` is for logs, not for clients."""

    def __init__(self, kind: TokenErrorKind) -> None:
        super().__init__(kind)
        self.kind = kind


@dataclass(frozen=True)
class AccessToken:
    user_id: UUID
    jti: str
    issued_at: datetime
    expires_at: datetime


def issue_access_token(
    user_id: UUID,
    settings: Settings,
    *,
    now: datetime | None = None,
    ttl_seconds: int | None = None,
) -> str:
    issued_at = now or datetime.now(UTC)
    ttl = settings.access_token_ttl_seconds if ttl_seconds is None else ttl_seconds
    payload = {
        "sub": str(user_id),
        "jti": str(uuid.uuid4()),
        "iat": int(issued_at.timestamp()),
        "exp": int((issued_at + timedelta(seconds=ttl)).timestamp()),
        "typ": ACCESS_TOKEN_TYPE,
        "iss": settings.jwt_issuer,
        "aud": settings.jwt_audience,
    }
    return jwt.encode(
        payload,
        settings.jwt_secret.get_secret_value(),
        algorithm=settings.jwt_algorithm,
    )


def decode_access_token(token: str, settings: Settings) -> AccessToken:
    """Validate signature, expiry, type, issuer, audience, and required claims."""
    try:
        claims = jwt.decode(
            token,
            settings.jwt_secret.get_secret_value(),
            # Pinning the algorithm list is what prevents `alg: none` and
            # algorithm-confusion attacks.
            algorithms=[settings.jwt_algorithm],
            audience=settings.jwt_audience,
            issuer=settings.jwt_issuer,
            options={"require": list(REQUIRED_CLAIMS)},
        )
    except jwt.ExpiredSignatureError as exc:
        raise TokenError("expired") from exc
    except jwt.InvalidSignatureError as exc:
        raise TokenError("invalid_signature") from exc
    except jwt.MissingRequiredClaimError as exc:
        raise TokenError("missing_claim") from exc
    except jwt.InvalidTokenError as exc:
        raise TokenError("invalid") from exc

    if claims.get("typ") != ACCESS_TOKEN_TYPE:
        raise TokenError("invalid_type")

    try:
        user_id = UUID(str(claims["sub"]))
    except (KeyError, TypeError, ValueError) as exc:
        raise TokenError("invalid") from exc

    return AccessToken(
        user_id=user_id,
        jti=str(claims["jti"]),
        issued_at=datetime.fromtimestamp(int(claims["iat"]), tz=UTC),
        expires_at=datetime.fromtimestamp(int(claims["exp"]), tz=UTC),
    )


def new_refresh_token() -> str:
    """32 cryptographically secure random bytes, URL-safe, unpadded."""
    return base64.urlsafe_b64encode(secrets.token_bytes(32)).rstrip(b"=").decode("ascii")


def hash_refresh_token(token: str) -> str:
    """SHA-256 hex digest: the only form of the token that is ever stored."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def refresh_token_expiry(settings: Settings, *, now: datetime | None = None) -> datetime:
    issued_at = now or datetime.now(UTC)
    return issued_at + timedelta(days=settings.refresh_token_ttl_days)
