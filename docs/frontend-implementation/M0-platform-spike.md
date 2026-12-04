# Guardrail — M0 Android Platform Spike

**Status:** Build path validated; device runtime validation BLOCKED.
**Scope:** Disposable technical spike only. No production Android project, Gradle module, filtering engine, blocklist, backend change, or release artifact was created.
**Environment date:** 2026-11-15.

---

## 1. What was built

A minimal Java Android application was packaged as a disposable APK to test platform primitives without adopting the production Kotlin/Compose architecture prematurely.

Files:

- `docs/frontend-implementation/m0-spike/AndroidManifest.xml`
- `docs/frontend-implementation/m0-spike/src/test/guardrail/m0/MainActivity.java`
- `docs/frontend-implementation/m0-spike/src/test/guardrail/m0/TestVpnService.java`

Generated, disposable outputs:

- `docs/frontend-implementation/.m0-build/` — compiled DEX, linked APK, aligned APK, debug keystore, signed APK.
- `docs/frontend-implementation/.m0-avd/` — AVD data, emulator logs, and spike result files.

The spike is not a production source tree and must not be promoted into the app. It has no real DNS filtering, no blocklist, no backend calls, no credentials, and no user data.

### Manifest

- Package: `test.guardrail.m0`
- `minSdkVersion 26`
- `targetSdkVersion 35`
- One exported launcher activity
- One non-exported `VpnService` guarded by `BIND_VPN_SERVICE`
- `allowBackup="false"` and cleartext traffic disabled

### What the spike attempts

`MainActivity`:

- Creates or loads an EC P-256 key in `AndroidKeyStore` with `SHA256withECDSA`, no user-authentication requirement.
- Exports the public key as SPKI DER and base64-encodes it with `NO_WRAP`.
- Builds the fixed `guardrail-signature-v1` canonical bytes used by the backend.
- Signs with `SHA256withECDSA` (DER ECDSA), base64-encodes the signature, and verifies locally and after reparsing the SPKI.
- Reports `KeyInfo.isInsideSecureHardware()` when available.
- Calls `VpnService.prepare()`.
- If consent already exists, starts `TestVpnService`.

`TestVpnService`:

- Builds a split-tunnel interface with a synthetic IPv4 DNS address/route and a synthetic IPv6 DNS address/route.
- Calls `establish()`.
- Opens a UDP socket and calls `protect()`.
- Reports `ESTABLISHED`, `ESTABLISH_NULL`, or an error, then closes the descriptor and stops itself.
- Overrides `onRevoke()` and logs it.

This is deliberately not a resolver. It does not read DNS packets, forward them, implement DoH/DoT, or filter anything.

---

## 2. Toolchain and build result

