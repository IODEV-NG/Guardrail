# Android M6 Phase 2.3 — Milestone Review

**Status:** **HEARTBEAT VALIDATION PLAN AND OWNER HANDOFF PREPARED — NO RUNTIME CHANGE; DEVICE/BACKEND EVIDENCE BLOCKED**
**Date:** 2026-11-21
**Scope:** Heartbeat-only validation planning, owner decision handoff, independent work sequencing, and evidence reconciliation.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; no policy-backed `PROTECTED` claim, event queue, policy artifact, or M7 authorization exists.

---

## 1. Outcome

Phase 2.3 produced four reviewable records:

1. [Heartbeat validation plan](M6-phase2.3-heartbeat-validation-plan.md)
2. [Owner decision handoff](M6-phase2.3-owner-decision-handoff.md)
3. [Independent work plan](M6-phase2.3-independent-work-plan.md)
4. [This milestone review](M6-phase2.3-MILESTONE-REVIEW.md)

Updated: [`android-milestones.md`](android-milestones.md) with the Phase 2.3 status and links.

No approval was received or inferred. No backend/Android runtime, API, schema, migration, dependency, database, configuration, policy, key, artifact, host, or release was changed.

---

## 2. Validation baseline

### 2.1 Executed in Phase 2.3

```text
Command:
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
PATH="$JAVA_HOME/bin:$PATH" \
./gradlew :core:data:test \
  --tests '*HeartbeatContractTest' \
  --tests '*HeartbeatSequenceTest' \
  --tests '*HeartbeatCoordinatorTest' \
  --tests '*AuthSessionRepositoryTest' \
  --tests '*DeviceIdentityTest' \
  :service:vpn:testDebugUnitTest --tests '*ProtectionStateTest' \
  --console=plain --no-daemon

Result: BUILD SUCCESSFUL
Tests: 104 total, 0 failures, 0 errors, 0 skipped
Exit code: 0
Status: VERIFIED (JVM only)
```

Breakdown:

```text
HeartbeatContractTest          7
HeartbeatSequenceTest         11
HeartbeatCoordinatorTest      20
AuthSessionRepositoryTest     18
DeviceIdentityTest            33
ProtectionStateTest           15
TOTAL                        104
```

### 2.2 Prior evidence used, not rerun

| Evidence | Result | Classification |
|---|---|---|
| Phase 1 backend contract suite | 92 passed | Backend contract only; not Android-to-backend |
| Phase 1 full Android JVM suite | 182 unique, 5 opt-in skips, 0 failures | Prior report; not rerun |
| Phase 1 focused API 35 instrumentation | 9 Keystore/storage tests passed | Emulator only |
| Phase 1 full API 35 instrumentation | 32 of 34, then FGS timeout | **FAILED / incomplete** |
| Physical device | None | **NOT VERIFIED** |
| API 26 heartbeat | None | **NOT VERIFIED** |
| Android-to-real-backend signature | None | **NOT VERIFIED** |
| Doze / handover / reboot / OEM | None | **NOT VERIFIED** |

The API 35 full-suite failure is retained as a limitation, not converted into a pass:

```text
ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground()
```

### 2.3 Current environment

- `adb devices -l`: no attached device.
- `emulator`: not available on PATH.
- `ANDROID_HOME` / `ANDROID_SDK_ROOT`: unset in this shell.
- No physical hardware.
- No staging/test backend configured for a physical-device heartbeat run.

---

## 3. Eleven validation areas

| Area | Current classification |
|---|---|
| 1. Physical Keystore P-256 generation/persistence | **EMULATOR ONLY; PHYSICAL NOT VERIFIED** |
| 2. Real ES256-DER acceptance by backend | **PARTIAL — emulator local verify; real backend not verified** |
| 3. Enrollment/sequence persistence | **VERIFIED — JVM + EMULATOR** |
| 4. Process death/application restart | **NOT VERIFIED** |
| 5. API 26 compatibility | **NOT VERIFIED** |
| 6. FGS interruption/recovery | **NOT VERIFIED; prior full-suite run failed** |
| 7. Doze/network handover | **NOT VERIFIED** |
| 8. Reboot/fail-closed startup | **NOT VERIFIED** |
| 9. Auth expiry/refresh | **VERIFIED — JVM ONLY** |
| 10. Sequence corruption/missing-state recovery | **VERIFIED — JVM + EMULATOR** |
| 11. Local authority / no false `PROTECTED` | **VERIFIED — JVM; PARTIAL — emulator UI** |

No row is promoted to physical or real-backend verification.

---

