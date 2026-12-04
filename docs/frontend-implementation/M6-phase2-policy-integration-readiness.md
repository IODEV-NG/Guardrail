# Android M6 Phase 2 — Policy Integration Readiness

**Status:** **NOT READY — PLANNING COMPLETE, IMPLEMENTATION BLOCKED**
**Date:** 2026-11-21
**Scope:** Architecture and implementation-readiness assessment only. No Android runtime, backend, schema, API, dependency, signing, policy-artifact, or enforcement change was made.
**Milestone:** Android M6 Phase 2 policy integration readiness. This document does not redefine Android M6 or the backend M5/M6 milestones.

---

## 1. Verdict

Policy integration is **NOT READY**.

The design is sufficiently complete to review, but no policy path can be implemented or activated today:

1. **No M5 approval is recorded.** All 19 items are `AWAITING`; received approvals are **0**. See [the approval evidence register](M5.3-approval-evidence-register.md) and [the dependency matrix](M6-phase2-approval-dependency-matrix.md).
2. **The backend has no artifact descriptor or artifact distribution path.** The implemented policy endpoint returns flags, a per-device version, and `updated_at`. It has no URL, digest, size, key id, signature metadata, expiry, category shard list, or artifact bytes.
3. **The current backend says policies never expire.** The M5.1 design requires signed `expires_at` and treats expiry as a hard freshness boundary. This is an unresolved contract conflict, not an implementation detail.
4. **Android has no policy fetch, verifier, parser, keyring, installer, index, or policy snapshot.**
5. **The running DNS-only tunnel is pass-through.** It calls the local monitor with `policyVerified = false`; a healthy tunnel therefore reports `DEGRADED / PASS_THROUGH_NO_POLICY`.
6. **The heartbeat path is deliberately not policy-capable yet.** It forces `policyVersion = 0`, and its mapper converts a local `PROTECTED` result to `UNVERIFIED`. It cannot acknowledge a policy version or support policy-backed `PROTECTED`.

**Policy-backed `PROTECTED` must remain unavailable.** A DNS-only pass-through tunnel must continue to report `DEGRADED` with `PASS_THROUGH_NO_POLICY`.

The only work that can proceed safely is approval closure, documentation reconciliation once authorized, test-vector/design work that creates no runtime behavior, and independent M6 heartbeat maintenance.

---

## 2. Verified current state

### 2.1 Android

| Area | Verified state | Consequence |
|---|---|---|
| Policy API | `GuardrailApi` declares `policy(deviceId)`, but there is no HTTP policy implementation in the client. `PolicyResponse` has only the display flags, version, and update time; it has no descriptor. | No descriptor can be discovered. |
| Policy storage | No policy artifact, keyring, slot, state file, or policy database exists. | There is no last-known-good policy. |
| Parser/verifier | No strict JCS parser, container parser, ZIP reader, signature verifier, or keyring loader exists. | No artifact can be trusted. |
| Policy index | No per-category index or matcher exists. | No domain decision can be made from a policy. |
| VPN integration | `GuardrailVpnService` calls `monitor.forwardingHealthy(policyVerified = false, ...)`. | A healthy DNS-only tunnel remains `DEGRADED / PASS_THROUGH_NO_POLICY`. |
| State model | `LocalProtectionEvidence` has four booleans: `freshTun`, `policyVerified`, `resolverHealthy`, `dnsForwardingHealthy`. | The M5.1 evidence model (signature, payload, freshness, clock, category coverage, immutable snapshot) is not represented. |
| Heartbeat | `HeartbeatClaimMapper` always sends `policyVersion = 0`; a local `PROTECTED` state is mapped to `UNVERIFIED`. | Policy acknowledgement is not implemented, and phase-one reporting cannot claim `PROTECTED`. |
| Storage boundary | Identity uses `SharedPreferencesNoBackup`; no policy file tree exists. | The M5.1 two-slot installation model is not implemented. |
| Dependencies | No Room, SQLCipher, policy, ZIP, or JSON-canonicalization dependency is declared. | The bounded M5.1 parser must be built from existing platform/JCA capabilities, or a dependency must be separately approved. |

