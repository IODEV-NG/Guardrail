# Android M6 Phase 2.1 — Event Timestamp and Offline-Delivery Decision Brief

**Status:** **DECISION REQUIRED — NO EVENT RUNTIME CHANGE AUTHORIZED**
**Date:** 2026-11-21
**Scope:** Proposal and evidence for the event timestamp/offline-delivery decision. No Android or backend code, API, schema, migration, or configuration change was made.
**Related:** [Event reporting architecture](M6-phase2-event-reporting-architecture.md) · [Event queue approval brief](M6-phase2.1-event-queue-approval-brief.md)

---

## 1. Decision required

Should Android events that were never successfully submitted remain deliverable after the backend's ±120-second timestamp window, and if so, how?

The decision must preserve these constraints:

- The event's signature covers its timestamp.
- `(device_id, client_event_id)` identifies the event; a different payload digest for that ID is a conflict.
- A timestamp rewrite cannot preserve the original identity.
- Reusing an ID with different bytes is not an idempotent retry.
- Server validation must not be weakened merely to make a client queue convenient.
- An event is not proof that an email was delivered or read.

**Current recommendation: Option A (strict near-real-time).** If product explicitly requires offline delivery, use Option C (versioned occurrence/reporting timestamps), not a global silent window expansion.

---

## 2. Verified current behavior

### 2.1 Signed identity

The canonical bytes are ASCII, LF-separated, with no trailing newline:

```text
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

The timestamp is part of the signed bytes. `payload_digest` is SHA-256 of those canonical bytes and is stored as a 32-byte event identity. The metadata digest is SHA-256 of canonical allowlisted evidence.

Evidence:

- [`event_signature.py`](../../backend/app/security/event_signature.py)
- [`test_m7_events.py`](../../backend/tests/integration/test_m7_events.py) — three independent canonical vectors and fixed digest.

### 2.2 Backend pipeline

The verified order is:

```text
schema
bearer auth
account status
device ownership
revocation
per-device rate limit
key validity and signature
identity lookup for (device, client_event_id)
timestamp window only for a new identity
event insert + optional outbox in one transaction
```

The timestamp check is:

```text
abs(database_now - signed_timestamp) > heartbeat_clock_skew_seconds  -> 409 timestamp_out_of_window
```

The default allowance is 120 seconds. A new event outside that window is rejected and writes no event or outbox row.

### 2.3 Duplicate behavior after the window

An existing event is classified **before** the timestamp check:

- same `client_event_id` and same canonical digest: `200`, `duplicate:true`, no new row, no new notification;
- same `client_event_id`, different digest: `409 event_conflict`;
- no existing event and stale timestamp: `409 timestamp_out_of_window`.

Therefore:

- an event accepted before the window can be retried safely later;
- an event for which no successful response was received can be retried later;
- an event that was never accepted before the window cannot later become a first submission;
- mutating the timestamp changes the digest, so it cannot be retried as the same event.

Evidence: [`event_service.py`](../../backend/app/services/event_service.py), [`test_m7_events.py`](../../backend/tests/integration/test_m7_events.py) (`test_new_event_outside_timestamp_window_is_refused`).

### 2.4 What is not implemented

- No `occurred_at`/`reported_at` split exists.
- No late-event envelope exists.
- No offline batch endpoint exists.
- No server-issued clock or upload token exists.
- No Android event queue exists.
- No decision has accepted a broader timestamp window.

---

## 3. Options

### Option A — Strict near-real-time event window

**Server behavior**

1. Accept a new event only if the signed `timestamp` is within ±120 seconds of database time.
2. Return `409 timestamp_out_of_window` otherwise.
3. Preserve existing duplicate-before-timestamp behavior for an already accepted identity.
4. Do not accept a re-signed or relabeled version of the event as a duplicate.

**Client behavior**

1. Generate `client_event_id` and signed bytes when the condition is observed.
2. Persist the exact request before the first send.
3. Send immediately when authenticated and connected.
4. Retry the exact bytes after transport/5xx/auth-refresh failures while the first-attempt window remains safe.
5. Once the first-attempt window has elapsed without a request reaching the backend, mark the event `EXPIRED_UNSENT`, purge its payload, and record a local diagnostic count.
6. Continue retrying an event that may already have reached the backend; a duplicate response is success.

**Assessment**

| Criterion | Result |
|---|---|
| Original event identity | Preserved exactly. |
| Signature/digest | Unchanged. |
| Replay/duplicate | Existing semantics unchanged; stale unaccepted events are impossible. |
| Backend API/schema | None. |
| Historical events | Cannot be delivered if never accepted inside the window. |
| Privacy | Strongest: short-lived unsent payloads; no long chronology. |
| Abuse | Strongest: narrow first-submission window; no backdating channel. |
| Android complexity | Low to moderate: queue, expiry state, exact retry. |
| Product consequence | Events created while offline for more than roughly two minutes are not delivered. The app must not imply otherwise. |

**Recommendation:** **A is the safest M6 decision.** It changes no contract and preserves the meaning of the signed timestamp.

---

### Option B — Bounded global late-acceptance window

**Server behavior**

1. Keep `guardrail-event-v1` and the same signed timestamp.
2. Increase the accepted first-submission window from ±120 seconds to an explicitly approved late limit (for example, 24 hours).
3. Apply the same limit to all devices and event types, or a documented subset.
4. Keep duplicate/conflict behavior unchanged.
5. Add rate/volume protection for a late-event burst.

**Client behavior**

1. Persist the signed event exactly as today.
2. Retain a never-transmitted event until the approved late limit.
3. Submit the exact bytes when connectivity and authentication return.
4. Purge after the approved limit.
5. Never rewrite the timestamp or ID.

**Assessment**

| Criterion | Result |
|---|---|
| Original event identity | Preserved exactly. |
| Signature/digest | Unchanged. |
| Replay/duplicate | Exact duplicate behavior preserved; new stale events become acceptable, widening replay/backdating surface. |
| Backend API/schema | No API shape or schema migration; requires validation/configuration change and tests. |
| Historical events | Deliverable only within the approved late limit. |
| Privacy | Longer local retention and wider server acceptance of old metadata. |
| Abuse | Weaker anti-staleness boundary; a device key can submit older asserted events, potentially in bursts. |
| Android complexity | Low: a longer retention timer only. |
| Product consequence | Simpler offline delivery, but the server no longer asserts that events are near-real-time. |

**Assessment:** Technically simple, but **not recommended**. It weakens the single validation boundary without proving that the client was offline, and it changes the meaning of “accepted event” for every client. If this is chosen, the owner must explicitly accept the weaker anti-staleness and abuse properties.

---

### Option C — Versioned occurrence/reporting event contract

**Server behavior**

1. Introduce a versioned event contract (for example, `guardrail-event-v2`) with both:
   - `occurred_at`: when the device observed the condition;
   - `reported_at`: when the device signed/submitted the event.
2. Both fields are signed and covered by the v2 digest.
3. Validate `reported_at` near server time, and bound `occurred_at` by an approved maximum lag and retention.
4. Store both timestamps; keep the v1 route/identity unchanged for compatibility.
5. Apply explicit late-event rate and volume limits.
6. Never silently reinterpret a v1 timestamp as both fields.

**Client behavior**

1. Generate and sign the v2 envelope at observation time when possible.
2. Persist exact v2 bytes.
3. Submit later with the original `occurred_at` and signed `reported_at`.
4. If a v1 event was already transmitted and its outcome is unknown, continue retrying v1 exact bytes rather than upgrading it to v2.
5. Never reuse a v1 `client_event_id` with a v2 digest.
6. Purge after the approved lag/retention bound.

**Assessment**

| Criterion | Result |
|---|---|
| Original event identity | Logical `client_event_id` and occurrence time can be preserved; cryptographic identity necessarily changes to the v2 prefix/digest. |
| Signature/digest | New v2 canonical bytes, new signature, new digest; v1 remains unchanged. |
| Replay/duplicate | v2 needs its own duplicate/conflict rules; cross-version reuse is forbidden. A v1 event already accepted cannot be upgraded. |
| Backend API/schema | New versioned request contract and migration to store both timestamps; dual-version support and tests. |
| Historical events | Deliverable within the approved lag; occurrence time is explicitly client-asserted, not proven. |
| Privacy | Longer local/server retention and a richer event record; higher impact if exposed. |
| Abuse | Broader backfill surface; needs lag bounds, per-device caps, burst controls, and monitoring. |
| Android complexity | High: dual-version handling, two clocks, migration, queue compatibility, more tests. |
| Product consequence | Honest offline delivery with an explicit occurrence/reporting distinction, at the cost of a larger contract change. |

**Assessment:** The only option that preserves an explicit occurrence time for offline events without silently changing v1 semantics. It is a valid **future** design if offline delivery is a required product behavior, but it is not an M6 quick fix and requires a separate approved contract and migration.

---

### Option D — Local-only event record

This is not a server-delivery option. The app records the condition locally, purges it under local retention, and does not claim backend or contact delivery. It is useful only if product decides offline event delivery is not required.

It preserves no server identity because no server event exists, requires no API change, cannot deliver history, and should be represented in the UI as unavailable reporting rather than as queued delivery.

---

## 4. Comparison

| Criterion | A — Strict | B — Wider v1 | C — Versioned v2 |
|---|---|---|---|
| Preserves exact v1 identity | Yes | Yes | No; logical ID/occurrence only |
| Signature/digest change | No | No | Yes |
| Backend API/schema | None | No shape change; validation/config change | API + schema + migration |
| Never-accepted historical event | No | Within late limit | Within lag/retention |
| Already-accepted stale retry | Duplicate | Duplicate | v1 duplicate retained |
| Anti-backdating strength | Strong | Weaker | Explicit but broader |
| Android complexity | Low/medium | Low | High |
| Privacy retention | Shortest | Longer | Longest |
| Recommended | **Yes** | No | Only if offline delivery is required |

---

## 5. Recommendation and consequences

### 5.1 Recommended decision

**Adopt Option A for M6.**

Reasons:

1. It preserves the signed event identity exactly.
2. It does not weaken the server's freshness boundary.
3. It does not require an API, schema, or migration decision.
4. It supports crash/network retry of events that may already have been accepted.
5. It makes the product honest: an event created offline for longer than the window is not reported as delivered.
6. It avoids storing event metadata for days merely to work around a contract mismatch.

### 5.2 Accepted limitations under A

- A user may experience a protection event while offline and later see no corresponding backend event.
- The app must not display “event queued” indefinitely or imply delivery.
- A local event diagnostic may be retained, but it must be bounded, non-network, and not presented as backend evidence.
- If product requires offline event delivery, that is a separate requirement requiring Option C and an approved protocol change.

### 5.3 If the owner selects B

Required written scope must include:

- exact late limit;
- event types affected;
- per-device burst/volume controls;
- revised threat model for stale/backdated events;
- acceptance that the server no longer treats first submission as near-real-time;
- regression tests proving duplicate/conflict behavior and rate limits.

### 5.4 If the owner selects C

Required written scope must include:

- exact v2 field names and canonical bytes;
- version negotiation and dual-route/schema behavior;
- v1/v2 compatibility and cross-version uniqueness rules;
- maximum occurrence lag and retention;
- migration/downgrade plan;
- abuse controls and monitoring;
- Android dual-version queue behavior;
- independent canonical vectors and platform validation.

---

## 6. Decision owner and evidence

| Field | Requirement |
|---|---|
| Decision owner | Product Owner + Backend Architect + Security Lead + Android Tech Lead |
| Required evidence | Written decision naming the option, exact window/limits, affected event types, v1/v2 compatibility, and acceptance of privacy/abuse consequences. |
| Supporting evidence | This brief; event contract; threat model; `test_m7_events.py`; proposed test matrix; retention decision. |
| Approval status | **AWAITING.** This brief is a recommendation, not an approval. |
| Implementation authorization | **None.** A decision on timestamp semantics does not authorize M7 or Android event implementation. |

---

## 7. Acceptance criteria for the chosen option

1. A never-accepted event older than the approved boundary is rejected consistently and cannot be made acceptable by rewriting its timestamp or ID.
2. An exact retry of an accepted event remains a duplicate even after the first-submission boundary.
3. A same-ID/different-digest request remains `409 event_conflict`.
4. The server never treats a re-signed copy as the original event.
5. Client storage and expiry behavior match the chosen option.
6. No queued event is reported as delivered unless the backend returned `200`.
7. No event delivery implies email delivery or read.
8. The chosen option has written owner evidence and a separately authorized implementation scope.

---

## 8. Verdict

**EVENT TIMESTAMP DECISION: NOT READY — OPTIONS PREPARED, NO OWNER DECISION.**

- Current verified behavior is strict near-real-time with idempotent duplicate handling.
- **Option A is recommended.**
- Option B is technically smaller but weakens the freshness boundary.
- Option C is the correct future path only if offline delivery becomes an explicit product requirement.
- No API, schema, queue, or runtime change is authorized by this brief.
