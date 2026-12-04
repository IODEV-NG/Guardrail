# Android M6 Phase 1 — Security and Contract Acceptance Review

**Status:** READ-ONLY AUDIT COMPLETE
**Date:** 2026-11-20
**Scope:** Heartbeat-only Android M6 Phase 1
**Implementation reviewed:** `docs/frontend-implementation/M6-phase1-heartbeat-implementation-report.md`
**Audit rule:** No application, backend, schema, dependency, or configuration file was modified. This document is the only write.

---

## 1. Final recommendation

### REMEDIATE (narrow)

The backend sequence contract and the core safety properties are sound. There is **no identified security-blocking defect** in the protocol, local protection authority, or sequence replay design. Gaps are accepted by the backend, so reserving before signing is safe and a crash cannot permanently desynchronise a device merely by skipping a sequence.

Acceptance should nevertheless wait for two concrete, narrow fixes:

1. **F-01:** Move enrollment-time sequence initialization and coordinator check-in restoration off the Android main thread.
2. **F-02:** Check the result of `HeartbeatSequenceStore.initialize()` during enrollment instead of ignoring it.

Two further findings are real deviations from the literal audit criteria but are compensated by the backend gap contract:

- **F-03:** A frozen retry is not process-durable. A process death abandons the payload and the next process sends a higher sequence. This is safe because the backend accepts gaps.
- **F-04:** The immediate uncertain retry reuses the exact sequence and bytes, but subsequent backoff attempts reserve a new sequence and create a fresh heartbeat. This is safe but means not every operation called a “retry” is an idempotent replay.

The missing HTTP `Date` offset (**F-05**) is a documented limitation. It is operationally undesirable but does not create a sequence, replay, or protection-state vulnerability. Full M6 remains blocked independently by the M5 policy approvals.

---

## 2. Backend sequence contract — conclusive findings

### 2.1 Source inspected

| File | Functions/definitions inspected |
|---|---|
| `backend/app/services/heartbeat_service.py` | `classify_sequence`, `HeartbeatService.accept`, `HeartbeatService._classify_after_race`, `_parse_canonical_timestamp`, `_outside_skew_window`, `evaluate_effective_state` |
| `backend/app/repositories/devices.py` | `DeviceRepository.heartbeat_identity`, `DeviceRepository.advance_heartbeat`, `HeartbeatIdentity` |
| `backend/app/schemas/heartbeat.py` | `HeartbeatRequest`, `HeartbeatResponse`, `MAX_SEQUENCE`, canonical timestamp validator |
| `backend/app/security/device_signature.py` | `verify_heartbeat_signature`, `payload_digest` |
| `backend/app/models/devices.py` | `Device.last_sequence`, `Device.last_heartbeat_digest` |
| `backend/migrations/versions/f3a91b7c2d84_m6_heartbeat_identity.py` | Digest column and 32-byte constraint |

### 2.2 Answers

| Question | Result | Evidence |
|---|---|---|
| Must sequences be exactly consecutive? | **No.** | `classify_sequence` returns `new` for any `sequence > last_sequence`. `advance_heartbeat` guards on `Device.last_sequence < sequence`. There is no `last_sequence + 1` check. |
| May sequences contain gaps? | **Yes.** | A request at sequence `5` against `last_sequence = 0` passes the gate and writes `5`. `test_concurrent_increasing_sequences_are_monotonic` uses sequences `5` and `6`; the resulting stored value is `6`. |
| Identical sequence and identical signed bytes | **Idempotent `200 duplicate: true`.** | The digest is SHA-256 of the canonical signed bytes. `classify_sequence` compares it with `hmac.compare_digest`. The duplicate path returns without an UPDATE. |
| Identical sequence with different bytes | **Rejected `409 sequence_conflict`.** | Equal sequence, stored digest present, digest differs. The database identity is unchanged. |
| Older sequence | **Rejected `409 sequence_replayed`.** | `sequence < last_sequence` returns `replay`. |
| Equal sequence with no stored digest | **Rejected `409 sequence_replayed`.** | Identity cannot be proven, so the server does not grant idempotency. |
| Locally reserved but never transmitted sequence | **May be skipped safely.** | Any higher sequence is accepted. The backend never requires the missing number. |

