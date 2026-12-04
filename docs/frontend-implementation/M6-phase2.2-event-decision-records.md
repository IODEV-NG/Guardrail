# Android M6 Phase 2.2 — Event Decision Records

**Status:** **NO EVENT DECISION MADE — TIMESTAMP, QUEUE, STORAGE, AND Q-6 OPEN**
**Date:** 2026-11-21
**Scope:** Decision records only. No Android/backend runtime, API, schema, migration, dependency, database, queue, worker, or retention change was made.
**Related:** [Timestamp brief](M6-phase2.1-event-timestamp-decision-brief.md) · [Queue brief](M6-phase2.1-event-queue-approval-brief.md) · [Owner register](M6-phase2.2-owner-decision-register.md)

---

## 1. Current state

- No Android event DTO, canonical signer, durable queue, sender, worker, or database exists.
- No Room, SQLCipher, DataStore queue, WorkManager, or other queue dependency is declared.
- The backend `POST /api/v1/protection/events` route, canonical event identity, idempotency, outbox, and tests are present in code.
- M7 implementation authorization is **not recorded**; the written M7 plan says implementation is not authorized.
- The backend timestamp boundary is ±120 seconds for a **new** event.
- An exact retry of an already accepted event is classified as a duplicate before the timestamp check.
- Q-6 event/notification retention is unresolved; no cleanup job is authorized.
- No physical lifecycle evidence exists for process death, Doze, reboot, force-stop, auth expiry, revocation, or account change.

**Evidence:** [`event_service.py`](../../backend/app/services/event_service.py), [`events.py`](../../backend/app/schemas/events.py), [`event_signature.py`](../../backend/app/security/event_signature.py), [`test_m7_events.py`](../../backend/tests/integration/test_m7_events.py), [`libs.versions.toml`](../../android/gradle/libs.versions.toml).

---

## 2. `EVT-TS-01` — Timestamp and offline delivery

| Field | Record |
|---|---|
| Decision ID | `EVT-TS-01` |
| Exact decision | Should an event that was never successfully submitted remain deliverable after the ±120-second acceptance window, and if so, under what signed contract? |
| Accountable owner | Product Owner |
| Required reviewers | Backend Architect + Security Lead + Android Tech Lead |
| Current status | **`AWAITING`** |
| Decision date | **None supplied** |
| Conditions / limitations | **None recorded** |
| Evidence location | **None.** The Phase 2.1 brief is a recommendation, not evidence. |
| Dependent work | Event DTO/signer, queue expiry semantics, sender error mapping, backend validation only if B/C, schema/migration only if C, retention. |
| Implementation effect | **None.** A timestamp decision does not authorize M7, Android event reporting, or a queue. |

### 2.1 Options

| Option | Server behavior | Client behavior | Identity / signature | Backend / historical delivery | Privacy / abuse | Android complexity / product consequence |
|---|---|---|---|---|---|---|
| **A — Strict near-real-time** | Accept a new signed event only within ±120 seconds of database time; otherwise `409 timestamp_out_of_window`. Preserve duplicate-before-timestamp for accepted identities. | Persist exact bytes before send; retry exact bytes while the first-attempt window remains safe; mark never-transmitted stale events `EXPIRED_UNSENT`; continue retrying events that may have reached the server. | Exact v1 identity, signature, and digest preserved. | No API/schema change. A never-accepted event older than the window cannot be delivered. | Shortest local retention; strongest anti-backdating boundary; no new replay channel. | Low/medium. Honest limitation: events created offline for more than about two minutes are not reported. **Recommended.** |
| **B — Wider v1 window** | Keep v1 bytes; increase first-submission acceptance to an explicitly approved late limit, applied globally or to a named subset. | Retain an unsent event until the approved late limit; submit exact bytes; purge after the limit; never rewrite time or ID. | Exact v1 identity preserved. | No API shape change; validation/configuration change and regression tests. Historical events deliverable only inside the late limit. | Longer retention; weaker anti-staleness and backdating boundary; needs burst/volume controls. | Low. Simpler offline delivery but changes the meaning of first acceptance for every client. **Not recommended.** |
| **C — Versioned v2** | New `guardrail-event-v2` with signed `occurred_at` and `reported_at`; validate `reported_at` near server time and bound `occurred_at` by lag/retention; retain v1 compatibility. | Persist exact v2 bytes; submit later with original occurrence time and signed reporting time; never upgrade an accepted v1 event; purge at the approved bound. | Logical ID/occurrence can be preserved; cryptographic identity necessarily changes to v2 prefix/digest. | New API, schema, migration, dual-version support, and tests. Historical events deliverable within approved lag. | Longest retention and richer record; broader backfill surface; needs lag/rate/volume controls and monitoring. | High. Honest offline delivery, but a separate approved contract and migration. Correct future path only if offline delivery is a product requirement. |
| **D — Local-only** | No server event. | Record locally under a bounded retention rule; do not claim backend or contact delivery. | No server identity. | No API/schema change; no historical delivery. | Local retention/privacy decision still required. | Low. Only valid if product explicitly decides offline event delivery is unavailable. |

