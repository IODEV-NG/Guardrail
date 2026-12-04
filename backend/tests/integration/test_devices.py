"""Device enrollment, listing, cap, concurrency, and revocation on real PostgreSQL."""

from __future__ import annotations

import asyncio
import base64
import logging
import uuid

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.config import Settings
from app.main import create_app
from tests.conftest import (
    STRONG_PASSWORD,
    access_token_headers,
    alternate_base64,
    new_p256_spki_b64,
    unique_email,
)

REGISTER = "/api/v1/devices/register"
DEVICES = "/api/v1/devices"


def payload(public_key: str | None = None, **overrides: object) -> dict[str, object]:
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


def enroll(client: TestClient, headers: dict[str, str], **overrides: object) -> object:
    return client.post(REGISTER, json=payload(**overrides), headers=headers)


def _device_rows(engine: Engine, email: str) -> list[object]:
    with engine.connect() as conn:
        return list(
            conn.execute(
                text(
                    "SELECT d.id, d.device_name, d.public_key, d.protection_state, d.revoked_at, "
                    "d.enrollment_mode, k.key_id, k.algorithm, k.public_key AS key_pub, "
                    "k.not_before, k.not_after, k.revoked_at AS key_revoked "
                    "FROM devices d JOIN device_keys k ON k.device_id = d.id "
                    "WHERE d.user_id = (SELECT id FROM users WHERE email = :email) "
                    "ORDER BY d.created_at"
                ),
                {"email": email},
            )
        )


def test_registration_creates_device_and_key(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)

    response = enroll(client, headers)

    assert response.status_code == 201, response.text
    body = response.json()
    assert body["status"] == "active"
    assert body["protection_state"] == "UNVERIFIED"
    assert body["algorithm"] == "ES256-DER"
    uuid.UUID(body["device_id"])
    uuid.UUID(body["key_id"])
    assert "public_key" not in response.text

    rows = _device_rows(db_engine, email)
    assert len(rows) == 1
    row = rows[0]
    # The specification's single column stays NULL; device_keys is authoritative.
    assert row.public_key is None
    assert row.key_pub == payload_key_of(body["device_id"], db_engine)
    assert row.algorithm == "ES256-DER"
    assert row.not_before is not None
    assert row.not_after is None
    assert row.key_revoked is None
    assert row.enrollment_mode == "consumer"
    assert row.protection_state == "UNVERIFIED"


def payload_key_of(device_id: str, engine: Engine) -> str:
    with engine.connect() as conn:
        return conn.execute(
            text("SELECT public_key FROM device_keys WHERE device_id = :id"),
            {"id": device_id},
        ).scalar_one()