Relevant verified sources:

- [`ProtectionApi.kt`](../../android/core/data/src/main/java/com/guardrail/core/data/ProtectionApi.kt)
- [`ApiContracts.kt`](../../android/core/data/src/main/java/com/guardrail/core/data/ApiContracts.kt)
- [`Protection.kt`](../../android/core/model/src/main/java/com/guardrail/core/model/Protection.kt)
- [`ProtectionState.kt`](../../android/service/vpn/src/main/java/com/guardrail/service/vpn/ProtectionState.kt)
- [`GuardrailVpnService.kt`](../../android/service/vpn/src/main/java/com/guardrail/service/vpn/GuardrailVpnService.kt)
- [`Heartbeat.kt`](../../android/core/data/src/main/java/com/guardrail/core/data/Heartbeat.kt)

### 2.2 Backend policy contract

The implemented route is:

```http
GET /api/v1/protection/policy?device_id=<uuid>
Authorization: Bearer <access token>
If-None-Match: "<device-id>-v<version>"
```

Verified behavior:

- A complete snapshot, not a delta.
- Fields: `adult_content`, `adult_ads`, `safe_search`, `youtube_restricted_mode`, `known_proxies`, `custom_allowlist`, `custom_blocklist`, `fail_mode`, `policy_version`, `updated_at`.
- `custom_allowlist` and `custom_blocklist` are constrained to empty.
- `policy_version` is monotonic per device; identical content does not bump it; a rollback is published as a higher version carrying older content.
- Strong, device-scoped `ETag`; conditional requests return `304`.
- Authentication, account status, ownership, and revocation are checked before `304`.
- No HTTP publish route; `PolicyService.publish()` is internal.
- No signed artifact descriptor, artifact host, expiry, signature, key id, category shard metadata, domain rules, or provenance in the response.

The current policy behavior is documented in [api-contracts.md](../api-contracts.md) §3.3 and implemented in:

- [`protection.py`](../../backend/app/api/v1/protection.py)
- [`policy_service.py`](../../backend/app/services/policy_service.py)
- [`policy.py`](../../backend/app/schemas/policy.py)
- [`protection.py`](../../backend/app/models/protection.py)

### 2.3 Approval truth

[The M5.3 evidence register](M5.3-approval-evidence-register.md) records:

- approval records: 19;
- status `AWAITING`: 19;
- status `APPROVED` or `APPROVED WITH CONDITIONS`: 0;
- written responses with evidence: 0;
- confirmed deliveries: 0;
- named approvers: none.

Code, design documents, and prior implementation do not constitute product, legal, security, infrastructure, or operational approval.

---

## 3. Future Android policy architecture

### 3.1 Component map

```text
authenticated policy read (bearer token)
  └─ optional artifact descriptor
       └─ bounded HTTPS fetch from compiled allowlisted host
            └─ container/manifest/ZIP verification
                 └─ signature + key-window verification
                      └─ payload/shard/schema/version/expiry validation
                           └─ immutable in-memory policy index
                                ├─ DNS proxy decisions
                                └─ applied policy version → heartbeat coordinator / UI
```

No policy fetch, parse, or installation occurs in the DNS worker. A DNS query never waits for the backend or CDN.

### 3.2 Components and invariants