### 2.2 Consequence summary

- **A** preserves the current contract and the signed meaning of time. It is the safest M6 decision and is recommended.
- **B** is technically smaller but weakens the server’s anti-staleness guarantee. It cannot be adopted by changing a constant silently; the owner must accept the weaker threat model, exact limit, affected event types, and burst controls.
- **C** is the only option that explicitly distinguishes observation from reporting. It is not an M6 quick fix and requires a separately authorized API/schema/migration and Android dual-version work.
- **D** is a product decision not to provide server event delivery, not a delivery mechanism.

### 2.3 Required written evidence

A valid decision must name:

1. the option and exact acceptance/lag limits;
2. affected event types;
3. v1/v2 compatibility rules if C;
4. client queue/expiry behavior;
5. duplicate, conflict, replay, and rate-limit behavior;
6. privacy/retention consequences;
7. acceptance of the offline-delivery limitation;
8. a decision date and authorized approver.

No such record exists. **`EVT-TS-01` remains `AWAITING`.**

---

## 3. `EVT-Q-01` — Durable queue and storage

| Field | Record |
|---|---|
| Decision ID | `EVT-Q-01` |
| Exact decision | Should Android implement a durable event queue, and if so, may it use Room over SQLite in a dedicated no-backup database? |
| Accountable owner | Android Tech Lead |
| Required reviewers | Security Lead; Privacy Lead for storage/retention |
| Current status | **`AWAITING`** |
| Decision date | **None supplied** |
| Conditions / limitations | **None recorded** |
| Evidence location | **None.** The Phase 2.1 queue brief is a proposal, not evidence. |
| Dependent work | Event DTO/signer, database, schema/migrations, sender, retry/error mapping, lifecycle tests, Q-6 cleanup. |
| Implementation effect | **None.** No storage mechanism is approved; no database or dependency exists. |

### 3.1 Room versus framework SQLite

| Criterion | Room over SQLite | Framework `SQLiteOpenHelper` | SharedPreferences |
|---|---|---|---|
| Multi-row transactional queue | Yes | Yes | No |
| Schema/version migration | Built-in, reviewable | Handwritten | Whole-file replacement |
| Indexed retry query | DAO + index | Handwritten SQL | None |
| Compile-time query checking | Yes | No | No |
| Corruption/transaction handling | Strong | Manual | Weak for a queue |
| Testability | In-memory DB, DAO tests | Manual harness | File-level tests |
| New dependency | Room runtime/compiler/KSP | None | None |
| Defect risk | Lower | Higher | Unacceptable |
| Disposition | **Preferred, gated** | Fallback if Room denied | **Rejected** |

Room is preferred because the queue needs indexed state transitions, bounded claims, schema migrations, crash-safe transactions, and deterministic tests. Framework SQLite avoids a dependency but moves migration and query correctness into handwritten code. SharedPreferences cannot provide transactional multi-row delivery state.

