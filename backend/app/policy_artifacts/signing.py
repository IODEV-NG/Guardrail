"""Signing seam and the public keyring the app embeds.

Production swaps the `Signer` implementation (an HSM- or offline-host-backed
signer under PO-03) and the keyring file the app ships. Nothing else in the
producer or verifier changes.
"""

from __future__ import annotations

import base64
from dataclasses import dataclass
from datetime import datetime
from typing import Protocol

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from app.policy_artifacts import jcs
from app.policy_artifacts.format import KEY_ID_RE, SIGNATURE_ALGORITHM, format_timestamp

MAX_KEYRING_ENTRIES = 8
MAX_KEYRING_BYTES = 16 * 1024


class Signer(Protocol):
    """Signs the exact signing input. Never sees anything else."""

    @property
    def key_id(self) -> str: ...

    def sign(self, message: bytes) -> bytes:
        """Return one DER ECDSA P-256/SHA-256 signature over `message`."""
        ...

    def public_key_spki_der(self) -> bytes: ...


class LocalP256Signer:
    """In-process signer for tests and the synthetic vectors only.

    It holds the private key in memory. It is never used with a production key:
    production signing happens on the offline host or HSM named in PO-03.
    """

    def __init__(self, key_id: str, private_key: ec.EllipticCurvePrivateKey) -> None:
        if not KEY_ID_RE.match(key_id):
            raise ValueError("invalid key_id")
        if not isinstance(private_key.curve, ec.SECP256R1):
            raise ValueError("P-256 key required")
        self._key_id = key_id
        self._private_key = private_key

    @classmethod
    def ephemeral(cls, key_id: str) -> LocalP256Signer:
        return cls(key_id, ec.generate_private_key(ec.SECP256R1()))

    @property
    def key_id(self) -> str:
        return self._key_id

    def sign(self, message: bytes) -> bytes:
        return self._private_key.sign(message, ec.ECDSA(hashes.SHA256()))

    def public_key_spki_der(self) -> bytes:
        return self._private_key.public_key().public_bytes(
            serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
        )


@dataclass(frozen=True)
class KeyringEntry:
    key_id: str
    public_key_spki_der: bytes
    not_before: datetime
    not_after: datetime
    status: str  # "current" | "next"


def build_keyring(entries: list[KeyringEntry]) -> bytes:
    """Serialize the compiled keyring as JCS (see M5.1-signing-key-lifecycle)."""
    if not 1 <= len(entries) <= MAX_KEYRING_ENTRIES:
        raise ValueError("keyring_size")
    statuses = [entry.status for entry in entries]
    if statuses.count("current") != 1 or statuses.count("next") > 1:
        raise ValueError("keyring_status")
    if len({entry.key_id for entry in entries}) != len(entries):
        raise ValueError("keyring_duplicate_id")
    if len({entry.public_key_spki_der for entry in entries}) != len(entries):
        raise ValueError("keyring_duplicate_key")
    document = {
        "schema_version": 1,
        "keys": [
            {
                "key_id": entry.key_id,
                "algorithm": SIGNATURE_ALGORITHM,
                "public_key_spki_der_base64": base64.b64encode(
                    entry.public_key_spki_der
                ).decode("ascii"),
                "not_before": format_timestamp(entry.not_before),
                "not_after": format_timestamp(entry.not_after),
                "status": entry.status,
            }
            for entry in entries
        ],
    }
    encoded = jcs.canonicalize(document)
    if len(encoded) > MAX_KEYRING_BYTES:
        raise ValueError("keyring_too_large")
    return encoded


def verify_signature(public_key_spki_der: bytes, signature: bytes, message: bytes) -> bool:
    from cryptography.exceptions import InvalidSignature

    key = serialization.load_der_public_key(public_key_spki_der)
    if not isinstance(key, ec.EllipticCurvePublicKey) or not isinstance(
        key.curve, ec.SECP256R1
    ):
        return False
    try:
        key.verify(signature, message, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        return False
    return True
