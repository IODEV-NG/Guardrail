# Android M6 Phase 2 — Implementation Plan

**Status:** **PLANNING ONLY — NO RUNTIME WORK AUTHORIZED**
**Date:** 2026-11-21
**Scope:** Sequenced implementation plan for policy integration and event reporting. No Android or backend runtime change was made.
**Milestone:** Android M6 Phase 2 planning. This plan does not redefine Android M6, backend M5/M6, or M7.

---

## 1. Purpose and operating rules

This plan converts the policy and event assessments into gated engineering work. It is not an implementation authorization.

Rules:

1. No policy work may start while its named approvals are `AWAITING`.
2. No Android event work may start until the M7 authorization/documentation drift and the Android storage/timestamp decisions are resolved.
3. No policy-backed `PROTECTED` claim is permitted at any point in this plan until every state gate passes.
4. A DNS-only pass-through tunnel remains `DEGRADED / PASS_THROUGH_NO_POLICY`.
5. Backend code is not modified by this plan.
6. No API, schema, migration, dependency, artifact, blocklist, key, or signing change is made until separately authorized.
7. Each workstream has its own tests and evidence. Completing one workstream does not close another workstream's gates.

The authoritative approval status is [the M5.3 evidence register](M5.3-approval-evidence-register.md). The decision mapping is [the Phase 2 approval matrix](M6-phase2-approval-dependency-matrix.md).

---

## 2. Current baseline

| Capability | State |
|---|---|
| Authentication, device identity, Keystore, enrollment | Implemented for prior milestones. |
| DNS-only VPN | Implemented as pass-through; no default route; A/AAAA UDP/TCP path. |
| Heartbeat, sequence, retry, scheduling, status presentation | Implemented in M6 Phase 1 and remediated for main-thread persistence. |
| Policy endpoint | Implemented as flags + version + `updated_at`; no descriptor/artifact. |
| Policy parsing, trust, installation, matching, policy state | Not implemented. |
| Event backend | Implemented and tested by inspection; M7 authorization record missing. |
| Android event queue/sender | Not implemented. |
| Durable event storage | No Room/database dependency; SharedPreferences is scalar-only. |
| M5 approvals | 0 approved; 19 awaiting. |

The baseline must remain usable throughout: heartbeat reporting, local DNS pass-through, session handling, and VPN lifecycle continue unless a separately approved change says otherwise.

---

## 3. Workstream overview

| Workstream | Purpose | Can start now? | Primary gates |
|---|---|---|---|
| **W0 — Authorization and documentation** | Close approvals, resolve M7 authorization drift, authorize any historical M5 reconciliation. | Yes — coordination only. | All APVs; `E-01`; `APV-18` |
| **W1 — Event contract and durable queue** | Add safe Android event capture, persistence, retry, and delivery. | No | `E-01`–`E-04` |
| **W2 — Policy descriptor and fetch** | Read the optional descriptor and retrieve bounded artifacts. | No | `APV-03`, `APV-12` |
| **W3 — Policy parser, signature, installation** | Verify manifest/payload and install atomically. | No | `APV-13`, `APV-08`–`APV-10` for production trust |
| **W4 — Policy index and DNS enforcement** | Build per-category matcher and connect snapshot to DNS. | No | `APV-13`, `APV-14`, `APV-15` |
| **W5 — Policy state, heartbeat, and UI** | Represent policy evidence and honest claims. | No | `APV-05`–`APV-07`, `APV-16` |
| **W6 — Category, source, signing, hosting, release** | Produce a lawful trusted artifact and release path. | No | `APV-01`, `APV-02`, `APV-04`, `APV-08`–`APV-12`, `APV-17`, `APV-19` |
| **W7 — Verification and release evidence** | Prove behavior on supported devices and close release gates. | No | All preceding workstreams |

W1 is independent of the policy approvals for non-policy events. It remains blocked by its own authorization/storage gates. Policy-derived `policy_tampered` events belong to W5/W1 integration and cannot precede W5.

---

## 4. W0 — Authorization and documentation

### Tasks

1. Deliver the 19 approval requests through an authorized human; do not record approval without evidence.
2. Resolve the M7 authorization/documentation discrepancy:
   - record the implemented backend scope; or
   - explicitly supersede the stale statements in `m7-plan.md` and `api-contracts.md`.
