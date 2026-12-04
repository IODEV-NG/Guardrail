# Guardrail — M5 Implementation Plan: Policy Retrieval and Versioning

**Status:** IMPLEMENTED (M5). Q-24–Q-32 were approved with the recommended options and the plan
below is the design record. Deviations and residual risks are recorded in
[`decisions.md`](decisions.md) ADR-0015 and in the M5 completion report.

**Source of truth:** `Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft) and
`AGENTS.md`. Where this plan and the PDF disagree, the PDF wins and the discrepancy is recorded
in [`decisions.md`](decisions.md). The milestone scope below is quoted from
[`phase-1-plan.md`](phase-1-plan.md) §5 M5 and is not expanded from later milestones.

**Labels used throughout:** **SPEC** (read from the PDF), **APPROVED** (already decided in
`docs/` or by a prior milestone authorization), **PROPOSED** (engineering design filling a gap,
needs approval), **REQUIRES VALIDATION** (needs the PDF read by eye or hardware).

---

## 1. M5 objectives and explicit non-goals

### 1.1 Recovered scope (quoted, not inferred)

`phase-1-plan.md` §5, M5 — *Policy retrieval and versioning*:

- **Files:** `app/api/v1/protection.py` (policy route), `app/services/policy_service.py`,
  `app/schemas/policy.py`, `tests/integration/test_policy.py`,
  `tests/contract/test_policy_document.py`.
- **Dependencies:** none.
- **Security:** policy JSON validated against a strict schema before storage and before
  response; a device only ever receives its own policy.
- **Acceptance:** version increments monotonically per device; `If-None-Match` yields 304;
  rollback publishes a new version with old content; a stale device keeps enforcing and is
  marked `DEGRADED` only after the tolerance window.
- **Verify:** `uv run pytest tests/integration/test_policy.py tests/contract/test_policy_document.py -q`.

The approved sync model (Q-9, `phase-1-plan.md` §3D) is part of this milestone's contract:
**full snapshot, monotonic per-device version, `ETag` + `If-None-Match`, and no expiry**, because
expiry would break offline enforcement (NFR-005).

### 1.2 Objectives

| # | Objective | Source |
|---|---|---|
| O1 | Serve the complete policy document for one owned device | APPROVED (M5 scope) |
| O2 | Guarantee a monotonically increasing `policy_version` per device, with history never rewritten | APPROVED (Q-9, §3D) |
| O3 | Answer conditional requests with **304** and no body | APPROVED (Q-9, M5 acceptance) |
| O4 | Validate the document against a strict schema before storage **and** before response | APPROVED (M5 security line) |
| O5 | Scope every read to the caller's own device; cross-account access is 404 | APPROVED (M4 convention, M5 security line) |
| O6 | Support "rollback" by publishing a **new** version carrying old content | APPROVED (M5 acceptance) |
| O7 | Keep the device enforcing indefinitely with no backend reachable | APPROVED (NFR-005, §3D) |
| O8 | Publish policy rows atomically and safely under concurrency | PROPOSED (this plan) |

### 1.3 Non-goals

| Excluded | Belongs to | Why it is excluded here |
|---|---|---|
| Heartbeat ingestion, signature verification, replay rejection | **M6** | Needs the M4 verifier and a write path to `last_sequence` |
| Staleness sweep and any `protection_state` transition | **M6** | M6 owns `app/workers/jobs.py` and state evaluation; see Q-29 |
| `GET /protection/status` | **M6** | Requires evaluated state, not policy rows |
| `POST /protection/events` | **M7** | Event idempotency is its own milestone |
| `POST /protection/sync` | **M6/M7** | Snapshot semantics are already covered by the M5 read; a sync endpoint adds state, not policy |
| Public/admin publish endpoint and its actor authorization | Deferred, Q-25 | No admin auth model exists; inventing one would be a new security surface |
| Account-level policy defaults editing (user defaults → device rows) | Deferred, Q-25/Q-27 | No storage for account defaults exists (§4.1 gap) |
| Delta protocol | Rejected (Q-9) | Adds failure modes for a small document |
| Audit rows for publish/read | **M10** | `audit_logs` lands in M10; M5 logs only |
| Notifications to contacts or holders | **M9** | Out of scope |
| Blocklist ingestion, signed policy artefact, licensing | Phase 2 | ADR-0008 |
| Proof of possession, key rotation, device-bound sessions | **M6** and later | Carried M4 findings, see §2.2 |
| Android/iOS client implementation | Phase 5 | Backend-only phase |

**M5 does not claim** that a device is protected because it holds a policy. `PROTECTED` requires
device-side verification (ADR-0006); policy possession is not evidence of enforcement.

---

## 2. Dependencies on M1–M4, and M4 findings carried forward

### 2.1 What M1–M4 already provide

| Milestone | Reused by M5 | Evidence |
|---|---|---|
| **M1** | App factory and router inclusion, `Settings`, structlog with central redaction, `/healthz` | `app/main.py`, `app/config.py`, `app/logging.py` |
| **M2** | `protection_policies` table: `id`, `device_id` FK (`ON DELETE CASCADE`), `version`, `policy_json JSONB`, `created_at`, `updated_at`; `uq_protection_policies_device_version`; `ix_protection_policies_device_version` on `(device_id, version DESC)` | `app/models/protection.py`, migration `d9bf0c2d5a26` |
| **M3** | Bearer access tokens (`sub`), error envelope `{"error": {"code", "message"}}`, 422 handler that never echoes input, Redis rate limiter with fail-open policy (ADR-0012) | `app/dependencies.py`, `app/errors.py`, `app/security/rate_limit.py` |
| **M4** | `devices` ownership and soft revocation (`revoked_at`), 404-for-foreign convention, `devices.policy_version` column, `is_unique_violation(exc, constraint)` classifier, service/repository layering, DB/Redis test fixtures | `app/services/device_service.py`, `app/repositories/devices.py`, `app/repositories/constraints.py`, `tests/conftest.py` |

### 2.2 M4 findings that M5 must not silently resolve

| Finding | M5 exposure | Status after M5 |
|---|---|---|
| **SEC-M4-04** — revocation does not take the owner-row lock | M5's publish locks the `devices` row `FOR UPDATE`; revocation does **not** take that lock, so a publish can commit a new version for a device whose revocation is in flight. The read path refuses revoked devices, so no policy is served to a revoked device | **Unchanged, still accepted.** Not fixed here; M5 must not claim it fixed |
| **SEC-M4-05** — a known public key can be pre-registered by another account; proof of possession is M6's | None directly: M5 has no key handling | **Unchanged.** PoP remains M6 |
| **SEC-M4-07** — `account_status` enforced on enrollment only; disabled-account refresh unverified | **M5 must decide**, not inherit silently: may a disabled account read policy? Proposal in Q-30 | **Decision required**; no claim of resolution |
| **SEC-M4-08** — `private_key_material` reason unreachable for DER input | None: M5 does not parse keys | **Unchanged, accepted** |
| **Redaction is field-name based** and cannot detect a secret logged under an innocuous name | Direct: a policy document can contain user domain lists, so `policy_json=…` under any field name must never be logged at all | **M5 adds a rule and a test**, not a fix to the filter |
| **Device revocation must not silently change** | M5's read path must agree with M4's semantics: revoked → no policy; sessions are not device-bound | **Preserved**; changing it requires separate approval |

M5 does **not** reopen M4's revocation, cap, key, or session behaviour. Any change to them is
out of scope and would require explicit approval.

---

## 3. Proposed architecture and data flow

### 3.1 Layering (unchanged project convention)

```
HTTP  →  app/api/v1/protection.py       parse/validate + authenticate + authorize + map errors
      →  app/services/policy_service.py business rules: publish, latest, ETag, snapshot
      →  app/repositories/policies.py   SQL only: select latest, insert next version
      →  app/models/protection.py       existing table, no change
