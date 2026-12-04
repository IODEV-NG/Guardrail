# Android M6 Phase 2.4 — Android Environment Assessment

**Status:** **ENVIRONMENT RECOVERED — SESSION-ONLY; API 35 AND API 26 VERIFIED AVAILABLE**
**Date:** 2026-11-23
**Scope:** Read-only Android toolchain discovery, session environment recovery, AVD availability, and focused runtime checks. No application source, backend, schema, migration, dependency, database, policy, key, CDN, Room, event queue, WorkManager, boot receiver, alarm, or reboot-restart change was made.
**Preceding records:** [Phase 2.3 validation plan](M6-phase2.3-heartbeat-validation-plan.md) · [Phase 2.3 milestone review](M6-phase2.3-MILESTONE-REVIEW.md) · [Android milestones](android-milestones.md)

---

## 1. Outcome

The Android SDK was **not** absent. The earlier failures were caused by a shell environment that did not expose the SDK tools and by the host's default `java` being broken.

The session-only remedy is:

```bash
export ANDROID_SDK_ROOT="$HOME/Library/Android/sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$ANDROID_SDK_ROOT/platform-tools:$ANDROID_SDK_ROOT/emulator:$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
```

No persistent shell profile, machine setting, SDK package, AVD, Gradle file, `local.properties`, or application file was changed.

Both existing AVDs booted:

| AVD | Serial | Android | API | Result |
|---|---|---|---|---|
| `m41-api35` | `emulator-5554` | Android 15 | 35 | Booted; focused Keystore/storage tests passed |
| `m41-api26` | `emulator-5556` | Android 8.0.0 | 26 | Booted; focused Keystore/storage and VPN tests passed |

The APK under test was the existing development debug build:

```text
APK:      android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256:  fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d
Test APK: android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk
SHA-256:  3e88376c71a0b705daad2f67899a2b5f190e2be0d3b15930554a2c6ae2819c7e
Package:  com.guardrail.android.dev.debug
Version:  0.1.0-dev (versionCode 1), minSdk 26, targetSdk 35
```

---

## 2. Host and toolchain

| Item | Observed value | Evidence |
|---|---|---|
| Host OS | macOS (`darwin`) | Session environment |
| Project SDK path | `/Users/iodev.ng/Library/Android/sdk` | SDK directory inspection |
| Gradle SDK declaration | `android/local.properties` → `sdk.dir=/Users/iodev.ng/Library/Android/sdk` | File inspection; file unchanged |
| Java used for Gradle | Android Studio JBR, OpenJDK 21.0.10 | JBR path and successful Gradle builds |
| Default `/usr/bin/java` | Broken: “Unable to locate a Java Runtime.” | Direct invocation during discovery |
| `adb` | 37.0.1 / 1.0.41 | SDK platform-tools and host binary both present |
| Emulator | 37.2.13.0, build 16740729 | `emulator -version` |
| Gradle wrapper | 8.9 | Gradle daemon message |
| App SDK levels | `minSdk 26`, `compileSdk 35`, `targetSdk 35` | APK package dump |
| Physical device | None attached | `adb devices -l` |

The SDK directory was found by filesystem inspection, not by trusting an unset `ANDROID_HOME` or a missing PATH entry.

---

## 3. Installed SDK inventory

`sdkmanager --list_installed` completed with `JAVA_HOME` set to the Android Studio JBR. It emitted two non-fatal toolchain warnings:

```text
sdkmanager: line 173: test: : integer expression expected
Warning: This version only understands SDK XML versions up to 3 but an SDK XML file
of version 4 was encountered.
```

The installed-package output was still produced:

| Package | Version | Purpose |
|---|---:|---|
| `build-tools;34.0.0` | 34.0.0 | Build tools |
| `build-tools;36.0.0` | 36.0.0 | Build tools |
| `emulator` | 37.2.13 | Android Emulator |
| `platform-tools` | 37.0.1 | adb and device tools |
| `platforms;android-35` | 2 | API 35 platform |
| `platforms;android-36.1` | 1 | API 36.1 platform |
| `sources;android-36.1` | 1 | API 36.1 sources |
| `system-images;android-26;google_apis;x86_64` | 16 | API 26 emulator image |
| `system-images;android-35;google_apis;x86_64` | 9 | API 35 emulator image |
| `system-images;android-37.0;google_apis;x86_64` | 8 | API 37 emulator image |
| `system-images;android-37.0;google_apis_ps16k;x86_64` | 8 | 16 KB page-size API 37 image |

No package was installed, removed, or upgraded in this milestone.

### 3.1 AVDs

Both AVDs already existed:

| AVD | API | ABI | RAM | GPU setting | Notes |
|---|---:|---|---:|---|---|
| `m41-api35` | 35 | `x86_64` | 2048 MB | Disabled in AVD config | Started headless with SwiftShader |
| `m41-api26` | 26 | `x86_64` | 2048 MB | Disabled in AVD config | Started headless with SwiftShader |

The AVDs used a full, no-snapshot boot. Hypervisor.Framework was available (`emulator-check accel` → `accel: 0`).

---

## 4. Runtime availability checks

### 4.1 API 35 boot

Command:

```bash
SDK="$HOME/Library/Android/sdk"
ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK" \
  "$SDK/emulator/emulator" \
  -avd m41-api35 \
  -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -no-metrics
```

Observed:

```text
Boot completed in 104613 ms
Serial: emulator-5554
sys.boot_completed: 1
ro.build.version.sdk: 35
ro.build.version.release: 15
ro.product.model: sdk_gphone64_x86_64
```

The emulator was available to `adb` and accepted the built APK and test APK.

### 4.2 API 26 boot

Command:

```bash
SDK="$HOME/Library/Android/sdk"
ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK" \
  "$SDK/emulator/emulator" \
  -avd m41-api26 -port 5556 \
  -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -no-metrics
```

Observed:

```text
Boot completed in 52593 ms
Serial: emulator-5556
sys.boot_completed: 1
ro.build.version.sdk: 26
ro.build.version.release: 8.0.0
ro.product.model: Android SDK built for x86_64
```

Both emulators were stopped after evidence capture. `adb devices -l` was empty at the end.

### 4.3 Gradle SDK resolution

With the JBR selected, the project configured and built successfully:

```bash
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
PATH="$JAVA_HOME/bin:$PATH" \
./gradlew :app:tasks --no-daemon
```

Result: exit `0`.

The current APKs were then built:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:assembleDevelopmentDebug \
  :app:assembleDevelopmentDebugAndroidTest \
  --console=plain --no-daemon
```

Result:

```text
BUILD SUCCESSFUL in 1m 13s
232 actionable tasks: 232 up-to-date
```

Gradle therefore resolves the SDK through `android/local.properties` without requiring persistent `ANDROID_HOME`.

---

## 5. Focused runtime results

The APK and test APK were installed on each emulator. VPN consent was pre-granted to the debug package:

```bash
adb -s <serial> shell appops set \
  com.guardrail.android.dev.debug ACTIVATE_VPN allow