3. Resolve the exact descriptor schema and version field placement (`APV-03`).
4. Resolve the backend no-expiry policy versus M5.1 signed expiry (`APV-05`).
5. Obtain a storage/dependency decision for the Android event queue (`E-02`).
6. Obtain the offline-event timestamp decision (`E-04`).
7. Obtain the event retention decision (Q-6) (`E-03`).
8. Obtain `APV-18` authorization before editing historical M5 text.
9. Record every decision in the existing authoritative registers, not in this plan.

### Acceptance criteria

- The count of `APPROVED` items is based only on written evidence.
- No agent has invented an approver, date, scope, or status.
- The event authorization status is unambiguous.
- The descriptor version contract is exact before any schema work.
- The retention and timestamp decisions are explicit.
- Historical M5 documents remain untouched until authorized.

### Verification

- Cross-check all 19 IDs against the evidence register.
- Recompute the status counts.
- Review the documentation diff for scope.

---

## 5. W1 — Android event contract and durable queue

### Preconditions

- `E-01` resolved: M7 backend implementation is either authorized or explicitly not authorized for Android use.
- `E-02` resolved: Room, framework SQLite, or another approved storage mechanism.
- `E-03` resolved: retention values.
- `E-04` resolved: offline timestamp semantics.
- No policy dependency for non-policy event types.

### Proposed module boundaries

```text
core/data/
  EventContract.kt        exact request/response DTOs and canonical encoder
  EventApi.kt             authenticated event POST, strict response parsing
  EventQueue.kt           storage interface and state machine
  EventSender.kt          one-in-flight sender and error classification

app or service/telemetry/
  EventCoordinator.kt     local event production and queue scheduling
  EventWorker.kt           bounded retry scheduling, not a new always-on service
```

No new module is mandated until storage and lifecycle design are approved.

### Implementation tasks

1. Add an event request model matching the backend exactly:
   - `device_id`, `key_id`, `client_event_id`, `event_type`, `timestamp`, `protection_state`, `policy_version`, `evidence`, `signature`.
2. Add a dedicated canonical event encoder for `guardrail-event-v1`. Do not reuse the heartbeat encoder, which has a different prefix and field order.
3. Encode evidence with sorted keys, compact separators, ASCII escaping, and 2,048-byte bound. Reject unknown keys and non-flat values.
4. Add an event signer using the existing non-exportable device key and ES256-DER signature path.
5. Generate a stable UUIDv4 `client_event_id` before persistence and before the first send.
6. Add the event API using the existing authenticated HTTP client conventions; parse response keys strictly.
7. Implement the approved durable queue with:
   - exact signed request bytes;
   - payload digest;
   - owner/device/key binding;
   - stable client event id;
   - state, attempts, next-attempt time, error code, retention expiry;
   - unique client event id.
8. Implement FIFO per device and one in-flight claim.
9. Implement retry classification:
   - refresh once on `401 invalid_token`;
   - terminal on `401 invalid_signature`, `403`, `404`, `409 event_conflict`, `409 timestamp_out_of_window`, and `422`;
   - `429` honors `Retry-After`;
   - `500`, `503`, and network failures use bounded exponential backoff with jitter.
10. Implement process-death recovery: `IN_FLIGHT` becomes `PENDING`; exact bytes are retried.
11. Implement retention, bounded capacity, and non-silent overflow diagnostics.
12. Implement purge on sign-out, account change, device revocation, key change, and confirmed delivery.
13. Add event production only for conditions the current app can observe honestly. Do not produce `policy_tampered` until W5 exists.
14. Add redacted logging: event type, attempt, status category, and non-sensitive counts only.

### Test requirements

| Family | Required cases |
|---|---|
| Canonical vectors | At least three independent vectors; prefix, order, LF, no trailing newline, metadata digest, payload digest. |
| Schema | Unknown field/type, unknown event type, unknown evidence key, oversized evidence, invalid timestamp, wrong state, overflow version. |
| Signature | Correct key, wrong key, wrong device, revoked key, malformed DER, JWS raw form, trailing bytes. |
| Queue | Insert/commit before send, unique client id, process-death recovery, one in-flight claim, ordering, bounded capacity, purge. |
| Retry | `200` accepted, `200` duplicate, `401 token`, `401 signature`, `403`, `404`, `409 conflict`, `409 timestamp`, `422`, `429`, `500`, `503`, network timeout. |
| Privacy | No evidence/domain/device id/signature in logs; no backup; no queue data after sign-out. |
| Lifecycle | Restart, force-stop, reboot, auth expiry, identity change, device revocation, network recovery. |

