"""Policy publication, retrieval, versioning, and conditional requests (M5).

Publication is exercised through `PolicyService.publish()` because M5 deliberately
has no HTTP write route (Q-25). Reads go through the real API.
"""

from __future__ import annotations

import asyncio
import json
import logging
import uuid
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import Settings
from app.main import create_app
from app.services.policy_service import PolicyPublishError, PolicyService
from tests.conftest import (
    access_token_headers,
    new_p256_spki_b64,
    policy_document,
    publish_policy,
    unique_email,
)

POLICY = "/api/v1/protection/policy"
DEVICES = "/api/v1/devices"


def _device_body() -> dict[str, object]:
    return {
        "device_name": "Pixel 8",
        "platform": "android",
        "os_version": "15",
        "app_version": "1.0.0",
        "enrollment_mode": "consumer",
        "algorithm": "ES256-DER",
        "public_key": new_p256_spki_b64(),
    }


def _enroll(client: TestClient, headers: dict[str, str]) -> dict[str, Any]:
    response = client.post(f"{DEVICES}/register", json=_device_body(), headers=headers)
    assert response.status_code == 201, response.text
    return response.json()


def _device(
    client: TestClient, email: str | None = None
) -> tuple[dict[str, str], dict[str, Any]]:
    headers = access_token_headers(client, email or unique_email())
    return headers, _enroll(client, headers)


def _versions(engine: Engine, device_id: str) -> list[int]:
    with engine.connect() as conn:
        return list(
            conn.execute(
                text(
                    "SELECT version FROM protection_policies WHERE device_id = :id "
                    "ORDER BY version"
                ),
                {"id": device_id},
            ).scalars()
        )


# --- Publication and versioning -------------------------------------------