def test_retry_with_same_key_returns_same_identity(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    key = new_p256_spki_b64()

    first = client.post(REGISTER, json=payload(key), headers=headers)
    second = client.post(REGISTER, json=payload(key), headers=headers)

    assert first.status_code == 201
    assert second.status_code == 200
    assert first.json()["device_id"] == second.json()["device_id"]
    assert first.json()["key_id"] == second.json()["key_id"]
    assert len(_device_rows(db_engine, email)) == 1


def test_same_account_different_key_creates_new_device(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)

    first = enroll(client, headers)
    second = enroll(client, headers, device_name="iPhone")

    assert first.status_code == second.status_code == 201
    assert first.json()["device_id"] != second.json()["device_id"]
    assert len(_device_rows(db_engine, email)) == 2


def test_canonical_form_is_what_gets_stored(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    key = new_p256_spki_b64()

    response = enroll(client, headers, public_key=key)
    assert response.status_code == 201

    stored = payload_key_of(response.json()["device_id"], db_engine)
    # Stored value is the re-serialised DER, in canonical base64.
    assert base64.b64decode(stored, validate=True) == base64.b64decode(key, validate=True)


def test_disabled_account_cannot_enroll(client: TestClient, db_engine: Engine) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    with db_engine.begin() as conn:
        conn.execute(
            text("UPDATE users SET account_status = 'disabled' WHERE email = :email"),
            {"email": email},
        )

    response = enroll(client, headers)

    assert response.status_code == 403
    assert response.json()["error"]["code"] == "account_disabled"


def test_listing_returns_only_own_devices(client: TestClient) -> None:
    headers_a = access_token_headers(client, unique_email())
    headers_b = access_token_headers(client, unique_email())
    only_a = enroll(client, headers_a).json()

    listing = client.get(DEVICES, headers=headers_b)

    assert listing.status_code == 200
    assert [device["device_id"] for device in listing.json()["devices"]] == []
    assert listing.json()["devices"] == []

    listing_a = client.get(DEVICES, headers=headers_a)
    assert [device["device_id"] for device in listing_a.json()["devices"]] == [
        only_a["device_id"]
    ]
    assert "public_key" not in listing_a.text


def test_detail_returns_own_device_with_key_metadata(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())
    created = enroll(client, headers).json()

    response = client.get(f"{DEVICES}/{created['device_id']}", headers=headers)

    assert response.status_code == 200
    body = response.json()
    assert body["device_id"] == created["device_id"]
    assert body["key_id"] == created["key_id"]
    assert body["algorithm"] == "ES256-DER"
    assert "public_key" not in response.text


def test_revocation_marks_device_and_key(client: TestClient, db_engine: Engine) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    created = enroll(client, headers).json()

    response = client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    assert response.status_code == 204
    assert response.content == b""
    row = _device_rows(db_engine, email)[0]
    assert row.revoked_at is not None
    assert row.key_revoked is not None
    # Soft revocation only: the rows survive.
    assert len(_device_rows(db_engine, email)) == 1


def test_revocation_does_not_rewrite_protection_state(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    created = enroll(client, headers).json()

    client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    with db_engine.connect() as conn:
        state = conn.execute(
            text("SELECT protection_state FROM devices WHERE id = :id"),
            {"id": created["device_id"]},
        ).scalar_one()
    assert state == "UNVERIFIED"


def test_revocation_is_idempotent(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())
    created = enroll(client, headers).json()

    first = client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)
    second = client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    assert first.status_code == second.status_code == 204


def test_revocation_revokes_device_bound_refresh_tokens(
    client: TestClient, db_engine: Engine
) -> None:
    email = unique_email()
    headers = access_token_headers(client, email)
    created = enroll(client, headers).json()

    # M3 never binds a device, so bind one by hand to prove the revocation path.
    with db_engine.begin() as conn:
        user_id = conn.execute(
            text("SELECT id FROM users WHERE email = :email"), {"email": email}
        ).scalar_one()
        conn.execute(
            text(
                "INSERT INTO refresh_tokens "
                "(id, user_id, device_id, token_hash, family_id, expires_at) "
                "VALUES (:id, :user_id, :device_id, :hash, :family, now() + interval '1 day')"
            ),
            {
                "id": uuid.uuid4(),
                "user_id": user_id,
                "device_id": created["device_id"],
                "hash": uuid.uuid4().hex + uuid.uuid4().hex,
                "family": uuid.uuid4(),
            },
        )

    client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    with db_engine.connect() as conn:
        revoked = conn.execute(
            text(
                "SELECT count(*) FROM refresh_tokens WHERE device_id = :id "
                "AND revoked_at IS NOT NULL"
            ),
            {"id": created["device_id"]},
        ).scalar_one()
    assert revoked == 1


def test_revoked_device_detail_still_visible_to_owner(client: TestClient) -> None:
    headers = access_token_headers(client, unique_email())
    created = enroll(client, headers).json()
    client.delete(f"{DEVICES}/{created['device_id']}", headers=headers)

    response = client.get(f"{DEVICES}/{created['device_id']}", headers=headers)

    assert response.status_code == 200
    assert response.json()["status"] == "revoked"
    assert response.json()["revoked_at"] is not None


# --- Cap and concurrency --------------------------------------------------


def test_active_device_cap_is_enforced(client: TestClient, api_settings: Settings) -> None:
    app = create_app(api_settings.model_copy(update={"max_devices_per_account": 2}))
    with TestClient(app) as capped:
        headers = access_token_headers(capped, unique_email())

        first = enroll(capped, headers)
        second = enroll(capped, headers)
        third = enroll(capped, headers)

    assert first.status_code == second.status_code == 201
    assert third.status_code == 409
    assert third.json()["error"]["code"] == "device_limit_reached"


def test_revoked_devices_do_not_count_towards_the_cap(
    client: TestClient, api_settings: Settings
) -> None:
    app = create_app(api_settings.model_copy(update={"max_devices_per_account": 2}))
    with TestClient(app) as capped:
        headers = access_token_headers(capped, unique_email())
        first = enroll(capped, headers).json()
        enroll(capped, headers)
        capped.delete(f"{DEVICES}/{first['device_id']}", headers=headers)

        replacement = enroll(capped, headers)

    assert replacement.status_code == 201


def test_concurrent_enrollment_cannot_exceed_the_cap(api_settings: Settings) -> None:
    """Six simultaneous enrollments against a cap of three: exactly three win."""

    async def scenario() -> list[int]:
        app_settings = api_settings.model_copy(update={"max_devices_per_account": 3})
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=create_app(app_settings)),
            base_url="http://test",
        ) as client:
            email = unique_email()
            await client.post(
                "/api/v1/auth/register",
                json={"email": email, "password": STRONG_PASSWORD},
            )
            login = await client.post(
                "/api/v1/auth/login",
                json={"email": email, "password": STRONG_PASSWORD},
            )
            headers = {"Authorization": f"Bearer {login.json()['access_token']}"}

            responses = await asyncio.gather(
                *[
                    client.post(REGISTER, json=payload(), headers=headers)
                    for _ in range(6)
                ]
            )
            return sorted(response.status_code for response in responses)

    statuses = asyncio.run(scenario())

    assert statuses.count(201) == 3, statuses
    assert statuses.count(409) == 3, statuses


