"""Reference verifier for `GRDPOL1` artifacts.

The producer runs this on its own output before anything is published, and the
backend tests use it. The Android verifier (`android/core/policy`) is an
independent implementation of the same contract; the golden vectors keep the
two in step. Every failure raises `ArtifactRejected` with a short, log-safe
reason and never echoes artifact contents.
"""

from __future__ import annotations

import base64
import binascii
import hashlib
import struct
import zlib
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

from app.policy_artifacts import jcs
from app.policy_artifacts.format import (
    CATEGORY_ORDER,
    CHANNEL,
    KEY_ID_RE,
    MAGIC,
    MAX_CENTRAL_DIRECTORY_BYTES,
    MAX_COMPRESSION_RATIO,
    MAX_CONTAINER_BYTES,
    MAX_LIFETIME_SECONDS,
    MAX_LINE_BYTES,
    MAX_MANIFEST_BYTES,
    MAX_PAYLOAD_BYTES,
    MAX_POLICY_VERSION,
    MAX_SHARD_BYTES,
    MAX_SIGNATURE_BYTES,
    MAX_TOTAL_RULES,
    MAX_TOTAL_UNCOMPRESSED_BYTES,
    MAX_ZIP_ENTRIES,
    MEDIA_TYPE,
    SCHEMA_VERSION,
    SHA256_HEX_RE,
    SHARD_PATH_RE,
    SIGNATURE_ALGORITHM,
    SIGNING_CONTEXT,
    RuleError,
    parse_rule_line,
    parse_timestamp,
    rule_sort_key,
)
from app.policy_artifacts.signing import verify_signature

FUTURE_SKEW = timedelta(hours=24)

_MANIFEST_KEYS = {
    "schema_version",
    "policy_version",
    "channel",
    "created_at",
    "expires_at",
    "key_id",
    "signature_algorithm",
    "artifact",
    "provenance",
    "categories",
    "signature",
}
_ARTIFACT_KEYS = {"media_type", "sha256", "size"}
_PROVENANCE_KEYS = {
    "source_id",
    "source_url",
    "source_revision",
    "retrieved_at",
    "license",
    "attribution",
    "transformation",
    "allowlist_applied",
}
_SHARD_KEYS = {"path", "sha256", "compressed_size", "size", "rule_count"}


class ArtifactRejected(ValueError):
    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class VerifiedArtifact:
    manifest: dict[str, Any]
    # category id -> effect ("block"/"allow") -> sorted (domain, exact) rules
    rules: dict[str, dict[str, list[tuple[str, bool]]]]
    expired: bool


def _require(condition: bool, reason: str) -> None:
    if not condition:
        raise ArtifactRejected(reason)


def _int(value: Any, low: int, high: int, reason: str) -> int:
    _require(isinstance(value, int) and not isinstance(value, bool), reason)
    _require(low <= value <= high, reason)
    return int(value)


def _str(value: Any, reason: str, max_len: int = 2048) -> str:
    _require(isinstance(value, str) and 0 < len(value) <= max_len, reason)
    return str(value)


def _timestamp(value: Any, reason: str) -> datetime:
    try:
        return parse_timestamp(_str(value, reason, 20))
    except ValueError:
        raise ArtifactRejected(reason) from None


def split_container(container: bytes) -> tuple[bytes, bytes]:
    _require(len(container) <= MAX_CONTAINER_BYTES, "container_too_large")
    _require(len(container) >= len(MAGIC) + 4 + 2, "container_truncated")
    _require(container[: len(MAGIC)] == MAGIC, "bad_magic")
    (manifest_len,) = struct.unpack(">I", container[8:12])
    _require(1 <= manifest_len <= MAX_MANIFEST_BYTES, "manifest_length")
    _require(len(container) > 12 + manifest_len, "container_truncated")
    payload = container[12 + manifest_len :]
    _require(1 <= len(payload) <= MAX_PAYLOAD_BYTES, "payload_length")
    return container[12 : 12 + manifest_len], payload


