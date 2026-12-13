"""Strict JSON parsing and RFC 8785 (JCS) canonical serialization.

Restricted profile from M5.1-artifact-parser-security §4.2:

* objects, arrays, strings, integers in ``0..2**53-1``, booleans; no ``null``,
  no floats, exponents, negative numbers, or ``-0``;
* duplicate keys are rejected at every depth;
* strings must be NFC and free of lone surrogates;
* keys are sorted by UTF-16 code units.

The parser exists so the producer can prove its own output round-trips; the
Android verifier implements the same rules independently.
"""

from __future__ import annotations

import json
import unicodedata
from typing import Any

MAX_SAFE_INTEGER = 9_007_199_254_740_991
MAX_DEPTH = 16

JsonValue = dict[str, Any] | list[Any] | str | int | bool


class CanonicalJsonError(ValueError):
    """Input is outside the restricted JSON profile. `reason` is log-safe."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


def _reject_constant(name: str) -> Any:
    raise CanonicalJsonError("non_finite_number")


def _reject_float(text: str) -> Any:
    raise CanonicalJsonError("float_not_permitted")


def _parse_int(text: str) -> int:
    if text.startswith("-"):
        raise CanonicalJsonError("negative_integer")
    value = int(text)
    if value > MAX_SAFE_INTEGER:
        raise CanonicalJsonError("integer_out_of_range")
    return value


def _no_duplicates(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise CanonicalJsonError("duplicate_key")
        result[key] = value
    return result


def parse(data: bytes) -> JsonValue:
    """Parse UTF-8 JSON under the restricted profile."""
    if data.startswith(b"\xef\xbb\xbf"):
        raise CanonicalJsonError("bom")
    try:
        text = data.decode("utf-8", errors="strict")
    except UnicodeDecodeError:
        raise CanonicalJsonError("invalid_utf8") from None
    try:
        value = json.loads(
            text,
            object_pairs_hook=_no_duplicates,
            parse_float=_reject_float,
            parse_int=_parse_int,
            parse_constant=_reject_constant,
        )
    except CanonicalJsonError:
        raise
    except (json.JSONDecodeError, RecursionError):
        raise CanonicalJsonError("malformed_json") from None
    _check(value, 0)
    return value


def _check_string(value: str) -> None:
    for ch in value:
        if 0xD800 <= ord(ch) <= 0xDFFF:
            raise CanonicalJsonError("lone_surrogate")
    if not unicodedata.is_normalized("NFC", value):
        raise CanonicalJsonError("non_nfc_string")


def _check(value: Any, depth: int) -> None:
    if depth > MAX_DEPTH:
        raise CanonicalJsonError("too_deep")
    if value is None:
        raise CanonicalJsonError("null_not_permitted")
    if isinstance(value, bool):
        return
    if isinstance(value, int):
        if value < 0 or value > MAX_SAFE_INTEGER:
            raise CanonicalJsonError("integer_out_of_range")
        return
    if isinstance(value, str):
        _check_string(value)
        return
    if isinstance(value, list):
        for item in value:
            _check(item, depth + 1)
        return
    if isinstance(value, dict):
        for key, item in value.items():
            if not isinstance(key, str):
                raise CanonicalJsonError("non_string_key")
            _check_string(key)
            _check(item, depth + 1)
        return
    raise CanonicalJsonError("unsupported_type")


_SHORT_ESCAPES = {
    '"': '\\"',
    "\\": "\\\\",
    "\b": "\\b",
    "\f": "\\f",
    "\n": "\\n",
    "\r": "\\r",
    "\t": "\\t",
}


def _string(value: str) -> str:
    out = ['"']
    for ch in value:
        escaped = _SHORT_ESCAPES.get(ch)
        if escaped is not None:
            out.append(escaped)
        elif ord(ch) < 0x20:
            out.append(f"\\u{ord(ch):04x}")
        else:
            out.append(ch)
    out.append('"')
    return "".join(out)


def _utf16_key(key: str) -> bytes:
    return key.encode("utf-16-be", errors="surrogatepass")


def _serialize(value: Any, out: list[str]) -> None:
    if isinstance(value, bool):
        out.append("true" if value else "false")
    elif isinstance(value, int):
        out.append(str(value))
    elif isinstance(value, str):
        out.append(_string(value))
    elif isinstance(value, list):
        out.append("[")
        for index, item in enumerate(value):
            if index:
                out.append(",")
            _serialize(item, out)
        out.append("]")
    elif isinstance(value, dict):
        out.append("{")
        for index, key in enumerate(sorted(value, key=_utf16_key)):
            if index:
                out.append(",")
            out.append(_string(key))
            out.append(":")
            _serialize(value[key], out)
        out.append("}")
    else:
        raise CanonicalJsonError("unsupported_type")


def canonicalize(value: JsonValue) -> bytes:
    """Return the JCS bytes for a value inside the restricted profile."""
    _check(value, 0)
    out: list[str] = []
    _serialize(value, out)
    return "".join(out).encode("utf-8")
