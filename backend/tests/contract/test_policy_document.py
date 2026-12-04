"""Contract tests for the policy wire document (M5).

The field **names** are the specification's §6.4 names. Value types follow the
recovered reading (correction X6) and remain REQUIRES VALIDATION against the PDF:
the extracted value list was column-scrambled. If a type here is wrong, this file
is where the correction is pinned.
"""

from __future__ import annotations

import re
import uuid
from datetime import datetime
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.schemas.policy import (
    PolicyValidationError,
    document_hash,
    if_none_match_satisfies,
    make_etag,
    validate_document,
)
from tests.conftest import (
    access_token_headers,
    new_p256_spki_b64,
    policy_document,
    publish_policy,
    unique_email,
)

POLICY = "/api/v1/protection/policy"
DEVICES = "/api/v1/devices"

# Exactly the §6.4 field set, in document order.
EXPECTED_FIELDS = {
    "policy_version",
    "adult_content",
    "adult_ads",
    "safe_search",
    "youtube_restricted_mode",
    "known_proxies",
    "custom_allowlist",
    "custom_blocklist",
    "fail_mode",
    "updated_at",
}


def _published_policy(
    client: TestClient, settings: Settings
) -> tuple[dict[str, str], dict[str, Any], dict[str, Any]]:
    headers = access_token_headers(client, unique_email())
    device = client.post(
        f"{DEVICES}/register",
        json={
            "device_name": "Contract",
            "platform": "ios",
            "enrollment_mode": "consumer",
            "algorithm": "ES256-DER",
            "public_key": new_p256_spki_b64(),
        },
        headers=headers,
    ).json()
    publish_policy(settings, device["device_id"])
    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)
    assert response.status_code == 200, response.text
    return headers, device, response.json()


def test_response_field_set_is_exactly_the_specified_document(
    client: TestClient, api_settings: Settings
) -> None:
    _headers, _device, body = _published_policy(client, api_settings)

    assert set(body) == EXPECTED_FIELDS
    # No server internals leak into the document.
    for forbidden in ("device_id", "key_id", "id", "created_at", "schema_version"):
        assert forbidden not in body


def test_recovered_value_types(
    client: TestClient, api_settings: Settings
) -> None:
    _headers, _device, body = _published_policy(client, api_settings)

    assert isinstance(body["policy_version"], int)
    assert body["adult_content"] == "block"
    assert body["adult_ads"] == "block"
    assert isinstance(body["safe_search"], bool)
    assert isinstance(body["youtube_restricted_mode"], bool)
    assert isinstance(body["known_proxies"], bool)
    assert body["custom_allowlist"] == []
    assert body["custom_blocklist"] == []
    assert body["fail_mode"] == "fail_closed_when_enforced"
    # RFC 3339 UTC, parseable rather than a bare string.
    published = datetime.fromisoformat(body["updated_at"])
    assert published.tzinfo is not None


def test_etag_format_is_strong_and_device_scoped(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device, _body = _published_policy(client, api_settings)

    etag = client.get(
        POLICY, params={"device_id": device["device_id"]}, headers=headers
    ).headers["etag"]

    assert re.fullmatch(rf'"{device["device_id"]}-v\d+"', etag), etag
    assert not etag.startswith("W/")
    assert make_etag(uuid.UUID(device["device_id"]), 1) == etag
    assert make_etag(uuid.UUID(device["device_id"]), 2) != etag


def test_error_envelope_is_stable(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())

    unknown = client.get(POLICY, params={"device_id": str(uuid.uuid4())}, headers=headers)
    malformed = client.get(POLICY, params={"device_id": "nope"}, headers=headers)

    assert set(unknown.json()) == {"error"}
    assert set(unknown.json()["error"]) == {"code", "message"}
    assert unknown.json()["error"]["code"] == "device_not_found"
    assert unknown.json()["error"]["message"] == "Device not found."
    assert malformed.status_code == 422
    assert malformed.json()["error"]["code"] == "validation_error"


def test_strict_schema_rejects_unknown_fields() -> None:
    with pytest.raises(PolicyValidationError) as raised:
        validate_document({**policy_document(), "allow_everything": True})

    assert raised.value.reason == "unknown_field"


def test_strict_schema_rejects_domain_lists() -> None:
    """Q-28: no domain list is stored until a privacy decision is recorded."""
    for field in ("custom_allowlist", "custom_blocklist"):
        with pytest.raises(PolicyValidationError) as raised:
            validate_document(policy_document(**{field: ["example.com"]}))
        assert raised.value.reason == "domain_list_not_permitted"


def test_strict_schema_rejects_unconfirmed_category_values() -> None:
    """X6 recovered only "block"; anything else is an unconfirmed contract."""
    with pytest.raises(PolicyValidationError) as raised:
        validate_document(policy_document(adult_content="allow"))

    assert raised.value.reason == "invalid_document"


def test_document_hash_ignores_key_order() -> None:
    document = policy_document()
    reordered = dict(reversed(list(document.items())))

    assert document_hash(document) == document_hash(reordered)


def test_if_none_match_accepts_weak_and_list_forms() -> None:
    etag = make_etag(uuid.uuid4(), 4)

    assert if_none_match_satisfies(etag, etag) is True
    assert if_none_match_satisfies(f"W/{etag}", etag) is True
    assert if_none_match_satisfies(f'"other-v1", {etag}', etag) is True
    assert if_none_match_satisfies("*", etag) is True
    assert if_none_match_satisfies('"other-v1"', etag) is False
    assert if_none_match_satisfies(None, etag) is False
    assert if_none_match_satisfies("", etag) is False
