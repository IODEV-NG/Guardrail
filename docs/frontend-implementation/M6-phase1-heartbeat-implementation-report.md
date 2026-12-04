# Android M6 — Phase 1 Heartbeat-Only Implementation Report

**Status:** IMPLEMENTED — JVM, BACKEND CONTRACT, LINT, BUILD, AND API 35 INSTRUMENTATION VERIFIED; PHYSICAL-DEVICE AND OEM VALIDATION NOT VERIFIED
**Date:** 2026-11-19
**Scope:** Android heartbeat-only phase of M6
**Primary references:** [`M6-android-implementation-readiness.md`](M6-android-implementation-readiness.md), [`M6-android-test-matrix.md`](M6-android-test-matrix.md), [`M6-android-implementation-plan.md`](M6-android-implementation-plan.md), [`docs/m6-plan.md`](../m6-plan.md), ADR-0016
**Milestone:** Android M6 — Heartbeat, protection state, and recovery. This report does not redefine backend M6 or complete the full Android M6 milestone.

---

## 1. Result

The heartbeat-only slice is implemented:

1. Canonical ES256-DER heartbeat signing with the existing Android Keystore device key.
2. Durable, fail-closed sequence persistence over the existing device identity `SharedPreferences` file and `commit()` path.
3. Authenticated heartbeat and status transport with strict response parsing.
4. Strict local-state-to-claim mapping for `DEGRADED`, `UNVERIFIED`, and `DISABLED`.
5. Five-minute in-service cadence with jitter and debounced transition reports.
6. Frozen identical retries for uncertain outcomes, bounded backoff, `429` `Retry-After`, and `503` handling.
7. Session-manager refresh coordination, revocation handling, and key-invalidation recovery.
8. Last server check-in and server-state presentation, restored from disk without changing local protection state.
9. Best-effort final `DISABLED` heartbeat that cannot delay VPN shutdown.
10. JVM and Android instrumentation coverage for the sequence, retry, recovery, concurrency, and shutdown requirements.

The full Android M6 milestone is **not complete**. Policy-backed `PROTECTED`, a non-zero policy acknowledgement, policy download, filtering, and durable event reporting remain out of scope and blocked or deferred as recorded in §12.

---

## 2. Preserved boundaries

| Boundary | Result |
|---|---|
| Local protection authority | `ProtectionState` and health evidence remain authoritative. The server response is stored only as check-in metadata. |
| Healthy M4 behavior | Remains `DEGRADED / PASS_THROUGH_NO_POLICY`. |
| `PROTECTED` | The phase-one mapper cannot emit `protected`; a local `PROTECTED` value is reported as `unverified`, and the payload rejects `protected` at policy version `0`. |
| Offline operation | No heartbeat is sent or fabricated while the service reports no physical network. The TUN is not stopped by heartbeat failure. |
| Server acknowledgement | Cannot upgrade local state, refresh DNS health, establish tunnel ownership, or bypass the 180-second freshness rule. |
| Missed heartbeat | Not treated as tampering or bypass. |
| Event queue / delivery | Not implemented. No Room, DataStore, or new database was added. |
| Background execution | No WorkManager, boot receiver, exact alarm, wake-lock loop, or automatic reboot restart. |
| Permissions / manifest | No new permission or manifest behavior. |
| Backend / schema / migration | No backend, schema, or migration change. |
| Public contracts | No API or CLI contract change. The only Gradle change is an internal `service:vpn` dependency on `core:data`. |
| Git / release | No staging, commit, push, deployment, or release. |

---

## 3. Backend contract used

The implementation targets the verified backend contract in [`docs/api-contracts.md`](../api-contracts.md), [`docs/m6-plan.md`](../m6-plan.md), and ADR-0016.

### 3.1 Endpoints

| Use | Contract |
|---|---|
| Heartbeat | `POST /api/v1/protection/heartbeat` |
| Status read | `GET /api/v1/protection/status?device_id=<canonical-uuid>` |
| Authentication | `Authorization: Bearer <access token>` plus the device signature in the heartbeat body |
| Heartbeat success | `200` with the strict six-field response |
| Error envelope | Stable `{"error":{"code","message","fields"?}}`; server copy is not surfaced as final UI copy |

### 3.2 Heartbeat request

Exactly these nine fields are sent:

```json
{
  "device_id": "uuid",
  "key_id": "uuid",
  "sequence": 1,
  "timestamp": "2026-11-19T12:00:00Z",
  "protection_state": "degraded",
  "vpn_state": "connected",
  "network_state": "online",
  "policy_version": 0,
  "signature": "base64 DER"
}
```

The signature is ES256-DER: ECDSA P-256 with SHA-256, DER-encoded, standard base64. The signed bytes are the approved canonical ASCII form, LF-separated with no trailing newline:

```text
guardrail-signature-v1
device_id=<canonical uuid>
key_id=<canonical uuid>
sequence=<base-10 integer>
timestamp=<YYYY-MM-DDTHH:MM:SSZ>
protection_state=<wire token>
vpn_state=<wire token>
network_state=<wire token>
policy_version=<base-10 integer>
```

The payload normalises UUIDs before signing. It accepts only a canonical UTC-seconds timestamp and rejects a policy version below zero. The HTTP body contains the same values that were signed; there is no post-signing rewrite.

### 3.3 Heartbeat response

The client requires exactly these fields and rejects unknown fields or unknown states:

```json
{
  "device_id": "uuid",
  "protection_state": "DEGRADED",
  "policy_version": 0,
  "sequence": 1,
  "last_heartbeat_at": "2026-11-19T12:00:02Z",
  "duplicate": false
}
```

`protection_state` is the stored server-evaluated state in uppercase form. It is displayed as a server fact, never copied into the local protection snapshot.

### 3.4 Error handling

| Server result | Local behavior |
|---|---|
| `200 duplicate: true` | Treated as an accepted heartbeat. The acknowledged sequence and server facts are stored. |
| `401 invalid_token` | Existing `AuthSessionManager.authorized` performs its single-flight refresh and replays the request once. A remaining `401` stops reporting with `SESSION_REQUIRED`; local DNS protection continues. |
| `401 invalid_signature` | Stops reporting, marks key invalidation recovery, and does not generate a replacement key. |
| `403 account_disabled` | Stops reporting with `ACCOUNT_DISABLED`; does not relabel local `DISABLED`. |
| `404 device_revoked` | Stops reporting, marks the stored identity revoked, and requires explicit re-enrollment. |
| `404 device_not_found` | Stops reporting as an identity/account recovery condition. |
| `409 sequence_conflict` | One controlled retry after a bounded delay using the next reserved sequence. No loop. |
| `409 sequence_replayed` | Terminal recovery. The client does not guess, reset, or reuse a sequence. |
| `409 timestamp_out_of_window` | Terminal reporting recovery. No timestamp rewrite and no replay with the same sequence. |
| `422` | Stops reporting as a contract error. |
| `429` | No immediate retry. Preserves `Retry-After` (clamped to 1 second–1 hour). |
| `503`, transport failure, or `5xx` | Temporary failure. Bounded backoff; session, policy, and local protection are preserved. |

The status route is implemented with the same bearer authentication and strict parsing. Current last-check-in presentation is driven by accepted heartbeat responses, so the UI does not require a status poll.

---

## 4. Claim mapping

The mapper reads only the local signal supplied by the VPN service. It never reads a previous server response or the UI title.

| Local state | Heartbeat claim | `vpn_state` | `network_state` | `policy_version` |
|---|---|---|---|---|
| `DEGRADED` | `degraded` | `connected` if tunnel ownership is current, otherwise `unknown` | `online` | `0` |
| `UNVERIFIED` | `unverified` | `connected` only with current tunnel ownership, otherwise `unknown` | `online` | `0` |
| `DISABLED` | `disabled` | `disconnected` | `online` | `0` |
| `PROTECTED` | `unverified` in this phase | ownership-based | `online` | `0` |
| `OFFLINE_OR_UNREACHABLE` | No request | — | — | — |
| No physical network | No request | — | — | — |

A skipped heartbeat does not reserve a sequence. On network recovery the next report is fresh; no old heartbeat is replayed.

---

## 5. Sequence persistence and retry design

### 5.1 Storage

The existing `guardrail.device.identity` `SharedPreferences` file remains the only storage. The sequence record is:

```text
format_version = 1
device_id
last_reserved_sequence
last_acknowledged_sequence?
last_successful_heartbeat_at?
last_server_state?
duplicate
```