**Ordering detail:** sequence identity is classified before the timestamp window. A byte-identical retry of an already accepted heartbeat remains a duplicate even if a delayed retry would otherwise be outside the clock window. This is exercised by `test_retry_outside_skew_window_is_still_duplicate`.

### 2.3 Supporting backend tests

| Test | What it proves |
|---|---|
| `test_duplicate_sequence_is_idempotent_200` | Same sequence and exact body produce `duplicate: true`, with no sequence/timestamp/digest change. |
| `test_same_sequence_different_payload_is_refused` | Same sequence with different canonical bytes is `sequence_conflict`. |
| `test_older_sequence_is_refused` | A lower sequence is `sequence_replayed` and does not alter the stored sequence. |
| `test_equal_sequence_without_stored_digest_is_not_a_duplicate` | Missing digest cannot be treated as a duplicate. |
| `test_concurrent_identical_sequence_writes_once` | Concurrent identical requests write once and return one duplicate. |
| `test_concurrent_different_payload_same_sequence_conflicts` | Concurrent same-sequence/different-bytes requests yield one `200` and one `409`. |
| `test_concurrent_increasing_sequences_are_monotonic` | Increasing, non-consecutive sequences are accepted under the monotonic gate. |
| `test_replay_after_restart_is_refused` | Replay identity is in the database, not process memory. |
| `test_sequence_exhaustion_is_explicit` | `BIGINT` exhaustion does not wrap. |

There is no dedicated test named “gap accepted.” The implementation itself is unambiguous, and the concurrent `5`/`6` test exercises a non-consecutive start. This is a test-naming/coverage observation, not an ambiguity in the contract.

### 2.4 Concrete crash scenario

Assume:

```text
Server: last_sequence = 41, last_heartbeat_digest = digest(41)
Local:  last_reserved_sequence = 41, last_acknowledged_sequence = 41
```

1. The client calls `reserveNext`.
2. The store writes `last_reserved_sequence = 42` and the `SharedPreferences.commit()` succeeds.
3. The process is killed before signing or sending sequence 42.
4. On restart, `reserveNext` computes `max(42, 41) + 1 = 43`.
5. The client signs and sends sequence 43.
6. The backend receives `43 > 41`, so classification is `new`; if the timestamp is valid, the gate writes `last_sequence = 43`.

**Result: accepted.** The unused 42 is a legitimate gap. The same is true if the process dies after sending 42 but before receiving the acknowledgement: if 42 was accepted, the server is at 42 and 43 is accepted; if 42 never arrived, the server is at 41 and 43 is still accepted.

**If gaps were not accepted**, this design would fail: the restart would send 43 after a server expecting 42, receive a sequence error, and repeatedly advance locally without ever catching up. Recovery would require explicit re-enrollment or an administrative sequence repair. The current implementation therefore depends on the verified gap semantics, and those semantics prevent permanent desynchronisation from reservation-before-send.

### 2.5 When sequence refusal can still occur

A skipped reservation does not cause refusal. Refusal remains possible when the local sequence record is **behind** the server, for example after restoring stale local storage while the server retained a higher sequence. That produces `sequence_replayed`; the client stops in `RECOVERY_REQUIRED` and does not invent a reset. Explicit re-enrollment clears the old identity and sequence. This is fail-closed, not silent resynchronisation.

---

## 3. Sequence persistence audit

### 3.1 Source inspected

