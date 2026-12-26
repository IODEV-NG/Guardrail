"""Stable machine-readable API errors.

Client-visible messages are deliberately generic: they must never disclose
whether an account exists, nor echo credentials or internal detail.
"""

from __future__ import annotations

from collections.abc import Mapping

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from sqlalchemy.exc import OperationalError
from sqlalchemy.exc import TimeoutError as DatabaseTimeoutError

from app.logging import get_logger

AUTHENTICATION_FAILED = "authentication_failed"
INVALID_TOKEN = "invalid_token"
TOKEN_REUSE_DETECTED = "token_reuse_detected"
RATE_LIMITED = "rate_limited"
VALIDATION_FAILED = "validation_error"
INVALID_PASSWORD = "invalid_password"
INVALID_RESET_CODE = "invalid_reset_code"
PASSWORD_INCORRECT = "password_incorrect"

GENERIC_LOGIN_MESSAGE = "Invalid email or password."

logger = get_logger(__name__)


class ApiError(Exception):
    """An expected failure with a stable code, mapped to a JSON envelope."""

    def __init__(
        self,
        *,
        status_code: int,
        code: str,
        message: str,
        headers: Mapping[str, str] | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message
        self.headers = dict(headers or {})


def _envelope(code: str, message: str, **extra: object) -> dict[str, object]:
    body: dict[str, object] = {"code": code, "message": message}
    body.update(extra)
    return {"error": body}


def register_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(ApiError)
    async def _api_error(_: Request, exc: ApiError) -> JSONResponse:
        return JSONResponse(
            status_code=exc.status_code,
            content=_envelope(exc.code, exc.message),
            headers=exc.headers,
        )

    @app.exception_handler(OperationalError)
    @app.exception_handler(DatabaseTimeoutError)
    async def _database_unavailable(_: Request, exc: Exception) -> JSONResponse:
        """Q-51: infrastructure failure is 503, never an auth or protocol answer.

        A client that receives 401/403/404/409 for a database outage would
        discard a valid heartbeat (and might re-enroll); 503 says "retry".
        Only the exception class is logged: no connection string, statement, or
        bound parameter may reach the log or the response.
        """
        logger.warning("database_unavailable", reason=type(exc).__name__)
        return JSONResponse(
            status_code=503,
            content=_envelope(
                "service_unavailable", "The service is temporarily unavailable."
            ),
        )

    @app.exception_handler(RequestValidationError)
    async def _validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        # Pydantic's default body echoes the offending input, which for auth
        # payloads would mean a password in a response. Report field names only.
        fields = sorted(
            {
                str(error["loc"][-1])
                for error in exc.errors()
                if error.get("loc")
            }
            | {"body"}
        )
        return JSONResponse(
            status_code=422,
            content=_envelope(
                VALIDATION_FAILED, "Request validation failed.", fields=fields
            ),
        )
