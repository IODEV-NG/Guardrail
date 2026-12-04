"""Rate limiting on authentication endpoints, and behaviour when Redis is down."""

from __future__ import annotations

import logging

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from tests.conftest import STRONG_PASSWORD, unique_email

LOGIN = "/api/v1/auth/login"
REGISTER = "/api/v1/auth/register"


class BrokenRateLimiter:
    """Stands in for Redis being unreachable."""

    async def hit(self, key: str, *, limit: int, window_seconds: int) -> bool:
        raise ConnectionError("redis is down")


def test_login_is_rate_limited_per_account(client: TestClient, redis_available: str) -> None:
    email = unique_email()
    client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})

    responses = [
        client.post(LOGIN, json={"email": email, "password": "wrong-password-12345"})
        for _ in range(7)
    ]

    statuses = [response.status_code for response in responses]
    assert 429 in statuses, statuses
    limited = next(response for response in responses if response.status_code == 429)
    assert limited.json()["error"]["code"] == "rate_limited"
    assert int(limited.headers["retry-after"]) > 0

    # The limit applies before credential checking: correct password is also refused.
    assert client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD}).status_code == 429


def test_registration_is_rate_limited_per_ip(client: TestClient, redis_available: str) -> None:
    responses = [
        client.post(REGISTER, json={"email": unique_email(), "password": STRONG_PASSWORD})
        for _ in range(7)
    ]

    assert 429 in [response.status_code for response in responses]


def test_rate_limiter_failure_does_not_lock_users_out(
    api_settings: Settings, caplog: pytest.LogCaptureFixture
) -> None:
    """Documented behaviour: Redis outage fails open, loudly, never silently."""
    app = create_app(api_settings)
    app.state.rate_limiter = BrokenRateLimiter()

    with caplog.at_level(logging.WARNING), TestClient(app) as client:
        email = unique_email()
        registered = client.post(REGISTER, json={"email": email, "password": STRONG_PASSWORD})
        assert registered.status_code == 202

        response = client.post(LOGIN, json={"email": email, "password": STRONG_PASSWORD})

    # Availability over strictness: authentication still works...
    assert response.status_code == 200
    # ...but the degradation is visible in logs.
    assert "rate_limit" in caplog.text.lower()