| Component | Responsibility | Invariant |
|---|---|---|
| `ProtectionPolicyApi` | Authenticated policy read with `device_id` and ETag support. | A 304 never bypasses authentication, ownership, or revocation checks. |
| `PolicyDescriptor` | Parse the optional artifact descriptor from the policy response. | The descriptor is an untrusted hint; signed artifact bytes are authoritative. |
| `PolicyFetcher` | Fetch an immutable HTTPS artifact with hard byte and time bounds. | No identity, cookie, bearer token, or per-device query parameter is sent to the artifact host. |
| `PolicyKeyring` | Load compiled current/next public keys and validity windows. | The artifact never supplies its own trust anchor. |
| `PolicyManifestVerifier` | Strict JCS parse, schema validation, ECDSA verification, payload/shard hash checks. | No unverified manifest field reaches the installer or index. |
| `PolicyContainerReader` | Read `GRDPOL1\0`, manifest length, and bounded ZIP payload without extraction. | No path, symlink, ZIP64, encryption, duplicate entry, or extra entry is accepted. |
| `PolicyInstaller` | Two-slot staging, verification, atomic state pointer, startup recovery. | Staging is never active; a failed update never deletes the last valid slot. |
| `PolicyIndex` | Immutable per-category rule snapshots with longest-specific matching. | Categories are isolated; a block in any enabled category blocks. |
| `PolicyClock` | Persist wall floor, elapsed-realtime evidence, boot marker, and TOFU state. | Unsigned backend time never extends signed expiry. |
| `PolicyStateCoordinator` | Combine policy evidence with tunnel/FGS/network evidence. | Download or signature success alone never yields `PROTECTED`. |
| `HeartbeatPolicyAck` | Publish the actually installed policy version to heartbeat and status UI. | Acknowledgement occurs only after activation, never before. |

### 3.3 Storage layout

The M5.1 layout remains authoritative:

```text
noBackupFilesDir/policy/
  slot-a.grdpol
  slot-b.grdpol
  state.json
  staging.<random>.part
  state.<random>.tmp
  lock
```

No external storage, shared storage, cloud backup, or device-transfer location is used. Rules, queries, blocked domains, and per-query history are never stored or logged.

---

## 4. Policy acquisition and verification contract

### 4.1 Descriptor retrieval

The future policy response may add an optional `artifact` member. **The exact descriptor schema is not approved.** The M5.1 design requires the descriptor to bind:

| Field | Required rule |
|---|---|
| `schema_version` | Exactly `1` for the first implementation. |
| `url` | Absolute HTTPS URL, maximum 2,048 bytes, no userinfo, no fragment, no identity-bearing query. |
| `sha256` | 64 lowercase hex characters; equals the payload digest. |
| `size` | Positive, at most 64 MiB; equals the payload byte count. |
| `key_id` | 1–64 characters from `[a-z0-9._-]`; exact keyring entry. |
| `expires_at` | RFC 3339 UTC; equals signed manifest expiry. |
| `categories` | Unique category IDs; exactly equals the signed enabled category set. |
| policy version | Must equal the enclosing authenticated `policy_version` and signed manifest version. |

**Unresolved schema ambiguity:** the M5.1 response example leaves `policy_version` at the top level while §2.3 requires a descriptor/manifest/response three-way equality. The exact placement of the descriptor version must be fixed by `M5.2-APR-03`; this document does not invent a field.

A missing descriptor means **no artifact**. The client must not construct a URL, synthesize a list, use a default policy, or treat the policy flags as domain rules.

A `304` is not proof that a local artifact exists. With no valid local artifact, a conditional-only `304` must lead to a full descriptor read; inventing a URL is forbidden.

### 4.2 Download bounds and retry

| Control | Required value / behavior |
|---|---|
| Artifact host | Compiled allowlist; HTTPS only; certificate validation enabled. |
| Redirects | Same-host HTTPS only, at most two; cross-host redirect rejected. |
| Authentication | None to artifact host; no cookies, bearer token, account id, or device id. |
| Whole file | At most 67,108,864 bytes (64 MiB). |
| Connect timeout | 10 seconds. |
| Read timeout | 60 seconds. |
| Overall download bound | 5 minutes. |
| Attempts | At most 3 per update check. |
| Backoff | Exponential with full jitter, bounded at 60 seconds. |
| `Retry-After` | Honored for 429/503, capped at 24 hours. |
| No retry | Certificate failure, invalid descriptor, signature failure, digest mismatch, schema mismatch. |
| Retain on failure | Existing verified last-known-good artifact and state. |

Policy downloads run on a background dispatcher. They must never block the DNS hot path, the main thread, heartbeat scheduling, or service shutdown.

### 4.3 Signature and trust anchors

