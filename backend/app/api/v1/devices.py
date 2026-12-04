"""Device routes.

Contract status:
- `POST /devices/register` - path and method recovered from the specification.
- `GET /devices`, `GET /devices/{device_id}`, `DELETE /devices/{device_id}` -
  PROPOSED engineering decisions; the §10.2 method-to-path pairing is
  unrecovered. See `docs/api-contracts.md` and `docs/m4-plan.md`.

No response model here carries public-key material.
"""

from __future__ import annotations

from typing import Annotated, Literal
from uuid import UUID

from fastapi import APIRouter, Depends, Response

from app.dependencies import get_current_user, get_device_service
from app.models.devices import Device, DeviceKey
from app.schemas.devices import (
    DeviceDetail,
    DeviceListResponse,
    DeviceRegisterRequest,
    DeviceSummary,
    EnrollmentResponse,
)
from app.services.device_service import DeviceService

router = APIRouter(prefix="/devices", tags=["devices"])


def _status(device: Device) -> Literal["active", "revoked"]:
    return "revoked" if device.revoked_at is not None else "active"


def _summary(device: Device) -> DeviceSummary:
    return DeviceSummary(
        device_id=device.id,
        device_name=device.device_name,
        platform=device.platform,
        os_version=device.os_version,
        app_version=device.app_version,
        enrollment_mode=device.enrollment_mode,
        status=_status(device),
        protection_state=device.protection_state,
        last_heartbeat_at=device.last_heartbeat_at,
        enrolled_at=device.created_at,
        revoked_at=device.revoked_at,
    )


def _detail(device: Device, key: DeviceKey | None) -> DeviceDetail:
    return DeviceDetail(
        **_summary(device).model_dump(),
        key_id=key.key_id if key else None,
        algorithm=key.algorithm if key else None,
        policy_version=device.policy_version,
    )


@router.post(
    "/register",
    status_code=201,
    response_model=EnrollmentResponse,
    responses={200: {"model": EnrollmentResponse, "description": "Idempotent retry"}},
    summary="Register this device and its public key",
    description=(
        "Requires a bearer access token; the owner is taken from the token only. "
        "The canonical public key is the identity anchor: an identical retry "
        "returns the existing device (200) instead of creating a duplicate, and a "
        "key owned by another account or a revoked device is refused (409)."
    ),
)
async def register_device(
    payload: DeviceRegisterRequest,
    response: Response,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[DeviceService, Depends(get_device_service)],
) -> EnrollmentResponse:
    result = await service.enroll(
        user_id=user_id,
        device_name=payload.device_name,
        platform=payload.platform,
        os_version=payload.os_version,
        app_version=payload.app_version,
        enrollment_mode=payload.enrollment_mode,
        algorithm=payload.algorithm,
        public_key=payload.public_key,
    )
    if not result.created:
        response.status_code = 200
    return EnrollmentResponse(
        device_id=result.device_id,
        key_id=result.key_id,
        algorithm=result.algorithm,
        status="active",
        protection_state=result.protection_state,
        enrolled_at=result.enrolled_at,
    )


@router.get("", response_model=DeviceListResponse, summary="List the caller's devices")
async def list_devices(
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[DeviceService, Depends(get_device_service)],
) -> DeviceListResponse:
    devices = await service.list_devices(user_id)
    return DeviceListResponse(devices=[_summary(device) for device in devices])


@router.get(
    "/{device_id}",
    response_model=DeviceDetail,
    summary="Device detail",
    description="A device belonging to another account is reported as 404, not 403.",
)
async def get_device(
    device_id: UUID,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[DeviceService, Depends(get_device_service)],
) -> DeviceDetail:
    device = await service.get_device(user_id=user_id, device_id=device_id)
    key = await service.latest_key(device.id)
    return _detail(device, key)


@router.delete(
    "/{device_id}",
    status_code=204,
    summary="Revoke a device",
    description=(
        "Soft revocation: the device and its active keys are stamped, records are "
        "kept, protection state is not rewritten, and no notification is sent. "
        "Idempotent. Account sessions are not device-bound yet, so revocation does "
        "not end the session that enrolled it."
    ),
)
async def revoke_device(
    device_id: UUID,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[DeviceService, Depends(get_device_service)],
) -> Response:
    await service.revoke(user_id=user_id, device_id=device_id)
    return Response(status_code=204)
