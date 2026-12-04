"""Heartbeat and protection-status wire schemas.

Strictness is a security control here, not a style choice:

- ``extra="forbid"``: a client-supplied field the server does not understand is a
  422, never silently dropped.
- Closed enums (Q-36): unknown VPN/network values are refused rather than
  guessed at.
- ``protection_state`` uses the lowercase wire tokens (X7) and **excludes**
  ``offline_or_unreachable``: a device that just reported is not unreachable, and
  that state is server-derived only.
- ``timestamp`` accepts exactly ``YYYY-MM-DDTHH:MM:SSZ`` (Q-35). Offsets,
  fractional seconds, a space separator, or a lowercase ``z`` are 422s. The
  server does not normalise a malformed timestamp, because the client signs the
  string it sends and a silent rewrite would change the signed bytes.
- ``sequence`` is a positive 64-bit integer. There is no wraparound (Q-52); a
  device that exhausts the range must re-enroll.

Field names follow the recovered §4.1 payload; ``key_id`` is the approved M4
addition. See ``docs/m6-plan.md`` §3.
"""

from __future__ import annotations

import re
from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator

# BIGINT upper bound. Exhaustion is rejected at the edge, not wrapped.
MAX_SEQUENCE = 2**63 - 1
MAX_POLICY_VERSION = 2**31 - 1

_CANONICAL_TIMESTAMP = re.compile(r"\A\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z\Z")

ProtectionClaim = Literal["protected", "degraded", "unverified", "disabled"]
VpnClaim = Literal["connected", "disconnected", "unknown"]
NetworkClaim = Literal["online", "offline"]


class HeartbeatRequest(BaseModel):
    """A signed device report."""

    model_config = ConfigDict(extra="forbid")

    device_id: UUID
    key_id: UUID
    sequence: Annotated[int, Field(ge=1, le=MAX_SEQUENCE)]
    timestamp: str = Field(min_length=20, max_length=20)
    protection_state: ProtectionClaim
    vpn_state: VpnClaim
    network_state: NetworkClaim
    policy_version: Annotated[int, Field(ge=0, le=MAX_POLICY_VERSION)]
    # Length is bounded by the verifier (decoded bytes), which is where the
    # signature contract lives; the schema only refuses absurd input.
    signature: str = Field(min_length=1, max_length=256)

    @field_validator("timestamp")
    @classmethod
    def _canonical_timestamp(cls, value: str) -> str:
        """Accept only the canonical UTC form, and only a real date/time.

        ``strptime`` after the regex rejects impossible dates such as
        ``2026-02-30`` that a looser check would silently roll over.
        """
        if not _CANONICAL_TIMESTAMP.match(value):
            raise ValueError("Timestamp must be RFC 3339 UTC with seconds and a Z suffix.")
        try:
            datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ")
        except ValueError:
            raise ValueError("Timestamp is not a valid date and time.") from None
        return value


class HeartbeatResponse(BaseModel):
    """The server's evaluated state, never an echoed claim.

    ``duplicate`` is true only when the request is byte-identical, under the
    canonical signed encoding, to the heartbeat already accepted for that
    sequence (Q-43).
    """

    device_id: UUID
    protection_state: str
    policy_version: int
    sequence: int
    last_heartbeat_at: datetime | None
    duplicate: bool


class ProtectionStatusResponse(BaseModel):
    """Read-only view of a device's effective protection state.

    ``protection_state`` is evaluated on read, so the answer is truthful between
    sweeps. ``policy_version_latest`` is null when no policy exists. There is no
    account-status field: account state is an authorization fact, not part of a
    device's protection state.
    """

    device_id: UUID
    protection_state: str
    last_heartbeat_at: datetime | None
    heartbeat_age_seconds: int | None
    policy_version: int
    policy_version_latest: int | None
    evaluated_at: datetime
