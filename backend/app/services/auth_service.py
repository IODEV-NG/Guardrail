"""Authentication business rules.

Route handlers translate HTTP; this module owns the decisions. Three properties
are deliberate and tested:

1. Registration and login are indistinguishable for existing and non-existing
   addresses — same status, same body, same amount of Argon2 work.
2. Rotation is atomic, and reuse revokes the whole family.
3. Nothing here logs a password, a hash, or a token.
"""

from __future__ import annotations

import hashlib
import uuid
from dataclasses import dataclass

from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import (
    AUTHENTICATION_FAILED,
    GENERIC_LOGIN_MESSAGE,
    INVALID_PASSWORD,
    INVALID_TOKEN,
    RATE_LIMITED,
    TOKEN_REUSE_DETECTED,
    ApiError,
)
from app.logging import get_logger
from app.repositories.refresh_tokens import RefreshTokenRepository
from app.repositories.users import UserRepository
from app.security.passwords import PasswordHasher
from app.security.rate_limit import RateLimiter
from app.security.tokens import (
    hash_refresh_token,
    issue_access_token,
    new_refresh_token,
    refresh_token_expiry,
)

logger = get_logger(__name__)

REUSE_MESSAGE = "This session is no longer valid. Sign in again."
INVALID_TOKEN_MESSAGE = "Invalid or expired token."


@dataclass(frozen=True)
class TokenPair:
    access_token: str
    refresh_token: str
    expires_in: int


def _account_key(email: str) -> str:
    """Rate-limit key: a hash, so the rate-limit store never holds an address."""
    return hashlib.sha256(email.encode("utf-8")).hexdigest()