### Acceptance criteria

- A submitted event is never duplicated at the backend for the same client id and bytes.
- A retry sends byte-identical fields and signature.
- A duplicate response is treated as success.
- A conflict or timestamp rejection is terminal and never rewritten.
- No pending event survives account sign-out or device revocation as sendable work.
- The queue cannot claim delivery from SMTP acceptance or `notification_enqueued`.
- All tests run without live model APIs or real email.

---

## 6. W2 — Policy descriptor and fetch

### Preconditions

- `APV-03`: descriptor and version model approved.
- `APV-12`: artifact host/CDN/privacy approved.
- `APV-05`/`APV-07` for expiry fields accepted into the contract.
- No parser activation yet.

### Tasks

1. Extend the Android policy response model with the approved optional descriptor; unknown fields in the descriptor reject the update.
2. Keep backward compatibility: absent descriptor retains a valid LKG and never fabricates a policy.
3. Implement descriptor validation:
   - HTTPS URL, compiled host allowlist;
   - no userinfo/fragment/identity query;
   - size ≤ 64 MiB;
   - digest 64 lowercase hex;
   - key id in the compiled keyring;
   - expiry equals signed manifest expiry;
   - category set exact.
4. Implement version checks before fetch:
   - descriptor version equals authenticated policy version;
   - equal/lower version with a different digest is rejected;
   - equal version with the same digest is an idempotent no-op.
5. Implement the bounded fetcher:
   - 3 attempts, 10-second connect, 60-second read, 5-minute total;
   - backoff with jitter, `Retry-After` cap;
   - same-host HTTPS redirects only;
   - staging writes bounded and unique;
   - no auth/cookie/device identity.
6. Implement atomic staging cleanup on failure and retain LKG.
7. Handle `304` with no local artifact by forcing a full descriptor read; never synthesize a URL.
8. Schedule updates on foreground and a bounded interval with jitter; do not put fetch in the DNS path.
9. Use an approved persistence location for descriptor state; do not put domain bytes in the authenticated policy response.

### Test requirements

- Descriptor absent/present/unknown field/schema mismatch.
- Version mismatch, lower version, equal digest, equal different digest.
- URL HTTP, IP literal, userinfo, fragment, cross-host redirect, mutable URL violation.
- Wrong size/digest/key/expiry/category set.
- 404/410/429/503/TLS/timeout/short read.
- 304 with and without local artifact.
- Download does not block DNS or the main thread.
- No credentials or identity on artifact request.

### Acceptance criteria

- No descriptor means no activation and no synthesized URL.
- Every descriptor mismatch retains the LKG and records an update-failure reason.
- No fetch occurs inside the DNS worker.
- Every artifact request is anonymous, HTTPS, and host-allowlisted.

---

## 7. W3 — Policy parser, signature, and installation

### Preconditions

- `APV-13`: parser/canonicalization/ZIP/install limits approved.
- `APV-08`–`APV-10`: production signing and key lifecycle approved for production trust.
- `APV-03`/`APV-12`: descriptor and staging contract approved.
- Synthetic test fixtures only; no real source data.

### Tasks

1. Implement a strict restricted-JCS parser/writer matching the M5.1 profile.
2. Implement `GRDPOL1\0` container reading with exact length checks.
3. Implement the compiled current/next keyring parser and validation.
4. Implement ECDSA P-256/SHA-256 DER verification over the exact prefixed manifest bytes.
5. Implement payload SHA-256/size verification.
6. Implement bounded ZIP central-directory parsing with no extraction.
7. Implement shard stream validation, sorted uniqueness, count/hash matching, and domain grammar.
8. Implement the two-slot installer and atomic state pointer.
9. Implement startup recovery for corrupt state, orphan slots, and a single valid slot.
10. Implement the immutable policy snapshot/index build with the 32 MiB cap.
11. Add structured local reasons without exposing rule contents or source URLs.
12. Add fuzz/adversarial tests for all M5.1 `PA-*` cases.
13. Ensure no secret, domain, or rule content enters logs or crash reports.

