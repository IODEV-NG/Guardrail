# Android M6 Phase 2.5 — Milestone Review

**Status:** **COMPLETE — TEST-ONLY HARNESS CORRECTION; API 35 34/34 AND API 26 11/11 PASSED; PRODUCTION UNCHANGED**
**Date:** 2026-11-23
**Scope:** Correct the VPN instrumentation setup defect, run the complete API 35 suite, and run the affected API 26 regression.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; no policy-backed `PROTECTED`, event queue, policy artifact, key, CDN, schema, API, dependency, or M7 authorization was added.

---

## 1. Outcome

Phase 2.5 corrected the Phase 2.4 test-harness defect and verified it across both available APIs.

- The pre-test `GuardrailVpnService.stop(context)` call was removed from `@Before` and `@After`.
- Cleanup now uses `Context.stopService()`, which only stops an existing service and never creates an `ACTION_STOP` start request.
- The consent assertion, test assertions, service behavior, and production startup path are unchanged.
- API 35 full instrumentation passed **34/34**, including both previously failing VPN tests.
- API 26 VPN passed **2/2**.
- API 26 Keystore/sequence regression passed **9/9**.
- The production app APK hash is **unchanged** from Phase 2.4.

---

## 2. Files changed

Source:

```text
android/app/src/androidTest/java/com/guardrail/android/VpnServiceIntegrationTest.kt
```

Documentation:

```text
docs/frontend-implementation/M6-phase2.5-harness-correction.md
docs/frontend-implementation/M6-phase2.5-runtime-validation.md
docs/frontend-implementation/M6-phase2.5-MILESTONE-REVIEW.md
docs/frontend-implementation/android-milestones.md
```

Generated evidence (ignored build output):

```text
android/app/build/phase25/
```

No production Android or backend source, manifest, Gradle, dependency, schema, migration, policy, key, CDN, Room, event-queue, WorkManager, boot-receiver, alarm, or reboot-recovery file changed.

---

## 3. Test results

| Target | Class / scope | Result | Status |
|---|---|---|---|
| API 35 | Full instrumentation suite | `OK (34 tests)`, 0 failed, 518.107 s | **VERIFIED** |
| API 35 | `AndroidKeystoreDeviceKeyStoreTest` | 9/9 | **VERIFIED** |
| API 35 | `AndroidKeystoreSessionStoreTest` | 5/5 | **VERIFIED** |
| API 35 | `DnsEngineDeviceTest` | 3/3 | **VERIFIED** |
| API 35 | `GuardrailAppTest` | 15/15 | **VERIFIED** |
| API 35 | `VpnServiceIntegrationTest` | 2/2 | **VERIFIED** |
| API 26 | `VpnServiceIntegrationTest` | `OK (2 tests)`, 17.38 s | **VERIFIED** |
| API 26 | `AndroidKeystoreDeviceKeyStoreTest` | `OK (9 tests)`, 1.105 s | **VERIFIED** |
| API 35 | First cold-boot attempt | No tests; process startup ANR | **NOT COUNTED / ENVIRONMENT** |
| API 26 | Full suite | Not run | **NOT VERIFIED** |
| Physical device | Keystore/FGS/OEM | No device | **NOT VERIFIED** |
| Real backend | Android-to-backend heartbeat | No test backend | **NOT VERIFIED** |
| Doze / handover / reboot | Lifecycle matrix | Not run | **NOT VERIFIED** |

The API 35 first attempt was not a test failure: it occurred before test execution under system-wide startup pressure (`Process ... failed to complete startup`; phone and System UI also ANRed). The settled retry is the recorded result.

---

## 4. Why the correction is safe

| Safety condition | Evidence |
|---|---|
| Consent check preserved | `VpnService.prepare(context)` assertion unchanged |
| Assertions preserved | No assertion, timeout, or test method removed |
| No tests skipped | Full API 35 suite ran all 34 tests |
| No FGS exception suppressed | No catch or suppression added |
| Cleanup preserved | `@After` stops an existing service via `stopService()` |
| Production service untouched | `GuardrailVpnService.kt` hash unchanged |
| Production APK untouched | APK hash `fe0a…` unchanged from Phase 2.4 |
| VPN routing/DNS untouched | No production source change |
| No permissions/manifest change | Both manifest hashes unchanged |
| No Gradle/dependency change | Build file hash unchanged |