```

Rules inherited from M1–M4: routes never issue SQL; services own rules and never import
FastAPI; repositories are the only layer with queries; workers (M6) will reuse the same service.

### 3.2 Read flow — `GET /api/v1/protection/policy`

1. Authenticate the bearer token; missing/invalid/expired → **401** `invalid_token` (M3).
2. Resolve `user_id` from the token `sub` only (M4 rule; a query-supplied user id is impossible).
3. Validate `device_id` as a UUID; malformed → **422** `validation_error` (framework path/query
   validation, matching M4's documented behaviour).
4. Load the device with `WHERE id = :device_id AND user_id = :user_id`; missing or foreign →
   **404** `device_not_found` (M4 convention, no existence disclosure).
5. Device revoked (`revoked_at IS NOT NULL`) → **404** `device_revoked` (own device, so naming
   the reason discloses only the caller's own state).
6. Load the newest policy row: `ORDER BY version DESC LIMIT 1` using
   `ix_protection_policies_device_version`.
7. No row → **404** `policy_not_found` (Q-26). Never synthesise a policy.
8. Compare `If-None-Match` against the strong validator `"v<version>"`. Match → **304**, empty
   body, same `ETag` and cache headers, no document read.
9. Otherwise build the response from `policy_json` through the strict response schema
   (re-validation on the way out, so a bad row cannot reach a device).
10. Log `policy.served` with **ids and version only**; never the document.

### 3.3 Publish flow — internal service only (no route in M5)

```
publish(device_id, document) →
  1. validate document against the policy schema (strict, bounded)
  2. canonicalise to a stable hash (sorted keys, no whitespace variance)
  3. BEGIN
  4. SELECT ... FROM devices WHERE id = :device_id FOR UPDATE     -- serialise per device
  5. SELECT version, policy_json FROM protection_policies
       WHERE device_id = :id ORDER BY version DESC LIMIT 1
  6. if document hash == latest hash → COMMIT and return latest (no version bump)   [Q-31]
  7. version = latest.version + 1 (or 1)
  8. INSERT (id, device_id, version, policy_json)                 -- unique as backstop
  9. COMMIT
 10. log policy.published (device_id, version, document_hash_prefix)
