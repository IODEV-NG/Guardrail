# Android M6 Phase 2.6 — Heartbeat End-to-End Results

**Status:** **API 35 2/2 PASSED; API 26 FOCUSED 1/1 PASSED; LOCAL BACKEND E2E VERIFIED**
**Date:** 2026-11-23
**Scope:** Prove the existing Android app can authenticate, enroll a device with an Android Keystore key, sign heartbeats, and communicate with the existing backend using an isolated local test environment.
**Related:** [Security acceptance](M6-phase2.6-security-acceptance.md) · [Milestone review](M6-phase2.6-MILESTONE-REVIEW.md)

---

## 1. Environment and isolation

| Item | Value |
|---|---|
| Repository | `/Users/iodev.ng/Desktop/Guardrail` |
| Backend | Python 3.12.13, FastAPI, `backend/.venv` |
| Database | PostgreSQL 16.14 at `localhost:5432` |
| Test database | `guardrail_test` — existing local test database |
| Migration state | `c5d8b9e0f1a2 (head)` |
| Cache/rate limit | Redis at `localhost:6379`, database `15`; `PONG` |
| Backend bind | `127.0.0.1:8000`, reached from the emulator as `10.0.2.2:8000` |
| Backend environment | `GUARDRAIL_ENV=test`, console logs, ephemeral generated secrets |
| Token TTL | `ACCESS_TOKEN_TTL_SECONDS=60` for the expiry test |
| Test-run limits | auth register/login and heartbeat quotas raised to 100 to avoid self-inflicted test flakiness |
| Docker | Daemon not running; not required |
| Production data/credentials | None used |

The test database was already present at the current Alembic head. No database, schema, migration, service, Gradle dependency, manifest, or global machine setting was created or changed. Secrets were generated only for the backend process and were not written to the repository.

The development flavor’s existing API base URL is `http://10.0.2.2:8000`; the debug network security configuration permits cleartext only for `10.0.2.2` and `localhost`.

---

## 2. Artifacts

```text
App APK
android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256: fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d

Test APK
android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk
SHA-256: 7eed80d365669ce8e0c4523692b9760a6ca143bffa64e3d66fafb49963593e2c

Test source
android/app/src/androidTest/java/com/guardrail/android/HeartbeatBackendE2ETest.kt
SHA-256: 065d72383e5d96738e1c0a35533e5b1028b7243efbbc5621af8514a7e3730142
```

The app APK is byte-identical to Phase 2.5. The test APK changed only because the Phase 2.6 instrumentation source was added. No production Android source, backend source, schema, or contract changed.

Build verification:

```text
Command:
cd android
./gradlew :app:assembleDevelopmentDebug \
  :app:assembleDevelopmentDebugAndroidTest --console=plain

Result: BUILD SUCCESSFUL in 1m 30s
Exit code: 0
Status: VERIFIED
```

---

## 3. Execution

The test-only instrumentation suite uses the production Android auth/session, device-enrollment, Keystore, heartbeat-signing, sequence, and HTTP clients inside the app process. It does not add a test-only transport or a software-key fallback.

| Target | Device | Command scope | Result | Status |
|---|---|---|---|---|
| API 35 | `m41-api35`, `emulator-5554`, Android 15, fingerprint `google/sdk_gphone64_x86_64/emu64xa:15/AE3A.240806.043/12960925:userdebug/dev-keys` | Full `HeartbeatBackendE2ETest` | `Time: 72.558`; `OK (2 tests)`; instrumentation code `-1`; shell exit 0 | **VERIFIED** |
| API 26 | `m41-api26`, `emulator-5556`, Android 8.0.0, fingerprint `Android/sdk_gphone_x86_64/generic_x86_64:8.0.0/OSR1.180418.026/6741039:userdebug/dev-keys` | `authenticatesEnrollsAndRunsSignedHeartbeatScenarios` only | `Time: 1.007`; `OK (1 test)`; instrumentation code `-1`; shell exit 0 | **VERIFIED** |

API 35 was run first. The API 26 run was a focused regression; the 60-second server-expiry test was not repeated there because it is backend/auth behavior already exercised on API 35.

