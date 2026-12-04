"""Scope guard: only implemented milestones' routes may exist."""

from __future__ import annotations

from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app


def test_healthz_returns_ok(settings: Settings) -> None:
    with TestClient(create_app(settings)) as client:
        response = client.get("/healthz")

    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_only_approved_routes_exist(settings: Settings) -> None:
    """Guards against scope creep into M4 and later.

    Reads the OpenAPI surface rather than `app.routes`: included routers are not
    flattened there, so the route list no longer reflects the real path set.
    """
    app = create_app(settings)
    openapi_paths = app.openapi()["paths"]
    paths = set(openapi_paths)

    assert "/healthz" in paths
    for expected in (
        "/api/v1/auth/register",
        "/api/v1/auth/login",
        "/api/v1/auth/refresh",
        "/api/v1/auth/logout",
        "/api/v1/devices/register",
        "/api/v1/devices",
        "/api/v1/devices/{device_id}",
        "/api/v1/protection/policy",
        "/api/v1/protection/heartbeat",
        "/api/v1/protection/status",
        "/api/v1/protection/events",
        "/api/v1/accountability/contacts",
        "/api/v1/accountability/contacts/{contact_id}",
        "/api/v1/accountability/contacts/{contact_id}/revoke",
        "/api/v1/accountability/contacts/{contact_id}/accept",
        "/api/v1/accountability/contacts/{contact_id}/decline",
        "/api/v1/accountability/unsubscribe",
        "/api/v1/notifications/preferences",
        "/api/v1/notifications/delivery-status",
    ):
        assert expected in paths, expected

    # M7 adds events, accountability, and notification status; sync remains later.
    for forbidden in (
        "/api/v1/devices/{device_id}/keys",
        "/api/v1/protection/sync",
        "/auth/password-reset",
    ):
        assert not any(path.startswith(forbidden) for path in paths), forbidden

    # M5 added a read with no publish route; M6 adds one POST and one read.
    assert set(openapi_paths["/api/v1/protection/policy"]) == {"get"}
    assert set(openapi_paths["/api/v1/protection/heartbeat"]) == {"post"}
    assert set(openapi_paths["/api/v1/protection/status"]) == {"get"}
    assert set(openapi_paths["/api/v1/protection/events"]) == {"post"}
    assert set(openapi_paths["/api/v1/notifications/preferences"]) == {"get", "put"}
