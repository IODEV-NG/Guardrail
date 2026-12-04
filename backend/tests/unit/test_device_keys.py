"""ES256-DER public-key validation and canonicalisation.

This contract is project-specific: ECDSA P-256, base64(SPKI DER). It is not the
JOSE ES256 signature format, and M4 verifies no signature.
"""

from __future__ import annotations

import base64

import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

from app.config import Settings
from app.security.device_keys import DeviceKeyError, validate_public_key
from tests.conftest import (
    TEST_CONTACT_TOKEN_KEY,
    ed25519_spki_b64,
    new_p256_spki_b64,
    p384_spki_b64,
    rsa_spki_b64,
)


@pytest.fixture(scope="module")
def settings() -> Settings:
    return Settings(
        _env_file=None,
        database_url="postgresql+psycopg://localhost:5432/guardrail_test",
        jwt_secret="unit-test-secret-9a1c4e7b2d5f80316b9e2a4c7d0f3582",
        contact_token_encryption_key=TEST_CONTACT_TOKEN_KEY,
    )


def test_valid_p256_spki_is_accepted(settings: Settings) -> None:
    validated = validate_public_key(new_p256_spki_b64(), settings)

    assert validated.algorithm == "ES256-DER"
    assert validated.spki_der.startswith(b"0")  # DER SEQUENCE
    assert validated.canonical_base64


def test_canonical_form_round_trips(settings: Settings) -> None:
    raw = new_p256_spki_b64()
    first = validate_public_key(raw, settings)

    # Re-serialising the parsed key must reproduce the stored form exactly.
    reloaded = serialization.load_der_public_key(first.spki_der)
    reserialised = reloaded.public_bytes(  # type: ignore[union-attr]
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )

    assert reserialised == first.spki_der
    assert validate_public_key(first.canonical_base64, settings).canonical_base64 == (
        first.canonical_base64
    )


def test_canonical_form_is_the_parsed_key_not_the_submitted_bytes(settings: Settings) -> None:
    key = ec.generate_private_key(ec.SECP256R1())
    der = key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
    )

    validated = validate_public_key(base64.b64encode(der).decode(), settings)

    assert validated.canonical_base64 == base64.b64encode(validated.spki_der).decode()


@pytest.mark.parametrize(
    "candidate, reason",
    [
        ("!!!not-base64!!!", "invalid_base64"),
        ("", "invalid_public_key"),
        (base64.b64encode(b"not a public key").decode(), "invalid_public_key"),
    ],
)
def test_malformed_input_is_rejected(
    settings: Settings, candidate: str, reason: str
) -> None:
    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(candidate, settings)

    assert excinfo.value.reason in {reason, "invalid_public_key"}


def test_oversized_key_is_rejected_before_parsing(settings: Settings) -> None:
    oversized = base64.b64encode(b"\x00" * (settings.device_key_max_bytes + 1)).decode()

    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(oversized, settings)

    assert excinfo.value.reason == "oversized_key"


def test_padding_stripped_base64_is_rejected(settings: Settings) -> None:
    # Strictness matters: non-canonical input must not be silently repaired.
    candidate = new_p256_spki_b64().rstrip("=")

    with pytest.raises(DeviceKeyError):
        validate_public_key(candidate, settings)


def test_embedded_whitespace_is_rejected(settings: Settings) -> None:
    candidate = new_p256_spki_b64()

    with pytest.raises(DeviceKeyError):
        validate_public_key(f" {candidate}\n", settings)


def test_rsa_key_is_rejected(settings: Settings) -> None:
    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(rsa_spki_b64(), settings)

    assert excinfo.value.reason == "unsupported_key_type"


def test_ed25519_key_is_rejected(settings: Settings) -> None:
    # ADR-0004: Ed25519 availability is not assumed, so it is not accepted.
    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(ed25519_spki_b64(), settings)

    assert excinfo.value.reason == "unsupported_key_type"


def test_wrong_curve_p384_is_rejected(settings: Settings) -> None:
    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(p384_spki_b64(), settings)

    assert excinfo.value.reason == "unsupported_curve"


def test_private_key_pem_is_rejected(settings: Settings) -> None:
    pem = (
        ec.generate_private_key(ec.SECP256R1())
        .private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        )
        .decode()
    )

    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(pem, settings)

    assert excinfo.value.reason == "private_key_material"


def test_unsupported_algorithm_is_rejected(settings: Settings) -> None:
    # `ES256` is the JOSE signature format, not this key-encoding contract.
    with pytest.raises(DeviceKeyError) as excinfo:
        validate_public_key(new_p256_spki_b64(), settings, algorithm="ES256")

    assert excinfo.value.reason == "unsupported_algorithm"
