"""Restricted JCS profile (M5.1-artifact-parser-security §4)."""

from __future__ import annotations

import pytest

from app.policy_artifacts import jcs


def test_keys_sorted_by_utf16_code_units() -> None:
    # U+E000 sorts before U+1F600 in UTF-16 (0xE000 < 0xD83D is false), so the
    # astral character's high surrogate 0xD83D sorts first.
    value = {"": 1, "\U0001f600": 2, "b": 3, "a": 4}
    assert jcs.canonicalize(value) == '{"a":4,"b":3,"\U0001f600":2,"":1}'.encode()


def test_minimal_escapes() -> None:
    assert jcs.canonicalize("\b\f\n\r\t\"\\\x01/é") == b'"\\b\\f\\n\\r\\t\\"\\\\\\u0001/\xc3\xa9"'


def test_round_trip_is_byte_identical() -> None:
    raw = b'{"a":[1,true,false,"x"],"b":{"c":9007199254740991}}'
    assert jcs.canonicalize(jcs.parse(raw)) == raw


@pytest.mark.parametrize(
    ("raw", "reason"),
    [
        (b'{"a":1,"a":2}', "duplicate_key"),
        (b'{"a":1.0}', "float_not_permitted"),
        (b'{"a":1e3}', "float_not_permitted"),
        (b'{"a":-1}', "negative_integer"),
        (b'{"a":9007199254740992}', "integer_out_of_range"),
        (b'{"a":null}', "null_not_permitted"),
        (b'{"a":NaN}', "non_finite_number"),
        (b'\xef\xbb\xbf{"a":1}', "bom"),
        (b'{"a":"\xff"}', "invalid_utf8"),
        (b'{"a":"e\xcc\x81"}', "non_nfc_string"),
        (b'{"a":"\\ud800"}', "lone_surrogate"),
        (b'{"a":', "malformed_json"),
    ],
)
def test_rejections(raw: bytes, reason: str) -> None:
    with pytest.raises(jcs.CanonicalJsonError) as excinfo:
        jcs.parse(raw)
    assert excinfo.value.reason == reason
