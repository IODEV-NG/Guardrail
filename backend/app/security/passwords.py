"""Password hashing: Argon2id with per-hash salt and recorded parameters."""

from __future__ import annotations

from argon2 import PasswordHasher as Argon2PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError
from argon2.low_level import Type

from app.config import Settings


class PasswordHasher:
    """Thin wrapper so hashing parameters always come from configuration.

    Verification never raises: a corrupt or truncated stored hash must produce a
    failed login, not a 500 and certainly not a stack trace in a response.
    """

    def __init__(self, settings: Settings) -> None:
        self._hasher = Argon2PasswordHasher(
            time_cost=settings.argon2_time_cost,
            memory_cost=settings.argon2_memory_cost_kib,
            parallelism=settings.argon2_parallelism,
            hash_len=32,
            salt_len=16,
            type=Type.ID,
        )
        self._dummy_hash: str | None = None

    def hash(self, password: str) -> str:
        return self._hasher.hash(password)

    def verify(self, encoded_hash: str, password: str) -> bool:
        if not encoded_hash:
            return False
        try:
            return bool(self._hasher.verify(encoded_hash, password))
        except (VerificationError, InvalidHashError):
            return False
        except Exception:  # noqa: BLE001 - defensive: verification must never raise
            return False

    def needs_rehash(self, encoded_hash: str) -> bool:
        try:
            return bool(self._hasher.check_needs_rehash(encoded_hash))
        except (InvalidHashError, VerificationError):
            return True

    def verify_dummy(self, password: str) -> None:
        """Spend the same work as a real verification when no account exists.

        Without this, a missing account returns far faster than a wrong
        password, which is itself an account-enumeration oracle.
        """
        self.verify(self._dummy_hash_value(), password)

    def _dummy_hash_value(self) -> str:
        if self._dummy_hash is None:
            self._dummy_hash = self._hasher.hash("guardrail-timing-equalisation-dummy")
        return self._dummy_hash