`SharedPreferencesDeviceIdentityStore` implements both the identity and sequence interfaces. Every sequence mutation uses `commit()` synchronously. The sequence is scoped to the enrolled `device_id`; another device's record is rejected.

No Room, DataStore, database, or dependency was added.

### 5.2 Reservation

`reserveNext(deviceId)` under a process-wide lock:

1. Reads and validates the record.
2. Rejects a missing, corrupt, wrong-version, negative, inconsistent, or device-mismatched record.
3. Computes `max(last_reserved_sequence, last_acknowledged_sequence) + 1`.
4. Rejects exhaustion at `Long.MAX_VALUE`; no wraparound.
5. Persists the new reserved value with `commit()`.
6. Returns the sequence only after the write succeeds.

The coordinator reserves before creating the payload, signing, or sending. A failed commit sends nothing.

`initialize(deviceId)` is called only after successful enrollment. It establishes the fresh record that may begin at sequence 1. A missing record on an already-enrolled identity is **not** interpreted as a first reservation.

### 5.3 Crash and uncertainty behavior

| Boundary | Result |
|---|---|
| Crash before reservation | No sequence was consumed. |
| Crash after reservation, before signing/sending | A gap is left. The next process reserves `N+1`. |
| Crash after send, before response | The server may have accepted `N`; the next process reserves `N+1`. No reuse. |
| Timeout or transport uncertainty in the same process | The exact signed payload, timestamp, sequence, and signature bytes are retried once after 2 seconds. No re-signing and no new sequence. |
| `503` in the same process | Treated as uncertain and retried with the identical frozen request once, then normal bounded backoff. |
| Accepted response | `last_acknowledged_sequence`, server timestamp, server state, and duplicate flag are stored monotonically. A metadata write failure does not undo the accepted heartbeat, but the check-in presentation marks the acknowledgement as unstored. |
| Missing/corrupt record on an existing install | Reporting stops with recovery required. The app does not reset to 1 or silently create a new identity. |

Retries are single-flight under a mutex. The loop is one coordinator loop per running service, and the final report uses `tryLock()` so it cannot wait behind an in-flight heartbeat.

---

## 6. Scheduling and lifecycle

- Cadence: 300 seconds plus 0–30 seconds of jitter.
- One immediate report after the service starts reporting, then a debounced report on a meaningful local transition. The service status collector drops its initial emission so the start does not request a duplicate.
- Meaningful transitions are debounced by 1 second and conflated; health checks do not each create a report.
- Transient retry delays: 30, 60, 120, and 240 seconds, with a maximum of four scheduled retries before the loop stops in its current recovery state.
- `429` uses the server's `Retry-After` when present.
- No heartbeat request runs while the VPN foreground service is absent.
- Stopping the service cancels the scheduler, drains pending transition signals, and starts the final report asynchronously.
- The final `DISABLED` report is best effort: it has a 2-second timeout and is skipped if another send is in flight. VPN teardown never waits for network, refresh, acknowledgement, timeout, or retry.
- `onDestroy()` without a verified clean stop does not send a final report. It cannot claim a delivery that the OS did not allow.
- There is no WorkManager, boot receiver, exact alarm, or automatic restart.

---

## 7. Revocation, key invalidation, and sign-out

- `404 device_revoked` marks the stored device `REVOKED`; the UI shows the existing re-enrollment path and does not claim successful enrollment.
- `401 invalid_signature` and local Keystore `MISSING`/`INVALIDATED` stop reporting and require key/re-enrollment recovery. No replacement key is generated for the existing enrollment.
- A local sign-out stops reporting when the session is no longer authorized but is not presented as confirmed server-side device revocation.
- Keystore failures never delete the key automatically.
- Explicit re-enrollment clears the identity and its sequence together; the app does not reuse the old device's sequence for a new device.

---

## 8. Presentation

`heartbeatCheckIn` is a read-only app snapshot field. It carries:

- last successful server check-in time;
- server-evaluated state;
- accepted sequence;
- duplicate flag;
- reporting/recovery state;
- optional retained `Retry-After`.

The coordinator restores stored check-in metadata when it is constructed, so historical last check-in remains visible even before the VPN service starts. It does not restore a protection claim. Home displays server facts separately from local protection and shows recovery banners for session, account, revocation, key invalidation, and sequence/reporting recovery.

