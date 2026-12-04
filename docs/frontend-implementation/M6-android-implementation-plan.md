# Android M6 — Heartbeat, Protection State and Recovery: Implementation Plan

**Status:** PLANNING ONLY — NOT IMPLEMENTED  
**Date:** 2026-11-19  
**Readiness verdict:** [`READY WITH BLOCKERS`](M6-android-implementation-readiness.md)  
**Test matrix:** [`M6-android-test-matrix.md`](M6-android-test-matrix.md)  
**Boundary:** This plan does not authorize runtime code, backend/schema/API changes, dependencies, policy artifacts, blocklists, signing keys, Git staging, commits, pushes, deployment, or release. Each step below is an independently reviewable implementation increment once separately authorized.

---

## 1. Delivery strategy

Implement in two tracks:

```text
Track A — heartbeat-only, allowed after implementation authorization
  contract/signing -> sequence -> API -> coordinator/state mapping
  -> auth/error recovery -> UI -> lifecycle verification

Track B — policy-backed protection and events, gated
  M5 approvals/artifact -> policy verification/state evidence
  -> PROTECTED claim/policy acknowledgement
  -> event contract/storage decision -> durable event queue
```

Track A must leave the app honest while Track B is blocked:

- local DNS protection continues;
- every heartbeat is a local `DEGRADED`, `UNVERIFIED`, or `DISABLED` claim;
- `policy_version` is `0`;
- no screen claims `PROTECTED`;
- no event queue is invented with SharedPreferences;
- no backend behavior is changed.

No step may modify M4 pass-through behavior, the five-state model, the frontend specification, or the brand guide.

---

## 2. Ordered steps

### Step 0 — Freeze the contract and create shared fixtures

**Goal:** Make the backend contract executable on Android before adding a network path.

**Work:**

- Add a test fixture containing the backend heartbeat vector: all nine fields, exact canonical bytes, the SHA-256 digest, and the expected signature verification result.
- Add a second vector with a different state/policy version to catch hard-coded values.
- Add a test that reads the backend canonical fixture and fails on any byte difference.
- Record the endpoint/status/error matrix in test documentation; do not add runtime behavior.

**Files (expected):**

- `android/core/data/src/test/.../HeartbeatCanonicalizationTest.kt`
- `android/core/data/src/test/.../fixtures/heartbeat-v1.json` (test-only)

**Acceptance:**

- The Android canonical function matches the backend vector byte-for-byte.
- A changed field or trailing newline fails.
- No production code or backend file changes.

**Verify:** `./gradlew :core:data:test --tests '*HeartbeatCanonicalizationTest'`

**Depends on:** none.

---

### Step 1 — Add the strict heartbeat value object and signer

**Goal:** One canonicaliser used by heartbeat and tests, with no UI string assembly.

**Work:**

- Add a `HeartbeatPayload`/`SignedHeartbeat` value object with validated fields:
  - normalised UUIDs;
  - `sequence` in `1..Long.MAX_VALUE`;
  - exact `YYYY-MM-DDTHH:MM:SSZ` timestamp;
  - closed wire enums;
  - non-negative `policy_version`;
  - no `offline_or_unreachable`.
- Extend or wrap `DeviceSignature.canonicalHeartbeat` so it validates before signing.
- Add `sign(payload)` using the existing `DeviceKeyStore.sign`.
- Add a test that verifies the Android-produced signature with the existing `DeviceSignature.verify` and against the backend fixture.
- Keep the local `DeviceSignature.verify` unchanged unless a test demonstrates a contract mismatch.

**Files (expected):**

- `android/core/data/.../HeartbeatSignature.kt` or an extension of `DeviceIdentity.kt`
- `android/core/data/src/test/.../HeartbeatCanonicalizationTest.kt`
- `android/core/data/src/test/.../HeartbeatSigningTest.kt`

**Acceptance:**

- The exact golden vector signs and verifies.
- Non-canonical UUID, timestamp, enum, sequence, and policy version are rejected before a key operation.
- No signature, canonical bytes, or key material is logged.
- The signer does not access the network or UI.

**Verify:** focused JVM tests; no `:app` build required.

**Depends on:** Step 0.

**Stop if:** the Android/backend canonical bytes differ. Do not “fix” it by altering the backend.

---

### Step 2 — Implement the sequence store with fail-closed recovery

**Goal:** A sequence is durable before a request is signed and can never decrease.

