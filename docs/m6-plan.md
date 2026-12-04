# Guardrail — M6 Implementation Plan: Heartbeat Authentication and Replay Protection

**Status:** IMPLEMENTED (revision 3). M6 implementation was authorized after revision 2 was
reviewed, and the shipped behaviour is recorded in [`decisions.md`](decisions.md) ADR-0016.
This document remains the design record; where implementation chose a detail revision 2 did not
fix, ADR-0016 and the final M6 report say so.

**Revision history:**

| Rev | Change |
|---|---|
| 1 | Initial plan; Q-33–Q-48 raised as open decisions |
| 2 | Q-33–Q-48 **approved and incorporated**; adds durable heartbeat identity digest, moves the per-device rate limit after ownership and revocation, separates account status from device protection state, withdraws the sweep-index migration pending query-plan evidence |
| 3 | Implementation authorized and completed (M6-DB-1 approved); §13 tests exist and pass, with results in the final report and decisions in ADR-0016 |

**Authorization for this document:** "M6 Planning Authorization" and "M6 — Planning Corrections
Only". Both are planning-only: the corrections task explicitly forbids touching code, tests,
migrations, dependencies, configuration, or other documentation, and forbids implementation.

**Source of truth:** `Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft) and
`AGENTS.md`. Where this plan and the PDF disagree, the PDF wins and the discrepancy is recorded
in [`decisions.md`](decisions.md) by a later, authorized change.

**Labels used throughout:**

| Label | Meaning |
|---|---|
| **SPEC** | Read from the PDF (quoted or closely paraphrased) |
| **APPROVED** | Decided in `docs/`, by a prior milestone authorization, or by the Q-33–Q-48 approvals |
| **PROPOSED** | Engineering design filling a gap; still needs approval before implementation |
| **REQUIRES VALIDATION** | Needs the PDF read by eye or physical hardware |
| **UNRECOVERED** | Not recoverable from the PDF text extraction |

---

## 0. Scope summary

M6 makes the backend able to **accept a signed, replay-resistant device report and turn it into
an honest protection state** — and nothing more.

| In scope (M6) | Out of scope (later) |
|---|---|
| `POST /protection/heartbeat` with ECDSA P-256 DER signature verification | Protection events and their idempotency (**M7**) |
| `GET /protection/status` with authenticated ownership checks (**Q-33 APPROVED**) | Contact invitations and visibility (**M8**) |
| Versioned canonical byte string, including `network_state` (**Q-34 APPROVED**) | Notification outbox writes, providers, delivery (**M9**) |
| Durable heartbeat identity digest → safe duplicate retries, conflicting reuse rejected | Durable audit rows and replay counters (**M10**) |
| Timestamp window, monotonic sequence gate, duplicate classification | Durable protection-state transition history (**Q-39: M9**) |
| Protection-state evaluation and storage | `POST /protection/sync` (not in M6 scope) |
| Policy-version acknowledgement from the heartbeat | Key rotation endpoint, hardware attestation |
| ARQ staleness and policy-drift sweep (`app/workers/jobs.py`) | Enrollment proof-of-possession (**Q-45: deferred**) |
| Policy-document validation before 200/304 (**Q-47 APPROVED**) | Sweep index migration (**Q-41: only after query-plan evidence**) |
| One approved migration adding the identity digest column (§10.1) | Any M7–M13 work |

**The central honesty rule for M6:** a signed heartbeat proves *what the device claims and that
it holds the registered key*. It does not prove enforcement, does not prove that any content was
filtered, and silence proves nothing at all. The API therefore reports the device's declared
state plus the server's evaluation of the evidence it actually has — never "filtered",
"blocked", or "clean". Missing telemetry is `OFFLINE_OR_UNREACHABLE`, never tampering.

---

## 1. Recovered M6 scope

### 1.1 Quoted scope (not inferred)

`phase-1-plan.md` §5, M6 — *Heartbeat authentication and replay protection*:

- **Files:** `app/api/v1/protection.py` (heartbeat route), `app/services/heartbeat_service.py`,
  `app/security/device_signature.py`, `app/workers/jobs.py` (staleness sweep),
  `tests/integration/test_heartbeat.py`, `tests/security/test_replay.py`.
- **Dependencies:** none.
- **Security:** signature over the versioned byte string; ±120 s skew; single-statement
  monotonic sequence gate; duplicate sequence is idempotent-200 with no state change; rejected
  replays are counted and audited; a missing heartbeat yields `OFFLINE_OR_UNREACHABLE`, never
  tampering.
- **Acceptance:** valid heartbeat updates state and `last_sequence`; replayed sequence is
  refused; a signature over different bytes is refused; future/past timestamps outside skew are
  refused; staleness sweep flips state without creating a "tampered" event.
- **Verify:** `uv run pytest tests/integration/test_heartbeat.py tests/security/test_replay.py -q`.

Sequencing (same document): **M6 depends on M4** (device identity and a registered key) **and
M5** (a policy version to acknowledge).

### 1.2 Scope changes authorized by the corrections task

Three additions were explicitly approved and are now part of M6 rather than optional:

1. **`GET /protection/status`** — Q-33 approved; the M5 plan had already assigned it here.
2. **A durable heartbeat identity record** — required to distinguish an identical retry from a
   conflicting reuse of the same sequence (§5.2). This is the one schema change in M6.
3. **M5 follow-ups** — policy-document validation before 200/304 (Q-47) and tests pinning
   disabled-account session behaviour (Q-48). Neither changes the M3 auth contract; the first
   changes `PolicyService` behaviour by making an existing validation unconditional.

Everything else in the phase-1 M6 scope is unchanged. The double heartbeats of §1.3 remain
non-goals.

### 1.3 Non-goals, restated because they are easy to violate by accident

- **No event ingestion.** M6 writes no `protection_events` row — including for staleness. That
  is M7. The acceptance line "without creating a 'tampered' event" is satisfied trivially *and*
  checked by a test that asserts the table is untouched.
- **No notifications.** No `notification_outbox` row, no provider call, no preference lookup.
  `notification_outbox.event_id` is `NOT NULL`, so M6 could not enqueue without first inventing
  an event — another reason the boundary is enforceable.
- **No transition history.** Q-39 approved deferring durable transitions to M9; M6 overwrites
  `devices.protection_state` and records the consequence for alerting in §9.
- **No device-bound sessions.** M3 refresh tokens keep `device_id = NULL`; M6 does not change
  the login contract (carried M4 gap 13).
- **No key rotation.** The verifier enables it, but the endpoint has its own prerequisite
  (proof-of-possession over the *current* key) and is not in M6's file list.
- **No attestation and no hardware-backed claim.**
- **No TLS interception, traffic inspection, history collection, or Accessibility use**
  (`security.md` §1). Heartbeats carry coarse state, never domains or content.

---

## 2. Existing architecture and dependencies

### 2.1 What M1–M5 already provide

| Capability | Location | How M6 uses it |
|---|---|---|
| App factory, router inclusion, lifespan | `app/main.py` | `protection.router` already included; heartbeat and status join it |
| Fail-closed settings | `app/config.py` | Heartbeat/skew/staleness fields already exist; M6 adds only the approved set (§2.3) |
| Async engine/session factory | `app/database.py`, `app/main.py` | Reuses `get_session`; the worker builds its own factory from the same helper |
| Bearer auth producing `user_id` | `app/dependencies.py::get_current_user` | The only source of ownership in M6, and now the first gate before any per-device quota is spent |
| Stable error envelope | `app/errors.py` | New codes join `{"error": {"code", "message"}}` |
| Redis sliding-window limiter, fail-open | `app/security/rate_limit.py` | Per-device heartbeat limit (ADR-0012 policy reused), invoked **after** ownership and revocation |
| Central log redaction by field name | `app/logging.py` | `signature` is already an exact sensitive name; M6's rule is stricter: never log the payload at all |
| Device ownership + soft revocation | `app/repositories/devices.py`, `app/services/device_service.py` | Ownership and `revoked_at` checks; `get_by_id` exists for non-user-scoped reads |
| Registered keys | `app/models/devices.py::DeviceKey`, `app/security/device_keys.py` | `key_id`, canonical base64 SPKI, `revoked_at`, `not_before`, `not_after`; M4 canonicalises but **verifies nothing** |
| Policy history | `app/models/protection.py::ProtectionPolicy`, `app/repositories/policies.py` | Acknowledged versions are looked up; append-only, never updated |
| `devices.last_sequence`, `last_heartbeat_at`, `protection_state`, `policy_version` | migration `d9bf0c2d5a26` | All four exist; one **new** column is required for duplicate identity (§10.1) |
| Policy read contract | `app/api/v1/protection.py`, `app/services/policy_service.py` | Heartbeat reuses its check ordering and 404 conventions |

### 2.2 Gaps this milestone must close (and one it must not)

1. **Nothing verifies a signature.** `app/security/device_keys.py` parses and canonicalises
   public keys and states plainly that it verifies no signature. M6 adds the verifier.
2. **Nothing writes `devices.last_heartbeat_at`, `last_sequence`, or `protection_state`.** All
   three carry server defaults; only the heartbeat and the sweep will ever write them.
3. **No durable heartbeat identity exists.** `last_sequence` alone says *that* a sequence was
   accepted, not *which bytes* were accepted, so it cannot distinguish a retry from a conflicting
   reuse (correction A, §5.2). M6 adds one digest column.
4. **There is no worker.** `app/workers/` does not exist. `arq>=0.26` is declared in
   `pyproject.toml` and locked at `arq 0.28.0` in `uv.lock`; `redis` is already a dependency, so
   **M6 needs no dependency approval**.
5. **`audit_logs` exists but has no writer** (M10). "Rejected replays are counted and audited"
   therefore cannot be fully satisfied in M6: counters are structured log events until M10.
   Recorded as a limitation, not papered over.
6. **No transition history exists.** Q-39 approved deferring it to M9; §9 records what that means
   for alerting.
7. **Account status is enforced unevenly.** Enrollment and policy reads check
   `users.account_status`; `AuthService.refresh`, device list/detail/revoke do not (§15.2c).
   Heartbeat and status check it; the M3 contract stays untouched (Q-48).
8. **M5 returns 304 before validating the stored document** (Q-47). Fixed in M6 as an approved
   follow-up, with a test.
9. **Not to be "fixed" here:** `devices.public_key` stays `NULL` (Q-17); `architecture.md` §5's
   `last_seen_at` name stays a documentation mismatch (conflict C13) until a documentation
   change is authorized.

### 2.3 Configuration

Already present and sufficient: `heartbeat_interval_seconds=300`,
`heartbeat_warn_after_seconds=600`, `heartbeat_alert_after_seconds=900`,
`heartbeat_clock_skew_seconds=120`, `device_signature_algorithm="ES256-DER"`,
`auth_rate_limit_window_seconds=300`, and the validator requiring warn < alert.

APPROVED additions (Q-37, Q-41, Q-42), validated like every existing setting:

| Setting | Proposed default | Bounds | Why |
|---|---|---|---|
| `heartbeat_rate_limit_per_device` | 20 | `ge=1, le=1000` | Q-42 approved value; applied only after ownership and revocation |
| `heartbeat_rate_limit_window_seconds` | 60 | `ge=10, le=3600` | Makes "per minute" explicit instead of reusing the 300 s auth window |
| `policy_staleness_tolerance_seconds` | 86400 | `ge=300, le=2592000` | Q-37 approved 24-hour provisional tolerance |
| `staleness_sweep_batch_size` | 500 | `ge=1, le=5000` | Bounds one sweep statement |
| `staleness_sweep_enabled` | `true` | bool | Lets tests and single-process development run without a worker; default stays on |

`.env.example` drift is **not** repaired here (conflict C17): it defines
`HEARTBEAT_RATE_LIMIT_PER_MINUTE=2` and `DEVICE_KEY_MAX_AGE_DAYS=365`, which no `Settings` field
consumes, and `DEVICE_SIGNATURE_ALGORITHM=ES256`, which fails `Literal["ES256-DER"]` if copied
verbatim. M6's implementation task adds only the approved variables in the existing style,
without rewriting the template.

---

## 3. Heartbeat API and strict contracts

### 3.1 Request — `POST /api/v1/protection/heartbeat`

Contract status: **PROPOSED path (X5)**; field *names* are the recovered §4.1 payload and are
**SPEC/REQUIRES VALIDATION**. `key_id` is an approved M4 addition to the payload (phase-1 §3B:
"Heartbeats carry `key_id`") and is **missing from the sample in `api-contracts.md` §4.1** —
conflict C18.

```json
{
  "device_id": "6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11",
  "key_id": "0b9d2c77-3f0e-4a51-8c2d-6a1f5e9b7c34",
  "sequence": 4211,
  "timestamp": "2026-01-01T12:00:00Z",
  "protection_state": "protected",
  "vpn_state": "connected",
  "network_state": "online",
  "policy_version": 7,
  "signature": "MEUCIQ...base64..."
}
```

Strictness (`extra="forbid"`, unknown fields are a 422):

| Field | Type / rule | Status |
|---|---|---|
| `device_id` | UUID; must be owned by the token's `sub` and unrevoked | SPEC field, M4 ownership rule |
| `key_id` | UUID; must belong to that device, be unrevoked, and be within `not_before`/`not_after` | APPROVED (phase-1 §3B) |
| `sequence` | integer, `1 <= n <= 2^63-1` (BIGINT), strictly increasing per device | SPEC + APPROVED gate |
| `timestamp` | RFC 3339 UTC, **seconds precision, `Z` suffix** (Q-35 APPROVED) | SPEC field; canonical form APPROVED |
| `protection_state` | `protected \| degraded \| unverified \| disabled` | SPEC wire values are lowercase (X7); closed set APPROVED |
| `vpn_state` | `connected \| disconnected \| unknown` | Only `connected` recovered; closed set APPROVED (Q-36) |
| `network_state` | `online \| offline` | `online` recovered; closed set APPROVED (Q-36); signed (Q-34) |
| `policy_version` | integer `>= 0`; the version the **device has applied** | Q-27 semantics; ack rules §7 |
| `signature` | base64 (standard alphabet, no whitespace), DER ECDSA P-256, decoded `<= 128` bytes | APPROVED encoding (ADR-0004, M4 contract) |

**`offline_or_unreachable` is rejected on the wire.** A device that just reported is not
unreachable; that state is server-derived only. This is a deliberate 422, not a lenient mapping.

### 3.2 Response — 200

```json
{
  "device_id": "6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11",
  "protection_state": "PROTECTED",
  "policy_version": 7,
  "sequence": 4211,
  "last_heartbeat_at": "2026-01-01T12:00:02Z",
  "duplicate": false
}
```

- `protection_state` is the **stored, evaluated** state (uppercase internal form), which may be
  lower than the claim (§6). The response never echoes an unverified claim as fact.
- `policy_version` is the applied version **after** the acknowledgement rule (§7).
- `duplicate` is `true` **only** when the request is byte-identical, under the canonical signed
  encoding, to the heartbeat already accepted for that sequence (Q-43, §5.2).
- No key material, signature, payload digest, server timestamp beyond `last_heartbeat_at`, or
  policy document.

### 3.3 Status read — `GET /protection/status?device_id=…` (Q-33 APPROVED)

Included in M6. Same selector and check ordering as the policy read: **401 → 403
`account_disabled` → 404 `device_not_found` (unknown or foreign) → 404 `device_revoked` → 200**.
Read-only: it takes no row lock, performs no UPDATE, and never advances `last_sequence`.

```json
{
  "device_id": "6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11",
  "protection_state": "OFFLINE_OR_UNREACHABLE",
  "last_heartbeat_at": "2026-01-01T11:00:00Z",
  "heartbeat_age_seconds": 3602,
  "policy_version": 7,
  "policy_version_latest": 9,
  "evaluated_at": "2026-01-01T12:00:02Z"
}
```

`protection_state` is the **effective** state (§6.4), so the answer is truthful between sweeps.
`policy_version_latest` is `null` when no policy exists. The response carries no account-status
field: account state is an authorization fact, not part of the device's protection state (§6.1).

### 3.4 Error contract and check order

| HTTP | `code` | When | Notes |
|---|---|---|---|
| 401 | `invalid_token` | Missing/expired/malformed access token | Unchanged from M3 |
| 403 | `account_disabled` | `users.account_status != 'active'` | Consistent with Q-30; returns before any per-device quota is spent |
| 404 | `device_not_found` | Unknown **or** foreign device | Identical bodies, M4/M5 convention |
| 404 | `device_revoked` | `revoked_at IS NOT NULL` | No state write, no key lookup, no quota spent |
| 429 | `rate_limited` | Per-device limit exceeded | Only reachable by the owning account; `Retry-After` |
| 401 | `invalid_signature` | Bad DER, wrong key, unknown/revoked/out-of-window key, verification failure | One code for all: do not confirm key existence or revocation state |
| 409 | `sequence_conflict` | `sequence == last_sequence` but the canonical payload bytes differ | Same-sequence reuse refused; no write |
| 409 | `sequence_replayed` | `sequence < last_sequence` | Counted via a stable log event |
| 409 | `timestamp_out_of_window` | `abs(now - timestamp) > heartbeat_clock_skew_seconds` | Device clock problem or replay |
| 422 | `validation_error` | Schema, unknown enum, `offline_or_unreachable`, non-canonical timestamp | Field names only, never values |
| 500 | `internal_error` | Unexpected failure | No internals; see §3.6 |
| 503 | `service_unavailable` | Database unavailable (`OperationalError`, pool timeout) | Retry; never re-enroll or discard the session |

**Fixed check order (correction B, approved Q-42):**

```text
1. schema validation                       (no database, no Redis)
2. bearer authentication                    → user_id (no database)
3. account status                           → 403
4. device ownership                         → 404 device_not_found
5. device revocation                        → 404 device_revoked
6. per-device rate limit                    → 429   (Redis, fail-open)
7. key lookup and validity                  → 401 invalid_signature
8. signature verification                   → 401 invalid_signature
9. sequence identity classification         → 409 sequence_conflict / sequence_replayed, or 200 duplicate
10. timestamp window  (only if sequence is new)
11. atomic sequence gate UPDATE             → 200
```

Two ordering notes, both deliberate:

- **Rate limiting is step 6, not step 2** (previously wrong). See §3.5.
- **Duplicate classification precedes the timestamp check.** An identical payload already
  accepted for the current sequence is provably the same message — the digest matches and the
  signature verified — so a retry that arrives after the 120 s window must not be reported as a
  clock error. Sequence-conflict and replay responses also come before the timestamp check, so
  a client cannot use timestamp errors to probe an already-answered sequence.

### 3.5 Rate limiting after authentication, ownership, and revocation

The heartbeat body carries a `device_id` the caller can choose freely. A limiter keyed on that
body field *before* ownership is established lets any anonymous caller spend a victim device's
budget: 20 requests per minute at the victim's `device_id` produce 429 for the real device, which
stops reporting, which produces a false `OFFLINE_OR_UNREACHABLE` — a security-relevant outcome,
not merely noise. The same flaw lets one account exhaust another account's device quota.

The corrected order removes both:

- **Step 2** proves *who* is calling before any per-device counter is touched.
- **Step 3** stops a disabled account before quota is spent.
- **Step 4** resolves `device_id` **inside** the ownership predicate, so a foreign or unknown
  device returns 404 without consuming the owner's budget — the counter is never reached, because
  the request has already failed.
- **Step 5** does the same for revoked devices.
- Only then is the counter incremented, and the key is `heartbeat:{sha256(device_id)}` (hashed so
  Redis holds no raw identifiers, matching M5's hashed-account keys). Only the owning account can
  consume the device's quota, and only a device that still exists and is not revoked has a quota
  to consume.

The cost of moving the limiter later is bounded: steps 3–5 are three indexed lookups, and
signature verification still happens after the limit, so a flood is stopped before any
cryptography. Fail-open behaviour is unchanged (ADR-0012) and logged as `rate_limit_unavailable`.

**Coarse pre-authentication IP limiting is a separate control and is not part of this
limiter.** If added later it would be keyed on the peer address, applied before token
validation, sized for DoS rather than fairness (e.g. 120 requests/minute/IP), and it would never
replace the authenticated per-device limit — an IP limit cannot distinguish the owner from a
stranger behind the same NAT, and the per-device limit cannot bound a distributed flood. Not
implemented in M6 (Q-50).

### 3.6 Database failure versus authentication or validation failure

These must not be conflated, because a client that receives 401/404/409 for an infrastructure
failure will discard a valid heartbeat and may re-enroll.

| Class | Examples | Response | Retryable by client |
|---|---|---|---|
| Schema/validation | missing field, unknown enum, bad timestamp form | 422 | no |
| Authentication | bad token, bad signature, unknown/revoked key | 401 | no (re-auth or re-enroll) |
| Authorization/existence | disabled account, foreign/unknown/revoked device | 403/404 | no |
| Protocol conflict | replay, same-sequence different bytes, skew | 409 | no; advance the sequence |
| Policy limit | per-device rate limit | 429 + `Retry-After` | yes, after the delay |
| Infrastructure | `OperationalError`/`DBAPIError`, connection loss, pool timeout | **503 `service_unavailable`** | yes, with backoff |

The current `app/errors.py` maps database unavailability (`OperationalError` and pool timeout)
to **503 `service_unavailable`**. This is the current implemented behaviour (Q-51); the earlier
M6 plan text describing a 500 was superseded. A database failure is never translated into 401,
403, 404, or 409. The distinction is enforced by keeping infrastructure exceptions outside the
service's domain-error mapping and is covered by a test that simulates a failing session.

### 3.7 What a heartbeat does and does not assert

A heartbeat asserts: *this device holds the private key registered as `key_id`, and at sequence
`N` it declared the following state and applied policy version.* It asserts nothing about what
the device displayed, blocked, or filtered.

Consequently the API and every document must say "the device reports", "last confirmed", "no
recent report", "the device's declared state" — never "content filtered", "protection verified
end-to-end", "all traffic blocked", or "device clean". `PROTECTED` is the server's evaluation of
the evidence available to it: a valid signature, an internally consistent claim, a recent
timestamp, and an applied policy version that exists. §6.5 lists the prohibited phrasings.

---

## 4. Signature verification and proof of possession

### 4.1 Canonical, versioned byte string

The approved design (`phase-1-plan.md` §3B) defines the bytes explicitly rather than as canonical
JSON, because JSON canonicalisation breaks across Kotlin/Swift/Python on number formatting and
escaping. `network_state` is **included** — Q-34 approved — so no signed claim is left mutable
(conflict C19 is closed for M6).

Approved v1 layout (exact bytes, `\n` between lines, **no trailing newline**):

```text
guardrail-signature-v1
device_id=<uuid>
key_id=<uuid>
sequence=<int>
timestamp=<RFC3339 UTC>
protection_state=<wire-token>
vpn_state=<wire-token>
network_state=<wire-token>
policy_version=<int>
```

Canonicalisation rules (all mandatory, each with a unit test):

- ASCII only; every value is the **wire token as sent**, after schema validation (lowercase).
- UUIDs: lowercase, hyphenated, 36 characters, no braces or URN prefix.
- Integers: base 10, no leading zeros, no `+`, no whitespace.
- Timestamp: exactly `YYYY-MM-DDTHH:MM:SSZ` — no fractional seconds, no numeric offset. The
  client signs the string it sends; the server does not rewrite it before verification (Q-35),
  which removes the "sign after normalisation" ambiguity entirely.
- Field order is fixed as above; a missing or extra line is a verification failure, not a
  best-effort parse.
- The layout is versioned by the first line. A future layout adds `guardrail-signature-v2`; the
  server rejects unknown versions rather than guessing.

### 4.2 Verification algorithm

1. Strict base64 decode; reject whitespace, URL-safe alphabet, and decoded length `> 128` bytes
   before constructing any key object.
2. Load the stored key: `SELECT key_id, device_id, algorithm, public_key, revoked_at,
   not_before, not_after FROM device_keys WHERE key_id = :key_id AND device_id = :device_id`.
   A key belonging to another device is **not found** here; it never reaches verification.
3. Reject `algorithm != 'ES256-DER'`, `revoked_at IS NOT NULL`, `not_before > now`, or
   `not_after < now`. All map to `invalid_signature`; the specific reason is logged only.
4. `load_der_public_key(base64decode(stored_public_key))`, assert `EllipticCurvePublicKey` and
   `curve.name == "secp256r1"` (defence in depth; M4 already guaranteed it).
5. `public_key.verify(signature, canonical_bytes, ec.ECDSA(hashes.SHA256()))`, catching
   `InvalidSignature`, `ValueError`, and `TypeError` → `invalid_signature`.
6. Compute `payload_digest = SHA-256(canonical_bytes)` — the same bytes that were verified. This
   is the heartbeat identity used in §5.2. It is never returned and never logged.
7. Never compare or log the signature beyond a boolean outcome and a digest prefix.

Notes that belong in the module docstring, not in marketing copy:

- **ECDSA malleability:** a high-S variant of a valid signature also verifies. This is not a
  replay vector because the sequence/digest gate, not signature uniqueness, prevents replay. No
  low-S normalisation is imposed (it would reject legitimate platform output). A malleated
  signature over *different* bytes still fails verification; a malleated signature over the
  *same* bytes is, by definition, the same heartbeat.
- **No attestation:** possession of the key is proven; hardware backing is not, and M6 makes no
  such claim.
- **DER, not JOSE:** raw `r‖s` is rejected by shape. A client that sends JOSE ES256 will fail
  with `invalid_signature`; the contract says DER everywhere.

### 4.3 Proof of possession

- **At heartbeat (implemented):** every accepted report proves possession of the private key
  bound to the device. This closes the *forgery* half of SEC-M4-05: a key pre-registered by an
  attacker cannot produce a valid heartbeat for that device, so it cannot fake protection.
- **At enrollment (deferred, Q-45 APPROVED):** the *denial* half — an attacker registering a
  victim's public key on their own account, making the victim's enrollment fail with 409 — is not
  fixed by a heartbeat verifier. It is tracked as a separate task and changes the approved M4
  contract when it is designed. SEC-M4-05 stays **accepted**.
- **Rotation prerequisite:** the same verifier is what makes a safe rotation endpoint possible
  later (sign the new key with the current one). M6 does not add the endpoint.

---

## 5. Timestamp, sequence, replay, and duplicate identity

### 5.1 Timestamp

- Server time is the only clock that matters; the device's claim is compared, never trusted.
- Parsing is strict: the schema accepts only `YYYY-MM-DDTHH:MM:SSZ`. Anything else — offsets,
  fractional seconds, lowercase `z`, a space separator — is a 422 and never reaches comparison.
  The parser produces a timezone-aware UTC datetime; no "assume UTC" fallback exists.
- `abs(server_now(UTC) - timestamp) <= heartbeat_clock_skew_seconds` (120 s default). Outside
  the window: **409 `timestamp_out_of_window`**. Both directions are tested — a far-future
  timestamp is as suspicious as a stale one.
- Comparison runs **after** signature verification and after sequence identity classification
  (§3.4), so an unauthenticated attacker cannot use timestamp errors to probe, and an identical
  retry is not mislabelled as a clock problem.
- `last_heartbeat_at` is written from the **database** `now()`, not the device timestamp, so the
  staleness sweep has a single clock source. The device timestamp is not stored separately; the
  payload digest already pins it for duplicate purposes.

### 5.2 Accepted-heartbeat identity and duplicate detection (correction A)

`last_sequence` proves that a sequence was accepted; it cannot prove *what* was accepted. Two
different reports can carry the same sequence, and an idempotent retry is indistinguishable from
a conflicting reuse without a durable record of the accepted bytes.

**Identity definition (PROPOSED, approval item M6-DB-1):**

> The identity of an accepted heartbeat is `SHA-256` of its canonical signed byte string (§4.1),
> stored per device in `devices.last_heartbeat_digest` (32 bytes) in the same row update that
> advances `last_sequence`.

Why the digest and not the payload: it is 32 bytes, fixed-size, reveals nothing (no state, no
timestamp, no key material), and cannot be reversed into a report. Why not Redis: Redis is a
rate-limiter and a wake-up channel in this architecture, and a flush must never be able to reopen
a duplicate/replay window. The database row is the same source of truth as `last_sequence`, so
identity and ordering can never disagree.

**Classification (all four cases, fixed):**

| Case | Condition | Response | Write |
|---|---|---|---|
| **Higher** | `sequence > last_sequence` (and timestamp in window) | 200, evaluated state | gate UPDATE sets `last_sequence`, `last_heartbeat_digest`, `last_heartbeat_at`, state, ack |
| **Equal, same bytes** | `sequence == last_sequence` and stored digest == request digest | **200 `duplicate: true`**, current stored state, no timestamp re-check | none |
| **Equal, different bytes** | `sequence == last_sequence` and digest differs | **409 `sequence_conflict`** | none |
| **Lower** | `sequence < last_sequence` | **409 `sequence_replayed`** | none |
| **Legacy / unknown** | `sequence == last_sequence` but stored digest is `NULL` | **409 `sequence_replayed`** (identity cannot be proven) | none |

**Atomic acceptance.** The gate remains one statement, extended with the digest:

```sql
UPDATE devices
SET last_sequence = :seq,
    last_heartbeat_digest = :digest,
    last_heartbeat_at = now(),
    protection_state = :evaluated_state,
    policy_version = CASE WHEN :ack > policy_version THEN :ack ELSE policy_version END,
    updated_at = now()
