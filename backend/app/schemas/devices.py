"""Device schemas.

`extra="forbid"` is a security control here: a client-supplied `user_id` or
`device_id` must be a validation error, never a silently ignored field.

No response model exposes public-key material.
"""

from __future__ import annotations

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator


def _clean_text(value: str) -> str:
    # Collapse runs of whitespace (including control characters) to single spaces.
    return " ".join(value.split())


class DeviceRegisterRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    device_name: str = Field(min_length=1, max_length=100)
    platform: Literal["android", "ios"]
    os_version: str | None = Field(default=None, max_length=50)
    app_version: str | None = Field(default=None, max_length=50)
    # Consumer-only in M4; `managed` is reserved for a later, separately defined
    # implementation and is rejected rather than silently accepted.
    enrollment_mode: Literal["consumer"] = "consumer"
    algorithm: Literal["ES256-DER"] = "ES256-DER"
    public_key: str = Field(min_length=16, max_length=8192)

    @field_validator("device_name")
    @classmethod
    def _valid_name(cls, value: str) -> str:
        cleaned = _clean_text(value)
        if not cleaned:
            raise ValueError("Device name must not be blank.")
        return cleaned

    @field_validator("os_version", "app_version")
    @classmethod
    def _clean_optional(cls, value: str | None) -> str | None:
        if value is None:
            return None
        cleaned = _clean_text(value)
        return cleaned or None


class DeviceSummary(BaseModel):
    device_id: UUID
    device_name: str
    platform: str
    os_version: str | None = None
    app_version: str | None = None
    enrollment_mode: str | None = None
    status: Literal["active", "revoked"]
    protection_state: str
    last_heartbeat_at: datetime | None = None
    enrolled_at: datetime
    revoked_at: datetime | None = None


class DeviceDetail(DeviceSummary):
    key_id: UUID | None = None
    algorithm: str | None = None
    policy_version: int


class DeviceListResponse(BaseModel):
    devices: list[DeviceSummary]


class EnrollmentResponse(BaseModel):
    device_id: UUID
    key_id: UUID
    algorithm: str
    status: Literal["active"]
    protection_state: str
    enrolled_at: datetime
