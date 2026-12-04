# Android M6 Phase 2.1 — Durable Event Queue Approval Brief

**Status:** **APPROVAL REQUIRED — NO ROOM DEPENDENCY ADDED, NO DATABASE CREATED**
**Date:** 2026-11-21
**Scope:** Proposal only. No Android runtime, dependency, database, queue, worker, or scheduling change was made.
**Related:** [Event reporting architecture](M6-phase2-event-reporting-architecture.md) · [Timestamp decision brief](M6-phase2.1-event-timestamp-decision-brief.md)

---

## 1. Decision required

Should Android implement a durable event queue, and if so, may it use Room over SQLite with a dedicated no-backup database?

This brief does **not** approve Room, a schema, retention, or event delivery. It prepares the owner review.

**Recommendation:** use Room **only if** the dependency, storage, retention, and timestamp decisions are approved. Room is materially safer than a hand-written queue and materially more appropriate than SharedPreferences. No dependency has been added.

---

## 2. Verified current state

- No Android event DTO, signer, queue, sender, worker, or database exists.
- No Room, SQLCipher, DataStore, WorkManager, or multi-record database dependency is declared.
- A KSP plugin already exists in the project, but Room libraries/compiler do not.
- `SharedPreferencesNoBackup` stores scalar identity state only.
- The VPN foreground service and app process exist; no boot receiver or automatic restart mechanism is approved or proposed.
- The backend event endpoint exists, but M7 implementation authorization remains unresolved.
- Event retention Q-6 is unresolved; no cleanup job exists.

Evidence: [`libs.versions.toml`](../../android/gradle/libs.versions.toml), [`SharedPreferencesDeviceIdentityStore.kt`](../../android/app/src/main/java/com/guardrail/android/SharedPreferencesDeviceIdentityStore.kt), [`M6-phase2-event-reporting-architecture.md`](M6-phase2-event-reporting-architecture.md).

---

## 3. Room versus framework SQLite

| Criterion | Room over SQLite | Framework `SQLiteOpenHelper` | SharedPreferences |
|---|---|---|---|
| Multi-row transactional queue | Yes | Yes | No |
| Schema/version migrations | Built-in, reviewable | Handwritten | Whole-file replacement |
| Indexed retry query | DAO + index | Handwritten SQL | None |
| Compile-time query checking | Yes | No | No |
| Corruption/transaction handling | Strong | Manual | Weak for a queue |
| Testability | In-memory DB, DAO tests | Manual harness | File-level tests |
| New dependency | Room runtime, compiler, KSP integration | None | None |
| Approval surface | Dependency + storage + privacy | Storage + privacy + custom migration review | Storage only |
| Defect risk | Lower | Higher | Unacceptable for durable delivery |
| Recommendation | **Preferred, gated** | Fallback only if Room is denied | **Rejected** |

Room is preferred because the queue needs indexed state transitions, bounded claims, schema migrations, crash-safe transactions, and deterministic tests. Framework SQLite avoids a dependency but moves migration and query correctness into handwritten code; that is not a free simplification.

**No new dependency is added by this brief.**

---

## 4. Dependency and storage approvals

### 4.1 Dependency approval

Adding Room requires explicit approval under the repository dependency rules. The eventual dependency set is expected to include:

- Room runtime;
- Room Kotlin extensions, if used;
- Room compiler via the existing KSP plugin;
- a test artifact for in-memory database tests.

The exact versions must be selected and reviewed at implementation time, not invented here. No build-file or version-catalog change is authorized.

Approval evidence must record:

- exact artifacts and versions;
- why Room is necessary;
- why framework SQLite is not preferred;
- licence/security review;
- KSP/compiler compatibility;
- dependency and APK impact;
- a removal/rollback path.

### 4.2 Storage approval

Requirements:

- database and WAL/SHM files in `noBackupFilesDir`;
- Android backup and device-transfer excluded;
- no external/shared storage;
- no export, sharing, or file-provider access;
- database directory not readable by other apps;
- app-private credential-encrypted storage;
- no database content in logs, analytics, or crash reports;
- queue records minimized to the event contract.

### 4.3 Encryption

The proposed first implementation relies on Android file-based encryption at rest, not SQLCipher. SQLCipher would add another dependency and a key-management surface. It may be required by a later privacy decision, but it is not proposed here.

If SQLCipher is required, it needs a separate dependency, key derivation/Keystore design, rotation/restore behavior, performance review, and corruption tests. It must not be added silently.

---

## 5. Proposed queue contract