- Algorithm: ECDSA P-256 with SHA-256, ASN.1 DER signature.
- Signature encoding: standard padded base64; strict decode; maximum 128 decoded bytes.
- Signed bytes:

```text
ASCII("GRDPOL1-MANIFEST\0") || JCS(manifest without the top-level signature member)
```

- Keyring: compiled resource, maximum 8 entries and 16 KiB, exactly one `current` and at most one `next`.
- Key record: `key_id`, algorithm, SPKI DER public key, `not_before`, `not_after`, status.
- The artifact's `key_id` must match exactly one keyring entry, and the device clock must be inside that key's validity window.
- Artifact expiry and key validity are independent checks; either failure rejects activation.
- Emergency revocation is by application update only. There is no unauthenticated remote revocation list and no root-key delegation in the first implementation.

### 4.4 Manifest and payload integrity

The `GRDPOL1` container remains exactly as specified in [M5.1 artifact parser security](M5.1-artifact-parser-security.md):

```text
8 bytes   magic "GRDPOL1\0"
4 bytes   unsigned big-endian manifest length
N bytes   canonical JCS manifest UTF-8
M bytes   bounded ZIP payload
```

Validation order:

1. Enforce the 64 MiB file cap while reading.
2. Check magic, manifest length, exact total length, and non-empty payload.
3. Strict UTF-8 decode and strict JSON parse of the manifest; reject duplicate keys, non-NFC strings, floats, unsafe integers, and unknown fields.
4. Validate manifest schema, limits, timestamps, algorithm, key id, category and shard descriptors.
5. Look up the key and verify the manifest signature.
6. Verify payload size and SHA-256 (`artifact.sha256`, `artifact.size`).
7. Open the ZIP central directory with entry/name/path/ZIP64 limits.
8. Require exactly the expected shard set; reject extra, missing, or duplicate entries.
9. Stream-inflate each shard with size, ratio, CRC, hash, line, and count limits.
10. Validate rule grammar, sorted uniqueness, counts, category consistency, version, rollback, and time.
11. Build the immutable index within the 32 MiB cap.
12. Install atomically and publish the snapshot.

The manifest's payload digest binds the domain bytes. The signature covers the manifest, not ZIP metadata. A valid signature never makes a malformed archive safe.

### 4.5 ZIP and parser security limits

| Limit | Value |
|---|---:|
| Artifact file | 67,108,864 bytes |
| Manifest | 262,144 bytes |
| Payload ZIP | 67,108,852 bytes maximum, reduced by manifest length |
| ZIP entries | 16 |
| Categories | 8 |
| Manifest provenance entries | 32 |
| Compressed shard | 33,554,432 bytes |
| Decompressed shard | 33,554,432 bytes |
| Total decompressed payload | 67,108,864 bytes |
| Compression ratio | 100:1 per entry and aggregate |
| Total rules | 1,000,000 |
| Rule line | 254 bytes plus LF |
| ZIP central directory | 65,536 bytes |
| In-memory index | 32 MiB |
| Parse wall-clock budget | 10 seconds after download |

Rejected without repair: flat-name violations, `/`, `..`, backslashes, absolute paths, drive letters, symlinks, directories, encryption, ZIP64, multi-disk, duplicate names, central/local name mismatch, CRC failure, truncation, unsupported compression, and any entry not named by the manifest. Archive members are never extracted to filesystem paths.

### 4.6 Domain normalization and rule precedence

Producer normalization is offline and authoritative:

1. Strict UTF-8 source decode.
2. Remove source-specific formatting outside the signed shard format.
3. Convert documented wildcard semantics to a suffix rule; the shard never contains `*`.
4. NFC normalization.
5. UTS #46 non-transitional processing with hyphens, bidi, joiners, STD3, and DNS length checks.
6. Lowercase ASCII A-label output.
7. Remove exactly one root dot; reject two or more.
8. Validate the A-label grammar.
9. Deduplicate `(category, effect, kind, domain)`.
10. Sort by domain bytes, exact before suffix, one LF per line.

