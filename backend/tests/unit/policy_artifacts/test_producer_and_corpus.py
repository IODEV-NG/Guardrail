"""Producer, reference verifier and the golden corpus (M5.4 synthetic slice)."""

from __future__ import annotations

import json
import struct
from datetime import timedelta
from pathlib import Path

import pytest

from app.policy_artifacts.format import RuleError, normalize_source_rule
from app.policy_artifacts.matcher import PolicyMatcher
from app.policy_artifacts.producer import ProducerError, build_artifact
from app.policy_artifacts.signing import LocalP256Signer
from app.policy_artifacts.vectors import (
    CREATED_AT,
    LIFETIME,
    PROVENANCE,
    VERIFY_AT,
    build_corpus,
    write_corpus,
)
from app.policy_artifacts.verify import ArtifactRejected, verify_artifact

ROOT = Path(__file__).resolve().parents[4]
SOURCE = ROOT / "backend/tests/fixtures/policy/synthetic_source.json"
COMMITTED = ROOT / "android/core/policy/src/test/resources/grdpol"


@pytest.fixture(scope="module")
def source() -> dict:
    return json.loads(SOURCE.read_text())


@pytest.fixture(scope="module")
def corpus(source: dict):  # type: ignore[no-untyped-def]
    return build_corpus(source)


def test_valid_artifact_verifies_and_matches_expected(corpus, source) -> None:  # type: ignore[no-untyped-def]
    verified = verify_artifact(corpus.valid, keyring=corpus.keyring, now=VERIFY_AT)
    assert verified.expired is False
    matcher = PolicyMatcher(verified.rules)
    for case in source["expected"]:
        decision = matcher.decide(case["qname"])
        assert (decision.blocked, decision.category) == (
            case["decision"] == "block",
            case.get("category"),
        ), case["qname"]


def test_every_hostile_variant_is_rejected(corpus) -> None:  # type: ignore[no-untyped-def]
    assert len(corpus.variants) >= 40
    for name, (container, _family) in corpus.variants.items():
        with pytest.raises(ArtifactRejected):
            verify_artifact(container, keyring=corpus.keyring, now=VERIFY_AT)
        assert name


def test_contradictory_artifact_rejected_by_producer_side_but_matcher_blocks(corpus) -> None:  # type: ignore[no-untyped-def]
    with pytest.raises(ArtifactRejected, match="contradictory_rules"):
        verify_artifact(corpus.contradictory, keyring=corpus.keyring, now=VERIFY_AT)
    rules = {"adult_content": {"block": [("example.test", False)],
                               "allow": [("example.test", False)]}}
    assert PolicyMatcher(rules).decide("example.test").blocked  # RV-05: fail closed


def test_producer_is_deterministic_for_one_key(source) -> None:  # type: ignore[no-untyped-def]
    signer = LocalP256Signer.ephemeral("m54-det")
    first = build_artifact(source=source, policy_version=3, created_at=CREATED_AT,
                           lifetime=LIFETIME, provenance=PROVENANCE, signer=signer)
    second = build_artifact(source=source, policy_version=3, created_at=CREATED_AT,
                            lifetime=LIFETIME, provenance=PROVENANCE, signer=signer)
    # ECDSA signatures are randomized; payload and unsigned manifest are not.
    assert first.payload == second.payload
    assert {k: v for k, v in first.manifest.items() if k != "signature"} == {
        k: v for k, v in second.manifest.items() if k != "signature"
    }


def test_producer_rejects_contradiction_and_bad_rules() -> None:
    signer = LocalP256Signer.ephemeral("m54-bad")
    common = dict(policy_version=1, created_at=CREATED_AT, lifetime=LIFETIME,
                  provenance=PROVENANCE, signer=signer)
    with pytest.raises(ProducerError, match="contradictory_rules"):
        build_artifact(source={"categories": {"adult_content": {
            "block": ["example.test"], "allow": ["EXAMPLE.test."]}}}, **common)
    with pytest.raises(ProducerError, match="unknown_category"):
        build_artifact(source={"categories": {"gambling": {"block": ["a.test"]}}}, **common)
    with pytest.raises(ProducerError, match="lifetime"):
        build_artifact(source={"categories": {"adult_content": {"block": ["a.test"]}}},
                       **{**common, "lifetime": timedelta(days=15)})


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("Example.COM.", ("example.com", False)),
        ("*.example.com", ("example.com", False)),
        ("=Example.COM", ("example.com", True)),
    ],
)
def test_normalization_examples(raw: str, expected: tuple[str, bool]) -> None:
    assert normalize_source_rule(raw) == expected


@pytest.mark.parametrize(
    "raw",
    ["example.com..", "-bad.example", "bad-.example", "bad_name.example", "127.0.0.1",
     "localhost", "example.com/path", "bücher.example", "xn--99999999.example"],
)
def test_normalization_rejections(raw: str) -> None:
    with pytest.raises(RuleError):
        normalize_source_rule(raw)


def test_committed_corpus_is_consistent() -> None:
    """The Android copy must be a corpus this generator accepts and rejects alike."""
    index = json.loads((COMMITTED / "vectors.json").read_text())
    keyring = (COMMITTED / "keyring.json").read_bytes()
    valid = (COMMITTED / index["valid"]["file"]).read_bytes()
    verify_artifact(valid, keyring=keyring, now=VERIFY_AT)
    manifest_len = struct.unpack(">I", valid[8:12])[0]
    assert json.loads(valid[12 : 12 + manifest_len])["artifact"]["sha256"] == index["valid"][
        "sha256"
    ]
    for entry in index["rejections"]:
        with pytest.raises(ArtifactRejected):
            verify_artifact((COMMITTED / entry["file"]).read_bytes(), keyring=keyring,
                            now=VERIFY_AT)
    assert not list(COMMITTED.glob("*private*"))
    assert b"PRIVATE KEY" not in keyring


def test_write_corpus_round_trip(tmp_path: Path) -> None:
    index = write_corpus(SOURCE, tmp_path)
    assert (tmp_path / "valid.grdpol").exists()
    assert len(index["rejections"]) == len(list(tmp_path.glob("reject-*.grdpol")))