**Work:**

- Extend the existing device identity store (the existing `SharedPreferences` facility and `commit()` path) to own a sequence record:
  - `format_version`;
  - `device_id`;
  - `last_reserved_sequence`;
  - `last_acknowledged_sequence`;
  - last-success metadata.
- Add a `HeartbeatSequenceStore` interface in `core/data` and an Android implementation in `app`.
- Reserve under a process-wide mutex; write with `commit()` before returning.
- Validate the record belongs to the active `device_id`.
- Fail closed on missing/corrupt record or failed commit.
- Add overflow handling at `Long.MAX_VALUE`.
- Clear/reset the sequence only as part of explicit re-enrollment with a new device.
- Do **not** add Room, DataStore, a new database, or a new dependency.

**Files (expected):**

- `android/core/data/.../HeartbeatSequence.kt`
- `android/app/.../SharedPreferencesDeviceIdentityStore.kt` or a same-file sequence store
- `android/app/.../AppModule.kt`
- `android/core/data/src/test/.../SequenceStoreTest.kt`

**Acceptance:**

- First reservation is `1`; repeated reservations strictly increase.
- A failed write sends nothing and returns a storage/recovery result.
- A missing/corrupt record with an active identity does not return `1`.
- Crash/restart tests show gaps are allowed and reuse is impossible.
- Max sequence is reported as exhausted; no wraparound.

**Verify:** `./gradlew :core:data:test --tests '*SequenceStoreTest'` and the app-module store tests.

**Depends on:** Step 1.

**Decision dependency:** D-01 (sequence-loss recovery). If unresolved, stop at fail-closed and do not implement automatic reset.

---

### Step 3 — Add the authenticated protection API

**Goal:** One client surface for heartbeat and status, with the existing session manager.

**Work:**

- Add `ProtectionApi` to `core/data`:
  - `heartbeat(accessToken, request): ApiResult<HeartbeatResponse>`;
  - `status(accessToken, deviceId): ApiResult<ProtectionStatusResponse>`.
- Implement `HttpProtectionApi` with the existing bounded transport conventions:
  - `POST /api/v1/protection/heartbeat`;
  - `GET /api/v1/protection/status?device_id=...`;
  - bearer header;
  - strict response parsing;
  - no server message surfaced as final UI copy;
  - no signature/canonical payload logging.
- Add a server-clock offset source from the `Date` header, or a small `ServerClock` wrapper. Do not add a new endpoint.
- Request signing belongs to the coordinator, not the HTTP client.
- Map `401`, `403`, `404`, `409`, `422`, `429`, `503` to stable local categories.

**Files (expected):**

- `android/core/data/.../ProtectionApi.kt`
- `android/core/data/.../HttpProtectionApi.kt`
- `android/core/data/.../ApiContracts.kt` (strict heartbeat/status DTOs)
- `android/core/data/.../ServerClock.kt`
- `android/core/data/src/test/.../HttpProtectionApiTest.kt`
- `android/app/.../AppModule.kt`

**Acceptance:**

- Exact request path/body/header for heartbeat and status.
- Response field sets match the backend contract; unknown enum/field fails closed.
- `503` maps to retryable infrastructure failure, not auth.
- `429` preserves `Retry-After`.
- `404 device_revoked` maps to revocation, not a generic error.
- No token/signature/body in test logs.

**Verify:** JVM tests with a local fake HTTP server/fake API. No production endpoint.

**Depends on:** Steps 1–2.

---

### Step 4 — Build the claim mapper and acknowledgement store

**Goal:** Derive every heartbeat claim from the authoritative local state and keep server facts separate.

**Work:**

- Add `HeartbeatClaimMapper`:
  - input: local `ProtectionSnapshot.displayState`, `healthFreshness`, tunnel/service/health evidence, applied policy version;
  - output: heartbeat claim, `vpn_state`, `network_state`, `policy_version`;
  - `OFFLINE_OR_UNREACHABLE` produces no request;
  - no `PROTECTED` unless local `displayState == PROTECTED`, health `FRESH`, and all M5 evidence passes;
  - `policy_version = 0` until M5; never latest/downloaded.
- Extend the heartbeat state store with last-success metadata:
  - server `last_heartbeat_at`;
  - accepted sequence;
  - server-evaluated state;
  - duplicate flag;
  - local attempt/error category.