```

Steps 4–8 are one transaction: a crash leaves either the previous version or the new one, never
a half-written row. `devices.policy_version` is **not** written by M5 (Q-27).

### 3.4 Where the device cache sits

The device keeps the last accepted document indefinitely and enforces from it with no network
(Q-9, NFR-005). The backend is a distribution point, never part of the DNS hot path and never an
enforcement dependency. A failed refresh is not a protection failure and must not be reported as
one.

---

## 4. API contract

### 4.1 Route

| Method | Path | Status | Notes |
|---|---|---|---|
| `GET` | `/api/v1/protection/policy` | **PROPOSED path** (no `/protection/*` string exists in the PDF — correction X5); **document fields SPEC §6.4** | Full snapshot of the calling account's device policy |

`api-contracts.md` §3.3 already lists this route as PROPOSED. M5 implements exactly this one
route from that table; `/protection/status`, `/protection/heartbeat`, `/protection/events`, and
`/protection/sync` remain unimplemented and stay documented as such.

### 4.2 Device selector — **PROPOSED**, needs approval (Q-24)

`api-contracts.md` says "fetch the current policy for the **calling device**", but no device
identity exists on the wire until M6 (M4 authenticated the *account*, not the device). M5
therefore proposes a required query parameter:

```
GET /api/v1/protection/policy?device_id=0f0b…-…
```

Rationale: it is additive, works with the existing token model, cannot impersonate (ownership is
checked server-side), and stays valid after M6 adds device authentication. Rejected
alternatives: a device path segment (changes the documented path), a custom header (invisible in
OpenAPI, easy to omit), and "the account's only device" (breaks the cap of 10 and is ambiguous).

### 4.3 Authentication and authorization

| Requirement | Rule | Status |
|---|---|---|
| Authentication | `Authorization: Bearer <access token>`; 401 with `WWW-Authenticate: Bearer` otherwise | APPROVED (M3) |
| Authorization | Device must satisfy `device.user_id == token.sub`; otherwise 404 | APPROVED (M4 convention) |
| Revoked device | No policy is served; 404 `device_revoked` | APPROVED (`m4-plan.md` §11: "a revoked device gets no policy") |
| Disabled account | Proposal: **403** `account_disabled`, consistent with enrollment | **PROPOSED** (Q-30) |
| 304 safety | Authorization and ownership are checked **before** any conditional short-circuit | APPROVED (this plan) |

### 4.4 Response — 200

Flattened exactly as `api-contracts.md` §4.3 (SPEC §6.4 field **names**):

```json
{
  "policy_version": 7,
  "adult_content": "block",
  "adult_ads": "block",
  "safe_search": true,
  "youtube_restricted_mode": true,
  "known_proxies": true,
  "custom_allowlist": [],
  "custom_blocklist": [],
  "fail_mode": "fail_closed_when_enforced",
  "updated_at": "2026-11-04T00:00:00Z"
}
```

- `policy_version` — the row's `version`.
- `updated_at` — the row's `created_at` (publication time, immutable). Not `updated_at`, which is
  a row-mutation timestamp and would let a no-op write change the document's apparent age.
- `updated_at` format RFC 3339 UTC (cross-cutting rule).
- No `device_id`, no `schema_version`, no server internals in the body (Q-24 note: the selector is
  in the request, so echoing it adds no information).
- Types: **REQUIRES VALIDATION** per correction X6 — field names are confirmed; the value list was
  column-scrambled, so `"block"` strings versus booleans and `1` versus `true` must be confirmed
  against the PDF before the schema is treated as frozen. M5 ships the recovered reading behind a
  single schema module so a correction is one file, not a data migration.

### 4.5 Headers

| Header | Value | Why |
|---|---|---|
| `ETag` | `"v<version>"` (strong) | The version identifies immutable content: `(device_id, version)` is unique and rows are never mutated |
| `Cache-Control` | `private, max-age=0, must-revalidate` | Per-device personal data; no intermediary caching, revalidation only |
| `Vary` | `Authorization` | Prevents a shared cache from serving one account's policy to another |

### 4.6 Status and error codes

| Status | Code | When |
|---|---|---|
| 200 | — | Policy returned |
| 304 | — | `If-None-Match` matches the current version |
| 401 | `invalid_token` | Missing, malformed, expired, wrong issuer/audience |
| 403 | `account_disabled` | Disabled account (PROPOSED, Q-30) |
| 404 | `device_not_found` | Unknown **or** foreign device (identical response) |
| 404 | `device_revoked` | Own device, revoked (M4 semantics) |
| 404 | `policy_not_found` | No policy published yet (Q-26) |
| 422 | `validation_error` | Malformed `device_id`; malformed `If-None-Match` is ignored per HTTP, not an error |
| 429 | `rate_limited` | Only if Q-32's read limit is approved |
| 500 | `internal_error` | Unexpected failure; never a fabricated policy |

No write route, no `POST`, `PUT`, or `DELETE` on `/protection/policy` in M5.

### 4.7 Decision register for this section

| Decision | Status |
|---|---|
| Single `GET /protection/policy` route | PROPOSED path (X5), accepted shape from `api-contracts.md` §3.3 |
| Full snapshot, no deltas | **APPROVED** (Q-9) |
| Monotonic per-device version | **APPROVED** (Q-9, schema constraint) |
| `ETag` + `If-None-Match` → 304 | **APPROVED** (Q-9) |
| `device_id` query parameter | **PROPOSED** (Q-24) |
| Flattened response body | **SPEC** field names (§6.4); types REQUIRES VALIDATION (X6) |
| `updated_at` = publication time | **PROPOSED** (this plan) |
| `device_revoked` / `policy_not_found` codes | **PROPOSED** (this plan) |
| 403 for disabled accounts | **PROPOSED** (Q-30) |

---

## 5. Database changes

### 5.1 Required: **none**

`protection_policies` already has every column M5 needs, and `alembic check` currently reports
no drift. **No migration is proposed, and none may be added without separate approval.**

| Column | M5 use |
|---|---|
| `id` (UUID PK) | Row identity, generated by the service |
| `device_id` (FK → `devices.id`, `ON DELETE CASCADE`) | Ownership chain; account deletion removes policy history |
| `version` (integer, not null) | Monotonic per device; drives `ETag` and the response |
| `policy_json` (JSONB, not null) | The validated document, stored as received from the strict schema |
| `created_at` (server default `now()`) | Publication time exposed as `updated_at` |
| `updated_at` (server default `now()`, `onupdate=now()`) | Row bookkeeping only; **not** used for `ETag`, staleness, or the response |

Constraints reused as designed: `uq_protection_policies_device_version` (concurrency backstop,
and the reason history cannot be rewritten) and `ix_protection_policies_device_version`
(`(device_id, version DESC)` — exactly the access pattern of step 6 in §3.2).

### 5.2 Migration and rollback strategy

- **Forward:** no DDL. Deploying M5 adds code and rows only.
- **Backward (code rollback):** revert the code; rows remain valid and are ignored by older
  code. No destructive cleanup, no row deletion, no `alembic downgrade`.
- **Data written by M5:** `protection_policies` rows only. They are append-only history; deleting
  them to "roll back" would rewrite what a device may already enforce, so cleanup is explicitly
  **not** proposed.
- **If M5 discovers it needs DDL** (for example a `schema_version` column, a publisher/actor
  column, or a `CHECK` on document shape): **stop and request approval.** That would re-tier the
  milestone to High-risk under `AGENTS.md` §1 and require migration and rollback design.
- **Schema-change pressure to watch:** storing a publisher identity would be natural for audit,
  but `audit_logs` is M10 and an unauthenticated internal publisher has no identity to store.

---

## 6. Security and privacy controls

| Control | Design | Status |
|---|---|---|
| Strict document schema | `extra="forbid"`, explicit types, bounded list lengths, bounded document size (64 KiB serialised — a limit M5 proposes because JSONB accepts far more), enums for `fail_mode` and the category fields' accepted values | APPROVED requirement (M5 security line); the 64 KiB bound is **PROPOSED** |
| Validation on write **and** read | Stored rows are re-validated before serialisation, so a bad row (manual SQL, future migration) cannot reach a device | APPROVED (M5 security line) |
| Ownership | `WHERE id = :device_id AND user_id = :sub`; no client-supplied user identity | APPROVED (M4) |
| Revoked device | Refused before the policy query | APPROVED (`m4-plan.md` §11) |
| Cross-account indistinguishability | Foreign and unknown devices return the identical 404 `device_not_found` | APPROVED (M4) |
| Conditional requests | `If-None-Match` evaluated only after auth and ownership | APPROVED (this plan) |
| Cache safety | `private, max-age=0, must-revalidate` + `Vary: Authorization` | **PROPOSED** |
| No fabricated policy | Missing row is 404, never defaults — a synthesised policy could claim enforcement the user never configured | APPROVED (honest-state rule, ADR-0006) |
| Custom allow/block lists | The document schema accepts arrays, but M5 rejects **non-empty** lists pending Q-28, because `phase-1-plan.md` §3F forbids storing domains in a column while §6.4 includes user domain lists — an unresolved conflict (C8) | **PROPOSED, needs approval** |
| Logging | Never log `policy_json`, any list entry, or the response body. Only ids, version, status, and a truncated hash | APPROVED requirement; explicitly **not** a fix for the field-name redaction limitation |
| Redaction caveat | The M4 filter matches field names, so `notes="example.com"` would pass. M5's defence is "do not log the document", enforced by test, not by the filter | Carried finding, **open** |
| Rate limiting | Proposal: per-account read limit (default 60 per 5 minutes) reusing the M3/M4 limiter and ADR-0012 fail-open policy | **PROPOSED** (Q-32) |
| Audit | No `audit_logs` rows until M10; publish and read are logged only. Recorded as a gap, not implemented | APPROVED deferral (M10) |
| Secrets | No secret is read, stored, or returned by M5; the route needs no new configuration except the proposed rate limit | APPROVED |
| No new attack surface | No server-side URL fetch, no user-supplied path, no file I/O, no regex over user input, no admin route | APPROVED (project rules) |

Privacy properties this milestone preserves: no browsing history, no domains beyond the user's
own list entries (and those only if Q-28 approves), no page titles, no IP addresses, no
per-domain telemetry. The policy document is the user's own configuration, not an observation of
their traffic.

---

## 7. Failure handling, concurrency, idempotency, retries

| Situation | Behaviour | Status |
|---|---|---|
| No policy row yet | 404 `policy_not_found`; device reports `UNVERIFIED`, never `PROTECTED` | PROPOSED (Q-26) |
| Device revoked | 404 `device_revoked`; a device that already holds a policy keeps enforcing locally — the backend cannot and must not reach into the device | APPROVED (NFR-005) |
| Device deleted (account deletion cascade) | Rows removed with the device; requests 404 | APPROVED (M2 FK) |
| Database unavailable | 500 with the standard envelope; **no empty or default policy**, and no 304 | APPROVED (honest responses) |
| Two concurrent publishes, same device | `SELECT … FOR UPDATE` on the `devices` row serialises them; `uq_protection_policies_device_version` is the backstop. On a `23505` the service retries **once** with the next version, then fails closed | PROPOSED (this plan) |
| Two concurrent publishes, different devices | No shared lock; both proceed. Only the per-device version sequence is ordered | PROPOSED |
| Duplicate publish of identical content | No version bump; returns the existing latest version (Q-31) | PROPOSED |
| Rollback | Publish the old document as a **new** version. Content equality is compared only against the *latest* version, so a rollback always bumps | APPROVED (M5 acceptance) |
| Publish vs revoke race | Publish may commit a version for a device being revoked; the read path refuses revoked devices, so no policy is served. The extra row is harmless history | PROPOSED, documented as accepted (SEC-M4-04 adjacency) |
| Client retries a read | Idempotent by construction; the client should reuse its `ETag` | APPROVED |
| Client polls too often | Bounded only if Q-32 is approved; otherwise an authenticated account can poll freely, which is a documented gap | PROPOSED |
| Malformed `If-None-Match` | Ignored (serve 200) rather than 400 — HTTP conditional requests are advisory | PROPOSED |
| Version exhaustion | Integer column; not a practical limit. Monotonicity asserted in tests | — |

**Idempotency:** reads are naturally idempotent; the only non-idempotent operation (publish) is
guarded by the device-row lock, a content-equality check, and a unique constraint. There is no
retry loop that could double-publish: one retry, one version, one transaction.

**No time-based correctness:** versions order policy, not clocks; `ETag` derives from the version,
never from `updated_at`, so a no-op `UPDATE` cannot invalidate device caches.

---

## 8. Test strategy

Existing conventions apply: real PostgreSQL via `tests/conftest.py` fixtures, real Redis for
limiter tests, `TestClient`/`httpx.ASGITransport`, no live third-party calls, no timing-only
assertions.

### 8.1 Unit — `tests/unit/test_policy_document.py`

| Test | Asserts |
|---|---|
| `test_valid_document_round_trips` | Every §6.4 field accepted; serialisation stable |
| `test_unknown_field_is_rejected` | `extra="forbid"` — a typo cannot be silently dropped |
| `test_missing_required_field_is_rejected` | Each required field, one at a time |
| `test_wrong_types_are_rejected` | `safe_search` string, `policy_version` string, `custom_allowlist` scalar |
| `test_oversized_document_is_rejected` | 64 KiB bound, measured on serialised bytes |
| `test_non_empty_custom_lists_are_rejected_until_decided` | Q-28 fail-closed default |
| `test_canonical_hash_is_order_insensitive` | Dedupe cannot be bypassed by key order |
| `test_etag_matches_version` / `test_if_none_match_parsing` | `*`, comma lists, weak prefix, mismatch, malformed |

### 8.2 Integration — `tests/integration/test_policy.py`

| Test | Asserts |
|---|---|
| `test_publish_then_get_returns_document` | 200, full body, `ETag: "v1"` |
| `test_versions_increment_monotonically` | 1, 2, 3 for three publishes; rows preserved |
| `test_if_none_match_returns_304_without_body` | 304, empty body, same `ETag` |
| `test_mismatched_etag_returns_200` | Stale validator gets the new document |
| `test_identical_publish_does_not_bump_version` | Q-31 behaviour, one row |
| `test_rollback_publishes_new_version_with_old_content` | Version N+1 carrying version 1's document |
| `test_no_policy_returns_404` | `policy_not_found` |
| `test_revoked_device_returns_404` | `device_revoked`, even with a policy row present |
| `test_foreign_device_returns_404` | `device_not_found`, identical to unknown |
| `test_malformed_device_id_returns_422` | Matches M4's documented path behaviour |
| `test_response_has_no_store_headers` | `Cache-Control`, `Vary` |
| `test_only_latest_version_is_served` | Older versions remain in the table but are not returned |
| `test_concurrent_publish_creates_unique_versions` | N parallel publishes → N distinct versions, no gaps, no duplicate version |
| `test_concurrent_publish_and_revoke_serves_nothing` | After both, read is 404; no 5xx |
| `test_history_is_never_rewritten` | Row count grows; no `UPDATE` of `policy_json` for existing versions |

### 8.3 Contract — `tests/contract/test_policy_document.py`

A new `tests/contract/` directory (pytest already collects `tests/` recursively; no config
change). Asserts the response field set is **exactly** §6.4 — no extra keys, no omissions — and
pins the recovered types with a comment that X6 is still REQUIRES VALIDATION. Also pins the error
envelope and `ETag` format so a future client break is a test failure, not an incident.

### 8.4 Security — `tests/security/test_policy_access.py`

| Test | Asserts |
|---|---|
| `test_policy_requires_authentication` | 401 + `WWW-Authenticate` |
| `test_cross_account_policy_is_404` | Account B cannot read A's device policy, even with A's `device_id` |
| `test_304_is_not_returned_before_authorization` | A matching `If-None-Match` from another account still yields 404 |
| `test_policy_body_never_logged` | `caplog` contains no document field, list entry, or hash of the body |
| `test_response_contains_no_key_material` | No `public_key`, `key_id`, or internal columns |
| `test_revoked_device_cannot_obtain_policy` | M4 revocation semantics preserved |
| `test_disabled_account_policy_access` | Whatever Q-30 decides is pinned |
| `test_device_id_cannot_be_substituted_by_user_id` | `user_id` in query is rejected/ignored per decision |

### 8.5 Concurrency and failure

Concurrent publishes use `asyncio.gather` with explicit assertions on the multiset of resulting
versions (deterministic: versions are unique and contiguous), never on elapsed time. Publish is
also exercised against a device being revoked concurrently. No new mock of PostgreSQL: the
migration fixture remains the source of truth.

### 8.6 Deliberately not tested on this machine

Device-side cache behaviour, real offline enforcement, platform keystores, and any timing
behaviour of a real client. These are **REQUIRES VALIDATION** on hardware and are not claimed.

---

## 9. Observability

### 9.1 Events (names follow the M3/M4 convention)

| Event | Level | Fields |
|---|---|---|
| `policy.published` | INFO | `device_id`, `version`, `document_hash_prefix` (first 12 hex chars) |
| `policy.publish_noop` | INFO | `device_id`, `version` (identical content, no bump) |
| `policy.publish_retried` | WARNING | `device_id`, `attempt`, `reason` (`unique_violation`) |
| `policy.publish_rejected` | INFO | `reason` only (`invalid_document`, `oversized`, `unsupported_field`) — never the value |
| `policy.served` | INFO | `device_id`, `version`, `conditional` (bool) |
| `policy.not_found` | INFO | `device_id`, `reason` (`no_policy`, `revoked`, `unknown`) |
| `rate_limit_unavailable` | WARNING | `reason` (reused M3/M4 event) |

### 9.2 Sensitive-data rules

- **Never logged:** `policy_json`, any `custom_allowlist` / `custom_blocklist` entry, the response
  body, bearer tokens, or the full document hash (truncated prefix only).
- The M4 redaction filter matches **field names**, so it cannot protect a document logged under
  an innocuous key. M5 therefore forbids logging the document at all, and a test asserts the whole
  document is absent from captured logs. This is a control, not a fix to the filter.
- No metric label may carry a domain, `device_id`, or account id (cardinality and privacy).
- No audit rows until M10; the log events above are the M5 record, and that gap is repeated in
  `security.md` §11 when M5 lands.

---

## 10. Ordered implementation tasks and acceptance criteria

Each task is a reviewable unit. "Verify" is the command that must pass at the end of the task.

| # | Task | Acceptance | Verify |
|---|---|---|---|
| **T1** | `app/schemas/policy.py`: document model (strict), response model, `ETag` helpers, canonical hash, bounded size | Unit tests in §8.1 pass; unknown fields and oversized documents rejected | `uv run pytest tests/unit/test_policy_document.py -q` |
| **T2** | `app/repositories/policies.py`: latest-by-device, insert next version, `FOR UPDATE` device lock helper (reusing `is_unique_violation`) | Repository tests prove latest selection uses the index path and that a duplicate `(device_id, version)` is classified, not swallowed | `uv run pytest tests/integration/test_policy.py -q` |
| **T3** | `app/services/policy_service.py`: `publish()` (validate → lock → dedupe → insert), `get_for_device()` (auth result → revoked check → latest → ETag decision) | Service tests cover monotonic versions, dedupe, rollback, 404 paths | `uv run pytest tests/integration/test_policy.py -q` |
| **T4** | `app/api/v1/protection.py` route + `main.py` inclusion; `dependencies.py` `get_policy_service` | 200/304/401/404/422 contract tests pass; no write route exists | `uv run pytest tests/integration/test_policy.py tests/security/test_policy_access.py -q` |
| **T5** | Config additions **only if approved**: read rate limit (Q-32). Otherwise no config change | If skipped, `Settings` is untouched and no test references new fields | `uv run pytest tests/test_config.py -q` |
| **T6** | Contract tests and route-scope guard update (`tests/test_health.py` currently forbids `/protection`) | The guard allows **only** `/protection/policy` and still forbids status/heartbeat/events/sync | `uv run pytest tests/test_health.py -q` |
| **T7** | Documentation: `api-contracts.md` §3.3 status, `security.md` §3.2, `decisions.md` ADR-0015 + Q closures | Docs state SPEC vs PROPOSED labels and the M4 findings that remain open | `python3` link/lint check (no tabs, balanced fences) |

**Milestone acceptance (mapped to `phase-1-plan.md` §5 M5):**

| Criterion | Where satisfied |
|---|---|
| Version increments monotonically per device | T2/T3 + `test_versions_increment_monotonically`, `test_concurrent_publish_creates_unique_versions` |
| `If-None-Match` yields 304 | T1/T3 + `test_if_none_match_returns_304_without_body` |
| Rollback publishes a new version with old content | T3 + `test_rollback_publishes_new_version_with_old_content` |
| Strict schema before storage and response | T1/T3 + unit suite and response re-validation |
| Device receives only its own policy | T4 + `test_cross_account_policy_is_404` |
| Stale device keeps enforcing; `DEGRADED` only after tolerance | **Device keeps enforcing: satisfied by design (no expiry).** The `DEGRADED` transition is **not implemented in M5** — see Q-29 |

Final verification for the milestone, once implemented:
`uv run pytest && uv run ruff check . && uv run mypy && uv run alembic check`.

---

## 11. Risks, unresolved decisions, and approvals required

### 11.1 Conflicts and gaps found while reconciling the documents

| # | Issue | Evidence | Impact on M5 |
|---|---|---|---|
| C8 | **Custom domain lists conflict with the "money-adjacent rule"** — §6.4 includes `custom_allowlist` / `custom_blocklist`, while `phase-1-plan.md` §3F says no column stores a domain | `api-contracts.md` §4.3 vs `phase-1-plan.md` §3F | M5 proposes rejecting non-empty lists until decided (Q-28) |
| C9 | **M5's acceptance includes a state transition (`DEGRADED`) that belongs to M6's staleness sweep** | `phase-1-plan.md` §5 M5 vs §5 M6 (`workers/jobs.py` staleness sweep) | Proposal: M5 delivers retrieval; the transition moves to M6 (Q-29) |
| C10 | **No publish path exists** — the plan lists only the policy route, and no admin/actor model exists anywhere | `phase-1-plan.md` §5 M5 files; `api-contracts.md` §3.3 | Publish is internal service only (Q-25) |
| C11 | **No account-level policy defaults storage** — §3C says device rows are "materialised from account defaults", but no table or column holds defaults | `phase-1-plan.md` §3C vs M2 schema | M5 cannot materialise defaults; publish supplies a document (Q-25/Q-27) |
| C12 | **`devices.policy_version` semantics are ambiguous** — "latest published" vs "last applied by the device" (heartbeats carry an applied version in M6) | `app/models/devices.py`, `api-contracts.md` §4.1 | Proposal: M5 leaves it untouched (Q-27) |
| C13 | `docs/architecture.md` §5 names `devices.last_seen_at`; the model and migration have `last_heartbeat_at` | `architecture.md` §5 vs `app/models/devices.py` | Documentation mismatch only; not M5's to fix, but relevant to M6 staleness |
| C14 | `.env.example` exists at the **repository root**, not in `backend/` where `Settings` reads `.env`, and its header still says "the backend that consumes these values does not exist yet". It already lists policy knobs — `POLICY_DEFAULT_VERSION=1`, `POLICY_FAIL_MODE=fail_closed_when_enforced` — that `app/config.py` does **not** define | `.env.example` (mtime Nov 7 09:45) vs `backend/app/config.py` | M5 must decide whether `POLICY_DEFAULT_VERSION` is a real default to consume (Q-26) or stale documentation; the header and M5's own config additions belong in task T7 |
| C15 | §6.4 value **types** remain column-scrambled (X6), so the document schema may be wrong in a way only a human PDF read can settle | `phase-1-plan.md` §2 X6 | Implement behind one module; treat contract tests as provisional |
| C16 | The template can fail startup if copied verbatim: `DEVICE_SIGNATURE_ALGORITHM=ES256` against the `Literal["ES256-DER"]` field, and `GUARDRAIL_LOG_LEVEL` / `GUARDRAIL_LOG_FORMAT` against the `LOG_LEVEL` / `LOG_FORMAT` fields (unknown variables are silently ignored because `extra="ignore"`) | `.env.example` vs `backend/app/config.py` | Not M5's to fix; recorded so M5's docs task does not copy these values and so the drift is not mistaken for a policy decision |

### 11.2 Decisions requiring approval

Numbering continues after the M4 plan's Q-23.

| ID | Question | Recommendation | Consequence of guessing wrong |
|---|---|---|---|
| **Q-24** | How does the server know which device is calling, before M6 adds device authentication? | Required `?device_id=` query parameter, ownership-checked | A path or header choice is a client-visible contract change |
| **Q-25** | Who publishes policy in M5, given no admin route and no account-defaults storage? | Internal `PolicyService.publish()` used by tests and a future admin surface; no HTTP write route | Adding a route now creates an unauthenticated write surface |
| **Q-26** | Device enrolled but no policy exists: 404, or synthesise a default? Note C14: the template already names `POLICY_DEFAULT_VERSION` / `POLICY_FAIL_MODE`, so if a default document is intended it should be built from those settings rather than from new invented symbols | **404 `policy_not_found`** — never fabricate a policy a user did not configure. If a default document is later approved, M5 authors it in one module and validates it like any other document | A fabricated default could be reported as `PROTECTED` |
| **Q-27** | `devices.policy_version`: latest published, or last applied? | **Leave untouched in M5**; M6 writes the applied version from heartbeats | Mis-defining it now would corrupt M6's staleness logic |
| **Q-28** | May `policy_json` store user domain lists, given the money-adjacent rule? | **Reject non-empty lists in M5** until a privacy decision is recorded | Silently storing domains contradicts a documented privacy rule |
| **Q-29** | Does M5 implement the `DEGRADED`-after-tolerance transition? | **No — reassign to M6**, which owns the sweep and the tolerance setting | M5 would need worker code and a new tolerance config, expanding scope |
| **Q-30** | May a disabled account read policy? | **403 `account_disabled`**, consistent with enrollment | Also settles part of SEC-M4-07's exposure window |
| **Q-31** | Does republishing identical content bump the version? | **No bump** for the latest-content case; rollback still bumps because it differs from the latest | Bumping on every publish would invalidate every device cache for no change |
| **Q-32** | Rate limit policy reads? | Per-account limit (default 60 per 5 minutes), fail-open per ADR-0012 | Without it, polling is unbounded; with it, a new config field and M1-style approval |

### 11.3 Proposed schema, API, and dependency changes

| Kind | Proposal | Approval needed |
|---|---|---|
| **Schema** | **None.** M5 uses the existing `protection_policies` columns, unique constraint, and index | None |
| **API** | One `GET /api/v1/protection/policy` route (already documented as PROPOSED), plus the Q-24 `device_id` query parameter; new error codes `device_revoked` and `policy_not_found` | Q-24, Q-26 |
| **Configuration** | Optional `policy_read_limit_per_account` (Q-32) | Q-32 |
| **Dependencies** | **None.** Standard library + existing FastAPI/Pydantic/SQLAlchemy | None |

### 11.4 What M5 does not claim

- No implementation exists; no test in §8 has been run.
- Policy document types are the recovered reading; X6 is still **REQUIRES VALIDATION**.
- Device-side enforcement, offline behaviour, and honest `PROTECTED` reporting remain
  device responsibilities and are unverified here.
- M4 findings (SEC-M4-04/05/07/08) are **not** resolved by this plan; the redaction limitation is
  mitigated for policy documents by a logging rule, not repaired.
- No claim of complete visibility, complete blocking, or tamper detection from a missing
  heartbeat. Missing telemetry is `OFFLINE_OR_UNREACHABLE`, never an accusation.

**Stop point:** this document ends M5 planning. Implementation waits for explicit authorization,
including answers to Q-24 through Q-32.