The client does not perform Unicode IDNA at lookup time. It validates that signed rules are lowercase ASCII A-labels. A DNS query is read from wire labels, restricted to ASCII letters/digits/hyphen, lowercased with ASCII rules, and matched without Unicode normalization.

Rule grammar: labels 1–63 bytes, domain 1–253 bytes, 2–127 labels, no leading/trailing hyphen, no underscore, wildcard, path, port, IP literal, trailing dot, or empty label.

Matching is **per category**:

```text
categoryDecision(qname):
  candidates = matching block rules + matching allow rules
  choose maximum (label depth, exact-before-suffix)
  if any candidate at best specificity blocks: BLOCK
  if all are allow: ALLOW
  otherwise: NO_MATCH

finalDecision(qname):
  if any enabled category returns BLOCK: BLOCK
  otherwise: FORWARD
```

Category isolation is mandatory. An allow in adult content cannot suppress a malware/phishing block. At equal specificity and kind, block wins; the producer rejects contradictions and the client fails closed.

Fixed category order for the exposed block reason:

1. `malware_phishing`
2. `adult_content`
3. `adult_ads`
4. `ads_trackers`
5. `known_proxies`

### 4.7 Category completeness

An enabled category requires a non-empty verified block shard and a positive signed rule count. A missing, empty, hash-mismatched, or count-mismatched shard rejects the whole artifact. There is no partial activation.

The backend's policy flags and the signed category set must agree:

| Backend field | Enforceable by DNS? | Requirement |
|---|---|---|
| `adult_content = "block"` | Yes, only with an approved `adult_content` shard. | Artifact cannot satisfy the policy without that category. |
| `adult_ads = "block"` | Yes, only with an approved `adult_ads` shard. | Category mapping is unresolved and currently blocks a compliant policy. |
| `known_proxies = true` | Only if an approved source and category exist. | Otherwise report as unsupported; do not invent a shard or claim enforcement. |
| `safe_search = true` | No DNS mechanism. | Never count toward `PROTECTED`; disclose as unsupported. |
| `youtube_restricted_mode = true` | No DNS mechanism. | Never count toward `PROTECTED`; disclose as unsupported. |

The current backend defaults `adult_content`, `adult_ads`, and `known_proxies` to enforcement, and `safe_search`/`youtube_restricted_mode` to `true`. Because no source, category mapping, or legal clearance is approved, **the current policy document cannot support an honest `PROTECTED` claim**.

### 4.8 Version and rollback protection

- `policy_version` is an exact JSON safe integer in `1..9007199254740991`.
- The signed manifest version must equal the authenticated policy version.
- Accept a higher version only after every verification and time check passes.
- Accept an equal version only when the artifact digest is identical (idempotent reinstall).
- Reject a lower version and retain the active last-known-good policy.
- A legitimate rollback is a new, higher version carrying older content.
- Persist `highest_accepted_version` with the accepted digest and clock evidence.
- Never select a lower slot merely because its timestamps look better.
- Never re-sign, retimestamp, or mutate an artifact locally.

The backend's per-device monotonic version and a shared artifact version must be explicitly aligned. The current `PolicyService` keeps a per-device history and treats identical content as a no-op; how a shared artifact and its expiry map to every device's version is unresolved and blocks `APV-03`.

### 4.9 Expiry and trusted-enough time

- Every artifact has signed `created_at` and `expires_at`, UTC whole seconds.
- Lifetime is greater than 0 and at most 14 days; 7 days is recommended.
- Expiry is strict: `now > expires_at` means no new activation and never `PROTECTED`.
- The 24-hour skew allowance applies to `created_at` and rollback evidence, **not** to extending expiry.
- Persist a wall-clock floor, an `elapsedRealtime` observation, a boot marker, the last verified policy version/digest, and the last verification time.
- Same boot: use monotonic delta; a wall clock below `stored_wall + elapsed_delta - 24h` is rollback.
- After reboot: use the persisted wall floor; monotonic time does not survive reboot.
- First install uses bounded TOFU: no prior evidence, `created_at` no more than 24 hours ahead, `now <= expires_at`, and every other check passing. The limitation must be disclosed.
- Corrupt/missing time evidence after activation, or a rollback, yields `DEGRADED / POLICY_TIME_UNTRUSTED`, never `PROTECTED`.
- Backend `updated_at`, download time, and CDN time never extend validity.

