"""ES256-DER verification of signed device heartbeats.

This is the *only* place a device signature is verified. It implements the
approved v1 layout (phase-1 plan §3B), including ``network_state`` (Q-34):

.. code-block:: text

    guardrail-signature-v1
    device_id=<uuid>
    key_id=<uuid>
    sequence=<int>
    timestamp=<YYYY-MM-DDTHH:MM:SSZ>
    protection_state=<wire-token>
    vpn_state=<wire-token>
    network_state=<wire-token>
    policy_version=<int>

Lines are joined with ``\\n`` and there is **no trailing newline**. The layout is
versioned by the first line; an unknown version is a verification failure rather
than a best-effort parse. Everything is ASCII, and each value is the wire token
exactly as sent — the server never rewrites a value before verifying it (Q-35:
there is no "sign after normalisation" ambiguity).

Scope, stated so it is not overread: verifying a signature proves that whoever
sent this request holds the private key registered for the device and key id. It
proves nothing about whether the device filtered, blocked, or displayed anything.

ECDSA malleability is deliberately not "fixed": a high-S variant of a valid
signature also verifies. That is not a replay vector, because replay is decided
by the sequence/digest gate, not by signature uniqueness. Rejecting high-S would
reject legitimate platform output, so no low-S normalisation is imposed.
"""

from __future__ import annotations

import base64
import binascii
import hashlib
from dataclasses import dataclass
from uuid import UUID

from cryptography.exceptions import InvalidSignature, UnsupportedAlgorithm
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.serialization import load_der_public_key

CANONICAL_PREFIX = "guardrail-signature-v1"
# P-256 DER signatures are 70-72 bytes; 128 is the approved defensive bound.
MAX_SIGNATURE_BYTES = 128
# base64 of 128 bytes is 172 characters; refuse anything longer before decoding.
MAX_SIGNATURE_CHARS = 4 * ((MAX_SIGNATURE_BYTES + 2) // 3)
SUPPORTED_ALGORITHM = "ES256-DER"
REQUIRED_CURVE = "secp256r1"


class SignatureError(Exception):
    """Signature verification failed. ``reason`` is for logs, never for clients."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class SignedHeartbeat:
    """The exact values covered by a heartbeat signature."""

    device_id: UUID
    key_id: UUID
    sequence: int
    timestamp: str
    protection_state: str
    vpn_state: str
    network_state: str
    policy_version: int


def _uuid_token(value: UUID) -> str:
    # Lowercase, hyphenated, no braces/URN prefix: normalised from the parsed
    # UUID, never from whatever spelling the client used.
    return str(UUID(str(value)))


def canonical_signing_bytes(heartbeat: SignedHeartbeat) -> bytes:
    """The v1 byte string. Raises ``ValueError`` on a non-ASCII value."""
    lines = [
        CANONICAL_PREFIX,
        f"device_id={_uuid_token(heartbeat.device_id)}",
        f"key_id={_uuid_token(heartbeat.key_id)}",
        f"sequence={int(heartbeat.sequence)}",
        f"timestamp={heartbeat.timestamp}",
        f"protection_state={heartbeat.protection_state}",
        f"vpn_state={heartbeat.vpn_state}",
        f"network_state={heartbeat.network_state}",
        f"policy_version={int(heartbeat.policy_version)}",
    ]
    payload = "\n".join(lines)
    try:
        return payload.encode("ascii")
    except UnicodeEncodeError:  # pragma: no cover - schema keeps values ASCII
        raise ValueError("canonical payload must be ASCII") from None


def payload_digest(canonical: bytes) -> bytes:
    """Identity of an accepted heartbeat: SHA-256 of the signed bytes.

    Never returned, never logged, and never used for authentication.
    """
    return hashlib.sha256(canonical).digest()


def decode_signature(signature: str) -> bytes:
    """Strict base64 decode of a DER signature, bounded before any crypto."""
    if not signature or any(character.isspace() for character in signature):
        raise SignatureError("malformed_signature")
    if len(signature) > MAX_SIGNATURE_CHARS:
        raise SignatureError("oversized_signature")
    try:
        raw = base64.b64decode(signature, validate=True)
    except (binascii.Error, ValueError):
        # URL-safe alphabet and stray characters are refused here.
        raise SignatureError("malformed_signature") from None
    if not raw or len(raw) > MAX_SIGNATURE_BYTES:
        raise SignatureError("oversized_signature")
    return raw


def _load_public_key(public_key_b64: str) -> ec.EllipticCurvePublicKey:
    if not public_key_b64 or any(character.isspace() for character in public_key_b64):
        raise SignatureError("invalid_public_key")
    try:
        der = base64.b64decode(public_key_b64, validate=True)
    except (binascii.Error, ValueError):
        raise SignatureError("invalid_public_key") from None
    try:
        parsed = load_der_public_key(der)
    except (ValueError, TypeError, UnsupportedAlgorithm):
        raise SignatureError("invalid_public_key") from None
    if not isinstance(parsed, ec.EllipticCurvePublicKey):
        raise SignatureError("invalid_public_key")
    if parsed.curve.name != REQUIRED_CURVE:
        raise SignatureError("invalid_public_key")
    return parsed


def verify_signature(
    *,
    signature: str,
    canonical: bytes,
    public_key_b64: str,
    algorithm: str,
) -> None:
    """Verify an ES256 signature over arbitrary canonical bytes.

    Shared by heartbeats and events. The canonical *layout* belongs to the
    caller; this function owns only the cryptographic checks and key limits.
    """
    if algorithm != SUPPORTED_ALGORITHM:
        raise SignatureError("unsupported_algorithm")
    raw_signature = decode_signature(signature)
    public_key = _load_public_key(public_key_b64)
    try:
        public_key.verify(raw_signature, canonical, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        raise SignatureError("invalid_signature") from None
    except (ValueError, TypeError):  # malformed DER that reached the verifier
        raise SignatureError("invalid_signature") from None


def verify_heartbeat_signature(
    *,
    signature: str,
    canonical: bytes,
    public_key_b64: str,
    algorithm: str,
) -> bytes:
    """Verify a heartbeat signature and return the payload digest.

    Raises :class:`SignatureError` with a log-only reason on any failure:
    ``unsupported_algorithm``, ``malformed_signature``, ``oversized_signature``,
    ``invalid_public_key``, or ``invalid_signature``. The caller maps every one
    of them to a single client-visible code, so an attacker learns nothing about
    key existence or revocation state.
    """
    verify_signature(
        signature=signature,
        canonical=canonical,
        public_key_b64=public_key_b64,
        algorithm=algorithm,
    )
    return payload_digest(canonical)
