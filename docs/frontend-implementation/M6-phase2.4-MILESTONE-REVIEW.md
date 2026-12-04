# Android M6 Phase 2.4 — Milestone Review

**Status:** **ENVIRONMENT RECOVERED — API 35/26 RUNTIME EVIDENCE CAPTURED; FGS CAUSE ISOLATED; NO RUNTIME CHANGE**
**Date:** 2026-11-23
**Scope:** Android environment recovery, focused API 35/26 validation, and investigation of the foreground-service timeout.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; no policy-backed `PROTECTED`, event queue, policy artifact, key, CDN, or M7 authorization was added.

---

## 1. Outcome

Phase 2.4 resolved the environment question and isolated the foreground-service failure:

1. The Android SDK, JBR, platform-tools, emulator, system images, and both AVDs are installed and usable.
2. The earlier “no emulator / no SDK” condition was a session PATH and broken default-Java problem, not a missing SDK.
3. API 35 booted and passed **9/9** focused Keystore/storage tests.
4. API 35 reproduced the VPN foreground-service crash.
5. API 26 passed **9/9** Keystore/storage and **2/2** VPN tests with the same APKs.
6. The API 35 failure is caused by the test issuing `ACTION_STOP` before any successful start; that stop start is treated as requiring foreground promotion and times out. The production `ACTION_START` path was not proven faulty.
7. No source, manifest, Gradle, dependency, database, policy, key, or configuration change was made.

Four records were produced:

1. [Android environment assessment](M6-phase2.4-android-environment-assessment.md)
2. [Foreground-service investigation](M6-phase2.4-foreground-service-investigation.md)
3. [Runtime validation runbook](M6-phase2.4-runtime-validation-runbook.md)
4. [This milestone review](M6-phase2.4-MILESTONE-REVIEW.md)

Updated: [`android-milestones.md`](android-milestones.md) with the Phase 2.4 status.

---

## 2. Runtime evidence

### 2.1 Build

```text
Command:
cd android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDevelopmentDebug \
  :app:assembleDevelopmentDebugAndroidTest \
  --console=plain --no-daemon

Result: BUILD SUCCESSFUL in 1m 13s
Tasks: 232 actionable tasks: 232 up-to-date
Exit code: 0
Status: VERIFIED
```

APK hashes:

```text
app-development-debug.apk
fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d

app-development-debug-androidTest.apk
3e88376c71a0b705daad2f67899a2b5f190e2be0d3b15930554a2c6ae2819c7e
```

### 2.2 API 35

| Check | Result | Status |
|---|---|---|
| AVD boot | `m41-api35`, Android 15/API 35, `emulator-5554`, ~104.6 s | **VERIFIED** |
| Keystore/storage | `OK (9 tests)` | **VERIFIED** |
| VPN service | Process crashed with `ForegroundServiceDidNotStartInTimeException` | **FAILED** |
| Full instrumentation suite | Not rerun | **NOT VERIFIED** |

The VPN shell command returned `0`, but the instrumentation output reports a crashed process. The run is a failure, not a pass.

### 2.3 API 26

| Check | Result | Status |
|---|---|---|
| AVD boot | `m41-api26`, Android 8.0.0/API 26, `emulator-5556`, ~52.6 s | **VERIFIED** |
| Keystore/storage | `OK (9 tests)` | **VERIFIED** |
| VPN service | `OK (2 tests)` | **VERIFIED** |

API 26 used the same APK and test APK hashes. This is the differential that isolates the VPN failure to the API 35 test sequence.

### 2.4 Prior baseline, not rerun in Phase 2.4

```text
Focused JVM suite (Phase 2.3):
104 tests, 0 failures, 0 errors, exit 0
```

This remains JVM-only evidence and was not rerun in Phase 2.4.

---

## 3. Foreground-service finding

### 3.1 Reproduced sequence

`VpnServiceIntegrationTest.requireConsent()`:

```kotlin
43  scenario = ActivityScenario.launch(MainActivity::class.java)
44  scenario?.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
45  GuardrailVpnService.stop(context)
46  Thread.sleep(500)
```

The test's first service command is `ACTION_STOP`.

`GuardrailVpnService.stop()` uses `Context.startService()` with `ACTION_STOP`; `onStartCommand()` handles that action by returning without calling `startForeground()`.

API 35 log:

```text
Background started FGS: Allowed [
  intent: Intent { act=...action.STOP ... };
  uidState: TOP;
  startForegroundCount: 0
]

Bringing down service while still waiting for start foreground

FATAL EXCEPTION: main
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground()
```

No `foreground_start_failed` entry appears. The service's own `startForeground()` catch block was not the source.

### 3.2 Classification

| Question | Answer |
|---|---|
| Is the production `ACTION_START` path proven faulty? | **No.** |
| Is the failure reproducible? | **Yes, on API 35.** |
| Is the same APK/test green on API 26? | **Yes, 9/9 + 2/2.** |
| Is the trigger the test's pre-start `ACTION_STOP`? | **Yes, supported by the only service-start log line and the API differential.** |
| Was the exception suppressed? | **No.** |
| Was a fix applied? | **No.** |

