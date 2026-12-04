# Android M6 Phase 2.1 — Milestone Review

**Status:** **OWNER-REVIEW PACKAGE COMPLETE — NO DECISIONS MADE; NO RUNTIME CHANGE**
**Date:** 2026-11-21
**Scope:** Decision closure and documentation reconciliation proposals only.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; Android event reporting remains unimplemented; M7 is not authorized.

---

## 1. Outcome

Phase 2.1 converted the remaining Phase 2 blockers into six reviewable owner documents:

1. [Event timestamp decision brief](M6-phase2.1-event-timestamp-decision-brief.md)
2. [Event queue approval brief](M6-phase2.1-event-queue-approval-brief.md)
3. [Documentation reconciliation proposal](M6-phase2.1-documentation-reconciliation-proposal.md)
4. [Policy approval priorities](M6-phase2.1-policy-approval-priorities.md)
5. [Next-step plan](M6-phase2.1-next-step-plan.md)
6. [This milestone review](M6-phase2.1-MILESTONE-REVIEW.md)

Updated: [`android-milestones.md`](android-milestones.md) with the Phase 2.1 status and links.

No source document, approval register, Android/backend code, schema, migration, dependency, database, artifact, key, or configuration was changed.

---

## 2. Decisions prepared

| Decision | Prepared outcome | Status |
|---|---|---|
| Offline event timestamp | Three viable options: strict near-real-time (A), wider v1 window (B), versioned occurrence/reporting contract (C). A recommended. | `AWAITING` owner decision |
| Android queue storage | Room recommended over framework SQLite; SharedPreferences rejected. No dependency or DB added. | `AWAITING` dependency/storage approval |
| Q-6 retention | Bounds proposed; no retention policy or cleanup job approved. | `UNRESOLVED` |
| M7 authorization | Backend implementation differs from the written authorization; corrections proposed, not applied. | `UNRESOLVED` |
| Documentation corrections | Fourteen precise proposals, separated into factual corrections and owner decisions. | `PROPOSAL ONLY` |
| Policy approvals | All 19 remain `AWAITING`; owners, evidence, dependent work, and critical path recorded. | `BLOCKED` |
| Sequencing | Stage 0 decision closure recommended before any event or policy runtime. | `PROPOSED` |

---

## 3. Key findings

### 3.1 Event timestamp

The backend signs the timestamp and makes it part of event identity. A new event outside ±120 seconds receives `409 timestamp_out_of_window`. An already accepted event is classified before the timestamp check, so an exact stale retry remains an idempotent duplicate. A never-accepted event cannot be delivered after the window without a contract or validation decision.

**Recommendation:** keep strict semantics for M6 and mark never-transmitted stale events `EXPIRED_UNSENT`. If offline delivery becomes a required product behavior, use a versioned occurrence/reporting contract rather than silently changing the timestamp or reusing an ID.

### 3.2 Event queue

Room is the preferred storage mechanism because the queue needs transactions, indexed retries, migrations, and deterministic tests. It is not approved and was not added. Framework SQLite is the fallback; SharedPreferences is unsuitable. Q-6 remains unresolved, so capacity and retention are proposed, not approved. No boot receiver, automatic reboot restart, WorkManager, or new always-on service is proposed.

### 3.3 M7 documentation

The backend event/contact/notification/outbox/worker implementation exists. The M7 plan still says the event route and components are absent and that migration head is `f3a91b7c2d84`. The verified local head is `c5d8b9e0f1a2`. The proposed corrections distinguish code presence from authorization and do not approve M7.

### 3.4 Policy approvals

All 19 M5.3 items remain `AWAITING`; 0 approved. The critical path begins with descriptor/version (`APV-03`), parser/install (`APV-13`), time/expiry (`APV-05`–`APV-07`), signing (`APV-08`–`APV-10`), source/category/attribution/digest (`APV-01`, `APV-04`, `APV-17`, `APV-19`), and hosting (`APV-12`). No policy implementation can start.

---

## 4. Current approval status

```text
APV-01 AWAITING   APV-02 AWAITING   APV-03 AWAITING
APV-04 AWAITING   APV-05 AWAITING   APV-06 AWAITING
APV-07 AWAITING   APV-08 AWAITING   APV-09 AWAITING
APV-10 AWAITING   APV-11 AWAITING   APV-12 AWAITING
APV-13 AWAITING   APV-14 AWAITING   APV-15 AWAITING
APV-16 AWAITING   APV-17 AWAITING   APV-18 AWAITING
APV-19 AWAITING
```

**19/19 awaiting; 0 approved; 0 approved with conditions; 0 rejected; 0 deferred; 0 evidence records.** Owners and evidence requirements are in the [policy approval priorities](M6-phase2.1-policy-approval-priorities.md).

---

## 5. Verification

Executed after the final document edit:

| Check | Result |
|---|---|
| Six required Phase 2.1 files exist | **VERIFIED** |
| Relative links in six new documents and milestone index | **VERIFIED — no missing target** |
| Markdown fences balanced | **VERIFIED** |
| All 19 approval IDs present in the priority document | **VERIFIED** |
| All 19 priority rows show `AWAITING` | **VERIFIED** |
| Source engineering documents unchanged | **VERIFIED by write-scope inspection** — only the six new files and `android-milestones.md` were written |
| Runtime/source files changed | **NONE** |
| Android build/lint/JVM/instrumentation tests | **NOT RUN — documentation-only change** |
| Backend event tests | **NOT RUN** — inspected in the prior assessment; no test environment/database was started |
| Real device/emulator validation | **NOT RUN** |
| Git staging/commit/push/deploy/release | **NONE** |

No test result is claimed beyond the documentation checks above.

---

## 6. Limitations

- No owner decision was received for the timestamp, queue, retention, M7 authorization, or documentation corrections.
- No M5 approval was received or changed.
- M7 remains unauthorized despite backend code presence.
- Room, SQLite, database schemas, and event queues remain unimplemented.
- The event offline limitation remains unresolved.
- The policy artifact, parser, installer, matcher, signing key, host, category, and state work remain unimplemented and blocked.
- No physical-device evidence was added.
- The repository is entirely untracked; no commit baseline exists, and no staging or commit was performed.

---

## 7. Verdicts

| Area | Verdict |
|---|---|
| **Event decision readiness** | **NOT READY** — options are prepared, but timestamp, queue storage, retention, and M7 authorization decisions are open. |
| **Policy decision readiness** | **NOT READY** — 0 of 19 approvals; no policy implementation gate is closed. |
| **Overall Android M6 readiness** | **NOT READY** — heartbeat-only behavior exists; policy-backed `PROTECTED`, non-zero policy acknowledgement, and durable event reporting remain unavailable. |
| **Phase 2.1 package completeness** | **READY FOR OWNER REVIEW** — six documents and milestone links are complete; this is not implementation or approval readiness. |

The next step is Stage 0 decision closure. Heartbeat-only Android M6 work may continue independently with `policy_version = 0`; M4 must remain `DEGRADED / PASS_THROUGH_NO_POLICY`.