WHERE id = :device_id
  AND revoked_at IS NULL
  AND last_sequence < :seq
RETURNING protection_state, policy_version, last_heartbeat_at;
```

`last_sequence < :seq` is what makes two concurrent *higher* heartbeats mutually exclusive: one
UPDATE matches, the other matches zero rows and is classified by a follow-up read. The digest is
written in the same statement, so there is no window in which a sequence has advanced while its
identity is stale, and no second write to fail independently.

**Race handling (deliberate, tested):**

| Race | Outcome |
|---|---|
| Same sequence, same bytes, two concurrent requests | One UPDATE wins; the other reads `last_sequence == seq` and the matching digest → 200 duplicate. Exactly one write. |
| Same sequence, different bytes, two concurrent requests | One wins; the other reads the winner's digest and returns 409 `sequence_conflict`. Deterministic: the conflict is detected, never silently absorbed. |
| Higher sequence vs equal sequence concurrently | Higher wins; the equal one then reads `seq < last_sequence` → 409 replay. Benign and honest. |
| Higher sequence vs revocation concurrently | After revoke commits, the predicate `revoked_at IS NULL` fails → 404, no write. |
| Digest read is stale relative to a concurrent commit | Only affects which of 409/200-duplicate is returned; never causes a second write for the same sequence. |

**Transaction boundary:** one transaction per heartbeat — optional classification read, gate
UPDATE, optional post-zero-row classification read, commit. No policy write, no key write, no
event, no outbox row.

**Retention:** one 32-byte value per device, overwritten on every accepted heartbeat. No history,
no growth, no interaction with the unresolved retention policy (Q-6). The digest is never
returned by any endpoint, never logged, and never used for authentication — only for duplicate
classification after the signature has already verified.

**Rejected alternative — a `heartbeat_receipts(device_id, sequence, digest)` table.** It would
allow idempotent answers for older sequences, but it grows without a defined retention rule
(Q-6 is unresolved) and would make every heartbeat a table insert plus a cleanup problem. The
product only needs duplicate answers for the *current* sequence, because an older sequence is a
replay by definition. Recorded so the choice is visible, not accidental.

### 5.3 Replay rules

- **Duplicate** (exactly the current sequence, byte-identical) is idempotent-200 with **no
  write**: the same request twice changes nothing, which is what makes client retries safe.
- **Conflict** (same sequence, different bytes) is refused with 409. The device must retry the
  original payload or advance its sequence; it must not re-sign the same sequence with a new
  timestamp, because the timestamp is part of the signed bytes and therefore part of identity.
- **Replay** (older sequence) is refused. The counter and the digest live on the device row —
  no Redis state, so a Redis flush cannot reopen a replay window.
- **Counters:** each rejection logs one stable event, `heartbeat.replay_rejected`, with
  `device_id`, `sequence`, `last_sequence`, and `reason` (`timestamp`, `sequence`, `conflict`,
  `signature`, `key`). These are countable by the log pipeline. **No durable audit row exists
  until M10**, so "counted and audited" is only half satisfied; §15 records this.
- **Cross-device replay:** a valid signature for device A cannot be replayed as device B, because
  the canonical bytes contain both `device_id` and `key_id`, and the key lookup is scoped by
  device. Tested directly.
- **No sequence wrapping:** `sequence` is bounded by BIGINT and the gate is strict `<`; a device
  that exhausts the range must be re-enrolled. Documented, not solved.

---

## 6. Protection state and account status

### 6.1 Two concepts that must not be merged (correction C)

| | **Account status** | **Device protection state** |
|---|---|---|
| Subject | the person and their account (`users.account_status`) | one enrolled device |
| Domain | identity / authorization | protection reporting |
| Values | `active`, `disabled` (existing schema) | `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE_OR_UNREACHABLE` |
| Written by | M2/M3 account lifecycle (no M6 writer) | heartbeat, sweep (and read-path evaluation, which never writes) |
| Reported by a device | never | yes, except `OFFLINE_OR_UNREACHABLE` |
| Effect | 403 on device-scoped routes while disabled | what the API reports about the device |
| Changes the other? | **no** | **no** |

Rules:

- Disabling an account **never** rewrites `devices.protection_state`, and suspension is **never**
  represented as `DISABLED`. `DISABLED` means "the user or OS turned protection off on this
  device"; using it for account suspension would put a false statement in a security product.
- Re-enabling an account restores access to whatever the device's own evidence says by then —
  not a snapshot taken at suspension.
- `revoked_at` is device lifecycle, not a protection state: revoked devices are 404 on every
  route and excluded from the sweep, and their stored state is never served.
- A device reporting `disabled` while its account is active stores `DISABLED`, and the sweep
  preserves it (Q-38).
- Conversely, a disabled account whose device stops reporting is still swept to
  `OFFLINE_OR_UNREACHABLE`: the sweep is account-status-agnostic because the clock does not care
  why a report stopped. The row is invisible while the account is disabled (403 on read) and is
  accurate when access returns.

### 6.2 Inputs to state evaluation

The evaluator takes exactly these inputs; nothing else may influence the result:

| Input | Source | Field | Effect |
|---|---|---|---|
| Account status | `users.account_status` | — | **Not an input to the state value.** Gates access (403) before evaluation |
| Enrollment | `devices` row existence | — | No row → 404; not a state |
| Revocation | `devices.revoked_at` | — | Revoked → 404; not a state |
| Latest accepted heartbeat | `devices.protection_state` | claim | Base claim; may be downgraded, never upgraded |
| Heartbeat freshness | `devices.last_heartbeat_at`, DB `now()` | age | Older than `heartbeat_warn_after_seconds` → `OFFLINE_OR_UNREACHABLE` |
| VPN state | last accepted payload (signed) | `vpn_state` | `protected` + not `connected` → `DEGRADED` (R3) |
| Network state | last accepted payload (signed) | `network_state` | No state effect in M6; recorded and signed (Q-49) |
| Applied policy version | `devices.policy_version` | ack | Unknown non-zero value cannot support `PROTECTED` (R4) |
| Latest published version | `protection_policies` max | version, `created_at` | Drift past tolerance → `DEGRADED` (R7) |

`network_state` is signed because it is part of what the device claims, and an unsigned claim is
a free tamper. It has no defined downgrade rule because a heartbeat may legitimately be queued
while the device is offline: treating `offline` as a protection failure would accuse a user for
a network condition. Whether it should ever influence the state is Q-49, not an assumption.

### 6.3 The five protection states

| State | Meaning | Evidence | Evaluator | Staleness | What may be said |
|---|---|---|---|---|---|
| `PROTECTED` | Enforcement active according to the device | Device claim + valid signature + `vpn_state == connected` + applied version exists (when non-zero) | Device reports; backend **may downgrade**, never upgrade | Older than warn window ⇒ effective `OFFLINE_OR_UNREACHABLE` | "Protected, last confirmed at …" |
| `DEGRADED` | Enforcement partially active | Device claim, or a backend downgrade of a contradictory `PROTECTED` claim, or policy drift past tolerance | Device or backend | same | "Partly protected — reason shown as the device reported it" |
| `UNVERIFIED` | App should be enforcing but components are unconfirmed | Device claim after boot; also the backend result when a `PROTECTED` claim references an unknown policy version | Device or backend | same | "Not yet confirmed" — never "on" |
| `DISABLED` | Protection turned off by the user or OS | Device claim only | Device | **Preserved** by the sweep (Q-38) | "Protection is off" — no accusation, no contact alert in M6 |
| `OFFLINE_OR_UNREACHABLE` | No recent heartbeat; cause unknown | Backend observation only | Backend (read path and sweep) | n/a | "No recent report" — **never** "removed", "tampered", or "bypassed" |

### 6.4 Evaluation precedence and rules

Applied in order; the first match wins:

1. **Revoked** → 404 `device_revoked`. Not a state, no evaluation.
2. **Account not active** → 403 `account_disabled`. Not a state, no device write.
3. **No accepted heartbeat within `heartbeat_warn_after_seconds`** (judged from
   `last_heartbeat_at`, or `created_at` if none) → `OFFLINE_OR_UNREACHABLE`.
4. **Claim mapping** → the device's declared state, lowercased and validated.
5. **Contradiction** → `PROTECTED` with `vpn_state != connected` becomes `DEGRADED`.
6. **Unknown applied version** → `PROTECTED` with a non-zero `policy_version` that does not exist
   for that device becomes `UNVERIFIED` (Q-40). A claim of `0` is accepted as "no server policy
   applied" and does not by itself downgrade.
7. **Policy drift** → applied version behind the latest, and the latest is older than
   `policy_staleness_tolerance_seconds` (86400, Q-37) → `DEGRADED`.

`OFFLINE_OR_UNREACHABLE` is the only state whose evidence is *absence*, and absence is never
tampering (R5). No rule ever promotes a state: an upgrade requires a new signed heartbeat.

### 6.5 One evaluator, used everywhere, and never writing on read

`evaluate_effective_state(device, *, latest_policy_version, latest_policy_at, now, settings)` in
`app/services/heartbeat_service.py` returns one of the five tokens plus a reason. It is called by:

- the heartbeat path, to decide what to store (after applying R3/R4);
- the status route, to answer truthfully between sweeps — **read-only**, no UPDATE, no
  `FOR UPDATE`, no `last_sequence` change;
- the sweep, to persist what the read path would compute.

Duplicating this logic in SQL *and* Python would guarantee drift; the sweep therefore computes
candidates in SQL but the transition table above is the single specification, and both paths are
tested against the same cases.

**Prohibited phrasings in any response, log, or document produced from this state:**
"content filtered", "all traffic blocked", "verified clean", "tamper detected" (for silence),
"protection removed" (for staleness), "device bypassed". Permitted: "reports protected",
"last confirmed", "no recent report", "not yet confirmed", "protection is off".

---

## 7. Policy application acknowledgement and version semantics

`devices.policy_version` is currently always `0`; M5 deliberately left it untouched (Q-27). M6
defines it precisely:

> `devices.policy_version` = the **highest policy version this device has reported as applied**.

Rules:

1. The heartbeat's `policy_version` is an acknowledgement, not a request. It never publishes,
   mutates, or selects a policy row.
2. The reported version must exist for that device in `protection_policies`. Unknown non-zero
   versions are not stored (they would corrupt staleness logic and could fake compliance) — they
   log `heartbeat.policy_version_unknown`, leave `devices.policy_version` unchanged, and
   downgrade a `PROTECTED` claim to `UNVERIFIED` (R4).
3. The stored value never decreases: `CASE WHEN :ack > policy_version THEN :ack ELSE policy_version END`.
   A legitimate rollback is published as a *higher* version (M5 Q-31), so a decreasing
   acknowledgement can only be stale or forged. The `CASE` runs inside the gate UPDATE, so two
   concurrent heartbeats cannot lower it.
4. `0` means "no server policy acknowledged yet" and is the default for new devices. It is not
   rewritten to `0`.
5. Acknowledgement never requires a lock on `protection_policies`; the existence check is a
   read of an append-only table, and a concurrent publish can only add a version.
6. Drift is observable, not enforced: status reports `policy_version` and
   `policy_version_latest`, and R7 turns drift into `DEGRADED` after the tolerance.

M9/M10 consequents: this column is the only durable evidence that a device actually received a
policy. Its accuracy depends on the device telling the truth, which is why it is described as a
claim.

---

## 8. Worker scheduling and stale-device detection

### 8.1 Location and wiring

Per the milestone file list, everything worker-related lands in **`app/workers/jobs.py`** (one
module, no `workers/settings.py` split, so the file list stays honest):

- `sweep_stale_devices(ctx)` — the ARQ job;
- `WorkerSettings` — `functions`, `cron_jobs`, `redis_settings=RedisSettings.from_dsn(...)`,
  `max_tries=1`, `job_timeout`, `on_startup` running one immediate sweep.

It builds its own engine/session factory from `app.database.create_engine` /
`create_session_factory` and calls the service layer; it imports no FastAPI code. The API process
never runs the sweep, so a slow query cannot affect request latency.

### 8.2 Scheduling and durability

- ARQ cron every 60 seconds. Cadence is scheduling, not correctness: state is in Postgres, so a
  missed run costs promptness only.
- `on_startup` performs one sweep, so a restart during an outage does not leave a stale
  `PROTECTED` for a whole minute.
- Redis is a wake-up channel, not the queue of record. A Redis flush loses no state.
- `max_tries=1` is deliberate: the job is idempotent, and the next cron tick is the retry.
- Overlapping execution is prevented with `pg_try_advisory_xact_lock(<constant>)`; if the lock is
  held, the run exits without error. Even without the lock the statements are idempotent, so the
  lock is an optimisation and a guard against duplicate work, not a correctness dependency.
- `staleness_sweep_enabled=false` skips both statements; the read path still evaluates freshness,
  so disabling the worker degrades promptness of the *stored* value only.

### 8.3 Staleness statement

Bounded, set-based, idempotent:

```sql
WITH stale AS (
  SELECT id
  FROM devices
  WHERE revoked_at IS NULL
    AND protection_state IN ('PROTECTED', 'DEGRADED', 'UNVERIFIED')
    AND COALESCE(last_heartbeat_at, created_at)
        < now() - make_interval(secs => :warn_after)
  ORDER BY COALESCE(last_heartbeat_at, created_at)
  LIMIT :batch
  FOR UPDATE SKIP LOCKED
)
UPDATE devices AS d
SET protection_state = 'OFFLINE_OR_UNREACHABLE',
    updated_at = now()