def test_publish_then_get_returns_document(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device = _device(client)

    result = publish_policy(api_settings, device["device_id"])
    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert result.created is True  # type: ignore[attr-defined]
    assert result.version == 1  # type: ignore[attr-defined]
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["policy_version"] == 1
    assert {key: body[key] for key in policy_document()} == policy_document()
    assert response.headers["etag"] == f'"{device["device_id"]}-v1"'
    assert "private" in response.headers["cache-control"]
    assert response.headers["vary"] == "Authorization"


def test_versions_increment_monotonically(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device = _device(client)

    publish_policy(api_settings, device["device_id"], policy_document(safe_search=True))
    publish_policy(api_settings, device["device_id"], policy_document(safe_search=False))
    publish_policy(
        api_settings,
        device["device_id"],
        policy_document(safe_search=False, known_proxies=False),
    )

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert response.json()["policy_version"] == 3
    assert _versions(db_engine, device["device_id"]) == [1, 2, 3]


def test_identical_publish_does_not_bump_version(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device = _device(client)

    first = publish_policy(api_settings, device["device_id"])
    second = publish_policy(api_settings, device["device_id"])

    assert first.created is True  # type: ignore[attr-defined]
    assert second.created is False  # type: ignore[attr-defined]
    assert second.version == 1  # type: ignore[attr-defined]
    assert _versions(db_engine, device["device_id"]) == [1]


def test_rollback_publishes_new_version_with_old_content(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device = _device(client)
    original = policy_document()
    changed = policy_document(safe_search=False, youtube_restricted_mode=False)

    publish_policy(api_settings, device["device_id"], original)
    publish_policy(api_settings, device["device_id"], changed)
    rollback = publish_policy(api_settings, device["device_id"], original)

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert rollback.version == 3  # type: ignore[attr-defined]
    assert response.json()["policy_version"] == 3
    assert response.json()["safe_search"] is True
    assert response.json()["youtube_restricted_mode"] is True
    # History is append-only: the changed version is still there.
    assert _versions(db_engine, device["device_id"]) == [1, 2, 3]


# --- Conditional requests -------------------------------------------------


def test_if_none_match_returns_304(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])
    url = POLICY
    params = {"device_id": device["device_id"]}

    first = client.get(url, params=params, headers=headers)
    second = client.get(
        url, params=params, headers={**headers, "If-None-Match": first.headers["etag"]}
    )

    assert first.status_code == 200
    assert second.status_code == 304
    assert second.content == b""
    assert second.headers["etag"] == first.headers["etag"]
    assert second.headers["cache-control"] == first.headers["cache-control"]


def test_mismatched_etag_returns_200(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])

    response = client.get(
        POLICY,
        params={"device_id": device["device_id"]},
        headers={**headers, "If-None-Match": '"stale-v99"'},
    )

    assert response.status_code == 200
    assert response.json()["policy_version"] == 1


def test_etag_is_scoped_per_device(
    client: TestClient, api_settings: Settings
) -> None:
    headers_a, device_a = _device(client)
    headers_b, device_b = _device(client)
    publish_policy(api_settings, device_a["device_id"])
    publish_policy(api_settings, device_b["device_id"])

    etag_a = client.get(
        POLICY, params={"device_id": device_a["device_id"]}, headers=headers_a
    ).headers["etag"]
    etag_b = client.get(
        POLICY, params={"device_id": device_b["device_id"]}, headers=headers_b
    ).headers["etag"]

    assert etag_a != etag_b
    # A validator from another device must not produce a false 304.
    cross = client.get(
        POLICY,
        params={"device_id": device_b["device_id"]},
        headers={**headers_b, "If-None-Match": etag_a},
    )
    assert cross.status_code == 200


def test_conditional_request_still_requires_authentication_and_ownership(
    client: TestClient, api_settings: Settings
) -> None:
    headers_a, device_a = _device(client)
    publish_policy(api_settings, device_a["device_id"])
    etag = client.get(
        POLICY, params={"device_id": device_a["device_id"]}, headers=headers_a
    ).headers["etag"]

    unauthenticated = client.get(
        POLICY,
        params={"device_id": device_a["device_id"]},
        headers={"If-None-Match": etag},
    )

    headers_b, _ = _device(client)
    foreign = client.get(
        POLICY,
        params={"device_id": device_a["device_id"]},
        headers={**headers_b, "If-None-Match": etag},
    )

    assert unauthenticated.status_code == 401
    assert foreign.status_code == 404
    assert foreign.json()["error"]["code"] == "device_not_found"


# --- Ownership, revocation, account state ---------------------------------


def test_missing_policy_is_404(client: TestClient) -> None:
    headers, device = _device(client)

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "policy_not_found"
    assert "policy_version" not in response.text


def test_revoked_device_is_404(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])
    assert (
        client.delete(f"{DEVICES}/{device['device_id']}", headers=headers).status_code == 204
    )

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 404
    assert response.json()["error"]["code"] == "device_revoked"


def test_foreign_and_unknown_devices_are_indistinguishable(client: TestClient) -> None:
    headers_a, device_a = _device(client)
    headers_b, _ = _device(client)

    foreign = client.get(
        POLICY, params={"device_id": device_a["device_id"]}, headers=headers_b
    )
    unknown = client.get(POLICY, params={"device_id": str(uuid.uuid4())}, headers=headers_a)

    assert foreign.status_code == unknown.status_code == 404
    assert foreign.json() == unknown.json()
    assert foreign.json()["error"]["code"] == "device_not_found"


def test_disabled_account_is_403(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])
    with db_engine.begin() as conn:
        conn.execute(
            text(
                "UPDATE users SET account_status = 'disabled' "
                "WHERE id = (SELECT user_id FROM devices WHERE id = :id)"
            ),
            {"id": device["device_id"]},
        )

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 403
    assert response.json()["error"]["code"] == "account_disabled"


def test_malformed_device_id_is_422(client: TestClient) -> None:
    headers, _ = _device(client)

    response = client.get(POLICY, params={"device_id": "not-a-uuid"}, headers=headers)

    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


# --- Publication refusals -------------------------------------------------


