"""Protection routes: policy retrieval, signed heartbeat, and status.

Contract status: no `/protection/*` path appears in the specification
(correction X5), so these paths are **PROPOSED**. Field names are the
specification's §4.1 names; value types remain **REQUIRES VALIDATION** (X6).

M6 adds exactly two routes:

- ``POST /protection/heartbeat`` — bearer auth **and** a valid ES256-DER
  signature (Q-44). The signature is verified before any heartbeat content is
  trusted.
- ``GET /protection/status`` — Q-33; read-only, ownership-checked, and truthful
  about staleness between sweeps.

Events and sync remain later milestones and are deliberately absent.

Honesty rule for everything in this module: a heartbeat reports a declared
state. It is not proof that the device filtered, blocked, or displayed anything,
and a missing heartbeat is never evidence of tampering.
"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Response

from app.dependencies import (
    get_current_user,
    get_event_service,
    get_heartbeat_service,
    get_policy_service,
)
from app.schemas.events import EventRequest, EventResponse
from app.schemas.heartbeat import (
    HeartbeatRequest,
    HeartbeatResponse,
    ProtectionStatusResponse,
)
from app.schemas.policy import PolicyResponse
from app.services.event_service import EventService
from app.services.heartbeat_service import HeartbeatService
from app.services.policy_service import PolicyService

router = APIRouter(prefix="/protection", tags=["protection"])

# Per-device personal configuration: never cached by an intermediary, and the
# cache key must include the credential that authorized the response.
_CACHE_CONTROL = "private, max-age=0, must-revalidate"


@router.get(
    "/policy",
    response_model=PolicyResponse,
    # `artifact` is omitted, not null, when no signed artifact is mapped.
    response_model_exclude_none=True,
    responses={304: {"description": "Policy unchanged for this validator"}},
    summary="Fetch the current policy for one owned device",
    description=(
        "PROPOSED path (X5): no /protection path appears in the specification. "
        "Returns the complete policy document plus policy_version; no deltas. "
        "The ETag is scoped to the device, so a validator from another device "
        "never produces a false 304. Authentication, account status, ownership, "
        "and revocation are checked before any conditional response, and the "
        "stored document is validated before either a 200 or a 304."
    ),
)
async def get_policy(
    response: Response,
    device_id: Annotated[UUID, Query(description="Device to fetch policy for")],
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[PolicyService, Depends(get_policy_service)],
    if_none_match: Annotated[str | None, Header(alias="If-None-Match")] = None,
) -> PolicyResponse | Response:
    view = await service.get_for_device(
        user_id=user_id, device_id=device_id, if_none_match=if_none_match
    )
    headers = {
        "ETag": view.etag,
        "Cache-Control": _CACHE_CONTROL,
        "Vary": "Authorization",
    }
    if view.document is None:
        return Response(status_code=view.status_code, headers=headers)
    response.headers.update(headers)
    return view.document


@router.post(
    "/heartbeat",
    response_model=HeartbeatResponse,
    responses={
        401: {"description": "Missing/invalid token, or invalid device signature"},
        403: {"description": "Account is not active"},
        404: {"description": "Unknown, foreign, or revoked device"},
        409: {
            "description": "Sequence conflict, replayed sequence, or timestamp outside the window"
        },
        422: {"description": "Malformed payload or non-canonical value"},
        429: {"description": "Per-device heartbeat limit exceeded"},
    },
    summary="Submit a signed device heartbeat",
    description=(
        "PROPOSED path (X5); field names are the recovered §4.1 payload and "
        "`key_id` is the approved M4 addition. Requires a bearer access token and "
        "a valid ES256-DER signature over the versioned canonical byte string "
        "(including `network_state`). The signature is verified before any "
        "content is trusted. An identical retry of the accepted payload is "
        "idempotent (`duplicate: true`); reusing a sequence with different bytes "
        "is refused. A heartbeat reports a declared state: it does not prove that "
        "any content was filtered."
    ),
)
async def post_heartbeat(
    payload: HeartbeatRequest,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[HeartbeatService, Depends(get_heartbeat_service)],
) -> HeartbeatResponse:
    return await service.accept(user_id=user_id, payload=payload)


@router.get(
    "/status",
    response_model=ProtectionStatusResponse,
    summary="Read one owned device's effective protection state",
    description=(
        "PROPOSED path (X5); Q-33. Read-only: it takes no row lock, performs no "
        "UPDATE, and never advances `last_sequence` or acknowledges a policy. "
        "The state is evaluated on read, so a device that has not reported within "
        "the warn window is reported as OFFLINE_OR_UNREACHABLE between sweeps. "
        "Account status gates access; it is never reported as the device's state."
    ),
)
async def get_status(
    device_id: Annotated[UUID, Query(description="Device to read status for")],
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[HeartbeatService, Depends(get_heartbeat_service)],
) -> ProtectionStatusResponse:
    return await service.status(user_id=user_id, device_id=device_id)


@router.post(
    "/events",
    response_model=EventResponse,
    responses={
        401: {"description": "Missing/invalid token, signature, or signing key"},
        403: {"description": "Account is not active"},
        404: {"description": "Unknown, foreign, or revoked device"},
        409: {"description": "Event conflict or timestamp outside the window"},
        422: {"description": "Malformed payload, enum, evidence, or timestamp"},
        429: {"description": "Per-device event limit exceeded"},
    },
    summary="Submit a signed protection event",
    description=(
        "PROPOSED path (X5). The event enum and evidence are closed; severity and "
        "notification eligibility are server-derived. Identity is SHA-256 of the "
        "versioned canonical event bytes. Same id and digest is an idempotent "
        "duplicate; same id and different digest is a conflict. An event never "
        "changes device protection state."
    ),
)
async def post_event(
    payload: EventRequest,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[EventService, Depends(get_event_service)],
) -> EventResponse:
    return await service.accept(user_id=user_id, payload=payload)
