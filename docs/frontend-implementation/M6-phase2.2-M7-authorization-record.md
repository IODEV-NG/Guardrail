# Android M6 Phase 2.2 — M7 Authorization and Documentation Record

**Status:** **M7 AUTHORIZATION NOT ESTABLISHED — DOCUMENTATION RECONCILIATION NOT AUTHORIZED**
**Date:** 2026-11-21
**Scope:** Authorization and documentation decision record only. No M7 code, API, schema, migration, documentation source, Android runtime, deployment, or release change was made.
**Related:** [Phase 2.1 reconciliation proposal](M6-phase2.1-documentation-reconciliation-proposal.md) · [Owner register](M6-phase2.2-owner-decision-register.md)

---

## 1. Verified position

| Fact | Evidence |
|---|---|
| The written M7 plan says implementation is not authorized. | [`docs/m7-plan.md`](../m7-plan.md) status and authorization gate. |
| Backend event, contact, notification, outbox, preference, and delivery code exists. | Backend routes/services/repositories/workers. |
| Backend M7 tests exist. | `backend/tests/integration/test_m7_*.py` and related contact tests. |
| Eight M7 migration files are authored locally through head `c5d8b9e0f1a2`. | Migration graph. |
| No owner authorization record for the implemented M7 scope exists. | No evidence in the repository or approval register. |
| No evidence shows migrations executed in a deployed environment. | No deployment or upgrade evidence. |
| Android has no event DTO, signer, queue, sender, or policy-derived event. | Android source and dependency inspection. |

Code and tests are evidence of behavior. They are **not** authorization. A stale plan is evidence of documentation drift, not permission to treat code as approved.

---

## 2. `M7-AUTH-01` — Is the existing backend M7 implementation formally authorized?

| Field | Record |
|---|---|
| Decision ID | `M7-AUTH-01` |
| Exact decision | Is the existing backend M7 implementation formally authorized, and if so, for what exact scope? |
| Accountable owner | Engineering Owner |
| Required reviewers | Backend Architect + Security Lead; CTO for release impact |
| Current status | **`AWAITING` — FORMAL AUTHORIZATION NOT RECORDED** |
| Written plan status | **“Implementation is not authorized.”** |
| Decision date | **None supplied** |
| Conditions / limitations | **None recorded** |
| Evidence location | **None.** |
| Implementation effect | **None.** Code presence does not authorize Android event reporting, M7 release, or migration execution. |

### 2.1 Options

| Option | Meaning | Consequence |
|---|---|---|
| **A — Record retrospective authorization with exact scope** | Owner identifies the scope and basis on which the existing code/migrations were permitted, or explicitly ratifies them now. | Requires exact commit/migration scope, reviewers, date, conditions, and a remediation plan for anything outside scope. Does not authorize deployment. |
| **B — Authorize prospectively** | Existing work is treated as unapproved prototype; only named future work is authorized. | Requires a disposition for existing code/migrations and a clean implementation gate. |
| **C — Direct remediation** | Owner rejects or quarantines some/all existing M7 work and orders correction. | Backend behavior may need rollback or isolation; no release claim until remediated. |
| **D — Retain unauthorized status** | Plan remains controlling; existing code is not accepted as authorized. | Android event work remains blocked; code must not be deployed or represented as approved. |

No option is selected.

### 2.2 Evidence required

- exact implemented scope: routes, services, schema, migrations, workers, tests;
- authorization basis and date;
- named accountable owner and reviewers;
- whether the authorization is retrospective or prospective;
- conditions, exclusions, and expiry;
- migration execution/deployment status;
- remediation for any code outside the authorized scope;
- explicit statement that authorization does not equal production release.

---

## 3. `M7-RESP-01` — Who accepts responsibility for the discrepancy?

| Field | Record |
|---|---|
| Decision ID | `M7-RESP-01` |
| Exact decision | Who accepts responsibility for the gap between the written plan (“not authorized”) and the implemented backend code/migrations? |
| Accountable role | Engineering Owner |
| Current status | **`UNASSIGNED`** |
| Named individual | **None established** |
| Decision date | **None supplied** |
| Evidence | **None.** |

### 3.1 Options

| Option | Assignment | Required record |
|---|---|---|
| **A** | Engineering Owner accepts accountability and names a remediation owner. | Written acceptance, scope, remediation plan, deadline. |
| **B** | CTO or Security Lead accepts governance ownership. | Written delegation and authority basis. |
| **C** | A joint backend/security review owns the disposition. | Named reviewers, decision authority, record location. |
| **D** | No owner assigned. | M7 remains unresolved; no implied authorization. |