def parse_keyring(keyring: bytes, now: datetime) -> dict[str, tuple[bytes, datetime, datetime]]:
    try:
        document = jcs.parse(keyring)
    except jcs.CanonicalJsonError:
        raise ArtifactRejected("keyring_json") from None
    _require(isinstance(document, dict), "keyring_shape")
    assert isinstance(document, dict)
    _require(set(document) == {"schema_version", "keys"}, "keyring_shape")
    _require(document["schema_version"] == 1, "keyring_version")
    keys = document["keys"]
    _require(isinstance(keys, list) and 1 <= len(keys) <= 8, "keyring_size")
    result: dict[str, tuple[bytes, datetime, datetime]] = {}
    statuses: list[str] = []
    for entry in keys:
        _require(isinstance(entry, dict), "keyring_shape")
        _require(
            set(entry)
            == {
                "key_id",
                "algorithm",
                "public_key_spki_der_base64",
                "not_before",
                "not_after",
                "status",
            },
            "keyring_shape",
        )
        key_id = _str(entry["key_id"], "keyring_key_id", 64)
        _require(bool(KEY_ID_RE.match(key_id)), "keyring_key_id")
        _require(key_id not in result, "keyring_duplicate_id")
        _require(entry["algorithm"] == SIGNATURE_ALGORITHM, "keyring_algorithm")
        _require(entry["status"] in ("current", "next"), "keyring_status")
        statuses.append(entry["status"])
        try:
            spki = base64.b64decode(entry["public_key_spki_der_base64"], validate=True)
        except (binascii.Error, ValueError, TypeError):
            raise ArtifactRejected("keyring_key") from None
        not_before = _timestamp(entry["not_before"], "keyring_window")
        not_after = _timestamp(entry["not_after"], "keyring_window")
        _require(not_before < not_after, "keyring_window")
        result[key_id] = (spki, not_before, not_after)
    _require(statuses.count("current") == 1 and statuses.count("next") <= 1, "keyring_status")
    _require(len({value[0] for value in result.values()}) == len(result), "keyring_duplicate_key")
    return result


def _validate_manifest(manifest: Mapping[str, Any]) -> None:
    _require(set(manifest) == _MANIFEST_KEYS, "manifest_keys")
    _require(manifest["schema_version"] == SCHEMA_VERSION, "schema_version")
    _int(manifest["policy_version"], 1, MAX_POLICY_VERSION, "policy_version")
    _require(manifest["channel"] == CHANNEL, "channel")
    created = _timestamp(manifest["created_at"], "created_at")
    expires = _timestamp(manifest["expires_at"], "expires_at")
    _require(created < expires, "lifetime")
    _require((expires - created).total_seconds() <= MAX_LIFETIME_SECONDS, "lifetime")
    _require(bool(KEY_ID_RE.match(_str(manifest["key_id"], "key_id", 64))), "key_id")
    _require(manifest["signature_algorithm"] == SIGNATURE_ALGORITHM, "signature_algorithm")

    artifact = manifest["artifact"]
    _require(isinstance(artifact, dict) and set(artifact) == _ARTIFACT_KEYS, "artifact_keys")
    _require(artifact["media_type"] == MEDIA_TYPE, "media_type")
    _require(bool(SHA256_HEX_RE.match(_str(artifact["sha256"], "artifact_sha256", 64))),
             "artifact_sha256")
    _int(artifact["size"], 1, MAX_PAYLOAD_BYTES, "artifact_size")

    provenance = manifest["provenance"]
    _require(isinstance(provenance, list) and 1 <= len(provenance) <= 32, "provenance")
    for entry in provenance:
        _require(isinstance(entry, dict) and set(entry) == _PROVENANCE_KEYS, "provenance")
        for key in _PROVENANCE_KEYS - {"allowlist_applied", "retrieved_at", "attribution"}:
            _str(entry[key], "provenance", 2048)
        _str(entry["attribution"], "provenance", 1024)
        _timestamp(entry["retrieved_at"], "provenance")
        _require(isinstance(entry["allowlist_applied"], bool), "provenance")
        _require(entry["source_url"].startswith("https://"), "provenance_url")

    categories = manifest["categories"]
    _require(isinstance(categories, list) and 1 <= len(categories) <= 8, "categories")
    seen: set[str] = set()
    paths: set[str] = set()
    for entry in categories:
        _require(isinstance(entry, dict), "category_shape")
        _require(entry.get("id") in CATEGORY_ORDER, "category_id")
        _require(entry["id"] not in seen, "category_duplicate")
        seen.add(entry["id"])
        _require(isinstance(entry.get("enabled"), bool), "category_shape")
        if entry["enabled"]:
            _require(set(entry) in ({"id", "enabled", "block"},
                                    {"id", "enabled", "block", "allow"}), "category_shape")
        else:
            _require(set(entry) == {"id", "enabled"}, "category_shape")
            continue
        for effect in ("block", "allow"):
            if effect not in entry:
                continue
            shard = entry[effect]
            _require(isinstance(shard, dict) and set(shard) == _SHARD_KEYS, "shard_keys")
            path = _str(shard["path"], "shard_path", 64)
            _require(bool(SHARD_PATH_RE.match(path)) and path not in (".", ".."), "shard_path")
            _require(path not in paths, "shard_duplicate")
            paths.add(path)
            _require(bool(SHA256_HEX_RE.match(_str(shard["sha256"], "shard_sha256", 64))),
                     "shard_sha256")
            _int(shard["compressed_size"], 1, MAX_SHARD_BYTES, "shard_size")
            _int(shard["size"], 1, MAX_SHARD_BYTES, "shard_size")
            _int(shard["rule_count"], 1, MAX_TOTAL_RULES, "shard_rule_count")


