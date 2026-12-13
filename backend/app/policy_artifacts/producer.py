"""Build a signed `GRDPOL1` artifact from a rule source.

Pipeline (M5.1-PREC §3.1): normalize → reject conflicts → dedupe → sort →
one shard per (category, effect) → deterministic ZIP → manifest → JCS →
sign → container → verify our own output before returning it.

The synthetic source format is:

    {"categories": {"adult_content": {"block": ["example.test", "=x.test"],
                                      "allow": ["ok.example.test"]}}}

Production swaps the source (a reviewed, licensed list snapshot) and the
`Signer`; this module does not change.
"""

from __future__ import annotations

import hashlib
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

from app.policy_artifacts import jcs
from app.policy_artifacts.format import (
    CATEGORY_ORDER,
    CHANNEL,
    MAGIC,
    MAX_LIFETIME_SECONDS,
    MAX_TOTAL_RULES,
    MEDIA_TYPE,
    SCHEMA_VERSION,
    SIGNATURE_ALGORITHM,
    SIGNING_CONTEXT,
    format_timestamp,
    normalize_source_rule,
    rule_line,
    rule_sort_key,
)
from app.policy_artifacts.signing import Signer
from app.policy_artifacts.ziputil import RawZip, ZipEntrySpec, compress, write_zip


class ProducerError(ValueError):
    """The source cannot be turned into a valid artifact. `reason` is log-safe."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


@dataclass(frozen=True)
class BuiltArtifact:
    container: bytes
    manifest: dict[str, Any]  # signed manifest, including `signature`
    manifest_bytes: bytes
    payload: bytes

    @property
    def sha256(self) -> str:
        return str(self.manifest["artifact"]["sha256"])


def shard_path(category: str, effect: str) -> str:
    return f"{category.replace('_', '-')}.{effect}"


def _normalize_rules(entries: Sequence[str]) -> list[tuple[str, bool]]:
    seen: set[tuple[str, bool]] = set()
    for raw in entries:
        if not isinstance(raw, str):
            raise ProducerError("rule_not_string")
        seen.add(normalize_source_rule(raw))
    return sorted(seen, key=lambda rule: rule_sort_key(*rule))


def _shard_bytes(rules: list[tuple[str, bool]]) -> bytes:
    return "".join(rule_line(domain, exact) + "\n" for domain, exact in rules).encode("ascii")


def build_payload(
    source_categories: Mapping[str, Mapping[str, Sequence[str]]],
) -> tuple[bytes, list[dict[str, Any]]]:
    """Return the deterministic ZIP payload and the manifest `categories` list."""
    unknown = set(source_categories) - set(CATEGORY_ORDER)
    if unknown:
        raise ProducerError("unknown_category")
    shards: list[tuple[str, bytes, int]] = []
    categories: list[dict[str, Any]] = []
    total_rules = 0
    for category in CATEGORY_ORDER:
        spec = source_categories.get(category)
        if spec is None:
            continue
        if set(spec) - {"block", "allow"}:
            raise ProducerError("unknown_category_field")
        block = _normalize_rules(spec.get("block", []))
        allow = _normalize_rules(spec.get("allow", []))
        if not block:
            # A category with no block rules is omitted, never enabled-empty.
            continue
        if set(block) & set(allow):
            raise ProducerError("contradictory_rules")  # M5.1-PREC-03 / RV-05
        entry: dict[str, Any] = {"id": category, "enabled": True}
        for effect, rules in (("block", block), ("allow", allow)):
            if not rules:
                continue
            data = _shard_bytes(rules)
            path = shard_path(category, effect)
            shards.append((path, data, len(rules)))
            entry[effect] = {
                "path": path,
                "sha256": hashlib.sha256(data).hexdigest(),
                "size": len(data),
                "rule_count": len(rules),
            }
            total_rules += len(rules)
        categories.append(entry)
    if not categories:
        raise ProducerError("no_categories")
    if total_rules > MAX_TOTAL_RULES:
        raise ProducerError("too_many_rules")

    entries = [ZipEntrySpec(path, data) for path, data, _count in sorted(shards)]
    compressed = {entry.name: len(compress(entry.data, entry.method)) for entry in entries}
    for entry in categories:
        for effect in ("block", "allow"):
            if effect in entry:
                entry[effect]["compressed_size"] = compressed[entry[effect]["path"]]
    return write_zip(RawZip(entries)), categories


def signing_input(manifest_without_signature: Mapping[str, Any]) -> bytes:
    return SIGNING_CONTEXT + jcs.canonicalize(dict(manifest_without_signature))


def assemble(manifest_bytes: bytes, payload: bytes) -> bytes:
    return MAGIC + len(manifest_bytes).to_bytes(4, "big") + manifest_bytes + payload


def sign_manifest(unsigned: Mapping[str, Any], signer: Signer) -> dict[str, Any]:
    import base64

    if "signature" in unsigned:
        raise ProducerError("already_signed")
    signature = signer.sign(signing_input(unsigned))
    signed = dict(unsigned)
    signed["signature"] = base64.b64encode(signature).decode("ascii")
    return signed


def build_artifact(
    *,
    source: Mapping[str, Any],
    policy_version: int,
    created_at: datetime,
    lifetime: timedelta,
    provenance: Sequence[Mapping[str, Any]],
    signer: Signer,
    keyring: bytes | None = None,
) -> BuiltArtifact:
    """Build, sign and self-verify an artifact.

    `keyring` defaults to a one-key ring for `signer`, valid around
    `created_at`, so tests can self-verify without a separate ring.
    """
    if not 0 < lifetime.total_seconds() <= MAX_LIFETIME_SECONDS:
        raise ProducerError("lifetime")
    categories_source = source.get("categories")
    if not isinstance(categories_source, Mapping):
        raise ProducerError("source_categories")
    payload, categories = build_payload(categories_source)
    unsigned = {
        "schema_version": SCHEMA_VERSION,
        "policy_version": policy_version,
        "channel": CHANNEL,
        "created_at": format_timestamp(created_at),
        "expires_at": format_timestamp(created_at + lifetime),
        "key_id": signer.key_id,
        "signature_algorithm": SIGNATURE_ALGORITHM,
        "artifact": {
            "media_type": MEDIA_TYPE,
            "sha256": hashlib.sha256(payload).hexdigest(),
            "size": len(payload),
        },
        "provenance": [dict(entry) for entry in provenance],
        "categories": categories,
    }
    manifest = sign_manifest(unsigned, signer)
    manifest_bytes = jcs.canonicalize(manifest)
    container = assemble(manifest_bytes, payload)

    from app.policy_artifacts.signing import KeyringEntry, build_keyring
    from app.policy_artifacts.verify import verify_artifact

    ring = keyring or build_keyring(
        [
            KeyringEntry(
                key_id=signer.key_id,
                public_key_spki_der=signer.public_key_spki_der(),
                not_before=created_at - timedelta(days=1),
                not_after=created_at + lifetime + timedelta(days=1),
                status="current",
            )
        ]
    )
    # The producer never publishes an artifact the client contract would reject.
    verify_artifact(container, keyring=ring, now=created_at)
    return BuiltArtifact(
        container=container, manifest=manifest, manifest_bytes=manifest_bytes, payload=payload
    )
