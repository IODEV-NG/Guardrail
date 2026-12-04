"""ES256-DER public-key validation and canonicalisation.

**This is a project-specific key-encoding contract, not JOSE ES256.**

- ECDSA over NIST P-256 (secp256r1).
- Public key supplied as base64 of a SubjectPublicKeyInfo DER structure.
- Canonical form is the DER re-serialisation of the *parsed* key, so two
  encodings of the same key cannot both occupy `device_keys.public_key`.
- JOSE ES256 uses a different signature representation (raw ``r‖s``); it is not
  accepted anywhere here.

M4 parses and stores public keys only. It verifies **no** signature and proves
**no** possession of the private key; that is M6's job.
"""

from __future__ import annotations

import base64
import binascii
from dataclasses import dataclass

from cryptography.exceptions import UnsupportedAlgorithm
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.serialization import (
    Encoding,
    PublicFormat,
    load_der_public_key,
)

from app.config import Settings

SUPPORTED_ALGORITHMS: tuple[str, ...] = ("ES256-DER",)
REQUIRED_CURVE = "secp256r1"


class DeviceKeyError(Exception):
    """Key material was refused. `reason` is for logs, never for clients."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class ValidatedDeviceKey:
    algorithm: str
    spki_der: bytes
    canonical_base64: str


def validate_public_key(
    raw: str, settings: Settings, *, algorithm: str = "ES256-DER"
) -> ValidatedDeviceKey:
    if algorithm not in SUPPORTED_ALGORITHMS:
        raise DeviceKeyError("unsupported_algorithm")

    # Private material must be refused before any parsing, and without echoing it.
    if "private key" in raw.lower():
        raise DeviceKeyError("private_key_material")

    if not raw:
        raise DeviceKeyError("invalid_public_key")
    if any(character.isspace() for character in raw):
        raise DeviceKeyError("invalid_base64")

    # Bound the encoded length before decoding so a huge payload costs nothing.
    max_encoded = 4 * ((settings.device_key_max_bytes + 2) // 3) + 4
    if len(raw) > max_encoded:
        raise DeviceKeyError("oversized_key")

    try:
        der = base64.b64decode(raw, validate=True)
    except (binascii.Error, ValueError):
        raise DeviceKeyError("invalid_base64") from None

    if not der:
        raise DeviceKeyError("invalid_public_key")
    if len(der) > settings.device_key_max_bytes:
        raise DeviceKeyError("oversized_key")

    try:
        parsed = load_der_public_key(der)
    except (ValueError, TypeError, UnsupportedAlgorithm):
        raise DeviceKeyError("invalid_public_key") from None

    if not isinstance(parsed, ec.EllipticCurvePublicKey):
        # RSA, Ed25519, DSA, X25519 and friends all land here.
        raise DeviceKeyError("unsupported_key_type")
    if parsed.curve.name != REQUIRED_CURVE:
        raise DeviceKeyError("unsupported_curve")

    canonical_der = parsed.public_bytes(Encoding.DER, PublicFormat.SubjectPublicKeyInfo)
    return ValidatedDeviceKey(
        algorithm=algorithm,
        spki_der=canonical_der,
        canonical_base64=base64.b64encode(canonical_der).decode("ascii"),
    )