@dataclass(frozen=True)
class _ZipEntry:
    name: str
    method: int
    crc: int
    compressed_size: int
    size: int
    data_start: int


def _read_zip(payload: bytes, expected: Mapping[str, Mapping[str, Any]]) -> dict[str, bytes]:
    _require(len(payload) >= 22, "zip_truncated")
    eocd = len(payload) - 22
    (sig, disk, cd_disk, disk_entries, entries, cd_size, cd_offset, comment_len) = struct.unpack(
        "<IHHHHIIH", payload[eocd:]
    )
    _require(sig == 0x06054B50, "zip_eocd")
    _require(comment_len == 0, "zip_comment")
    _require(disk == 0 and cd_disk == 0 and disk_entries == entries, "zip_multidisk")
    _require(1 <= entries <= MAX_ZIP_ENTRIES, "zip_entry_count")
    _require(cd_size <= MAX_CENTRAL_DIRECTORY_BYTES, "zip_cd_size")
    _require(cd_offset + cd_size == eocd, "zip_cd_bounds")

    parsed: list[_ZipEntry] = []
    cursor = cd_offset
    for _ in range(entries):
        _require(cursor + 46 <= eocd, "zip_cd_bounds")
        fields = struct.unpack("<IHHHHHHIIIHHHHHII", payload[cursor : cursor + 46])
        (c_sig, _made_by, _needed, flags, method, _time, _date, crc, csize, usize,
         name_len, extra_len, comment, disk_start, internal, external, local_off) = fields
        _require(c_sig == 0x02014B50, "zip_cd_signature")
        _require(flags & ~0x0006 == 0, "zip_flags")
        _require(method in (0, 8), "zip_method")
        _require(extra_len == 0 and comment == 0, "zip_extra")
        _require(disk_start == 0 and internal == 0 and external == 0, "zip_attributes")
        _require(csize != 0xFFFFFFFF and usize != 0xFFFFFFFF, "zip64")
        name_bytes = payload[cursor + 46 : cursor + 46 + name_len]
        _require(len(name_bytes) == name_len and name_bytes.isascii(), "zip_name")
        name = name_bytes.decode("ascii")
        _require(name in expected, "zip_unexpected_entry")
        _require(all(entry.name != name for entry in parsed), "zip_duplicate_entry")
        cursor += 46 + name_len

        _require(local_off + 30 <= cd_offset, "zip_local_bounds")
        local = struct.unpack("<IHHHHHIIIHH", payload[local_off : local_off + 30])
        (l_sig, _l_needed, l_flags, l_method, _lt, _ld, l_crc, l_csize, l_usize,
         l_name_len, l_extra_len) = local
        _require(l_sig == 0x04034B50, "zip_local_signature")
        _require((l_flags, l_method, l_crc, l_csize, l_usize) ==
                 (flags, method, crc, csize, usize), "zip_local_mismatch")
        _require(l_extra_len == 0, "zip_extra")
        _require(payload[local_off + 30 : local_off + 30 + l_name_len] == name_bytes,
                 "zip_local_mismatch")
        data_start = local_off + 30 + l_name_len
        _require(data_start + csize <= cd_offset, "zip_local_bounds")
        if method == 0:
            _require(csize == usize, "zip_stored_size")
        parsed.append(_ZipEntry(name, method, crc, csize, usize, data_start))
    _require(cursor == eocd, "zip_cd_bounds")
    _require({entry.name for entry in parsed} == set(expected), "zip_missing_entry")

    ranges = sorted(
        (entry.data_start - 30 - len(entry.name), entry.data_start + entry.compressed_size)
        for entry in parsed
    )
    for (_, end), (start, _) in zip(ranges, ranges[1:], strict=False):
        _require(end <= start, "zip_overlap")

    total = sum(entry.size for entry in parsed)
    _require(total <= MAX_TOTAL_UNCOMPRESSED_BYTES, "zip_total_size")
    result: dict[str, bytes] = {}
    for entry in parsed:
        descriptor = expected[entry.name]
        _require(entry.size == descriptor["size"], "shard_size_mismatch")
        _require(entry.compressed_size == descriptor["compressed_size"], "shard_size_mismatch")
        _require(entry.size <= MAX_SHARD_BYTES, "shard_size")
        _require(entry.size <= MAX_COMPRESSION_RATIO * max(entry.compressed_size, 1),
                 "zip_ratio")
        raw = payload[entry.data_start : entry.data_start + entry.compressed_size]
        if entry.method == 0:
            data = raw
        else:
            inflater = zlib.decompressobj(-15)
            try:
                data = inflater.decompress(raw, entry.size + 1)
            except zlib.error:
                raise ArtifactRejected("zip_inflate") from None
            _require(inflater.eof and not inflater.unconsumed_tail and not inflater.unused_data,
                     "zip_inflate")
        _require(len(data) == entry.size, "shard_size_mismatch")
        _require(zlib.crc32(data) == entry.crc, "zip_crc")
        _require(hashlib.sha256(data).hexdigest() == descriptor["sha256"], "shard_digest")
        result[entry.name] = data
    return result