def test_concurrent_duplicate_enrollment_creates_one_device(api_settings: Settings) -> None:
    async def scenario() -> tuple[list[int], set[str]]:
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=create_app(api_settings)),
            base_url="http://test",
        ) as client:
            email = unique_email()
            await client.post(
                "/api/v1/auth/register", json={"email": email, "password": STRONG_PASSWORD}
            )
            login = await client.post(
                "/api/v1/auth/login", json={"email": email, "password": STRONG_PASSWORD}
            )
            headers = {"Authorization": f"Bearer {login.json()['access_token']}"}
            body = payload()

            responses = await asyncio.gather(
                client.post(REGISTER, json=body, headers=headers),
                client.post(REGISTER, json=body, headers=headers),
            )
            return (
                sorted(response.status_code for response in responses),
                {response.json()["device_id"] for response in responses},
            )

    statuses, device_ids = asyncio.run(scenario())

    assert statuses == [200, 201]
    assert len(device_ids) == 1


# --- Security-review regression coverage ---------------------------------


def test_retry_at_the_device_cap_stays_idempotent(
    client: TestClient, api_settings: Settings
) -> None:
    """Idempotency is decided before the cap: a retry creates nothing."""
    app = create_app(api_settings.model_copy(update={"max_devices_per_account": 1}))
    with TestClient(app) as capped:
        headers = access_token_headers(capped, unique_email())
        key = new_p256_spki_b64()

        first = capped.post(REGISTER, json=payload(key), headers=headers)
        retry = capped.post(REGISTER, json=payload(key), headers=headers)
        blocked = capped.post(REGISTER, json=payload(), headers=headers)

    assert first.status_code == 201
    assert retry.status_code == 200
    assert retry.json()["device_id"] == first.json()["device_id"]
    assert retry.json()["key_id"] == first.json()["key_id"]
    assert blocked.status_code == 409
    assert blocked.json()["error"]["code"] == "device_limit_reached"


