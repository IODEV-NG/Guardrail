"""Random contact-token generation, hashing, encryption, and exposure checks."""

from __future__ import annotations

import base64
import logging

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from app.security.contact_tokens import (
    TokenDecryptionError,
    decrypt_token,
    encrypt_token,
    generate_token,
    invitation_purpose,
    token_hash,
    unsubscribe_purpose,
)
from tests.conftest import (
    access_token_headers,
    invitation_token_for_contact,
    unique_email,
    unsubscribe_token_for_contact,
)

TEST_DB = "postgresql+psycopg://localhost:5432/guardrail_test"
JWT = "test-secret-4f9b2c7d1e8a6350b4c9d2e7f1a8b3c6"


def _settings(key: bytes, previous: bytes | None = None) -> Settings:
    return Settings(
        _env_file=None,
        database_url=TEST_DB,
        jwt_secret=JWT,
        contact_token_encryption_key=base64.b64encode(key).decode("ascii"),
        contact_token_encryption_previous_keys=(
            base64.b64encode(previous).decode("ascii") if previous else None
        ),
    )


def test_tokens_are_random_unique_and_url_safe() -> None:
    tokens = [generate_token() for _ in range(256)]

    assert len(set(tokens)) == 256
    assert all(len(token) >= 43 and token.isascii() for token in tokens)
    assert all(len(token_hash(token)) == 64 for token in tokens)
    assert all(token_hash(token) != token for token in tokens)


def test_encrypted_copy_recovers_only_for_its_purpose() -> None:
    settings = _settings(bytes(range(32)))
    token = generate_token()
    envelope = encrypt_token(
        settings, token, purpose=invitation_purpose("11111111-1111-4111-8111-111111111111")
    )

    assert token not in envelope
    assert (
        decrypt_token(
            settings,
            envelope,
            purpose=invitation_purpose("11111111-1111-4111-8111-111111111111"),
        )
        == token
    )
    with pytest.raises(TokenDecryptionError):
        decrypt_token(
            settings,
            envelope,
            purpose=unsubscribe_purpose("11111111-1111-4111-8111-111111111111"),
        )
    with pytest.raises(TokenDecryptionError):
        decrypt_token(
            settings,
            envelope[:-4] + "AAAA",
            purpose=invitation_purpose("11111111-1111-4111-8111-111111111111"),
        )


def test_wrong_key_and_key_rotation_behavior() -> None:
    old_key = bytes(range(32))
    new_key = bytes(range(32, 64))
    purpose = invitation_purpose("11111111-1111-4111-8111-111111111111")
    token = generate_token()
    old_envelope = encrypt_token(_settings(old_key), token, purpose=purpose)

    with pytest.raises(TokenDecryptionError):
        decrypt_token(_settings(new_key), old_envelope, purpose=purpose)

    rotated = _settings(new_key, previous=old_key)
    assert decrypt_token(rotated, old_envelope, purpose=purpose) == token

    new_envelope = encrypt_token(rotated, token, purpose=purpose)
    with pytest.raises(TokenDecryptionError):
        decrypt_token(_settings(old_key), new_envelope, purpose=purpose)
    assert decrypt_token(rotated, new_envelope, purpose=purpose) == token


def test_invalid_encryption_configuration_fails_closed() -> None:
    with pytest.raises(ValidationError):
        Settings(
            _env_file=None,
            database_url=TEST_DB,
            jwt_secret=JWT,
            contact_token_encryption_key=base64.b64encode(bytes(31)).decode("ascii"),
        )


def test_invitation_token_is_random_hashed_and_worker_recoverable(
    client: TestClient,
    api_settings: Settings,
    db_engine: Engine,
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.INFO)
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "token-test@example.test"},
        headers=headers,
    )
    assert response.status_code == 201
    contact_id = response.json()["contact_id"]
    token = invitation_token_for_contact(api_settings, contact_id)

    with db_engine.connect() as conn:
        contact = conn.execute(
            text(
                "SELECT invite_token_hash FROM accountability_contacts WHERE id = :id"
            ),
            {"id": contact_id},
        ).mappings().one()
        outbox = conn.execute(
            text(
                "SELECT token_ciphertext FROM notification_outbox "
                "WHERE contact_id = :id AND kind = 'invitation'"
            ),
            {"id": contact_id},
        ).mappings().one()
    assert contact["invite_token_hash"] == token_hash(token)
    assert token not in (outbox["token_ciphertext"] or "")
    assert token not in response.text
    assert token not in caplog.text

    accepted = client.post(
        f"/api/v1/accountability/contacts/{contact_id}/accept",
        json={"token": token},
    )
    assert accepted.status_code == 200
    with db_engine.connect() as conn:
        after = conn.execute(
            text(
                "SELECT invite_token_hash, unsubscribe_token_hash "
                "FROM accountability_contacts WHERE id = :id"
            ),
            {"id": contact_id},
        ).mappings().one()
        outbox_after = conn.execute(
            text(
                "SELECT token_ciphertext FROM notification_outbox "
                "WHERE contact_id = :id"
            ),
            {"id": contact_id},
        ).scalars().all()
    assert after["invite_token_hash"] is None
    assert after["unsubscribe_token_hash"] is not None
    assert all(value is None for value in outbox_after)


