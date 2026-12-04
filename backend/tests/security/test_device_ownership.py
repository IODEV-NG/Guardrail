"""Device authorization, key substitution, and credential hygiene."""

from __future__ import annotations

import logging
import uuid

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text

from app.config import Settings
from tests.conftest import (
    STRONG_PASSWORD,
    access_token_headers,
    new_p256_spki_b64,
    rsa_spki_b64,
    unique_email,
)

REGISTER = "/api/v1/devices/register"
DEVICES = "/api/v1/devices"


def _body(public_key: str | None = None, **overrides: object) -> dict[str, object]:
    body: dict[str, object] = {
        "device_name": "Pixel 8",
        "platform": "android",
        "os_version": "15",
        "app_version": "1.0.0",
        "enrollment_mode": "consumer",
        "algorithm": "ES256-DER",
        "public_key": public_key or new_p256_spki_b64(),
    }
    body.update(overrides)
    return body


def test_enrollment_requires_authentication(client: TestClient) -> None:
    response = client.post(REGISTER, json=_body())

    assert response.status_code == 401
    assert response.headers["www-authenticate"].startswith("Bearer")


def test_listing_requires_authentication(client: TestClient) -> None:
    assert client.get(DEVICES).status_code == 401


def test_expired_token_cannot_enroll(client: TestClient, api_settings: Settings) -> None:
    from datetime import UTC, datetime, timedelta

    from app.security.tokens import issue_access_token

    stale = issue_access_token(
        uuid.uuid4(), api_settings, now=datetime.now(UTC) - timedelta(hours=2)
    )

    response = client.post(
        REGISTER, json=_body(), headers={"Authorization": f"Bearer {stale}"}
    )

    assert response.status_code == 401


