# M5 — Implementation Plan

**Status:** PLANNING ONLY — NO PRODUCTION FILTERING IMPLEMENTED  
**Date:** 2026-11-17  
**Depends on:** M4 DNS-only tunnel and truthful state model; M2 session/transport; M3 device identity; M5 source/legal approval and backend artifact contract.

---

## 1. Stop point and preconditions

This document is an implementation plan, not authorization to implement. M4 pass-through remains unchanged.

Before any filtering code is activated, all of these gates must close:

| Gate | Owner | Required evidence |
|---|---|---|
| G1 — Source/licence approval | Product/legal/security | Signed per-source provenance and redistribution decision; see `M5-source-assessment.md` |
| G2 — Adult-content product decision | Product/legal | Opt-in/default/account-policy decision and store-policy review |
| G3 — Backend artifact contract | Backend/security | Approved descriptor/route design; no contract guessing; no schema/migration until separately authorized |
| G4 — Signing key ceremony | Security/infra | HSM/offline key, access control, two-person signing, backup/recovery, keyring rotation plan |
| G5 — Privacy review | Privacy/security | No query history; category counts only; support/reporting flow does not collect domains |
| G6 — Offline/expiry policy | Product/engineering | Approved freshness window and `DEGRADED` behavior; reconcile with current backend “no expiry” rule |
| G7 — Test environment | Engineering | API 26/35 devices, controlled local artifact/HTTPS fixture, no production keys or unapproved lists |

If G1/G3 are not closed, the correct state is **M4 pass-through**. Do not ship a test list, a hard-coded bypass, or a synthesized policy.

---

## 2. Target architecture (future code)

```text
Backend policy read (M2 session, existing HTTP client)
  → PolicyDescriptor (version, URL, digest, expiry)
  → PolicyFetcher (HTTPS, bounded, staging)
  → PolicyArtifactVerifier (ECDSA, container bounds, shard hashes)
  → PolicyIndex (immutable normalized domain index)
  → PolicyStore (active/staging, state.json, atomic activation)
  → DnsProxy rule (block/forward, NXDOMAIN builder)
  → LocalProtectionMonitor (policy evidence + M4 tunnel/DNS evidence)
  → GuardrailViewModel / Home status
```

### 2.1 Likely files (not changed in this milestone)

| Area | Future file |
|---|---|
| Artifact/container parser | `android/service/vpn/.../PolicyArtifact.kt` (new) |
| Signature/keyring | `android/service/vpn/.../PolicySignature.kt`, `.../PolicyKeyring.kt` (new) |
| Domain normalization/index | `android/service/vpn/.../PolicyIndex.kt`, `.../DomainNormalizer.kt` (new) |
| Fetch/staging/atomic store | `android/service/vpn/.../PolicyStore.kt`, `.../PolicyFetcher.kt` (new) |
| DNS rule integration | `DnsProxy.kt`, `GuardrailVpnService.kt`, `DnsPacket.kt` |
| Local reasons/evidence | `android/core/model/.../Protection.kt` (reason additions only) |
| UI status | `feature/home/.../HomeScreens.kt`, `GuardrailViewModel.kt` (future) |
| Policy API descriptor | `android/core/data/.../ApiContracts.kt`, `HttpGuardrailApi` (future, after G3) |
| Backend descriptor | Future proposal only; no route/schema/migration in this milestone |

No new dependency is expected. Use platform `java.util.zip`, JCA, existing JSON parser, and existing HTTP transport.

---

## 3. Ordered tasks

### Phase A — Contract and source closure (blocking, no app filtering)

| # | Task | Acceptance | Verification |
|---|---|---|---|
| A1 | Record per-source `PROVENANCE.md` | Exact source, commit/version, licence, attribution, redistribution answer, transformation, allowlist | Link/file review |
| A2 | Legal review of GPL/CC/MPL/upstream compatibility | Written approval or rejection per source/category | Recorded decision; Q-12 closed |
| A3 | Approve category composition | Adult/ads/tracker/threat are separate; no silent merge | Product/security sign-off |
| A4 | Approve artifact descriptor contract | Additive, authenticated policy read; public immutable artifact; no domain bytes in JSON | Backend/API/security review |
| A5 | Approve expiry/freshness and state copy | `PROTECTED` only while verified/fresh; expired = `DEGRADED` | Product/security sign-off |

