# Android M6 Phase 2.5 — VPN Instrumentation Harness Correction

**Status:** **CORRECTED — TEST-ONLY CHANGE; PRODUCTION SERVICE UNCHANGED**
**Date:** 2026-11-23
**Scope:** Remove the pre-start `ACTION_STOP` request from `VpnServiceIntegrationTest` without weakening consent, assertions, foreground-service requirements, or production behavior.
**Related:** [Phase 2.4 FGS investigation](M6-phase2.4-foreground-service-investigation.md) · [Phase 2.5 runtime validation](M6-phase2.5-runtime-validation.md) · [Phase 2.5 milestone review](M6-phase2.5-MILESTONE-REVIEW.md)

---

## 1. Confirmed finding

Phase 2.4 isolated the API 35 failure to the test's setup order:

```text
VpnServiceIntegrationTest.requireConsent()
  -> ActivityScenario.launch(MainActivity)
  -> GuardrailVpnService.stop(context)
  -> Thread.sleep(500)
```

`GuardrailVpnService.stop()` sends `ACTION_STOP` through `Context.startService()`:

```kotlin
fun stop(context: Context) {
    val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_STOP)
    context.startService(intent)
}
```

Before the test had ever started the service, that call created a service start with a foreground requirement. `onStartCommand()` handled `ACTION_STOP` and returned without calling `startForeground()`, so API 35 brought the service down and killed the process with `ForegroundServiceDidNotStartInTimeException`.

The pre-start stop was **not necessary** for the test:

- The test explicitly starts the service in each test method.
- `@After` already cleans up after a genuine start.
- The pre-test `stop()` was a defensive reset, not a consent check and not an assertion.
- It used the production stop command, which is designed for an already-running service.

The consent assertion remains separate and unchanged.

---

## 2. Exact change

Only one source file changed:

```text
android/app/src/androidTest/java/com/guardrail/android/VpnServiceIntegrationTest.kt
```

Diff against the preserved original:

```diff
--- VpnServiceIntegrationTest.kt.orig
+++ VpnServiceIntegrationTest.kt
@@
 import android.app.ActivityManager
 import android.content.Context
+import android.content.Intent
 import android.net.VpnService
@@
         )
         scenario = ActivityScenario.launch(MainActivity::class.java)
         scenario?.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
-        GuardrailVpnService.stop(context)
-        Thread.sleep(500)
+        stopExistingService()
     }
 
     @After
     fun stopService() {
-        GuardrailVpnService.stop(context)
-        Thread.sleep(500)
+        stopExistingService()
         scenario?.close()
     }
 
+    /**
+     * Do not call [GuardrailVpnService.stop] here: it sends ACTION_STOP through
+     * startService and can create a foreground-service start requirement before
+     * this test has started the service. stopService only tears down an existing
+     * instance and never starts one.
+     */
+    private fun stopExistingService() {
+        context.stopService(Intent(context, GuardrailVpnService::class.java))
+        Thread.sleep(500)
+    }
+
     @Test
     fun foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp() {
```

### 2.1 Original setup/teardown sequence

```text
@Before
  assert VPN consent
  launch MainActivity / RESUMED
  GuardrailVpnService.stop(context)   <-- starts service with ACTION_STOP
  sleep 500 ms
test
  GuardrailVpnService.start(context)  <-- ACTION_START
  assertions
@After
  GuardrailVpnService.stop(context)   <-- production stop
  sleep 500 ms
  close scenario
```

### 2.2 Corrected setup/teardown sequence

```text
@Before
  assert VPN consent
  launch MainActivity / RESUMED
  context.stopService(Intent(...))    <-- stops only if already running; never starts
  sleep 500 ms
test
  GuardrailVpnService.start(context)  <-- ACTION_START
  assertions
@After
  context.stopService(Intent(...))    <-- cleanup without a new start
  sleep 500 ms
  close scenario
```

The explicit `stoppingProtectionClosesTheTunnel` test still calls `GuardrailVpnService.stop(context)` after a genuine start. That is the test that verifies the production stop path; it was not removed or weakened.

---

## 3. Why the correction is safe