def test_client_supplied_user_id_is_rejected(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.post(
        REGISTER, json=_body(user_id=str(uuid.uuid4())), headers=headers
    )

    assert response.status_code == 422


def test_body_device_id_cannot_select_an_existing_device(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.post(
        REGISTER, json=_body(device_id=str(uuid.uuid4())), headers=headers
    )

    assert response.status_code == 422


def test_cross_account_device_detail_is_404(client: TestClient) -> None:
    headers_a = access_token_headers(client, unique_email())
    headers_b = access_token_headers(client, unique_email())
    created = client.post(REGISTER, json=_body(), headers=headers_a).json()

    response = client.get(f"{DEVICES}/{created['device_id']}", headers=headers_b)

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "device_not_found"


def test_cross_account_revocation_is_404(client: TestClient) -> None:
    headers_a = access_token_headers(client, unique_email())
    headers_b = access_token_headers(client, unique_email())
    created = client.post(REGISTER, json=_body(), headers=headers_a).json()

    response = client.delete(f"{DEVICES}/{created['device_id']}", headers=headers_b)

    assert response.status_code == 404


def test_unknown_device_is_404_and_indistinguishable(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    unknown = client.get(f"{DEVICES}/{uuid.uuid4()}", headers=headers)

    assert unknown.status_code == 404
    assert unknown.json()["error"]["message"] == "Device not found."


def test_key_cannot_be_registered_by_another_account(client: TestClient) -> None:
    key = new_p256_spki_b64()
    owner_headers = access_token_headers(client, unique_email())
    other_headers = access_token_headers(client, unique_email())

    assert client.post(REGISTER, json=_body(key), headers=owner_headers).status_code == 201
    conflict = client.post(REGISTER, json=_body(key), headers=other_headers)

    assert conflict.status_code == 409
    assert conflict.json()["error"]["code"] == "key_already_registered"
    # The message must not disclose whose key it is.
    assert "account" not in conflict.json()["error"]["message"].lower().replace(
        "registered", ""
    )


def test_revoked_key_cannot_be_registered_again(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())
    key = new_p256_spki_b64()
    created = client.post(REGISTER, json=_body(key), headers=headers).json()
    client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    retry = client.post(REGISTER, json=_body(key), headers=headers)

    assert retry.status_code == 409
    assert retry.json()["error"]["code"] == "key_already_registered"


def test_rsa_key_is_refused(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.post(REGISTER, json=_body(rsa_spki_b64()), headers=headers)

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "unsupported_algorithm"


def test_jose_es256_algorithm_label_is_refused(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.post(
        REGISTER, json=_body(algorithm="ES256"), headers=headers
    )

    assert response.status_code == 422


def test_managed_enrollment_mode_is_not_supported(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.post(
        REGISTER, json=_body(enrollment_mode="managed"), headers=headers
    )

    assert response.status_code == 422


def test_private_key_material_is_refused_without_echo(client: TestClient) -> None:
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import ec

    pem = (
        ec.generate_private_key(ec.SECP256R1())
        .private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        )
        .decode()
    )
    headers = access_token_headers(client, unique_email())

    response = client.post(REGISTER, json=_body(public_key=pem), headers=headers)

    assert response.status_code == 422
    assert "PRIVATE KEY" not in response.text
    assert "-----BEGIN" not in response.text


def test_no_key_material_in_logs(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    key = new_p256_spki_b64()
    headers = access_token_headers(client, unique_email())
    caplog.set_level(logging.DEBUG)

    response = client.post(REGISTER, json=_body(key), headers=headers)
    assert response.status_code == 201
    client.get(DEVICES, headers=headers)

    assert key not in caplog.text
    assert key[:40] not in caplog.text


def test_enrollment_is_rate_limited(client: TestClient, redis_available: str) -> None:
    headers = access_token_headers(client, unique_email())

    responses = [client.post(REGISTER, json=_body(), headers=headers) for _ in range(11)]

    statuses = [response.status_code for response in responses]
    assert 429 in statuses, statuses
    limited = next(r for r in responses if r.status_code == 429)
    assert limited.json()["error"]["code"] == "rate_limited"
    assert int(limited.headers["retry-after"]) > 0


def test_password_is_not_needed_after_login(client: TestClient) -> None:
    """Sanity: device routes accept a bearer token only, never credentials in-body."""
    headers = access_token_headers(client, unique_email())

    response = client.post(
        REGISTER,
        json=_body(password=STRONG_PASSWORD),
        headers=headers,
    )

    assert response.status_code == 422


# --- Security-review regression coverage ---------------------------------


def test_malformed_device_id_is_a_validation_error(client: TestClient) -> None:
    """A non-UUID path segment fails schema validation, before ownership lookup."""
    headers = access_token_headers(client, unique_email())

    response = client.get(f"{DEVICES}/not-a-uuid", headers=headers)

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


def test_unknown_well_formed_device_id_is_404(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    response = client.get(f"{DEVICES}/{uuid.uuid4()}", headers=headers)

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "device_not_found"


def test_idempotent_retry_returns_the_matched_key_not_the_latest(
    client: TestClient, db_engine: object
) -> None:
    """SEC-M4-03: the retry answers with the key that matched, not `latest`."""
    email = unique_email()
    headers = access_token_headers(client, email)
    key = new_p256_spki_b64()
    created = client.post(REGISTER, json=_body(key), headers=headers).json()

    # Simulate the post-rotation shape: a second key row for the same device.
    with db_engine.begin() as conn:  # type: ignore[attr-defined]
        conn.execute(
            text(
                "INSERT INTO device_keys "
                "(key_id, device_id, algorithm, public_key, created_at) "
                "VALUES (:key_id, :device_id, 'ES256-DER', :public_key, "
                "now() + interval '1 minute')"
            ),
            {
                "key_id": uuid.uuid4(),
                "device_id": created["device_id"],
                "public_key": new_p256_spki_b64(),
            },
        )

    retry = client.post(REGISTER, json=_body(key), headers=headers)
    detail = client.get(f"{DEVICES}/{created['device_id']}", headers=headers)

    assert retry.status_code == 200
    assert retry.json()["key_id"] == created["key_id"]
    # Detail still reports the newest key: the two questions stay distinct.
    assert detail.json()["key_id"] != created["key_id"]


def test_key_level_revocation_disqualifies_idempotent_retry(
    client: TestClient, db_engine: object
) -> None:
    """An active device with a revoked key is not an active enrollment."""
    headers = access_token_headers(client, unique_email())
    key = new_p256_spki_b64()
    created = client.post(REGISTER, json=_body(key), headers=headers).json()

    with db_engine.begin() as conn:  # type: ignore[attr-defined]
        conn.execute(
            text("UPDATE device_keys SET revoked_at = now() WHERE key_id = :key_id"),
            {"key_id": created["key_id"]},
        )

    retry = client.post(REGISTER, json=_body(key), headers=headers)

    assert retry.status_code == 409
    assert retry.json()["error"]["code"] == "key_already_registered"
    # The device itself was never revoked: this was decided on the key.
    detail = client.get(f"{DEVICES}/{created['device_id']}", headers=headers)
    assert detail.json()["status"] == "active"
