# Android M6 Phase 2.3 — Heartbeat Validation Plan

**Status:** **PLANNING AND EVIDENCE INTAKE ONLY — NO RUNTIME CHANGE; PHYSICAL/API 26/BACKEND VALIDATION BLOCKED**
**Date:** 2026-11-21
**Scope:** Heartbeat-only Android M6 validation. This plan does not authorize events, policy integration, M7, policy-backed `PROTECTED`, or any runtime change.
**Inputs:** [Phase 1 implementation report](M6-phase1-heartbeat-implementation-report.md) · [Phase 1 security review](M6-phase1-security-acceptance-review.md) · [F-01/F-02 remediation](M6-phase1-remediation-report.md) · [Phase 2 readiness](M6-android-implementation-readiness.md) · [Phase 2.2 readiness](M6-phase2.2-readiness-assessment.md) · [test matrix](M6-android-test-matrix.md)

---

## 1. Current position

The heartbeat-only implementation is present and its deterministic tests pass. It is **not** device-complete or release-complete.

| Fact | Current result |
|---|---|
| Current host `adb devices -l` | **No attached device** |
| `emulator` command | **Not available on PATH** |
| `ANDROID_HOME` / `ANDROID_SDK_ROOT` | **Unset in this shell** |
| Focused JVM suite executed for Phase 2.3 | **104 tests, 0 failures, 0 errors, exit 0** |
| Prior API 35 focused instrumentation | **9 Keystore/storage tests passed** on `m41-api35(AVD) - 15` in Phase 1 remediation |
| Prior full API 35 instrumentation | **FAILED / incomplete** — `ForegroundServiceDidNotStartInTimeException`; 32 of 34 ran, final VPN test did not |
| Physical device | **None available** |
| API 26 M6 heartbeat run | **Not executed** |
| Android-to-real-backend signature acceptance | **Not executed** |
| M4 runtime state | `DEGRADED / PASS_THROUGH_NO_POLICY` |
| Policy-backed `PROTECTED` | **Not implemented and not authorized** |

The current JVM command was:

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

Result: `BUILD SUCCESSFUL`, exit `0`, **104 tests, 0 failures, 0 errors**. This is JVM evidence only.

The last full instrumentation failure is a **test-environment result**, not proof of a product pass:

```text
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground()
```

It occurred on a headless, single-core API 35 emulator. The nine focused Keystore/storage tests were subsequently run directly and passed. No other instrumentation result is claimed.

---

## 2. Evidence classes

Each matrix row receives exactly one current classification. A later run may change it only with recorded evidence.

| Class | Meaning |
|---|---|
| **VERIFIED — JVM** | Executed in the JVM test suite. Proves deterministic logic, not Android Keystore, platform lifecycle, or backend acceptance. |
| **VERIFIED — EMULATOR** | Executed on a named Android emulator image with a recorded command and result. Proves that emulator's runtime behavior only. |
| **VERIFIED — PHYSICAL** | Executed on named physical hardware with model, OEM, API level, build hash, command, and observed result. **None currently exists.** |
| **VERIFIED — REAL BACKEND** | An Android-generated enrollment/heartbeat was accepted by a real backend under a disposable test account. **None currently exists.** |
| **PARTIAL** | Some layers pass, but the required end-to-end layer is absent. The missing layer is named. |
| **NOT VERIFIED** | Not executed. It must not be described as passing. |
| **BLOCKED — HARDWARE** | Requires a physical device or a capability not present on the current host. |
| **BLOCKED — BACKEND** | Requires a controllable staging/test backend or a test build configuration that this milestone does not change. |

“Already verified” means the cited evidence was actually executed. It does not mean release-ready.

---

## 3. Validation matrix

