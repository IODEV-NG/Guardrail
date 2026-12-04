"""Structured logging with central redaction.

Redaction lives here, not at call sites: a single missed call site is how a
credential ends up in a log aggregator.

Matching is by **field name** and deliberately precise (SEC-M4-01): a naive
substring rule both missed ``public_key`` and destroyed legitimate operational
values such as ``refresh_tokens_revoked``. The rules below are:

- an exact credential/key name (``password``, ``refresh_token``, ``public_key``);
- a name containing a word that is never part of a metric (``password_hash``,
  ``db_secret``, ``private_key_b64``, ``spki_der``);
- a credential suffix (``x-api-key``, ``some_token``, ``refresh_token_hash``);
- but never a field naming a quantity, timestamp, or identifier
  (``refresh_tokens_revoked``, ``tokens_issued``, ``token_count``,
  ``access_token_ttl_seconds``), which reports *about* credentials, not a secret.

Nested mappings and lists are scrubbed too, so a structured ``request`` field
cannot smuggle a header value past the filter.
"""

from __future__ import annotations

import logging
import re
from collections.abc import Mapping
from typing import Any

import structlog

REDACTED = "[REDACTED]"

# Exact field names that always hold a credential or key material.
_SENSITIVE_EXACT = frozenset(
    {
        "access_token",
        "api_key",
        "apikey",
        "authorization",
        "client_secret",
        "id_token",
        "password",
        "private_key",
        "public_key",
        "refresh_token",
        "secret",
        "signature",
        "token",
        "token_hash",
        "x_api_key",
    }
)

# Words that make a field name sensitive wherever they appear. None of these is
# ever part of a legitimate metric name, so matching them anywhere is safe.
_SENSITIVE_FRAGMENTS = (
    "password",
    "passwd",
    "secret",
    "credential",
    "authorization",
    "private_key",
    "privatekey",
    "public_key",
    "publickey",
    "spki",
    "key_material",
)

# Credential suffixes, matched as substrings after the operational veto:
# `device_token`, `some_token_value`, `refresh_token_hash`, `x-api-key`.
_SENSITIVE_SUFFIXES = (
    "_token",
    "_password",
    "_passwd",
    "_secret",
    "_api_key",
    "_apikey",
    "_authorization",
    "_credential",
    "_credentials",
)

# A field naming a quantity, timestamp, or identifier is operational, not
# secret: `refresh_tokens_revoked`, `tokens_issued`, `token_count`, `ttl_seconds`.
_OPERATIONAL_SEGMENTS = frozenset(
    {
        "at",
        "count",
        "duration",
        "expires",
        "expires_in",
        "expiry",
        "id",
        "issued",
        "length",
        "limit",
        "ms",
        "remaining",
        "revoked",
        "rotated",
        "seconds",
        "size",
        "total",
        "ttl",
        "version",
    }
)

_NON_ALPHANUMERIC = re.compile(r"[^a-z0-9]+")


def _segments(name: str) -> frozenset[str]:
    return frozenset(part for part in _NON_ALPHANUMERIC.split(name.lower()) if part)


def is_sensitive_field(name: str) -> bool:
    """Whether a log field name denotes a credential, key, or secret value."""
    normalised = _NON_ALPHANUMERIC.sub("_", name.lower()).strip("_")
    if normalised in _SENSITIVE_EXACT:
        return True
    if any(fragment in normalised for fragment in _SENSITIVE_FRAGMENTS):
        return True
    # A metric about credentials (`refresh_tokens_revoked`) is not a credential.
    if _segments(normalised) & _OPERATIONAL_SEGMENTS:
        return False
    if any(suffix in normalised for suffix in _SENSITIVE_SUFFIXES):
        return True
    return "token" in _segments(normalised)


def _scrub_value(value: object) -> object:
    if isinstance(value, Mapping):
        return _scrub_mapping({str(key): item for key, item in value.items()})
    if isinstance(value, list):
        return [_scrub_value(item) for item in value]
    if isinstance(value, tuple):
        return tuple(_scrub_value(item) for item in value)
    return value


def _scrub_mapping(mapping: Mapping[str, object]) -> dict[str, object]:
    scrubbed: dict[str, object] = {}
    for key, value in mapping.items():
        scrubbed[key] = REDACTED if is_sensitive_field(key) else _scrub_value(value)
    return scrubbed


def redact_sensitive(
    _logger: object, _method: str, event_dict: dict[str, object]
) -> dict[str, object]:
    """structlog processor: never let a credential-shaped field be emitted."""
    return _scrub_mapping(event_dict)


def _shared_processors() -> list[Any]:
    return [
        structlog.contextvars.merge_contextvars,
        structlog.stdlib.add_log_level,
        structlog.processors.TimeStamper(fmt="iso", utc=True),
        redact_sensitive,
    ]


def configure_logging(settings: object) -> None:
    """Configure structlog once; must not remove handlers owned by others (pytest)."""
    level = getattr(logging, str(getattr(settings, "log_level", "INFO")).upper(), logging.INFO)
    shared = _shared_processors()

    structlog.configure(
        processors=[*shared, structlog.stdlib.ProcessorFormatter.wrap_for_formatter],
        logger_factory=structlog.stdlib.LoggerFactory(),
        wrapper_class=structlog.make_filtering_bound_logger(level),
        cache_logger_on_first_use=True,
    )

    root = logging.getLogger()
    already = any(getattr(handler, "_guardrail_handler", False) for handler in root.handlers)
    if not already:
        handler = logging.StreamHandler()
        handler._guardrail_handler = True  # type: ignore[attr-defined]
        handler.setFormatter(
            structlog.stdlib.ProcessorFormatter(
                foreign_pre_chain=shared,
                processors=[
                    structlog.stdlib.ProcessorFormatter.remove_processors_meta,
                    structlog.processors.JSONRenderer(),
                ],
            )
        )
        root.addHandler(handler)
    if root.level > level or root.level == logging.NOTSET:
        root.setLevel(level)


def get_logger(name: str) -> structlog.stdlib.BoundLogger:
    return structlog.get_logger(name)