- Add `HeartbeatStatus` to a read-only app state flow.
- Do not set `ProtectionSnapshot.state` or `displayState` from the response.

**Files (expected):**

- `android/core/data/.../HeartbeatClaimMapper.kt`
- `android/core/data/.../HeartbeatStatus.kt`
- `android/app/.../SharedPreferencesDeviceIdentityStore.kt` (metadata)
- `android/core/model/.../Protection.kt` only if a diagnostic field is required; no state-semantics change
- Tests: `HeartbeatClaimMapperTest`, `HeartbeatCoordinatorTest`

**Acceptance:**

- The state mapping table in the readiness assessment is implemented exactly.
- Local `DEGRADED / PASS_THROUGH_NO_POLICY` sends `degraded`, connected, online, version `0`.
- Local offline sends nothing.
- Server `PROTECTED` while local degraded does not change local state.
- Missing/corrupt last-success metadata shows “No check-in,” never a protection claim.

**Verify:** JVM mapper/state tests; existing `ProtectionSnapshotTest` remains green.

**Depends on:** Steps 1–3.

---

### Step 5 — Implement the heartbeat coordinator and scheduler

**Goal:** Send fresh reports while the VPN service runs; stop cleanly; never queue stale reports.

**Work:**

- Add a coordinator in `core/data` (keep this increment out of a new Gradle module; the existing `core:data` is the repository/network boundary). Inject it into `service/vpn` after adding the project dependency.
- Coordinator responsibilities:
  - observe the service's local status flow;
  - start/stop with the VPN service lifecycle;
  - single-flight heartbeat;
  - reserve sequence before signing;
  - use `AuthSessionManager.authorized`;
  - send initial report after local evaluation;
  - 300-second target with 0–30-second jitter;
  - immediate debounced report on a meaningful state transition;
  - no report while offline, unenrolled, revoked, or key-invalidated;
  - bounded backoff for transient failures;
  - honor `Retry-After`;
  - best-effort final `disabled` report when the user stops, without blocking the stop.
- No WorkManager, boot receiver, exact alarm, wake-lock loop, or new permission.
- Ensure the VPN service's local monitor remains the state authority; the coordinator is a reporter only.

**Files (expected):**

- `android/core/data/.../HeartbeatCoordinator.kt`
- `android/core/data/.../HeartbeatPolicy.kt` (interval/backoff constants)
- `android/service/vpn/build.gradle.kts` — add `implementation(project(":core:data"))` when authorized
- `android/service/vpn/.../GuardrailVpnService.kt` — inject/start/stop coordinator
- `android/app/.../AppModule.kt` — binding
- Tests: `HeartbeatCoordinatorTest`, `HeartbeatSchedulingTest`

**Acceptance:**

- A running service sends one initial report and then approximately every 300 s.
- No two heartbeats use the same sequence concurrently.
- Offline periods do not queue old reports.
- A state transition sends one fresh report, not a burst.
- Stop does not wait indefinitely for a final report.
- Process death/force-stop/reboot behavior is honest and documented.

**Verify:** coordinator tests with a fake clock and fake API; service instrumentation later.

**Depends on:** Steps 2–4; D-02 (final disabled behavior).

---

### Step 6 — Integrate authentication, revocation and recovery

**Goal:** Reporting failures never become false local protection claims or enrollment claims.

**Work:**

- Use `AuthSessionManager.authorized` for every heartbeat/status call.
- On `401 invalid_token`, let the session manager refresh once; if still invalid, stop reporting and show session state.
- On `403 account_disabled`, stop reporting, keep local DNS, show account state; never relabel local `DISABLED`.
- On `404 device_revoked`, stop and mark enrollment revoked; preserve local protection; require explicit re-enrollment.
- On `401 invalid_signature`, stop and require key/re-enrollment recovery.
- On `409 sequence_replayed`, stop; no guessed sequence; explicit re-enrollment/reconciliation.
- On `503`/network, retry with backoff; preserve session, policy, and local state.
- On logout, stop reporting; local protection continues. Display `serverRevoked` only when confirmed.
- On re-enrollment, clear old sequence and key only after user confirmation and server revocation attempt.

**Files (expected):**

- `android/core/data/.../HeartbeatCoordinator.kt`
- `android/core/data/.../DeviceIdentityManager.kt`
- `android/app/.../DeviceViewModel.kt`
- `android/feature/settings/.../SettingsScreens.kt`
- Tests: `HeartbeatIntegrationTest`, device recovery tests

