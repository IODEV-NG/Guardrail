# Android M6 Phase 2.4 — Foreground-Service Investigation

**Status:** **REPRODUCED ON API 35 — CAUSE ISOLATED TO TEST-SEQUENCE FOREGROUND REQUIREMENT; NO RUNTIME CHANGE**
**Date:** 2026-11-23
**Scope:** Investigation of `ForegroundServiceDidNotStartInTimeException` observed in the API 35 VPN instrumentation class. No service, manifest, notification, VPN, Room, event, policy, or M7 change was made.
**Related:** [Environment assessment](M6-phase2.4-android-environment-assessment.md) · [Runtime validation runbook](M6-phase2.4-runtime-validation-runbook.md) · [Milestone review](M6-phase2.4-MILESTONE-REVIEW.md)

---

## 1. Finding

The API 35 failure is reproducible and is caused by the **test harness ordering**, not by the production `ACTION_START` path.

`VpnServiceIntegrationTest.requireConsent()` launches `MainActivity`, then calls `GuardrailVpnService.stop(context)` **before any successful service start**. `stop()` sends `ACTION_STOP` through `Context.startService()`.

On API 35 the system records that stop request as a foreground-service start that still has `startForegroundCount:0`. `GuardrailVpnService.onStartCommand()` handles `ACTION_STOP` by calling `stopProtection()` and returning `START_NOT_STICKY`; it does **not** call `startForeground()`, because a stop action should not need to become a foreground service. The system then brings the service down and throws the foreground-service timeout into the app process.

The same APK and same test class **pass both VPN tests on API 26**. That differential rules out the APK, the Keystore path, and a generic VPN-service defect as the cause of the API 35 failure.

This milestone does **not** apply a fix. It records the cause and the smallest separately scoped correction.

---

## 2. Exact failure

Observed in `android/app/build/phase24/vpn-instrumentation.txt`:

```text
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground():
ServiceRecord{d1012fe u0 com.guardrail.android.dev.debug/com.guardrail.service.vpn.GuardrailVpnService
c:com.guardrail.android.dev.debug}
```

Test-runner output:

```text
Process crashed while executing
foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp(
  com.guardrail.android.VpnServiceIntegrationTest
)

INSTRUMENTATION_STATUS: test=foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp
INSTRUMENTATION_STATUS_CODE: -2
INSTRUMENTATION_RESULT: shortMsg=Process crashed.
```

The shell command returned `0`. That is not a pass; the test process crashed. See the runbook's interpretation rule.

---

## 3. Evidence timeline

The following lines are from the fresh API 35 logcat captured during the focused run. Timestamps are device-local.

```text
11-21 14:11:04.599  558  1933 I ActivityManager:
Background started FGS: Allowed [
  callingPackage: com.guardrail.android.dev.debug;
  callingUid: 10209;
  uidState: TOP;
  uidBFSL: [BFSL];
  intent: Intent {
    act=com.guardrail.service.vpn.action.STOP
    cmp=com.guardrail.android.dev.debug/com.guardrail.service.vpn.GuardrailVpnService
  };
  code: PROC_STATE_TOP;
  targetSdkVersion: 35;
  callerTargetSdkVersion: 35;
  startForegroundCount: 0;
  bindFromPackage: null;
  isBindService: false
]

11-21 14:11:04.980  558  1931 W ActivityManager:
Bringing down service while still waiting for start foreground:
ServiceRecord{d1012fe u0 com.guardrail.android.dev.debug/com.guardrail.service.vpn.GuardrailVpnService
c:com.guardrail.android.dev.debug}

11-21 14:11:07.517  3364  3364 E AndroidRuntime:
FATAL EXCEPTION: main
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground():
ServiceRecord{d1012fe u0 com.guardrail.android.dev.debug/com.guardrail.service.vpn.GuardrailVpnService
c:com.guardrail.android.dev.debug}
```

Important facts from the same capture:

- The only Guardrail `ActivityManager` foreground-start line is for `action.STOP`.
- The line reports `startForegroundCount:0`.
- `Bringing down service while still waiting for start foreground` occurs before the app crash.
- No `foreground_start_failed` entry appears. The service's own `startForeground()` catch block was not the source of the recorded exception.
- A later thread-state sample references `GuardrailVpnService.establishTunnel` (`GuardrailVpnService.kt:162`) and `startTunnel$lambda$0` (`:143`). This is consistent with the test's later start racing the already-scheduled teardown; it does not make the run a pass, because the system had already decided to bring the service down.