**No task in Phase B may merge before A1–A5 are recorded.** If legal rejects every source, stop at M4.

### Phase B — Offline artifact tooling (no app fetch)

| # | Task | Acceptance | Tests |
|---|---|---|---|
| B1 | Define canonical manifest schema and container | Deterministic bytes, bounded lengths, version/expiry/provenance fields | Golden canonical bytes; round-trip |
| B2 | Build source normalizer | IDNA A-label, lowercase, duplicate rejection, invalid-entry rejection, counts | Unit vectors; no domain logging |
| B3 | Build category shards | Sorted/unique; allowlist respected; separate hashes | Shard digest tests |
| B4 | Implement signing tool | Offline P-256 signer; signature over `GRDPOL1-MANIFEST\0` + canonical manifest; HSM integration | Known-answer signature tests; two-person procedure |
| B5 | Implement verifier | Signature, key id, digest, shard, container, version, expiry | Negative tests for each corruption |
| B6 | Generate test fixtures | Synthetic domains only; no unapproved real list | Fixture provenance and size |

B1–B6 can proceed before backend changes, but their output is not activated in production without A4.

### Phase C — Backend distribution (future authorization required)

| # | Task | Acceptance |
|---|---|---|
| C1 | Add descriptor to policy read (future proposal) | Descriptor version matches policy version; no domain bytes; 304 preserved |
| C2 | Publish immutable artifact to static HTTPS storage | Cache headers, no account identity, no cookies, access logs checked |
| C3 | Signing/publish runbook | HSM, two-person sign, artifact digest, rollback via higher version, key rotation | Audit trail |
| C4 | Revocation/rotation drill | New key accepted; removed key rejected; no unauthenticated remote key list |

C1/C2 would change the backend contract and must be separately approved. No migration or endpoint is added in this assessment.

### Phase D — Local filtering engine

| # | Task | Acceptance | Tests |
|---|---|---|---|
| D1 | Domain normalizer shared by verifier/index | Same output for producer/client vectors | JVM vectors, Unicode/punycode, invalid entries |
| D2 | Immutable suffix/exact index | Allow precedence; deterministic; bounded memory | Exact/suffix/allow/duplicate tests; 1M synthetic entries |
| D3 | Container/fetcher/staging | Size/timeout/free-space limits; no partial active | Interrupted download, storage-full, 404, slow server |
| D4 | Atomic activation | Old snapshot until rename; new index fully built | Concurrent DNS while activating |
| D5 | DNS blocked response | NXDOMAIN A/AAAA, UDP/TCP, same ID/question, no upstream call | Controlled upstream count = 0; TCP framing |
| D6 | DnsProxy integration | Pass-through when no snapshot; block when active | M4 device tests still pass |
| D7 | Policy state/reasons | No policy/expired/invalid/rollback/update failure matrix | Unit state tests; no backend upgrade |
| D8 | UI copy | Distinguishes unavailable/invalid/expired/LKG/active; no overclaim | Compose assertions and manual review |

### Phase E — Verification and release evidence

Run the M4 regression suite unchanged plus M5 tests. Required evidence:

```text
JVM: normalizer, index, container, signature, version/expiry, state
API 26 instrumentation: valid activation, blocked UDP/TCP/IPv4/IPv6, no-policy, invalid, expired, restart
API 35 instrumentation: same, plus process restart and stop/revoke
Lint/build
Exact APK hash and installed hash
Byte-level inspection: no domain strings in logs; no production private key in APK
```

No production release claim until physical-device/OEM testing and a source/provenance audit are complete.

---

## 4. Test matrix

