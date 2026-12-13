"""FastAPI dependencies: database session, bearer authentication, services."""

from __future__ import annotations

from collections.abc import AsyncIterator
from typing import Annotated
from uuid import UUID

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.errors import ApiError
from app.security.tokens import AccessToken, TokenError, decode_access_token
from app.services.auth_service import AuthService
from app.services.contact_service import ContactService
from app.services.device_service import DeviceService
from app.services.event_service import EventService
from app.services.heartbeat_service import HeartbeatService
from app.services.policy_service import PolicyService

# `auto_error=False` so a missing header produces our error envelope, not
# FastAPI's default body.
_bearer_scheme = HTTPBearer(auto_error=False, scheme_name="bearer")


def _unauthorised() -> ApiError:
    return ApiError(
        status_code=401,
        code="invalid_token",
        message="Authentication required.",
        headers={"WWW-Authenticate": "Bearer"},
    )


async def get_app_settings(request: Request) -> Settings:
    return request.app.state.settings


async def get_session(request: Request) -> AsyncIterator[AsyncSession]:
    """Request-scoped session. Services commit; this guarantees rollback."""
    async with request.app.state.session_factory() as session:
        try:
            yield session
        except Exception:
            await session.rollback()
            raise


async def require_access_token(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer_scheme)],
    settings: Annotated[Settings, Depends(get_app_settings)],
) -> AccessToken:
    if credentials is None or not credentials.credentials:
        raise _unauthorised()
    try:
        return decode_access_token(credentials.credentials, settings)
    except TokenError as exc:
        # `exc.kind` stays in logs; clients get a stable, uninformative code.
        raise _unauthorised() from exc


async def get_current_user(
    token: Annotated[AccessToken, Depends(require_access_token)],
) -> UUID:
    """The authenticated user id, always from the token's `sub` — never the body."""
    return token.user_id


async def get_auth_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> AuthService:
    return AuthService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
    )


async def get_device_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> DeviceService:
    return DeviceService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
    )


async def get_heartbeat_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> HeartbeatService:
    return HeartbeatService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
    )


async def get_policy_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> PolicyService:
    return PolicyService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
        artifact_catalog=getattr(request.app.state, "artifact_catalog", None),
    )


async def get_event_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> EventService:
    return EventService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
    )


async def get_contact_service(
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> ContactService:
    return ContactService(
        session=session,
        settings=request.app.state.settings,
        rate_limiter=request.app.state.rate_limiter,
    )
