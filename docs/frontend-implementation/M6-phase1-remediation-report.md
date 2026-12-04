# Android M6 Phase 1 — F-01/F-02 Remediation Report

**Status:** IMPLEMENTED — JVM, LINT, DEVELOPMENT BUILD, AND FOCUSED API 35 INSTRUMENTATION VERIFIED; FULL INSTRUMENTATION AND PHYSICAL-DEVICE VALIDATION NOT VERIFIED
**Date:** 2026-11-21
**Scope:** Remediation of F-01 and F-02 from [`M6-phase1-security-acceptance-review.md`](M6-phase1-security-acceptance-review.md)
**Milestone:** Android M6 Phase 1 — heartbeat-only implementation

---

## 1. Result

Both findings are remediated:

1. **F-01:** Enrollment persistence and coordinator check-in restoration no longer perform disk-backed storage work on the caller's Main dispatcher.
2. **F-02:** `sequenceStore.initialize()` is checked. Enrollment no longer reports success when sequence initialization fails.

The protocol and local authority boundaries were not changed:

- canonical heartbeat bytes and ES256-DER signing are unchanged;
- sequence reservation, acknowledgement, and gap semantics are unchanged;
- identical-byte immediate retries are unchanged;
- backend endpoints and schemas are unchanged;
- five-minute scheduling, 180-second health freshness, protection-state authority, and best-effort final `DISABLED` reporting are unchanged;
- no policy-backed `PROTECTED`, event queue, WorkManager, boot receiver, permission, dependency, or configuration was added.

---

## 2. Root cause

### 2.1 F-01 — Main-thread persistence

`DeviceViewModel` is constructed with `Dispatchers.Main.immediate`. Its enrollment coroutine called `DeviceIdentityRepository.enroll()` on Main. `HttpApiClient` moved the network call to `Dispatchers.IO`, but execution resumed on Main, where the repository performed:

- the pending identity `SharedPreferences.commit()`;
- the completed identity `SharedPreferences.commit()`;
- `HeartbeatSequenceStore.initialize()` and its synchronous `commit()`.

Separately, `HeartbeatCoordinator` is a Hilt singleton first constructed during main-thread injection. Its constructor and `start()` called `restoreCheckIn()` synchronously, reading both the identity store and the persisted check-in state.

The writes were small, but they were still UI-thread disk I/O and could contribute to jank or an ANR under storage pressure.

### 2.2 F-02 — Ignored sequence initialization result

After a successful server registration, the repository wrote the completed active identity and then called:

```kotlin
sequenceStore?.initialize(response.deviceId)
```

The `Boolean` result was discarded. A failed sequence-record commit still produced `DeviceEnrollmentState.Enrolled` and a `DeviceResult.Success`. Heartbeat reporting later failed closed with `RECOVERY_REQUIRED`, but the enrollment UI had already reported success.

---

## 3. Implementation changes

### 3.1 Background dispatcher boundary

A qualified `@PersistenceDispatcher` binding was added in `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt` and supplied by `AppModule` as `Dispatchers.IO`.

`DeviceIdentityRepository` now receives that dispatcher. Its storage-facing suspend operations run under `withContext(persistenceDispatcher)`:

- `restore()`
- `enroll()`
- `retryEnrollment()` pending-name read
- `reenroll()`
- `markServerRevoked()`
- `listDevices()`
- `deviceDetail()`
- `revokeDevice()`

`HeartbeatCoordinator` also receives the qualified dispatcher. Check-in restoration is now scheduled with:

```kotlin
scope.launch(persistenceDispatcher) { restoreCheckIn() }
```

The coordinator no longer reads identity or check-in state synchronously from its constructor or `start()`. Repeated scheduling is coalesced while a restore job is active. A restored value cannot overwrite a newer in-memory accepted sequence.

No executor, thread, dependency, storage backend, or new scheduler was introduced. The existing `SharedPreferences.commit()` mechanism is retained.

### 3.2 Enrollment completion ordering

The successful registration path now follows this order:

1. The pending identity is persisted on the background dispatcher before the network request.
2. The server registration completes.
3. `sequenceStore.initialize(deviceId)` is executed.
4. Only if sequence initialization succeeds is the completed active identity committed.
5. Only after both persistence steps succeed is `DeviceEnrollmentState.Enrolled` published.

