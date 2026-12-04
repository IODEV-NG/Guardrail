"""Canonical client-event identity (``guardrail-event-v1``).

The event identity is deliberately separate from a heartbeat identity. It is the
exact byte string a device signs, and the SHA-256 of those bytes is the stored
digest that distinguishes an idempotent retry from a conflicting reuse of a
client event id.

Layout: ASCII, LF between lines, no trailing newline, fixed order::

    guardrail-event-v1
    <device_id>
    <key_id>
    <client_event_id>
    <event_type>
    <timestamp>
    <protection_state>
    <policy_version>
    <metadata_digest>

``metadata_digest`` is lowercase hex SHA-256 of the canonical metadata JSON:
flat, allowlisted keys, string/bool/integer values only, keys sorted,
separators ``","``/``":"``, ASCII escapes, and no whitespace. Unknown keys are
rejected by the schema, never stripped here.
"""

from __future__ import annotations

import hashlib
import json
from collections.abc import Mapping
from dataclasses import dataclass
from uuid import UUID

EVENT_PREFIX = "guardrail-event-v1"
MAX_METADATA_BYTES = 2048

# Evidence is bounded per wire event type. The client cannot add a field the
# server would later echo into an alert.
ALLOWED_EVIDENCE_KEYS: dict[str, frozenset[str]] = {
    "protection_disabled": frozenset({"error_code"}),
    "vpn_disconnected": frozenset(),
    "filtering_unavailable": frozenset({"error_code"}),
    "policy_tampered": frozenset({"kind", "layer"}),
    "protection_restored": frozenset(),
}

REQUIRED_TAMPER_EVIDENCE = frozenset({"kind", "layer"})


@dataclass(frozen=True)
class SignedEvent:
    device_id: UUID
    key_id: UUID
    client_event_id: UUID
    event_type: str
    timestamp: str
    protection_state: str
    policy_version: int
    metadata_digest: str


class MetadataError(ValueError):
    """Metadata is not canonical under the event contract."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


def _uuid_token(value: UUID) -> str:
    return str(UUID(str(value)))


def canonical_metadata_bytes(metadata: Mapping[str, object]) -> bytes:
    """Validate and encode metadata, or raise :class:`MetadataError`.

    Only a flat object is accepted. ``None``, arrays, nested objects, floats,
    and unknown value types are refused rather than coerced.
    """
    for key, value in metadata.items():
        if not isinstance(key, str) or not key:
            raise MetadataError("metadata_key")
        if isinstance(value, bool):
            continue
        if isinstance(value, int):
            continue
        if isinstance(value, str):
            continue
        raise MetadataError("metadata_value")
    try:
        encoded = json.dumps(
            dict(metadata), sort_keys=True, separators=(",", ":"), ensure_ascii=True
        ).encode("ascii")
    except (TypeError, ValueError, UnicodeEncodeError):
        raise MetadataError("metadata_encoding") from None
    if len(encoded) > MAX_METADATA_BYTES:
        raise MetadataError("metadata_oversized")
    return encoded


def metadata_digest(metadata: Mapping[str, object]) -> str:
    return hashlib.sha256(canonical_metadata_bytes(metadata)).hexdigest()


def validate_evidence(event_type: str, evidence: Mapping[str, object]) -> None:
    """Enforce the per-type allowlist before the signature is trusted."""
    allowed = ALLOWED_EVIDENCE_KEYS.get(event_type)
    if allowed is None:
        raise MetadataError("unknown_event_type")
    unknown = set(evidence) - allowed
    if unknown:
        raise MetadataError("unknown_evidence_key")
    canonical_metadata_bytes(evidence)


def canonical_event_bytes(event: SignedEvent) -> bytes:
    lines = [
        EVENT_PREFIX,
        _uuid_token(event.device_id),
        _uuid_token(event.key_id),
        _uuid_token(event.client_event_id),
        event.event_type,
        event.timestamp,
        event.protection_state,
        str(int(event.policy_version)),
        event.metadata_digest,
    ]
    payload = "\n".join(lines)
    try:
        return payload.encode("ascii")
    except UnicodeEncodeError:  # pragma: no cover - schema keeps values ASCII
        raise ValueError("canonical event payload must be ASCII") from None


def event_payload_digest(canonical: bytes) -> bytes:
    return hashlib.sha256(canonical).digest()