The backend was also checked against its existing focused integration/security suites before the Android run:

```text
Command:
cd backend
TEST_DATABASE_URL=postgresql+psycopg://localhost:5432/guardrail_test \
TEST_REDIS_URL=redis://localhost:6379/15 \
uv run pytest tests/integration/test_auth.py tests/integration/test_devices.py \
  tests/integration/test_heartbeat.py tests/security/test_replay.py -q

Result: all selected tests passed; exit 0
Status: VERIFIED
```

---

## 4. End-to-end results

The API 35 methods were:

- `authenticatesEnrollsAndRunsSignedHeartbeatScenarios`
- `expiredBearerIsRejectedAndRefreshRecovers`

Both completed successfully. API 26 completed the first method.

| Scenario | Observed result | Status |
|---|---|---|
| Register account | `202 Accepted`; no session issued by registration | **VERIFIED** |
| Log in through `AuthSessionRepository` | `200 OK`; `AuthSessionState.SignedIn` | **VERIFIED** |
| Enroll device with Keystore public key | `201 Created`; device and key IDs persisted | **VERIFIED** |
| Public-key shape | 91-byte SPKI DER; Keystore private key `encoded == null` | **VERIFIED** |
| Heartbeat sequence 1 via `HeartbeatCoordinator` | `200 OK`; `duplicate:false`; state `UNVERIFIED`; policy `0` | **VERIFIED** |
| Persisted acknowledgement | local check-in sequence `1`; server timestamp and `UNVERIFIED` stored | **VERIFIED** |
| Higher sequence 2 | `200 OK`; `duplicate:false`; acknowledged | **VERIFIED** |
| Identical retry of sequence 2 | `200 OK`; `duplicate:true`; same signed object | **VERIFIED** |
| Higher sequence 3 | `200 OK`; `duplicate:false`; acknowledged | **VERIFIED** |
| Same sequence 3, different signed payload | `409 Conflict`; `sequence_conflict` | **VERIFIED** |
| Older sequence 2 after sequence 3 | `409 Conflict`; `sequence_replayed` | **VERIFIED** |
| Persisted sequence after failures | sequence `3`; digest 32 bytes; state still `UNVERIFIED` | **VERIFIED** |
| Restart sequence read | fresh store returned reservation `4`, not `1` | **VERIFIED** |
| Backend unavailable on port 8001 | `network_error`; session remained `SignedIn`; no local `PROTECTED` | **VERIFIED** |
| Backend recovery on port 8000 | `200 OK`; `UNVERIFIED` | **VERIFIED** |
| Client-side access-token expiry | accelerated clock triggered refresh; refresh token rotated; status succeeded | **VERIFIED** |
| Server-side expired bearer | old bearer returned `401 invalid_token` after 65 s | **VERIFIED** |
| Refresh after server expiry | `200 OK`; new access token accepted for status | **VERIFIED** |
| Device revocation | `204 No Content`; local metadata and device list show `REVOKED` | **VERIFIED** |
| Confirmed sign-out | local storage cleared and server logout confirmed; old refresh token rejected `401` | **VERIFIED** |
| Offline local sign-out | local storage cleared; `serverRevoked=false`; server cleanup performed separately | **VERIFIED** |

### 4.1 Sequence and signature evidence

The accepted API 35 heartbeats were signed by the Android Keystore key created during enrollment. The backend returned:

```text
sequence 1 -> 200, duplicate=false
sequence 2 -> 200, duplicate=false
sequence 2 -> 200, duplicate=true
sequence 3 -> 200, duplicate=false
sequence 3 (different payload) -> 409 sequence_conflict
sequence 2 (older) -> 409 sequence_replayed
```

The duplicate request reused the exact `SignedHeartbeat` object, so the timestamp, canonical payload, and signature bytes were unchanged. The conflict request used the same sequence with a different canonical payload and was rejected without changing the stored digest or sequence.

---

## 5. Database evidence

The test database is the source of truth for persisted sequence and state.

