"""The canonical signed byte string and signature verification.

The fixed vector is the contract: a change to field order, separators, or the
trailing newline must break this test before it reaches a device.
"""

from __future__ import annotations

import base64
from uuid import UUID

import pytest
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec

from app.security.device_signature import (
    SignatureError,
    SignedHeartbeat,
    canonical_signing_bytes,
    decode_signature,
    payload_digest,
    verify_heartbeat_signature,
)
from tests.conftest import new_device_key, p384_spki_b64

DEVICE_ID = UUID("6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11")
KEY_ID = UUID("0b9d2c77-3f0e-4a51-8c2d-6a1f5e9b7c34")


def _claims(**overrides: object) -> SignedHeartbeat:
    values: dict[str, object] = {
        "device_id": DEVICE_ID,
        "key_id": KEY_ID,
        "sequence": 4211,
        "timestamp": "2026-01-01T12:00:00Z",
        "protection_state": "protected",
        "vpn_state": "connected",
        "network_state": "online",
        "policy_version": 7,
    }
    values.update(overrides)
    return SignedHeartbeat(**values)  # type: ignore[arg-type]


def _sign(key: object, canonical: bytes) -> str:
    signature = key.sign(canonical, ec.ECDSA(hashes.SHA256()))  # type: ignore[attr-defined]
    return base64.b64encode(signature).decode("ascii")


def test_canonical_bytes_are_fixed() -> None:
    expected = (
        "guardrail-signature-v1\n"
        "device_id=6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11\n"
        "key_id=0b9d2c77-3f0e-4a51-8c2d-6a1f5e9b7c34\n"
        "sequence=4211\n"
        "timestamp=2026-01-01T12:00:00Z\n"
        "protection_state=protected\n"
        "vpn_state=connected\n"
        "network_state=online\n"
        "policy_version=7"
    ).encode("ascii")

    assert canonical_signing_bytes(_claims()) == expected
    # No trailing newline: a client that appends one signs different bytes.
    assert not expected.endswith(b"\n")


def test_network_state_is_covered_by_the_signature() -> None:
    online = canonical_signing_bytes(_claims(network_state="online"))
    offline = canonical_signing_bytes(_claims(network_state="offline"))

    assert online != offline
    assert b"network_state=offline" in offline


def test_uuid_spelling_is_normalised_from_the_parsed_value() -> None:
    upper = canonical_signing_bytes(_claims(device_id=UUID(str(DEVICE_ID).upper())))

    assert b"device_id=6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11" in upper


def test_digest_is_stable_and_field_sensitive() -> None:
    canonical = canonical_signing_bytes(_claims())
    digest = payload_digest(canonical)

    assert len(digest) == 32
    assert digest == payload_digest(canonical_signing_bytes(_claims()))
    assert digest != payload_digest(canonical_signing_bytes(_claims(sequence=4212)))


def test_valid_signature_returns_the_payload_digest() -> None:
    key = new_device_key()
    canonical = canonical_signing_bytes(_claims())

    digest = verify_heartbeat_signature(
        signature=_sign(key.private_key, canonical),
        canonical=canonical,
        public_key_b64=key.public_key_b64,
        algorithm="ES256-DER",
    )

    assert digest == payload_digest(canonical)


def test_signature_over_different_bytes_is_refused() -> None:
    key = new_device_key()
    signature = _sign(key.private_key, canonical_signing_bytes(_claims()))

    with pytest.raises(SignatureError) as raised:
        verify_heartbeat_signature(
            signature=signature,
            canonical=canonical_signing_bytes(_claims(sequence=4212)),
            public_key_b64=key.public_key_b64,
            algorithm="ES256-DER",
        )

    assert raised.value.reason == "invalid_signature"


def test_signature_from_another_key_is_refused() -> None:
    signer = new_device_key()
    other = new_device_key()
    canonical = canonical_signing_bytes(_claims())

    with pytest.raises(SignatureError):
        verify_heartbeat_signature(
            signature=_sign(signer.private_key, canonical),
            canonical=canonical,
            public_key_b64=other.public_key_b64,
            algorithm="ES256-DER",
        )


def test_whitespace_and_urlsafe_base64_are_refused() -> None:
    key = new_device_key()
    canonical = canonical_signing_bytes(_claims())
    signature = _sign(key.private_key, canonical)
    raw = base64.b64decode(signature, validate=True)
    # Guaranteed to use the URL-safe alphabet rather than relying on the random
    # signature happening to contain a '+' character.
    urlsafe = base64.urlsafe_b64encode(raw).decode("ascii")

    for malformed in (f" {signature}", f"{signature}\n", urlsafe):
        with pytest.raises(SignatureError) as raised:
            decode_signature(malformed)
        assert raised.value.reason in ("malformed_signature", "oversized_signature")


def test_oversized_signature_is_refused_before_crypto() -> None:
    with pytest.raises(SignatureError) as raised:
        decode_signature(base64.b64encode(b"\x00" * 129).decode("ascii"))

    assert raised.value.reason == "oversized_signature"


def test_non_p256_public_key_is_refused() -> None:
    canonical = canonical_signing_bytes(_claims())

    with pytest.raises(SignatureError) as raised:
        verify_heartbeat_signature(
            signature=_sign(new_device_key().private_key, canonical),
            canonical=canonical,
            public_key_b64=p384_spki_b64(),
            algorithm="ES256-DER",
        )

    assert raised.value.reason == "invalid_public_key"


def test_unsupported_algorithm_is_refused() -> None:
    canonical = canonical_signing_bytes(_claims())

    with pytest.raises(SignatureError) as raised:
        verify_heartbeat_signature(
            signature=_sign(new_device_key().private_key, canonical),
            canonical=canonical,
            public_key_b64=new_device_key().public_key_b64,
            algorithm="RS256",
        )

    assert raised.value.reason == "unsupported_algorithm"