FROM stale
WHERE d.id = stale.id
RETURNING d.id;
```

- Threshold: `heartbeat_warn_after_seconds` (600 s) — the point at which the product considers
  reporting stale. `heartbeat_alert_after_seconds` (900 s) is reserved for **M9**, which owns
  contact notification; using it here would pre-empt a notification decision.
- Devices that never reported are judged from `created_at`, so an app that never starts does not
  sit at `UNVERIFIED` forever.
- Revoked devices are excluded; `DISABLED` is excluded by the `IN` list, which is how Q-38 is
  enforced — the sweep has no code path that can write `DISABLED`, so it cannot overwrite it.
- The sweep is account-status-agnostic (§6.1) and takes no lock on `users`.
- Loop until the statement returns fewer than `batch` rows, then stop — bounded work per run.
- A batch commits before the next one starts, so a crash leaves whole batches applied.

### 8.4 Policy-drift statement

```sql
WITH latest AS (
  SELECT DISTINCT ON (device_id) device_id, version, created_at
  FROM protection_policies
  ORDER BY device_id, version DESC
)
UPDATE devices AS d
SET protection_state = 'DEGRADED',
    updated_at = now()
FROM latest
WHERE d.id = latest.device_id
  AND d.revoked_at IS NULL
  AND d.protection_state IN ('PROTECTED', 'UNVERIFIED')
  AND d.policy_version < latest.version
  AND latest.created_at < now() - make_interval(secs => :tolerance)
