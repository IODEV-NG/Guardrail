"""Policy document schemas.

The document is server-authored configuration, so it is validated strictly
(`extra="forbid"`) both before storage and before it is served. A typo or an
unknown key must fail loudly rather than be dropped silently and then reported to
a device as if it were being enforced.

Field names are the specification's §6.4 names. Value types follow the recovered
reading (correction X6) and remain **REQUIRES VALIDATION** against the PDF: the
extracted value list was column-scrambled, so this module is the single place a
correction would land.
"""

from __future__ import annotations

import hashlib
import json
from collections.abc import Mapping
from datetime import datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.policy_artifacts.descriptor import ArtifactDescriptor

# A policy document is expected to be single-digit KB. JSONB would accept far
# more, so a bound prevents a publisher bug (or a future free-text field) from
# becoming a storage and response-size problem. Defensive today: with Q-28's
# empty lists and no free-text fields, no valid document can approach it.
MAX_POLICY_DOCUMENT_BYTES = 64 * 1024

_DOMAIN_FIELDS = ("custom_allowlist", "custom_blocklist")


class PolicyValidationError(ValueError):
    """Document refused. `reason` is safe to log; the document itself is not."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


class PolicyContent(BaseModel):
    """The stored document: §6.4 fields that describe enforcement."""

    model_config = ConfigDict(extra="forbid")

    # X6 recovered only "block" for the category fields. Extending this set is a
    # contract change, not a formatting choice, so unknown values fail closed.
    adult_content: Literal["block"] = "block"
    adult_ads: Literal["block"] = "block"
    safe_search: bool = True
    youtube_restricted_mode: bool = True
    known_proxies: bool = True
    # Q-28: no domain list is stored until a privacy decision is recorded. The
    # constraint is part of the schema, not a service-layer afterthought.
    custom_allowlist: list[str] = Field(default_factory=list, max_length=0)
    custom_blocklist: list[str] = Field(default_factory=list, max_length=0)
    fail_mode: Literal["fail_closed_when_enforced"] = "fail_closed_when_enforced"


class PolicyResponse(PolicyContent):
    """The wire document: §6.4 fields plus the version and publication time."""

    policy_version: int
    updated_at: datetime
    # PO-04 (M5.4): optional signed-artifact descriptor. Omitted from the wire
    # (not null) when there is no artifact, so pre-M5.4 clients see no change.
    artifact: ArtifactDescriptor | None = None


def _reason_for(exc: ValidationError) -> str:
    for error in exc.errors():
        if error.get("type") == "extra_forbidden":
            return "unknown_field"
        location = error.get("loc") or ()
        field = str(location[-1]) if location else ""
        if field in _DOMAIN_FIELDS:
            return "domain_list_not_permitted"
        if error.get("type") == "missing":
            return "missing_field"
    return "invalid_document"


def canonical_bytes(payload: Mapping[str, Any]) -> bytes:
    """Stable representation: object-key order and spacing cannot change it."""
    return json.dumps(
        payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False
    ).encode("utf-8")


def document_hash(payload: Mapping[str, Any]) -> str:
    """Semantic content hash, used for publication deduplication only."""
    return hashlib.sha256(canonical_bytes(payload)).hexdigest()


def validate_document(payload: Mapping[str, Any]) -> PolicyContent:
    """Parse and bound a document, or raise `PolicyValidationError`."""
    try:
        content = PolicyContent.model_validate(payload)
    except ValidationError as exc:
        raise PolicyValidationError(_reason_for(exc)) from None
    if len(canonical_bytes(content.model_dump(mode="json"))) > MAX_POLICY_DOCUMENT_BYTES:
        raise PolicyValidationError("oversized_document")
    return content


def make_etag(device_id: UUID, version: int, artifact_sha256: str | None = None) -> str:
    """Strong, device-scoped validator.

    Scoping by device matters: a client that reuses a validator from another
    device must get a full response, never a false 304. When an artifact
    descriptor is attached, its digest is part of the validator, so a client
    that cached the response before the descriptor existed is not told "304"
    and left without it (DT-13).
    """
    if artifact_sha256 is None:
        return f'"{device_id}-v{version}"'
    return f'"{device_id}-v{version}-a{artifact_sha256[:16]}"'


def _opaque(tag: str) -> str:
    # If-None-Match uses weak comparison (RFC 9110 §13.1.2): W/ is ignored.
    return tag[2:] if tag.startswith("W/") else tag


def if_none_match_satisfies(header: str | None, etag: str) -> bool:
    """Whether an `If-None-Match` header matches our validator."""
    if not header:
        return False
    target = _opaque(etag.strip())
    for candidate in header.split(","):
        candidate = candidate.strip()
        if not candidate:
            continue
        if candidate == "*":
            return True
        if _opaque(candidate) == target:
            return True
    return False