Sequence initialization and the completed identity write are synchronous within the same background block, so cancellation cannot split them between the two commits. If the sequence fails, the already-persisted identity remains **pending**, not active. A restart therefore restores `Uncertain`, never a partially initialized `Enrolled` state.

The strict ordering is intentional:

```text
pending identity commit
  -> server registration
  -> sequence initialize
  -> completed active identity commit
  -> Enrolled state
```

This keeps the completed active identity from existing before its sequence record. The pending identity is still persisted before sequence initialization.

### 3.3 Explicit sequence failure propagation

`initializeSequence(deviceId)` now:

- returns `true` when no sequence store is configured;
- returns the actual `HeartbeatSequenceStore.initialize()` result;
- converts storage exceptions to `false`;
- rethrows cancellation.

A `false` result produces `DeviceFailureKind.STORAGE`, leaves the pending identity in place, and does not publish `Enrolled`.

Retry remains deterministic:

- `retryEnrollment()` reads the persisted pending name;
- the same Keystore key is reused;
- the server registration is retried idempotently with the same public key;
- sequence initialization is retried for the same device ID;
- the completed identity is written only after sequence success.

No sequence is reset, no replacement key is generated, and no identity or sequence record is cleared automatically.

### 3.4 Already-enrolled phone check

A repeated `enroll()` on an active identity now performs a read-only sequence-record check. If the record is missing or unreadable, enrollment fails closed with `DeviceFailureKind.STORAGE` instead of reporting a usable enrolled device. This check does **not** call `initialize()`, so an existing installation is never silently assigned sequence 1.

### 3.5 Files changed

Production:

- `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt`
- `android/core/data/src/main/java/com/guardrail/core/data/HeartbeatCoordinator.kt`
- `android/app/src/main/java/com/guardrail/android/AppModule.kt`

Tests:

- `android/core/data/src/test/java/com/guardrail/core/data/DeviceIdentityTest.kt`
- `android/core/data/src/test/java/com/guardrail/core/data/HeartbeatCoordinatorTest.kt`

Documentation:

- `docs/frontend-implementation/M6-phase1-remediation-report.md`
- `docs/frontend-implementation/android-milestones.md`

No backend, schema, manifest, dependency, or configuration file was changed.

---

## 4. New regression tests

`DeviceIdentityTest` now covers:

1. Sequence initialization failure prevents success and leaves the identity pending.
2. Retry after a sequence failure reuses the identity, reuses the key, and completes deterministically.
3. A completed-identity persistence failure does not report success; retry recovers.
4. Sequence initialization observes only the pending identity and occurs before the completed identity is persisted.
5. Enrollment remains `Enrolling` while sequence persistence is blocked.
6. Enrollment persistence runs on the supplied background dispatcher.
7. Repeated enrollment fails closed if the sequence record is unavailable.

`HeartbeatCoordinatorTest` now covers:

8. Persisted check-in restoration runs off the calling thread.
9. Heartbeat reporting fails closed with `RECOVERY_REQUIRED` when the sequence was never initialized.

Existing enrollment, retry, concurrency, revocation, Keystore, sequence, retry, and shutdown tests remain in place.

---

## 5. Verification

Environment:

```text
JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home
Project: /Users/iodev.ng/Desktop/Guardrail/android
Branch: main
```

### 5.1 Focused regression tests

```text
Command:
./gradlew :core:data:test \
  --tests '*DeviceIdentityTest' \
  --tests '*HeartbeatSequenceTest' \
  --tests '*HeartbeatCoordinatorTest' \
  --console=plain --no-daemon

Result: BUILD SUCCESSFUL
Tests: DeviceIdentityTest 33, HeartbeatSequenceTest 11, HeartbeatCoordinatorTest 20
Total: 64 tests, 0 failures, 0 errors
Exit code: 0
Status: VERIFIED
```

### 5.2 All Android JVM tests, development APK, and lint

```text
Command:
./gradlew test :app:assembleDevelopmentDebug :app:lintDevelopmentDebug \
  --console=plain --no-daemon

Result: BUILD SUCCESSFUL
Executions across variants: 238
Unique test cases: 182
Unique results: 177 passed, 5 skipped, 0 failures, 0 errors
Exit code: 0
Status: VERIFIED
```

