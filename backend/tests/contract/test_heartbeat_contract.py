"""Wire contract for heartbeat and status (M6).

These tests pin what a client may rely on: exact response keys, stable error
codes, no key material, no signature, and no payload digest in any body.
"""

from __future__ import annotations

import uuid
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from tests.conftest import (
    access_token_headers,
    canonical_timestamp,
    enroll_test_device,
    signed_heartbeat,
    unique_email,
)

HEARTBEAT = "/api/v1/protection/heartbeat"
STATUS = "/api/v1/protection/status"

HEARTBEAT_KEYS = {
    "device_id",
    "protection_state",
    "policy_version",
    "sequence",
    "last_heartbeat_at",
    "duplicate",
}
STATUS_KEYS = {
    "device_id",
    "protection_state",
    "last_heartbeat_at",
    "heartbeat_age_seconds",
    "policy_version",
    "policy_version_latest",
    "evaluated_at",
}


def _setup(client: TestClient) -> tuple[dict[str, str], dict[str, Any], Any]:
    headers = access_token_headers(client, unique_email())
    device, key = enroll_test_device(client, headers)
    return headers, device, key


def test_heartbeat_response_shape(client: TestClient) -> None:
    headers, device, key = _setup(client)

    response = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )

    assert response.status_code == 200
    assert set(response.json()) == HEARTBEAT_KEYS
    assert "signature" not in response.text
    assert "digest" not in response.text


def test_status_response_shape(client: TestClient) -> None:
    headers, device, _key = _setup(client)

    response = client.get(STATUS, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 200
    assert set(response.json()) == STATUS_KEYS


@pytest.mark.parametrize(
    ("case", "expected_code"),
    [
        ("missing_token", "invalid_token"),
        ("bad_signature", "invalid_signature"),
        ("foreign_device", "device_not_found"),
    ],
)
def test_stable_error_codes(
    client: TestClient, case: str, expected_code: str
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    if case == "bad_signature":
        body["signature"] = "AAAA"
    if case == "foreign_device":
        headers = access_token_headers(client, unique_email())
    if case == "missing_token":
        headers = {}

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.json()["error"]["code"] == expected_code
    assert set(response.json()["error"]) <= {"code", "message", "fields"}


def test_sequence_errors_have_distinct_codes(
    client: TestClient,
) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=2)
    assert client.post(HEARTBEAT, json=body, headers=headers).status_code == 200

    replay = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )
    conflict = client.post(
        HEARTBEAT,
        json=signed_heartbeat(device, key, sequence=2, protection_state="disabled"),
        headers=headers,
    )
    timestamp = client.post(
        HEARTBEAT,
        json=signed_heartbeat(
            device,
            key,
            sequence=3,
            timestamp="2020-01-01T00:00:00Z",
        ),
        headers=headers,
    )

    assert replay.json()["error"]["code"] == "sequence_replayed"
    assert conflict.json()["error"]["code"] == "sequence_conflict"
    assert timestamp.json()["error"]["code"] == "timestamp_out_of_window"
    assert replay.status_code == conflict.status_code == timestamp.status_code == 409


def test_validation_error_reports_field_names_only(client: TestClient) -> None:
    headers, _device, _key = _setup(client)

    response = client.post(
        HEARTBEAT,
        json={"device_id": "definitely-not-a-uuid", "sequence": 1},
        headers=headers,
    )

    assert response.status_code == 422
    error = response.json()["error"]
    assert error["code"] == "validation_error"
    assert "device_id" in error["fields"]
    # The offending input is never echoed.
    assert "definitely-not-a-uuid" not in response.text


def test_rate_limit_contract(
    api_settings: Settings, redis_available: str
) -> None:
    limited = api_settings.model_copy(update={"heartbeat_rate_limit_per_device": 1})
    with TestClient(create_app(limited)) as client:
        headers, device, key = _setup(client)
        client.post(
            HEARTBEAT,
            json=signed_heartbeat(device, key, sequence=1),
            headers=headers,
        )
        response = client.post(
            HEARTBEAT,
            json=signed_heartbeat(device, key, sequence=2),
            headers=headers,
        )

    assert response.status_code == 429
    assert response.json()["error"]["code"] == "rate_limited"
    assert response.headers["retry-after"] == "60"


def test_no_key_material_or_digest_is_ever_returned(
    client: TestClient, db_engine: Any
) -> None:
    headers, device, key = _setup(client)
    accepted = client.post(
        HEARTBEAT, json=signed_heartbeat(device, key, sequence=1), headers=headers
    )
    status = client.get(STATUS, params={"device_id": device["device_id"]}, headers=headers)

    for response in (accepted, status):
        body = response.text
        assert key.public_key_b64 not in body
        assert "last_heartbeat_digest" not in body
        assert str(device["key_id"]) not in body


def test_malformed_device_id_is_422_on_status(client: TestClient) -> None:
    headers, _device, _key = _setup(client)

    response = client.get(
        STATUS, params={"device_id": str(uuid.uuid4()) + "x"}, headers=headers
    )

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


def test_timestamp_schema_is_strict_over_http(client: TestClient) -> None:
    headers, device, key = _setup(client)
    body = signed_heartbeat(device, key, sequence=1)
    body["timestamp"] = canonical_timestamp().replace("Z", "+00:00")

    response = client.post(HEARTBEAT, json=body, headers=headers)

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"