No Room artifact or database was added.

### 3.2 Separate dependency record — `EVT-DEP-01`

| Field | Record |
|---|---|
| Decision | Approve exact Room artifacts and versions, or deny Room and use framework SQLite. |
| Accountable owner | Android Tech Lead |
| Required reviewers | Security Lead |
| Options | Approve Room runtime/Kotlin extensions/compiler/test artifacts at reviewed versions; deny and use framework SQLite; defer queue implementation. |
| Status | **`AWAITING`** |
| Evidence needed | Exact artifacts/versions; licence/security review; KSP/compiler compatibility; APK/dependency impact; removal/rollback path; why framework SQLite is not preferred. |
| Date / conditions / evidence | No date, conditions, or evidence supplied. |

### 3.3 Separate storage and encryption records

| ID | Decision | Accountable owner | Options | Status | Evidence needed |
|---|---|---|---|---|---|
| `EVT-STO-01` | App-private no-backup storage and data minimization. | Privacy Lead + Android Tech Lead | `noBackupFilesDir`, backup/device-transfer excluded, no external/export/file-provider access; alternative requires privacy review. | **`AWAITING`** | Storage path, backup/data-extraction rules, retention, log/crash exclusion, deletion behavior. |
| `EVT-ENC-01` | Encryption model. | Security Lead + Privacy Lead + Android Tech Lead | Android file-based encryption (proposed); SQLCipher with separate dependency/key/rotation design; deny queue. | **`AWAITING`** | Threat model, at-rest protection, key management, rotation/restore, performance, corruption tests. |

No storage or encryption approval is inferred from the timestamp recommendation or from Room being preferred.

---

## 4. Queue requirements if separately authorized

These are proposed invariants, not approved implementation requirements.

### 4.1 Exact request and identity

- `client_event_id` generated once before first persistence or send.
- Exact signed request bytes persisted; retries never rebuild them from mutable UI state.
- `owner_user_id`, `device_id`, and `key_id` bound together; no event migrates to another account or device.
- Payload digest revalidated before every send.
- No domains, URLs, page titles, contacts, tokens, or free-text evidence stored.
- One state and one claim owner per row.

### 4.2 Capacity and retention proposals

| Bound | Proposal | Status |
|---|---:|---|
| Maximum rows | 500 | Requires approval |
| Maximum payload bytes | 5 MiB | Requires approval |
| Never-transmitted safe first-attempt deadline | 110 seconds under the strict ±120-second option | Depends on `EVT-TS-01` |
| Retry retention after possible transmission | 7 days | Requires Q-6 approval |
| Terminal diagnostic retention | 7 days, no request body | Requires Q-6 approval |
| High-water warning | 80% of rows or bytes | Local diagnostic only |

On capacity exhaustion: purge expired/terminal rows first; if still full, stop accepting new rows and record a local overflow count; never mark an overflowed event delivered; never evict an unsent integrity event for a lower-priority event.

### 4.3 Ordering, retry, and errors

- One sender per device; one in-flight event per account/device.
- FIFO by creation time and row ID within a device.
- No global ordering guarantee; the backend stores event time, not arrival order.
- Claim with a transaction/lease so duplicate process or service invocation cannot send twice.
- Retry with identical ID, signature, and bytes; no per-attempt re-signing.
- Bounded exponential backoff with jitter for network, `500`, and `503`; honor `429 Retry-After`.
- `401 invalid_token`: refresh once, then pause if refresh fails.
- `401 invalid_signature`: terminal; never re-sign with a new key.
- `403`/`404`: stop or purge according to account/device state.
- `409 event_conflict`: terminal; never overwrite the original.
- `409 timestamp_out_of_window`: terminal for a first submission; never rewrite time.
- `422`: terminal client bug.
- `200 duplicate:true`: idempotent success.

### 4.4 Corruption and quarantine