**Acceptance:**

- No failure path creates a new key or resets the sequence.
- Local protection remains available when the backend is unavailable or the session ends.
- A revoked device is never shown as successfully enrolled.
- A local sign-out is not described as server-side revocation unless confirmed.
- A transient refresh failure does not sign the user out.

**Verify:** focused integration tests and existing auth/device tests.

**Depends on:** Steps 3–5.

---

### Step 7 — Present last check-in without changing protection state

**Goal:** Users see reporting freshness separately from local protection.

**Work:**

- Add a read-only last-check-in presentation:
  - last successful server heartbeat time;
  - server-evaluated state, clearly labelled;
  - reporting/recovery message when absent or failed;
  - no “Protected” generated from server state.
- Keep existing `DisplayState`, health freshness, and stale/offline/revoked UI intact.
- Add copy for:
  - no check-in yet;
  - backend unavailable;
  - session ended;
  - device revoked;
  - sequence/time recovery;
  - key invalidated.
- Do not show signature, sequence, digest, key, token, or backend body.
- Keep all strings in resources; no concatenated sentences.

**Files (expected):**

- `android/core/designsystem/.../StatusComponents.kt`
- `android/core/designsystem/src/main/res/values/strings.xml`
- `android/feature/home/.../HomeScreens.kt`
- `android/feature/onboarding/.../OnboardingScreens.kt`
- `android/app/.../GuardrailViewModel.kt`
- Compose tests

**Acceptance:**

- `PROTECTED` is shown only when local M5 evidence permits it (still unreachable now).
- A server `PROTECTED` response does not make the card protected.
- Last check-in and last local health evidence are distinct.
- Revoked/key-invalidated/offline states use neutral copy.
- No sensitive value appears in semantics or logs.

**Verify:** Compose regression tests on API 35; inspect strings for prohibited claims.

**Depends on:** Steps 4–6.

---

### Step 8 — Validate lifecycle, scheduling and failure behavior

**Goal:** Replace assumptions with device evidence and record what remains unverified.

**Work:**

- Run the instrumentation rows in the test matrix beginning with the highest-risk cases:
  - Keystore signing accepted by backend;
  - service start and first report;
  - process death;
  - force-stop;
  - revocation;
  - offline/reconnect;
  - 503/auth expiry;
  - key invalidation.
- Record API level, image, APK SHA-256, command, and pass/fail for every row.
- Run the final APK after the final source edit; do not cite earlier builds as final evidence.
- Keep API 26, FGS interruption, reboot, Doze, and physical/OEM rows separate and mark them unverified if unavailable.

**Acceptance:**

- No stale `PROTECTED` after restart.
- No heartbeat while offline/stopped.
- No duplicate write on retry.
- Local protection survives backend outage.
- All unverified rows are reported as unverified.

**Verify:** `./gradlew :app:assembleDevelopmentDebug`, instrumentation commands, exact APK hash, full JVM suite, lint.

**Depends on:** Steps 5–7; device availability.

---

### Step 9 — Decide and, only if approved, implement durable events

**Status:** **BLOCKED** — no storage/dependency/authorization decision.

**Work if approved:**

- Resolve the `/protection/events` contract ownership and the `m7-plan.md` drift.
- Approve Room (or another durable mechanism) and its migration/backup policy.
- Add a stable `client_event_id` before send; persist exact signed bytes; one event per request; bounded retry; conflict recovery; queue cap/drop policy.
- Never emit `policy_tampered` or `filtering_unavailable` without M5 evidence.
- Ensure events never change local or server protection state.
- Ensure tests do not send real email or create production notification side effects.

**Acceptance:**

- Event identity is idempotent; conflict does not loop.
- Queue survives process death; no silent loss of integrity events.
- No domain, URL, free text, token, or key in evidence/logs.
- Event work does not redefine M7 or enable notifications.

**Until this step is approved:** do not add an event queue, Room, or a new database. Heartbeat-only work must not block on events.

---

### Step 10 — Integrate approved M5 policy evidence

**Status:** **BLOCKED** — 0 of 19 M5.3 approvals.

**Work only after the relevant APV gates close:**

