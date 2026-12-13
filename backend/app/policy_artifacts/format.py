"""Constants and grammar shared by the producer and its self-check verifier.

Every number here is quoted from M5.1-artifact-parser-security.md and
M5.1-rule-precedence-and-normalization.md. The Kotlin verifier in
`android/core/policy` carries the same constants; the golden vectors pin both.
"""

from __future__ import annotations

import re
from datetime import UTC, datetime

MAGIC = b"GRDPOL1\x00"
SIGNING_CONTEXT = b"GRDPOL1-MANIFEST\x00"
MEDIA_TYPE = "application/vnd.guardrail.dns-policy+zip"
SIGNATURE_ALGORITHM = "ECDSA_P256_SHA256_DER"
SCHEMA_VERSION = 1
CHANNEL = "stable"

MAX_MANIFEST_BYTES = 262_144
MAX_CONTAINER_BYTES = 64 * 1024 * 1024
MAX_PAYLOAD_BYTES = MAX_CONTAINER_BYTES - len(MAGIC) - 4
MAX_ZIP_ENTRIES = 16
MAX_CENTRAL_DIRECTORY_BYTES = 65_536
MAX_SHARD_BYTES = 32 * 1024 * 1024
MAX_TOTAL_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
MAX_COMPRESSION_RATIO = 100
MAX_TOTAL_RULES = 1_000_000
MAX_LINE_BYTES = 254  # excluding the LF
MAX_LIFETIME_SECONDS = 14 * 24 * 3600
MAX_SIGNATURE_BYTES = 128
MAX_POLICY_VERSION = 9_007_199_254_740_991

# Fixed report order (M5.1-PREC-05). Also the only accepted category ids.
CATEGORY_ORDER = (
    "malware_phishing",
    "adult_content",
    "adult_ads",
    "ads_trackers",
    "known_proxies",
)

KEY_ID_RE = re.compile(r"^[a-z0-9._-]{1,64}$")
SHARD_PATH_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{0,63}$")
SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")
TIMESTAMP_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")
_LABEL_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")


class RuleError(ValueError):
    """A rule domain is outside the accepted grammar. `reason` is log-safe."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


def format_timestamp(value: datetime) -> str:
    if value.tzinfo is None:
        raise ValueError("timestamp must be timezone-aware")
    return value.astimezone(UTC).replace(microsecond=0).strftime("%Y-%m-%dT%H:%M:%SZ")


def parse_timestamp(value: str) -> datetime:
    if not TIMESTAMP_RE.match(value):
        raise ValueError("timestamp_format")
    parsed = datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)
    if format_timestamp(parsed) != value:
        raise ValueError("timestamp_format")
    return parsed


def _valid_a_label(label: str) -> bool:
    """Syntactic Punycode check for `xn--` labels (RFC 3492 decode must succeed).

    The production producer must use the pinned UTS #46 library instead; this is
    the grammar both sides share for already-encoded rules.
    """
    body = label[4:]
    if not body:
        return False
    try:
        decoded = body.encode("ascii").decode("punycode")
    except (UnicodeError, ValueError):
        return False
    return bool(decoded) and any(ord(ch) > 0x7F for ch in decoded)


def validate_rule_domain(domain: str) -> None:
    """Validate an already-normalized rule domain (§3.3)."""
    if not domain or len(domain) > 253:
        raise RuleError("domain_length")
    if not domain.isascii():
        raise RuleError("non_ascii")
    labels = domain.split(".")
    if not 2 <= len(labels) <= 127:
        raise RuleError("label_count")
    for label in labels:
        if not label:
            raise RuleError("empty_label")
        if len(label) > 63:
            raise RuleError("label_length")
        if not _LABEL_RE.match(label):
            raise RuleError("label_charset")
        if label.startswith("xn--"):
            if not _valid_a_label(label):
                raise RuleError("bad_a_label")
        elif len(label) >= 4 and label[2:4] == "--":
            raise RuleError("reserved_hyphens")
    if labels[-1].isdigit():
        raise RuleError("ip_literal")


def normalize_source_rule(raw: str) -> tuple[str, bool]:
    """Normalize one source entry to `(domain, exact)`.

    Accepts `=name` for exact rules, `*.name` or `name` for suffix rules, any
    ASCII case, and one trailing root dot. Anything else is rejected rather than
    repaired. Non-ASCII input is rejected here: converting Unicode names needs
    the pinned UTS #46 implementation the production producer must add.
    """
    text = raw.strip()
    exact = text.startswith("=")
    if exact:
        text = text[1:]
    elif text.startswith("*."):
        text = text[2:]
    if not text.isascii():
        raise RuleError("non_ascii_source")
    if text.endswith(".."):
        raise RuleError("trailing_dots")
    if text.endswith("."):
        text = text[:-1]
    text = text.lower()
    validate_rule_domain(text)
    return text, exact


def rule_line(domain: str, exact: bool) -> str:
    return f"={domain}" if exact else domain


def rule_sort_key(domain: str, exact: bool) -> tuple[bytes, int]:
    return domain.encode("ascii"), 0 if exact else 1


def parse_rule_line(line: str) -> tuple[str, bool]:
    exact = line.startswith("=")
    domain = line[1:] if exact else line
    validate_rule_domain(domain)
    return domain, exact