| Requirement | Result |
|---|---|
| Preserve consent test purpose | `VpnService.prepare(context)` assertion is unchanged. |
| Preserve cleanup after a genuine start | `@After` still stops an existing service, using `stopService()`. |
| Do not weaken assertions | No assertion or timeout changed. |
| Do not skip API 35 tests | Full API 35 suite ran 34/34. |
| Do not suppress/catch FGS exception | No catch or suppression added. |
| Do not modify production service | `GuardrailVpnService.kt` hash is unchanged. |
| Do not change VPN behavior | APK hash is unchanged; service/DNS code not edited. |
| Do not add permissions/manifest entries | Both manifest hashes unchanged. |
| Do not change Gradle/dependencies | `app/build.gradle.kts` hash unchanged. |

`Context.stopService()` does not create a service instance when none exists. It cannot produce a `startForegroundService()` obligation. If a service is already running, it tears it down; if it is absent, it is a no-op. That is exactly the cleanup semantic the test needs.

The production `ACTION_START` path remains:

```kotlin
fun start(context: Context) {
    val intent = Intent(context, GuardrailVpnService::class.java).setAction(ACTION_START)
    context.startForegroundService(intent)
}
```

`onStartCommand()` still calls `promoteToForeground()` before `startTunnel()` for a real start. No production line was moved or altered.

---

## 4. Files and hashes

### 4.1 Changed source

```text
android/app/src/androidTest/java/com/guardrail/android/VpnServiceIntegrationTest.kt
Original SHA-256: 90e03c93702205a752a366b48676f098d4c037a859ee8029be9d19b6c2476c5e
Corrected SHA-256: a5b48b0fc2e012f0faf1e40422afe462cc6299f2e406c0ad083d3463867d1a61
```

### 4.2 Unchanged production/config files

```text
GuardrailVpnService.kt  603e9c911289f57810c7867ed48cbb127d9ecf8916b2ebcb2db36e9f31abeb1c
app/AndroidManifest.xml f0daf0205e0af4f40fa9f90e6fd5ecbf0cd6f3f49f947f56f0e3bf58e693e582
vpn/AndroidManifest.xml 834fe3ebc212bf64a06054b2459a322d65ce2608e6e99d0a91e68c03b9759abf
app/build.gradle.kts   bbb6adb4fa87eefd303f993bd61ede382bddf09e54be586bacf2adc7ba9e16cc
```

These are byte-identical to the pre-Phase-2.5 hashes.

### 4.3 APK artifacts

```text
App APK
fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d
(identical to Phase 2.4)

Test APK
7e9c76f9d873f02a15b950fb1e8eb8021afc584fbb93548ab8b473097051ce86
(Phase 2.4 test APK was 3e88376c71a0b705daad2f67899a2b5f190e2be0d3b15930554a2c6ae2819c7e;
it changed only because the test source changed)
```

The production APK did not change. The test APK necessarily changed to contain the corrected harness.

---

## 5. Verification

The correction was compiled and executed:

```text
Build: :app:assembleDevelopmentDebug :app:assembleDevelopmentDebugAndroidTest
Result: BUILD SUCCESSFUL in 1m 25s
Exit code: 0
```

Runtime results are recorded in [M6-phase2.5-runtime-validation.md](M6-phase2.5-runtime-validation.md):

- API 35 full suite: **34/34 passed**.
- API 26 VPN regression: **2/2 passed**.
- API 26 Keystore/sequence regression: **9/9 passed**.

No production source, manifest, Gradle, dependency, database, policy, key, backend, or API file was edited.

---

## 6. Limitations

- No physical device was available.
- The test-only change was validated on the existing API 26 and API 35 AVDs only.
- The API 35 suite encountered one cold-boot/system-startup ANR before tests began; that attempt was not counted, and the settled retry passed 34/34.
- The production `promoteToForeground()` Boolean-return hardening noted in Phase 2.4 remains outside this milestone and was not changed.
- This correction removes a test setup defect; it does not complete physical, backend, Doze, handover, reboot, or OEM validation.

---

## 7. Verdict

**HARNESS CORRECTION: COMPLETE — TEST-ONLY, SAFE, AND VERIFIED.**

The test no longer issues a foreground-service stop before a service exists. The production startup path, foreground promotion, VPN routing, DNS behavior, permissions, and manifest declarations are unchanged.
