"""Authentication routes (SPEC §10 paths). No business rules live here."""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Request, Response

from app.dependencies import get_auth_service, get_current_user
from app.schemas.auth import (
    AcceptedResponse,
    AccountDeleteRequest,
    LoginRequest,
    LogoutRequest,
    PasswordResetConfirmRequest,
    PasswordResetRequest,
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


@router.post(
    "/password-reset/request",
    status_code=202,
    response_model=AcceptedResponse,
    summary="Email a one-time password reset code",
    description=(
        "Always answers 202 with the same body: the response must not disclose "
        "whether the address has an account. Only the newest code works."
    ),
)
async def request_password_reset(
    payload: PasswordResetRequest,
    request: Request,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> AcceptedResponse:
    await service.request_password_reset(email=payload.email, client_ip=_client_ip(request))
    return AcceptedResponse()


@router.post(
    "/password-reset/confirm",
    status_code=204,
    summary="Set a new password with the emailed code",
    description=(
        "204 on success, and every session of the account is revoked. Any wrong, "
        "used, expired, or locked code answers 400 `invalid_reset_code`."
    ),
)
async def confirm_password_reset(
    payload: PasswordResetConfirmRequest,
    request: Request,
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> Response:
    await service.confirm_password_reset(
        email=payload.email,
        code=payload.code,
        new_password=payload.new_password,
        client_ip=_client_ip(request),
    )
    return Response(status_code=204)


@router.post(
    "/account/delete",
    status_code=204,
    summary="Delete the signed-in account and everything it owns",
    description=(
        "Needs a bearer token and the current password. Devices, sessions, "
        "policies, events, and trusted contacts are deleted at once; accepted "
        "contacts receive one notice. A wrong password answers 403 "
        "`password_incorrect`, not 401, so clients do not treat it as a lost session."
    ),
)
async def delete_account(
    payload: AccountDeleteRequest,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[AuthService, Depends(get_auth_service)],
) -> Response:
    await service.delete_account(user_id=user_id, password=payload.password)
    return Response(status_code=204)
