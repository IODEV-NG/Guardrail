# Android M6 Phase 2.5 — Runtime Validation

**Status:** **API 35 FULL SUITE 34/34 PASSED; API 26 FOCUSED REGRESSION 11/11 PASSED**
**Date:** 2026-11-23
**Scope:** Execute the corrected VPN harness on API 35 and API 26 and verify production integrity. No production source or behavior changed.
**Related:** [Harness correction](M6-phase2.5-harness-correction.md) · [Milestone review](M6-phase2.5-MILESTONE-REVIEW.md)

---

## 1. Artifacts

```text
App APK
android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256: fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d

Test APK
android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk
SHA-256: 7e9c76f9d873f02a15b950fb1e8eb8021afc584fbb93548ab8b473097051ce86

Package: com.guardrail.android.dev.debug
Version: 0.1.0-dev (versionCode 1)
SDK: minSdk 26, targetSdk 35
```

The app APK is byte-identical to Phase 2.4. The test APK changed because the harness source changed.

---

## 2. API 35

### 2.1 Device

```text
AVD: m41-api35
Serial: emulator-5554
Android: 15
API: 35
Model: sdk_gphone64_x86_64
Boot: 64041 ms (this run)
```

### 2.2 Cold-boot attempt — not counted

The first post-boot invocation started while the emulator was still settling. It produced no per-test status:

```text
INSTRUMENTATION_RESULT: shortMsg=Process crashed.
INSTRUMENTATION_CODE: 0
```

Logcat showed system-wide startup pressure and:

```text
ANR in com.guardrail.android.dev.debug
Reason: Process ... failed to complete startup
```

Phone and System UI also ANRed. This attempt is recorded as an **environment failure before tests began**, not as a product or harness failure. It is not counted as a pass or a regression.

### 2.3 Full suite — counted

After stopping the app, clearing target data, restoring VPN consent, and allowing a 30-second settle, the complete suite ran to completion:

```text
Command:
adb -s emulator-5554 shell am instrument -w -r \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner

Result:
Time: 518.107
OK (34 tests)
INSTRUMENTATION_CODE: -1
Shell exit: 0
```

Per-class coverage:

| Class | Tests | Passed |
|---|---:|---:|
| `AndroidKeystoreDeviceKeyStoreTest` | 9 | 9 |
| `AndroidKeystoreSessionStoreTest` | 5 | 5 |
| `DnsEngineDeviceTest` | 3 | 3 |
| `GuardrailAppTest` | 15 | 15 |
| `VpnServiceIntegrationTest` | 2 | 2 |
| **Total** | **34** | **34** |

The previously failing VPN methods both passed:

```text
foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp  -> code 0
stoppingProtectionClosesTheTunnel               -> code 0
```

### 2.4 FGS evidence

The full-suite log shows a real `ACTION_START` request:

```text
11-23 02:29:06.703 ActivityManager:
Background started FGS: Allowed [
  callingPackage: com.guardrail.android.dev.debug;
  uidState: TOP;
  intent: Intent {
    act=com.guardrail.service.vpn.action.START
    cmp=.../GuardrailVpnService
  };
  targetSdkVersion: 35;
  startForegroundCount: 0
]
```

The subsequent VPN bind is also recorded:

```text
11-23 02:29:44.747 ActivityManager:
Background started FGS: Allowed [
  callingPackage: android;
  intent: Intent {
    act=android.net.VpnService
    cmp=.../GuardrailVpnService
  };
  startForegroundCount: 1;
  bindFromPackage: ...;
  isBindService: true
]
```

There is no:

- `ForegroundServiceDidNotStartInTimeException`
- `Bringing down service while still waiting for start foreground`
- `foreground_start_failed`
- `FATAL EXCEPTION` from the Guardrail process

The old stop-before-start path is absent. The `ACTION_START` path reaches foreground promotion and completes.

### 2.5 Supplementary focused run

A focused VPN invocation also reached:

```text
TestRunner: run finished: 2 tests, 0 failed, 0 ignored
```

The host shell was cut off by a 180-second command limit after the device tests had finished, so the saved focused stdout is incomplete. The **authoritative** result is the complete 34/34 suite above; the focused log is supplementary only.

---

## 3. API 26

### 3.1 Device