`stopService()` never starts a service. The explicit `stoppingProtectionClosesTheTunnel` test still calls the production `GuardrailVpnService.stop()` after a genuine start, so the production stop path remains covered.

---

## 5. Production integrity

```text
GuardrailVpnService.kt   603e9c911289f57810c7867ed48cbb127d9ecf8916b2ebcb2db36e9f31abeb1c
app/AndroidManifest.xml  f0daf0205e0af4f40fa9f90e6fd5ecbf0cd6f3f49f947f56f0e3bf58e693e582
vpn/AndroidManifest.xml  834fe3ebc212bf64a06054b2459a322d65ce2608e6e99d0a91e68c03b9759abf
app/build.gradle.kts     bbb6adb4fa87eefd303f993bd61ede382bddf09e54be586bacf2adc7ba9e16cc
```

These match the pre-Phase-2.5 values. The production APK is:

```text
fe0a52074b94cd69aa9203f18a3c1006e34b7db981f305aa5dce2e6b83b4ef5d
```

The corrected test APK is:

```text
7e9c76f9d873f02a15b950fb1e8eb8021afc584fbb93548ab8b473097051ce86
```

The test APK changed only because the test source changed; the app APK did not.

---

## 6. Gates and readiness

Phase 2.5 did not change any owner decision or authorization:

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
| **VPN instrumentation harness** | **`CORRECTED AND VERIFIED`** |
| **API 35 instrumentation** | **`34/34 PASS`** |
| **API 26 affected regression** | **`11/11 PASS`** |
| **Heartbeat-only Android M6** | **`READY WITH BLOCKERS`** — emulator suite is green; physical, backend, and lifecycle evidence remain missing |
| **Full Android M6** | **`NOT READY`** — policy, event, M7, and physical/backend evidence remain outstanding |

---

## 7. Verification performed

| Check | Status |
|---|---|
| Test-only source diff isolated | **VERIFIED** |
| Production service hash unchanged | **VERIFIED** |
| Manifest hashes unchanged | **VERIFIED** |
| Gradle/build file hash unchanged | **VERIFIED** |
| Production app APK hash unchanged | **VERIFIED** |
| Corrected test APK built | **VERIFIED** |
| API 35 full suite 34/34 | **VERIFIED** |
| API 35 both VPN tests | **VERIFIED** |
| API 35 no FGS timeout in final run | **VERIFIED by logcat** |
| API 26 VPN 2/2 | **VERIFIED** |
| API 26 Keystore/sequence 9/9 | **VERIFIED** |
| Emulators stopped | **VERIFIED** — no active devices |
| Documentation links and fences | **VERIFIED** |
| Physical/backend/lifecycle | **NOT VERIFIED** |
| Full API 26 suite | **NOT VERIFIED** |

---

## 8. Limitations

- The API 35 full suite required a settled retry after a cold-boot system-startup ANR; the first attempt is not counted.
- No physical Android hardware was available.
- No staging/test backend or authorized physical test build was available.
- No full API 26 suite was run; only VPN and Keystore/sequence coverage was executed.
- Doze, handover, process death, reboot, post-reboot, and OEM behavior remain unverified.
- The production `promoteToForeground()` return-value hardening remains a separate, unaddressed observation from Phase 2.4.
- The 518-second API 35 duration is an observed loaded-emulator runtime, not a performance guarantee.

---

## 9. Final position

**HARNESS: CORRECTED — TEST-ONLY.**
**API 35: 34/34 PASSED.**
**API 26 VPN + KEYSTORE/SEQUENCE: 11/11 PASSED.**
**PRODUCTION APK/SERVICE/MANIFEST/GRADLE: UNCHANGED.**
**PHYSICAL / REAL BACKEND / LIFECYCLE: NOT VERIFIED.**
**POLICY / EVENT / M7: NOT READY.**
**OVERALL ANDROID M6: NOT READY.**

Phase 2.5 completes the requested test-only correction and cross-API verification. It does not close a policy/event/M7 gate or prove physical-device, backend, Doze, handover, reboot, or OEM behavior.