RETURNING d.id;
```

- `DEGRADED`, never `OFFLINE_OR_UNREACHABLE`: the device is reporting, just not on the newest
  policy.
- A device that acknowledges the latest version is restored by its own heartbeat (the claim
  path), not by the sweep.
- The 24-hour tolerance (Q-37) exists because a freshly published policy is not a failure;
  publishing must not instantly mark every device degraded.
- The statement is idempotent and bounded by the same batch size.

### 8.5 Failure behaviour

| Failure | Effect | Recovery |
|---|---|---|
| Worker process down | No state flips; the **read path still computes** staleness (§6.5) | Restart; startup sweep |
| Redis down | Cron does not fire; state and reads unaffected | Redis returns |
| Postgres down | Job errors and exits; nothing partial is written (single statement per batch) | Next tick |
| Sweep runs twice concurrently | Advisory lock skips the second; statements idempotent | — |
| Clock change | All staleness comparisons use DB `now()`, never the worker's clock | — |
| Backend outage | No heartbeats processed; devices read as offline after the window; devices keep enforcing locally | First successful heartbeat restores the claimed state |

**Index decision (Q-41 APPROVED):** the bounded batch sweep ships **without** a new index. A
`sweep`-supporting index migration requires query-plan evidence first — `EXPLAIN (ANALYZE,
BUFFERS)` on a representative dataset showing the current scan is the bottleneck — and is not
part of M6. The plan records the expected cost: without an index the `WHERE` on
`last_heartbeat_at` reads the `devices` table per batch, which is acceptable at Phase 1 scale and
must be measured before it is "fixed".

---

## 9. Notification outbox integration and delivery boundaries

M6 **does not touch the outbox**, and this section exists to make that boundary explicit and to
record what M9 will need.

- **Why it cannot happen accidentally:** `notification_outbox.event_id` is `NOT NULL` with an FK
  to `protection_events`, and M6 writes no events. Enqueuing a notification would require
  inventing an event row — i.e. doing M7 first.
- **What M6 provides M9:** a truthful `devices.protection_state`, `last_heartbeat_at`,
  `devices.policy_version`, and a durable per-device heartbeat identity, plus stable log events
  (`heartbeat.replay_rejected`, `heartbeat.state_downgraded`, `heartbeat.policy_version_unknown`).
- **What M6 does *not* provide, and M9 will need:** a durable record of state *transitions*.
  Because state is overwritten in place, "changed to offline" and "recovered" are not recoverable
  after the fact. Q-39 approved deferring this to M9 design.
- **The dedup design already agreed** (`phase-1-plan.md` §3F, ADR-0002): `dedup_key` =
  SHA-256 of `(device_id, event_type, window_bucket)`, unique index, `status`/`attempt_count`/
  `next_attempt_at` as the retry machinery, `dead` as dead-letter. M6 implements none of it.
- **Delivery boundaries for M9 (recorded now so M6 does not pre-empt them):** no provider is
  selected (Q-3); no real message may be sent from tests; payloads carry no domains or history;
  a missing heartbeat must never produce "protection removed" or a tamper accusation; and one
  window must produce at most one alert.

Q-39's consequence is explicit: M9 either derives alerts from current state plus window buckets
(workable for repeating "still offline", weak for "recovered") or adds a transition record in
M9's own migration. M6 adds neither, and no M6 table is designed to be reused for it.

---

## 10. Database changes and migration/rollback plan

### 10.1 Required: heartbeat identity digest (approval item M6-DB-1)

One nullable column and one check constraint on `devices`:

```sql
ALTER TABLE devices ADD COLUMN last_heartbeat_digest BYTEA;

