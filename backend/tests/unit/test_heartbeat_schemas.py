"""Wire-schema strictness for heartbeats (Q-35, Q-36, Q-52)."""

from __future__ import annotations

import uuid

import pytest
from pydantic import ValidationError

from app.schemas.heartbeat import MAX_SEQUENCE, HeartbeatRequest


def _payload(**overrides: object) -> dict[str, object]:
    values: dict[str, object] = {
        "device_id": str(uuid.uuid4()),
        "key_id": str(uuid.uuid4()),
        "sequence": 1,
        "timestamp": "2026-01-01T12:00:00Z",
        "protection_state": "protected",
        "vpn_state": "connected",
        "network_state": "online",
        "policy_version": 0,
        "signature": "MEUCIQ",
    }
    values.update(overrides)
    return values


@pytest.mark.parametrize(
    "timestamp",
    [
        "2026-01-01T12:00:00Z",
        "2026-12-31T23:59:59Z",
    ],
)
def test_canonical_timestamp_is_accepted(timestamp: str) -> None:
    assert HeartbeatRequest(**_payload(timestamp=timestamp)).timestamp == timestamp


@pytest.mark.parametrize(
    "timestamp",
    [
        "2026-01-01T12:00:00+00:00",  # numeric offset
        "2026-01-01T12:00:00.000Z",  # fractional seconds
        "2026-01-01t12:00:00z",  # lowercase separator/suffix
        "2026-01-01 12:00:00Z",  # space separator
        "2026-02-30T12:00:00Z",  # impossible date, must not roll over
        "2026-01-01T24:00:00Z",  # impossible time
        "not-a-timestamp",
    ],
)
def test_non_canonical_timestamps_are_rejected(timestamp: str) -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(timestamp=timestamp))


@pytest.mark.parametrize(
    "state", ["protected", "degraded", "unverified", "disabled"]
)
def test_closed_protection_claim_set(state: str) -> None:
    assert HeartbeatRequest(**_payload(protection_state=state)).protection_state == state


def test_offline_state_cannot_be_reported() -> None:
    # A device that just reported is not unreachable; that state is server-derived.
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(protection_state="offline_or_unreachable"))


def test_uppercase_state_is_rejected() -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(protection_state="PROTECTED"))


@pytest.mark.parametrize("field,value", [("vpn_state", "on"), ("network_state", "up")])
def test_unknown_vpn_or_network_values_are_rejected(field: str, value: str) -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(**{field: value}))


def test_unknown_field_is_rejected() -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(user_id=str(uuid.uuid4())))


@pytest.mark.parametrize("sequence", [0, -1, MAX_SEQUENCE + 1])
def test_sequence_outside_signed_64_bit_range_is_rejected(sequence: int) -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(sequence=sequence))


def test_maximum_sequence_is_accepted() -> None:
    assert HeartbeatRequest(**_payload(sequence=MAX_SEQUENCE)).sequence == MAX_SEQUENCE


def test_negative_policy_version_is_rejected() -> None:
    with pytest.raises(ValidationError):
        HeartbeatRequest(**_payload(policy_version=-1))
