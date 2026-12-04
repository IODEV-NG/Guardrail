# Guardrail — M0 Validation Results

**M0 exit decision: PASS WITH BLOCKERS.**

The backend contract and the disposable Android build path passed. Android runtime behavior, physical-device behavior, design traceability, blocklist delivery, and several product contracts did not pass because they were unavailable or not implemented. This is not a production readiness decision.

**Date:** 2026-11-15.

---

## 1. Evidence summary

| ID | Check | Command / method | Result | Exit | Status |
|---|---|---|---|---|---|
| V1 | Design package reconciliation | Inspect `docs/frontend-design/` | Directory contains only `.DS_Store`; all eight expected deliverables absent | n/a | **BLOCKED — PLAN-01** |
| V2 | Backend full suite | `cd backend && .venv/bin/python -m pytest -q` | 395 collected tests; all passed | 0 | **VERIFIED** |
| V3 | Contract/security test coverage | Included in V2; inspect `tests/contract`, `tests/security`, relevant integration tests | Auth rotation/reuse, device keys, heartbeat, policy, events, contacts, delivery, unsubscribe covered | 0 | **VERIFIED** |
| V4 | APK build | `aapt2`, `javac`, `d8`, `zipalign`, `apksigner` | Signed APK produced | 0 | **VERIFIED** |
| V5 | APK manifest inspection | `aapt2 dump xmltree --file AndroidManifest.xml m0.apk` | `minSdkVersion=26`, `targetSdkVersion=35` | 0 | **VERIFIED** |
| V6 | APK metadata/hash | `aapt2 dump badging`; `stat`; `shasum -a 256` | Package `test.guardrail.m0`; 16,811 bytes; SHA-256 `0b8b6824…2db4e64` | 0 | **VERIFIED** |
| V7 | Emulator boot, attempt 1 | API 37 AVD cold boot | `sys.boot_completed=1`, then package/appops/activity services unavailable | non-zero install | **FAILED (environment)** |
| V8 | Emulator boot, attempt 2 | API 37 AVD with 4 GB/2 vCPU | `system_server` and package/activity/appops services found; boot-complete property absent | n/a | **BLOCKED** |
| V9 | APK install/launch | `adb install --no-incremental -r -g`; `am start` | Install did not return within 180 s; no package path; no activity; no logcat | n/a | **BLOCKED** |
| V10 | Android Keystore/SPKI/DER signing | Spike runtime | No app launch, so no key or signature output | n/a | **NOT VERIFIED** |
| V11 | `VpnService` DNS/route/protect/consent/revoke | Spike runtime | Not reached | n/a | **NOT VERIFIED** |
| V12 | WorkManager/heartbeat/lifecycle/accessibility | Spike/runtime | Not built or run | n/a | **NOT VERIFIED** |
| V13 | Migration history inspection | Read `backend/migrations/env.py` and all ten revisions | Chain/constraints match client contract; no migration executed | n/a | **VERIFIED (read-only)** |
| V14 | Documentation/link/heading checks | Manual/scripted package checks | 14 Markdown files; 0 broken links, 0 fence/heading errors; canonical IDs reconciled | 0 | **VERIFIED** |
| V15 | Production change check | `git status` / file inventory | No app, backend, schema, migration, test, config, brand-kit, or spec change; only `docs/frontend-implementation/` artifacts | n/a | **VERIFIED** |

No test was skipped or weakened. No result is reported as passed without an execution path.

---

## 2. Android devices and API versions

| Device | API | ABI | Use | Result |
|---|---|---|---|---|
| Emulator `m0-api37` (`sdk_gphone64_x86_64`, Pixel 6 profile) | 37 (Android 17) | x86_64 | Build/install/runtime attempt | Package services briefly unavailable; install blocked |
| Any physical Android device | — | — | Hardware validation | **Not available** |
| API 26 emulator/device | 26 | — | Minimum-API validation | **Not available** |

The APK targets SDK 35 and compiles against SDK 36. It is not evidence of behavior on target 35 or minimum 26.

---

## 3. Backend discrepancies found

The backend implementation and its tests are coherent. The discrepancies are in surrounding documentation and contract completeness:

1. **Push is documented but absent.** `docs/architecture.md` describes FCM/APNs; there is no token registration or push transport. PLAN-09 remains.
2. **Enrollment docs are stale.** `docs/android-enrollment.md` uses `POST /devices` and a push-token step; the implementation uses `POST /devices/register` and has no push token.
3. **Events are described as unimplemented.** `docs/api-contracts.md` says `/protection/events` is not implemented; the route and tests exist.
4. **Database-error status drift.** `docs/m6-plan.md` says 500; the current error mapping is 503 for database unavailability.
5. **No blocklist artifact.** Policy flags exist, but no domains, signature, license, or update endpoint. PLAN-02.
6. **No safe-search capability contract.** PLAN-03.
7. **One-click unsubscribe absent.** The adapter emits a `List-Unsubscribe` URL, not `List-Unsubscribe-Post`. PLAN-07 / Q-03.
8. **No push or GET token pages.** PLAN-05 / Q-02 and PLAN-09.

These were recorded, not “fixed” by changing backend code or inventing API fields.

---

## 4. Exit decision

### PASS WITH BLOCKERS

**Why not PASS:**

- No Android app was installed or launched, so Keystore signing, SPKI export against the backend verifier, `VpnService` establishment, consent, revocation, lifecycle recovery, WorkManager cadence, offline persistence, and accessibility remain unverified.
- No physical device or API 26 runtime was available.
- The design package is absent; screen-level traceability is impossible (PLAN-01).
- Real filtering cannot be claimed: no blocklist artifact (PLAN-02) and no enforceable safe-search/YouTube capability (PLAN-03).
- iOS and push remain separately blocked (PLAN-08, PLAN-09).

**Why not FAIL:**

- The disposable APK compiled, linked, dexed, aligned, and signed successfully with `minSdk 26`.
- The full backend suite passed (395 tests, exit 0), including contract, security, and integration coverage for the client-facing flows.
- No evidence contradicts the proposed DNS-only split-tunnel architecture; the runtime failure is an emulator/system-service failure, not a rejected design.
- The contract and build paths are sufficient to proceed with planning corrections and a re-run, but not to claim platform validation.

**M0 is therefore conditionally complete.** It is not a production-go decision.

---

## 5. Conditions before dependent milestones

| Gate | Required before | Condition |
|---|---|---|
| Android runtime re-run | M3 (identity) and M4 (VPN/DNS) | Install and launch on a stable API 26+ emulator or physical device. Capture `GuardrailM0` output and verify the Android key/signature with the backend `cryptography` verifier. |
| Keystore invalidation test | M3 | Delete/recreate the key, simulate invalidation where possible, confirm re-enrollment path and no silent key replacement. |
| VPN lifecycle matrix | M4/M6 | Consent, revoke, reboot, force-stop, battery saver, Doze, IPv4/IPv6, UDP/TCP DNS, `protect()`, and foreground notification. |
| Physical/OEM matrix | M9 | Pixel, Samsung, one aggressive-battery OEM; API 26 if approved; current target. |
| Design package | UI beyond M1 | Restore `docs/frontend-design/`; reconcile tokens/screens (PLAN-01). |
| Blocklist contract | M5/release | Signed, licensed, versioned artifact and rollback scheme (PLAN-02). |
| Safe-search contract | M5/release | Enforceable mechanism or explicit exclusion (PLAN-03). |
| Token pages | Web workstream | Hostname/TLS/proxy/log-redaction owner (PLAN-05 / Q-02). |
| iOS | iOS-4 | Entitlements, hardware, Xcode, and threshold decision (PLAN-08). |

---

## 6. Documentation and repository checks

- Required M0 documents exist: `M0-platform-spike.md`, `M0-backend-contract-verification.md`, `M0-architecture-decisions.md`, `M0-validation-results.md`.
- `open-questions.md` uses the canonical PLAN-01…PLAN-09 register and records M0 evidence.
- `IMPLEMENTATION-PLAN-REVIEW.md` is updated from the earlier planning-only claims.
- Relative links were checked against existing files.
- Only `docs/frontend-implementation/` was written. The disposable spike, `.m0-build`, and `.m0-avd` are inside that directory and are documented as non-production.
- No commit, staging, push, deployment, migration, production configuration, dependency installation, email, or external notification occurred.

---

## 7. Final M0 conclusion

The contract layer is ready for client implementation within the documented limits. The Android platform layer is not yet demonstrated. The next engineering action is a runtime re-run, not production feature work. The correct status is **PASS WITH BLOCKERS**, and any claim that Keystore, VPN, background execution, accessibility, physical-device behavior, real blocklist enforcement, safe search, or iOS parity has been validated would be false.
