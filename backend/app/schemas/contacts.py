"""Trusted-contact and preference wire schemas."""

from __future__ import annotations

import re
from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.models.constants import CONTACT_CONSENT_DEFAULTS

_EMAIL_PATTERN = re.compile(r"^[^@\s]{1,64}@[^@\s.]+(?:\.[^@\s.]+)+$")


def clean_text(value: str) -> str:
    return " ".join(value.split())


def normalize_email(value: str) -> str:
    return value.strip().lower()


class ContactInviteRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    contact_name: str = Field(min_length=1, max_length=100)
    contact_email: str = Field(min_length=3, max_length=320)

    @field_validator("contact_name")
    @classmethod
    def _name(cls, value: str) -> str:
        cleaned = clean_text(value)
        if not cleaned:
            raise ValueError("Contact name must not be blank.")
        return cleaned

    @field_validator("contact_email")
    @classmethod
    def _email(cls, value: str) -> str:
        original = value.strip()
        if not _EMAIL_PATTERN.match(normalize_email(original)):
            raise ValueError("Invalid email address.")
        return original


class ContactResponse(BaseModel):
    contact_id: UUID
    contact_name: str
    contact_email: str
    verification_status: str
    notification_channel: str
    created_at: datetime
    invite_expires_at: datetime | None = None
    consent_timestamp: datetime | None = None


class ContactListResponse(BaseModel):
    contacts: list[ContactResponse]


class StatusResponse(BaseModel):
    status: str


class InvitationResponse(BaseModel):
    contact_id: UUID
    status: Literal["pending"]
    expires_at: datetime


class TokenRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    token: str = Field(min_length=1, max_length=512)


class AcceptRequest(TokenRequest):
    consents: dict[str, bool] = Field(default_factory=dict)

    @field_validator("consents")
    @classmethod
    def _known_consents(cls, value: dict[str, bool]) -> dict[str, bool]:
        unknown = set(value) - set(CONTACT_CONSENT_DEFAULTS)
        if unknown:
            raise ValueError("Unknown consent class.")
        return value


class UnsubscribeRequest(TokenRequest):
    pass


class ContactPreference(BaseModel):
    model_config = ConfigDict(extra="forbid")

    contact_id: UUID
    permissions: dict[str, bool] = Field(default_factory=dict)

    @field_validator("permissions")
    @classmethod
    def _known_permissions(cls, value: dict[str, bool]) -> dict[str, bool]:
        unknown = set(value) - set(CONTACT_CONSENT_DEFAULTS)
        if unknown:
            raise ValueError("Unknown permission class.")
        return value


class PreferencesUpdateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    paused: bool | None = None
    contacts: list[ContactPreference] = Field(default_factory=list)


class ContactPreferences(BaseModel):
    contact_id: UUID
    consents: dict[str, bool]
    permissions: dict[str, bool]


class PreferencesResponse(BaseModel):
    paused: bool
    contacts: list[ContactPreferences]


class DeliveryStatusItem(BaseModel):
    contact_id: UUID
    class_: str = Field(alias="class")
    status: str
    attempts: int
    created_at: datetime
    last_error_code: str | None = None

    model_config = ConfigDict(populate_by_name=True)


class DeliveryStatusResponse(BaseModel):
    notifications: list[DeliveryStatusItem]