def test_unsubscribe_token_is_random_hashed_and_single_use(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    accepted = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "unsubscribe@example.test"},
        headers=headers,
    )
    contact_id = accepted.json()["contact_id"]
    invitation = invitation_token_for_contact(api_settings, contact_id)
    assert (
        client.post(
            f"/api/v1/accountability/contacts/{contact_id}/accept",
            json={"token": invitation},
        ).status_code
        == 200
    )
    token = unsubscribe_token_for_contact(api_settings, contact_id)
    with db_engine.connect() as conn:
        row = conn.execute(
            text(
                "SELECT unsubscribe_token_hash, unsubscribe_token_expires_at, "
                "unsubscribe_token_ciphertext FROM accountability_contacts "
                "WHERE id = :id"
            ),
            {"id": contact_id},
        ).mappings().one()
    assert row["unsubscribe_token_hash"] == token_hash(token)
    assert row["unsubscribe_token_expires_at"] is not None
    assert token not in (row["unsubscribe_token_ciphertext"] or "")

    first = client.post("/api/v1/accountability/unsubscribe", json={"token": token})
    second = client.post("/api/v1/accountability/unsubscribe", json={"token": token})

    assert first.status_code == 204
    assert second.status_code == 400
    with db_engine.connect() as conn:
        after = conn.execute(
            text(
                "SELECT verification_status, unsubscribe_token_hash, "
                "unsubscribe_token_ciphertext FROM accountability_contacts "
                "WHERE id = :id"
            ),
            {"id": contact_id},
        ).mappings().one()
    assert after["verification_status"] == "revoked"
    assert after["unsubscribe_token_hash"] is None
    assert after["unsubscribe_token_ciphertext"] is None


def test_expired_unsubscribe_token_is_rejected(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "expired-unsub@example.test"},
        headers=headers,
    )
    contact_id = response.json()["contact_id"]
    token = invitation_token_for_contact(api_settings, contact_id)
    assert (
        client.post(
            f"/api/v1/accountability/contacts/{contact_id}/accept",
            json={"token": token},
        ).status_code
        == 200
    )
    withdrawal = unsubscribe_token_for_contact(api_settings, contact_id)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE accountability_contacts "
                "SET unsubscribe_token_expires_at = now() - interval '1 hour' "
                "WHERE id = :id"
            ),
            {"id": contact_id},
        )

    expired = client.post(
        "/api/v1/accountability/unsubscribe", json={"token": withdrawal}
    )

    assert expired.status_code == 400
    with db_engine.connect() as conn:
        status = conn.execute(
            text(
                "SELECT verification_status FROM accountability_contacts WHERE id = :id"
            ),
            {"id": contact_id},
        ).scalar_one()
    assert status == "accepted"


def test_expired_and_revoked_invitations_are_rejected(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Person", "contact_email": "expired@example.test"},
        headers=headers,
    )
    contact_id = response.json()["contact_id"]
    invitation = invitation_token_for_contact(api_settings, contact_id)
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE accountability_contacts SET invite_expires_at = now() - interval '1 hour' "
                "WHERE id = :id"
            ),
            {"id": contact_id},
        )
    assert (
        client.post(
            f"/api/v1/accountability/contacts/{contact_id}/accept",
            json={"token": invitation},
        ).status_code
        == 400
    )

    fresh = client.post(
        "/api/v1/accountability/contacts",
        json={"contact_name": "Second", "contact_email": "revoked@example.test"},
        headers=headers,
    )
    second_id = fresh.json()["contact_id"]
    second_token = invitation_token_for_contact(api_settings, second_id)
    assert (
        client.post(
            f"/api/v1/accountability/contacts/{second_id}/revoke", headers=headers
        ).status_code
        == 204
    )
    assert (
        client.post(
            f"/api/v1/accountability/contacts/{second_id}/accept",
            json={"token": second_token},
        ).status_code
        == 400
    )