| File | Functions inspected |
|---|---|
| `android/core/data/src/main/java/com/guardrail/core/data/HeartbeatSequence.kt` | `PersistentHeartbeatSequenceStore.initialize`, `reserveNext`, `acknowledge`, `readCheckIn`, `readValidated`, `write`, `clear` |
| `android/app/src/main/java/com/guardrail/android/SharedPreferencesDeviceIdentityStore.kt` | `HeartbeatSequencePersistence.read/write/clear`, `initialize`, `reserveNext`, `acknowledge`, `readCheckIn`, identity `write`/`clear`, all sequence keys |
| `android/app/src/main/java/com/guardrail/android/AppModule.kt` | `provideDeviceIdentityStore`, `provideDeviceIdentityStoreBinding`, `provideHeartbeatSequenceStore`, `provideDeviceIdentityManager`, `provideHeartbeatTiming` |
| `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt` | `enroll`, `reenroll`, `restore`, `markServerRevoked`, `markKeyInvalidated` |
| `android/app/src/main/java/com/guardrail/android/DeviceViewModel.kt` | `enroll`, `reenroll`, injected dispatcher use |
| `android/core/data/src/main/java/com/guardrail/core/data/AuthSessionRepository.kt` | `authorized` |
| `android/core/data/src/main/java/com/guardrail/core/data/HttpApiClient.kt` | `request` and `withContext(Dispatchers.IO)` boundary |

### 3.2 Results

| Check | Result | Finding |
|---|---|---|
| `commit()` result checked for reservation/acknowledgement | **PASS** | `SharedPreferencesDeviceIdentityStore.write` returns `editor.commit()`. `PersistentHeartbeatSequenceStore.reserveNext` converts `false` to `SequenceFailure.STORAGE`. The acknowledgement path reports `false`. |
| Failed reservation prevents transmission | **PASS** | `HeartbeatCoordinator.attempt` returns terminal recovery on any `SequenceReservation.Failure` before payload creation, signing, or network send. Tested by `a failed commit returns no sequence and no request`. |
| Allocation atomic against concurrent requests | **PASS in the supported single-process runtime** | `PersistentHeartbeatSequenceStore` uses a lock on the singleton store instance around read/validate/write. `HeartbeatCoordinator.sendNow` uses a `Mutex`; Hilt supplies one coordinator and one identity-store singleton. The service has no `android:process`. `concurrent sends are serialised and allocate different sequences` passes. Multi-process operation is not supported or tested. |
| Sequence cannot roll backwards after process death | **PASS** | The next value is `max(lastReservedSequence, lastAcknowledgedSequence) + 1`. A successful reservation is committed before return. Missing or corrupt data fails closed. Tests cover death after reservation and after acknowledgement. |
| Missing values fail closed | **PASS** | No record returns `NOT_INITIALIZED`. `initialize` is the only path that establishes sequence 1. |
| Corrupt/inconsistent values fail closed | **PASS** | Version mismatch, device mismatch, negative values, acknowledgement greater than reservation, missing device/reserved keys, and unreadable storage all return a failure (or throw and become `CORRUPT`). Tests: `corrupt or inconsistent records fail closed`, `a record for another device cannot be reused`, instrumentation `sequenceSurvivesStoreInstancesAndFailsClosedWhenCorrupt`. |
| Crash between reservation and frozen-payload persistence | **PASS for safety, with durability limitation** | There is no persisted frozen payload. A crash at this point leaves a reserved gap; the next process reserves the next number and the backend accepts it. See §2.4. |
| Persistence does not block the main thread | **FAIL — F-01** | See below. |
| Device replacement cannot inherit old sequence | **PASS** | `reenroll` revokes the old server device, deletes the Keystore key, then calls `identityStore.clear()`, which calls `sequences.clear()` before removing identity keys. `initialize(newDeviceId)` refuses a record belonging to another device. Even if sequence clearing fails, a device mismatch prevents reuse and heartbeat fails closed. |
| Enrollment handles sequence-initialization failure | **FAIL — F-02** | See below. |

### 3.3 F-01 — main-thread persistence

**FAIL, LOW/MEDIUM severity, no sequence-safety impact.**

`DeviceViewModel` is constructed with `Dispatchers.Main.immediate` from `AppModule.provideAuthDispatcher`. Its `enroll()` coroutine calls `DeviceIdentityRepository.enroll()`. After the network request returns through `HttpApiClient`'s IO boundary, execution resumes on the caller's Main dispatcher, where the repository:

- writes the completed identity using the synchronous `SharedPreferences.commit()` path, and
- calls `sequenceStore.initialize(response.deviceId)`, which performs another synchronous `commit()`.

Separately, `HeartbeatCoordinator.init` calls `restoreCheckIn()` synchronously. The coordinator is a Hilt singleton first constructed during main-thread ViewModel/service injection, so that disk read can also occur on the main thread. The heartbeat send loop itself is correctly on `Dispatchers.Default`, and final reporting is launched on that scope.

The requirement “persistence work does not block the main thread” is therefore not met end to end. The writes are small and bounded, and no ordering or replay invariant depends on them, but they are still disk I/O on the UI thread and can contribute to jank or an ANR under storage pressure.

### 3.4 F-02 — initialization result discarded

**FAIL, LOW severity, fail-closed.**

In `DeviceIdentityRepository.enroll`, after a successful server registration and identity write:

```kotlin
sequenceStore?.initialize(response.deviceId)
```

The Boolean result is ignored. If the sequence-record commit fails, the repository still returns `DeviceResult.Success` and sets `Enrolled`. The device has no usable sequence record; the heartbeat coordinator later fails closed with `RECOVERY_REQUIRED`. There is no accidental sequence 1 and no transmission without a reservation, so this is not a replay vulnerability, but enrollment reports success while server check-in cannot start.

The existing test `successful enrollment sends the contract and stores only local metadata` asserts that `initialize` was called, but the fake always returns `true`; no test covers a false initialization result.

### 3.5 Crash-point matrix

| Crash point | Persistent state | Next action | Expected backend result |
|---|---|---|---|
| Before reservation commit | Previous sequence | Reserve `previous + 1` | Accepted |
| During/after reservation commit, before signing | Reserved `N` | Reserve `N + 1` | Accepted as a gap |
| After signing, before first send | Reserved `N`; frozen payload only in memory | New process reserves `N + 1` | Accepted as a gap |
| After first send, before response | Reserved `N`; server may be at `N` | New process reserves `N + 1` | Accepted if `N` was accepted or not; no reuse |
| After response, before acknowledgement write | Reserved `N`; server at `N` | New process reserves `N + 1` | Accepted; last-check-in metadata may be stale |
| During acknowledgement write | Reserved `N`; server at `N` | Next reservation still uses reserved `N` | Accepted at `N + 1` |
| Sequence record missing/corrupt | No trustworthy sequence | Fail closed; explicit re-enrollment | No request |

A crash cannot make the locally reserved value move backwards in normal operation. Loss of the entire record is treated as untrusted, not as sequence 1.

---

## 4. Retry and payload durability

### 4.1 Source inspected

- `HeartbeatCoordinator`: `sendNow`, `sendLocked`, `attempt`, `transmit`, `send`, `isUncertain`, `classify`, `runLoop`, `sendFinalDisabledReport`.
- `Heartbeat.kt`: immutable `HeartbeatPayload` and `SignedHeartbeat`, `HeartbeatSigner.sign`.
- `AuthSessionRepository.authorized`.
- `HttpProtectionApi.heartbeat`.
- `HeartbeatCoordinatorTest` and `HttpProtectionApiTest`.

### 4.2 Results