ALTER TABLE devices
  ADD CONSTRAINT ck_devices_last_heartbeat_digest_len
  CHECK (last_heartbeat_digest IS NULL OR octet_length(last_heartbeat_digest) = 32);
```

| Aspect | Decision |
|---|---|
| **Why necessary** | `last_sequence` cannot distinguish an identical retry from a conflicting reuse of the same sequence (§5.2). Without this, either retries are refused (breaking idempotency) or conflicting payloads are silently accepted as duplicates |
| **Nullability** | `NULL` = "no accepted heartbeat recorded since M6". No default, so the `ADD COLUMN` is metadata-only on PostgreSQL 11+ |
| **Backfill** | None. No row can hold a non-zero `last_sequence` today (nothing has ever written it), so there is no legacy identity to reconstruct |
| **Constraint** | 32 bytes exactly, or `NULL`. Enforced by the database, not only by the ORM |
| **Locking** | `ADD COLUMN` without a default takes a brief `ACCESS EXCLUSIVE` lock; the constraint `VALIDATE` scans 32 bytes per row. On a large table, the documented alternative is `ADD CONSTRAINT ... NOT VALID` followed by `VALIDATE CONSTRAINT` in a second transaction |
| **Transaction boundary** | One revision: column, then constraint. Downgrade drops the constraint, then the column. Nothing else in the migration |
| **Write path** | Set only inside the gate UPDATE (§5.2), in the same statement as `last_sequence`, `last_heartbeat_at`, state, and ack — so identity, ordering, and state can never disagree |
| **Retention** | One 32-byte value per device, overwritten on each accepted heartbeat. No history, no growth, no dependence on the unresolved retention policy (Q-6) |
| **Exposure** | Never returned by any endpoint, never logged, never used for authentication |
| **Rollback** | Lossless for data (`DROP COLUMN`); duplicate detection degrades to sequence-only, so the M6 service code must be rolled back with the migration. A rolled-back schema with M6 code running would fail every heartbeat with a column error — stated so the coupling is not discovered in production |
| **Verification** | `alembic upgrade head`, `alembic check` (no drift), `alembic downgrade -1`, upgrade again; the ORM model gains the column and `tests` assert the constraint rejects a 31-byte value |

The ORM model change (`app/models/devices.py`) is part of the same task, not a separate decision.

**This migration is an approval item.** Q-33–Q-48 did not include a new column; correction A
requires one to satisfy "reusing a sequence with different payload bytes is rejected". If it is
refused, M6 cannot be implemented as specified: the fallback is sequence-only duplicate handling,
which either loses idempotency (409 on every retry) or loses conflict detection (200 on
same-sequence different bytes), and both violate the review finding.

### 10.2 Deliberately not migrated

- **No sweep index.** Q-41 approved the bounded batch design and requires query-plan evidence
  before an index migration. `EXPLAIN (ANALYZE, BUFFERS)` on a representative table is the gate;
  the plan does not pre-approve the index.
- **No heartbeat history table.** `last_heartbeat_at` plus one digest is the whole record by
  design, so the product accumulates no movement or presence history.
- **No transition table** (Q-39: M9).
- **No `devices.last_seen_at`** (documentation mismatch C13, not a schema need).
- **No `enrollment_state` or `status` column**; revocation stays derived from `revoked_at`.
- **No account-status column on `devices`** — that would conflate the two concepts of §6.1.
- **No change to `protection_policies`** — append-only, and M6 only reads versions.

### 10.3 Existing columns used unchanged

`devices.last_sequence` (BIGINT, default 0); `devices.last_heartbeat_at` (TIMESTAMPTZ, nullable);
`devices.protection_state` (CHECK, five states — already includes `OFFLINE_OR_UNREACHABLE`, so no
constraint change); `devices.policy_version` (INTEGER, default 0); `devices.revoked_at`,
`devices.updated_at`; `device_keys.key_id`, `device_id`, `algorithm`, `public_key`, `revoked_at`,
`not_before`, `not_after`; `protection_policies (device_id, version)` with
`uq_protection_policies_device_version` and `ix_protection_policies_device_version`.

---

## 11. Security, privacy, abuse, and logging requirements

### 11.1 Controls

| Area | Requirement | Mechanism |
|---|---|---|
| Authenticity | Only a device holding the registered private key can report | ECDSA P-256 DER over the versioned byte string (§4) |
| Isolation | A device can only report for itself, and only its owner can trigger the path | Bearer token → `user_id`; ownership in SQL; `key_id` scoped to `device_id` |
| Replay | Old reports cannot move state backwards | Strict `<` sequence gate in one UPDATE; older → 409 |
| Identity | Same sequence with different bytes cannot be absorbed as a duplicate | SHA-256 of the canonical bytes stored per device (§5.2) |
| Quota fairness | No caller can spend another account's device quota | Per-device limiter applied **after** auth, account status, ownership, and revocation (§3.5) |
| Revocation | A revoked device cannot report or be reported on | `revoked_at IS NULL` in the gate; 404 `device_revoked`; keys burned by M4 |
| Disabled accounts | Cannot drive state or read it | 403 before rate limiting and before any write |
| Abuse | A single device cannot flood the endpoint | 20/min per device, fail-open with a warning (ADR-0012) |
| DoS | Cost is bounded before cryptography | Schema validation, base64 length bound (≤ 128 bytes), indexed lookups, rate limit before verification |
| Enum honesty | No unknown or server-only states | Closed enums; `offline_or_unreachable` rejected on the wire |
| Error opacity | No key/device existence oracle | One `invalid_signature` for unknown, revoked, and wrong keys; 404 for foreign devices |
| Infrastructure honesty | DB failure is not disguised as auth failure | §3.6; 503 `service_unavailable` |
| Transport | HTTPS only, no query-string credentials | Inherited (M13 terminates TLS) |

### 11.2 Privacy

- A heartbeat stores: a coarse state token, a monotonic counter, a server timestamp, an applied
  policy version, and a one-way digest of the signed payload. Nothing about what was visited,
  blocked, or typed.
- No IP address, SSID, network name, domain, URL, or page title is stored or logged.
- `network_state` and `vpn_state` are operational booleans, not browsing data; `network_state`
  is signed (Q-34) because it is an input to the claims the product repeats.
- The digest is not a report: it is a 32-byte hash that cannot be reversed into state, timestamp,
  or key material, and it is never exposed.
- No heartbeat history exists to subpoena or leak; only the latest timestamp and the latest
  digest per device.
- A missing heartbeat is not evidence of intent (§6), which is a privacy protection as much as a
  correctness rule: it prevents the product from accusing a user on the basis of a dead battery.

### 11.3 Logging

**Never logged:** the signature (already an exact redaction name, but the rule is stronger), the
canonical byte string, the payload digest, the request body, public or private keys (the private
key is never received), policy documents, domains, URLs, tokens, and raw state claims that could
be replayed.

**Logged (one line per outcome):** `heartbeat.accepted` (`device_id`, `sequence`,
`protection_state`, `policy_version`, `duplicate`), `heartbeat.rejected` (`device_id`,
`sequence`, `reason`), `heartbeat.replay_rejected` (`reason` ∈ `timestamp`, `sequence`,
`conflict`, `signature`, `key`), `heartbeat.state_downgraded` (`reason` ∈ `vpn_state`,
`unknown_policy_version`), `heartbeat.policy_version_unknown`, `heartbeat.swept` (`count`,
`kind`), `rate_limit_unavailable`.

Log identifiers are already-public UUIDs; no hashed quota key and no digest appear. Tests assert
that the signature string, the canonical byte string, the digest, and a policy document do not
appear in captured logs, mirroring M5's log test.

### 11.4 Residual risks (stated, not hidden)

1. Rejections are logged, not durably counted, until M10 (§5.3).
2. A compromised device keystore can report anything; that is out of scope for a
   personal-security product (threat model T1).
3. Rate limiting fails open during a Redis outage (ADR-0012); an attacker could then spend CPU on
   signature verification bounded only by request capacity. The ordering fix does not change
   this; a coarse IP control would (Q-50), but it is not in M6.
4. A stolen access token alone is insufficient: a report needs the device key too. A stolen token
   *plus* a stolen key can forge a report, which is the point of dual authentication.
5. Clock skew tolerance of ±120 s is configurable and therefore an operator-controlled trade-off.
6. The digest binds identity to the accepted bytes, not to a device's honesty: a device that
   holds its key may report any state it likes (§3.7).

---

## 12. Failure handling and concurrency

| Scenario | Behaviour | Test |
|---|---|---|
| Two identical heartbeats (same sequence, same bytes) race | One UPDATE matches; the other reads `last_sequence == seq` and a matching digest → **200 duplicate**, no second write | `test_concurrent_duplicate_sequence_writes_once` |
| Two heartbeats, same sequence, **different** bytes race | One wins; the other reads a different digest → **409 `sequence_conflict`** | `test_same_sequence_different_payload_is_refused` |
| Heartbeats with sequences 5 and 6 arrive out of order | 6 may commit first; 5 then gets 409 `sequence_replayed`. `last_sequence` ends at 6, no lost update, no 5xx | `test_concurrent_increasing_sequences_are_monotonic` |
| Heartbeat and revocation race | Revocation's row UPDATE and the gate conflict; after revoke commits the gate predicate fails → 404, no state write | `test_heartbeat_and_revoke_are_consistent` |
| Heartbeat and policy publication race | Ack is validated by existence, so a concurrent publish cannot invalidate a truthful ack; no lock is taken on policies (append-only) | `test_heartbeat_during_publish_acknowledges_truthfully` |
| Key revoked between lookup and verify | Verification uses the row read in the same transaction; a key revoked afterwards leaves one already-verified write, which is acceptable and logged | documented |
| Account disabled mid-flight | Next request is 403; an in-flight transaction completes under its own snapshot | `test_disabled_account_cannot_report` |
| Device deleted (account deletion) | Row gone → 404; no FK write attempted | covered by 404 tests |
| Redis unavailable | Heartbeat still processed; `rate_limit_unavailable` warning | `test_heartbeat_fails_open_when_limiter_unavailable` |
| Database unavailable mid-request | 503 `service_unavailable`, never 401/403/404/409 | `test_database_failure_is_not_reported_as_auth_failure` |
| Backend restart | `last_sequence` and digest persist; a replay after restart is still refused | `test_replay_after_restart_is_refused` |
| Worker overlaps itself | Advisory lock skips; statements idempotent | `test_sweep_is_idempotent` |
| Status read during a heartbeat | Read-only snapshot; may lag by one transaction, never mutates | `test_status_read_does_not_write` |

Transaction boundaries:

- **Heartbeat:** one transaction — classification read, gate UPDATE, classification read on zero
  rows, commit. No policy or key write.
- **Status:** one read-only transaction, no locks, no writes.
- **Sweep:** one transaction per batch statement; commit before the next batch, so a failure
  leaves whole batches applied rather than a half-updated set.
- **No cross-module transaction** with policy publication or revocation beyond row-level
  serialisation on `devices`.

---

## 13. Test strategy

### 13.1 Unit

| Test | Asserts |
|---|---|
| `test_canonical_bytes_are_fixed` | Exact expected bytes for a fixed vector, including `network_state`; no trailing newline; fixed order |
| `test_canonical_bytes_reject_missing_field` | A missing line is an error, not a default |
| `test_timestamp_canonical_form` | `Z` and seconds accepted; offset, fractional seconds, lowercase `z` rejected |
| `test_wire_enum_mapping` | Lowercase wire values map to internal states; `offline_or_unreachable` rejected |
| `test_signature_length_bounds` | Oversized/whitespace/URL-safe base64 rejected before crypto |
| `test_digest_is_stable_for_identical_bytes` | Same payload → same 32-byte digest; a single byte change → different digest |

### 13.2 Integration (`tests/integration/test_heartbeat.py`)

`test_valid_heartbeat_updates_state_and_sequence`, `test_heartbeat_returns_evaluated_state`,
`test_duplicate_sequence_is_idempotent_200`, `test_same_sequence_different_payload_is_refused`,
`test_older_sequence_is_refused`, `test_foreign_device_is_404`, `test_unknown_device_is_404`,
`test_revoked_device_is_404`, `test_disabled_account_is_403`,
`test_unknown_key_id_is_invalid_signature`, `test_revoked_key_is_invalid_signature`,
`test_key_from_another_device_is_invalid_signature`,
`test_unknown_policy_version_downgrades_protected`,
`test_protected_without_vpn_is_downgraded`, `test_offline_state_cannot_be_reported`,
`test_heartbeat_rate_limited`, `test_foreign_device_does_not_consume_rate_limit`,
`test_revoked_device_does_not_consume_rate_limit`,
`test_heartbeat_fails_open_when_limiter_unavailable` (skips loudly without Redis),
`test_database_failure_is_not_reported_as_auth_failure`,
`test_status_route_reports_effective_state`, `test_status_read_does_not_write`,
`test_status_route_is_ownership_scoped`.

### 13.3 Security (`tests/security/test_replay.py`)

| Test | Asserts |
|---|---|
| `test_replayed_sequence_is_refused` | 409, state and counter unchanged |
| `test_same_sequence_same_payload_is_duplicate` | 200 `duplicate: true`, no write, digest unchanged |
| `test_same_sequence_different_payload_is_refused` | 409 `sequence_conflict`, digest unchanged |
| `test_signature_over_different_bytes_is_refused` | Flip `protection_state`, `network_state`, `vpn_state`, `policy_version`, `timestamp`, `sequence` — each rejected |
| `test_signature_from_another_device_key_is_refused` | Cross-device key reuse fails |
| `test_signature_is_not_logged` | Captured logs contain neither the signature nor the canonical bytes |
| `test_payload_digest_is_not_logged_or_returned` | Digest absent from logs and from every response body |
| `test_payload_is_not_logged` | No policy/document/domain content in logs |
| `test_replay_after_restart_is_refused` | Fresh process, same DB, still 409 |
| `test_stale_and_future_timestamps_refused` | Both sides of the window |
| `test_retry_outside_skew_window_is_still_duplicate` | Identical accepted payload after 120 s → 200 duplicate, not 409 timestamp |
| `test_uppercase_state_is_rejected` | X7 wire form enforced |

Also `tests/security/test_disabled_account_sessions.py` (Q-48): logs in, disables the account,
then asserts the **currently implemented** refresh/list/revoke behaviour without changing it.

### 13.4 Contract

`tests/contract/test_heartbeat_contract.py`: request/response key sets exactly as §3.1–3.2;
status response keys exactly as §3.3; error envelope shape and stable codes including
`sequence_conflict`; no key material, signature, or digest in any response; 422 lists field names
only; `Retry-After` on 429.

### 13.5 Concurrency and worker

- `tests/integration/test_heartbeat.py`: the concurrency tests in §12 using `asyncio.gather` and a
  real database, following the M5 pattern.
- `tests/integration/test_staleness.py`: sweep flips only stale active devices, is idempotent,
  skips revoked and `DISABLED`, judges never-reported devices from `created_at`, never writes
  `protection_events`/`notification_outbox`, is bounded by the batch size, and leaves a disabled
  account's device row truthful.
- `tests/test_health.py` updated: allow `/protection/heartbeat` and `/protection/status`, keep
  forbidding `/protection/events` and `/protection/sync`, assert the heartbeat route is `post`
  only. The previous file explicitly asserted those paths were absent, so it changes in M6.
- `tests/test_policy_integrity.py` (Q-47): a corrupted stored document produced a 500 on 200 and,
  before the fix, a 304; after the fix both statuses validate first.

### 13.6 Deliberately not tested here

Anything requiring a real Keystore/Keychain, hardware attestation, or a physical device. Tests
generate software P-256 keys in Python and sign with `cryptography`; that verifies the *backend
contract*, not that Android or iOS produces these bytes. ADR-0004 stays **REQUIRES VALIDATION**.

---

## 14. Ordered implementation tasks and acceptance criteria

| # | Task | Files | Acceptance | Verify |
|---|---|---|---|---|
| **T1** | Signature module: canonical bytes (incl. `network_state`), base64 bounds, digest, DER verification, fixed vectors | `app/security/device_signature.py`, `tests/unit/test_device_signature.py` | Vector test passes; tampered field fails; oversized/URL-safe signature refused; digest stable | `uv run pytest tests/unit/test_device_signature.py -q` |
| **T2** | Wire schemas: strict request/response, closed enums, strict timestamp parsing | `app/schemas/heartbeat.py` (new) | Unknown field / unknown enum / `offline_or_unreachable` / offset timestamp ⇒ 422 with field names only | `uv run pytest tests/contract/test_heartbeat_contract.py -q` |
| **T3** | Repository: key lookup scoped by device; digest-bearing sequence gate; four-case classification; ack existence query | `app/repositories/devices.py`, `app/repositories/policies.py` (`version_exists`) | Gate is one statement; duplicate/conflict/replay classified without writing | integration tests |
| **T4** | Service: pipeline in the §3.4 order, rate limit after ownership/revocation, state evaluator, ack rules, logging | `app/services/heartbeat_service.py`, `app/models/constants.py` if a token map is added | All §5–§6 rules enforced; §12 races behave as specified | `uv run pytest tests/integration/test_heartbeat.py -q` |
| **T5** | Route: `POST /protection/heartbeat` | `app/api/v1/protection.py`, `app/dependencies.py`, `app/main.py` docstring | 200/401/403/404/409/422/429 per §3.4 | contract tests |
| **T6** | Config: the five approved settings | `app/config.py`, `.env.example` (approved variables only), `tests/test_config.py` | Defaults validate; bounds enforced; warn < alert preserved | `uv run pytest tests/test_config.py -q` |
| **T7** | Worker: staleness + drift sweeps, ARQ `WorkerSettings`, advisory lock, startup sweep | `app/workers/__init__.py`, `app/workers/jobs.py` | Idempotent, bounded, skips revoked/`DISABLED`, no events/outbox, no account-status write | `uv run pytest tests/integration/test_staleness.py -q` |
| **T8** | Status route `GET /protection/status` (Q-33) | `app/api/v1/protection.py`, `app/schemas/heartbeat.py` | M5 check ordering; effective state on read; no writes | `uv run pytest tests/integration/test_heartbeat.py -k status -q` |
| **T9** | Security tests: replay, duplicate identity, tampering, logs, cross-device | `tests/security/test_replay.py` | Every row in §13.3 passes | `uv run pytest tests/security/test_replay.py -q` |
| **T10** | **Migration M6-DB-1**: digest column + length check; ORM model; route-scope guard | `migrations/versions/*_m6_heartbeat_identity.py`, `app/models/devices.py`, `tests/test_health.py` | Upgrade/downgrade clean; `alembic check` clean; constraint rejects 31 bytes; guard allows only M6 routes | `uv run alembic upgrade head && uv run alembic check` |
| **T11** | **Q-47**: validate the stored policy document before 200 **and** 304 | `app/services/policy_service.py`, `tests/test_policy_integrity.py` | Corrupted row never yields 200 or 304; error is a 500 envelope | `uv run pytest tests/test_policy_integrity.py -q` |
| **T12** | **Q-48**: pin current disabled-account session behaviour | `tests/security/test_disabled_account_sessions.py` | Test asserts observed behaviour; **no auth-code change** | `uv run pytest tests/security/test_disabled_account_sessions.py -q` |
| **T13** | Docs: heartbeat/status contracts, security notes, ADR-0016 and Q closures | `docs/api-contracts.md` §3.3/§4.1, `docs/security.md` §3.3, `docs/decisions.md` | Docs state SPEC vs PROPOSED and the remaining open Qs | review |

**Milestone acceptance (mapped to `phase-1-plan.md` §5 M6):**

| Criterion | Where satisfied |
|---|---|
| Valid heartbeat updates state and `last_sequence` | T3/T4 + `test_valid_heartbeat_updates_state_and_sequence` |
| Replayed sequence refused | T3 + `test_older_sequence_is_refused`, `test_replayed_sequence_is_refused` |
| Same sequence, same payload is idempotent | T3 + `test_same_sequence_same_payload_is_duplicate` |
| Same sequence, different payload refused | T3 + `test_same_sequence_different_payload_is_refused` |
| Signature over different bytes refused | T1/T4 + §13.3 tamper matrix |
| Future/past timestamps outside skew refused | T4 + `test_stale_and_future_timestamps_refused` |
| Staleness sweep flips state without a tampered event | T7 + `test_sweep_writes_no_events` |
| `DISABLED` never overwritten by the sweep | T7 + `test_sweep_skips_disabled` |
| Rate limit cannot be spent by a non-owner | T4 + `test_foreign_device_does_not_consume_rate_limit` |
| Stored policy validated before 200/304 | T11 + `tests/test_policy_integrity.py` |

**Final verification once implemented (not run for this plan):**

```text
uv run pytest tests/integration/test_heartbeat.py tests/security/test_replay.py -q
uv run pytest
uv run ruff check .
uv run mypy
uv run alembic upgrade head
uv run alembic check
uv run alembic current
```

---

## 15. Decisions, carry-forward findings, and remaining approvals

### 15.1 Approved decisions incorporated (Q-33–Q-48)

| ID | Decision | Where it lands |
|---|---|---|
| **Q-33** | `GET /protection/status` is in M6, ownership-checked | §3.3, T8 |
| **Q-34** | `network_state` is in the signed payload | §4.1, T1 |
| **Q-35** | Canonical UTC RFC 3339, seconds precision, trailing `Z` | §5.1, T2 |
| **Q-36** | Closed enums for VPN/network; unknown values rejected | §3.1, T2 |
| **Q-37** | 24-hour provisional policy-staleness tolerance, configurable | §2.3, §6.4, §8.4 |
| **Q-38** | The sweep never overwrites `DISABLED` | §8.3 |
| **Q-39** | Durable transition history deferred to M9 | §9 |
| **Q-40** | Unknown reported policy version → `UNVERIFIED` | §6.4, §7 |
| **Q-41** | Bounded batch sweep; index migration only after query-plan evidence | §8.5, §10.2 |
| **Q-42** | 20 requests/minute per device, applied after ownership and revocation | §2.3, §3.5 |
| **Q-43** | `duplicate: true` only for identical canonical payload identity | §5.2 |
| **Q-44** | Bearer authentication **and** signature verification both required | §3.4 |
| **Q-45** | Enrollment proof-of-possession deferred to a separately tracked task | §4.3 |
| **Q-46** | `adult_content` values remain unresolved; no M5 change, no invented values | §15.2a |
| **Q-47** | Validate the stored policy document before returning 200 **or** 304 | §15.2b, T11 |
| **Q-48** | Add tests for current refresh behaviour; no M3 contract change | §15.2c, T12 |

### 15.2 Carry-forward findings — status after the approvals

**(a) M5 policy category values (Q-46) — STILL UNRESOLVED, no change.**

Three read-only extraction attempts were made against the PDF: (1) zlib-decompressed content
streams with literal-string extraction; (2) the same with UTF-16BE decoding, which recovers
ordinary prose; (3) a search for `adult_content`, `adult_ads`, `fail_mode`, `custom_allowlist`,
`policy_version`, `heartbeat` — **zero occurrences**, because the §6.4 table text is glyph/CID
encoded, not literal text. No PDF tooling (`pdftotext`, `mutool`, `qpdf`, Ghostscript) is
installed, and installing one is not authorized.

- **There is no evidence that `"block"` is the only permitted value**, and none that `"allow"` is
  valid. No value is invented.
- Current code rejects `"allow"` as `invalid_document` (fail-closed). That is the safe direction
  but may reject a valid document.
- M6 changes nothing in M5. Resolution requires a human read of §6.4 or an updated extract; the
  fix would then be a one-module `Literal` change plus contract tests, no migration.

**(b) M5 ETag and stored-policy integrity (Q-47) — APPROVED, scheduled as T11.**

- *Current behaviour:* `get_for_device` validates the stored document only when it is about to
  return a body (`_validated_stored`); a conditional request returns 304 **before** that
  validation. Immutability is enforced by code (no update/delete path) and by
  `uq_protection_policies_device_version`, but not by the database.
- *Approved change:* validate the stored document **before** the conditional decision, so 200 and
  304 both fail if the row is corrupt. Same query, one extra parse, no new dependency.
- *Not included:* a `BEFORE UPDATE OR DELETE` trigger. That is optional hardening and would add a
  migration; Q-47 approved the validation change only. Recorded as a possible later item.
- *Test:* `tests/test_policy_integrity.py` corrupts a stored row and asserts neither 200 nor 304
  is returned.

**(c) SEC-M4-07 — disabled-account session behaviour (Q-48) — TESTS ONLY.**

Code evidence (`app/services/auth_service.py`): `AuthService.refresh` rate-limits, consumes the
token, and issues a new pair, and **never reads `users.account_status`**. `get_current_user`
decodes the JWT only; device list/detail/revoke filter by `user_id` and do not check status.
Enrollment and policy reads **do** check it. Inference: a disabled account holding a live refresh
token can keep minting access tokens until that token is revoked or expires — **inferred, not
executed**, so UNVERIFIED until T12 runs.

Q-48 approved the safe half only: add `tests/security/test_disabled_account_sessions.py`, which
logs in, disables the account, calls refresh/list/revoke, and **asserts the observed behaviour**.
No M3 route changes, no contract change, no product decision smuggled into a heartbeat milestone.
If the test confirms "refresh succeeds", the finding is published in `security.md` as a known gap
and the product question is decided separately.

**(d) M4 findings.**

| Finding | M6 exposure | Disposition |
|---|---|---|
| **SEC-M4-04** — revocation takes no owner-row lock | Heartbeat's gate includes `revoked_at IS NULL`, so a report cannot be written after revocation commits; no owner lock is needed because the counter lives on the device row | **Accepted, unchanged.** M6 does not claim to fix it |
| **SEC-M4-05** — a known public key can be pre-registered, denying its owner | Heartbeats prove possession, so a pre-registered key cannot fake protection; the *denial* remains | **Half-closed by attribution; accepted.** Enrollment PoP deferred (Q-45) |
| **SEC-M4-07** — `account_status` enforced unevenly | Heartbeat and status enforce 403; refresh/list/revoke still do not | **Tests only** (T12); no behaviour change (Q-48) |
| **SEC-M4-08** — private-key classification reason imprecise for DER input | No new surface in M6 | **Accepted, unchanged** |
| Field-name-only log redaction | Heartbeat adds a payload that must never be logged; the rule "never log the body" is the real control | **Limitation stands.** M6 adds log tests, including the digest |
| Device revocation must not change account sessions | M6 adds no session behaviour | **Preserved** |

### 15.3 Remaining open questions (all explicitly deferred, none guessed)

| ID | Question | Recommendation | Effect if wrong |
|---|---|---|---|
| **Q-49** | Should `network_state = offline` ever change the evaluated state? | **No change in M6.** A heartbeat can be queued offline and delivered later; treating it as failure would accuse a user for a network condition | If the product wants "offline while protected" surfaced, it needs a disclosed qualifier, not a downgrade |
| **Q-50** | Add a coarse pre-authentication IP limiter for heartbeat? | Defer; it is a DoS control, not a fairness control, and cannot replace the per-device limit (§3.5) | A distributed flood is bounded only by request capacity while Redis is up |
| **Q-51** | Map database unavailability to 503 instead of 500? | Defer to a cross-cutting error-contract change; M6 only guarantees DB failures are never reported as 401/403/404/409 | Clients may retry a 500, which is safe; no incorrect auth signal is emitted |
| **Q-52** | Sequence exhaustion (2^63-1) | Documented; device must re-enroll. No wrapping, no reset endpoint | A device that exhausts the counter stops being able to report |

### 15.4 Conflicts and gaps discovered while reconciling

| # | Issue | Evidence | Impact on M6 |
|---|---|---|---|
| C17 | `.env.example` defines `HEARTBEAT_RATE_LIMIT_PER_MINUTE`, `DEVICE_KEY_MAX_AGE_DAYS`, and `DEVICE_SIGNATURE_ALGORITHM=ES256`, none of which `Settings` consumes (the last would fail startup if copied) | `.env.example` vs `app/config.py` | M6 adds only approved variables; the template is not rewritten |
| C18 | `api-contracts.md` §4.1's heartbeat sample omits `key_id`, while phase-1 §3B requires it | The two approved documents disagree | M6 requires `key_id`; the sample is recorded as stale |
| C19 | `network_state` was in the payload but not in the signed byte string | phase-1 §3B layout vs §4.1 sample | **Closed** by Q-34 |
| C20 | `api-contracts.md` says heartbeat every 5 min, warn at 10, alert at 15; config matches (300/600/900) | consistent | Sweep uses warn; alert reserved for M9 |
| C21 | The approved M5 plan assigns `GET /protection/status` to M6; the phase-1 M6 file list omits it | `m5-plan.md` §1.3 vs `phase-1-plan.md` §5 | **Closed** by Q-33 |
| C22 | "Rejected replays are counted and audited", but `audit_logs` has no writer until M10 | phase-1 §5 M6 vs M10 | Counters are log events; limitation recorded |
| C23 | M9 needs transitions; M6 stores only current state and writes no events | M6 scope vs M9 requirements | **Closed** by Q-39 (deferred to M9) |
| C24 | `protection_state` CHECK already includes `OFFLINE_OR_UNREACHABLE`, so the sweep needs no constraint change | migration `d9bf0c2d5a26` | No constraint change |
| C25 | `device_keys.not_before` is written as `func.now()` at enrollment and `not_after` is `NULL`; M6 enforces both but neither is currently exercised | `app/repositories/devices.py` | Tests cover both bounds |
| C26 | `architecture.md` §5 names `devices.last_seen_at`; the schema has `last_heartbeat_at` | known C13 | Documentation-only; M6 uses the real column |
| C27 | Database unavailability previously had no 503 mapping | `app/errors.py` | Resolved: current mapping returns 503 `service_unavailable`; still guarantees no false 4xx; Q-51 |
| C28 | `last_sequence` cannot represent heartbeat identity; duplicates and conflicts were indistinguishable in revision 1 | review finding A | **Closed by design** in §5.2; needs migration M6-DB-1 |
| C29 | The rate limiter was ordered before ownership in revision 1, letting a foreign caller exhaust a victim's quota | review finding B | **Closed by design** in §3.4/§3.5 |
| C30 | Account status and protection state were used interchangeably ("disabled account" vs `DISABLED`) | review finding C | **Closed by design** in §6.1: separate concepts, no cross-write |
| C31 | `network_state` has no defined effect on evaluation | Q-34 added it to the signature, not to the rules | Q-49; no invented rule |

### 15.5 What this plan does not claim

- No M6 code exists; none of the §13 tests has been run, and the only command evidence in this
  document is the read-only inspection described in §15.2.
- The signature byte string, timestamp canonicalisation, and enum sets are now **APPROVED** but
  remain **REQUIRES VALIDATION** for cross-platform byte production; ADR-0004 is unchanged.
- M6 verifies a *backend contract*. It does not prove that Android Keystore or Apple Keychain
  produces these bytes, and no claim of hardware-backed enforcement is made.
- A signed heartbeat is a claim (§3.7). `PROTECTED` is not proof of filtering, and
  `OFFLINE_OR_UNREACHABLE` is never evidence of tampering or intent.
- No notifications, events, audit rows, key rotation, enrollment PoP, or transition history are
  delivered by M6.
- M4 findings remain open exactly as listed in §15.2d except where Q-47/Q-48 authorize a test or
  an M5 integrity fix.

**Stop point:** this document completes M6 planning only. Implementation waits for explicit
authorization and for the M6-DB-1 migration decision (§10.1). M7 must not begin.
