"""Q-47: the stored policy document is validated before 200 *and* 304.

Immutability is enforced in code and by the unique (device, version) constraint,
but not by the database, so a corrupted row is possible. Serving it as
"unchanged" (304) would hide the corruption from a client that holds a stale
copy; both responses must fail closed instead.
"""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from tests.conftest import (
    access_token_headers,
    enroll_test_device,
    publish_policy,
    unique_email,
)

POLICY = "/api/v1/protection/policy"


def _device(client: TestClient) -> tuple[dict[str, str], dict[str, Any]]:
    headers = access_token_headers(client, unique_email())
    device, _key = enroll_test_device(client, headers)
    return headers, device


def test_corrupted_policy_never_returns_200_or_304(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])

    healthy = client.get(
        POLICY, params={"device_id": device["device_id"]}, headers=headers
    )
    assert healthy.status_code == 200
    etag = healthy.headers["etag"]

    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE protection_policies SET policy_json = CAST(:doc AS jsonb) "
                "WHERE device_id = :id"
            ),
            # `allow` is not an accepted category value: the row is corrupt.
            {"doc": '{"adult_content": "allow"}', "id": device["device_id"]},
        )

    full = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)
    conditional = client.get(
        POLICY,
        params={"device_id": device["device_id"]},
        headers={**headers, "If-None-Match": etag},
    )

    assert full.status_code == 500
    assert conditional.status_code == 500
    assert full.json()["error"]["code"] == "internal_error"
    assert conditional.json()["error"]["code"] == "internal_error"