| # | Required heartbeat check | Current class | Existing evidence | Missing / blocker | Procedure |
|---|---|---|---|---|---|
| 1 | Physical-device Android Keystore P-256 generation and persistence | **EMULATOR ONLY; BLOCKED — HARDWARE** | API 35 instrumentation: 91-byte SPKI, non-exportable private key, key reuse across store instances, no implicit replacement. No hardware-backed claim. | No physical device; no TEE/StrongBox evidence; no OEM Keystore variation. | §4.1 |
| 2 | Real Android Keystore ES256-DER signature verified by the existing backend | **PARTIAL — EMULATOR LOCAL VERIFY; REAL BACKEND MISSING** | Emulator test signs the canonical vector and `DeviceSignature.verify` accepts it; backend contract tests verify software-generated DER signatures. | No Android-generated enrollment/heartbeat accepted by a running backend. Development flavor points at `10.0.2.2:8000`; physical-device use needs a separately authorized test build configuration. | §4.2 |
| 3 | Enrollment and heartbeat sequence persistence | **VERIFIED — JVM + EMULATOR** | JVM: 11 sequence tests including first reservation, gaps, corruption, mismatch, exhaustion, ack failure. Emulator: sequence survives new store instances and corrupt version fails closed. | Actual process death and real enrollment-to-server sequence behavior are separate rows. | §4.3 |
| 4 | Process death and application restart | **NOT VERIFIED** | JVM creates a new store over the same persistence; emulator creates a new store instance. Neither kills a live app process or service. | No `am force-stop`, process kill, or live service restart test. | §4.4 |
| 5 | Android API 26 compatibility | **NOT VERIFIED** | `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`; no API 26 heartbeat run. Prior M4 API 26 suite did not cover M6 heartbeat. | No API 26 image/device attached; `emulator` command absent. | §4.5 |
| 6 | Foreground-service interruption and recovery | **NOT VERIFIED** | Service start/stop is covered by existing VPN tests; the latest full instrumentation run failed at foreground-service start. Focused Keystore tests do not exercise the service. | Headless emulator cannot complete the existing FGS test; no task removal, notification removal, OS restriction, or service-restart run. | §4.6 |
| 7 | Doze and network handover | **NOT VERIFIED** | No Doze, screen-off, airplane-mode, Wi-Fi/mobile handover, or real `Retry-After` timing run. | Requires controllable device/emulator networking and a long-running service. | §4.7 |
| 8 | Reboot behavior and fail-closed startup | **NOT VERIFIED** | No boot receiver, no automatic restart, `START_STICKY` only; process-start monitor is `UNVERIFIED / PROCESS_START` in JVM. | No reboot run; no post-reboot launch check; no stale-`PROTECTED` observation. | §4.8 |
| 9 | Authentication expiry and refresh | **VERIFIED — JVM ONLY** | 18 auth-session tests plus 20 coordinator tests cover refresh-on-401, single-flight refresh, replay, failed refresh, session end, and no sequence reset. | No real token expiry, rotation, revocation, or staging auth run. | §4.9 |
| 10 | Sequence corruption and missing-state recovery | **VERIFIED — JVM + EMULATOR** | JVM corruption/missing/device-mismatch/storage-failure tests; emulator bad-format test returns `CORRUPT`; no reset to 1. | Physical storage pressure, restore-from-backup, and upgrade-path behavior are not exercised. | §4.10 |
| 11 | Local protection-state authority and prevention of false `PROTECTED` claims | **VERIFIED — JVM; PARTIAL — EMULATOR UI** | JVM: 7 contract tests, 15 protection-state tests, 20 coordinator tests; server acknowledgement never upgrades local state. Compose tests render all five states and stale/offline behavior. | No end-to-end device test with a controllable server returning `PROTECTED` while local state is `DEGRADED`; no live physical observation. | §4.11 |

### 3.1 Already verified in the current baseline

These are the only results treated as current execution evidence:

```text
HeartbeatContractTest          7 tests, 0 failures
HeartbeatSequenceTest         11 tests, 0 failures
HeartbeatCoordinatorTest      20 tests, 0 failures
AuthSessionRepositoryTest     18 tests, 0 failures
DeviceIdentityTest            33 tests, 0 failures
ProtectionStateTest           15 tests, 0 failures
TOTAL                        104 tests, 0 failures, exit 0
```

Previously reported, not rerun in Phase 2.3:

- Backend heartbeat contract suite: **92 passed** (Phase 1 report).
- API 35 focused instrumentation: **9 passed** (Phase 1 remediation report).
- Full Android JVM suite: 182 unique cases, 5 opt-in backend tests skipped (Phase 1 remediation report).
- Full API 35 instrumentation: **failed/incomplete**; do not count as a pass.