| Check | Result | Evidence |
|---|---|---|
| Exact canonical bytes retained for an uncertain immediate outcome | **PASS** | `attempt` creates one immutable `SignedHeartbeat`. `transmit` calls `send(signed)` twice after a `code == 0` or `503` failure. No re-signing occurs. Tests compare sequence, timestamp, and signature across both calls. |
| Immediate retry does not allocate another sequence | **PASS** | `transmit` receives the already-signed object; `reserveNext` is outside the retry and is not called again. |
| Authentication refresh does not mutate the heartbeat | **PASS** | `sessions.authorized` invokes the supplied request lambda twice with different bearer tokens. Both invocations carry the same `SignedHeartbeat`. `401 refreshes once and replays the exact signed heartbeat` passes. |
| Frozen payload survives process death | **FAIL — F-03** | No signed payload, sequence+timestamp record, or retry ledger is persisted. A process death abandons the in-memory payload. This is safe because the next process sends a higher sequence and the backend accepts gaps. It is not an exact-retry guarantee across process death. |
| Scheduled backoff retry reuses the same sequence | **FAIL — F-04 (literal criterion)** | Only the immediate 2-second retry is frozen. After a `Retryable` result the loop waits, then calls `sendNow` again, which reserves a new sequence and generates new timestamp/bytes. This is a fresh report, not an idempotent replay. No sequence is reused. |
| Definitive rejection distinguished from uncertainty | **PASS** | `409 sequence_replayed`, `409 timestamp_out_of_window`, `422`, `401 invalid_signature`, `404`, and `403 account_disabled` are terminal categories. `code 0`, `503` and other `5xx` are retryable. `409 sequence_conflict` gets one bounded new-sequence recovery. |
| Retry/recovery loops cannot run forever | **PASS by code inspection** | `MAX_RETRY_ATTEMPTS = 4`; after the fourth scheduled retry the loop returns. Terminal results return immediately. `429` waits are clamped to 1–3600 seconds. There is no automated test for the exact maximum-attempt termination. |
| Final DISABLED report cannot delay teardown | **PASS** | `stop()` cancels the loop and launches the final report without joining. The final path uses `tryLock()`; if a heartbeat owns the mutex it is skipped. It is wrapped in a 2-second timeout. Tests assert `stop` returns in under 500 ms with an in-flight request and with an unavailable network. |

### 4.3 Retry nuance

The implementation’s actual retry model is:

```text
First send
  definite success                 -> accepted
  uncertain (network/503)          -> exact same bytes once after 2 s
  after that, if still retryable   -> return to loop
Loop backoff                       -> new signal, new sequence, new timestamp, new signature
```

This is safe under the backend’s gap semantics and avoids sending a stale timestamp indefinitely. It does not satisfy a strict interpretation of “all retries reuse the same frozen payload,” and no frozen payload can survive process death. The implementation report should not describe every backoff attempt as an idempotent retry.

---

## 5. Timestamp behavior

### 5.1 Generation and validation

| Item | Value |
|---|---|
| Android clock | `Clock.systemUTC()` from `AppModule.provideClock` |
| Format | Exactly `yyyy-MM-dd'T'HH:mm:ss'Z'`, UTC, seconds precision |
| Android validation | Regex plus `Instant.parse(value).toString() == value` |
| Backend schema | Exact 20-character `YYYY-MM-DDTHH:MM:SSZ`; invalid calendar dates rejected |
| Backend window | Absolute difference from database `now()`, default ±120 seconds (`heartbeat_clock_skew_seconds`) |
| Ordering | Sequence classification precedes timestamp validation |
| Server offline threshold | Separate `heartbeat_warn_after_seconds`, default 600 seconds |

### 5.2 Clock moving backwards

- A backwards jump within 120 seconds is accepted; the timestamp remains internally valid.
- A backwards jump beyond 120 seconds produces `409 timestamp_out_of_window`.
- The local sequence has already been reserved, so that sequence is consumed locally but not stored by the server. The next sequence is still higher, so no server-side sequence rollback occurs.
- Local health evidence independently treats clocks before `sessionStartedAt`, future observations, or observations before the session as `INVALID`; the heartbeat path does not refresh health evidence.

### 5.3 Server rejection and recovery

`timestamp_out_of_window` is classified as terminal `RECOVERY_REQUIRED`. The loop stops; the VPN service continues protecting locally. Correcting the device clock and restarting the protection service creates a new loop, which reserves the next sequence and can report normally. No sequence is reset and no old payload is reused.

**Finding:** recovery is possible without silently resetting sequence state, but it is not directly exposed as a “retry check-in” action. The Home banner for `RECOVERY_REQUIRED` says to “Set up this phone again,” which is broader than necessary for a timestamp error and could lead the user to revoke and re-enroll when restarting the service after correcting the clock would suffice. This is a **UX limitation**, not a security or sequence-correctness failure.

