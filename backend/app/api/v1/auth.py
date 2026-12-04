"""Authentication routes (SPEC §10 paths). No business rules live here."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends, Request, Response

from app.dependencies import get_auth_service
from app.schemas.auth import (
    AcceptedResponse,
    LoginRequest,
    LogoutRequest,
    RefreshRequest,
    RegisterRequest,
    TokenPairResponse,
)
from app.services.auth_service import AuthService

router = APIRouter(prefix="/auth", tags=["auth"])


def _client_ip(request: Request) -> str:
    """Peer address for per-IP limits.

    Deliberately not `X-Forwarded-For`: that header is client-controlled until a
    trusted proxy is configured, and trusting it now would make the limit
    bypassable. Revisit when the reverse proxy is defined (M13).
    """
    return request.client.host if request.client else "unknown"


@router.post(
    "/register",
    status_code=202,
    response_model=AcceptedResponse,
    summary="Create an account",
    description=(
        "Always answers 202 with the same body, whether or not the address was "
        "already registered: the response must not disclose account existence."
    ),
)
async def register(
    payload: RegisterRequest,
    request: Request,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> AcceptedResponse:
    await service.register(
        email=payload.email, password=payload.password, client_ip=_client_ip(request)
    )
    return AcceptedResponse()


@router.post(
    "/login",
    response_model=TokenPairResponse,
    summary="Exchange credentials for tokens",
)
async def login(
    payload: LoginRequest,
    request: Request,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> TokenPairResponse:
    pair = await service.login(
        email=payload.email, password=payload.password, client_ip=_client_ip(request)
    )
    return TokenPairResponse(
        access_token=pair.access_token,
        expires_in=pair.expires_in,
        refresh_token=pair.refresh_token,
    )


@router.post(
    "/refresh",
    response_model=TokenPairResponse,
    summary="Rotate a refresh token and issue a new access token",
)
async def refresh(
    payload: RefreshRequest,
    request: Request,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> TokenPairResponse:
    pair = await service.refresh(
        refresh_token=payload.refresh_token, client_ip=_client_ip(request)
    )
    return TokenPairResponse(
        access_token=pair.access_token,
        expires_in=pair.expires_in,
        refresh_token=pair.refresh_token,
    )


@router.post(
    "/logout",
    status_code=204,
    summary="Revoke the presented session",
    description="Always 204; an unknown token is not an error and reveals nothing.",
)
async def logout(
    payload: LogoutRequest,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> Response:
    await service.logout(refresh_token=payload.refresh_token)
    return Response(status_code=204)