## 4. Owner handoff

The handoff includes all 19 APVs, the five event/storage decisions, Q-6, and the three M7 decisions. Each item has:

- exact question;
- choices;
- engineering recommendation;
- accountable owner and required reviewers;
- evidence required;
- dependent implementation.

**Baseline after Phase 2.3:**

| Measure | Result |
|---|---:|
| APVs | 19 |
| `AWAITING` | **19** |
| `APPROVED` | 0 |
| `APPROVED WITH CONDITIONS` | 0 |
| `REJECTED` | 0 |
| `DEFERRED` | 0 |
| Written responses with evidence | 0 |
| Confirmed deliveries | 0 |
| Q-6 | **`OPEN`** |
| M7 authorization | **NOT ESTABLISHED** |
| M7 responsibility | **`UNASSIGNED`** |
| M7 documentation reconciliation | **UNAUTHORIZED** |

The minimum policy-integration set remains **13 APVs**; release remains all 19 or a narrower written scope.

---

## 5. Independent work

The independent plan authorizes no runtime change. It sequences:

1. baseline capture;
2. current JVM regression;
3. API 35 focused instrumentation;
4. API 26 runtime;
5. physical Keystore/enrollment;
6. real-backend acceptance;
7. lifecycle matrix;
8. auth/sequence/local-authority checks;
9. defect correction only under separate scope.

Event reporting, policy integration, M7 migration/deployment, and policy-backed `PROTECTED` remain separately gated.

---

## 6. Readiness verdicts

| Workstream | Verdict |
|---|---|
| **Heartbeat-only Android M6** | **`READY WITH BLOCKERS`** — 104 JVM tests pass; nine focused API 35 tests passed previously; physical, API 26, FGS, Doze, reboot, and real-backend evidence remain missing. |
| **Android event reporting** | **`NOT READY`** — no runtime; M7 authorization, timestamp, queue/storage/dependency, encryption, and Q-6 unresolved. |
| **Policy integration** | **`NOT READY`** — 0/19 approvals; no artifact, descriptor, parser, installer, matcher, key, host, or policy state. |
| **M7 authorization** | **`NOT READY`** — not established; responsibility unassigned; documentation reconciliation unauthorized. |
| **Overall Android M6** | **`NOT READY`** — heartbeat-only behavior exists, but full M6 requires policy-backed evidence, non-zero policy acknowledgement, and durable event reporting. |

---

## 7. Verification performed

Documentation and evidence checks executed after the final package edit:

| Check | Status |
|---|---|
| Four required Phase 2.3 files exist | **VERIFIED** |
| Relative links resolve | **VERIFIED** |
| Markdown fences balanced | **VERIFIED** |
| All 19 APV IDs present in handoff | **VERIFIED** |
| All 19 APVs remain `AWAITING` | **VERIFIED** |
| Q-6 remains `OPEN` | **VERIFIED** |
| M7 remains not authorized / unassigned / unauthorized | **VERIFIED** |
| Milestone index links all four Phase 2.3 docs | **VERIFIED** |
| No Room dependency or queue database | **VERIFIED** |
| No WorkManager, boot receiver, or alarm added | **VERIFIED by source/manifest inspection** |
| No runtime/source document changed | **VERIFIED by write-scope inspection** |
| Focused JVM suite | **VERIFIED — 104 tests, exit 0** |
| Physical/API 26/real-backend validation | **NOT RUN — environment blocked** |
| Full API 35 instrumentation | **FAILED / incomplete from prior run** |

No physical-device, API 26, real-backend, Doze, handover, reboot, or OEM result is claimed.

---

## 8. Limitations

- No approval, rejection, deferral, condition, delivery, decision date, or named approver was received.
- Owner roles are not named individuals.
- No owner was contacted.
- No physical device or emulator is available on the current host.
- The last full API 35 instrumentation run failed at foreground-service startup.
- The development flavor's backend host is not a physical-device staging configuration.
- Q-6 and all event decisions remain unresolved.
- M7 remains code-present but not authorization-verified.
- Full Android M6 remains `NOT READY`.

---

## 9. Final position

**HEARTBEAT-ONLY M6: READY WITH BLOCKERS.**
**EVENT REPORTING: NOT READY.**
**POLICY INTEGRATION: NOT READY.**
**M7 AUTHORIZATION: NOT READY.**
**OVERALL ANDROID M6: NOT READY.**

Phase 2.3 is complete as **validation planning, owner handoff, and independent sequencing**. It does not complete heartbeat device validation, close an approval gate, or authorize event, policy, or M7 implementation.
