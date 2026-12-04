"""Argon2id password hashing: parameters, verification, rehash policy."""

from __future__ import annotations

import pytest

from app.config import Settings
from app.security.passwords import PasswordHasher
from tests.conftest import TEST_CONTACT_TOKEN_KEY

PASSWORD = "correct-horse-battery-staple-42"


def make_hasher(**overrides: object) -> PasswordHasher:
    settings = Settings(
        _env_file=None,
        database_url="postgresql+psycopg://localhost:5432/guardrail_test",
        jwt_secret="unit-test-secret-9a1c4e7b2d5f80316b9e2a4c7d0f3582",
        contact_token_encryption_key=TEST_CONTACT_TOKEN_KEY,
        **overrides,
    )
    return PasswordHasher(settings)


@pytest.fixture(scope="module")
def hasher() -> PasswordHasher:
    return make_hasher()


def test_hash_is_argon2id_with_approved_parameters(hasher: PasswordHasher) -> None:
    encoded = hasher.hash(PASSWORD)

    assert encoded.startswith("$argon2id$")
    # t=3, m=64 MiB, p=4 (docs/security.md §2, phase-1-plan §6).
    assert "m=65536,t=3,p=4" in encoded


def test_hash_contains_no_plaintext(hasher: PasswordHasher) -> None:
    assert PASSWORD not in hasher.hash(PASSWORD)


def test_same_password_hashes_differently(hasher: PasswordHasher) -> None:
    # Per-hash salt: identical passwords must not collide at rest.
    assert hasher.hash(PASSWORD) != hasher.hash(PASSWORD)


def test_verify_accepts_correct_password(hasher: PasswordHasher) -> None:
    assert hasher.verify(hasher.hash(PASSWORD), PASSWORD) is True


def test_verify_rejects_wrong_password(hasher: PasswordHasher) -> None:
    assert hasher.verify(hasher.hash(PASSWORD), PASSWORD + "x") is False


@pytest.mark.parametrize("malformed", ["", "not-a-hash", "$argon2id$broken"])
def test_verify_returns_false_for_malformed_hash(hasher: PasswordHasher, malformed: str) -> None:
    # A corrupt stored hash must never raise into a 500 or leak details.
    assert hasher.verify(malformed, PASSWORD) is False


def test_needs_rehash_is_false_for_current_parameters(hasher: PasswordHasher) -> None:
    assert hasher.needs_rehash(hasher.hash(PASSWORD)) is False


def test_needs_rehash_is_true_when_parameters_weakened() -> None:
    strong = make_hasher().hash(PASSWORD)
    weak = make_hasher(argon2_time_cost=1, argon2_memory_cost_kib=8192, argon2_parallelism=1)

    assert weak.needs_rehash(strong) is True


def test_dummy_verification_runs_without_raising(hasher: PasswordHasher) -> None:
    # Used to equalise login timing when the account does not exist.
    hasher.verify_dummy(PASSWORD)