### 3.2 Emulator-only evidence

The following is emulator evidence and must remain labelled that way:

- Real Android Keystore EC key creation and signing on API 35.
- Signature shape and local verification against the canonical vector.
- SharedPreferences sequence persistence across store instances.
- Corrupt sequence version fail-closed behavior.
- Identity clearing also clears the sequence.
- No-backup application flag.
- Compose presentation of the five protection states.

No hardware-backed key, StrongBox, TEE, OEM Keystore, or physical-device claim exists.

### 3.3 Requires physical hardware or a real backend

| Requirement | Precise blocker |
|---|---|
| Physical Keystore persistence and invalidation | No physical Android device attached. |
| Real Android-to-backend signature acceptance | No running staging/test backend plus an authorized physical test build configuration. |
| API 26 heartbeat behavior | No API 26 image/device and no `emulator` command on PATH. |
| FGS interruption, Doze, handover | No device/emulator currently available; prior full instrumentation failed on the headless emulator. |
| Reboot and post-reboot startup | No reboot-capable device/emulator attached. |
| OEM battery management | No OEM hardware. |
| Real auth expiry/revocation | No controllable staging account/session. |

---

## 4. Reproducible procedures

### 4.0 Common evidence header

Record for every run:

```text
Date/time:
Executor:
Git branch/commit or working-tree note:
APK path and SHA-256:
Test APK path and SHA-256:
Device model / OEM:
Android release / API level:
Emulator image or physical serial:
Backend environment (test/staging only):
Command:
Observed result:
Pass / fail / blocked:
```

Use a disposable test account. Do not use production credentials, real contacts, real policy data, or production notification recipients. Do not log tokens, signatures, canonical bytes, keys, or full payloads.

### 4.1 Keystore P-256 generation and persistence

Prerequisite: a physical device or API 26/35 emulator with the final test APK installed.

```bash
adb devices -l
adb shell getprop ro.build.version.sdk
adb shell pm list packages | grep com.guardrail.android
adb shell am instrument -w -r \
  -e class com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Pass conditions:

- key generation succeeds without exportable private material;
- public SPKI is P-256 and the expected encoding;
- a second store instance retrieves the same key;
- deleting the key only happens on explicit request;
- a wrong-curve alias is rejected as invalidated, not replaced;
- no backup flag is set.

Run the same class on API 26 if available. Do not describe an emulator result as hardware-backed.

### 4.2 Real ES256-DER acceptance by the backend

Preconditions:

- disposable test account on a running test/staging backend;
- a test build whose API base URL is authorized for that environment;
- VPN consent pre-granted for the test package;
- no production data.

This milestone does not change build configuration. If the existing development flavor cannot reach a physical-device test backend, stop and record **BLOCKED — BACKEND / CONFIGURATION**; do not edit configuration to make the test pass.

Procedure:

1. Install the final test APK; record its SHA-256.
2. Enroll a test device.
3. Start protection and wait for the first check-in.
4. Confirm the backend accepted the heartbeat (`200`) and the app displays a server check-in fact separately from local state.
5. Confirm the local state remains `DEGRADED`/`UNVERIFIED`; the response must not become a local `PROTECTED` claim.
6. Restart the service and confirm a new sequence is used, not a reused one.
7. Record the server result and device/API details without recording the signature or token.

Do not use a software-generated test signature as evidence that Android Keystore was accepted.

### 4.3 Sequence persistence

Existing automated checks already cover this. For a fresh run:

```bash
cd android
./gradlew :core:data:test --tests '*HeartbeatSequenceTest' --console=plain --no-daemon
```

On a device/emulator, run `AndroidKeystoreDeviceKeyStoreTest#sequenceSurvivesStoreInstancesAndFailsClosedWhenCorrupt`. Confirm:

- first reservation is `1`;
- reservations are strictly increasing;
- a new store instance continues from the persisted value;
- a corrupt version returns `CORRUPT`;
- a missing record returns `NOT_INITIALIZED`;
- no path resets to `1`.

### 4.4 Process death and application restart

Use a test device and a test account. Do not modify app storage manually.

