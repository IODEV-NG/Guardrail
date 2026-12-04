"""Trusted-contact routes.

Owner management is bearer-authenticated. Accept, decline, and unsubscribe are
token-authenticated only and intentionally reveal no contact or account detail.
"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Response

from app.dependencies import get_contact_service, get_current_user
from app.models.accountability import AccountabilityContact
from app.schemas.contacts import (
    AcceptRequest,
    ContactInviteRequest,
    ContactListResponse,
    ContactResponse,
    InvitationResponse,
    StatusResponse,
    TokenRequest,
    UnsubscribeRequest,
)
from app.services.contact_service import ContactService

router = APIRouter(prefix="/accountability", tags=["accountability"])


def _contact(contact: AccountabilityContact) -> ContactResponse:
    return ContactResponse(
        contact_id=contact.id,
        contact_name=contact.contact_name,
        contact_email=contact.contact_email,
        verification_status=contact.verification_status,
        notification_channel=contact.notification_channel,
        created_at=contact.created_at,
        invite_expires_at=contact.invite_expires_at,
        consent_timestamp=contact.consent_timestamp,
    )


@router.get("/contacts", response_model=ContactListResponse, summary="List trusted contacts")
async def list_contacts(
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> ContactListResponse:
    contacts = await service.list(user_id)
    return ContactListResponse(contacts=[_contact(contact) for contact in contacts])


@router.post(
    "/contacts",
    status_code=201,
    response_model=InvitationResponse,
    summary="Invite a trusted contact",
    description="The invitation token is never returned; only the contact id and expiry are.",
)
async def invite_contact(
    payload: ContactInviteRequest,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> InvitationResponse:
    contact, expires_at = await service.invite(user_id=user_id, payload=payload)
    return InvitationResponse(
        contact_id=contact.id, status="pending", expires_at=expires_at
    )


@router.delete(
    "/contacts/{contact_id}",
    status_code=204,
    summary="Permanently remove a trusted contact",
    description="Hard delete; queued notifications and recipient PII cascade away.",
)
async def remove_contact(
    contact_id: UUID,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> Response:
    await service.remove(user_id=user_id, contact_id=contact_id)
    return Response(status_code=204)


@router.post(
    "/contacts/{contact_id}/revoke",
    status_code=204,
    summary="Suspend a trusted contact",
)
async def revoke_contact(
    contact_id: UUID,
    user_id: Annotated[UUID, Depends(get_current_user)],
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> Response:
    await service.revoke(user_id=user_id, contact_id=contact_id)
    return Response(status_code=204)


@router.post(
    "/contacts/{contact_id}/accept",
    response_model=StatusResponse,
    summary="Accept an invitation with per-class consent",
    description="POST only: mail scanners that prefetch a link cannot accept.",
)
async def accept_contact(
    contact_id: UUID,
    payload: AcceptRequest,
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> StatusResponse:
    await service.accept(contact_id=contact_id, payload=payload)
    return StatusResponse(status="accepted")


@router.post(
    "/contacts/{contact_id}/decline",
    status_code=204,
    summary="Decline an invitation",
)
async def decline_contact(
    contact_id: UUID,
    payload: TokenRequest,
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> Response:
    await service.decline(contact_id=contact_id, token=payload.token)
    return Response(status_code=204)


@router.post(
    "/unsubscribe",
    status_code=204,
    summary="Withdraw all consent with a random hashed token",
)
async def unsubscribe(
    payload: UnsubscribeRequest,
    service: Annotated[ContactService, Depends(get_contact_service)],
) -> Response:
    await service.withdraw(token=payload.token)
    return Response(status_code=204)
