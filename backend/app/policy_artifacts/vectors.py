"""Golden conformance corpus shared by the backend and Android verifiers.

`write_corpus` builds one valid synthetic artifact and a set of hostile
variants, each signed with a throwaway key so that exactly one defect is
present. Only the *public* keyring is written; the private key exists in
memory for the duration of the call and is then discarded. Re-running the
generator therefore produces a new key and new bytes, which is intended:
nothing may depend on a stable test private key.
"""

from __future__ import annotations

import base64
import hashlib
import json
import struct
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

from app.policy_artifacts import jcs
from app.policy_artifacts.format import CHANNEL, MEDIA_TYPE, SIGNATURE_ALGORITHM, format_timestamp
from app.policy_artifacts.producer import (
    assemble,
    build_artifact,
    sign_manifest,
)
from app.policy_artifacts.signing import KeyringEntry, LocalP256Signer, Signer, build_keyring
from app.policy_artifacts.verify import ArtifactRejected, verify_artifact
from app.policy_artifacts.ziputil import RawZip, ZipEntrySpec, compress, write_zip

CREATED_AT = datetime(2026, 12, 1, 0, 0, 0, tzinfo=UTC)
VERIFY_AT = datetime(2026, 12, 2, 0, 0, 0, tzinfo=UTC)
LIFETIME = timedelta(days=7)
POLICY_VERSION = 7
KEY_ID = "m54-synthetic-test-1"
UNKNOWN_KEY_ID = "m54-synthetic-unknown"
ARTIFACT_HOST = "artifacts.example.invalid"

PROVENANCE: list[dict[str, Any]] = [
    {
        "source_id": "synthetic-m54",
        "source_url": "https://example.invalid/synthetic-m54",
        "source_revision": "m54-fixture-1",
        "retrieved_at": format_timestamp(CREATED_AT),
        "license": "CC0-1.0",
        "attribution": "Synthetic test data under the reserved .test domain; no real list.",
        "transformation": "guardrail-producer m54 normalize+sort",
        "allowlist_applied": True,
    }
]


def shard_descriptor(path: str, data: bytes, rule_count: int, method: int = 8) -> dict[str, Any]:
    return {
        "path": path,
        "sha256": hashlib.sha256(data).hexdigest(),
        "compressed_size": len(compress(data, method)),
        "size": len(data),
        "rule_count": rule_count,
    }


def unsigned_manifest(
    payload: bytes, categories: list[dict[str, Any]], **overrides: Any
) -> dict[str, Any]:
    manifest: dict[str, Any] = {
        "schema_version": 1,
        "policy_version": POLICY_VERSION,
        "channel": CHANNEL,
        "created_at": format_timestamp(CREATED_AT),
        "expires_at": format_timestamp(CREATED_AT + LIFETIME),
        "key_id": KEY_ID,
        "signature_algorithm": SIGNATURE_ALGORITHM,
        "artifact": {
            "media_type": MEDIA_TYPE,
            "sha256": hashlib.sha256(payload).hexdigest(),
            "size": len(payload),
        },
        "provenance": PROVENANCE,
        "categories": categories,
    }
    manifest.update(overrides)
    return manifest


def signed_container(unsigned: Mapping[str, Any], payload: bytes, signer: Signer) -> bytes:
    manifest = sign_manifest(unsigned, signer)
    return assemble(jcs.canonicalize(manifest), payload)


def _one_shard_artifact(
    signer: Signer,
    lines: Sequence[str],
    *,
    zip_mutator: Callable[[RawZip], None] | None = None,
    rule_count: int | None = None,
    path: str = "adult-content.block",
    manifest_overrides: Mapping[str, Any] | None = None,
    descriptor_overrides: Mapping[str, Any] | None = None,
) -> bytes:
    data = "".join(line + "\n" for line in lines).encode("ascii")
    spec = RawZip([ZipEntrySpec(path, data)])
    if zip_mutator is not None:
        zip_mutator(spec)
    payload = write_zip(spec)
    # Describe what the mutator left in place, so the defect under test is the
    # only inconsistency (e.g. the ratio bomb's manifest sizes are honest).
    shard = shard_descriptor(path, spec.entries[0].data,
                             len(lines) if rule_count is None else rule_count,
                             spec.entries[0].method)
    if descriptor_overrides:
        shard.update(descriptor_overrides)
    categories = [{"id": "adult_content", "enabled": True, "block": shard}]
    unsigned = unsigned_manifest(payload, categories, **(manifest_overrides or {}))
    return signed_container(unsigned, payload, signer)