### 3.3 Secondary observation

`onStartCommand()` ignores the `Boolean` returned by `promoteToForeground()` at lines 104–108. If `startForeground()` throws, the service logs and stops itself but still proceeds toward `startTunnel()`. This is a latent hardening concern, **not** the reproduced cause. It requires separate review.

### 3.4 Recommended next step

Apply a **test-only** correction under separate scope:

- remove the unconditional pre-start `GuardrailVpnService.stop(context)`; or
- use a true cleanup that does not start the service (`stopService`), after confirming it is not running.

Then rerun the full API 35 instrumentation suite and the API 26 focused regression. Do not weaken foreground-service requirements or suppress the exception.

---

## 4. Decisions and gates

Phase 2.4 did not change any owner decision or authorization:

| Measure | Status |
|---|---|
| APVs | 19 unchanged; all remain `AWAITING` |
| Approved / conditional / rejected / deferred | 0 / 0 / 0 / 0 |
| Q-6 retention | `OPEN` |
| M7 authorization | **NOT ESTABLISHED** |
| M7 responsibility | `UNASSIGNED` |
| Policy-backed `PROTECTED` | **NOT AUTHORIZED / NOT IMPLEMENTED** |
| Event reporting | **NOT AUTHORIZED** |
| Policy integration | **NOT READY** |

No approval was inferred from a test pass.

---

## 5. Readiness

| Workstream | Verdict |
|---|---|
| **Environment** | **`RECOVERED`** — SDK, JBR, AVDs, and Gradle resolution are available session-only. |
| **Heartbeat-only Android M6** | **`READY WITH BLOCKERS`** — API 26 focused tests are green; API 35 Keystore/storage is green; API 35 VPN class is a test-sequence failure; physical/backend/lifecycle evidence remains missing. |
| **Full API 35 instrumentation** | **`NOT READY`** — VPN class fails; full suite not rerun. |
| **Event reporting** | **`NOT READY`** — no authorization or runtime. |
| **Policy integration** | **`NOT READY`** — 0/19 approvals; no artifact, parser, installer, or policy state. |
| **M7 authorization** | **`NOT READY`** — not established. |
| **Overall Android M6** | **`NOT READY`** — focused emulator evidence exists, but full M6 acceptance does not. |

---

## 6. Verification performed

| Check | Status |
|---|---|
| Four Phase 2.4 documents exist | **VERIFIED** |
| `android-milestones.md` links all four documents | **VERIFIED** |
| Relative documentation links resolve | **VERIFIED** |
| Markdown fences balanced | **VERIFIED** |
| API 35 Keystore/storage instrumentation | **VERIFIED — 9/9** |
| API 35 VPN instrumentation | **FAILED — process crashed at pre-start stop** |
| API 26 Keystore/storage instrumentation | **VERIFIED — 9/9** |
| API 26 VPN instrumentation | **VERIFIED — 2/2** |
| APK and test APK built | **VERIFIED — build successful, exit 0** |
| AVD boot and device properties | **VERIFIED — both AVDs** |
| Full API 35 instrumentation suite | **NOT RERUN** |
| Physical-device validation | **NOT VERIFIED — no device** |
| Real-backend acceptance | **NOT VERIFIED — no test backend/configuration** |
| Doze, handover, reboot, OEM | **NOT VERIFIED** |
| Runtime/source changes | **NONE MADE** |
| Emulators stopped | **VERIFIED — `adb devices -l` empty** |

---

## 7. Limitations

- API 35 VPN failure is classified from one fresh reproduction plus the API 26 differential; it is not an exhaustive OEM/platform matrix.
- The full API 35 suite was not rerun, so other instrumentation results remain unknown.
- The test-only fix has not been implemented or verified.
- No physical device was available; hardware-backed Keystore and OEM lifecycle behavior remain unverified.
- No staging/test backend or authorized physical test build was available.
- Doze, network handover, process death, reboot, and post-reboot behavior were not exercised.
- The prior 104-test JVM result is from Phase 2.3 and was not rerun in Phase 2.4.
- `sdkmanager` emitted non-blocking XML/toolchain warnings.
- `am instrument` exit code is unreliable; all results were classified from instrumentation output.

---

## 8. Final position

**ENVIRONMENT: RECOVERED (SESSION-ONLY).**
**API 35 KEYSTORE/STORAGE: 9/9 PASS.**
**API 35 VPN: FAILED AT TEST PRE-START STOP; CAUSE ISOLATED.**
**API 26 FOCUSED: 11/11 PASS.**
**FULL API 35 SUITE: NOT VERIFIED.**
**PHYSICAL / REAL BACKEND / LIFECYCLE: NOT VERIFIED.**
**POLICY / EVENT / M7: NOT READY.**
**OVERALL ANDROID M6: NOT READY.**

Phase 2.4 is complete as **environment recovery, focused runtime evidence, and FGS causal isolation**. It does not apply a fix, complete the full suite, close an owner gate, or authorize policy, event, or M7 work.
