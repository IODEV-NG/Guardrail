"""PO-04 descriptor on the authenticated policy response (M5.4, DT-01..DT-28).

The catalog maps a policy version to the descriptor of its signed container.
These tests use the committed synthetic corpus's descriptor; no real host is
contacted and no real list is involved.
"""

from __future__ import annotations

import json
from collections.abc import Iterator
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from app.policy_artifacts.descriptor import ArtifactCatalog, CatalogError, check_artifact_url
from tests.conftest import (
    access_token_headers,
    new_p256_spki_b64,
    policy_document,
    publish_policy,
    unique_email,
)

POLICY = "/api/v1/protection/policy"
ROOT = Path(__file__).resolve().parents[3]
VECTORS = json.loads(
    (ROOT / "android/core/policy/src/test/resources/grdpol/vectors.json").read_text()
)
DESCRIPTOR: dict[str, Any] = VECTORS["valid"]["descriptor"]
HOST = "artifacts.example.invalid"


def _catalog(tmp_path: Path, entries: list[dict[str, Any]]) -> Path:
    path = tmp_path / "catalog.json"
    path.write_text(json.dumps({"schema_version": 1, "entries": entries}))
    return path


@pytest.fixture
def artifact_client(api_settings: Settings, tmp_path: Path) -> Iterator[TestClient]:
    path = _catalog(tmp_path, [{"policy_version": 1, "descriptor": DESCRIPTOR}])
    settings = api_settings.model_copy(
        update={
            "policy_artifact_catalog_path": str(path),
            "policy_artifact_allowed_hosts": [HOST],
        }
    )
    with TestClient(create_app(settings)) as client:
        yield client


def _enrolled(client: TestClient) -> tuple[dict[str, str], str]:
    headers = access_token_headers(client, unique_email())
    response = client.post(
        "/api/v1/devices/register",
        json={
            "device_name": "Pixel 8",
            "platform": "android",
            "os_version": "15",
            "app_version": "1.0.0",
            "enrollment_mode": "consumer",
            "algorithm": "ES256-DER",
            "public_key": new_p256_spki_b64(),
        },
        headers=headers,
    )
    assert response.status_code == 201, response.text
    return headers, response.json()["device_id"]


def test_mapped_version_carries_descriptor_and_digest_scoped_etag(
    artifact_client: TestClient, api_settings: Settings
) -> None:
    headers, device_id = _enrolled(artifact_client)
    publish_policy(api_settings, device_id)

    response = artifact_client.get(POLICY, params={"device_id": device_id}, headers=headers)

    assert response.status_code == 200, response.text
    assert response.json()["artifact"] == DESCRIPTOR
    etag = response.headers["etag"]
    assert etag == f'"{device_id}-v1-a{DESCRIPTOR["sha256"][:16]}"'
    # DT-13: a validator cached before the descriptor existed is not a 304.
    stale = artifact_client.get(
        POLICY,
        params={"device_id": device_id},
        headers={**headers, "If-None-Match": f'"{device_id}-v1"'},
    )
    assert stale.status_code == 200
    fresh = artifact_client.get(
        POLICY, params={"device_id": device_id}, headers={**headers, "If-None-Match": etag}
    )
    assert fresh.status_code == 304


def test_unmapped_version_omits_descriptor(
    artifact_client: TestClient, api_settings: Settings
) -> None:
    headers, device_id = _enrolled(artifact_client)
    publish_policy(api_settings, device_id)
    publish_policy(api_settings, device_id, policy_document(safe_search=False))  # version 2

    response = artifact_client.get(POLICY, params={"device_id": device_id}, headers=headers)

    assert response.status_code == 200
    assert "artifact" not in response.json()  # DT-01: absent, never null or a default
    assert response.headers["etag"] == f'"{device_id}-v2"'


def test_no_catalog_keeps_pre_m54_response(client: TestClient, api_settings: Settings) -> None:
    headers, device_id = _enrolled(client)
    publish_policy(api_settings, device_id)
    response = client.get(POLICY, params={"device_id": device_id}, headers=headers)
    assert "artifact" not in response.json()


def test_descriptor_missing_required_category_is_withheld(
    api_settings: Settings, tmp_path: Path
) -> None:
    partial = {**DESCRIPTOR, "categories": ["malware_phishing"]}
    path = _catalog(tmp_path, [{"policy_version": 1, "descriptor": partial}])
    settings = api_settings.model_copy(
        update={"policy_artifact_catalog_path": str(path),
                "policy_artifact_allowed_hosts": [HOST]}
    )
    with TestClient(create_app(settings)) as client:
        headers, device_id = _enrolled(client)
        publish_policy(api_settings, device_id)
        response = client.get(POLICY, params={"device_id": device_id}, headers=headers)
    assert response.status_code == 200
    assert "artifact" not in response.json()


@pytest.mark.parametrize(
    ("url", "reason"),
    [
        ("http://artifacts.example.invalid/p.grdpol", "url_scheme"),
        ("https://user@artifacts.example.invalid/p.grdpol", "url_userinfo"),
        ("https://artifacts.example.invalid/p.grdpol?device=1", "url_query"),
        ("https://artifacts.example.invalid/p.grdpol#x", "url_query"),
        ("https://203.0.113.7/p.grdpol", "url_ip_literal"),
        ("https://[2001:db8::1]/p.grdpol", "url_ip_literal"),
        ("https://other.example.invalid/p.grdpol", "url_host"),
        ("https://artifacts.example.invalid:8443/p.grdpol", "url_port"),
    ],
)
def test_url_rules(url: str, reason: str) -> None:
    with pytest.raises(CatalogError) as excinfo:
        check_artifact_url(url, [HOST])
    assert excinfo.value.reason == reason


@pytest.mark.parametrize(
    ("mutation", "reason"),
    [
        ({"extra": 1}, "catalog_descriptor"),  # DT-25
        ({"categories": ["adult_content", "adult_content"]}, "catalog_descriptor"),  # DT-26
        ({"schema_version": 2}, "catalog_descriptor"),  # DT-27
        ({"sha256": "ABC"}, "catalog_descriptor"),
        ({"size": 0}, "catalog_descriptor"),
        ({"url": "https://evil.example/x"}, "url_host"),
    ],
)
def test_catalog_rejects_bad_descriptors(mutation: dict[str, Any], reason: str) -> None:
    document = {"schema_version": 1,
                "entries": [{"policy_version": 1, "descriptor": {**DESCRIPTOR, **mutation}}]}
    with pytest.raises(CatalogError) as excinfo:
        ArtifactCatalog.from_document(document, [HOST])
    assert excinfo.value.reason == reason


def test_catalog_rejects_duplicate_versions() -> None:
    entry = {"policy_version": 1, "descriptor": DESCRIPTOR}
    with pytest.raises(CatalogError, match="catalog_duplicate_version"):
        ArtifactCatalog.from_document({"schema_version": 1, "entries": [entry, entry]}, [HOST])


def test_invalid_catalog_stops_startup(api_settings: Settings, tmp_path: Path) -> None:
    path = _catalog(tmp_path, [{"policy_version": 1, "descriptor": DESCRIPTOR}])
    settings = api_settings.model_copy(
        update={"policy_artifact_catalog_path": str(path),
                "policy_artifact_allowed_hosts": ["somewhere.else"]}
    )
    with pytest.raises(CatalogError):
        create_app(settings)