- Verify the signed artifact, descriptor version equality, expiry, trusted time, category completeness, and LKG behavior.
- Feed the verified policy state into `LocalProtectionEvidence`/the evaluator.
- Send `policy_version` only after the artifact is actually applied.
- Enable `PROTECTED` only when all M5.1 evidence passes.
- Add category/limitations copy approved under APV-16.
- Add policy-dependent events only after Step 9 approval and M5 evidence.

**Acceptance:**

- No policy means no `PROTECTED`.
- Expired/invalid/incomplete policy cannot be `PROTECTED`.
- Applied version is the installed version, never the latest published version.
- No unsupported Safe Search/YouTube claim.
- M5-01..M5-09 tests pass.

**Do not start this step from M6 authorization alone.**

---

### Step 11 — Final verification and milestone report

**Work:**

- Run the actual project commands against the final diff:

```text
cd android
./gradlew test
./gradlew :app:assembleDevelopmentDebug
./gradlew :app:assembleDevelopmentDebugAndroidTest :app:lintDevelopmentDebug
```

- Run focused backend contract tests if the Android client uses a local backend.
- Record the final APK SHA-256.
- Run targeted instrumentation on the final APK; separate final-APK results from earlier builds.
- Review `git diff`/working tree for scope; do not stage/commit/push.
- Report every unverified row, especially API 26, FGS interruption, reboot, Doze, physical/OEM, and any unavailable backend/Redis path.

**Acceptance:**

- All claimed checks were executed after the final edit.
- No backend, schema, dependency, permission, policy, signing, boot, WorkManager, or M4 pass-through change exists outside the approved step.
- Any device row not executed is **NOT VERIFIED**, not “passed.”
- The report separates heartbeat-only acceptance from full M6/policy acceptance.

---

## 3. Acceptance criteria by milestone slice

### 3.1 Heartbeat-only slice

Accepted only when:

- canonical bytes match the backend vector on Android;
- sequence never decreases and fails closed on storage loss;
- a valid heartbeat is accepted by a local/staging backend with a generated key;
- duplicate is success; conflict/replay/timeout/503/429 behavior is bounded;
- local `DEGRADED`, `UNVERIFIED`, and `DISABLED` claims map correctly;
- `OFFLINE_OR_UNREACHABLE` is never sent;
- server acknowledgement never changes local state;
- local protection continues through backend outage and session end;
- no `PROTECTED` claim exists without M5 evidence.

### 3.2 Full Android M6 slice

Accepted only when 3.1 passes **and**:

- M5-01..M5-09 pass with an approved artifact;
- non-zero policy version is sent only after apply;
- category-complete/fresh/trusted policy evidence is required for `PROTECTED`;
- event queue storage and event contract ownership are approved, or event reporting is explicitly deferred;
- API 35 and available API 26/device evidence is recorded;
- all unverified platform rows are disclosed.

### 3.3 Never acceptable

- Treating a `200` heartbeat or `PROTECTED` response as local protection proof.
- Sending `offline_or_unreachable`.
- Reusing a sequence with different bytes.
- Resetting a sequence to 1 after data loss.
- Auto-generating a replacement key.
- Claiming `PROTECTED` from a policy version, download, signature, or category flag absent approved evidence.
- Adding a boot receiver, WorkManager, exact alarm, hidden process, or new permission as part of M6.
- Calling a missing heartbeat tampering.
- Implementing event notifications or redefining M7.

---

## 4. Dependencies and stop points

| Dependency | Status | Affects |
|---|---|---|
| Backend M6 heartbeat/status | **IMPLEMENTED; focused tests pass** | Steps 0–8 |
| Android M3 identity/Keystore | **IMPLEMENTED; automated evidence** | Steps 1–2 |
| Android M4/M4.1 monitor and five states | **IMPLEMENTED; lifecycle partially verified** | Steps 4–8 |
| Sequence-loss decision D-01 | **OPEN** | Step 2 recovery |
| Final-disabled decision D-02 | **OPEN** | Step 5 stop behavior |
| Event storage/ownership D-03/D-11 | **BLOCKED** | Step 9 |
| M5 approvals | **0 of 19** | Step 10, full M6 |
| Physical-device signature validation | **NOT VERIFIED** | Steps 1, 8, 11 |
| API 26 / FGS / reboot / OEM | **NOT VERIFIED** | Step 8 |

Stop and record a blocker rather than guessing when a contract, sequence recovery, event ownership, M5 evidence, or storage mechanism is unresolved. This plan is complete as planning; implementation has not started.
