"""FastAPI application factory.

M3 added authentication (register, login, refresh, logout) and rate limiting.
M4 adds device enrollment, listing, detail, and revocation. M5 adds policy
retrieval and versioning. M6 adds the signed heartbeat, read-only protection
status, and the ARQ staleness sweep (a separate worker process). Events, sync,
accountability, and notification routes remain later milestones and are
deliberately absent.
"""

from __future__ import annotations

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api.v1 import accountability, auth, devices, notifications, protection
from app.config import Settings, get_settings
from app.database import create_engine, create_session_factory
from app.errors import register_error_handlers
from app.logging import configure_logging
from app.policy_artifacts.descriptor import ArtifactCatalog
from app.security.rate_limit import build_rate_limiter

__version__ = "0.1.0"


def create_app(settings: Settings | None = None) -> FastAPI:
    resolved = settings or get_settings()
    configure_logging(resolved)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        try:
            yield
        finally:
            await app.state.engine.dispose()
            closer = getattr(app.state.rate_limiter, "aclose", None)
            if closer is not None:
                await closer()

    app = FastAPI(
        title="Guardrail API",
        version=__version__,
        docs_url="/docs" if resolved.guardrail_env != "production" else None,
        redoc_url=None,
        lifespan=lifespan,
    )
    app.state.settings = resolved

    # Engine and limiter are created eagerly (no connection at import time) so
    # tests can drive the app without a lifespan-managed event loop.
    app.state.engine = create_engine(resolved)
    app.state.session_factory = create_session_factory(app.state.engine)
    app.state.rate_limiter = build_rate_limiter(resolved)
    # Fail at startup, never at request time, if the catalog is invalid.
    app.state.artifact_catalog = (
        ArtifactCatalog.load(
            resolved.policy_artifact_catalog_path, resolved.policy_artifact_allowed_hosts
        )
        if resolved.policy_artifact_catalog_path
        else None
    )

    register_error_handlers(app)
    app.include_router(auth.router, prefix=resolved.api_path_prefix)
    app.include_router(devices.router, prefix=resolved.api_path_prefix)
    app.include_router(protection.router, prefix=resolved.api_path_prefix)
    app.include_router(accountability.router, prefix=resolved.api_path_prefix)
    app.include_router(notifications.router, prefix=resolved.api_path_prefix)

    @app.get("/healthz", tags=["ops"], summary="Liveness probe")
    async def healthz() -> dict[str, str]:
        return {"status": "ok"}

    return app