The backend currently states that policies never expire. Implementing M5.1 expiry therefore requires the backend contract and product freshness decision to change first.

### 4.10 Last-known-good and atomic installation

Installation protocol:

1. Acquire the updater lock.
2. Re-verify existing slots and state.
3. Select the inactive slot.
4. Download to a uniquely named `staging` file with a hard cap.
5. Verify container, manifest, signature, payload, shards, schema, version, expiry, and index.
6. Build and validate the index before commit.
7. `fsync` staging.
8. Atomically rename staging to the inactive slot.
9. `fsync` the directory where supported.
10. Write and `fsync` a temporary state file; atomically rename it to `state.json`.
11. Publish the immutable snapshot.
12. Retain the other verified slot as previous.

Failure before the slot rename leaves the active slot and state unchanged. A crash after slot rename but before state rename leaves an orphan; startup may adopt a higher valid slot only after full validation. A crash after state rename is recovered by re-verification on next start. `staging` is never active.

Startup recovery:

- Validate `state.json` with a size and schema bound.
- Validate the named slot and the other slot.
- Select the highest valid version; equal versions require identical digests.
- If state is corrupt but one slot verifies, recover the highest valid slot and rewrite state atomically.
- If no slot verifies, load no policy and report `DEGRADED / POLICY_STORAGE_CORRUPT` or `POLICY_INVALID`.
- It is acceptable to recover a pointer; it is not acceptable to bypass version or signature checks.

Last-known-good behavior:

| Situation | Enforcement | State |
|---|---|---|
| Fresh valid LKG, no update available | Continue | `PROTECTED` only if all live evidence passes. |
| Invalid update, fresh LKG | Continue LKG | Fresh LKG state, optional update warning. |
| Expired LKG | Continue known rules | `DEGRADED / POLICY_EXPIRED`; never `PROTECTED`. |
| No LKG, no policy | Pass-through | `DEGRADED / PASS_THROUGH_NO_POLICY` or `POLICY_UNAVAILABLE`. |
| Corrupt storage, one valid fresh slot | Recover slot | `PROTECTED` only if all checks pass; otherwise degraded. |
| Corrupt storage, no valid slot | Pass-through | `DEGRADED / POLICY_STORAGE_CORRUPT` / `POLICY_INVALID`. |
| Clock rollback | Keep known rules | `DEGRADED / POLICY_TIME_UNTRUSTED`. |

### 4.11 DNS-only VPN interaction

The first enforcement scope remains the current M4 DNS-only tunnel:

- Standard DNS `QUERY`, QDCOUNT=1, class IN, QTYPE A or AAAA.
- IPv4 and IPv6, UDP and TCP.
- A blocked A/AAAA query receives a locally synthesized NXDOMAIN preserving the original ID and question.
- No SOA, RRSIG, or DNSSEC-authenticated denial; `AD=0`.
- No default route, TLS interception, content inspection, or query logging.
- No CNAME-chain matching in the first implementation.
- Unsupported qtypes are not forwarded and receive no synthetic block response.

The current M4 behavior remains pass-through until the policy gates close. A policy snapshot may be consumed by the DNS matcher only after installation; the DNS path must never read `state.json`, download, or verify an artifact.

### 4.12 Offline enforcement and reporting

- A fresh, verified LKG remains enforceable offline and may support `PROTECTED` **only** when tunnel, foreground-service, DNS-reader, upstream/network, freshness, time, and category evidence all pass.
- An expired LKG remains enforceable for its known rules but reports `DEGRADED / POLICY_EXPIRED`.
- With no LKG, offline pass-through is `OFFLINE_OR_UNREACHABLE` if the network path is unavailable, or `DEGRADED` if the tunnel is healthy but no policy exists.
- A policy fetch failure alone never disables the tunnel or blocks DNS.
- A server acknowledgement, a downloaded file, or a matching version never upgrades local state.
- After activation, the heartbeat may acknowledge only the actually installed policy version. Before activation it must remain `0`.