### 5.4 Missing HTTP `Date` correction

**FAIL against the implementation plan — F-05, LOW, documented.**

`M6-android-implementation-plan.md` Step 3 called for a `ServerClock` or `Date`-header offset. No such source exists in `HeartbeatCoordinator`, `HttpProtectionApi`, or `HttpApiClient`; the canonical timestamp is generated solely from the device clock.

This limitation is acceptable for the heartbeat-only phase **only if** it is explicitly accepted as operational risk:

- it cannot cause sequence reuse, a false `PROTECTED`, or local protection changes;
- it can stop check-ins when the device clock is wrong by more than 120 seconds;
- recovery requires correcting the clock and restarting reporting;
- the user-facing recovery copy should be narrowed.

Do not add clock synchronization or protocol fields as part of this review. The safe disposition is to accept the limitation for Phase 1 and amend the plan/test matrix, or implement the already-approved `Date` offset in a separate scoped change.

---

## 6. Local protection authority

### 6.1 Source inspected

- `HeartbeatCoordinator`: all accepted/terminal paths, `mutableCheckIn.update`, `terminal`.
- `HeartbeatClaimMapper` in `Heartbeat.kt`.
- `GuardrailViewModel.state` and `ProtectionSnapshot`.
- `HomeScreens.kt`: top-level state and the separate “Server reports” evidence row.
- `ProtectionState.kt`: `LocalProtectionMonitor`, `ProtectionEvaluator`, `LocalProtectionStatus`.
- `HealthEvidence.kt`: `HealthEvidencePolicy.freshness`.
- `GuardrailVpnService`: signal provider and monitor transitions.
- Tests: `server acknowledgement never changes the local claim or upgrades state`, `HeartbeatClaimMapper` tests, backend `test_offline_copy_does_not_assert_tampering`.

### 6.2 Results

| Authority check | Result | Finding |
|---|---|---|
| Upgrade local protection to `PROTECTED` | **PASS** | Heartbeat responses are stored in `HeartbeatCheckIn.serverState`; the protection snapshot uses `LocalProtectionMonitor.status` for `state` and evidence. `ProtectionSnapshot.displayState` requires a live local state, fresh evidence, and all four evidence checks. The phase-one mapper never emits `protected`. |
| Refresh DNS health evidence | **PASS** | No heartbeat path calls `forwardingHealthy`, `upstreamFailure`, or `updateEvidence`. Only service health results do. |
| Override 180-second freshness | **PASS** | The heartbeat path does not modify `healthEvidenceAt` or `healthFreshness`. `HealthEvidencePolicy.MAX_AGE_SECONDS = 180` is the only local freshness rule for display. The UI also renders a stale-health banner. |
| Re-establish tunnel ownership | **PASS** | `tunnelOwned` comes from `LocalProtectionMonitor`; heartbeat success/failure never writes it. |
| Turn pass-through into filtering protection | **PASS** | `policyVerified` remains false in the M4 path. Heartbeat always sends policy version 0, and no response can set `policyVerified`. |
| Treat missed heartbeats as tampering | **PASS** | A skipped/offline heartbeat only changes `HeartbeatReportingState`; local state remains. Backend offline evaluation and the offline alert copy do not assert tampering. |
| Server acknowledgement updates UI only as a separate fact | **PASS** | `GuardrailViewModel` writes `lastHeartbeatAt` into the protection snapshot for display, but `displayState` does not use it. Home labels the server value “Server reports” separately from local protection. |

**No server success or failure path feeds the local protection evaluator.**

---

## 7. Scheduling and shutdown

### 7.1 Source inspected

- `GuardrailVpnService`: `startHeartbeatReporting`, `stopHeartbeatReporting`, `currentHeartbeatSignal`, `failClosed`, `stopProtection`, `onRevoke`, `onDestroy`, `establishTunnel`, `registerNetworkCallback`, service companion actions.
- `HeartbeatCoordinator`: `start`, `stop`, `sendFinalDisabledReport`, `runLoop`.
- `service/vpn/src/main/AndroidManifest.xml`.
- Repository-wide search for `WorkManager`, `BOOT_COMPLETED`, `RECEIVE_BOOT_COMPLETED`, `AlarmManager`, and `JobScheduler`: no matches.