GOOD_LINES = ["=exact.example.test", "example.test", "sub.example.test"]


def _hostile_variants(signer: Signer, valid: bytes) -> dict[str, tuple[bytes, str]]:
    """name -> (container, expected reason family). One defect each."""
    manifest_len = struct.unpack(">I", valid[8:12])[0]
    manifest_bytes = valid[12 : 12 + manifest_len]
    payload = valid[12 + manifest_len :]
    manifest = json.loads(manifest_bytes)
    unsigned = {k: v for k, v in manifest.items() if k != "signature"}

    def resign(mutate: Callable[[dict[str, Any]], None]) -> bytes:
        copy = json.loads(json.dumps(unsigned))
        mutate(copy)
        return signed_container(copy, payload, signer)

    flipped_sig = bytearray(base64.b64decode(manifest["signature"]))
    flipped_sig[-1] ^= 0x01
    bad_sig_manifest = dict(manifest, signature=base64.b64encode(bytes(flipped_sig)).decode())

    pretty = json.dumps(manifest, indent=1, sort_keys=True).encode()
    dup_key = manifest_bytes[:-1] + b',"channel":"stable"}'
    tampered_payload = bytearray(payload)
    tampered_payload[40] ^= 0x01

    def wrong_context() -> bytes:
        message = b"GRDPOL0-MANIFEST\x00" + jcs.canonicalize(unsigned)
        signature = signer.sign(message)
        bad = dict(unsigned, signature=base64.b64encode(signature).decode())
        return assemble(jcs.canonicalize(bad), payload)

    def with_entry(spec: RawZip, entry: ZipEntrySpec) -> None:
        spec.entries.append(entry)

    variants: dict[str, tuple[bytes, str]] = {
        "bad-magic": (b"GRDPOL2\x00" + valid[8:], "container"),
        "truncated-header": (valid[:10], "container"),
        "manifest-length-zero": (valid[:8] + b"\x00\x00\x00\x00" + valid[12:], "container"),
        "manifest-length-overflow": (valid[:8] + b"\x00\x04\x00\x01" + valid[12:], "container"),
        "trailing-byte": (valid + b"\x00", "payload"),
        "payload-bit-flip": (assemble(manifest_bytes, bytes(tampered_payload)), "payload"),
        "non-canonical-manifest": (assemble(pretty, payload), "manifest"),
        "duplicate-key": (assemble(dup_key, payload), "manifest"),
        "float-number": (
            assemble(manifest_bytes.replace(b'"schema_version":1', b'"schema_version":1.0'),
                     payload),
            "manifest",
        ),
        "signature-bit-flip": (assemble(jcs.canonicalize(bad_sig_manifest), payload), "signature"),
        "signature-wrong-context": (wrong_context(), "signature"),
        "unknown-key-id": (resign(lambda m: m.update(key_id=UNKNOWN_KEY_ID)), "key"),
        "unknown-manifest-field": (resign(lambda m: m.update(comment="x")), "manifest"),
        "unknown-channel": (resign(lambda m: m.update(channel="beta")), "manifest"),
        "schema-version-2": (resign(lambda m: m.update(schema_version=2)), "manifest"),
        "policy-version-zero": (resign(lambda m: m.update(policy_version=0)), "manifest"),
        "lifetime-over-14-days": (
            resign(lambda m: m.update(
                expires_at=format_timestamp(CREATED_AT + timedelta(days=14, seconds=1)))),
            "manifest",
        ),
        "created-after-expiry": (
            resign(lambda m: m.update(created_at=m["expires_at"])), "manifest"),
        "unknown-category": (
            resign(lambda m: m["categories"][0].update(id="gambling")), "manifest"),
        "provenance-http-url": (
            resign(lambda m: m["provenance"][0].update(source_url="http://example.invalid/x")),
            "manifest",
        ),
        "shard-path-traversal": (
            _one_shard_artifact(signer, GOOD_LINES, path="..", ), "manifest"),
        "shard-unsorted": (
            _one_shard_artifact(signer, ["sub.example.test", "example.test"]), "shard"),
        "shard-duplicate-rule": (
            _one_shard_artifact(signer, ["example.test", "example.test"]), "shard"),
        "shard-uppercase-rule": (_one_shard_artifact(signer, ["Example.test"]), "shard"),
        "shard-single-label": (_one_shard_artifact(signer, ["localhost"]), "shard"),
        "shard-ip-literal": (_one_shard_artifact(signer, ["127.0.0.1"]), "shard"),
        "shard-underscore": (_one_shard_artifact(signer, ["bad_name.example.test"]), "shard"),
        "shard-leading-hyphen": (_one_shard_artifact(signer, ["-bad.example.test"]), "shard"),
        "shard-wildcard": (_one_shard_artifact(signer, ["*.example.test"]), "shard"),
        "shard-trailing-dot": (_one_shard_artifact(signer, ["example.test."]), "shard"),
        "shard-bad-a-label": (_one_shard_artifact(signer, ["xn--99999999.example.test"]), "shard"),
        "shard-rule-count-mismatch": (
            _one_shard_artifact(signer, GOOD_LINES, rule_count=4), "shard"),
        "shard-crlf": (
            _one_shard_artifact(signer, ["example.test\r"]), "shard"),
        "zip-extra-entry": (
            _one_shard_artifact(signer, GOOD_LINES, zip_mutator=lambda s: with_entry(
                s, ZipEntrySpec("extra.block", b"other.test\n"))),
            "zip",
        ),
        "zip-duplicate-entry": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: s.duplicates.append(0)),
            "zip",
        ),
        "zip-encrypted-flag": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s.entries[0], "flags", 1)),
            "zip",
        ),
        "zip-data-descriptor-flag": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s.entries[0], "flags", 8)),
            "zip",
        ),
        "zip-unsupported-method": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s.entries[0], "method", 12)),
            "zip",
        ),
        "zip-extra-field": (
            _one_shard_artifact(signer, GOOD_LINES, zip_mutator=lambda s: setattr(
                s.entries[0], "extra", b"\x55\x54\x05\x00\x01\x00\x00\x00\x00")),
            "zip",
        ),
        "zip-archive-comment": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s, "archive_comment", b"hi")),
            "zip",
        ),
        "zip-symlink-attr": (
            _one_shard_artifact(signer, GOOD_LINES, zip_mutator=lambda s: setattr(
                s.entries[0], "external_attr", 0xA1FF0000)),
            "zip",
        ),
        "zip-local-name-mismatch": (
            _one_shard_artifact(signer, GOOD_LINES, zip_mutator=lambda s: setattr(
                s.entries[0], "local_name", "adult-content.allow")),
            "zip",
        ),
        "zip-crc-mismatch": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s.entries[0], "crc", 0x12345678)),
            "zip",
        ),
        "zip-ratio-bomb": (
            _one_shard_artifact(signer, ["example.test"], zip_mutator=_ratio_bomb),
            "zip",
        ),
        "zip-size-lie": (
            _one_shard_artifact(signer, GOOD_LINES,
                                zip_mutator=lambda s: setattr(s.entries[0], "usize", 10_000)),
            "zip",
        ),
        "shard-digest-mismatch": (
            _one_shard_artifact(signer, GOOD_LINES,
                                descriptor_overrides={"sha256": "0" * 64}),
            "zip",
        ),
    }
    return variants