No role has accepted responsibility. The existence of code does not assign accountability.

---

## 4. `M7-DOC-01` — Documentation-only reconciliation

### 4.1 Exact question

Does the owner authorize a documentation-only reconciliation of `docs/m7-plan.md` and `docs/api-contracts.md` to match verified behavior, without authorizing M7 implementation, migration execution, deployment, release, or Android event reporting?

| Field | Record |
|---|---|
| Decision ID | `M7-DOC-01` |
| Accountable owner | Engineering Owner |
| Required reviewers | Backend Architect + Security Lead; Product/legal review for historical label and claims |
| Current status | **`AWAITING`** |
| Decision date | **None supplied** |
| Conditions / limitations | **None recorded** |
| Evidence | **None.** |
| Source-document state | **Unchanged.** |

### 4.2 Options

| Option | Scope | Effect |
|---|---|---|
| **A — Factual corrections only** | Correct route/worker/SMTP/pipeline/test/migration-head statements; no authorization-status change. | Improves accuracy but leaves the code/authorization discrepancy implicit unless separately recorded. |
| **B — Factual corrections plus a non-authorizing status block** | Apply factual corrections and add “code present; authorization not recorded” language. | Recommended documentation path, but still requires owner approval and exact wording. |
| **C — Full reconciliation** | Correct facts and resolve authorization status in the same change. | Requires explicit authorization decision; must not infer approval from code. |
| **D — Defer** | Leave source documents unchanged. | Documentation drift remains; implementation planning must use verified evidence manually. |

No option is selected. Option B is the recommended review path, not an approval.

### 4.3 Correction classification

The Phase 2.1 proposal contains 14 corrections. None has been applied.

| Class | Corrections | Who may approve as documentation work | Authorization effect |
|---|---|---|---|
| Factual only | `D-02`, `D-03`, `D-04`, `D-05`, `D-06`, `D-09`, `D-10`, `D-12` | Documentation owner after Backend Architect/Security review. | None. |
| Factual plus historical-label decision | `D-07` | Documentation owner plus Product/Backend reviewer; preserve the specification extraction. | None; does not create a new event API. |
| Authorization-status decision | `D-01`, `D-08`, `D-11`, `D-13` | Engineering Owner with Backend/Security. | Explicitly non-authorizing; preserves the gate. |
| Cross-reference | `D-14` | Documentation owner. | None. |

**Recommendation:** approve the factual-only set and the non-authorizing status language first; keep any authorization decision separate.

---

## 5. Changes requiring separate implementation or migration authorization

Even if documentation is reconciled, the following remain separately gated:

| Change | Separate authorization required |
|---|---|
| M7 backend runtime changes | Yes — implementation scope. |
| M7 API contract changes | Yes — API approval. |
| M7 schema or migration edits | Yes — schema/migration approval. |
| `alembic upgrade` or any deployed migration | Yes — execution/deployment approval with rollback evidence. |
| M7 deployment/release | Yes — release authorization. |
| Android event DTO/signer/queue/sender | Yes — M7 authorization plus event/storage decisions. |
| Backend policy descriptor or event v2 | Yes — separate APV/event contract decision. |
| Historical M5 notices | `APV-18` remains required. |

The verified local migration head is `c5d8b9e0f1a2`. Correcting stale documentation does not authorize an upgrade, and no migration execution is claimed.

---

## 6. Decision records summary

| ID | Status | Owner | Evidence |
|---|---|---|---|
| `M7-AUTH-01` | `AWAITING` | Engineering Owner | None |
| `M7-RESP-01` | `UNASSIGNED` | Engineering Owner | None |
| `M7-DOC-01` | `AWAITING` | Engineering Owner | None |

No approver, date, condition, or response has been supplied.

---

## 7. Constraints

- Do not modify `docs/m7-plan.md` or `docs/api-contracts.md` in Phase 2.2.
- Do not treat a documentation diff as M7 authorization.
- Do not execute or deploy a migration.
- Do not describe backend code/tests as release authorization.
- Do not claim Android event reporting is authorized.
- Do not erase the original specification or historical M5 text.

---

## 8. Verdict

**M7 AUTHORIZATION: NOT READY — NOT ESTABLISHED, RESPONSIBILITY UNASSIGNED, DOCUMENTATION RECONCILIATION UNAUTHORIZED.**

The existing backend implementation remains code-present but not release-authorized. The written plan’s “not authorized” gate remains controlling until a written owner decision records otherwise.
