# Android M6 Phase 2.1 — Documentation Reconciliation Proposal

**Status:** **PROPOSAL ONLY — SOURCE DOCUMENTS UNCHANGED**
**Date:** 2026-11-21
**Scope:** Compare the implemented backend event/contact/notification/worker behavior with the written documentation and propose precise corrections. No source document, API contract, plan, or authorization record was modified.
**Authority:** This proposal does not authorize M7, migrations, deployment, or Android event reporting.

---

## 1. Rules

1. Code presence is evidence of behavior, not evidence of authorization.
2. A factual correction must not be used to declare M7 approved.
3. An authorization-status change requires an owner decision, not a documentation editor.
4. The original engineering specification and brand guide are untouched.
5. The historical M5 text is not rewritten; `APV-18` remains the gate for supersession notices.
6. Proposed wording is review text, not an applied edit.

---

## 2. Verified implementation evidence

| Area | Evidence |
|---|---|
| Event route | [`protection.py`](../../backend/app/api/v1/protection.py), [`test_health.py`](../../backend/tests/test_health.py) |
| Event schema and canonical identity | [`events.py`](../../backend/app/schemas/events.py), [`event_signature.py`](../../backend/app/security/event_signature.py) |
| Event service and pipeline order | [`event_service.py`](../../backend/app/services/event_service.py) |
| Event persistence/idempotency | [`events.py`](../../backend/app/repositories/events.py), migration `d9e3c4f5a6b7_m7_event_digest.py` |
| Outbox and quotas | migration `b7c1a2d3e4f5_m7_outbox_integrity.py`, `b4c7a8d9e0f1_m7_notification_quotas.py` |
| Contact/preferences/pause | [`accountability.py`](../../backend/app/api/v1/accountability.py), [`notifications.py`](../../backend/app/api/v1/notifications.py) |
| Delivery worker | [`notification_delivery.py`](../../backend/app/services/notification_delivery.py), [`jobs.py`](../../backend/app/workers/jobs.py) |
| Event/outbox/delivery tests | [`test_m7_events.py`](../../backend/tests/integration/test_m7_events.py), [`test_m7_outbox.py`](../../backend/tests/integration/test_m7_outbox.py), [`test_m7_delivery.py`](../../backend/tests/integration/test_m7_delivery.py), [`test_m7_state_alerts.py`](../../backend/tests/integration/test_m7_state_alerts.py) |
| Current migration head | `c5d8b9e0f1a2_m7_contact_token_material.py` |

The verified migration chain is:

```text
d9bf0c2d5a26
  → f3a91b7c2d84 (M6 heartbeat identity)
  → b7c1a2d3e4f5 (M7 outbox integrity)
  → c8d2b3e4f5a6 (M7 handoff boundary)
  → d9e3c4f5a6b7 (M7 event digest)
  → e1f4d5a6b7c8 (M7 contact preferences)
  → f2a5e6b7c8d9 (M7 account pause)
  → a3b6f7c8d9e0 (M7 state changed time)
  → b4c7a8d9e0f1 (M7 notification quotas)
  → c5d8b9e0f1a2 (M7 contact token material; head)
```

No evidence in the repository shows that these migrations were executed in a deployed environment.

---

## 3. Proposed correction list

### D-01 — M7 plan top-level status

**Current documented statement:** “PROPOSED — final planning revision (3). **Implementation is not authorized.**” The same header also preserves revision 4 in its history.

**Verified behavior:** Backend event/contact/notification code and migrations exist in the repository. No owner authorization record for that implementation is present.

**Proposed replacement:** Add a status block:

> **CODE PRESENT — IMPLEMENTATION AUTHORIZATION NOT RECORDED.** Backend code and migrations for the event/contact/outbox/delivery scope exist in the repository. This does not establish that M7 was authorized, executed in a deployed environment, or released. The owner must either record the authorization basis or direct a remediation.

**Correction class:** Authorization-status decision, not a pure copy edit.

**Authorization effect:** Does not authorize M7; makes the unresolved state explicit.

---

### D-02 — M7 plan §1.2 event route

**Current documented statement:** “`/protection/events` is unimplemented; accountability paths are SPEC with INFERRED methods; `/notifications/*` are PROPOSED.”

**Verified behavior:** `POST /api/v1/protection/events` is implemented; both notification preference routes and delivery-status are implemented; the accountability contact routes are implemented. `POST /protection/sync` remains absent.

**Proposed replacement:**

> `POST /protection/events` is implemented with bearer plus device signature. Contact lifecycle, notification preferences, and delivery-status routes are implemented. `POST /protection/sync` remains unimplemented. See `api-contracts.md` and the M6 Phase 2 event architecture.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-03 — M7 plan §1.3 “Absent”

**Current documented statement:** “No event/contact/notification route, service, repository, adapter, outbox writer, worker, tests, or preference storage. `POST /protection/sync` remains absent.”

**Verified behavior:** All of those components exist except `POST /protection/sync`; Android has no event queue or sender.

