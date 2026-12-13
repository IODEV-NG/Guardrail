# Guardrail — M7 Plan: Notifications and Accountability

**Status:** PROPOSED — final planning revision (3). **Implementation is not authorized.**
**No migration is authorized to execute.** The product decisions below are closed; the separate
authorization to implement and to run migrations has not been given.

**Revision history:**

| Rev | Change |
|---|---|
| 1 | Initial plan; scope re-cut; M7-DB-1…M7-DB-3 proposed; Q-53–Q-74 opened |
| 2 | Combined M7 scope, event identity, outbox kinds, state-entry timestamp, consent/send race, SMTP isolation, preferences, retention |
| 3 | **Final decision closure.** Q-54–Q-79 resolved into the approval matrix. Q-76 replaces revision 2's lock-across-SMTP design with a short-transaction handoff marker (Q-76 supersession, C50). Q-66 withdraws the delivery-evidence columns. Q-71 preserves the original address and adds a normalized duplicate key. Adds composite event/device FK, durable quota table, explicit handoff status, canonical event test vectors, bounded outage drain, and conservative retention. **No implementation or migration is authorized.** |
| 4 | **Security closure remediation (local only).** Replace deterministic JWT-derived contact tokens with 32 random bytes, hashed verification, and AES-256-GCM worker copies under a dedicated key (M7-DB-8); complete all V1–V3 canonical vectors with independently calculated expected values. No production migration or deployment is authorized. |

**Authorization for this document:** the pasted “Guardrail M7 — Final Decision Closure and
Implementation Readiness” instruction. It permits modifying **only `docs/m7-plan.md`** and forbids
code, tests, migrations, configuration, dependencies, other documentation, package installation,
migration execution, staging, committing, pushing, deploying, contacting any notification
provider, and beginning M7 implementation.

