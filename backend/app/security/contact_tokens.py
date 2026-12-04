"""Cryptographically random invitation and unsubscribe tokens.

Raw invitation and unsubscribe tokens are 32 random bytes. Only SHA-256 hashes
are used for verification. Where the delivery worker must reproduce a link, the
raw token is stored in an authenticated-encrypted envelope (AES-256-GCM) under a
dedicated contact-token key, never under the JWT signing secret. The envelope is
bound to its purpose and contact id, so ciphertext cannot be moved between
contacts or token types.

Key rotation: new envelopes use the current key; decryption accepts the current
key and any key in ``CONTACT_TOKEN_ENCRYPTION_PREVIOUS_KEYS``. Unknown keys and
tampered envelopes fail closed with :class:`TokenDecryptionError`.
"""

from __future__ import annotations

import base64
import hashlib
import os
import secrets
from uuid import UUID

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from app.config import Settings, _decode_contact_key

TOKEN_BYTES = 32
_ENVELOPE_VERSION = "v1"


class TokenDecryptionError(Exception):
    """The encrypted token cannot be recovered safely; do not send plaintext."""


def generate_token() -> str:
    """A fresh 32-byte bearer token, URL-safe and unguessable."""
    return secrets.token_urlsafe(TOKEN_BYTES)


def token_hash(token: str) -> str:
    # UTF-8 keeps malformed non-ASCII input as a normal hash miss instead of a
    # 500 from an ASCII encode at an unauthenticated boundary.
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _purpose(value: str) -> bytes:
    return value.encode("utf-8")


def _keys(settings: Settings) -> list[bytes]:
    keys = [_decode_contact_key(settings.contact_token_encryption_key.get_secret_value())]
    if settings.contact_token_encryption_previous_keys is not None:
        for raw in settings.contact_token_encryption_previous_keys.get_secret_value().split(","):
            if raw.strip():
                keys.append(_decode_contact_key(raw.strip()))
    # Keep the first occurrence of a rotated key; deterministic selection is
    # important if an operator temporarily lists the same key twice.
    unique: list[bytes] = []
    for key in keys:
        if key not in unique:
            unique.append(key)
    return unique


def _key_id(key: bytes) -> str:
    return hashlib.sha256(key).hexdigest()[:16]


def _b64(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _unb64(value: str) -> bytes:
    padded = value + "=" * ((4 - len(value) % 4) % 4)
    return base64.urlsafe_b64decode(padded)


def encrypt_token(settings: Settings, token: str, *, purpose: str) -> str:
    """Encrypt a raw token for temporary worker recovery.

    ``purpose`` must bind the token type and owning contact, for example
    ``invitation:<contact_uuid>`` or ``unsubscribe:<contact_uuid>``.
    """
    key = _keys(settings)[0]
    nonce = os.urandom(12)
    ciphertext = AESGCM(key).encrypt(nonce, token.encode("ascii"), _purpose(purpose))
    return (
        f"{_ENVELOPE_VERSION}.{_key_id(key)}."
        f"{_b64(nonce)}.{_b64(ciphertext)}"
    )


def decrypt_token(settings: Settings, envelope: str, *, purpose: str) -> str:
    """Recover a token, or raise without leaking key/token details."""
    try:
        version, key_id, nonce_raw, ciphertext_raw = envelope.split(".")
        if version != _ENVELOPE_VERSION:
            raise ValueError("unsupported envelope version")
        nonce = _unb64(nonce_raw)
        ciphertext = _unb64(ciphertext_raw)
    except Exception as exc:  # noqa: BLE001 - malformed stored material
        raise TokenDecryptionError("malformed token envelope") from exc

    for key in _keys(settings):
        if _key_id(key) != key_id:
            continue
        try:
            plaintext = AESGCM(key).decrypt(nonce, ciphertext, _purpose(purpose))
        except (InvalidTag, ValueError) as exc:
            raise TokenDecryptionError("token authentication failed") from exc
        try:
            return plaintext.decode("ascii")
        except UnicodeDecodeError as exc:
            raise TokenDecryptionError("token is not ASCII") from exc
    raise TokenDecryptionError("token encryption key is unavailable")


def invitation_purpose(contact_id: UUID) -> str:
    return f"invitation:{contact_id}"


def unsubscribe_purpose(contact_id: UUID) -> str:
    return f"unsubscribe:{contact_id}"