def parse_shard(data: bytes, rule_count: int) -> list[tuple[str, bool]]:
    _require(data.endswith(b"\n"), "shard_final_lf")
    lines = data[:-1].split(b"\n")
    _require(len(lines) == rule_count, "shard_rule_count")
    rules: list[tuple[str, bool]] = []
    previous: tuple[bytes, int] | None = None
    for line in lines:
        _require(0 < len(line) <= MAX_LINE_BYTES, "shard_line")
        _require(line.isascii(), "shard_line")
        try:
            rule = parse_rule_line(line.decode("ascii"))
        except RuleError as exc:
            raise ArtifactRejected(f"rule_{exc.reason}") from None
        key = rule_sort_key(*rule)
        _require(previous is None or key > previous, "shard_order")
        previous = key
        rules.append(rule)
    return rules


def verify_artifact(container: bytes, *, keyring: bytes, now: datetime) -> VerifiedArtifact:
    manifest_bytes, payload = split_container(container)
    try:
        parsed = jcs.parse(manifest_bytes)
    except jcs.CanonicalJsonError as exc:
        raise ArtifactRejected(f"manifest_{exc.reason}") from None
    _require(isinstance(parsed, dict), "manifest_shape")
    assert isinstance(parsed, dict)
    _require(jcs.canonicalize(parsed) == manifest_bytes, "manifest_not_canonical")
    _validate_manifest(parsed)

    keys = parse_keyring(keyring, now)
    key = keys.get(parsed["key_id"])
    _require(key is not None, "unknown_key")
    assert key is not None
    spki, not_before, not_after = key
    _require(not_before <= now <= not_after, "key_window")

    try:
        signature = base64.b64decode(parsed["signature"], validate=True)
    except (binascii.Error, ValueError, TypeError):
        raise ArtifactRejected("signature_encoding") from None
    _require(base64.b64encode(signature).decode("ascii") == parsed["signature"],
             "signature_encoding")
    _require(0 < len(signature) <= MAX_SIGNATURE_BYTES, "signature_length")
    unsigned = {k: v for k, v in parsed.items() if k != "signature"}
    _require(verify_signature(spki, signature, SIGNING_CONTEXT + jcs.canonicalize(unsigned)),
             "signature_invalid")

    artifact = parsed["artifact"]
    _require(artifact["size"] == len(payload), "payload_size")
    _require(hashlib.sha256(payload).hexdigest() == artifact["sha256"], "payload_digest")

    created = parse_timestamp(parsed["created_at"])
    _require(created <= now + FUTURE_SKEW, "created_in_future")

    expected: dict[str, Mapping[str, Any]] = {}
    for category in parsed["categories"]:
        for effect in ("block", "allow"):
            if category["enabled"] and effect in category:
                expected[category[effect]["path"]] = category[effect]
    shards = _read_zip(payload, expected)
    total = 0
    rules: dict[str, dict[str, list[tuple[str, bool]]]] = {}
    for category in parsed["categories"]:
        if not category["enabled"]:
            continue
        per_effect: dict[str, list[tuple[str, bool]]] = {}
        for effect in ("block", "allow"):
            if effect in category:
                descriptor = category[effect]
                per_effect[effect] = parse_shard(shards[descriptor["path"]],
                                                 descriptor["rule_count"])
                total += descriptor["rule_count"]
        if "allow" in per_effect:
            _require(not set(per_effect["block"]) & set(per_effect["allow"]),
                     "contradictory_rules")
        rules[category["id"]] = per_effect
    _require(total <= MAX_TOTAL_RULES, "too_many_rules")
    return VerifiedArtifact(
        manifest=parsed,
        rules=rules,
        expired=now > parse_timestamp(parsed["expires_at"]),
    )