def _ratio_bomb(spec: RawZip) -> None:
    """Replace the shard with 4 MiB of LF that deflates far beyond 100:1."""
    entry = spec.entries[0]
    entry.data = b"\n" * (4 * 1024 * 1024)


@dataclass(frozen=True)
class Corpus:
    keyring: bytes
    valid: bytes
    contradictory: bytes
    variants: dict[str, tuple[bytes, str]]


def build_corpus(source: Mapping[str, Any]) -> Corpus:
    signer = LocalP256Signer.ephemeral(KEY_ID)
    next_signer = LocalP256Signer.ephemeral("m54-synthetic-test-2")
    keyring = build_keyring(
        [
            KeyringEntry(KEY_ID, signer.public_key_spki_der(),
                         datetime(2026, 11, 1, tzinfo=UTC), datetime(2027, 6, 1, tzinfo=UTC),
                         "current"),
            KeyringEntry("m54-synthetic-test-2", next_signer.public_key_spki_der(),
                         datetime(2027, 5, 1, tzinfo=UTC), datetime(2027, 12, 1, tzinfo=UTC),
                         "next"),
        ]
    )
    built = build_artifact(
        source=source,
        policy_version=POLICY_VERSION,
        created_at=CREATED_AT,
        lifetime=LIFETIME,
        provenance=PROVENANCE,
        signer=signer,
        keyring=keyring,
    )
    # RV-05: a signed artifact with the same rule in block and allow. The
    # producer refuses to build it; the client must fail closed to block.
    contradictory = _contradictory(signer)
    return Corpus(keyring, built.container, contradictory,
                  _hostile_variants(signer, built.container))