---

## 5. Policy-state integration contract

### 5.1 Proposed immutable snapshot

The implementation contract is a read-only snapshot containing:

```text
policy_version
schema_version
artifact_digest
key_id
created_at
expires_at
verified_at
time_confidence
enabled_categories
per-category rule indexes and counts
```

No mutable object is shared with DNS workers. A new snapshot is published atomically after installation; workers see either the old or the new complete snapshot.

### 5.2 `PROTECTED` acceptance rule

`PROTECTED` is permitted only when all of these are true:

```text
serviceRunning
AND foreground
AND tunnelOwned
AND dnsReaderHealthy
AND upstreamPathHealthy
AND policySnapshotActive
AND policySignatureValid
AND policyPayloadValid
AND policyFresh
AND policyTimeTrustedOrBoundedFirstUse
AND categoryCoverageSatisfied
AND processLive
```

The current four-boolean monitor is insufficient. Extending it is policy implementation and is blocked until the policy gates close.

### 5.3 State and claim mapping

- The five public states remain unchanged.
- Policy detail uses local reasons such as `PASS_THROUGH_NO_POLICY`, `POLICY_UNAVAILABLE`, `POLICY_INVALID`, `POLICY_EXPIRED`, `POLICY_TIME_UNTRUSTED`, and `POLICY_CATEGORY_MISSING`.
- `PROTECTED` may be sent only after a policy is active and all evidence is live.
- `policy_version` in a heartbeat is the highest version actually applied, not the newest version known to the backend.
- An unknown non-zero acknowledgement is downgraded to `UNVERIFIED` by the backend; it never supports `PROTECTED`.
- `safe_search` and YouTube restricted mode are not DNS-enforceable and must never be counted as active evidence.
- A DNS-only tunnel with no policy remains `DEGRADED`, not `PROTECTED`.

---

## 6. Outstanding approvals and safe work

### 6.1 Policy-critical approvals

At minimum, implementation cannot begin without:

- `APV-01`, `APV-17`, `APV-19` — source, attribution, and per-category digest clearance;
- `APV-02`, `APV-04` — adult default and category/flag mapping;
- `APV-03` — descriptor, version model, and backend distribution contract;
- `APV-05`, `APV-06`, `APV-07` — freshness, TOFU, and clock trust;
- `APV-08`, `APV-09`, `APV-10` — production signing, rotation, and compromise response;
- `APV-12` — artifact hosting/CDN and privacy;
- `APV-13` — parser, canonicalization, ZIP, installation, and resource limits;
- `APV-14`, `APV-15` — DNS behavior and disclosed bypass limitations;
- `APV-16` — state evidence, UI copy, and claims.

`APV-11` (emergency release) and `APV-18` (historical reconciliation) are release/governance gates rather than day-one parser gates, but both must close before a production release can be credible. See the [full matrix](M6-phase2-approval-dependency-matrix.md).

### 6.2 Work that can proceed safely

| Work | Can proceed? | Conditions |
|---|---|---|
| Maintain and validate the M6 heartbeat-only phase | Yes | No policy claim; `policy_version = 0`; no policy-backed `PROTECTED`. |
| Collect written approvals and evidence | Yes | Authorized human owners only; no agent-recorded approval. |
| Paper review of descriptor/version models | Yes | No schema, endpoint, migration, key, or artifact. |
| Design golden vectors, parser threat cases, and test acceptance criteria | Yes | No implementation or source data; limits remain subject to `APV-13`. |
| Reconcile superseded M5 documentation | Only after approval | `APV-18` must authorize the exact notice/list. |
| Build policy fetcher/parser/installer/index | No | Blocked by `APV-03`, `APV-12`, `APV-13`, and related gates. |
| Create production keys, keyrings, or signed artifacts | No | Blocked by `APV-08`–`APV-10`; no key material may be created. |
| Download or transform any blocklist | No | Blocked by `APV-01`, `APV-17`, `APV-19`. |
| Enable a category or claim `PROTECTED` | No | Blocked by `APV-01`–`APV-07`, `APV-14`–`APV-16`, `APV-19`. |
| Change M4 pass-through behavior | No | No approved policy path; M4 remains the safe fallback. |