```text
email                                   device_id                             state       seq  policy  digest  revoked  algorithm  key_revoked
phase26-225175551103@example.test        f33cc549-e9a0-455d-a2d8-8195bd262db0  UNVERIFIED    3       0      32     true     ES256-DER  true
phase26-67051905770@example.test         9f43b8be-414b-497e-9f33-d7f29ef971da  UNVERIFIED    3       0      32     true     ES256-DER  true
phase26-expiry-155606142521@example.test 4c9edd30-c1db-470a-b47e-7320ec892c20  UNVERIFIED    0       0    null     false    ES256-DER  false
```

The first row is the API 35 E2E device; the second is the API 26 focused device; the third is the API 35 token-expiry device, which never sent a heartbeat. Both heartbeat devices were revoked during the test after sequence 3 was accepted.

The 32-byte digest column is the stored SHA-256 heartbeat identity. It is not a signature, token, or secret, and it is not returned by the API or written to logs.

---

## 6. Log redaction evidence

The full API 35 and API 26 logcat captures were scanned for:

```text
phase26-
integration-pass-123
guardrail-signature-v1
access_token
refresh_token
Authorization: Bearer
signature=
```

Result for both captures: **`NO_MATCHES`**.

The backend structured logs contained user/device IDs, sequence numbers, protection state, and policy version. They did not contain request bodies, signatures, tokens, passwords, or canonical payloads. The expected auth-reuse warning appeared only as `auth.refresh_reuse_detected` with a family ID.

The test output likewise contained only test names, timing, and pass/fail status.

---

## 7. Observations

### 7.1 No heartbeat or security-contract defect found

The Android signing path was accepted by the backend, duplicate retries were idempotent, sequence conflicts and replays were rejected, and outages did not produce a false `PROTECTED` state. No product-code correction was required for the accepted scenarios.

### 7.2 Minimum-TTL refresh sensitivity (not remediated)

The backend token expiry test used the minimum configurable `ACCESS_TOKEN_TTL_SECONDS=60`. The Android session repository reserves a 30-second access-token skew. At a 60-second TTL, a newly issued token is already at the edge of that skew window, so the repository refreshes on each authorized call. The logs show repeated refresh rotations before normal requests.

This did not fail the acceptance scenario and does not affect the default 900-second TTL, but it is a configuration-boundary efficiency issue. It was not changed because production authentication behavior is outside the Phase 2.6 authorized boundary. A separately authorized auth change should either raise the supported minimum TTL or make the skew TTL-aware.

### 7.3 UI navigation was not the test transport

The flow used the app’s production repositories and HTTP clients inside an Android instrumentation process, not a separate JVM harness. It did not drive the Compose sign-in/enrollment screens through UI automation. The production UI path remains **NOT VERIFIED** by this milestone.

---

## 8. Limitations

- No physical Android device was available; Keystore/OEM/hardware-backed behavior is **NOT VERIFIED**.
- The focused API 26 run did not repeat the 60-second server-expiry test.
- The full API 35 instrumentation suite was not rerun in Phase 2.6; the Phase 2.5 34/34 result remains the last full-suite baseline.
- Production HTTPS/TLS, certificate validation, and a deployed backend were not exercised. This was a debug-only local HTTP test.
- Doze, process death, reboot, network handover, airplane mode, and OEM battery behavior remain **NOT VERIFIED**.
- Policy-backed `PROTECTED`, non-zero policy acknowledgement, policy download/filtering, and event reporting remain **NOT AUTHORIZED / NOT IMPLEMENTED**.
- The app UI was not driven; only production app code paths below the UI were exercised.
- The 60-second TTL refresh sensitivity described in §7.2 remains unresolved and is outside this milestone’s allowed changes.

---

## 9. Verdict

**API 35 ANDROID-TO-BACKEND E2E: 2/2 PASSED.**
**API 26 FOCUSED REGRESSION: 1/1 PASSED.**
**BACKEND TEST DATABASE: `guardrail_test` AT HEAD.**
**SEQUENCE, DUPLICATE, CONFLICT, REPLAY, REFRESH, OUTAGE/RECOVERY: VERIFIED.**
**APP APK AND PRODUCTION SOURCE: UNCHANGED.**
**PHYSICAL DEVICE, UI, LIFECYCLE, AND POLICY-BACKED PROTECTION: NOT VERIFIED.**
