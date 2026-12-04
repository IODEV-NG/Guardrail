"""Account notification preferences and honest delivery status."""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends

from app.dependencies import get_contact_service, get_current_user
from app.models.accountability import AccountabilityContact
from app.schemas.contacts import (
    ContactPreferences,
    DeliveryStatusResponse,
    PreferencesResponse,
    PreferencesUpdateRequest,
)
from app.services.contact_service import ContactService

router = APIRouter(prefix="/notifications", tags=["notifications"])


def _preferences(
    paused: bool, contacts: list[AccountabilityContact]
) -> PreferencesResponse:
    return PreferencesResponse(
        paused=paused,
        contacts=[
            ContactPreferences(
                contact_id=contact.id,
                consents={
                    key: bool(value)
                    for key, value in (contact.contact_consents or {}).items()
                },
                permissions={
                    key: bool(value)
                    for key, value in (contact.owner_permissions or {}).items()
                },
            )
            for contact in contacts
        ],
    )


@router.get(
    "/preferences",
    response_model=PreferencesResponse,
    summary="Read notification preferences",
)
async def get_preferences(
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> PreferencesResponse:
    paused, contacts = await service.preferences(user_id)
    return _preferences(paused, list(contacts))


@router.put(
    "/preferences",
    response_model=PreferencesResponse,
    summary="Update pause and owner permissions",
)
async def put_preferences(
    payload: PreferencesUpdateRequest,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> PreferencesResponse:
    paused, contacts = await service.update_preferences(user_id=user_id, payload=payload)
    return _preferences(paused, list(contacts))


@router.get(
    "/delivery-status",
    response_model=DeliveryStatusResponse,
    summary="Read notification status without recipient PII",
)
async def delivery_status(
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> DeliveryStatusResponse:
    items = await service.delivery_status(user_id)
    return DeliveryStatusResponse(notifications=list(items))
