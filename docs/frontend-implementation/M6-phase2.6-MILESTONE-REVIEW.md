# Android M6 Phase 2.6 — Milestone Review

**Status:** **COMPLETE — LOCAL ANDROID-TO-BACKEND E2E VERIFIED; PRODUCTION UNCHANGED; FULL M6 STILL NOT READY**
**Date:** 2026-11-23
**Scope:** Prove the existing Android implementation can authenticate, enroll a Keystore device, sign heartbeats, and communicate with the existing backend.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; no policy-backed `PROTECTED`, event queue, policy artifact, key, CDN, schema, migration, API contract, dependency, or M7 authorization was added.

---

## 1. Outcome

Phase 2.6 closes the previous “no real backend” evidence gap for the heartbeat-only Android path.

1. The existing local PostgreSQL `guardrail_test` database was at Alembic head `c5d8b9e0f1a2`.
2. Redis database 15 was reachable and used for test rate limiting.
3. The existing FastAPI app was started locally with `uvicorn app.main:create_app --factory` on `127.0.0.1:8000`.
4. The Android development app reached it at `10.0.2.2:8000` and used the production auth/session, enrollment, Keystore, heartbeat, and sequence code.
5. API 35 passed **2/2** tests, including server-side token expiry and refresh.
6. API 26 passed the focused enrollment/heartbeat/security scenario **1/1**.
7. The test device persisted sequence 3, a 32-byte heartbeat digest, `UNVERIFIED` state, and policy version 0 before revocation.
8. Duplicate retry, same-sequence conflict, older replay, outage, recovery, confirmed logout, and local-only logout all behaved as required.
9. No production source, manifest, Gradle file, backend schema, migration, or API contract changed.

The app APK remained byte-identical to Phase 2.5. Only the test source/test APK and documentation changed.

---

## 2. Files changed

Source:

```text
android/app/src/androidTest/java/com/guardrail/android/HeartbeatBackendE2ETest.kt
```

Documentation:

```text
docs/frontend-implementation/M6-phase2.6-heartbeat-e2e-results.md
docs/frontend-implementation/M6-phase2.6-security-acceptance.md
docs/frontend-implementation/M6-phase2.6-MILESTONE-REVIEW.md
docs/frontend-implementation/android-milestones.md
```

Generated evidence (ignored build output):

```text
android/app/build/phase26/
```

No production Android or backend source, manifest, Gradle, dependency, schema, migration, policy, key, CDN, Room, event-queue, WorkManager, boot-receiver, alarm, or reboot-recovery file changed.

---

## 3. Test results

| Target | Scope | Result | Status |
|---|---|---|---|
| API 35 | Full `HeartbeatBackendE2ETest` | `Time: 72.558`; `OK (2 tests)`; shell exit 0 | **VERIFIED** |
| API 35 | Enrollment + heartbeat + duplicate/conflict/replay + outage/recovery + logout | Passed inside the 2/2 suite | **VERIFIED** |
| API 35 | Expired bearer + refresh | Old bearer `401`; refresh `200`; new bearer `200` | **VERIFIED** |
| API 26 | Focused enrollment/heartbeat/security scenario | `Time: 1.007`; `OK (1 test)`; shell exit 0 | **VERIFIED** |
| Backend | Auth, devices, heartbeat, replay suites | Passed; exit 0 | **VERIFIED** |
| Build | Development app + test APK | `BUILD SUCCESSFUL in 1m 30s`; exit 0 | **VERIFIED** |
| Physical device | Keystore/OEM/lifecycle | No device | **NOT VERIFIED** |
| Full API 26 suite | All instrumentation classes | Not run | **NOT VERIFIED** |
| Full API 35 suite | All instrumentation classes | Not rerun in Phase 2.6 | **NOT VERIFIED** |
| UI automation | Compose sign-in/enrollment screens | Not driven | **NOT VERIFIED** |
| HTTPS/TLS | Deployed backend | Local debug HTTP only | **NOT VERIFIED** |

### 3.1 Database evidence

```text
API 35 E2E device f33cc549-e9a0-455d-a2d8-8195bd262db0
state UNVERIFIED | sequence 3 | policy 0 | digest 32 bytes | revoked

API 26 focused device 9f43b8be-414b-497e-9f33-d7f29ef971da
state UNVERIFIED | sequence 3 | policy 0 | digest 32 bytes | revoked

API 35 expiry device 4c9edd30-c1db-470a-b47e-7320ec892c20
state UNVERIFIED | sequence 0 | no digest | not revoked
```

The expiry device was used only to prove server-side bearer expiry and refresh; it never sent a heartbeat.

---

## 4. Artifacts

```text
App APK
android/app/build/outputs/apk/development/debug/app-development-debug.apk
SHA-256: fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d

Test APK
android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk
SHA-256: 7eed80d365669ce8e0c4523692b9760a6ca143bffa64e3d66fafb49963593e2c

Test source
SHA-256: 065d72383e5d96738e1c0a35533e5b1028b7243efbbc5621af8514a7e3730142
```

The app APK hash is identical to Phase 2.5, so the installed production app binary did not change.

---

## 5. Production integrity

```text
GuardrailVpnService.kt   603e9c911289f57810c7867ed48cbb127d9ecf8916b2ebcb2db36e9f31abeb1c
app/AndroidManifest.xml  f0daf0205e0af4f40fa9f90e6fd5ecbf0cd6f3f49f947f56f0e3bf58e693e582
vpn/AndroidManifest.xml  834fe3ebc212bf64a06054b2459a322d65ce2608e6e99d0a91e68c03b9759abf
app/build.gradle.kts     bbb6adb4fa87eefd303f993bd61ede382bddf09e54be586bacf2adc7ba9e16cc
```