The five skips are the existing opt-in local-backend integration tests:

- `AuthBackendIntegrationTest`: 3;
- `DeviceBackendIntegrationTest`: 2.

Unique tests by module/class include:

```text
core:data   122
core:model   18
service:vpn  35
app           7
```

Lint:

```text
0 errors, 33 warnings
```

No lint error references the changed files or remediation.

### 5.3 Development APK

```text
Path: android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256: fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d
Status: VERIFIED
```

The hash was recomputed after the focused instrumentation run and the same APK was used for that run.

### 5.4 API 35 instrumentation

Device:

```text
Emulator: m41-api35
API: 35
Runtime: m41-api35(AVD) - 15
Package: com.guardrail.android.dev.debug
```

The full instrumentation command was attempted:

```text
./gradlew :app:connectedDevelopmentDebugAndroidTest --console=plain --no-daemon
```

It did not produce a valid complete-suite result. The runner reported 32 of 34 tests passing, then `VpnServiceIntegrationTest#foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp` crashed with:

```text
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
Context.startForegroundService() did not then call Service.startForeground()
```

The remaining VPN test did not run. The host command also exceeded the 10-minute tool limit while collecting results. This is recorded as **FAILED / NOT VERIFIED as a full suite**, not as a pass. It is consistent with foreground-service timing on this headless, single-core emulator; no remediation assertion failed before the crash.

A second non-VPN run also exceeded the host timeout at the final UI test and produced no final XML. That run is not counted.

The clean focused run used the final APK and test APK directly:

```text
adb shell am instrument -w -r \
  -e class com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner

Result: OK (9 tests)
Exit code: 0
Status: VERIFIED
```

The nine tests that actually ran and passed against the final APK were:

```text
AndroidKeystoreDeviceKeyStoreTest#reusesTheSameKeyAcrossInstancesAndDeletesOnlyOnRequest
AndroidKeystoreDeviceKeyStoreTest#sequenceSurvivesStoreInstancesAndFailsClosedWhenCorrupt
AndroidKeystoreDeviceKeyStoreTest#clearingIdentityAlsoClearsTheSequence
AndroidKeystoreDeviceKeyStoreTest#signsTheCanonicalVectorWithBackendCompatibleDer
AndroidKeystoreDeviceKeyStoreTest#createsNonExportableP256KeyWith91ByteSpki
AndroidKeystoreDeviceKeyStoreTest#missingKeyIsReportedAndNeverGeneratedImplicitlyByRead
AndroidKeystoreDeviceKeyStoreTest#metadataStorePersistsNoAccountAddressOrKeyMaterial
AndroidKeystoreDeviceKeyStoreTest#applicationDoesNotAllowBackup
AndroidKeystoreDeviceKeyStoreTest#wrongCurveAliasIsClassifiedInvalidatedAndNotReplaced
```

No other instrumentation test is claimed as passing.

---

## 6. Remaining limitations

### Platform and runtime limitations

- **NOT VERIFIED:** physical-device Keystore behavior and backend acceptance.
- **NOT VERIFIED:** API 26 behavior.
- **NOT VERIFIED:** Doze, screen-off, reboot, force-stop, VPN revocation by the OS, and OEM battery management.
- **NOT VERIFIED:** full API 35 instrumentation, because the existing VPN foreground-service test crashed on the headless emulator.
- **NOT VERIFIED:** real network handoff, real `Retry-After` timing, and clock skew beyond JVM tests.
- **NOT VERIFIED:** the optional backend integration tests, which were skipped by design.

### Scope limitations

- No server clock offset was added. `409 timestamp_out_of_window` remains a terminal reporting recovery condition.
- No durable event queue, WorkManager, boot receiver, or policy-backed `PROTECTED` state was added.
- The remediation does not alter the storage format. Existing corrupt or missing sequence records still fail closed rather than being reset.
- Full Android M6 remains blocked by the outstanding M5 approvals.

---

## 7. Git state

The repository working tree was already entirely untracked in this workspace before this remediation. Branch: `main`. No staging, commit, push, deployment, or release was performed. No pre-existing file was reset, reverted, or cleaned.
