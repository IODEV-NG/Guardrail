# Android M6 Phase 2.4 — Runtime Validation Runbook

**Status:** **READY FOR LOCAL API 26/35 VALIDATION — SESSION-ONLY ENVIRONMENT; NO RUNTIME CHANGE**
**Date:** 2026-11-23
**Scope:** Reproducible local emulator validation of the existing Android APK, focused Keystore/storage tests, and VPN service tests.
**Boundary:** This runbook does not authorize a source fix, dependency change, policy integration, event reporting, M7 work, or a policy-backed `PROTECTED` claim.

---

## 1. What this runbook establishes

Use it to:

1. recover the existing Android SDK, JDK, and AVDs without persistent machine changes;
2. boot the API 35 and API 26 emulators;
3. install the current development debug APK and test APK;
4. run the focused Keystore/storage and VPN instrumentation classes;
5. capture enough log evidence to distinguish a product failure from a harness/platform failure;
6. stop the emulators and leave the working tree unchanged.

A passing focused run is **not** a full M6 acceptance. Physical-device, real-backend, Doze, handover, reboot, OEM, and full-suite evidence remain separate.

---

## 2. Prerequisites

- macOS host with the existing Android SDK at `$HOME/Library/Android/sdk`.
- Android Studio JBR at `/Applications/Android Studio.app/Contents/jbr/Contents/Home`.
- Existing AVDs `m41-api35` and `m41-api26`.
- No physical device required for the local procedure.
- No production credentials, account, key, policy artifact, or real contact data.
- No staging backend is contacted by these focused tests.

Check what exists before exporting anything:

```bash
ls -ld "$HOME/Library/Android/sdk"
ls -l "$HOME/Library/Android/sdk/platform-tools/adb"
ls -l "$HOME/Library/Android/sdk/emulator/emulator"
ls -ld "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
ls -1 "$HOME/.android/avd"
```

Do not conclude the SDK is missing because `ANDROID_HOME` is unset or `emulator` is not on PATH.

---

## 3. Session environment

Set these values only in the current shell:

```bash
export ANDROID_SDK_ROOT="$HOME/Library/Android/sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$ANDROID_SDK_ROOT/platform-tools:$ANDROID_SDK_ROOT/emulator:$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
```

Verify:

```bash
command -v adb
command -v emulator
java -version
"$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" --list_installed | sed -n '1,80p'
```

Expected:

- `adb` resolves to the SDK platform-tools or a compatible host install.
- `emulator` resolves to the SDK emulator.
- `java -version` reports the JBR (OpenJDK 21).
- `sdkmanager` lists the installed platform, build-tools, emulator, platform-tools, and system images.

`sdkmanager` may print an SDK XML version warning and a shell `integer expression expected` warning. If it still lists packages, record the warnings and continue. Do not install or upgrade packages to silence them.

Do **not** add these exports to a shell profile for this procedure.

---

## 4. Start the API 35 AVD

Use a full, no-snapshot boot so the result is repeatable:

```bash
"$ANDROID_SDK_ROOT/emulator/emulator" \
  -avd m41-api35 \
  -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -no-metrics
```

Run it as a background process and retain its log, for example:

```bash
mkdir -p android/app/build/phase24
"$ANDROID_SDK_ROOT/emulator/emulator" \
  -avd m41-api35 \
  -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -no-metrics \
  > android/app/build/phase24/api35-emulator.log 2>&1 &
```

Wait for boot:

```bash
SERIAL=emulator-5554
for i in $(seq 1 90); do
  boot=$("$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" \
    shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  [ "$boot" = "1" ] && break
  sleep 2
done

"$ANDROID_SDK_ROOT/platform-tools/adb" devices -l
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.build.version.sdk
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.build.version.release
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.product.model
```

Expected API 35 values:

```text
Serial: emulator-5554
SDK: 35
Release: 15
Model: sdk_gphone64_x86_64
```

Record the observed boot time from the emulator log. The Phase 2.4 run took approximately 104.6 seconds.

---

## 5. Start the API 26 AVD

Do not reuse the API 35 serial. Use port `5556`:

```bash
"$ANDROID_SDK_ROOT/emulator/emulator" \
  -avd m41-api26 -port 5556 \
  -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -no-metrics \
  > android/app/build/phase24/api26-emulator.log 2>&1 &
```

Wait for boot:

```bash
SERIAL=emulator-5556
for i in $(seq 1 90); do
  boot=$("$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" \
    shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  [ "$boot" = "1" ] && break
  sleep 2
done

"$ANDROID_SDK_ROOT/platform-tools/adb" devices -l
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.build.version.sdk
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.build.version.release
"$ANDROID_SDK_ROOT/platform-tools/adb" -s "$SERIAL" shell getprop ro.product.model
```

Expected API 26 values:

```text
Serial: emulator-5556
SDK: 26
Release: 8.0.0
Model: Android SDK built for x86_64
```

The Phase 2.4 run took approximately 52.6 seconds.

---

## 6. Build the current APKs

From `android/`:

```bash
cd android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDevelopmentDebug \
  :app:assembleDevelopmentDebugAndroidTest \
  --console=plain --no-daemon
```

Record the result and hashes:

```bash
APK="app/build/outputs/apk/development/debug/app-development-debug.apk"
TEST_APK="app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk"

shasum -a 256 "$APK"
shasum -a 256 "$TEST_APK"
```

If the build fails, stop and record the failure. Do not substitute an older APK without recording that it is older and which source state it represents.

---

## 7. Install and grant VPN consent

Install on each serial. Example for API 35:

```bash
ADB="$ANDROID_SDK_ROOT/platform-tools/adb"
SERIAL=emulator-5554
APK="android/app/build/outputs/apk/development/debug/app-development-debug.apk"
TEST_APK="android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk"

"$ADB" -s "$SERIAL" install -r "$APK"
"$ADB" -s "$SERIAL" install -r "$TEST_APK"
"$ADB" -s "$SERIAL" shell appops set \
  com.guardrail.android.dev.debug ACTIVATE_VPN allow
```

Verify:

```bash
"$ADB" -s "$SERIAL" shell appops get \
  com.guardrail.android.dev.debug ACTIVATE_VPN
```

Expected:

```text
ACTIVATE_VPN: allow
```

The appops grant is test-device state. It is not a product permission and must not be treated as a consent bypass in production.

---

## 8. Run the API 35 focused tests

### 8.1 Keystore/storage

```bash
"$ADB" -s emulator-5554 shell am instrument -w -r \
  -e class com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Expected Phase 2.4 result:

```text
OK (9 tests)
```

### 8.2 VPN service

```bash
"$ADB" -s emulator-5554 shell am instrument -w -r \
  -e class com.guardrail.android.VpnServiceIntegrationTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Current Phase 2.4 result: **FAILED / process crashed**, with:

```text
ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground()
```

This is the documented test-sequence failure. Do not report it as a pass. See [the FGS investigation](M6-phase2.4-foreground-service-investigation.md).

The failure is triggered by the test calling `GuardrailVpnService.stop(context)` before any successful start. A test-only correction is a separate change; this runbook does not apply it.

---

## 9. Run the API 26 focused tests

```bash
"$ADB" -s emulator-5556 shell am instrument -w -r \
  -e class com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner

"$ADB" -s emulator-5556 shell am instrument -w -r \
  -e class com.guardrail.android.VpnServiceIntegrationTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Expected Phase 2.4 result:

```text
OK (9 tests)   Keystore/storage
OK (2 tests)   VPN service
```

API 26 is the differential evidence that the same APKs and VPN test class can pass when the API 35 foreground deadline is not applied to the pre-start stop request.

---

## 10. Capture logs

Clear the buffer where supported, then run the class and capture:

```bash
"$ADB" -s "$SERIAL" logcat -b all -c 2>/dev/null || true

# run the instrumentation here

"$ADB" -s "$SERIAL" logcat -d -v threadtime \
  > "android/app/build/phase24/${SERIAL}-vpn-logcat.txt"
```

On API 26, `logcat -c` may fail with `failed to clear the 'main' log`; treat that as a log-buffer limitation, not a test failure. Continue with the instrumentation and capture whatever the buffer contains.

Search for the relevant signals:

```bash
grep -E -i \
  'ForegroundServiceDidNotStartInTime|foreground_start_failed|FATAL EXCEPTION|ANR in|GuardrailVpn|startForeground|RemoteServiceException|action.START|action.STOP' \
  "android/app/build/phase24/${SERIAL}-vpn-logcat.txt"
```

Do not include tokens, signatures, keys, query contents, or account data in evidence files.

---

## 11. Interpret the result correctly

`adb shell am instrument` can return exit `0` even when the test process crashes. Always inspect the output:

| Output | Classification |
|---|---|
| `OK (N tests)` and all expected tests listed | **PASS** for those tests |
| `Process crashed while executing ...` | **FAIL** |
| `INSTRUMENTATION_STATUS_CODE: -2` | **FAIL** |
| `FAILURES` or a stack trace | **FAIL** |
| Expected test missing | **NOT VERIFIED** |
| Shell exit `0` alone | **Not sufficient evidence** |

For the VPN class, a pass requires both `foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp` and `stoppingProtectionClosesTheTunnel` to report code `0` and the final `OK (2 tests)`.

---

## 12. Stop the emulators

```bash
"$ADB" -s emulator-5554 emu kill 2>/dev/null || true
"$ADB" -s emulator-5556 emu kill 2>/dev/null || true
sleep 3
"$ADB" devices -l
```

Expected final state: no attached emulator.

If an emulator already exited, `emu kill` may report a connection error; that is not a validation failure. Confirm `adb devices -l` is empty.

---

## 13. Physical-device procedure

Physical-device validation is **NOT AVAILABLE** in Phase 2.4. When a device is supplied:

```bash
"$ADB" devices -l
SERIAL=<physical-serial>
"$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk
"$ADB" -s "$SERIAL" shell getprop ro.product.manufacturer
"$ADB" -s "$SERIAL" shell getprop ro.product.model
"$ADB" -s "$SERIAL" install -r "$APK"
"$ADB" -s "$SERIAL" install -r "$TEST_APK"
"$ADB" -s "$SERIAL" shell appops set \
  com.guardrail.android.dev.debug ACTIVATE_VPN allow