---

## 7. Test and acceptance requirements

No policy runtime test has been executed. The M5.1 test inventory remains a requirement, not evidence:

| Family | Cases | Purpose |
|---|---:|---|
| Rule precedence/normalization | 18 (`RV-01..RV-18`) | Category isolation, longest match, exact vs suffix, invalid rules. |
| Parser/security/install | 40 (`PA-01..PA-40`) | JCS, signature, ZIP bombs, path traversal, atomicity, corruption. |
| Expiry/clock | 30 (`CT-01..CT-30`) | Expiry, TOFU, rollback, boot, LKG. |
| Key lifecycle | 18 (`KT-01..KT-18`) | Key windows, overlap, wrong algorithm, corruption. |
| Descriptor/distribution | 28 (`DT-01..DT-28`) | Version equality, category set, redirects, cache, LKG. |
| DNS protocol | 30 (`DN-01..DN-30`) | NXDOMAIN, EDNS, TCP, qtypes, no upstream leak. |
| Protection state | 24 (`ST-01..ST-24`) | Evidence precedence and honest UI claims. |

Implementation acceptance criteria:

1. A signed, schema-valid, unexpired, category-complete artifact installs atomically and never becomes active partially.
2. A signature, digest, size, shard, schema, version, category, or expiry failure rejects the whole artifact and preserves the active LKG.
3. A corrupt state pointer with one valid slot recovers the highest valid version; no slot yields degraded pass-through.
4. A lower version and an equal version with a different digest are rejected.
5. Rule matching passes all 18 precedence vectors, including cross-category allow/block isolation.
6. No ZIP member is extracted; every path/ZIP/ratio/size attack is rejected.
7. No policy fetch occurs in the DNS path; no query waits on network or storage verification.
8. A fresh LKG can report `PROTECTED` only with every live evidence item; an expired LKG is `DEGRADED`.
9. `safe_search`, YouTube restricted mode, `adult_ads`, and `known_proxies` are never reported as enforced without a verified, approved capability.
10. Heartbeat acknowledges only the installed version, never a merely downloaded or server-advertised version.
11. A DNS-only pass-through tunnel remains `DEGRADED / PASS_THROUGH_NO_POLICY`.
12. No domain, query, URL, page title, or source rule appears in logs, analytics, crash reports, or the heartbeat.

---

## 8. Remaining limitations

- No approval exists; this document cannot supply one.
- The backend has no descriptor, expiry, signature metadata, artifact host, or artifact route.
- The backend's current no-expiry policy conflicts with M5.1.
- The descriptor's exact version field placement is unresolved.
- The per-device version model versus shared artifact version is unresolved.
- No source is available for `adult_content`, `adult_ads`, `known_proxies`, `ads_trackers`, or `malware_phishing`.
- No key, keyring, HSM, signing ceremony, artifact, or CDN exists.
- The Android parser, installer, index, clock evidence, state evaluator, and policy UI are not implemented.
- No M5.1 policy test has been executed.
- Physical-device, API 26, Doze/reboot, OEM, and real CDN behavior remain unverified.

---

## 9. Final verdict

**POLICY INTEGRATION: NOT READY.**

The architecture is reviewable and the M5.1 design is the baseline, but the product has no approved source, descriptor, artifact, signing arrangement, parser, installer, category mapping, DNS enforcement, or state/UI authority. A policy-backed `PROTECTED` claim is unavailable, and M4 pass-through must remain `DEGRADED`.

The project can continue safely only with approval closure, documentation reconciliation once authorized, test/design work, and the independent heartbeat-only path. No policy runtime work should begin until the gated approvals are recorded with evidence.