1. Start protection and wait for at least one accepted heartbeat.
2. Record the current server sequence/status through the test backend.
3. Kill the app process while the service is active:

```bash
adb shell am force-stop com.guardrail.android.dev.debug
```

4. Relaunch the app and inspect the UI before starting protection.
5. Start protection again and observe the next check-in.

Pass conditions:

- no stale `PROTECTED` appears after force-stop;
- no heartbeat is sent while the service is stopped;
- the process starts in `UNVERIFIED`/no live evidence;
- the next accepted heartbeat uses a higher sequence;
- no old heartbeat or frozen payload is replayed after restart;
- local DNS behavior is not changed by heartbeat failure.

Actual process death must be recorded. New store instances in a JVM/instrumentation test are not a substitute.

### 4.5 API 26 compatibility

1. Attach or boot an API 26 image/device.
2. Install the same final test APK and test APK.
3. Run `AndroidKeystoreDeviceKeyStoreTest`, then the VPN service start/stop test where the image supports it.
4. Start protection, wait for a check-in, and inspect the five-state UI.
5. Record any API-specific crash, FGS restriction, notification behavior, or Keystore difference.

If no API 26 image is available, record **BLOCKED — HARDWARE/IMAGE**. Do not substitute API 35 compilation for API 26 runtime evidence.

### 4.6 Foreground-service interruption and recovery

Run on API 26 and API 35 where available. Use a test account.

1. Start protection and confirm the foreground notification and first heartbeat.
2. Remove the task from recents.
3. If the service is still running, remove/disable its notification through the OS UI and observe behavior.
4. Force-stop and relaunch.
5. Optionally test notification-permission denial on API 33+.
6. Record whether the service stops, restarts, or remains alive.

Pass conditions:

- no `PROTECTED` claim while the service is not running;
- no heartbeat is sent while stopped;
- a restarted service reserves a new sequence;
- a foreground-service start failure is surfaced honestly, not hidden;
- no WorkManager, boot receiver, alarm, or automatic reboot restart is introduced.

The prior `ForegroundServiceDidNotStartInTimeException` is environment evidence, not a product pass. Re-run on a stable device/emulator before claiming FGS acceptance.

### 4.7 Doze and network handover

Use only a test device. Save the device's battery/network settings first.

```bash
adb shell dumpsys battery unplug
adb shell dumpsys deviceidle force-idle
# observe for the planned interval; do not claim a guaranteed cadence
adb shell dumpsys deviceidle unforce
adb shell dumpsys battery reset
```

For handover:

```bash
adb shell svc wifi disable
adb shell svc data enable
# observe offline/online state and the next fresh check-in
```

Pass conditions:

- no stale heartbeat is queued and replayed as current;
- local protection continues through heartbeat failure;
- network recovery produces a fresh report, not a stale one;
- the observed cadence is recorded as observed behavior, not a platform guarantee.

Do not add a wake-lock, exact alarm, WorkManager, or new scheduler to “fix” Doze.

### 4.8 Reboot and fail-closed startup

1. Start protection and confirm a live tunnel and recent check-in.
2. Reboot the device:

```bash
adb reboot
adb wait-for-device
```

3. Do not manually launch the app. Confirm no boot receiver starts the VPN or heartbeat.
4. Launch the app and inspect its state before enabling protection.
5. Start protection and confirm a fresh report.

Pass conditions:

- no automatic VPN or heartbeat after reboot;
- no stale `PROTECTED`;
- process-start state is `UNVERIFIED`;
- the first fresh report uses a higher sequence;
- no boot receiver, `RECEIVE_BOOT_COMPLETED`, WorkManager, or alarm was added.

### 4.9 Authentication expiry and refresh

Use a disposable staging/test account.

1. Sign in and start protection.
2. Let the access token expire, or use the test backend's documented session-expiry control.
3. Confirm the heartbeat performs one refresh and one replay of the same signed request.
4. Confirm a failed refresh stops reporting without stopping local DNS protection.
5. Confirm a revoked/reused refresh token ends the session and does not create a new key, sequence, or device.
6. Confirm no access token is rendered or logged.

If the test backend cannot expire a token safely, record **BLOCKED — BACKEND** and retain the JVM result only.