- Validate row schema, digest, account/device/key binding, and exact bytes before send.
- A failed row becomes `QUARANTINED`; purge its payload and retain only a non-sensitive reason count.
- Run SQLite integrity checks at startup/opening.
- If the database is structurally corrupt, do not send unknown bytes; preserve no unnecessary payload; recreate only under an approved recovery procedure; record counters-only loss; never mark lost rows delivered.
- A failed schema migration quarantines the queue; do not run against a half-migrated schema.
- Unknown server responses are never treated as success.

### 4.5 Sign-out, revocation, account change, and reenrollment

| Event | Required behavior |
|---|---|
| Sign-out | Cancel sender; delete queue rows, WAL, and SHM for that account before clearing the session. |
| Account disabled | Stop network delivery; preserve local protection; do not render account status as device `DISABLED`. |
| Device revoked | Stop; purge pending/retry payloads. `404 device_revoked` is terminal. |
| Account change | Purge the prior account’s queue before a new account can use the device. |
| Reenrollment | Purge old queue; new identity/key; never re-sign old events. |
| Key rotation | Old-key events may retry only while the key is valid; never re-sign. |
| App data restore | No-backup rules prevent queue restoration; a restored DB is untrusted and quarantined. |
| Uninstall/reinstall | Queue is destroyed; no delivery claim is made. |

### 4.6 Authentication restoration

| Scenario | Submit after auth restoration? | Condition |
|---|---|---|
| Access token expired before any send | Yes | Refresh succeeds and the event remains inside the approved first-attempt window. |
| Expired token, strict window passed, never sent | No | Mark `EXPIRED_UNSENT`; never rewrite time. |
| Send may have reached backend, response lost | Yes | Retry exact bytes; duplicate handling governs. |
| Refresh token invalid | No until user signs in | Queue pauses within approved retention, then purges. |
| Device revoked while auth unavailable | No | Purge on revocation evidence. |
| Account changed | No | Purge old queue. |
| New key/enrollment | No for old events | Terminal/quarantine; never re-sign. |

### 4.7 Lifecycle boundary

No boot receiver, automatic reboot restart, WorkManager, exact alarm, push notification, or new always-on service is proposed. Queue draining occurs only while an already-authorized app/service lifetime is active unless a separate lifecycle decision authorizes more.

---

## 5. `Q-6` — Event and notification retention

| Field | Record |
|---|---|
| Decision ID | `Q-6` |
| Exact decision | What retention, deletion, and cleanup rules apply to queued Android events, backend events, outbox rows, delivery status, and diagnostics? |
| Accountable owner | Product Owner |
| Required reviewers | Legal Counsel + Privacy Lead |
| Current status | **`OPEN`** |
| Decision date | **None supplied** |
| Conditions / limitations | **None recorded** |
| Evidence | **None.** `EVENT_RETENTION_DAYS` is unset; no cleanup job exists. |
| Dependent work | Queue capacity/deletion, backend cleanup, privacy notice, diagnostics, release. |

The 500-row/5 MiB/7-day values in §4.2 are queue-design proposals, not a retention decision. Q-6 remains open until an authorized owner records exact retention by data class, deletion triggers, cleanup ownership, legal hold, and any jurisdiction-specific requirements.

---

## 6. Cross-inference prohibitions

- A timestamp decision does not approve a queue, dependency, storage, encryption, or retention.
- A storage decision does not approve the timestamp option or M7.
- A queue design does not authorize event capture, sending, or release.
- Backend event code and tests do not authorize Android event reporting.
- No event means an email was delivered or read.
- No silence or missed heartbeat proves tampering.

---

## 7. Verdict

**EVENT DECISIONS: NOT READY — 1 TIMESTAMP DECISION AWAITING, 4 QUEUE/STORAGE DECISIONS AWAITING, Q-6 OPEN.**

- Recommendation remains **Option A** for the timestamp.
- Room remains the conditional queue recommendation; framework SQLite is the fallback; SharedPreferences is rejected.
- No Room dependency, database, queue, sender, schema, migration, or retention job exists or is authorized.
- Event implementation remains blocked by M7 authorization and the decisions above.