```

### 5.1 API 35

| Test class | Result | Evidence |
|---|---|---|
| `AndroidKeystoreDeviceKeyStoreTest` | **9/9 passed** | `OK (9 tests)` in `keystore-instrumentation.txt` |
| `VpnServiceIntegrationTest` | **FAILED / process crashed** | `ForegroundServiceDidNotStartInTimeException` in `vpn-instrumentation.txt` |

The API 35 VPN failure is investigated separately in [the Phase 2.4 investigation](M6-phase2.4-foreground-service-investigation.md). It is **not** recorded as a product pass.

### 5.2 API 26

| Test class | Result | Evidence |
|---|---|---|
| `AndroidKeystoreDeviceKeyStoreTest` | **9/9 passed** | `OK (9 tests)` in `api26-keystore-instrumentation.txt` |
| `VpnServiceIntegrationTest` | **2/2 passed** | `OK (2 tests)` in `api26-vpn-instrumentation.txt` |

API 26 therefore proves that the same APKs and the same VPN test harness can complete when the platform does not impose the API 35 foreground-start deadline on the test's pre-start stop request.

### 5.3 Instrumentation exit-code caveat

`adb shell am instrument` returned exit `0` even for the API 35 process crash. The shell exit code is **not** sufficient evidence of a passing test. The result must be read from the instrumentation output:

- `OK (N tests)` is a pass.
- `Process crashed`, `INSTRUMENTATION_STATUS_CODE: -2`, `FAILURES`, or missing tests are failures.
- A test that did not run is **NOT VERIFIED**, not passed.

---

## 6. Why the earlier environment report was misleading

The earlier report treated `emulator` as unavailable, `ANDROID_HOME`/`ANDROID_SDK_ROOT` as unset, and `/usr/bin/java` as unusable. All three observations were true **for that shell**, but they did not prove the SDK was missing:

| Earlier observation | Actual condition |
|---|---|
| `emulator: command not found` | SDK emulator existed at `$SDK/emulator/emulator`; it was not on PATH |
| `ANDROID_HOME` / `ANDROID_SDK_ROOT` unset | SDK existed; Gradle found it through `local.properties` |
| `/usr/bin/java` failed | Android Studio JBR provided a working JDK 21 |
| No attached device | AVDs existed but had not been started |
| Full API 35 suite failed | Emulator was available; a specific test-order/FGS interaction failed |

This assessment supersedes the environment statements in Phase 2.3, not its validation conclusions. The physical-device, real-backend, Doze, handover, reboot, and OEM gaps remain.

---

## 7. What was not changed

- No SDK package installed, removed, or upgraded.
- No AVD created or edited.
- No global or persistent environment variable set.
- No `~/.zshrc`, `~/.bashrc`, or system profile edited.
- No `android/local.properties`, Gradle file, manifest, Kotlin source, or test source edited.
- No application data manually altered beyond the normal install/appops test setup.
- No backend, schema, migration, database, policy artifact, key, CDN, event queue, Room, WorkManager, boot receiver, alarm, or reboot restart added.
- No policy-backed `PROTECTED` claim.
- No M7 authorization inferred.

The emulator state and appops grant are disposable test-environment state on the local AVDs, not production configuration.

---

## 8. Remaining environment gaps

| Gap | Status | Consequence |
|---|---|---|
| Physical Android device | **NOT AVAILABLE** | No hardware-backed Keystore, OEM lifecycle, or physical FGS evidence |
| Test/staging backend | **NOT CONFIGURED / NOT VERIFIED** | No Android-generated heartbeat accepted by a real backend |
| Full API 35 instrumentation | **NOT RERUN** | Only focused Keystore and VPN classes are evidenced |
| API 35 VPN test | **FAILED / TEST-HARNESS CAUSE IDENTIFIED** | Full suite remains incomplete until the test sequence is corrected and rerun |
| Doze, handover, reboot, OEM battery behavior | **NOT VERIFIED** | No lifecycle matrix evidence |
| Auth expiry / real revocation | **NOT VERIFIED** | JVM evidence only |
| Host SDK manager warnings | **OBSERVED, NON-BLOCKING** | Tool versions are internally inconsistent but package discovery and builds work |

---

## 9. Verdict

**ANDROID ENVIRONMENT: RECOVERED FOR LOCAL API 26 AND API 35 VALIDATION — SESSION-ONLY, NO RUNTIME CHANGE.**

The SDK, JDK, platform-tools, emulator, both AVDs, and Gradle SDK resolution are available. The earlier “SDK missing” conclusion was an environment/PATH/JDK problem. API 26 focused instrumentation is fully green for the tested classes; API 35 focused Keystore/storage instrumentation is green, while the VPN class fails at a test-sequence/FGS interaction documented in Phase 2.4.

Physical-device, real-backend, full-suite, Doze, handover, reboot, OEM, and release validation remain **NOT VERIFIED**.