class AuthService:
    def __init__(
        self,
        *,
        session: AsyncSession,
        settings: Settings,
        rate_limiter: RateLimiter | None = None,
    ) -> None:
        self._session = session
        self._settings = settings
        self._users = UserRepository(session)
        self._tokens = RefreshTokenRepository(session)
        self._hasher = PasswordHasher(settings)
        self._limiter = rate_limiter

    # --- Registration ----------------------------------------------------

    async def register(self, *, email: str, password: str, client_ip: str) -> None:
        await self._enforce(f"register:ip:{client_ip}", self._settings.auth_register_limit_per_ip)
        self._require_acceptable_password(password)

        # Hash before touching the database: a duplicate address must cost the
        # same as a new one, otherwise response timing reveals registration.
        password_hash = self._hasher.hash(password)
        user = await self._users.create(email=email, password_hash=password_hash)
        await self._session.commit()

        if user is None:
            # Deliberately indistinguishable from success; the client proceeds
            # to log in, which is where credentials are actually proven.
            logger.info("auth.registration_duplicate")
        else:
            logger.info("auth.registration_succeeded", user_id=str(user.id))

    # --- Login -----------------------------------------------------------

    async def login(self, *, email: str, password: str, client_ip: str) -> TokenPair:
        await self._enforce(f"login:ip:{client_ip}", self._settings.auth_login_limit_per_ip)
        await self._enforce(
            f"login:account:{_account_key(email)}",
            self._settings.auth_login_limit_per_account,
        )

        user = await self._users.get_by_email(email)
        if user is None:
            # Spend comparable work so a missing account cannot be timed.
            self._hasher.verify_dummy(password)
            raise self._login_failure()

        if not self._hasher.verify(user.password_hash, password):
            raise self._login_failure()

        if user.account_status != "active":
            raise self._login_failure()

        if self._hasher.needs_rehash(user.password_hash):
            await self._users.update_password_hash(user, self._hasher.hash(password))

        pair = await self._issue_pair(user.id)
        await self._session.commit()
        logger.info("auth.login_succeeded", user_id=str(user.id))
        return pair

    # --- Refresh ---------------------------------------------------------

    async def refresh(self, *, refresh_token: str, client_ip: str) -> TokenPair:
        await self._enforce(f"refresh:ip:{client_ip}", self._settings.auth_refresh_limit_per_ip)
        token_hash = hash_refresh_token(refresh_token)

        consumed = await self._tokens.consume(token_hash)
        if consumed is None:
            existing = await self._tokens.get_by_hash(token_hash)
            if existing is not None and (existing.rotated_at or existing.revoked_at):
                await self._tokens.revoke_family(existing.family_id, reuse_detected=True)
                await self._session.commit()
                logger.warning(
                    "auth.refresh_reuse_detected", family_id=str(existing.family_id)
                )
                raise ApiError(
                    status_code=401,
                    code=TOKEN_REUSE_DETECTED,
                    message=REUSE_MESSAGE,
                )
            raise ApiError(status_code=401, code=INVALID_TOKEN, message=INVALID_TOKEN_MESSAGE)

        # A disabled or deleted account must not keep minting sessions (SEC-M4-07,
        # review M1). The family is revoked, so every outstanding token for this
        # session stops working, and the answer matches a revoked token so the
        # contract stays one 401 shape.
        user = await self._users.get_by_id(consumed.user_id)
        if user is None or user.account_status != "active":
            await self._tokens.revoke_family(consumed.family_id, reuse_detected=False)
            await self._session.commit()
            logger.info("auth.refresh_refused", reason="account_inactive")
            raise ApiError(status_code=401, code=INVALID_TOKEN, message=INVALID_TOKEN_MESSAGE)

        pair = await self._issue_pair(
            consumed.user_id, family_id=consumed.family_id, device_id=consumed.device_id
        )
        await self._session.commit()
        return pair

    # --- Logout ----------------------------------------------------------

    async def logout(self, *, refresh_token: str) -> None:
        """Revoke the presented token's family. Idempotent by design.

        No access token is required: holding the refresh token is already enough
        to mint access tokens, so demanding a live one only blocks logout after
        it has expired.
        """
        existing = await self._tokens.get_by_hash(hash_refresh_token(refresh_token))
        if existing is None:
            return

        revoked = await self._tokens.revoke_family(existing.family_id, reuse_detected=False)
        await self._session.commit()
        logger.info("auth.logout", user_id=str(existing.user_id), revoked=revoked)

    # --- Internals -------------------------------------------------------

    async def _issue_pair(
        self,
        user_id: uuid.UUID,
        *,
        family_id: uuid.UUID | None = None,
        device_id: uuid.UUID | None = None,
    ) -> TokenPair:
        raw_refresh = new_refresh_token()
        await self._tokens.create(
            user_id=user_id,
            token_hash=hash_refresh_token(raw_refresh),
            family_id=family_id or uuid.uuid4(),
            expires_at=refresh_token_expiry(self._settings),
            device_id=device_id,
        )
        return TokenPair(
            access_token=issue_access_token(user_id, self._settings),
            refresh_token=raw_refresh,
            expires_in=self._settings.access_token_ttl_seconds,
        )

    def _require_acceptable_password(self, password: str) -> None:
        minimum = self._settings.password_min_length
        if len(password) < minimum:
            raise ApiError(
                status_code=422,
                code=INVALID_PASSWORD,
                message=f"Password must be at least {minimum} characters.",
            )

    def _login_failure(self) -> ApiError:
        return ApiError(
            status_code=401,
            code=AUTHENTICATION_FAILED,
            message=GENERIC_LOGIN_MESSAGE,
            headers={"WWW-Authenticate": "Bearer"},
        )

    async def _enforce(self, key: str, limit: int) -> None:
        if self._limiter is None:
            return
        try:
            allowed = await self._limiter.hit(
                key, limit=limit, window_seconds=self._settings.auth_rate_limit_window_seconds
            )
        except Exception as exc:  # noqa: BLE001 - documented fail-open policy
            # Loud, not silent: a rate-limit outage is a security-relevant event.
            logger.warning("rate_limit_unavailable", reason=type(exc).__name__)
            return

        if not allowed:
            raise ApiError(
                status_code=429,
                code=RATE_LIMITED,
                message="Too many requests. Try again later.",
                headers={"Retry-After": str(self._settings.auth_rate_limit_window_seconds)},
            )