**Source of truth:** `Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft),
`AGENTS.md`, and the existing `docs/` record. The PDF was not re-extracted; the caveats in
[`engineering-spec.md`](engineering-spec.md) still apply.

**Labels:**

| Label | Meaning |
|---|---|
| **SPEC** | Read from the PDF extraction, with its recorded caveats |
| **APPROVED** | Decided in `docs/`, a prior milestone authorization, or the revision-3 decisions |
| **PROPOSED** | Engineering design filling a gap; implementation still requires authorization |
| **REQUIRES VALIDATION** | Needs the PDF read by eye, real hardware, or independent vectors |
| **DEFERRED** | Explicitly out of M7; no implementation implied |
| **UNRECOVERED** | Not recoverable from the PDF text extraction |

---

## 0. Scope

M7 makes the backend able to **tell a consenting, verified trusted contact that a device needs
attention, without exposing browsing content and without claiming more certainty than the evidence
supports.** It also makes contacts manageable and consent revocable.

### 0.1 Approved architecture (retained)

1. Signed, idempotent client events.
2. Trusted-contact invitations, acceptance, consent, suspension, and removal.
3. Notification preferences (account-wide and per-contact/per-class).
4. Durable notification outbox.
5. Email delivery through an operator-configured SMTP adapter.
6. ARQ delivery worker.
7. Retry, backoff, dead-letter, cooldown, and flood protection.
8. Privacy-preserving templates and delivery status.

**M9 transition history and M10 durable audit logging remain separate milestones.** M7 adds no
transition-history table and no audit table.

| In scope (M7) | Out of scope |
|---|---|
| Signed events, closed enums, server-derived severity and eligibility | Durable transition history (M9, Q-39) |
| Event identity: duplicate / conflict / replay precision | Durable audit rows (M10) |
| Contact lifecycle and both-sided consent | Push/SMS; contact account or read surface |
| Outbox kinds, references, handoff boundary, retries | Device labels in content; bounce/DSN processing |
| SMTP via bounded thread offload; fake adapter in tests | Provider selection beyond SMTP; credentials |
| Durable dedup and flood caps in PostgreSQL | Retention cleanup jobs (deferred) |
| Consent withdrawal/deletion suppression | Recalling a provider call already handed off |
| Tests and operational plan (described, not written) | Any M8+ feature not listed here |

### 0.2 Phase 1 roadmap preserved; re-cut documented

The original Phase 1 roadmap is **not edited**. It remains the historical record in
[`phase-1-plan.md`](phase-1-plan.md) §5:

| Phase 1 milestone (unchanged) | Original assignment |
|---|---|
| **M7** | Protection events and idempotency |
| **M8** | Trusted-contact invitation flow |
| **M9** | Notification outbox and worker |
| **M10** | Audit logging |

**Approved combined re-cut:** M7 = phase-1 M7 + M8 + phase-1 M9 *delivery*. Transition history
(Q-39) and M10 audit stay separate. The authorization’s “M9” for transition history and the
phase-1 plan’s “M9” for the outbox are different labels; this plan uses **M7**, **transition
history**, and **M10** and does not rename the roadmap. Correcting the label collision in
`phase-1-plan.md` is a separate authorized documentation change.

### 0.3 Dependencies

M3 auth, M4 devices/keys/revocation, M5 policy versions, M6 heartbeat/evaluator/sweep/worker.
M7 does not depend on transition history: it observes state entry at write time and stores one
`devices.state_changed_at` timestamp, not a history. Device filtering remains local and
independent of the backend, Redis, SMTP, and the worker.

---

## 1. Existing repository evidence

### 1.1 Tables

| Table | Today | Gap for M7 |
|---|---|---|
| `accountability_contacts` | `user_id` CASCADE, `contact_name`, `contact_email`, `contact_phone`, `verification_status` {pending, accepted, revoked}, `consent_timestamp`, `invite_token_hash` unique, `invite_expires_at`, `revoked_at` | No per-class consent/permissions, no channel, no normalized email key (C35, C52) |
| `notification_outbox` | `event_id` NOT NULL, `channel`, `recipient`, `payload_json`, `status` {pending, retrying, sent, dead}, `attempt_count`, `next_attempt_at`, `last_error`, `dedup_key` unique, timestamps, `delivered_at` | No `kind`, `device_id`, `contact_id`, handoff marker, or `handed_off` status (C33, C49, C51, C53) |
| `protection_events` | `device_id`, `client_event_id` unique with device, `event_type`, `severity`, `event_timestamp`, `received_at`, `metadata_json`, `notification_status` | No payload digest; event/device equality cannot be enforced (C46, C54) |
| `devices` | `protection_state`, `last_heartbeat_at`, `last_sequence`, `last_heartbeat_digest`, `policy_version`, `revoked_at` | No state-entry timestamp (C47) |
| `users` | `account_status`; no preference columns | No account-wide pause (C48) |

### 1.2 Code

- `HeartbeatService.accept` holds previous and accepted state at the write site; the heartbeat
  transaction is the correct place to enqueue a transition alert.
- `_STALE_DEVICES` flips at warn (600 s) and never re-selects the row; `_POLICY_DRIFT` flips to
  `DEGRADED` after the tolerance.
- `WorkerSettings` has one sweep function and one cron; the delivery cron must be separate.
- `/protection/events` is unimplemented; accountability paths are SPEC with INFERRED methods;
  `/notifications/*` are PROPOSED.
- No email library is installed. `smtplib` is the standard-library path; an HTTP provider SDK
  would require dependency approval.
- `.env.example` invitation/SMTP names are not consumed by `Settings` (C36); this plan does not
  rewrite the template.

### 1.3 Absent

No event/contact/notification route, service, repository, adapter, outbox writer, worker, tests,
or preference storage. `POST /protection/sync` remains absent.

---

## 2. Final decisions and approval matrix

### 2.1 Binding prior decisions

ADR-0002 (outbox is the queue of record), ADR-0005 (accountless contacts, token invariants),
ADR-0006 (five states, unknown cause), ADR-0012 (fail-open limits), ADR-0014 (no notification on
revocation), ADR-0016/Q-38–Q-52 (heartbeat semantics), Q-39 (no transition history), Q-41 (no
index without plan evidence), Q-45/Q-46 (deferred enrollment PoP; `adult_content` untouched), and
`security.md`/`threat-model.md` privacy rules.

### 2.2 Final approval matrix (Q-54–Q-79)

“Product-owner approval still required?” separates **design closure** from **execution**. Every
schema row also requires separate authorization to execute the migration; none is given.

| ID | Final decision | Schema impact | Implementation dependency | Product-owner approval still required? |
|---|---|---|---|---|
| **Q-54** | Approve M7-DB-1: outbox kinds, references, kind CHECK, composite event/device FK, indexes | M7-DB-1 | Outbox, events | **No for design**; migration execution separately authorized |
| **Q-55** | Approve account pause plus per-contact/per-class consent and owner permissions; optional classes default off | M7-DB-4, M7-DB-5 | Contacts, prefs, gate | **No for design**; execution separately authorized |
| **Q-56** | Approve closed event enum; severity and eligibility server-derived, never client-selected | None | Events | **No** |
| **Q-57** | Approve versioned canonical event bytes with testable specification and independent vectors (§3.3) | None | Events, tests | **No for design**; platform validation remains (ADR-0004) |
| **Q-58** | Obsolete notifications suppressed at final gate; recovery opt-in and cooldown | None | Planner, gate | **No** |
| **Q-60** | Contact-scoped dedup on contact, device, class, stable anchor; cooldowns survive Redis loss and restart | None (Postgres dedup) | Planner, outbox | **No** |
| **Q-66** | `sent` = SMTP relay accepted only; never recipient delivery; `delivered_at` not populated; delivery-evidence columns withdrawn | None | Status API, worker | **No** (no schema added) |
| **Q-68** | Conservative retention proposal (§14); cleanup jobs deferred | None (policy) | Future job only | **No**; cleanup execution separately authorized |
| **Q-69** | Durable account/device/contact caps; PostgreSQL is authoritative, Redis may accelerate | M7-DB-7 | Enqueue, quotas | **No for design**; execution separately authorized |
| **Q-70** | Bounded outage drain, priority to current relevant alerts, obsolete suppression, recovery-storm prevention | None | Worker, planner | **No** |
| **Q-71** | Normalize email for duplicate detection; preserve original delivery address; inviter identity only in invitations | M7-DB-4 | Contacts | **No for design**; execution separately authorized |
| **Q-73** | `devices.state_changed_at` is current-state metadata, not history and not an M9 substitute | M7-DB-6 | Heartbeat, sweep | **No for design**; execution separately authorized |
| **Q-75** | Preference changes apply immediately to rows not yet handed off; already-started sends cannot be recalled | None | Final gate | **No** |
| **Q-76** | **No DB transaction or row lock across SMTP.** Short transactions, durable handoff marker, recoverable lease, documented narrow race | M7-DB-2 | Worker, outbox | **No for design**; execution separately authorized |
| **Q-77** | Account-wide pause suppresses immediately at the final handoff gate | M7-DB-5 | Users, gate | **No for design**; execution separately authorized |
| **Q-78** | SHA-256 digest of canonical event identity; 32-byte constraint; same ID+digest idempotent, same ID+different digest conflict | M7-DB-3 | Events | **No for design**; execution separately authorized |
| **Q-79** | Normalized-email uniqueness per account; no merging or silent consent transfer | M7-DB-4 | Contacts | **No for design**; execution separately authorized |

### 2.2a Decisions closed before this revision

| ID | Final decision |
|---|---|
| **Q-53** | Combined M7 scope approved; transition history and audit remain separate |
| **Q-59** | Recovery alerts opt-in and cooldown-controlled |
| **Q-61** | Email invitation plus minimal POST consent confirmation; no contact account or read surface |
| **Q-62** | Operator-configured SMTP; no live provider integration or credentials |
| **Q-63** | Standard-library SMTP; no new dependency |
| **Q-64** | Consent withdrawal suppresses queued messages; in-flight sends cannot be recalled |
| **Q-65** | No contact-facing read surface in M7 |
| **Q-67** | Automated bounce/DSN processing deferred |
| **Q-72** | Device labels excluded from notification content |
| **Q-74** | Contact/account deletion removes recipient PII and suppresses pending notifications |

### 2.3 Supersessions and corrections (no unresolved contradiction)

| Item | Revision 2 | Revision 3 |
|---|---|---|
| **Q-76 / lock duration** | Held the contact row lock across the SMTP call | **Superseded by Q-76.** Short gate/handoff/settle transactions; a durable `handed_off` marker and token; no lock during SMTP. The guarantee narrows to: no handoff begins after withdrawal/deletion commits; a handoff already marked may complete and cannot be recalled (C50) |
| **Q-66 / delivery evidence** | Proposed `accepted_at`/`provider_message_id` (revision 2's optional delivery-evidence migration) | **Withdrawn.** `sent` is relay acceptance; `delivered_at` stays NULL; no delivery-evidence columns are added without separate approval |
| **Q-71 / normalization** | Stored only a lowercased address | Original `contact_email` preserved for delivery; `contact_email_normalized` added for duplicate detection (C52) |
| **Q-54 / event-device equality** | Application-enforced only | Composite FK `(event_id, device_id)` → `protection_events (id, device_id)` enforces equality in the database (C54) |

No genuine technical contradiction remains. The Q-76 change is an explicit decision, not a silent
design change.

---

## 3. Architecture and flows

### 3.1 Components

```
device ──signed event──► POST /protection/events ─┐
                                                  ├─► one transaction ─► outbox (kind+refs)
heartbeat / sweep ──state entry observation──────┘                         │
                                                                           ▼
                                                                 ARQ delivery worker
                                              claim → gate+handoff marker → SMTP thread → settle

contact accept/withdraw ──► contact/account state ──► gate and queued-row deletion
```

Components: event ingestion; contact service (owner-authenticated); notification planner;
outbox repository; delivery worker; SMTP/fake adapters. Handlers never import adapters; adapters
never query the database.

### 3.2 Signed client-event pipeline

```
1. strict schema, closed enum, size bounds                 422
2. bearer authentication                                   401 invalid_token
3. account status                                          403 account_disabled
4. device ownership                                        404 device_not_found (unknown = foreign)
5. device revocation                                       404 device_revoked
6. per-device event limit                                  429 (Redis fail-open + WARNING)
7. key lookup/validity (algorithm, revoked, not_before/after) 401 invalid_signature
8. signature over canonical event bytes                    401 invalid_signature
9. exact timestamp + ±120 s                                409 timestamp_out_of_window
10. identity classification                                200 new / 200 duplicate / 409 conflict
11. same transaction: event + outbox + notification_status
12. commit
```

Authentication and key validity precede identity, so an invalid/revoked key never learns whether
an ID exists. Identity precedes the timestamp window, so an identical accepted retry is a
duplicate, not a clock error. Events never change `devices.protection_state`.

### 3.3 Event canonical identity and test vectors (Q-57)

**Canonical bytes** (`guardrail-event-v1`): ASCII, LF between lines, no trailing newline, fixed
order:

```
guardrail-event-v1
<device_id>
<key_id>
<client_event_id>
<event_type>
<timestamp>
<protection_state>
<policy_version>
<metadata_digest>
```

`metadata_digest` is lowercase hex SHA-256 of the **canonical metadata JSON**: flat object,
allowlisted keys, string/bool/integer values only, keys sorted lexicographically, separators
`,` and `:`, no whitespace, ASCII escapes, no nulls/nesting/arrays. Unknown keys are rejected, not
stripped. The signature covers the canonical bytes; the signature itself is excluded. The stored
identity is `SHA-256(canonical bytes)`.

**Independent vectors** (these exact values must appear in tests unchanged). Every vector
specifies all nine canonical fields, the metadata input, the exact canonical bytes, and both
digests. The expected values below were calculated with a standalone
`json.dumps(..., sort_keys=True, separators=(",", ":"))` plus SHA-256 script, not the
production encoder.

| Vector | Full inputs | Metadata canonical | Metadata SHA-256 | Payload SHA-256 |
|---|---|---|---|---|
| **V1** | device `11111111-1111-4111-8111-111111111111`; key `22222222-2222-4222-8222-222222222222`; client `33333333-3333-4333-8333-333333333333`; `policy_tampered`; `2026-11-08T12:00:00Z`; `degraded`; version 7 | `{"kind":"policy_hash_mismatch","layer":"vpn"}` | `dbb7e71d3c2575c31ebf0462acaa29b84ace7de3d1114647e6d5b641e7bd3b93` | `4ce2e96b39877a1970c8cbbb713635feeba2a75359cd6c5499d61dd1a71821c2` |
| **V2** | device `44444444-4444-4444-8444-444444444444`; key `55555555-5555-4555-8555-555555555555`; client `66666666-6666-4666-8666-666666666666`; `filtering_unavailable`; `2026-11-08T12:05:00Z`; `protected`; version 3 | `{}` | `44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a` | `06ead3b56ce8ec740a0bb792d87d10e2a2f803eec75e876ae0ee2922c7e5d5f0` |
| **V3** | device `77777777-7777-4777-8777-777777777777`; key `88888888-8888-4888-8888-888888888888`; client `99999999-9999-4999-8999-999999999999`; `protection_disabled`; `2026-11-08T12:10:00Z`; `disabled`; version 0 | `{"error_code":"user_toggle"}` | `303f4dbf14bf7a766758b12f2bfd5f58c0a6ceb5dc704349daef318053da1c49` | `c290f87d95f8fec75a0a792a606734100c8c0015e3c4593713176767936a7bbc` |

V1 canonical bytes (242 bytes):

```
guardrail-event-v1
11111111-1111-4111-8111-111111111111
22222222-2222-4222-8222-222222222222
33333333-3333-4333-8333-333333333333
policy_tampered
2026-11-08T12:00:00Z
degraded
7
dbb7e71d3c2575c31ebf0462acaa29b84ace7de3d1114647e6d5b641e7bd3b93
```

V2 canonical bytes (249 bytes):

```
guardrail-event-v1
44444444-4444-4444-8444-444444444444
55555555-5555-4555-8555-555555555555
66666666-6666-4666-8666-666666666666
filtering_unavailable
2026-11-08T12:05:00Z
protected
3
44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a
```

V3 canonical bytes (246 bytes):

```
guardrail-event-v1
77777777-7777-4777-8777-777777777777
88888888-8888-4888-8888-888888888888
99999999-9999-4999-8999-999999999999
protection_disabled
2026-11-08T12:10:00Z
disabled
0
303f4dbf14bf7a766758b12f2bfd5f58c0a6ceb5dc704349daef318053da1c49
```

Canonicalization is testable independently of the implementation: the test suite recalculates
the metadata JSON, canonical bytes, and both digests without importing the production encoder,
then compares them with these expected values and with the encoder output. Cross-platform byte
production remains **REQUIRES VALIDATION** under ADR-0004.

### 3.4 Event identity semantics (Q-78, replay precision)

| Case | Behaviour | Response |
|---|---|---|
| Same `client_event_id` + same payload digest | Idempotent duplicate: no insert, no enqueue, no state change | **200** `{event_id, duplicate: true, notification_enqueued: false}` |
| Same ID + different digest | Explicit conflict; never update | **409** `event_conflict` |
| Concurrent duplicates (same bytes) | Unique `(device_id, client_event_id)` adjudicates; loser reads digest, returns duplicate | 200 duplicate |
| Concurrent same ID, different bytes | One insert wins; loser's digest differs → conflict | 409 |
| Invalid or revoked signing key | Reject before idempotency; no event/outbox row | **401** `invalid_signature` |
| Replay of an accepted event (same ID/digest, later) | Duplicate; timestamp window not re-applied to a proven duplicate | **200** duplicate |
| New ID, expired timestamp | Reject on timestamp | **409** `timestamp_out_of_window` |
| New ID, identical content | A new event by ID; notification dedup may suppress the alert | **200**, possibly no notification |
| Stored digest missing | Impossible after M7-DB-3; if a pre-M7 row exists, treat as conflict | **409** |

Only an **identical previously accepted event** is an idempotent duplicate. A cryptographically
valid but re-signed copy with a new ID is a new event, not a duplicate.

Durable storage: `uq_protection_events_client (device_id, client_event_id)` plus
`payload_digest BYTEA NOT NULL CHECK (octet_length = 32)`. Insert is
`ON CONFLICT ... DO NOTHING RETURNING id, payload_digest`; on no row, compare with
`hmac.compare_digest`. Event, outbox, and status share one transaction.

### 3.5 Heartbeat state alerts and durability

At `HeartbeatService.accept`, previous and accepted states are both available. If they differ:

- set `devices.state_changed_at = now()` in the same UPDATE as the state;
- enqueue eligible alerts in the same transaction.

Atomicity means a failed enqueue rolls back the state change, so a retry re-detects the
transition. No worker is needed for this enqueue. `state_changed_at` is a single current-state
timestamp, overwritten on each change; it cannot reconstruct history (Q-73).

### 3.6 Stale/offline alert at 900 seconds

The sweep flips at warn (600 s) and never re-selects the row. M7 queries **current state**:

```sql
SELECT d.id, d.last_heartbeat_at
FROM devices AS d
WHERE d.revoked_at IS NULL
  AND d.protection_state = 'OFFLINE_OR_UNREACHABLE'
  AND COALESCE(d.last_heartbeat_at, d.created_at)
      < now() - make_interval(secs => :alert_after)   -- 900
ORDER BY COALESCE(d.last_heartbeat_at, d.created_at)
LIMIT :batch
```

State-based selection catches up after worker/backend outage and does not depend on remembering a
transition. Contact-scoped dedup makes repeated runs idempotent. No device row lock or rewrite is
needed. If the device reports before handoff, the alert is obsolete and is suppressed (§3.9).

### 3.7 Invitation flow

Owner creates a pending contact with a 32-random-byte token; only its SHA-256 hash is stored
(72 h expiry; normalized duplicate key; original address preserved). The worker needs the raw
token to build the one permitted link, so an authenticated-encrypted (AES-256-GCM) copy is stored
on the outbox under a dedicated key, bound to `invitation:<contact_id>`. It is never stored or
logged in plaintext and is cleared on acceptance, decline, revocation, removal, suppression,
delivery completion, or expiry. The contact opens a minimal consent page (no state/event read)
and `POST`s the token plus per-class consents. Acceptance clears the invitation hash and records
`consent_timestamp`; it also creates the contact's random hashed unsubscribe token. `GET` never
accepts (mail scanners prefetch links).

### 3.8 Handoff boundary and consent race (Q-76, no lock across SMTP)

| Step | Transaction | What is held |
|---|---|---|
| 1. Claim | Short: `FOR UPDATE SKIP LOCKED`, set `retrying`, lease, attempt+1; commit | Row lock only during claim |
| 2. Gate + handoff marker | Short: lock contact row, re-check consent/account pause/device/class/obsolete, then set `status='handed_off'`, `handoff_token`, `handoff_started_at`; commit | Contact lock only inside this short transaction |
| 3. SMTP call | **No transaction, no lock**; `smtplib` in a thread with timeout | None |
| 4. Settle | Short: `UPDATE ... WHERE id AND handoff_token` → `sent`/`retrying`/`dead`; commit | Row lock during settle |

- **Withdrawal/removal** locks the contact row and deletes `pending`/`retrying` rows. If it commits
  before step 2, the gate sees revoked/deleted and aborts. If step 2 committed first, the handoff
  is durable and the message cannot be recalled.
- **Deletion** removes the contact and PII; no gate can mark a new handoff afterwards. An already
  handed-off call may still complete.
- **Narrow race, documented:** a withdrawal that commits after the handoff marker but before the
  SMTP call returns cannot recall the message. This is the accepted cost of not holding a lock
  across network I/O.
- **Preference/account-pause changes** apply immediately until the handoff marker; after it, the
  send is in flight.
- **Crash recovery:** `handed_off` rows older than the handoff timeout are returned to `retrying`
  while attempts remain, else `dead` (`handoff_unconfirmed`). This can duplicate one email; it is
  explicit, not hidden. Token fencing prevents a stale worker from settling a re-claimed row.

### 3.9 Obsolete suppression at the final gate

Before the handoff marker, the gate compares the row to current truth and deletes/settles obsolete
rows:

| Class | Obsolete when |
|---|---|
| `offline` | State ≠ `OFFLINE_OR_UNREACHABLE`, heartbeat age < 900 s, or device revoked |
| `disabled` | State ≠ `DISABLED`, or device revoked |
| `tampered` | Device revoked, or older than 24 h |
| `filtering_unavailable` | Device revoked, or newer heartbeat reports `PROTECTED` |
| `recovery` | State ≠ `PROTECTED` |
| `invitation` | Contact not pending, token expired, or contact removed |

No obsolete notification is handed off. The event row, if any, is retained as a fact.

---

## 4. Eligibility, enum, and templates

### 4.1 Closed event enum (Q-56)

| Wire token | Internal | Server severity | Notification class | Default |
|---|---|---|---|---|
| `protection_disabled` | `PROTECTION_DISABLED` | warning | disabled | On; either side can opt out (review C1) |
| `vpn_disconnected` | `VPN_DISCONNECTED` | info | none | No notification |
| `filtering_unavailable` | `FILTERING_UNAVAILABLE` | warning | filtering | Off |
| `policy_tampered` | `POLICY_TAMPERED` | critical | tampered | On, with evidence |
| `protection_restored` | `PROTECTION_RESTORED` | info | recovery | Off; opt-in |

The client sends no severity and cannot select eligibility. `policy_tampered` without the required
evidence is downgraded to `filtering_unavailable` and logged, not sent as a tamper alert. Evidence
keys are allowlisted per type (`kind`, `layer`, `error_code`); unknown keys are refused.

### 4.2 Eligibility matrix

| Trigger | Source | Eligible | Default | Gate | Anchor | Window |
|---|---|---|---|---|---|---|
| `OFFLINE_OR_UNREACHABLE` | Current-state query | Yes | On after consent | Age ≥ 900 s | `last_heartbeat_at`/`created_at` | 6 h |
| `DISABLED` | Heartbeat transition | Yes | Off; both sides | Transition | `state_changed_at` | 24 h |
| `POLICY_TAMPERED` | Signed event + evidence | Yes | On | Evidence present | `event_timestamp` | 1 h |
| `FILTERING_UNAVAILABLE` | Signed event | Yes | Off | Accepted event | `event_timestamp` | 6 h |
| `PROTECTED` recovery | Heartbeat transition | Yes | Off; opt-in | From offline/degraded/disabled | `state_changed_at` | 6 h |
| `DEGRADED` (VPN/drift) | Heartbeat/sweep | No | — | Flap prevention | — | — |
| `UNVERIFIED` | Heartbeat | No | — | Boot state | — | — |
| Replay/conflict/signature failure | Server | **Never** | — | Security signal only | — | — |
| Device revocation | Account action | **Never** | — | ADR-0014 | — | — |
| Contact lifecycle | Account action | Invitation only | — | Consent | — | — |

Unknown/unverified contacts are excluded at enqueue and at the gate.

### 4.3 Fixed templates

| Class | Text | Notes |
|---|---|---|
| `offline` | “Guardrail: we have not received a recent report from a device you are listed as a trusted contact for. The device may be off, offline, or the app may have been closed. This does not confirm that protection was removed.” | Cause unknown |
| `disabled` | “Guardrail: protection was turned off on a device you are listed as a trusted contact for.” | Factual |
| `tampered` | “Guardrail: a device reported a protection integrity problem.” | No details |
| `filtering_unavailable` | “Guardrail: a device reported that protection is not fully active.” | — |
| `recovery` | “Guardrail: the device is reporting protection again.” | Opt-in |
| `invitation` | “<inviter email> has invited you to be a trusted contact in Guardrail. Open this link to review and accept.” | Only link-bearing template |

No device label, name, domain, URL (except invitation/withdrawal), title, query, history, category,
or explicit-content detail appears in any template or payload.

---

## 5. Contacts, consent, and preferences

### 5.1 Lifecycle and owner-only management

Owner-authenticated: list, invite, revoke, remove, preferences. Cross-account access is an
indistinguishable 404. There is **no contact account, contact session, contact list, or contact
read of state/events**. Token-authenticated actions are limited to accept, decline, and withdraw.

```
              invite (owner)                accept (token POST + consents)
  (none) ─────────────────────► pending ─────────────────────────────► accepted
                                  │ │                                    │
                                  │ └── decline ──► revoked             ├── owner revoke ─► revoked
                                  └── expire ───► pending (token dead)  ├── contact withdraw ─► revoked
                                                                        └── owner remove ──► deleted
```

| Action | Data | Delivery |
|---|---|---|
| Invite | pending, token hash + 72 h, normalized key, invitation row | One invitation |
| Re-invite | Rotate token/expiry; new dedup key | One new invitation |
| Accept | accepted, `consent_timestamp`, token cleared, consents stored | Enables permitted classes |
| Decline | revoked, `revoked_at`, token cleared | Queued rows deleted |
| Owner revoke | revoked, `revoked_at` | Queued rows deleted under short lock |
| Contact withdraw | Random hashed unsubscribe token → revoked | Queued rows deleted; in-flight cannot be recalled |
| Owner remove | Hard delete; CASCADE outbox | PII gone; no future handoff |
| Account deletion | Users CASCADE → contacts/outbox | PII gone; no future handoff |

Send invariant: accepted + consent + not revoked + account active/not paused + device active +
both-side class permission. Checked at enqueue and at the gate.

### 5.2 Token and inviter identity

32 bytes, base64url; SHA-256 stored, unique; single use; 72 h; rate limited; never logged or
returned to the owner. Invitation is the only message naming the inviter (account email). Alerts
never do (Q-71).

### 5.3 Duplicate normalization (Q-71, Q-79)

- `contact_email` preserves the original delivery address (trimmed only for surrounding
  whitespace).
- `contact_email_normalized` = trim + lowercase, used for duplicate detection and
  `UNIQUE (user_id, contact_email_normalized)`.
- Same account re-invite → 409. Cross-account same address is allowed; consents are independent;
  no contact merge, consent transfer, or existence disclosure.

### 5.4 Preferences (Q-55, Q-75, Q-77)

| Scope | Storage | Default |
|---|---|---|
| Account pause | `users.notifications_paused` (M7-DB-5) | false |
| Contact consent | `contact_consents` JSONB (M7-DB-4) | offline true, tampered true, filtering false, disabled true, recovery false |
| Owner permission | `owner_permissions` JSONB (M7-DB-4) | same defaults |

A class requires **both** true. `disabled` is on by default (review C1): the owner turning
protection off cleanly is exactly what a trusted contact is there to hear about, so either side can
still opt out, but neither has to opt in. The default applies to contacts invited after the change;
existing rows keep the value they stored. The contact sets consents at acceptance; owner permissions are editable. Later per-class contact changes
without an account are **DEFERRED**; the contact can withdraw all consent via the signed link.
Changes apply immediately to rows not yet handed off; after the handoff marker they cannot recall
the message (Q-75). Account pause is checked at the same gate (Q-77). Unknown/unverified contacts
are never sent.

---

## 6. SMTP adapter and worker design


### 5.5 Relationship notices (review H1)

An accepted email contact receives one fixed notice (kind `relationship_notice`, class
`relationship`) when the owner:

| Reason | Trigger |
|---|---|
| `device_revoked` | revokes a device (`DELETE /devices/{id}`) |
| `notifications_paused` | turns the account pause on (false → true only) |
| `contact_revoked` | revokes that accepted contact |
| `contact_removed` | removes that accepted contact |

These notices are not alerts: the account pause, per-class consent and quotas do not apply, and
there is no unsubscribe link. A pending invitee is never told. The outbox row stores no
`contact_id` (the owner and contact ids live in the payload), so a hard delete of the contact does
not cascade the removal notice away. The dedup key covers contact, reason, subject and a 24-hour
bucket, so repeated pause toggles send one notice a day. At the gate a device or pause notice is
dropped if the contact has since left the relationship; a removal notice is always sent. The lock
order at the gate is contact → account → outbox, the same as the alert path. Not covered yet: a
re-authentication or delay on these owner actions, and a notice when the owner narrows a contact's
permissions.

### 6.1 Provider and isolation

Email only, via operator-configured SMTP. `smtplib` runs only through
`asyncio.to_thread` on a bounded `ThreadPoolExecutor(max_workers=5)` guarded by
`asyncio.Semaphore(5)`; it never runs on the ARQ event loop. Timeouts: connect ≤ 5 s, socket 10 s,
overall await 15 s. A thread cannot be force-killed; if the await is cancelled, the socket timeout
bounds it and the lease prevents immediate re-send. The sweep, API, and Redis operations remain
responsive.

### 6.2 Statuses and honest semantics (Q-66)

| Status | Meaning |
|---|---|
| `pending` | Queued, not attempted |
| `retrying` | Attempted/failed retryable, scheduled |
| `handed_off` | Provider handoff marker committed; outcome unknown |
| `sent` | SMTP relay accepted (2xx) |
| `dead` | Terminal failure, attempts exhausted, or unconfirmed handoff |

`delivered_at` is never populated. No status or UI string means “delivered”. `sent` is
“accepted by the relay”. A crash after handoff can duplicate one email; that is stated.

### 6.3 Error classes, retries, breaker

| Condition | Class | Action |
|---|---|---|
| Timeout, connection refused/reset, DNS, SMTP 421/450/451/452 | Transient | Backoff, bounded attempts |
| SMTP 550/551/553/554, invalid recipient, data rejection | Permanent | `dead` |
| Auth failure 535 / missing credentials | Configuration | Keep `retrying`, open breaker, alert operator; do not dead-letter |
| ≥ 10 consecutive infrastructure failures | Breaker | Stop run 5 min; rows keep leases |
| Attempt budget (5) | — | `dead` |

Backoff 60 s × 2^(attempt−1), ±20 % jitter, cap 1 h, database time. Claims 50 per run, 30 s
cadence (≤ 100/min), concurrency 5. Logs: contact-id digest, class, attempt, error code only; no
address, body, token, credential, or SMTP host secret.

### 6.4 Shutdown and recovery

Stop claiming, await in-flight sends ≤ 15 s, dispose the engine. Leases expire; `handed_off` rows
older than the handoff timeout return to `retrying` while attempts remain, else `dead`
(`handoff_unconfirmed`). No in-memory state is required for correctness.

### 6.5 Bounces and cleanup (DEFERRED)

Automated DSN/bounce processing, address suppression, and cleanup jobs are deferred. Dead rows
surface to the owner; SMTP acceptance is not a claim that the mailbox exists.

---

## 7. Outbox integrity and durable protection

### 7.1 Kinds and constraints (Q-54)

| Kind | `event_id` | `device_id` | `contact_id` |
|---|---|---|---|
| `event_alert` | NOT NULL | NOT NULL | NOT NULL |
| `device_alert` | NULL | NOT NULL | NOT NULL |
| `invitation` | NULL | NULL | NOT NULL |

CHECK:

```sql
CHECK (
  (kind = 'event_alert'
     AND event_id IS NOT NULL AND device_id IS NOT NULL AND contact_id IS NOT NULL)
  OR (kind = 'device_alert'
     AND event_id IS NULL AND device_id IS NOT NULL AND contact_id IS NOT NULL)
  OR (kind = 'invitation'
     AND event_id IS NULL AND device_id IS NULL AND contact_id IS NOT NULL)
)
```

**Event/device equality is database-enforced:**

- add `UNIQUE (id, device_id)` on `protection_events`;
- outbox `FOREIGN KEY (event_id, device_id) REFERENCES protection_events (id, device_id)
  ON DELETE CASCADE`;
- keep a separate `device_id` FK for `device_alert` rows (where `event_id` is NULL and the
  composite FK is not checked under MATCH SIMPLE).

This makes an event-linked row disagreeing about its device impossible. Contact/device same-owner
equality is application-enforced and tested (a cross-table constraint would require a larger
relationship; not added).

### 7.2 Durable dedup and cooldowns (Q-60)

```
alert:      sha256(kind | contact_id | device_id | class | anchor_bucket)
invitation: sha256(kind | contact_id | invite_token_hash)
```

Anchors are stored timestamps: `last_heartbeat_at` (offline), `state_changed_at`
(disabled/recovery), `event_timestamp` (tamper/filtering). Stable across retries, Redis loss, and
worker restarts. `INSERT ... ON CONFLICT (dedup_key) DO NOTHING` is the adjudicator. The key is
contact-scoped; the old “one alert per device/type/window” comment is superseded (C34).

### 7.3 Durable flood caps (Q-69)

Redis may pre-check, but PostgreSQL is authoritative:

- `notification_quotas(scope, scope_id, window_start, count)` with
  `PRIMARY KEY (scope, scope_id, window_start)` (M7-DB-7);
- atomic `INSERT ... ON CONFLICT DO UPDATE SET count = count + 1 WHERE count < :limit RETURNING`;
- scopes: account/day, device/day, contact/day, invitation-account/hour;
- advisory transaction lock on the quota key serializes races;
- quotas survive Redis loss, worker restarts, and outbox row deletion.

Proposed caps: account 20/day, device 10/day, contact 4/day, invitations 10/hour, contacts 5/account.
Event submission limits remain Redis fail-open (not a notification flood cap); event idempotency is
database-enforced.

### 7.4 Enqueue and status truth

Rows are enqueued in the same transaction as the event/state/contact change, minimal payload
(`class`, `anchor`), email channel only. No queue-equals-delivery claim: queued, handed off, relay
accepted, retrying, and dead are distinct.

---

## 8. Worker scheduling

| Property | Design |
|---|---|
| Scheduling | ARQ cron `deliver_notifications` every 30 s, separate from the one-minute sweep |
| Claim | `FOR UPDATE SKIP LOCKED`, batch 50, set `retrying`, lease, attempt+1; short commit |
| Gate + handoff | Short transaction: contact lock, re-check, obsolete suppression, set `handed_off` + token; commit |
| SMTP | Thread offload only; no DB lock/tx |
| Settle | Short, token-fenced `sent`/`retrying`/`dead` |
| Lease | 60 s claim; handoff timeout 10 min; recovery requeues while attempts remain |
| Drain | ≤ 50 per 30 s run; claim order prioritizes `policy_tampered`, then offline, then disabled, recovery, invitation |
| Obsolete | Deleted/settled before handoff |
| Recovery storm | Recovery alerts only on transition, opt-in, cooldown; missed recoveries are not replayed |
| Shutdown | Stop claim, await in-flight ≤ 15 s, rely on leases |

Priority ordering uses the payload class (`payload_json->>'class'`) at Phase 1 scale; revisit with
`EXPLAIN` if the queue grows (Q-41).

---

## 9. Privacy and minimum disclosure

No browsing content, domains, URLs, titles, queries, history, categories, explicit details, or
device labels. Plain text, no HTML, no pixels, no shorteners, no redirects. One recipient per
message, no CC/BCC. Owner-only contact management; no contact read surface. Inviter identity only
in invitations. Logs contain contact-id digests and error classes only. `recipient` is the only
delivery PII and is removed with the contact/account. The SMTP provider necessarily sees the
recipient address and product name; that residual is disclosed.

---

## 10. API proposals

| Method | Path | Auth | Success | Errors |
|---|---|---|---|---|
| `POST` | `/protection/events` | Bearer + signature | 200 `{event_id, duplicate, notification_enqueued}` | 401, 403, 404, 409 conflict/timestamp, 422, 429 |
| `GET` | `/accountability/contacts` | Owner | 200 list | 401, 403 |
| `POST` | `/accountability/contacts` | Owner | 201 `{contact_id, status, expires_at}` | 409 own duplicate, 422, 429 |
| `DELETE` | `/accountability/contacts/{id}` | Owner | 204 hard delete | 404 |
| `POST` | `/accountability/contacts/{id}/revoke` | Owner | 204 suspend | 404 |
| `POST` | `/accountability/contacts/{id}/accept` | Token | 200 accepted | 400/410 generic, 429 |
| `POST` | `/accountability/contacts/{id}/decline` | Token | 204 | 400/410, 429 |
| `POST` | `/accountability/unsubscribe` | Random hashed token | 204 | 400/410, 429 |
| `GET` | `/notifications/preferences` | Owner | 200 `{paused, contacts}` | 401, 403 |
| `PUT` | `/notifications/preferences` | Owner | 200 | 404 contact, 422 |
| `GET` | `/notifications/delivery-status` | Owner | 200 statuses | 401, 403 |

Delivery status returns `{contact_id, class, status, attempts, created_at, last_error_code}`; no
recipient, body, or provider identifier. Status values are pending/retrying/handed_off/sent/dead
with the meanings in §6.2.

Event request uses the closed wire enum and `evidence`; no `severity`. Accept body carries the
token and per-class consents. Error ordering: schema → bearer → account → ownership → revocation →
limit → key → signature → timestamp → identity. Database unavailable is 503.

---

## 11. Schema and migration sequence

All migrations below are **design-closed** by the matrix and **not authorized to execute**. No
migration was written or run. Head remains `f3a91b7c2d84`.

### 11.1 M7-DB-1 — outbox kinds, references, integrity (Q-54)

- `event_id` nullable; add `kind VARCHAR(32) NOT NULL`; `device_id UUID NULL` FK devices CASCADE;
  `contact_id UUID NOT NULL` FK contacts CASCADE; kind check from §7.1.
- `UNIQUE (id, device_id)` on `protection_events`; composite FK
  `(event_id, device_id)` → `protection_events(id, device_id)` CASCADE; drop the old single
  `event_id` FK.
- Indexes on `contact_id`, `device_id`.
- Precondition: outbox empty (true today); fail loudly otherwise.
- Downgrade: delete non-`event_alert` rows and restore single FK/`event_id NOT NULL`; documented
  data loss. **Execution not authorized.**

### 11.2 M7-DB-2 — handoff boundary (Q-76)

- Add `handoff_started_at TIMESTAMPTZ NULL`, `handoff_token UUID NULL`.
- Replace the status CHECK to allow `handed_off` (values: pending, retrying, handed_off, sent,
  dead).
- Partial index `(status, handoff_started_at)` for recovery.
- Downgrade: convert `handed_off` rows to `retrying`/`dead` per policy, drop columns, restore the
  old CHECK. **Execution not authorized.**

### 11.3 M7-DB-3 — event identity digest (Q-78)

- `protection_events.payload_digest BYTEA NOT NULL`,
  `CHECK (octet_length(payload_digest) = 32)`.
- Precondition: events empty (no writer has existed); fail loudly otherwise.
- Downgrade: drop column. **Execution not authorized.**

### 11.4 M7-DB-4 — contact preferences and normalized uniqueness (Q-55, Q-71, Q-79)

- `contact_consents JSONB NOT NULL DEFAULT '{}'`, object CHECK, closed keys in the app.
- `owner_permissions JSONB NOT NULL DEFAULT '{}'`, same.
- `notification_channel VARCHAR(16) NOT NULL DEFAULT 'email'`, CHECK `= 'email'`.
- `contact_email_normalized VARCHAR(320) NOT NULL`; backfill lower(trim(email)); unique
  `(user_id, contact_email_normalized)`. Original `contact_email` retained.
- Downgrade: drop columns/index; consent/normalized data lost. **Execution not authorized.**

### 11.5 M7-DB-5 — account-wide pause (Q-77)

- `users.notifications_paused BOOLEAN NOT NULL DEFAULT false`.
- Downgrade: drop column. **Execution not authorized.**

### 11.6 M7-DB-6 — state-entry timestamp (Q-73)

- `devices.state_changed_at TIMESTAMPTZ NULL`; backfill
  `COALESCE(last_heartbeat_at, created_at)`; set on every state change.
- Current-state metadata only; no history, no M9 substitute.
- Downgrade: drop column. **Execution not authorized.**

### 11.7 M7-DB-7 — durable notification quotas (Q-69)

- `notification_quotas(scope VARCHAR(16), scope_id UUID, window_start TIMESTAMPTZ, count INTEGER,
  PRIMARY KEY (scope, scope_id, window_start))`, count ≥ 0.
- No recipient PII; scope IDs only. Cleanup deferred.
- Downgrade: drop table (quota history lost). **Execution not authorized.**

### 11.8 M7-DB-8 — random contact tokens and encrypted worker material

Security closure for the deterministic-token deviation:

- `notification_outbox.token_ciphertext TEXT NULL` holds an AES-256-GCM envelope for the raw
  invitation token, bound to `invitation:<contact_id>`.
- `accountability_contacts` adds `unsubscribe_token_hash VARCHAR(64) UNIQUE NULL`,
  `unsubscribe_token_expires_at TIMESTAMPTZ NULL`, and
  `unsubscribe_token_ciphertext TEXT NULL`, bound to `unsubscribe:<contact_id>`.
- Raw tokens are 32 random bytes; only hashes verify them. The dedicated key is
  `CONTACT_TOKEN_ENCRYPTION_KEY`, never `JWT_SECRET`; previous keys support rotation.
- Pending invitations from the earlier deterministic scheme are invalidated because their raw
  token cannot be recovered. M7 has not been deployed, so no production data is affected.
- Downgrade drops the four columns; encrypted material is discarded. **Execution not authorized
  beyond local dev/test.**

### 11.9 Withdrawn

**Revision 2's optional delivery-evidence migration is withdrawn.** No `accepted_at` or
`provider_message_id` columns are added; Q-66 does not approve them. `delivered_at` stays NULL.

### 11.10 Sequence

`f3a91b7c2d84` → DB-1 → DB-2 → DB-3 → DB-4 → DB-5 → DB-6 → DB-7 → DB-8. Each requires separate
migration execution authorization and a local upgrade → downgrade → upgrade round-trip with
`alembic check`. No production migration.

---

## 12. Failure handling

| Failure | API | Worker | Outcome | Never |
|---|---|---|---|---|
| PostgreSQL down | 503 | Job errors | No new events/alerts; filtering local | Map to 4xx |
| Redis down | Limits fail open; durable caps/quota in PG | No wake-up; outbox intact | Delayed, not lost | Rely on Redis for critical caps |
| SMTP down | Enqueue unaffected | Transient/retry, breaker | Delayed; invitation valid until expiry | Retry forever |
| SMTP auth failure | — | Breaker, operator alert, rows retrying | No dead-letter storm | Log credentials |
| Permanent rejection | — | `dead` | Owner sees status | Log address |
| Crash after handoff | — | Lease recovery → retry or dead | Possible duplicate | Claim exactly-once |
| Crash during gate | — | Short tx rolls back | No marker; safe retry | Leave lock held |
| Account paused/deleted | 403 | Gate refuses | No mail | Send from stale rows |
| Withdrawal after marker | — | Cannot recall | One in-flight message possible | Promise recall |
| Event after newer heartbeat | 200 | Suppressed as obsolete | Stored, no alert | Alert stale state |
| Clock skew | Timestamp rejected | DB time for leases | Retry later | Worker clock |

---

## 13. Abuse prevention

| Control | Default | Durability |
|---|---|---|
| Invitations | 10/hour/account | PG quota |
| Contacts | 5/account | Service + unique |
| Notifications | account 20/day, device 10/day, contact 4/day | PG quota |
| Cooldowns | 1 h tamper, 6 h offline/filtering/recovery, 24 h disabled | PG dedup key |
| Attempts | 5 | Outbox row |
| Payload | ≤ 4 KB rendered; metadata ≤ 2 KB | Schema |
| Event submissions | 20/min/device | Redis fail-open (idempotency remains PG) |
| Address input | Syntax/length only; no MX/SMTP probing | Schema |

No user-controlled text, subject, recipient, or from-address. No inbound email processing, so no
mail loops. Generic token errors. Provider credentials only from the environment.

---

## 14. Retention and deletion (Q-68)

No cleanup job is implemented. Current retention config is `None` (“not configured”, not “keep
forever”). These are conservative proposals.

| Data | Proposal | Treatment |
|---|---|---|
| Invitation token hash | 72 h expiry; cleared on accept/decline | Deleted/cleared |
| Pending contact, never accepted | Retain 30 days after expiry, then delete (future job) | Delete PII |
| Outbox `pending`/`retrying` | 7 days maximum, then `dead` (future job) | Retain row; no resend |
| Outbox `handed_off` | Recover after 10 min; attempts exhausted → `dead` | Retain row |
| Outbox `sent` | 30 days | Delete row (recipient PII) |
| Outbox `dead` | Redact `recipient` immediately to `redacted@invalid`; delete after 90 days | Anonymize, then delete |
| Provider message IDs | **Not stored** (no delivery-evidence columns) | None |
| Notification quotas | Rolling windows; prune older than 30 days later | UUID only |
| Contact deletion | Immediate hard delete; CASCADE queued/dead rows | PII removed |
| Account deletion | Immediate; users CASCADE contacts/outbox | PII removed |
| Logs | No address/body/token; contact digest only | No PII |

Deletion suppresses pending notifications and prevents future handoffs. An in-flight handed-off
call may complete and cannot be recalled. Dead-letter rows carry no address after redaction and no
body ever.

---

## 15. Testing strategy (described, not written)

| File | Focus |
|---|---|
| `tests/unit/test_event_identity.py` | V1–V3 canonical fixtures, digest, duplicate/conflict matrix |
| `tests/unit/test_notification_dedup.py` | Contact-scoped keys, stable anchors, invitation rotation |
| `tests/unit/test_notification_templates.py` | No URL/domain/label/content; fixed text |
| `tests/unit/test_backoff.py` | Schedule, jitter, cap, dead after 5 |
| `tests/integration/test_events.py` | Pipeline, closed enum, evidence, duplicate/conflict, no state rewrite |
| `tests/integration/test_event_concurrency.py` | Concurrent same/different digest; one row/classification |
| `tests/integration/test_contacts.py` | Invite/accept/decline/revoke/remove/re-invite; normalized duplicates; original address preserved |
| `tests/integration/test_contact_consent.py` | Both-sided disabled, optional defaults, pause, unverified suppression |
| `tests/integration/test_outbox.py` | Kind invariants, composite FK, enqueue atomicity, obsolete suppression |
| `tests/integration/test_outbox_constraints.py` | DB rejects invalid kind/reference and event/device mismatch |
| `tests/integration/test_notification_worker.py` | Fake success/4xx/5xx/timeout/auth, retry, dead, breaker |
| `tests/integration/test_notification_handoff.py` | No transaction/lock across SMTP; handoff token fencing; crash recovery |
| `tests/integration/test_notification_races.py` | Withdrawal before/after marker; deletion prevents future handoff |
| `tests/integration/test_state_alerts.py` | 900 s after warn flip, restart catch-up, recovery cooldown |
| `tests/integration/test_notification_quotas.py` | Durable caps with Redis down; concurrency |
| `tests/security/test_invitation_tokens.py` | Hashed, single use, expiry, no token in responses/logs |
| `tests/security/test_contact_isolation.py` | Cross-account 404; no contact read surface |
| `tests/security/test_notification_privacy.py` | No PII/URL/label in payload, body, logs, dead rows |
| `tests/security/test_notification_abuse.py` | Caps, fail-open warning, no flooding |
| `tests/integration/test_notification_deletion.py` | Queued rows removed; PII gone; no future handoff |
| `tests/integration/test_notification_shutdown.py` | In-flight send, lease recovery, loop responsiveness |
| `tests/contract/test_event_contract.py` | Request/response, error codes, canonical vectors |
| `tests/integration/test_migrations_m7.py` | Upgrade → downgrade → upgrade, `alembic check`, empty preconditions |

Required cases: same ID/same digest → 200 duplicate; same ID/different digest → 409; concurrent
duplicates → one row; invalid/revoked key → 401 and no row; replay after window → duplicate; new
ID/expired timestamp → 409; unknown contact no row; withdrawal before marker suppresses; after
marker cannot recall; deletion prevents future handoff; accepted ≠ delivered; SMTP off-loop;
breaker; handoff crash recovery; offline alert at 900 s despite the 600 s sweep flip; durable caps
with Redis down; no alert storm after restart.

Commands (later; not run):

```bash
uv run pytest tests/integration/test_events.py tests/integration/test_outbox.py -q
uv run pytest tests/integration/test_notification_handoff.py tests/security/test_notification_privacy.py -q
uv run pytest
uv run ruff check .
uv run mypy
DATABASE_URL=postgresql+psycopg://localhost:5432/guardrail_test uv run alembic upgrade head
```

---

## 16. Operations and monitoring

| Signal | Source | Alert |
|---|---|---|
| `outbox_pending` / `outbox_retrying` | SQL | > 100 for 15 min |
| `outbox_handed_off_age_seconds` | SQL | > 10 min |
| `outbox_oldest_pending_age_seconds` | SQL | > 15 min |
| `outbox_dead_total` | SQL | Any increase |
| `notification_failed_total{class,error_class}` | Worker | > 10 % for 15 min |
| `provider_consecutive_failures` | Worker | ≥ 10 |
| `smtp_thread_saturation` | Executor | Queue wait > 5 s |
| `notification_quota_denied_total{scope}` | Enqueue | Sudden rise |
| `delivery_latency_seconds` | Enqueue → sent | p95 > 5 min |
| `event_conflict_total` | API | Sudden rise |

Logs: `notification.enqueued|claimed|handed_off|sent|retrying|dead|suppressed`, with contact
digest, class, attempt, error code only. No address, body, token, credential, or SMTP password.
Runbooks (M13): provider outage, auth failure, dead-letter triage, flood, credential rotation,
deletion verification, backlog drain, handoff recovery.

---

## 17. Security and privacy risks

| Risk | Mitigation | Residual |
|---|---|---|
| Silence framed as tampering | Fixed “cause unknown” copy; evidence-only tamper | Device may be off |
| Alert fatigue | Dedup/cooldowns, opt-in noisy classes | Clustered events |
| Content leak | Fixed templates, minimal payload, allowlisted evidence, tests | Provider sees recipient + product |
| Contact disclosure | Owner-only list, one recipient per message | Compromised owner token |
| Token interception | Hash, single use, expiry, rate limit | Email compromise |
| Scanner auto-accept | POST confirmation only | User clicks without reading |
| Coercion | Disabled alerts on by default with opt-out on either side, withdrawal, no content | Interpersonal dynamics; a contact who receives disabled alerts by default |
| Duplicate delivery | Dedup, lease, fenced handoff, bounded attempts | Crash after handoff |
| In-flight recall | Explicit limitation | One message may arrive |
| Backlog/delay | Durable outbox, bounded drain, oldest-age metric | No SLA |
| SMTP spoofing | Operator SPF/DKIM/DMARC | Deliverability unknown |
| PII in dead letters | Redact recipient at dead; no body | Contact row until deletion |
| Deleted account mail | Cascade + gate re-check | In-flight race |
| Flood after outage | Quotas, dedup, bounded drain, obsolete gate | Legitimate bursts delayed |

---

## 18. Remaining approvals and authorization gates

All product/design questions Q-54–Q-79 are closed. What remains is execution authorization, not
design approval:

| Gate | Status | Who/What |
|---|---|---|
| Implement M7 code/tests | **Not authorized** | Requires a separate explicit implementation instruction |
| Execute M7-DB-1…DB-7 | **Not authorized** | Requires separate migration execution authorization; downgrade data-loss paths are documented |
| Platform validation of canonical event bytes | **REQUIRES VALIDATION** | ADR-0004 hardware validation remains |
| Cleanup/retention job | **DEFERRED** | Separate authorization after Q-68 policy review |
| SMTP operator configuration/credentials | **Not selected** | Operator supplies host/credentials outside the repository |
| Bounce/DSN processing | **DEFERRED** | Separate milestone/authorization |

No destructive or privacy-sensitive migration is marked “executed” or “authorized”; only its
design is closed.

---

## 19. Conflicts and gaps

| # | Issue | Effect |
|---|---|---|
| **C32** | Phase-1 M7/M8/M9 labels vs authorization M7/M9 | Preserved roadmap + re-cut §0.2 |
| **C33** | `outbox.event_id NOT NULL` blocks invitations/server alerts | M7-DB-1 |
| **C34** | Outbox comment implies one alert per device/type/window | Contact-scoped dedup §7.2 |
| **C35** | Architecture claims contact preferences; table has none | M7-DB-4 |
| **C36** | `.env.example` SMTP/invitation names unconsumed | M7 adds approved settings only; drift documented |
| **C37** | No truthful delivery evidence field | `delivered_at` stays NULL; no DB-6 |
| **C38** | No post-acceptance contact credential | Per-class changes deferred; withdrawal only |
| **C39** | Sweep flips at 600 s and never re-selects; 900 s cannot fire from transition | Current-state query §3.6 |
| **C40** | `recipient` plaintext PII | Deletion/cascade; dead-row redaction |
| **C41** | `notification_status` values undefined | `enqueued`/`suppressed`; no migration |
| **C42** | No audit writer until M10 | Invitation/consent actions only logged |
| **C43** | Outbox event CASCADE deletes delivery evidence | Accepted; retention limitation |
| **C44** | No `handed_off` status | M7-DB-2 |
| **C45** | One worker settings/cron | Separate delivery cron |
| **C46** | No payload digest | M7-DB-3 |
| **C47** | No state-entry timestamp | M7-DB-6 |
| **C48** | No account pause | M7-DB-5 |
| **C49** | No kind/device/contact references | M7-DB-1 |
| **C50** | Rev-2 held a lock across SMTP; Q-76 forbids it | Handoff marker §3.8; lock design withdrawn |
| **C51** | Status CHECK lacks `handed_off` | M7-DB-2 |
| **C52** | No normalized email key while preserving original | M7-DB-4 |
| **C53** | No handoff token/lease | M7-DB-2 |
| **C54** | Event/device equality only application-enforced | Composite FK M7-DB-1 |
| **C55** | No durable quota storage | M7-DB-7 |
| **C56** | Rev-2 delivery-evidence columns never approved | Withdrawn §11.8 |
| **C57** | Phase-1 docs not updated for the re-cut | Separate authorized doc change |
| **C58** | SMTP acceptance can be mistaken for delivery | Status semantics §6.2; tests |

### 19.1 Future documentation updates (not performed)

`api-contracts.md`, `security.md`, `decisions.md` (ADR + Q outcomes), `architecture.md`, and
`phase-1-plan.md` label collision. **None was edited.**

---

## 20. Implementation readiness

**Design-ready: yes. Implementation-authorized: no.**

Ready:

- closed event enum and canonical vectors;
- event identity/conflict semantics;
- outbox kinds, CHECK, composite FK, contact-scoped dedup;
- state alert durability and obsolete suppression;
- handoff boundary with no lock across SMTP and documented race;
- SMTP thread isolation, timeouts, error taxonomy, breaker, shutdown;
- preferences, both-sided consent, pause, privacy templates;
- durable quota caps and retention proposal;
- schema sequence and downgrade implications;
- test plan and operations signals.

Not ready / not authorized:

- no migration execution;
- no code/test/worker/adapter implementation;
- ADR-0004 platform validation;
- operator SMTP credentials/configuration;
- retention cleanup job and bounce processing;
- API contract and ADR documentation updates (separate task).

Implementation may begin only after a separate explicit instruction, and migrations only after
separate execution authorization.

---

## 21. What this plan does not claim

- No M7 code, route, worker, adapter, migration, test, or configuration exists; nothing was
  installed, executed, migrated, committed, staged, pushed, deployed, or sent to any provider.
- SMTP is the approved initial path; no live credentials, API, deliverability, or SLA is assumed.
- `sent` means relay acceptance, not delivery; `delivered_at` is never populated.
- A handed-off send cannot be recalled; withdrawal suppresses all rows not yet handed off.
- A missing heartbeat remains ambiguous; no template calls it tampering or intent.
- No browsing content, domain, URL, title, query, history, category, explicit detail, or device
  label is stored or sent.
- Transition history (M9/Q-39) and durable audit (M10) are not implemented; `state_changed_at` is
  current-state metadata only.
- Local filtering continues independently of backend, Redis, SMTP, and worker.
- Q-46 (`adult_content`), the M3 contract, the PDF, and brand kit are untouched.

**Stop point:** final M7 planning revision only. Implementation and migrations remain unauthorized.