| Area | Cases | Level |
|---|---|---|
| Domain normalization | case, trailing dot, IDN, invalid chars, overlong, duplicates, IP literal, single label | JVM |
| Matching | exact, suffix, allow override, closest suffix, disabled category, no match | JVM |
| Artifact parsing | magic, manifest length, canonical bytes, trailing data, unknown/duplicate ZIP entry, zip bomb, size cap | JVM |
| Signature | valid, modified manifest, modified payload/shard, unknown key, expired key, wrong algorithm | JVM/device |
| Version | higher accepted, equal same digest, equal different digest rejected, lower rejected | JVM |
| Expiry | fresh, expired, max lifetime, clock skew, future created_at | JVM |
| Atomicity | kill during staging, write failure, storage full, process restart | device/unit |
| DNS | blocked A/AAAA UDP/TCP, NXDOMAIN flags/ID/question, no upstream request, malformed query, allow forward | M4 device harness |
| State | no policy, invalid, expired, update failed, rollback, active, tunnel/network loss, stop/revoke | JVM + device |
| Privacy | no qname/domain in logs; no query persistence; no account id in artifact fetch | code review/test |
| API compatibility | API 26/35 signature and ZIP behavior | instrumentation |
| Regression | all M4 tests, including pass-through when no policy | both APIs |

Fixture lists are synthetic. Do not download or bundle an unapproved real blocklist for tests.

---

## 5. State/acceptance mapping

A future implementation is accepted only when:

1. With no artifact, M4 remains pass-through and `DEGRADED / PASS_THROUGH_NO_POLICY`.
2. A valid signed artifact activates atomically and only then yields `PROTECTED`.
3. Invalid signature, corruption, malformed rules, rollback, or expired artifact never activates as `PROTECTED`.
4. A fresh LKG remains active across an update failure; expiry degrades to `DEGRADED / POLICY_EXPIRED`.
5. Blocked A/AAAA over UDP and TCP receives a correct NXDOMAIN without an upstream query.
6. Allow rules override blocks; duplicate/ordering effects are deterministic.
7. No domain query is logged, persisted, or sent to the backend.
8. API 26 and API 35 suites pass; M4 IPv4/IPv6/TCP tests still pass.
9. The app contains only public keys; no private key or unapproved list is bundled.
10. UI copy states bypass limitations and never claims complete filtering.

---

## 6. Risks and open decisions

| Risk | Impact | Mitigation |
|---|---|---|
| No legally approved source | Filtering cannot ship | Gate A; remain M4 pass-through |
| GPL-3.0 artifact obligations | Commercial distribution blocked | Legal decision or use permissive sources |
| Backend has no descriptor | Client cannot discover artifact | Gate C; no guessed URL |
| Signing key compromise | Malicious policy possible | HSM, two-person signing, rotation, app update revocation |
| False positives break apps | User harm | Conservative list/category, signed allowlist, disable switch, support path |
| Large TIF list memory | Low-end device pressure | Start with Lite/TIF mini; 32 MB index cap; measure API 26 |
| Expiry vs offline enforcement | State/copy conflict | `DEGRADED` while continuing LKG; product sign-off |
| DoH/direct-IP bypass | Overclaim | Document and reflect in UI/help |
| CNAME cloaking | Bypass | Document; do not claim coverage until answer-chain parsing exists |
| System clock wrong | Expiry misclassification | 24 h skew, bounds, version ordering independent of clock |

### Undecided product/technical questions

- Exact source composition and whether any GPL-3.0 data can ship.
- Adult category default/opt-in and jurisdiction/store policy.
- Freshness window (7 days proposed) and maximum signed lifetime (14 days proposed).
- Whether Guardrail mirrors the artifact or points to upstream distribution; mirroring may change licence obligations.
- Whether a local user allowlist is required; it adds local domain storage and privacy review.
- Whether CNAME-chain blocking is required for the first release.
- Backend artifact route shape, CDN ownership, and cache/log policy.
- Whether custom per-device lists (currently rejected by Q-28) ever become part of M5.

---

## 7. Boundary

No production filtering, policy artifact, key, backend route, migration, schema, dependency, M4 behavior change, or deployment is included in this plan. The next action after this assessment is a decision on Phase A gates, not code.