```

Then run the same focused classes and record:

- manufacturer, model, build fingerprint, API level;
- whether the key is hardware-backed (do not infer it from a successful software key);
- FGS notification behavior, including notification-permission state on API 33+;
- whether the VPN test harness reproduces the pre-start stop issue;
- exact pass/fail/blocked result.

Do not describe an emulator result as physical-device or hardware-backed evidence.

---

## 14. Real-backend acceptance

No staging/test backend or authorized physical test build configuration exists in Phase 2.4.

Do not:

- edit the API base URL or build configuration to reach a backend;
- use production credentials or a production account;
- substitute a software-generated signature for Android-to-backend acceptance.

When a test backend and authorized test build are available, enroll a disposable test device, confirm one accepted heartbeat, verify the sequence increases, and confirm a server response cannot upgrade the local state to `PROTECTED`. Until then, record **BLOCKED — BACKEND/CONFIGURATION**.

---

## 15. Evidence record template

```text
Date/time:
Executor:
Repository branch / working-tree note:
APK path:
APK SHA-256:
Test APK SHA-256:
Package/version:
Device/emulator:
  Serial:
  Model:
  Android release / API:
  Image/build fingerprint:
  Boot time:
Session environment:
  ANDROID_SDK_ROOT:
  JAVA_HOME:
  adb version:
  emulator version:
Command:
Observed output:
Expected tests:
Tests run:
Failures:
Did the process crash?:
Log path:
Classification: PASS / FAIL / BLOCKED / NOT VERIFIED
Known limitation:
```

Attach only sanitized logs. Do not attach `.env` files, keys, tokens, signatures, account addresses, or query payloads.

---

## 16. Troubleshooting

| Symptom | Correct response |
|---|---|
| `emulator: command not found` | Use `$ANDROID_SDK_ROOT/emulator/emulator`; check the session PATH. Do not install a new emulator. |
| `Unable to locate a Java Runtime` | Set `JAVA_HOME` to the Android Studio JBR for this shell. Do not modify system Java. |
| Gradle cannot find the SDK | Confirm `android/local.properties` contains the existing `sdk.dir`; do not commit a new path. |
| `sdkmanager` prints XML/integer warnings but lists packages | Record the warning and continue. Do not upgrade command-line tools. |
| AVD never reaches `sys.boot_completed=1` | Read the emulator log; stop and record **BLOCKED — EMULATOR**. Do not claim a test result. |
| `adb devices` shows `offline` | Wait and recheck; do not run tests against an offline device. |
| `ACTIVATE_VPN` appops command fails | Record **BLOCKED — TEST SETUP**; do not edit the app to bypass consent. |
| API 35 VPN class crashes with FGS timeout | Preserve the log; this is the documented pre-start stop interaction. Do not suppress it. |
| `am instrument` exits 0 but output says `Process crashed` | Classify as **FAIL**. |
| API 26 `logcat -c` fails | Use `logcat -b all -c || true`; continue and record the limitation. |

After three failed attempts at the same check with the same error, stop and report the failure rather than making speculative changes.

---

## 17. Safety rules

- No source, manifest, Gradle, dependency, Room, event, policy, key, CDN, or migration change.
- No suppression of `ForegroundServiceDidNotStartInTimeException`.
- No weakening of foreground-service or VPN-consent requirements.
- No boot receiver, WorkManager, alarm, or automatic reboot restart.
- No production account, credential, key, policy artifact, or real contact data.
- No policy-backed `PROTECTED` claim.
- No M7 authorization inferred from a test run.
- Stop both emulators and confirm the working tree contains only intended documentation changes.

---

## 18. Verdict

**RUNBOOK READY FOR LOCAL API 26/35 VALIDATION.** API 26 focused tests pass; API 35 Keystore/storage tests pass; the API 35 VPN class is a known test-sequence failure pending a separately scoped test-only correction and full-suite rerun.

Physical-device, real-backend, Doze, handover, reboot, OEM, and release validation remain **NOT VERIFIED**.