```text
AVD: m41-api26
Serial: emulator-5556
Android: 8.0.0
API: 26
Model: Android SDK built for x86_64
Boot: 24885 ms (this run)
```

### 3.2 VPN regression

```text
Time: 17.38
OK (2 tests)
INSTRUMENTATION_CODE: -1
Exit: 0
```

Both tests passed:

```text
foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp  -> code 0
stoppingProtectionClosesTheTunnel               -> code 0
```

### 3.3 Keystore and sequence regression

```text
Time: 1.105
OK (9 tests)
INSTRUMENTATION_CODE: -1
Exit: 0
```

This includes:

- key generation and non-exportability;
- canonical signature verification;
- key reuse across store instances;
- wrong-curve invalidation without replacement;
- sequence persistence and fail-closed corruption handling;
- identity clearing also clearing sequence;
- no-backup application flag;
- metadata minimization.

API 26 total for this regression: **11/11 passed**.

### 3.4 Log signals

No `ForegroundServiceDidNotStartInTime`, `foreground_start_failed`, Guardrail `FATAL EXCEPTION`, or `ANR in com.guardrail` was found in the API 26 log capture.

---

## 4. Production integrity

### 4.1 Production hashes unchanged

```text
GuardrailVpnService.kt   603e9c911289f57810c7867ed48cbb127d9ecf8916b2ebcb2db36e9f31abeb1c
app/AndroidManifest.xml  f0daf0205e0af4f40fa9f90e6fd5ecbf0cd6f3f49f947f56f0e3bf58e693e582
vpn/AndroidManifest.xml  834fe3ebc212bf64a06054b2459a322d65ce2608e6e99d0a91e68c03b9759abf
app/build.gradle.kts     bbb6adb4fa87eefd303f993bd61ede382bddf09e54be586bacf2adc7ba9e16cc
```

These match the pre-Phase-2.5 values.

### 4.2 Production behavior checks

| Check | Result |
|---|---|
| Production `ACTION_START` path unchanged | **VERIFIED** — `GuardrailVpnService.kt` hash unchanged |
| `startForeground()` immediate on real startup | **VERIFIED by source inspection** — `promoteToForeground()` is still called before `startTunnel()` |
| FGS requirements weakened | **NO** — no catch, suppression, manifest, or permission change |
| VPN routing/DNS behavior changed | **NO** — service and DNS sources unchanged |
| New permissions/manifest declarations | **NO** — manifest hashes unchanged |
| Dependency/Gradle changes | **NO** — build file hash unchanged |
| Backend/API/schema/migration changes | **NO** |
| Room/event/policy/signing changes | **NO** |

### 4.3 Test-only diff

The only source diff is in `VpnServiceIntegrationTest.kt`; the full diff is recorded in [the harness correction](M6-phase2.5-harness-correction.md).

---

## 5. Interpretation

The Phase 2.4 diagnosis is confirmed by execution:

1. API 26 passed before the correction, showing the VPN code was functional.
2. API 35 failed only when setup sent `ACTION_STOP` before the test's `ACTION_START`.
3. Replacing pre-test teardown with `stopService()` removed that start request.
4. The corrected API 35 suite passed all 34 tests, including both VPN tests.
5. The app APK hash did not change.

This demonstrates that the failure was in the instrumentation setup, not in the production foreground-service start path.

---

## 6. Limitations

- The API 35 first post-boot attempt was an environment ANR and was not counted; the settled retry is the recorded result.
- No physical device was available.
- No test/staging backend or authorized physical test build was available.
- The full API 26 suite was not run; only the VPN and Keystore/sequence classes affected by this work were run.
- Doze, network handover, process death, reboot, post-reboot behavior, and OEM variations remain **NOT VERIFIED**.
- The API 35 suite took 518.107 seconds on a loaded headless emulator; timing is not a performance claim.
- The production `promoteToForeground()` Boolean-return hardening noted in Phase 2.4 remains separate and was not changed.

---

## 7. Verdict

**API 35: 34/34 PASSED.**
**API 26 VPN + KEYSTORE/SEQUENCE: 11/11 PASSED.**
**PRODUCTION APK: UNCHANGED.**
**PRODUCTION SERVICE/MANIFEST/GRADLE: UNCHANGED.**
**PHYSICAL/REAL-BACKEND/LIFECYCLE: NOT VERIFIED.**

The harness correction is verified on both available APIs, and the production path remains intact.