**Proposed replacement:**

> Event, contact, notification, outbox, preference, delivery worker, and associated tests are present on the backend. `POST /protection/sync` remains absent. Android event capture, durable queue, sender, and policy-derived events are not implemented.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-04 — M7 plan §1.2 worker count

**Current documented statement:** “`WorkerSettings` has one sweep function and one cron; the delivery cron must be separate.”

**Verified behavior:** `WorkerSettings.functions` contains `sweep_stale_devices` and `deliver_notifications`; `cron_jobs` contains both. Delivery runs at seconds `{0, 30}`.

**Proposed replacement:**

> `WorkerSettings` registers the staleness sweep and notification delivery functions. The delivery cron is separate and runs twice per minute. A missed run affects promptness, not durable queue correctness.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-05 — M7 plan §1.2 SMTP statement

**Current documented statement:** “No email library is installed. `smtplib` is the standard-library path; an HTTP provider SDK would require dependency approval.”

**Verified behavior:** A standard-library `smtplib` adapter is implemented; no third-party email SDK is present.

**Proposed replacement:**

> Email delivery uses the Python standard-library SMTP adapter. No third-party email SDK or provider integration is present. Operator SMTP credentials are external configuration.

**Correction class:** Factual clarification.

**Authorization effect:** None.

---

### D-06 — M7 plan event pipeline order

**Current documented statement:** §10 says “schema → bearer → account → ownership → revocation → limit → key → signature → timestamp → identity.”

**Verified behavior:** The service classifies an existing identity before timestamp validation. The actual order is “schema → bearer → account → ownership → revocation → limit → key → signature → identity → timestamp.” This is why a stale exact duplicate returns `200 duplicate:true`.

**Proposed replacement:**

> Pipeline order is schema, bearer auth, account, ownership, revocation, rate limit, key validity, signature, identity classification, then timestamp window for a new identity, then one event/outbox transaction. Identity precedes timestamp so an already accepted exact retry is idempotent even after the window.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-07 — API contract event payload is stale/ambiguous

**Current documented statement:** `api-contracts.md` §4.2 shows:

```json
{
  "device_id": "uuid",
  "event_type": "VPN_DISCONNECTED",
  "occurred_at": "...",
  "protection_state": "DEGRADED",
  "policy_version": 7,
  "detail": {},
  "client_event_id": "uuid",
  "signature": "base64"
}
```

It lists uppercase event types including `PROTECTION_ENABLED`, `DEVICE_OFFLINE`, `DEVICE_REBOOTED`, `APP_REMOVED_OR_UNREACHABLE`, and `PROTECTION_RECOVERED`.

**Verified behavior:** The implemented wire contract uses lowercase tokens, `timestamp` (not `occurred_at`), `evidence` (not `detail`), `key_id`, and five event types: `protection_disabled`, `vpn_disconnected`, `filtering_unavailable`, `policy_tampered`, `protection_restored`. The legacy extracted payload is not the implemented request.

**Proposed replacement:**

> Retain §4.2 as a historical specification extraction with an explicit label: “Not the implemented wire contract.” Add a new “Implemented event contract” subsection with the exact fields, canonical `guardrail-event-v1` bytes, server-derived severity/class, idempotency, and error behavior. Do not delete the specification extraction without a separate PDF review.

**Correction class:** Factual addition plus historical-label decision.

**Authorization effect:** None; it does not authorize a new event API.

---

### D-08 — API contract event implementation status

**Current documented statement:** `POST /protection/events` is marked “Implemented (M7).”

**Verified behavior:** The route exists, but the M7 authorization document says implementation is not authorized. “Implemented” conflates code presence with authorization.

**Proposed replacement:**

> “Code present in repository — M7 implementation authorization not recorded. Contract behavior is documented in the M6 Phase 2 event architecture; do not treat code presence as release authorization.”

**Correction class:** Authorization-status decision.

**Authorization effect:** Explicitly does not authorize M7.

---

### D-09 — API contract notifications status and missing event schema

**Current documented statement:** `api-contracts.md` §3.5 labels notification routes “PROPOSED,” and §3.3 says the event endpoint is implemented but points only to the same section, with no event payload.

**Verified behavior:** `GET/PUT /notifications/preferences` and `GET /notifications/delivery-status` are implemented. Event request/response schema, canonical bytes, and error ordering are implemented and tested.

**Proposed replacement:**

> Mark notification preference and delivery-status routes implemented. Add a dedicated event-contract subsection with the implemented schema. State that `sent` means SMTP relay acceptance, not delivery or read.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-10 — API contract accountability event/alerts routes

**Current documented statement:** §3.4 lists `GET /accountability/events` and `GET /accountability/alerts`.

**Verified behavior:** Those routes are not present in the accountability router. The implemented routes are contacts list/invite/remove/revoke/accept/decline and unsubscribe.

**Proposed replacement:**

> Mark `GET /accountability/events` and `GET /accountability/alerts` as not implemented. The current product has no contact-facing event or alert read surface. Do not infer that contacts can read device state.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-11 — Migration head and “no migration written”