No token, signature, canonical payload, or key material is logged or rendered.

---

## 9. Files changed

### Production

| File | Change |
|---|---|
| `android/core/data/src/main/java/com/guardrail/core/data/Heartbeat.kt` | Strict payload, canonical bytes, signer, signal/claims, phase-one claim mapper. |
| `android/core/data/src/main/java/com/guardrail/core/data/HeartbeatSequence.kt` | Durable sequence record, reservation, acknowledgement, fail-closed recovery. |
| `android/core/data/src/main/java/com/guardrail/core/data/HeartbeatCoordinator.kt` | Reserve/sign/send loop, frozen retries, backoff, session/revocation recovery, cadence, final report, check-in state. |
| `android/core/data/src/main/java/com/guardrail/core/data/ProtectionApi.kt` | Authenticated heartbeat/status client and strict response DTO parsing. |
| `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt` | Sequence initialization on enrollment and heartbeat identity recovery operations. |
| `android/core/model/src/main/java/com/guardrail/core/model/Heartbeat.kt` | Check-in and reporting presentation models. |
| `android/core/model/src/main/java/com/guardrail/core/model/AppSnapshot.kt` | Read-only `checkIn` field. |
| `android/app/src/main/java/com/guardrail/android/SharedPreferencesDeviceIdentityStore.kt` | Real sequence persistence and identity/sequence clearing. |
| `android/app/src/main/java/com/guardrail/android/AppModule.kt` | Hilt bindings for sequence store and coordinator timing. |
| `android/app/src/main/java/com/guardrail/android/GuardrailViewModel.kt` | Combines check-in presentation without changing local state. |
| `android/feature/home/src/main/java/com/guardrail/feature/home/HomeScreens.kt` | Last check-in, server state, and recovery presentation. |
| `android/service/vpn/src/main/java/com/guardrail/service/vpn/GuardrailVpnService.kt` | Coordinator lifecycle, transition signals, network signal, and non-blocking final report. |
| `android/service/vpn/build.gradle.kts` | Internal `project(":core:data")` dependency. |

### Tests

| File | Coverage |
|---|---|
| `android/core/data/src/test/java/com/guardrail/core/data/HeartbeatContractTest.kt` | Golden canonical vector, UUID/timestamp/sequence/policy strictness, claim mapping, signing shape, cadence/retry bounds. |
| `android/core/data/src/test/java/com/guardrail/core/data/HeartbeatSequenceTest.kt` | First reservation, gaps across process death, missing/corrupt records, device mismatch, failed commit, monotonic acknowledgement, exhaustion, clearing. |
| `android/core/data/src/test/java/com/guardrail/core/data/HeartbeatCoordinatorTest.kt` | Accepted flow, server non-upgrade, frozen identical retries, timeout/`503`/`429`, refresh replay, missing session, replay/conflict, revocation, invalid signature/Keystore, concurrency, initial/transition scheduling, offline recovery, final DISABLED non-blocking. |
| `android/core/data/src/test/java/com/guardrail/core/data/HttpProtectionApiTest.kt` | Exact nine-field request, bearer auth, strict response fields/states, `429`/`503`, status request, malformed device ID. |
| `android/core/data/src/test/java/com/guardrail/core/data/DeviceIdentityTest.kt` | Enrollment sequence initialization and recovery integration. |
| `android/app/src/androidTest/java/com/guardrail/android/AndroidKeystoreDeviceKeyStoreTest.kt` | Real Android Keystore signature, real SharedPreferences sequence restart/corruption, clearing identity clears sequence, no backup. |

### Documentation

| File | Change |
|---|---|
| `docs/frontend-implementation/M6-phase1-heartbeat-implementation-report.md` | This report. |
| `docs/frontend-implementation/android-milestones.md` | M6 phase-one status and report link. |

No backend, schema, migration, manifest, permission, policy, signing-key, or external dependency file was changed.

---

## 10. Verification evidence

Environment:

```text
JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home
Project: /Users/iodev.ng/Desktop/Guardrail/android
Branch: main
```

### 10.1 Backend contract tests

```text
Command:
cd backend
uv run pytest tests/unit/test_heartbeat_schemas.py tests/contract/test_heartbeat_contract.py \
  tests/integration/test_heartbeat.py tests/security/test_replay.py \
  tests/integration/test_m7_events.py -q

Result: 92 passed
Exit code: 0
Status: VERIFIED
```