### 7.2 Results

| Check | Result | Finding |
|---|---|---|
| Only one heartbeat in flight | **PASS** | `sendMutex.withLock` serialises normal sends; final reporting uses `tryLock` and skips if occupied. Concurrent test allocates different sequences and completes serially. |
| Five-minute schedule only while VPN service is active | **PASS** | The loop is started only from `startHeartbeatReporting` after a tunnel is established. The coordinator does not start itself. Cadence is 300 seconds plus 0–30 seconds jitter. |
| Shutdown cancels scheduling | **PASS** | `stop` cancels `loopJob`, nulls it, drains immediate signals, and launches only an optional final report. Service cleanup tears down the tunnel. |
| Network errors do not disable local protection | **PASS** | All network/auth failures update `checkIn` only. No monitor or TUN teardown is performed by the coordinator. Tests cover session failure and offline recovery. |
| Final DISABLED report cannot delay tunnel teardown | **PASS** | Fire-and-forget launch, `tryLock`, 2-second timeout, and no join. Tests assert sub-500 ms shutdown. |
| No boot receiver, WorkManager, or automatic reboot restart added | **PASS** | No such code or manifest entry exists. The existing VPN service uses `START_STICKY`, which is normal service restart behavior, not a boot receiver or a new background scheduler. |
| Late health result from an old session cannot revive heartbeat | **PASS** | The service passes generation/session IDs to the monitor; `currentHeartbeatSignal` reads current monitor state. The heartbeat loop is cancelled on shutdown. |

---

## 8. Verification performed for this audit

### 8.1 Backend focused tests

```text
Command:
cd backend
uv run pytest -q \
  tests/integration/test_heartbeat.py::test_duplicate_sequence_is_idempotent_200 \
  tests/integration/test_heartbeat.py::test_same_sequence_different_payload_is_refused \
  tests/integration/test_heartbeat.py::test_older_sequence_is_refused \
  tests/integration/test_heartbeat.py::test_concurrent_increasing_sequences_are_monotonic \
  tests/security/test_replay.py::test_replay_after_restart_is_refused \
  tests/security/test_replay.py::test_stale_and_future_timestamps_refused \
  tests/integration/test_heartbeat.py::test_disabled_account_is_403

Result: 7 passed
Exit code: 0
Status: VERIFIED
```

### 8.2 Android focused JVM tests

```text
Command:
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
PATH="/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin:$PATH" \
./gradlew :core:data:test \
  --tests '*HeartbeatSequenceTest' \
  --tests '*HeartbeatCoordinatorTest' \
  --console=plain --no-daemon

Result: BUILD SUCCESSFUL
Test XML: HeartbeatSequenceTest 11 tests, HeartbeatCoordinatorTest 18 tests
Total: 29 tests, 0 failures, 0 errors, 0 skipped
Exit code: 0
Status: VERIFIED
```

### 8.3 Static findings

The following are **code-inspection findings**, not runtime failures:

- F-01 main-thread persistence.
- F-02 ignored initialization result.
- F-03 no process-persistent frozen payload.
- F-04 fresh sequence/payload after backoff.
- F-05 no HTTP `Date` offset.

### 8.4 Not verified

| Area | Status | Reason |
|---|---|---|
| Physical-device Keystore signature accepted by a real backend | **NOT VERIFIED** | No physical device or staging backend validation was performed. |
| API 26 and OEM lifecycle behavior | **NOT VERIFIED** | Emulator/API 35 coverage only; Doze, reboot, force-stop, and OEM battery managers were not exercised. |
| Full Android test suite during this audit | **NOT VERIFIED** | Only the focused sequence/coordinator classes were rerun. The implementation report contains earlier full-suite evidence, but this audit does not treat it as newly executed. |
| Full instrumentation during this audit | **NOT VERIFIED** | Not rerun. The existing instrumentation evidence is from the implementation report. |
| Maximum-retry termination test | **NOT VERIFIED** | The bound is visible in code, but no test asserts termination after exactly four retries. |
| Exact user-facing recovery on a physical device | **NOT VERIFIED** | No physical UI/accessibility review was performed. |