**Current documented statement:** “No migration was written or run. Head remains `f3a91b7c2d84`.” The sequence also starts at `f3a91b7c2d84`.

**Verified behavior:** Eight M7 migration files are present through `c5d8b9e0f1a2`; the graph has one head. There is no evidence of execution in a deployed environment.

**Proposed replacement:**

> M7 migrations have been authored locally through head `c5d8b9e0f1a2`. No deployment or production execution is evidenced or authorized. The migration execution gate remains closed; `alembic heads` must be the source of truth for the current local head.

**Correction class:** Factual plus authorization clarification.

**Authorization effect:** Does not authorize migration execution.

---

### D-12 — M7 plan test files “described, not written”

**Current documented statement:** The testing strategy is “described, not written,” with future file names such as `tests/integration/test_events.py`.

**Verified behavior:** Tests exist under `tests/integration/test_m7_events.py`, `test_m7_outbox.py`, `test_m7_delivery.py`, `test_m7_state_alerts.py`, and related contact tests.

**Proposed replacement:**

> Backend M7 tests are present for event identity, outbox integrity, delivery, state alerts, contacts, and privacy. Their presence is not a pass claim for this planning milestone; execution evidence must still be recorded. Android event tests remain absent.

**Correction class:** Factual.

**Authorization effect:** None.

---

### D-13 — M7 plan “no implementation or migration authorized”

**Current documented statement:** The top status and implementation gate say no implementation or migration is authorized.

**Verified behavior:** Code and migrations exist; no later authorization record is present. This is the central unresolved governance fact.

**Proposed replacement:** Keep the authorization gate text, but add the status from D-01. Do not replace it with “authorized” merely because code exists.

**Correction class:** Authorization decision.

**Authorization effect:** Preserves the gate; does not authorize M7.

---

### D-14 — M6 readiness documentation

**Current documented statement:** [`M6-android-implementation-readiness.md`](M6-android-implementation-readiness.md) already records the event endpoint as implemented and the documentation/authorization drift, with current head `c5d8b9e0f1a2`.

**Verified behavior:** That note is consistent with the repository. No correction is required except links to this Phase 2.1 package.

**Proposed replacement:** No semantic change; optionally add links and retain the distinction between code presence and authorization.

**Correction class:** Cross-reference only.

**Authorization effect:** None.

---

## 4. Correction classes and authorization effect

| Class | IDs | Who may apply it |
|---|---|---|
| Factual documentation correction | D-02, D-03, D-04, D-05, D-06, D-09, D-10, D-12 | Documentation owner after review; no runtime authority. |
| Factual + historical-label decision | D-07 | Documentation owner + product/backend reviewer; must not erase the specification extraction. |
| Authorization-status decision | D-01, D-08, D-11, D-13 | Engineering Owner with the relevant backend/security owner. Code existence is not approval. |
| Cross-reference only | D-14 | Documentation owner. |

No proposed correction changes an approval status in the M5.3 register. No proposed correction authorizes a migration, deployment, Android event implementation, or M7 release.

---

## 5. Migration-head correction

### 5.1 Verified graph

```text
f3a91b7c2d84
  → b7c1a2d3e4f5
  → c8d2b3e4f5a6
  → d9e3c4f5a6b7
  → e1f4d5a6b7c8
  → f2a5e6b7c8d9
  → a3b6f7c8d9e0
  → b4c7a8d9e0f1
  → c5d8b9e0f1a2 (head)
```

### 5.2 Proposed wording

> The local Alembic head is `c5d8b9e0f1a2`. The M7 migration files are authored but not evidenced as executed in any deployed environment. The stale `f3a91b7c2d84` head reference in the M7 plan must not be used for upgrade planning. Migration execution requires separate authorization and an upgrade/downgrade/upgrade verification.

This is a factual correction. It does **not** authorize `alembic upgrade`.

---

## 6. Review decision and owner

| Item | Requirement |
|---|---|
| Document owner | Engineering Owner |
| Factual reviewers | Backend Architect + Security Lead |
| Authorization reviewer | Engineering Owner |
| Required evidence | Approved correction list, exact edited wording, diff review, confirmation that no approval status changed. |
| Current status | **PROPOSAL ONLY — AWAITING REVIEW.** |
| Source document state | Unchanged. |

---

## 7. Verification of this proposal

- Compared source statements with verified route/service/schema/migration/test files.
- Recomputed the migration graph; one head, `c5d8b9e0f1a2`.
- Did not modify `docs/m7-plan.md`, `docs/api-contracts.md`, or any other source document.
- Did not run backend tests or migrations.
- No M7 authorization is claimed.

---

## 8. Verdict

**DOCUMENTATION RECONCILIATION: NOT APPLIED — PROPOSAL READY FOR OWNER REVIEW.**

The corrections distinguish code presence from authorization, identify the stale head, document the implemented event contract, and correct worker/test/route statements without declaring M7 approved.
