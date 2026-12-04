"""Signed protection-event wire schemas.

The client sends a closed event enum and evidence; it never sends severity or a
notification class. Both are derived server-side. ``extra="forbid"`` and a
canonical timestamp validator keep an unknown or ambiguous field from being
silently accepted.
"""

from __future__ import annotations

import re
from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from app.security.event_signature import MetadataError, validate_evidence

_CANONICAL_TIMESTAMP = re.compile(r"\A\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z\Z")

EventType = Literal[
    "protection_disabled",
    "vpn_disconnected",
    "filtering_unavailable",
    "policy_tampered",
    "protection_restored",
]
EventProtectionState = Literal["protected", "degraded", "unverified", "disabled"]


class EventRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    device_id: UUID
    key_id: UUID
    client_event_id: UUID
    event_type: EventType
    timestamp: str = Field(min_length=20, max_length=20)
    protection_state: EventProtectionState
    policy_version: int = Field(ge=0, le=2**31 - 1)
    evidence: dict[str, object] = Field(default_factory=dict)
    signature: str = Field(min_length=1, max_length=256)

    @field_validator("timestamp")
    @classmethod
    def _canonical_timestamp(cls, value: str) -> str:
        if not _CANONICAL_TIMESTAMP.match(value):
            raise ValueError("Timestamp must be RFC 3339 UTC with seconds and a Z suffix.")
        try:
            datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ")
        except ValueError:
            raise ValueError("Timestamp is not a valid date and time.") from None
        return value

    @field_validator("evidence")
    @classmethod
    def _canonical_evidence(cls, value: dict[str, object]) -> dict[str, object]:
        return value

    @model_validator(mode="after")
    def _validate_for_event_type(self) -> EventRequest:
        """Validate evidence against the event's allowlist after parsing."""
        try:
            validate_evidence(self.event_type, self.evidence)
        except MetadataError as exc:
            raise ValueError(exc.reason) from None
        return self

    def validate_for_event_type(self) -> None:
        """Compatibility shim for service callers; validation is declarative."""
        try:
            validate_evidence(self.event_type, self.evidence)
        except MetadataError as exc:
            raise ValueError(exc.reason) from None


class EventResponse(BaseModel):
    event_id: UUID
    duplicate: bool
    notification_enqueued: bool