The exact names are implementation details; the invariants are approval items.

```text
event_queue
  id                    INTEGER PRIMARY KEY
  owner_user_id         TEXT NOT NULL
  device_id             TEXT NOT NULL
  key_id                TEXT NOT NULL
  client_event_id       TEXT NOT NULL UNIQUE
  event_type            TEXT NOT NULL
  event_timestamp       TEXT NOT NULL
  request_json          BLOB NOT NULL     -- exact signed request bytes
  signature             TEXT NOT NULL
  payload_digest        BLOB NOT NULL     -- 32-byte SHA-256
  status                TEXT NOT NULL
  attempt_count         INTEGER NOT NULL
  next_attempt_at       INTEGER NOT NULL
  first_attempt_at      INTEGER
  accepted_event_id     TEXT
  last_error_code       TEXT
  created_at            INTEGER NOT NULL
  expires_at            INTEGER NOT NULL

INDEX (owner_user_id, device_id, status, next_attempt_at, id)
```

Rules:

1. `client_event_id` is generated once, before first persistence or send.
2. `request_json` is the exact signed request representation; retries must not rebuild it from mutable UI state.
3. The locally computed payload digest must be revalidated before every send.
4. `owner_user_id`, `device_id`, and `key_id` are bound together; an event cannot migrate to another account or device.
5. No domains, URLs, page titles, contact addresses, tokens, or free-text evidence are stored.
6. A row has one state and one claim owner at a time.

---

## 6. Capacity and retention

### 6.1 Q-6 status

**Q-6 remains unresolved.** Event and notification retention is not approved. `EVENT_RETENTION_DAYS` is unset, not “keep forever,” and no cleanup job is authorized. The values below are proposed bounds for the queue only; they are not a retention approval.

### 6.2 Proposed bounds

| Bound | Proposal | Status |
|---|---:|---|
| Maximum rows | 500 | Requires approval |
| Maximum payload bytes | 5 MiB | Requires approval |
| Never-transmitted first-attempt deadline | 110 seconds local safety margin, under the ±120-second contract | Depends on timestamp decision |
| Retry retention after a possible transmission | 7 days | Requires retention approval |
| Delivered/terminal diagnostic retention | 7 days, no request body | Requires retention approval |
| High-water warning | 80% of rows or bytes | Local diagnostic only |

Under the recommended strict timestamp option:

- an unsent, never-transmitted event is purged/marked `EXPIRED_UNSENT` once the safe first-attempt boundary passes;
- an event that may already have reached the backend may be retried with identical bytes after the boundary, because duplicates are classified before timestamp validation;
- an event never accepted and outside the boundary is not retained as if it could still be delivered.

No policy may silently delete an unsent event to make room. On capacity exhaustion:

1. purge rows past their approved diagnostic retention;
2. purge confirmed/terminal bodies;
3. if still full, stop accepting new rows and record a local overflow count;
4. never mark an overflowed event delivered;
5. never evict an unsent integrity event for a lower-priority event.

---

## 7. Ordering and retry

- One sender per device; one in-flight event per account/device.
- FIFO by `created_at, id` within a device.
- A terminal head is removed; a retryable head may delay later events.
- No global ordering guarantee is claimed; the backend stores event time, not arrival order.
- The sender must be safe under duplicate process/service invocation: a claim token or lease plus a transaction makes only one claim succeed.
- Retry uses the same `client_event_id`, signature, and exact bytes. No re-signing per attempt.
- Use bounded exponential backoff with jitter for network/`500`/`503`; honor `429 Retry-After`.
- `401 invalid_token`: refresh once, then pause if refresh fails.
- `401 invalid_signature`: terminal; do not re-sign with a new key.
- `403`/`404`: stop or purge according to account/device state.
- `409 event_conflict`: terminal; never overwrite the original.
- `409 timestamp_out_of_window`: terminal for a first submission; never rewrite the timestamp.
- `422`: terminal client bug.
- `200 duplicate:true`: treat as successfully idempotent.

No WorkManager, boot receiver, automatic reboot restart, exact alarm, or new background service is proposed. Queue draining occurs only while an already-authorized app/service lifetime is active unless a separate lifecycle decision approves more.

---

## 8. Corruption and quarantine

1. Validate row schema, digest, owner/device/key binding, and exact bytes before send.
2. A row that fails validation becomes `QUARANTINED`; its payload is purged, and only a non-sensitive reason count remains.
3. Run SQLite integrity checks at startup/opening.
4. If the database cannot be opened or is structurally corrupt:
   - do not send unknown bytes;
   - preserve no unnecessary payload;
   - recreate the database only under the approved recovery procedure;
   - record a local counters-only loss;
   - never mark lost rows delivered.