def test_concurrent_cross_account_enrollment_of_one_key(
    api_settings: Settings, db_engine: Engine
) -> None:
    """The unique index, not a prior lookup, decides between two accounts."""
    key = new_p256_spki_b64()
    body = payload(key)

    async def scenario() -> list[httpx.Response]:
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=create_app(api_settings)),
            base_url="http://test",
        ) as client:
            headers: list[dict[str, str]] = []
            for _ in range(2):
                email = unique_email()
                await client.post(
                    "/api/v1/auth/register",
                    json={"email": email, "password": STRONG_PASSWORD},
                )
                login = await client.post(
                    "/api/v1/auth/login",
                    json={"email": email, "password": STRONG_PASSWORD},
                )
                headers.append({"Authorization": f"Bearer {login.json()['access_token']}"})

            return list(
                await asyncio.gather(
                    *[client.post(REGISTER, json=body, headers=header) for header in headers]
                )
            )

    responses = asyncio.run(scenario())
    statuses = sorted(response.status_code for response in responses)

    assert statuses == [201, 409], statuses
    conflict = next(r for r in responses if r.status_code == 409)
    assert conflict.json()["error"]["code"] == "key_already_registered"
    assert "public_key" not in conflict.text

    with db_engine.connect() as conn:
        stored = conn.execute(
            text("SELECT count(*) FROM device_keys WHERE public_key = :key"), {"key": key}
        ).scalar_one()
    assert stored == 1


def test_alternate_base64_encoding_cannot_bypass_canonical_uniqueness(
    client: TestClient, db_engine: Engine
) -> None:
    """Same DER bytes, different spelling: one device, not two."""
    email = unique_email()
    headers = access_token_headers(client, email)
    key = new_p256_spki_b64()
    variant = alternate_base64(key)
    assert variant != key

    first = client.post(REGISTER, json=payload(key), headers=headers)
    second = client.post(REGISTER, json=payload(variant), headers=headers)

    assert first.status_code == 201, first.text
    assert second.status_code == 200, second.text
    assert first.json()["device_id"] == second.json()["device_id"]
    assert first.json()["key_id"] == second.json()["key_id"]
    assert len(_device_rows(db_engine, email)) == 1


def test_enrollment_succeeds_when_the_rate_limiter_is_unavailable(
    client: TestClient, caplog: pytest.LogCaptureFixture
) -> None:
    """ADR-0012 fail-open policy applies to device enrollment too."""
    real_limiter = client.app.state.rate_limiter  # type: ignore[union-attr]

    class FlakyLimiter:
        async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
            if key.startswith("device_enroll:"):
                raise ConnectionError("redis unavailable")
            return await real_limiter.hit(key, limit=limit, window_seconds=window_seconds)

    client.app.state.rate_limiter = FlakyLimiter()  # type: ignore[union-attr]
    caplog.set_level(logging.WARNING)
    headers = access_token_headers(client, unique_email())

    response = client.post(REGISTER, json=payload(), headers=headers)

    assert response.status_code == 201, response.text
    assert "rate_limit_unavailable" in caplog.text
    assert "ConnectionError" in caplog.text


def test_concurrent_revocation_and_enrollment_are_consistent(
    api_settings: Settings,
) -> None:
    """Four devices, two revoked and two added concurrently: counts still add up."""

    async def scenario() -> tuple[list[int], list[dict[str, object]]]:
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=create_app(api_settings)),
            base_url="http://test",
        ) as client:
            email = unique_email()
            await client.post(
                "/api/v1/auth/register", json={"email": email, "password": STRONG_PASSWORD}
            )
            login = await client.post(
                "/api/v1/auth/login", json={"email": email, "password": STRONG_PASSWORD}
            )
            headers = {"Authorization": f"Bearer {login.json()['access_token']}"}

            created = [
                (await client.post(REGISTER, json=payload(), headers=headers)).json()["device_id"]
                for _ in range(4)
            ]
            responses = await asyncio.gather(
                client.delete(f"{DEVICES}/{created[0]}", headers=headers),
                client.post(REGISTER, json=payload(), headers=headers),
                client.delete(f"{DEVICES}/{created[1]}", headers=headers),
                client.post(REGISTER, json=payload(), headers=headers),
            )
            listing = await client.get(DEVICES, headers=headers)
            return (
                [response.status_code for response in responses],
                listing.json()["devices"],
            )

    statuses, devices = asyncio.run(scenario())

    # Revocation is idempotent (204) and enrollment has room (201): no 5xx paths.
    assert sorted(statuses) == [201, 201, 204, 204], statuses
    assert sum(1 for device in devices if device["status"] == "active") == 4
    assert sum(1 for device in devices if device["status"] == "revoked") == 2