### Test requirements

- `PA-01..PA-40` (all parser/security/install cases).
- `KT-01..KT-18` (key algorithm/window/rotation/corruption).
- Golden JCS vectors and independent manifest bytes.
- Crash injection before/after slot rename and state rename.
- Disk-full, concurrent updater, corrupt state, corrupt active slot, orphan higher slot.
- No rule content in logs.

### Acceptance criteria

- A malformed signed artifact never activates.
- A valid signature does not bypass ZIP/path/ratio/size checks.
- A failed update leaves the active slot and state unchanged.
- `staging` is never active on startup.
- A corrupt state with a valid slot recovers only after full verification.
- No path extraction, symlink, ZIP64, encryption, duplicate, or extra entry succeeds.

---

## 8. W4 — Policy index and DNS enforcement

### Preconditions

- W3 complete for parsing/installation.
- `APV-14`: DNS response/EDNS/TCP/A-AAAA boundaries approved.
- `APV-15`: CNAME/qtype limitations approved.
- `APV-13` index limits approved.
- No policy claims until W5.

### Tasks

1. Build per-category immutable indexes with exact/suffix rules.
2. Implement longest-specific matching, exact-before-suffix, block tie-break, and category isolation.
3. Publish snapshot by atomic reference; DNS workers see old or new complete snapshot.
4. Add A/AAAA block decision before upstream forwarding.
5. Build synthetic NXDOMAIN preserving ID and question; no SOA/RRSIG; `AD=0`.
6. Handle EDNS0 minimally and BADVERS for unsupported version; duplicate/malformed OPT rejected.
7. Preserve M4 TCP framing and partial-frame behavior.
8. Keep unsupported qtypes in the approved no-forward/no-block behavior.
9. Implement the fixed category label order only if UI needs to display a category.
10. Do not inspect CNAME targets or non-A/AAAA in the first version.
11. Ensure DNS hot path does no file I/O, policy fetch, signature verification, or logging of names.

### Test requirements

- `RV-01..RV-18` precedence/normalization vectors.
- `DN-01..DN-30` DNS protocol vectors.
- Concurrency: snapshot swap during queries; no partial trie.
- Upstream counter = 0 for blocked names.
- No qname in logs.
- API 26/35 UDP/TCP IPv4/IPv6.
- CNAME/DoH/direct-IP limitation tests prove no false claim.

### Acceptance criteria

- Category isolation and precedence match all vectors.
- A blocked query never reaches upstream.
- A snapshot swap never produces a partial index or mixed categories.
- No unsupported qtype is falsely described as blocked.
- The DNS path never waits for a policy download.

---

## 9. W5 — Policy state, heartbeat, and UI

### Preconditions

- W3/W4 complete.
- `APV-05`, `APV-06`, `APV-07`: freshness, TOFU, and trusted clock approved.
- `APV-16`: state evidence, reasons, precedence, copy, and accessibility approved.
- `APV-04`: category capability mapping approved.

### Tasks

1. Extend local evidence from four booleans to the approved policy evidence model:
   - service, foreground, tunnel ownership, DNS reader;
   - upstream path;
   - snapshot active;
   - signature/payload validity;
   - freshness;
   - time confidence;
   - category coverage.
2. Implement `PROTECTED` only when every item passes; keep service/network precedence.
3. Implement expiry, TOFU, rollback, missing evidence, and corrupt-storage reasons.
4. Implement LKG behavior:
   - fresh LKG may support `PROTECTED`;
   - expired LKG enforces known rules but is `DEGRADED`;
   - no LKG is labelled pass-through.
5. Connect the active snapshot version to `HeartbeatSignal.policyVersion` and stop forcing `0` only after policy activation exists.
6. Keep the heartbeat mapper unable to emit `PROTECTED` without all local evidence and an applied policy.
7. Add UI for “last applied policy,” update failures, expired policy, time untrusted, and unsupported flags.
8. Keep `safe_search` and YouTube out of DNS enforcement claims.
9. Ensure the UI never equates download, server `200`, version, or signature alone with protection.
10. Keep a DNS-only pass-through tunnel `DEGRADED / PASS_THROUGH_NO_POLICY`.

### Test requirements

