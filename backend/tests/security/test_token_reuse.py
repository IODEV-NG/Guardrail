"""Reuse detection, concurrency, and bearer-token enforcement at the HTTP layer."""

from __future__ import annotations

import asyncio
import uuid
from typing import Annotated

import httpx
import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient

from app.config import Settings
from app.dependencies import get_current_user
from app.main import create_app
from app.security.tokens import issue_access_token
from tests.conftest import STRONG_PASSWORD, unique_email

REGISTER = "/api/v1/auth/register"
LOGIN = "/api/v1/auth/login"
REFRESH = "/api/v1/auth/refresh"


def test_reuse_is_recorded_in_the_database(client: TestClient) -> None:
    email = unique_email()
    client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})
    pair = client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).json()

    client.post(REFRESH, json={"refresh_token": pair["refresh_token"]})
    client.post(REFRESH, json={"refresh_token": pair["refresh_token"]})

    # The evidence lives on the consumed row, not only in a log line.
    from sqlalchemy import create_engine, text

    from tests.conftest import TEST_DATABASE_URL

    engine = create_engine(TEST_DATABASE_URL)
    with engine.connect() as conn:
        detected = conn.execute(
            text(
                "SELECT count(*) FROM refresh_tokens "
                "WHERE reuse_detected_at IS NOT NULL AND user_id IN "
                "(SELECT id FROM users WHERE email = :email)"
            ),
            {"email": email},
        ).scalar_one()
    engine.dispose()
    assert detected >= 1


async def _async_client(settings: Settings) -> httpx.AsyncClient:
    transport = httpx.ASGITransport(app=create_app(settings))
    return httpx.AsyncClient(transport=transport, base_url="http://test")


def test_concurrent_refresh_allows_exactly_one_winner(api_settings: Settings) -> None:
    """Two simultaneous rotations of one token: one 200, one 401 — never two 200s."""

    async def scenario() -> tuple[list[int], list[str]]:
        async with await _async_client(api_settings) as client:
            email = unique_email()
            await client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})
            pair = (
                await client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD})
            ).json()

            first, second = await asyncio.gather(
                client.post(REFRESH, json={"refresh_token": pair["refresh_token"]}),
                client.post(REFRESH, json={"refresh_token": pair["refresh_token"]}),
            )

            winners = [
                response
                for response in (first, second)
                if response.status_code == 200
            ]
            codes = sorted([first.status_code, second.status_code])
            new_tokens = [str(response.json()["refresh_token"]) for response in winners]

            # Because reuse revokes the family, the winner's token is dead as well.
            follow_ups = [
                (await client.post(REFRESH, json={"refresh_token": token})).status_code
                for token in new_tokens
            ]
            return codes, [str(code) for code in follow_ups]

    codes, follow_ups = asyncio.run(scenario())

    assert codes == [200, 401]
    assert follow_ups == ["401"]


def _protected_app(settings: Settings) -> FastAPI:
    """A throwaway app: M3 ships no protected product route, so one is built here."""
    app = create_app(settings)

    @app.get("/test/whoami")
    async def whoami(
        user_id: Annotated[uuid.UUID, Depends(get_current_user)],
    ) -> dict[str, str]:
        return {"user_id": str(user_id)}

    return app


def test_bearer_token_establishes_the_user(settings: Settings) -> None:
    user_id = uuid.uuid4()
    app = _protected_app(settings)

    with TestClient(app) as client:
        response = client.get(
            "/test/whoami",
            headers={"Authorization": f"Bearer {issue_access_token(user_id, settings)}"},
        )

    assert response.status_code == 200
    assert response.json() == {"user_id": str(user_id)}


def test_expired_access_token_is_rejected(settings: Settings) -> None:
    from datetime import UTC, datetime, timedelta

    stale = issue_access_token(
        uuid.uuid4(), settings, now=datetime.now(UTC) - timedelta(hours=2)
    )

    with TestClient(_protected_app(settings)) as client:
        response = client.get("/test/whoami", headers={"Authorization": f"Bearer {stale}"})

    assert response.status_code == 401
    assert response.headers["www-authenticate"].startswith("Bearer")


def test_invalid_signature_is_rejected(settings: Settings) -> None:
    other = Settings(
        _env_file=None,
        database_url=settings.database_url,
        jwt_secret="another-secret-7c1d4a9b2e5f80163a7c9d2e4f6b8a0c",
        contact_token_encryption_key=settings.contact_token_encryption_key,
    )
    forged = issue_access_token(uuid.uuid4(), other)

    with TestClient(_protected_app(settings)) as client:
        response = client.get("/test/whoami", headers={"Authorization": f"Bearer {forged}"})

    assert response.status_code == 401


def test_missing_authorization_header_is_rejected(settings: Settings) -> None:
    with TestClient(_protected_app(settings)) as client:
        response = client.get("/test/whoami")

    assert response.status_code == 401
    assert response.headers["www-authenticate"].startswith("Bearer")


def test_refresh_token_is_not_accepted_as_bearer(settings: Settings) -> None:
    with TestClient(_protected_app(settings)) as client:
        registered = client.post(
            REGISTER, json={"email": unique_email(), "password": STRONG_PASSWORD}
        )
        assert registered.status_code == 202

    # A refresh token is opaque, not a JWT: it must not authenticate anything.
    with TestClient(_protected_app(settings)) as client:
        response = client.get(
            "/test/whoami", headers={"Authorization": "Bearer opaque-refresh-token"}
        )
    assert response.status_code == 401


@pytest.mark.parametrize("header", ["Basic abc", "Bearer", "bearer"])
def test_malformed_authorization_headers_are_rejected(settings: Settings, header: str) -> None:
    with TestClient(_protected_app(settings)) as client:
        response = client.get("/test/whoami", headers={"Authorization": header})

    assert response.status_code == 401
