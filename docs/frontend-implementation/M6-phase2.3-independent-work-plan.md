# Android M6 Phase 2.3 — Independent Work Plan

**Status:** **PLANNING ONLY — HEARTBEAT-ONLY WORK IDENTIFIED; NO RUNTIME CHANGE AUTHORIZED**
**Date:** 2026-11-21
**Scope:** Work that can continue on the heartbeat-only path without event, policy, or M7 approval.
**Boundary:** `policy_version = 0`; no policy-backed `PROTECTED`; no event queue; no M7 work.

---

## 1. Purpose

This plan separates three things that must not be merged:

1. **Heartbeat-only work** that can proceed with the existing implementation.
2. **Device/backend validation** that requires hardware, an emulator image, or a controllable test backend.
3. **Event, policy, and M7 work** that remains blocked by owner decisions.

Completing a heartbeat-only task does not advance event reporting, policy integration, M7 authorization, or full Android M6 readiness.

---

## 2. What may proceed without event, policy, or M7 approval

| Work | Why it is independent | Output |
|---|---|---|
| Focused JVM regression of the existing heartbeat path | Uses existing code and tests; no event/policy code; no new feature. | Test result and evidence record. |
| API 35 focused Keystore/storage instrumentation | Exercises the existing device key and sequence only. | Emulator evidence with APK hash and test names. |
| API 26 runtime validation of the same heartbeat path | Same existing behavior on the minimum supported API. | API 26 evidence or `BLOCKED`. |
| Physical-device Keystore/lifecycle validation | Existing identity and heartbeat behavior only. | Physical-device evidence or `BLOCKED — HARDWARE`. |
| Real-backend signature acceptance | Existing enrollment/heartbeat endpoints; test account only. | Staging result or `BLOCKED — BACKEND`. |
| Process death, force-stop, FGS interruption, Doze, handover, reboot | Existing service and reporter behavior; no new background mechanism. | Observed behavior and limitations. |
| Existing auth-refresh and sequence-recovery validation | Existing session and sequence code. | JVM/device evidence; no new behavior. |
| Local protection-authority validation | Confirms server responses cannot promote local state. | JVM/device evidence; no `PROTECTED` change. |
| Test-evidence packaging and defect triage | Documentation/QA; no product feature. | Reproducible record and defects. |
| Root-cause of the headless FGS test failure | Test-environment diagnosis; must not weaken the service. | Environment finding or a separately scoped test fix. |

### 2.1 Current work already completed

- Focused JVM suite: **104 tests, 0 failures, exit 0**.
- Static confirmation that no Room dependency, queue database, WorkManager, boot receiver, or alarm is part of the heartbeat path.
- Source review of local protection authority and sequence fail-closed behavior.
- Documentation of the physical/API 26/backend blockers.

No runtime behavior was changed.

---

## 3. Work sequence

### Stage H0 — Freeze the baseline

1. Record branch, working-tree state, APK hash, test APK hash, JDK, Gradle version, and available devices.
2. Do not use a build from a different source state as final evidence.
3. Record existing failures separately from new regressions.

**Exit:** baseline evidence header exists; no source change.

### Stage H1 — JVM regression

Run the focused suite:

```text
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
```

**Current result:** 104 tests, 0 failures, 0 errors, exit `0`.

**Exit:** result recorded against the current checkout.

### Stage H2 — API 35 focused instrumentation

Prerequisite: a stable API 35 emulator or device and the final test APK.

```text
./gradlew :app:connectedDevelopmentDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  --no-daemon
```

Record the APK hash, device image, command, and all nine test results. Do not count the previously failed full suite as a pass.

**Exit:** nine focused tests pass, or the row is `BLOCKED`.

### Stage H3 — API 26 runtime

Repeat the focused Keystore/storage test and a service start/stop check on API 26. Confirm the app starts and the five-state UI does not claim `PROTECTED`.

**Exit:** API 26 result recorded. If no image exists, record `BLOCKED — IMAGE`.

### Stage H4 — Physical-device Keystore and enrollment

Run on named physical hardware:

1. key generation and persistence;
2. signature shape and local verification;
3. enrollment against a disposable test account;
4. no hardware-backed claim unless the device and key prove it;
5. key invalidation/re-enrollment behavior where reproducible.

**Exit:** physical evidence exists, or `BLOCKED — HARDWARE`.

### Stage H5 — Real-backend heartbeat acceptance

Use a test/staging backend and a disposable account. Do not use production data. If the existing test build cannot reach the backend, stop at **BLOCKED — BACKEND/CONFIGURATION**; do not edit build configuration in this milestone.

**Exit:** one accepted heartbeat with a new sequence, no server-driven local upgrade, and no sensitive data in evidence.

### Stage H6 — Lifecycle matrix

Run, separately:

- process death / force-stop / relaunch;
- foreground-service interruption and recovery;
- Doze / screen-off / battery saver;
- Wi-Fi to mobile and offline recovery;
- reboot and post-reboot launch.

**Exit:** each row records observed behavior, APK hash, API level, and pass/fail/blocked. Do not convert an emulator observation into an OEM or platform guarantee.

### Stage H7 — Auth, sequence loss, and local authority

- access-token expiry and refresh replay;
- failed refresh and session end;
- revoked device and key invalidation;
- corrupt/missing sequence fail-closed;
- server `PROTECTED` while local `DEGRADED`;
- stale health cannot display `Live` or `PROTECTED`.

**Exit:** no sequencing reset, no key replacement, no server-driven local upgrade.

### Stage H8 — Defect correction only

If a validation run finds a heartbeat defect, fix only that defect under a separate scoped change. A fix may not add event/policy behavior or weaken fail-closed rules.

After any fix, rerun the affected check and record the new APK hash. Do not reuse pre-fix evidence.

---

## 4. Candidate test-only follow-ups

These are not implemented in Phase 2.3 and require their own change review.

| Candidate | Why | Gate |
|---|---|---|
| Maximum-retry termination test | The four-attempt bound is visible in code; the security audit notes no exact termination test. | Heartbeat-only; no product behavior change. |
| Deterministic process-death instrumentation | New store instances are weaker than killing a live process. | Test harness only; device required. |
| Controllable test backend returning `PROTECTED` while local is `DEGRADED` | Proves the no-upgrade rule end to end. | Test backend only; no production config. |
| Recovery-copy review for timestamp/sequence recovery | F-06 notes “Set up this phone again” may be broader than necessary. | Separate UX/copy scope; do not imply automatic recovery. |
| API 26/35 parameterized instrumentation report | Makes API coverage explicit. | Device/image availability. |

These are not authorization to change runtime behavior.

---

## 5. Explicitly gated work

| Work | Gate | Cannot proceed on heartbeat approval alone |
|---|---|---|
| Event DTO, signer, queue, sender | `M7-AUTH-01`, `EVT-TS-01`, `EVT-Q-01`, `EVT-DEP-01`, `EVT-STO-01`, `EVT-ENC-01`, `Q-6` | Yes. |
| Room or framework SQLite database | `EVT-Q-01`, `EVT-DEP-01`, storage/privacy approval | Yes. |
| Policy descriptor/fetcher | `APV-03`, `APV-12` | Yes. |
| Parser/installer/matcher/DNS policy | `APV-03`, `APV-05`, `APV-07`, `APV-13`, `APV-14`, `APV-15` as applicable | Yes. |
| Signing key/HSM/CDN | `APV-08`–`APV-10`, `APV-12` | Yes. |
| Policy-backed `PROTECTED` | Applicable policy approvals plus implementation evidence | Yes. |
| M7 migration execution/deployment | Separate migration and deployment authorization | Yes. |
| Emergency release | `APV-11` and release scope | Yes. |

### 5.1 Prohibited mechanisms

No stage may add:

- WorkManager;
- a boot receiver or `RECEIVE_BOOT_COMPLETED`;
- an exact alarm or `JobScheduler` replacement;
- automatic restart after reboot;
- a new always-on background service;
- an event queue or database;
- a policy artifact, parser, key, CDN, or `PROTECTED` claim.

---

## 6. Stop points

Stop and record a blocker when:

1. no device/emulator is attached and the row requires one;
2. no staging/test backend or authorized test configuration exists;
3. the foreground-service test fails before the heartbeat path is reached;
4. a validation step would require changing production behavior to pass;
5. a test would need a production account, key, policy artifact, or real contact;
6. a proposed fix would add an event/policy/M7 feature or weaken sequence fail-closed behavior;
7. evidence lacks the APK hash, API level, device, command, or result.

Do not “fix” a blocked test by skipping it, loosening an assertion, or forcing `PROTECTED`.

---

## 7. Definition of done for the independent slice

The heartbeat-only independent slice is complete for this increment only when:

- the current focused JVM suite passes;
- the nine focused API 35 tests pass on a stable runtime;
- API 26 and physical rows are either evidenced or explicitly blocked;
- one Android-generated heartbeat is accepted by a test backend;
- process death/restart, FGS interruption, offline recovery, and reboot are observed or explicitly blocked;
- auth expiry and sequence-loss behavior are evidenced;
- no false `PROTECTED` appears;
- every unrun row is reported as `NOT VERIFIED` or `BLOCKED`.

**Full Android M6 remains `NOT READY`** until policy integration, event reporting, M7 authorization, and release evidence are separately completed.

---

## 8. Verdict

**INDEPENDENT HEARTBEAT WORK: READY WITH BLOCKERS.** Existing JVM behavior is testable and passing; device/backend execution is blocked by the current environment. Event, policy, and M7 work remains separately gated and must not be inferred from this plan.