- `ST-01..ST-24`, `CT-01..CT-30`.
- Heartbeat version only after activation.
- Policy `PROTECTED` claim cannot be produced from persisted state alone.
- Expired LKG state and enforcement.
- Offline fresh/expired/no-LKG cases.
- Time rollback/first-use/TOFU cases.
- Accessibility and copy review.
- No domain/content in UI/logs.

### Acceptance criteria

- `PROTECTED` is impossible with any missing evidence.
- A pass-through tunnel is `DEGRADED`.
- An expired policy is never `PROTECTED`.
- The server never receives a policy version greater than the installed version.
- Unsupported backend flags are displayed honestly and never counted as enforced.
- A server acknowledgement or download never upgrades local state.

---

## 10. W6 — Source, category, signing, hosting, and release

### Preconditions

- All source/legal/product approvals (`APV-01`, `APV-02`, `APV-04`, `APV-17`, `APV-19`).
- signing/custody/rotation/compromise/emergency release (`APV-08`–`APV-11`).
- hosting/privacy (`APV-12`).
- freshness/cadence (`APV-05`).
- descriptor/version (`APV-03`).
- parser/install (`APV-13`).
- DNS/state (`APV-14`–`APV-16`).
- `APV-18` reconciliation before relying on edited historical text.

### Tasks

1. Produce a per-category source BOM with pinned revisions, licences, transformations, attribution, and exact generated-file digests.
2. Build signed artifacts with the approved category composition.
3. Create and custody production keys only after the approved ceremony.
4. Produce and validate current/next keyring entries.
5. Publish immutable artifacts to the approved host; verify cache/log/takedown controls.
6. Define a publication cadence that can maintain the approved expiry.
7. Approve per-category digests (`APV-19`).
8. Verify descriptor/manifest/policy version equality for every published artifact.
9. Define emergency release and key-compromise runbooks.
10. Do not enable `adult_ads` or `known_proxies` without their approved sources/mappings.
11. Do not claim Safe Search or YouTube restricted mode as DNS-enforced.

### Test requirements

- `DT-01..DT-28` descriptor/distribution.
- `KT-05..KT-18` key lifecycle/rotation.
- Per-category digest/count/attribution checks.
- Expiry/cadence simulation.
- CDN redirect/log/privacy review.
- Emergency rotation/tabletop evidence.
- Production-like signed artifact verification on API 26/35.

### Acceptance criteria

- Each enabled category is traceable to an approved source, digest, licence, attribution, and version.
- Every artifact has a valid signature, exact digest/size, expiry, and category set.
- No private key is in the backend runtime, CI, APK, logs, or repository.
- Expired artifacts cannot be newly installed as `PROTECTED`.
- A key-compromise procedure has a named owner and a tested app-update path.
- No source is distributed without its approved attribution.

---

## 11. W7 — Verification and release evidence

### Required verification layers

| Layer | Evidence |
|---|---|
| Kotlin unit | Canonical vectors, parser, matcher, clock, installer, queue, error mapping. |
| Module integration | Policy API + descriptor + fetch; event API + queue; no main-thread I/O. |
| Android instrumentation API 26 | Keystore, no-backup path, atomic rename, process death, queue recovery. |
| Android instrumentation API 35 | Same plus current VPN/DNS/FGS behavior; policy DNS path when implemented. |
| Backend contract | Existing event tests and future descriptor tests; no live email/model calls. |
| Security | Parser fuzz corpus, path/ZIP attacks, signature/key window, log scan, backup scan. |
| Privacy | No domain/query/content/contact/token in logs, DB backups, analytics, or crash reports. |
| Release | Approval evidence, key ceremony, artifact host review, rollback drill. |
| Physical device/OEM | Doze, reboot, force-stop, network handoff, revocation, clock change. |

### Commands and evidence rules

- Use the project's Gradle tasks, not invented commands.
- Run focused tests before and after each workstream.
- Run the full affected suite after shared-code changes.
- Record exact command, exit code, pass/fail counts, and APK hash.
- Distinguish `VERIFIED`, `FAILED`, `BLOCKED`, `NOT VERIFIED`, and `REQUIRES APPROVAL`.
- Do not claim a full instrumentation suite if only a focused class ran.
- No test may call live email or real model APIs by default.