No backend file was modified.

### 10.2 JVM tests, development build, and lint

```text
Command:
cd android
./gradlew test :app:assembleDevelopmentDebug :app:lintDevelopmentDebug --no-daemon

Result: BUILD SUCCESSFUL
Tasks: 636 actionable (101 executed, 535 up-to-date)
Exit code: 0
Status: VERIFIED
```

Test reports, unique cases (debug/release variants not double-counted):

```text
core:data    113 tests, 5 skipped, 0 failures, 0 errors
core:model    18 tests, 0 skipped, 0 failures, 0 errors
service:vpn   40 tests, 0 skipped, 0 failures, 0 errors
app            7 tests, 0 skipped, 0 failures, 0 errors
total        178 tests, 5 skipped, 0 failures, 0 errors
```

The five skips are the existing opt-in local-backend integration tests; the required backend suite was run separately above.

Lint:

```text
0 errors, 33 warnings
```

No lint finding references a heartbeat or changed file.

### 10.3 Development APK

```text
Path: android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256: 76298a64d35134d505bf1c0372957bfc06e8c5935c290a9c7fe75d5576be07ec
Status: VERIFIED
```

### 10.4 Android instrumentation

```text
Command:
./gradlew :app:connectedDevelopmentDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.guardrail.android.AndroidKeystoreDeviceKeyStoreTest \
  --no-daemon

Device: m41-api35(AVD) - 15
Result: 9 tests passed
Exit code: 0
Status: VERIFIED (emulator runtime, not compilation only)
```

The instrumentation suite exercised real Android Keystore signing and verification, real `SharedPreferences` sequence persistence across store instances, corruption fail-closed behavior, and identity clearing.

---

## 11. Deviations from the approved plan

1. **No server-clock offset.** The plan recommended a conservative offset from the HTTP `Date` header. This phase uses the device UTC clock and formats the exact canonical timestamp. A `409 timestamp_out_of_window` stops reporting in recovery rather than retrying with a corrected clock. No backend or transport change was made to add this.
2. **Local `PROTECTED` maps to `unverified`.** The phase-one mapper conservatively refuses to emit `protected`, even if a future local value were present, because no M5 policy evidence exists. The payload also rejects `protected` at policy version `0`.
3. **Existing-install sequence absence requires re-enrollment.** There is no read-only server sequence field, so an identity with no sequence record fails closed. This is a planned D-01 consequence, not a silent upgrade path.
4. **Initial report state.** The service starts the loop after tunnel setup and requests health; the first report may be `UNVERIFIED` and is followed by a transition report after health evaluation. This is a fresh truthful report, not a queued stale one.

No other scope deviation was introduced.

---

## 12. Remaining limitations and dependencies

### Physical-device and OEM validation

**NOT VERIFIED.** The following were not tested on a physical device or across OEM families:

- Android Keystore signatures accepted by the real backend over staging.
- API 26 behavior and older Keystore implementations.
- Foreground-service interruption, Doze, screen-off, reboot, force-stop, and OEM battery management.
- Network handoff, airplane mode, VPN revocation by the OS, and real `Retry-After` timing.
- Clock skew beyond the JVM contract tests.

The only runtime Android environment used was the `m41-api35` emulator. Compilation of instrumentation tests was not counted as runtime verification; the nine tests above actually executed.

### M5 dependencies

Full Android M6 remains blocked by all 19 M5.2/M5.3 approvals:

- policy artifact, provenance, expiry, and signing-key approval;
- policy-backed `PROTECTED` and non-zero policy acknowledgement;
- filtering/category-completeness claims;
- policy download and validation.

### Deferred work

- Durable event queue and event delivery remain excluded. No storage mechanism is approved.
- No WorkManager, boot receiver, push notification, or automatic reboot protection.
- No status polling UI; the implemented status route is available but last check-in comes from accepted heartbeat responses.
- No backend changes were made for sequence recovery, clock offset, or event ownership.

---

## 13. Git state

The repository working tree was already entirely untracked in this workspace before this implementation (`git status` reports the top-level directories as untracked). Branch: `main`. No staging, commit, push, deployment, or release was performed. Pre-existing files were not reset, reverted, or cleaned.