No physical-device or OEM verification is claimed anywhere in this review.

---

## 9. Findings register

| ID | Finding | Status | Severity | Impact |
|---|---|---|---|---|
| F-01 | Enrollment sequence initialization and coordinator restoration perform synchronous storage work on the main thread. | **FAIL** | LOW/MEDIUM | UI jank/ANR risk under storage pressure; no sequence-order or security impact. |
| F-02 | `DeviceIdentityRepository.enroll` ignores a false result from `sequenceStore.initialize`. | **FAIL** | LOW | Enrollment can report success while reporting later fails closed with recovery required. |
| F-03 | No frozen signed payload or retry ledger survives process death. | **FAIL against durability wording** | LOW | Exact retry is process-local; next process skips to a higher sequence. Safe because gaps are accepted. |
| F-04 | Scheduled backoff attempts reserve a new sequence and generate new bytes. | **FAIL against literal “retries do not allocate” criterion** | LOW | Backoff is a fresh heartbeat, not an idempotent replay. No reuse and no security impact. |
| F-05 | No `Date`-header server-clock offset. | **FAIL (documented)** | LOW | Clock error beyond ±120 s stops reporting; no state/sequence/protection compromise. Acceptable only as a documented Phase 1 limitation. |
| F-06 | Recovery banner for `RECOVERY_REQUIRED` recommends “Set up this phone again” even for a timestamp/sequence condition that may be recoverable by restarting protection after clock correction. | **PASS** | LOW | Could cause unnecessary re-enrollment; does not silently reset sequence state. |
| — | Missing/corrupt sequence fails closed | **PASS** | — | No sequence 1 inference, no transmit. |
| — | Reservation-before-send with gaps | **PASS** | — | Backend accepts higher sequences; no permanent desync from skipped reservations. |
| — | Local protection authority | **PASS** | — | No heartbeat path can upgrade, refresh health, or change tunnel ownership. |
| — | One in-flight / shutdown bound | **PASS** | — | Mutex, cancellation, try-lock, and timeout. |
| — | No new background mechanism | **PASS** | — | No WorkManager, boot receiver, alarm, or job scheduler. |

### Disposition

- **F-01 and F-02 are the required remediation items.** F-01 should move enrollment completion and coordinator restoration to an IO dispatcher; F-02 should fail enrollment or enter an explicit storage/recovery state when initialization returns false.
- **F-03 and F-04** can be accepted for this phase because the backend’s gap contract makes skipping safe. The implementation documentation must stop implying that all retries retain the same frozen sequence; scheduled backoff is a new heartbeat.
- **F-05** is acceptable only as a documented limitation. Do not add clock synchronization in this review. Amend the plan/test matrix or implement the already-approved offset separately.
- **F-06** is a copy/recovery UX fix, not a protocol change.
- **Do not treat this review as full M6 acceptance.** M5 policy approvals and all physical/OEM validation remain outside this audit.

---

## 10. Conclusion

The heartbeat-only implementation is **cryptographically and sequence-safe under the verified backend contract**. Reserved-but-unsent sequences are safely skipped, identical replays are idempotent, conflicting and older sequences are refused, and no server acknowledgement can change local protection or freshness.

The narrow acceptance blockers are operational rather than cryptographic: main-thread storage work and an ignored sequence-initialization failure. The process-death and backoff behavior are safe but do not provide a durable frozen retry, and the missing `Date` correction remains a documented clock-recovery limitation.

**Recommendation: REMEDIATE F-01 and F-02, then re-audit the narrow diff. Accept F-03/F-04 only with corrected wording, and accept F-05 only as a documented Phase 1 limitation.**

No application or backend code was changed by this audit.