### 4.10 Sequence corruption and missing-state recovery

Use the existing instrumentation test; do not corrupt production data manually.

- `sequenceSurvivesStoreInstancesAndFailsClosedWhenCorrupt`
- JVM `HeartbeatSequenceTest` corruption, mismatch, missing, failed-commit, exhaustion, and acknowledgement cases.

Pass conditions:

- corrupt or missing state stops reporting;
- no sequence `1` inference for an existing identity;
- no silent identity reset;
- retry/re-enrollment is explicit and user-confirmed;
- a successful re-enrollment clears the old identity and sequence together.

### 4.11 Local protection authority and no false `PROTECTED`

Required checks:

1. JVM: `server acknowledgement never changes the local claim or upgrades state`.
2. JVM: claim mapper maps local `PROTECTED` without policy to `unverified`.
3. JVM: offline/no-network signals produce no request.
4. Compose: server state is displayed separately from local protection.
5. Device, if a controllable test backend is available: return server `PROTECTED` while local state is `DEGRADED`; confirm the local card remains `DEGRADED` and no `PROTECTED` badge appears.
6. Device: stale/missing health cannot display `PROTECTED` or `Live`.

If a controllable backend is unavailable, steps 5–6 remain **NOT VERIFIED** on device. Do not force a `PROTECTED` claim in test code to create a pass.

---

## 5. Fail-closed rules that must not be weakened

No validation run may:

- reset a sequence to `1` after missing/corrupt state;
- reuse a sequence with different bytes;
- auto-generate a replacement key after invalidation;
- treat a server `PROTECTED` response as local protection;
- refresh DNS health from a heartbeat response;
- send `offline_or_unreachable`;
- convert a missed heartbeat into a tampering claim;
- add a boot receiver, WorkManager, exact alarm, wake-lock loop, or automatic reboot restart;
- use a production account, production key, real policy artifact, or real contact for a test;
- record a blocked or failed instrumentation run as a pass.

---

## 6. Current blockers

| Blocker | Effect |
|---|---|
| No attached device | Physical-device rows and real OEM behavior cannot run. |
| `emulator` missing from PATH; SDK vars unset | API 26/35 emulator rows cannot be started from this shell. |
| No staging/test backend or authorized physical test build | Android-to-backend signature acceptance cannot be claimed. |
| Headless API 35 FGS timeout | Full instrumentation remains incomplete; focused Keystore tests are the only emulator runtime evidence. |
| No reboot-capable device/emulator | Reboot and post-reboot behavior remain unverified. |
| No controllable network/battery environment | Doze and handover remain unverified. |
| M5 approvals absent | No policy-backed `PROTECTED`, policy version, or filtering validation may be attempted. |
| M7 authorization absent | No event or M7-dependent validation is in scope. |

---

## 7. Exit criteria for heartbeat-only validation

Heartbeat-only acceptance requires:

1. focused JVM suite passes on the final checkout;
2. focused API 35 Keystore/storage instrumentation passes on a stable device/emulator;
3. API 26 runtime result is recorded, or explicitly blocked;
4. physical-device Keystore result is recorded;
5. one Android-generated heartbeat is accepted by a test/staging backend;
6. process death, force-stop, service interruption, offline recovery, and reboot are observed;
7. auth expiry/refresh and sequence-loss behavior are observed;
8. no stale `PROTECTED` and no server-driven local upgrade appear;
9. every command, APK hash, API level, device, and result is recorded;
10. all unrun rows remain `NOT VERIFIED` or `BLOCKED`, never “passed.”

Full Android M6 still additionally requires policy approvals, policy integration, and event reporting. Those are outside this plan and remain separately gated.

---

## 8. Verdict

**HEARTBEAT VALIDATION: IN PROGRESS — 104 JVM TESTS VERIFIED; API 35 EMULATOR EVIDENCE LIMITED TO 9 FOCUSED TESTS; PHYSICAL, API 26, FGS, DOZE, HANDOVER, REBOOT, AND REAL-BACKEND EVIDENCE NOT VERIFIED.**

No runtime, API, schema, migration, dependency, database, configuration, policy, key, or artifact was changed by this plan.