5. A failed schema migration quarantines the queue; it must not run against a half-migrated schema.
6. Corrupt server responses or unknown error envelopes are never interpreted as success.

---

## 9. Sign-out, revocation, account changes, and reenrollment

| Event | Required behavior |
|---|---|
| User sign-out | Cancel sender; delete queue rows, WAL, and SHM for that account before clearing the session. No event may survive into another account. |
| Account disabled | Stop network delivery; preserve local protection. Do not render account status as device `DISABLED`. |
| Device revoked | Stop; purge pending/retry payloads for that device. A `404 device_revoked` is terminal. |
| Account change | Purge the prior account's queue before any new account can use the device. |
| Device reenrollment | Purge old queue; new enrollment has a new identity/key. Never re-sign old events. |
| Key rotation | If the old key remains valid and the event was signed by it, it may still be retried. If the old key is invalid/revoked, quarantine/purge; never re-sign. |
| App data restore | No-backup rules prevent queue restoration; if a restored DB is found, treat it as untrusted and quarantine. |
| Uninstall/reinstall | Queue is destroyed with app data; no delivery claim is made. |

---

## 10. Authentication restoration

| Scenario | May queue submit after auth is restored? | Conditions |
|---|---|---|
| Access token expired before any send | Yes | Refresh succeeds and the event is still inside the approved first-attempt window. |
| Access token expired, event now outside strict window, never sent | No | Mark `EXPIRED_UNSENT`; do not rewrite time. |
| Send may have reached backend, response lost, token later restored | Yes | Retry exact bytes; backend duplicate handling governs. |
| Refresh token invalid | No until user signs in again | Local protection continues; queue remains paused within approved retention, then purges. |
| Device revoked while auth was unavailable | No | Purge on revocation evidence; never send. |
| Account changed | No | Purge old queue. |
| New key/enrollment | No for old events | Terminal/quarantine; never re-sign. |

---

## 11. Privacy and lifecycle boundaries

- Queue rows contain event metadata, not browsing data.
- No push notification implementation.
- No contact delivery is attempted by Android; the backend outbox owns that.
- `notification_enqueued` or `sent` must never be displayed as email delivery/read.
- No queue content in logs, analytics, crash reports, or support bundles.
- No boot receiver or automatic restart is introduced by this brief.
- No WorkManager or new scheduling dependency is introduced.
- Retention and deletion require Q-6 approval and a separately authorized cleanup policy.

---

## 12. Required tests

| Area | Cases |
|---|---|
| Storage | Room/schema creation, migration, in-memory DAO, no-backup path, foreign keys. |
| Queue | Unique client ID, exact request bytes, one claim, FIFO, process-death recovery, capacity, overflow. |
| Retry | 200 accepted/duplicate, 401 token/signature, 403, 404, 409 conflict/timestamp, 422, 429, 500, 503, timeout. |
| Auth | Expiry/refresh, invalid refresh, sign-out, account switch, reenrollment, key rotation/revocation. |
| Corruption | invalid row, bad digest, corrupt DB, failed migration, quarantine, no false delivery. |
| Privacy | No payload/domain/token in logs; no backup; DB removed on sign-out/revocation. |
| Lifecycle | Process death, force-stop, service stop/start, app upgrade; no boot/WorkManager assumption. |
| Boundary | No event submission calls a live model API; no real email is sent. |

---

## 13. Decision owner and evidence

| Field | Requirement |
|---|---|
| Dependency owner | Android Tech Lead + Security Lead |
| Storage/privacy owner | Privacy Lead + Android Tech Lead |
| Retention owner | Product Owner + Legal Counsel + Privacy Lead |
| Required evidence | Written dependency approval naming exact artifacts; storage/no-backup decision; encryption decision; capacity/retention decision; Q-6 resolution or an explicit bounded interim policy. |
| Current status | **AWAITING / NOT APPROVED.** No Room dependency, DB, or queue exists. |

---

## 14. Verdict

**EVENT QUEUE: NOT APPROVED — ROOM RECOMMENDED, Q-6 UNRESOLVED.**

Room is the preferred storage mechanism if the dependency and storage gates pass. Framework SQLite is the fallback only if Room is denied; SharedPreferences is rejected. No implementation may begin until the timestamp decision, M7 authorization, storage/dependency approval, and retention policy are recorded.