def _contradictory(signer: Signer) -> bytes:
    block = b"example.test\n"
    allow = b"example.test\n"
    payload = write_zip(RawZip([ZipEntrySpec("adult-content.allow", allow),
                                ZipEntrySpec("adult-content.block", block)]))
    categories = [{
        "id": "adult_content", "enabled": True,
        "block": shard_descriptor("adult-content.block", block, 1),
        "allow": shard_descriptor("adult-content.allow", allow, 1),
    }]
    return signed_container(unsigned_manifest(payload, categories), payload, signer)


def descriptor_for(container: bytes, manifest: Mapping[str, Any]) -> dict[str, Any]:
    return {
        "schema_version": 1,
        "url": f"https://{ARTIFACT_HOST}/policies/{manifest['policy_version']}/"
               f"{manifest['artifact']['sha256'][:16]}.grdpol",
        "sha256": manifest["artifact"]["sha256"],
        "size": manifest["artifact"]["size"],
        "key_id": manifest["key_id"],
        "expires_at": manifest["expires_at"],
        "categories": [c["id"] for c in manifest["categories"] if c["enabled"]],
    }


def write_corpus(source_path: Path, out_dir: Path) -> dict[str, Any]:
    source = json.loads(source_path.read_text())
    corpus = build_corpus(source)
    out_dir.mkdir(parents=True, exist_ok=True)
    for stale in out_dir.glob("*.grdpol"):
        stale.unlink()
    (out_dir / "keyring.json").write_bytes(corpus.keyring)
    (out_dir / "valid.grdpol").write_bytes(corpus.valid)
    (out_dir / "contradictory.grdpol").write_bytes(corpus.contradictory)
    manifest_len = struct.unpack(">I", corpus.valid[8:12])[0]
    manifest = json.loads(corpus.valid[12 : 12 + manifest_len])
    rejections = []
    for name, (container, family) in sorted(corpus.variants.items()):
        try:
            verify_artifact(container, keyring=corpus.keyring, now=VERIFY_AT)
        except ArtifactRejected as exc:
            reason = exc.reason
        else:  # pragma: no cover - generator self-check
            raise AssertionError(f"variant {name} unexpectedly verified")
        (out_dir / f"reject-{name}.grdpol").write_bytes(container)
        # The Kotlin verifier must reject each variant with this same reason.
        rejections.append({"file": f"reject-{name}.grdpol", "family": family, "reason": reason})
    index = {
        "verify_at": format_timestamp(VERIFY_AT),
        "valid": {
            "file": "valid.grdpol",
            "policy_version": POLICY_VERSION,
            "sha256": manifest["artifact"]["sha256"],
            "expected": source["expected"],
            "descriptor": descriptor_for(corpus.valid, manifest),
        },
        "contradictory": {"file": "contradictory.grdpol", "qname": "example.test",
                          "decision": "block", "category": "adult_content"},
        "rejections": rejections,
        "note": "Synthetic .test domains and a throwaway key. No private key is stored.",
    }
    (out_dir / "vectors.json").write_text(json.dumps(index, indent=2, sort_keys=True) + "\n")
    return index