def test_publish_rejects_unknown_field(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device = _device(client)

    with pytest.raises(PolicyPublishError) as raised:
        publish_policy(
            api_settings, device["device_id"], {**policy_document(), "unexpected": True}
        )

    assert raised.value.reason == "unknown_field"
    assert _versions(db_engine, device["device_id"]) == []


def test_publish_rejects_non_empty_domain_lists(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device = _device(client)

    for field in ("custom_allowlist", "custom_blocklist"):
        with pytest.raises(PolicyPublishError) as raised:
            publish_policy(
                api_settings,
                device["device_id"],
                policy_document(**{field: ["example.com"]}),
            )
        assert raised.value.reason == "domain_list_not_permitted"

    assert _versions(db_engine, device["device_id"]) == []
    with db_engine.connect() as conn:
        leaked = conn.execute(
            text(
                "SELECT count(*) FROM protection_policies "
                "WHERE policy_json::text LIKE '%example.com%'"
            )
        ).scalar_one()
    assert leaked == 0


def test_publish_refuses_revoked_device(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    headers, device = _device(client)
    assert (
        client.delete(f"{DEVICES}/{device['device_id']}", headers=headers).status_code == 204
    )

    with pytest.raises(PolicyPublishError) as raised:
        publish_policy(api_settings, device["device_id"])

    assert raised.value.reason == "device_revoked"
    assert _versions(db_engine, device["device_id"]) == []


# --- Concurrency ----------------------------------------------------------


def test_concurrent_publish_creates_unique_versions(
    client: TestClient, api_settings: Settings, db_engine: Engine
) -> None:
    _headers, device = _device(client)
    device_id = device["device_id"]

    async def scenario() -> list[int]:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)

        async def publish(index: int) -> int:
            async with factory() as session:
                result = await PolicyService(
                    session=session, settings=api_settings
                ).publish(
                    device_id=uuid.UUID(device_id),
                    document=policy_document(
                        safe_search=bool(index & 1),
                        youtube_restricted_mode=bool(index & 2),
                        known_proxies=bool(index & 4),
                    ),
                )
                return result.version

        try:
            return sorted(await asyncio.gather(*[publish(i) for i in range(5)]))
        finally:
            await engine.dispose()

    versions = asyncio.run(scenario())

    assert versions == [1, 2, 3, 4, 5]
    assert _versions(db_engine, device_id) == [1, 2, 3, 4, 5]


def test_concurrent_publish_and_revoke_is_consistent(
    client: TestClient, api_settings: Settings
) -> None:
    headers, device = _device(client)
    device_id = device["device_id"]

    async def scenario() -> tuple[object, int, httpx.Response]:
        engine = create_async_engine(api_settings.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        app = create_app(api_settings)
        try:
            async with httpx.AsyncClient(
                transport=httpx.ASGITransport(app=app), base_url="http://test"
            ) as async_client:

                async def do_publish() -> object:
                    async with factory() as session:
                        try:
                            return await PolicyService(
                                session=session, settings=api_settings
                            ).publish(
                                device_id=uuid.UUID(device_id),
                                document=policy_document(),
                            )
                        except PolicyPublishError as exc:
                            return exc

                delete_response, publish_result = await asyncio.gather(
                    async_client.delete(f"{DEVICES}/{device_id}", headers=headers),
                    do_publish(),
                )
                read = await async_client.get(
                    POLICY, params={"device_id": device_id}, headers=headers
                )
                return publish_result, delete_response.status_code, read
        finally:
            await engine.dispose()

    publish_result, delete_status, read = asyncio.run(scenario())

    assert delete_status == 204
    # Either interleaving is legal; serving a revoked device is not.
    if isinstance(publish_result, PolicyPublishError):
        assert publish_result.reason == "device_revoked"
    assert read.status_code == 404
    assert read.json()["error"]["code"] == "device_revoked"


# --- Rate limiting and logging -------------------------------------------


def test_policy_reads_are_rate_limited(
    api_settings: Settings, redis_available: str
) -> None:
    limited = api_settings.model_copy(update={"policy_read_limit_per_account": 3})
    with TestClient(create_app(limited)) as client:
        headers, device = _device(client)
        publish_policy(limited, device["device_id"])

        responses = [
            client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)
            for _ in range(4)
        ]

    assert [response.status_code for response in responses[:3]] == [200, 200, 200]
    assert responses[3].status_code == 429
    assert responses[3].json()["error"]["code"] == "rate_limited"
    assert int(responses[3].headers["retry-after"]) > 0


def test_policy_read_fails_open_when_limiter_is_unavailable(
    client: TestClient, api_settings: Settings, caplog: pytest.LogCaptureFixture
) -> None:
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])
    real_limiter = client.app.state.rate_limiter  # type: ignore[union-attr]

    class FlakyLimiter:
        async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
            if key.startswith("policy_read:"):
                raise ConnectionError("redis unavailable")
            return await real_limiter.hit(key, limit=limit, window_seconds=window_seconds)

    client.app.state.rate_limiter = FlakyLimiter()  # type: ignore[union-attr]
    caplog.set_level(logging.WARNING)

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)

    assert response.status_code == 200
    assert "rate_limit_unavailable" in caplog.text


def test_policy_document_is_never_logged(
    client: TestClient, api_settings: Settings, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    headers, device = _device(client)
    publish_policy(api_settings, device["device_id"])

    response = client.get(POLICY, params={"device_id": device["device_id"]}, headers=headers)
    canonical = json.dumps(policy_document(), sort_keys=True, separators=(",", ":"))

    assert response.status_code == 200
    assert canonical not in caplog.text
    assert "custom_allowlist" not in caplog.text
    assert "fail_closed_when_enforced" not in caplog.text