These match the Phase 2.5 values. No backend file was modified.

| Check | Result |
|---|---|
| Production app APK hash unchanged | **VERIFIED** |
| Production service hash unchanged | **VERIFIED** |
| Both manifest hashes unchanged | **VERIFIED** |
| Gradle/build file hash unchanged | **VERIFIED** |
| Backend source/schema/migration changed | **NO** |
| API contract changed | **NO** |
| Dependency changed | **NO** |
| Production credentials or data used | **NO** |
| Backend exposed publicly | **NO** |
| Staged/committed/pushed | **NO** |

---

## 6. Gates and readiness

Phase 2.6 did not change any owner decision or authorization:

| Measure | Status |
|---|---|
| APVs | 19 unchanged; all remain `AWAITING` |
| Approved / conditional / rejected / deferred | 0 / 0 / 0 / 0 |
| Q-6 retention | `OPEN` |
| M7 authorization | **NOT ESTABLISHED** |
| M7 responsibility | `UNASSIGNED` |
| Policy-backed `PROTECTED` | **NOT AUTHORIZED / NOT IMPLEMENTED** |
| Event reporting | **NOT AUTHORIZED** |
| Policy integration | **NOT READY** |

| Workstream | Verdict |
|---|---|
| **Android-to-backend heartbeat E2E** | **`VERIFIED ON API 35 AND API 26 EMULATORS`** |
| **Heartbeat-only Android M6** | **`EMULATOR E2E VERIFIED; READY WITH BLOCKERS`** — physical, UI, and lifecycle evidence remain missing |
| **Full Android M6** | **`NOT READY`** — policy, event, M7, physical, and lifecycle evidence remain outstanding |
| **M4 runtime** | **`DEGRADED / PASS_THROUGH_NO_POLICY`** — unchanged |

---

## 7. Verification performed

| Check | Status |
|---|---|
| Local PostgreSQL `guardrail_test` at head | **VERIFIED** — `c5d8b9e0f1a2` |
| Redis test DB reachable | **VERIFIED** — `PONG` |
| Backend health | **VERIFIED** — `{"status":"ok"}` |
| Backend focused auth/device/heartbeat/replay suites | **VERIFIED** — exit 0 |
| Android build + test APK | **VERIFIED** — exit 0 |
| API 35 2/2 E2E | **VERIFIED** |
| API 26 focused 1/1 E2E | **VERIFIED** |
| Registration and enrollment | **VERIFIED** |
| Keystore key non-exportability | **VERIFIED** — `encoded == null` |
| Sequence 1/2/3 and persistence | **VERIFIED** — DB sequence 3, digest 32 bytes |
| Duplicate / conflict / replay | **VERIFIED** — `duplicate:true`, `sequence_conflict`, `sequence_replayed` |
| Expired bearer / refresh | **VERIFIED** — `401`, refresh `200`, new bearer `200` |
| Outage / recovery | **VERIFIED** — `network_error`, then `200 UNVERIFIED` |
| Confirmed vs local-only logout | **VERIFIED** |
| Log redaction | **VERIFIED** — `NO_MATCHES` on both captures |
| Documentation links/fences | **VERIFIED** |
| Emulators stopped | **VERIFIED** |
| Physical device / UI / lifecycle / TLS | **NOT VERIFIED** |

---

## 8. Observations and limitations

1. **Minimum-TTL refresh sensitivity:** With `ACCESS_TOKEN_TTL_SECONDS=60`, the app’s 30-second access-token skew causes a refresh on each authorized call. The test passed, and the default 900-second TTL is unaffected. This is an auth-session configuration-boundary issue, not a heartbeat contract failure. It was not changed because production auth behavior is outside Phase 2.6’s authorized boundary.
2. **No physical device:** Keystore, OEM, StrongBox, Doze, reboot, handover, and process-death behavior remain unverified.
3. **UI not driven:** The instrumentation used production repositories and HTTP clients, not Compose UI automation.
4. **TLS not exercised:** The local backend was debug-only HTTP at `10.0.2.2`; production HTTPS was not tested.
5. **Corrupt-signature E2E not repeated:** Backend security tests cover invalid signatures; the Android E2E used valid signatures.
6. **Full suites not rerun:** Phase 2.5 remains the last full API 35 34/34 baseline; Phase 2.6 ran the new E2E class only.
7. **Policy/event/M7:** All remain blocked or unauthorized; no claim of full M6 completion is made.

---

## 9. Final position

**LOCAL ANDROID-TO-BACKEND HEARTBEAT E2E: VERIFIED ON API 35 AND API 26.**
**SEQUENCE, DUPLICATE, CONFLICT, REPLAY, REFRESH, OUTAGE/RECOVERY, LOGOUT: VERIFIED.**
**PRODUCTION APP APK/SERVICE/MANIFEST/GRADLE: UNCHANGED.**
**PHYSICAL DEVICE, UI, TLS, LIFECYCLE: NOT VERIFIED.**
**POLICY / EVENT / M7: NOT READY.**
**OVERALL ANDROID M6: NOT READY.**

Phase 2.6 completes the requested local integration acceptance for the heartbeat-only path. It does not establish policy-backed protection, event reporting, M7 authorization, or physical-device readiness.