The absence of a successful `ACTION_START` line is evidence that the test's start did not establish a stable foreground service before the timeout. It is not evidence that the production start path always fails; API 26 completes both tests.

---

## 4. Source path

### 4.1 Test setup starts with a stop

`android/app/src/androidTest/java/com/guardrail/android/VpnServiceIntegrationTest.kt`:

```kotlin
36  @Before
37  fun requireConsent() {
38      assertNull(
39          "VPN consent is not granted. Run: adb shell appops set " +
40              context.packageName + " ACTIVATE_VPN allow",
41          VpnService.prepare(context),
42      )
43      scenario = ActivityScenario.launch(MainActivity::class.java)
44      scenario?.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
45      GuardrailVpnService.stop(context)
46      Thread.sleep(500)
47  }
```

The first service command is therefore `ACTION_STOP` at line 45.

### 4.2 `stop()` uses `startService`, not `stopService`

`android/service/vpn/src/main/java/com/guardrail/service/vpn/GuardrailVpnService.kt`:

```kotlin
781  fun start(context: Context) {
782      val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_START)
783      context.startForegroundService(intent)
784  }
785
786  fun stop(context: Context) {
787      val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_STOP)
788      context.startService(intent)
789  }
```

`stop()` intentionally delivers a final `ACTION_STOP` to a running service so the service can perform best-effort final reporting and tear down the tunnel. That is reasonable when the service is already running. It is not a valid “cleanup before start” operation.

### 4.3 `ACTION_STOP` does not call `startForeground()`

```kotlin
88  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
89      when (intent?.action) {
90          ACTION_STOP -> {
91              stopProtection()
92              return START_NOT_STICKY
93          }
...
104     if (!running) {
105         promoteToForeground()
106         if (!startTunnel()) {
107             return START_NOT_STICKY
108         }
109     } else {
110         requestHealthCheck()
111     }
112     return START_STICKY
113 }
```

A stop action returns before the `promoteToForeground()` block. If the OS nevertheless requires this start to enter the foreground, the deadline expires.

### 4.4 `promoteToForeground()` is only on the start path

```kotlin
115  private fun promoteToForeground(): Boolean {
116      return try {
117          startForeground(NOTIFICATION_ID, buildNotification())
118          true
119      } catch (failure: Throwable) {
120          Log.e(TAG, "foreground_start_failed", failure)
121          monitor.permissionDenied()
122          stopSelf()
123          false
124      }
125  }
```

No `foreground_start_failed` entry appears in the captured log, so this catch block was not reached during the recorded failure.

---

## 5. Causal chain

1. The test launches `MainActivity` and grants VPN consent through the appops test setup.
2. Before any successful `ACTION_START`, the test calls `GuardrailVpnService.stop(context)`.
3. `stop()` calls `Context.startService()` with `ACTION_STOP`.
4. API 35 records a foreground-service start requirement for that service record with `startForegroundCount:0`.
5. The service handles `ACTION_STOP` by returning without `startForeground()`.
6. The system brings the service down while waiting for foreground promotion.
7. The process receives `ForegroundServiceDidNotStartInTimeException` and the instrumentation run crashes before it can prove a stable tunnel.
8. The test's later start may race the teardown, but the process is already being killed. The run is a failure.

The failure is therefore a **test-order/platform-interaction defect**, not evidence that `ACTION_START` is missing its foreground promotion.

---

## 6. Differential evidence

The same APK and test APK were installed on both images. The results:

| API | Keystore/storage | VPN service | Interpretation |
|---:|---|---|---|
| 26 | **9/9 passed** | **2/2 passed** | Same harness completes; no generic VPN or Keystore defect |
| 35 | **9/9 passed** | **FAILED / process crashed** | API 35 enforces the foreground deadline on the pre-start stop request |

API 26 result:

```text
OK (9 tests)     AndroidKeystoreDeviceKeyStoreTest
OK (2 tests)     VpnServiceIntegrationTest
```

API 35 result:

```text
OK (9 tests)     AndroidKeystoreDeviceKeyStoreTest
Process crashed  VpnServiceIntegrationTest
```

This differential is the strongest evidence in the package. It also shows that the nine Keystore/storage results are not invalidated by the VPN harness failure.

---

## 7. What is not the cause