| Item | Value |
|---|---|
| Host | macOS, x86_64 emulator image |
| Java | JetBrains Runtime 21 from Android Studio (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`) |
| Android SDK | `$HOME/Library/Android/sdk` |
| Build tools | `36.0.0` |
| Compile platform | `android-36.1` (API 36) |
| Emulator | `37.2.13.0` |
| AVD image | `system-images;android-37.0;google_apis;x86_64` |
| AVD | `m0-api37`, `pixel_6`, x86_64 |
| Signed APK | `docs/frontend-implementation/.m0-build/m0.apk` |
| APK size | 16,811 bytes |
| APK SHA-256 | `0b8b6824c6f5c92dc018b43089f5da35932f66b0df85c4f99d27cabff2db4e64` |
| Package | `test.guardrail.m0` |
| Manifest min/target | `26` / `35` (confirmed with `aapt2 dump xmltree`) |
| Compile SDK reported by badging | `36` |

Build tool sequence used:

```text
aapt2 link -o base.apk --manifest AndroidManifest.xml -I <android-36.1/android.jar> --min-sdk-version 26 --target-sdk-version 35
javac -source 8 -target 8 -classpath <android.jar> -d classes <spike sources>
d8 --min-api 26 --lib <android.jar> --output dex <compiled classes>
zip <base.apk> classes.dex
zipalign -f 4 <base.apk> aligned.apk
apksigner sign --ks debug.keystore --out m0.apk aligned.apk
```

`aapt2 dump badging` reports package `test.guardrail.m0`, launchable activity `test.guardrail.m0.MainActivity`, target SDK 35, and compile SDK 36. `aapt2 dump xmltree` reports `minSdkVersion=26` and `targetSdkVersion=35`.

**Status: VERIFIED** for compiling, linking, dexing, aligning, signing, and inspecting the disposable APK.

---

## 3. Runtime attempt

### Device

- Emulator only: `sdk_gphone64_x86_64`, API 37 (Android 17), x86_64.
- No physical Android device was available.
- No API 26, 29, 31, 33, or 35 runtime image was available in the accepted AVD set.

### Attempt 1 — first cold boot

Commands (abridged; exact ADB invocations were issued against `emulator-5554`):

```text
emulator -avd m0-api37 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -wipe-data -accel on
adb -s emulator-5554 wait-for-device
adb -s emulator-5554 shell getprop sys.boot_completed
adb -s emulator-5554 install --no-incremental -r -g .m0-build/m0.apk
adb -s emulator-5554 shell appops get test.guardrail.m0
adb -s emulator-5554 logcat -c
adb -s emulator-5554 shell am start -n test.guardrail.m0/.MainActivity
adb -s emulator-5554 logcat -d -s GuardrailM0:I '*:S'
```

Observed:

```text
sys.boot_completed=1
adb install ...: cmd: Failure calling service package: Broken pipe (32)
cmd: Can't find service: appops
cmd: Can't find service: activity
cmd: Can't find service: package
```

The property said boot completed, but the Android system services needed to install and launch an app were missing. No APK was installed, no activity started, and no `GuardrailM0` output existed.

### Attempt 2 — clean retry with 4 GB RAM and 2 vCPUs

```text
emulator -avd m0-api37 -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot -wipe-data -accel on \
  -memory 4096 -cores 2
adb -s emulator-5554 shell service check package
adb -s emulator-5554 shell service check activity
adb -s emulator-5554 shell service check appops
adb -s emulator-5554 shell getprop sys.boot_completed
```

Observed at the last check:

```text
Service package: found
Service activity: found
Service appops: found
system_server: running
sys.boot_completed: <empty>
pm path test.guardrail.m0: <empty>
```

The package manager, activity manager, and app-ops services were present and `system_server` was alive, but the boot-complete property was not set. An install command was allowed to run for more than 180 seconds and did not return. A second install then returned:

```text
Performing Streamed Install
adb: failed to install .../m0.apk: Error: device is still booting.
INSTALL_EXIT=1
```

No successful install, launch, logcat result, or Keystore result exists.

**Runtime status: BLOCKED.** This is an environment/system-image failure, not evidence that the proposed architecture is invalid.

---

## 4. Investigation results

| # | Investigation | Result | Evidence |
|---|---|---|---|
| 1 | Kotlin, Compose, Material 3, modular structure | **NOT TESTED** | The spike is a Java APK. No Gradle project, Compose runtime, Hilt, Navigation, or module graph was created. Documentation review alone does not validate it. |
| 2 | Minimum SDK/API 26 compatibility | **CONDITIONALLY VALIDATED (build only)** | APK compiled with `minSdk 26`; no API 26 runtime existed. API 37 install/launch did not complete. |
| 3 | Keystore P-256 and exact `ES256-DER` format | **NOT VERIFIED** | The spike code exists, but no app launch produced `PUBKEY_B64`, `SIG_B64`, or `LOCAL_VERIFY`. Backend tests use software keys, not Keystore. |
| 4 | DNS-only `VpnService` routing, UDP/TCP, IPv4/IPv6, `protect()` | **NOT VERIFIED** | `establish()` was never reached. The spike does not implement a resolver, so TCP/UDP DNS behavior would still need a separate harness. |
| 5 | Consent, revocation, reboot, force-stop, battery saver, foreground service | **NOT VERIFIED** | No activity started; no consent dialog; no lifecycle observation. |
| 6 | WorkManager fallback and heartbeat cadence | **NOT VERIFIED** | WorkManager is not in the Java spike. Backend thresholds are documented, Android cadence is unmeasured. |
| 7 | Offline policy persistence and atomic application | **DESIGN ONLY** | No Room/file implementation was built. The decision record specifies validate → immutable snapshot → swap → persist → acknowledge, but it is not runtime-tested. |
| 8 | Local state evaluation and truthful reporting | **DESIGN ONLY** | Backend downgrade rules are verified; the client evaluator is not implemented. |
| 9 | Accessibility and Compose design-system support | **NOT VERIFIED** | No Compose UI, TalkBack, Switch Access, font-scale, contrast, or responsive test was run. The design package is absent (PLAN-01). |

No capability is marked validated merely because its documentation was reviewed.

---

## 5. Known limitations

1. The emulator’s system server did not become usable for package installation in either attempt. This environment cannot establish Android app runtime behavior.
2. API 37 is not the proposed minimum. Even a successful API 37 run would not prove API 26 behavior.
3. No physical device exists, so OEM background management, Doze, battery saver, hardware-backed keys, StrongBox, and real VPN revocation are unverified.
4. The spike uses a debug keystore to sign the APK; that is unrelated to the app’s device identity key.
5. The spike’s VPN builder is not a filtering engine. It does not parse DNS, implement TCP DNS, handle EDNS, resolve DoH/DoT, or enforce a policy.
6. No backend call was made from the device. The backend signature verifier was not exercised against an Android-produced key/signature because no runtime output was produced.
7. The Android emulator runs with software graphics and a constrained host; timing, battery, and background behavior are not representative.

---

## 6. Spike disposition

- Keep the spike and generated artifacts only as disposable evidence under `docs/frontend-implementation/`.
- Do not copy the Java activity or test service into the production tree.
- Do not treat the APK as a release candidate or a filtering prototype.
- Re-run the spike on a stable emulator or physical device before M3 (identity) and M4 (VPN/DNS) are considered validated.
- The retry did not install; do not treat this spike as runtime evidence. If a future attempt installs and launches, capture `adb logcat -d -s GuardrailM0:I '*:S'` and the app’s `files/m0-results.txt`, then update this document and `M0-validation-results.md` with the actual output and backend verification.

**Spike conclusion:** The disposable Android build path is validated. The platform runtime path is not. The architecture is neither rejected nor validated by this spike.