### Release acceptance

1. All 19 M5 approvals have evidence, or the release excludes every dependent feature.
2. Event authorization and storage decisions are recorded.
3. Policy artifact, key, host, category, and state gates are closed.
4. No policy-backed `PROTECTED` claim exists without live verified policy evidence.
5. Event delivery never claims email delivery or read.
6. Physical-device and API 26/35 evidence is recorded.
7. Rollback preserves the prior valid policy and never resets sequence/key state silently.
8. The diff contains no unrelated runtime, backend, schema, dependency, or brand change.

---

## 12. Sequencing

```text
W0 approval/authorization work
  ├─ E-01/E-02/E-03/E-04 resolved
  │    └─ W1 event contract + queue
  │         └─ non-policy event production
  │
  └─ APV-03 + APV-12
       └─ W2 descriptor/fetch
            └─ APV-13 + APV-08..10
                 └─ W3 parser/verify/install
                      ├─ APV-14/15 → W4 index/DNS
                      └─ APV-05/06/07/16 → W5 state/UI/heartbeat
                           └─ APV-01/02/04/17/19 → W6 artifact/category
                                └─ W7 integration/device/release evidence
```

W1 and the policy chain may proceed in parallel only after their separate gates. They must not share a queue, artifact store, or state machine.

---

## 13. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Code exists but is not authorized | Keep M7 status explicitly unresolved; no Android implementation until owner record. |
| Offline events become unsendable | Decide contract semantics before building the queue; mark `EXPIRED_UNSENT`; never re-sign silently. |
| Policy download blocks DNS | Fetch/verify/install outside DNS worker; immutable snapshot swap. |
| Corrupt artifact activates | Verify before commit; two slots; startup re-verification; fail closed. |
| Signature valid but parser unsafe | Bounded parser, no extraction, strict JCS, ZIP limits, fuzz tests. |
| Rollback or stale policy | Monotonic version, signed expiry, persisted floor, LKG, degraded state. |
| Category mismatch makes false claim | Exact descriptor/manifest/backend set equality; unsupported flags disclosed. |
| Logging leaks domains or events | No domain logging; allowlisted evidence; redaction tests. |
| Event duplicate creates duplicate alert | Event idempotency plus contact-scoped outbox dedup. |
| Event accepted is mistaken for email delivery | `notification_enqueued` and `sent` semantics fixed; UI never claims delivery. |
| Queue grows without bound | Approved capacity/retention; high-water diagnostics; no silent drop. |
| Sign-out leaks queued data | Purge on sign-out/account change; noBackup; no external storage. |
| Approval scope is broader than evidence | Exact ID/scope/digest in evidence register; no inference. |

---

## 14. Rollback and disablement

### Policy

- Do not delete the active or previous verified slot on update failure.
- If a new policy is bad, retain the prior verified snapshot; if none, pass through and report degraded.
- Do not reset sequence, identity, or policy version to recover.
- A content rollback is a new higher version, not a local downgrade.
- A release rollback must not reintroduce a `PROTECTED` claim without policy evidence.
- Production disablement must be an approved app/release action; no unauthenticated remote kill switch is invented.

### Events

- Disable the sender without affecting heartbeat, VPN, or local protection.
- Confirmed/delivered rows may be purged; unsent rows are handled by the approved retention/expiry policy.
- Sign-out and revocation purge sendable payloads.
- A failed schema migration quarantines the queue; it does not send malformed data.
- No event rollback may mark an event delivered or claim an email was sent.

---

## 15. Final readiness verdicts

| Area | Verdict | Reason |
|---|---|---|
| **Policy integration** | **NOT READY** | 0 of 19 approvals; no descriptor/artifact/signing/parser/installer/DNS/state path; M4 remains pass-through. |
| **Event reporting** | **READY WITH BLOCKERS** | Backend contract and tests verified by inspection; Android queue and sender do not exist; M7 authorization, storage, retention, and offline timestamp decisions are open. |
| **Overall Android M6 completion** | **NOT READY** | Policy-backed `PROTECTED`, non-zero policy acknowledgement, and durable event delivery are not implemented or authorized; full M6 remains incomplete. |

The correct next step is W0: obtain written owner decisions and resolve the event authorization/storage/timestamp questions. No runtime implementation should begin by treating this plan as approval.