The following are **not supported** as causes by the recorded evidence:

| Hypothesis | Evidence |
|---|---|
| The notification channel is missing | `onCreate()` creates it; API 26 start/stop passes; no channel exception in the API 35 log |
| `POST_NOTIFICATIONS` denial blocks foreground promotion | No notification-permission exception appears; the failure is a missed `startForeground()` deadline, not a notification rendering failure |
| `startTunnel()` throws before foreground promotion | The reported exception is `ForegroundServiceDidNotStartInTimeException`, not a tunnel exception; no tunnel failure stack precedes it |
| The APK or test APK is stale | Build succeeded; APK hashes recorded; both classes were installed on both APIs |
| The Keystore is at fault | Keystore tests pass 9/9 on both APIs |
| The service always fails to promote on API 35 | The failing start is `ACTION_STOP`; no successful `ACTION_START` was established in that run, so the production start path was not given a clean test |

### 7.1 Secondary source-level observation, not causal here

`onStartCommand()` ignores the `Boolean` returned by `promoteToForeground()`:

```kotlin
104  if (!running) {
105      promoteToForeground()
106      if (!startTunnel()) {
107          return START_NOT_STICKY
108      }
109  }
```

If `startForeground()` ever throws, `promoteToForeground()` logs `foreground_start_failed`, calls `stopSelf()`, and returns `false`, but `onStartCommand()` continues toward `startTunnel()`. That is a real latent hardening issue. It was **not** reached in this reproduction and must not be described as the cause. Any change would require a separate scoped runtime review.

---

## 8. Remediation options

No option below was implemented in Phase 2.4.

### Option A — Correct the test harness (recommended, smallest)

Scope: instrumentation source only; no product behavior change.

- Remove the unconditional `GuardrailVpnService.stop(context)` from `@Before`, or
- Replace it with a true pre-test cleanup that does not start the service, such as `context.stopService(Intent(...))`, after confirming the service is not running.
- Keep the existing `@After` cleanup, but ensure it does not start a stop action before a successful start in a fresh process.
- Re-run the full API 35 instrumentation class/suite.

Why this is recommended: it addresses the exact sequence that triggers the failure, preserves the production stop semantics, and does not suppress the exception or weaken foreground-service requirements.

### Option B — Harden the production command path (separate review)

Potential changes:

- Check the `promoteToForeground()` return value and return immediately when it is `false`.
- Make `stop()` distinguish “running service” from “no service” so a pre-start cleanup does not issue a foreground-required start.
- Add a service-state query or use `stopService()` where final reporting is not required.

This changes runtime behavior and is **not authorized** by Phase 2.4. It must be scoped, tested on API 26 and 35, and reviewed against the requirement that foreground-service failures remain surfaced, not suppressed.

### Option C — Suppress or ignore the exception

**Rejected.** It would hide a real platform requirement, weaken the service, and make the test result dishonest. No suppression is permitted.

---

## 9. Recommendation

1. Apply **Option A** under a separate test-only change.
2. Re-run `VpnServiceIntegrationTest` on API 35 and confirm both tests pass without changing service behavior.
3. Re-run the full API 35 instrumentation suite, not only the two VPN methods.
4. Keep the API 26 result as a regression check.
5. If Option A does not clear the failure, stop and collect a new timeline before considering any production hardening.

A passing VPN test after a test-only fix would validate the production `ACTION_START` path; it would not retroactively turn the failed run into a pass.

---

## 10. Limitations

- The API 35 run proves the test sequence and system teardown; it does not prove that every service-start path is correct on every API 35/OEM device.
- No physical device was available, so OEM foreground-service behavior is not tested.
- The full API 35 instrumentation suite was not rerun; only the Keystore class and VPN class were executed.
- The log identifies the stop-start requirement and the timeout, but it does not expose every internal `ActiveServices` decision; the causal chain is based on the source path and observed system messages.
- The test-only fix is a recommendation, not an implementation. No runtime, test, or configuration file was changed.

---

## 11. Verdict

**FGS FAILURE: REPRODUCED; CAUSE ISOLATED TO API 35 TEST-SEQUENCE FOREGROUND REQUIREMENT; PRODUCTION `ACTION_START` NOT PROVEN FAULTY; NO FIX APPLIED.**

The correct next step is a separately scoped test-harness correction, followed by API 35 full-suite rerun and API 26 regression. The exception must remain visible until the corrected sequence passes.
