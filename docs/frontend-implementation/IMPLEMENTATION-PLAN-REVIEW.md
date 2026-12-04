# Guardrail — Implementation Plan Review

**Status:** PLANNING + M0/M0.1/M0.2/M0.3 VALIDATION COMPLETE WITH BLOCKERS; M1 ANDROID FOUNDATION IMPLEMENTED AND M1.1 HARDENED AS A LABELLED PREVIEW; M2 AUTHENTICATION AND M3 DEVICE IDENTITY IMPLEMENTED; M4 DNS-ONLY VPN IMPLEMENTED AND AUTOMATED-VERIFIED WITH BLOCKERS.
**M5 assessment decision:** **PASS WITH BLOCKERS — DESIGN ONLY.** M5 defines a category-separated, versioned `.grdpol` artifact with ECDSA P-256 signing, an embedded public-key keyring, monotonic rollback protection, expiry with last-known-good degradation, atomic activation, bounded suffix/exact matching, NXDOMAIN behavior, and a gated implementation plan. It also establishes two hard blockers: **no blocklist source is approved** (upstream provenance, GPL/CC obligations, stale/archived sources), and the current `GET /protection/policy` response has **no artifact descriptor** for a client to consume. M4 remains pass-through; no filtering code, backend contract, migration, dependency, or M4 behavior changed. See `M5-source-assessment.md`, `M5-policy-architecture.md`, `M5-signature-and-distribution-design.md`, `M5-filtering-capability-review.md`, and `M5-implementation-plan.md`.
**M4 exit decision:** **PASS WITH BLOCKERS** — a real DNS-only `VpnService` owns a TUN with no default route, forwards A/AAAA over protected IPv4/IPv6 UDP and TCP sockets, bounds parsing/flows, resets to `UNVERIFIED` on process start, and reports a healthy no-policy tunnel as `DEGRADED / PASS_THROUGH_NO_POLICY`, never `PROTECTED`. `service:vpn` passes 28/28 JVM tests; the full JVM suite passes 163 tests with 5 opt-in skips; instrumentation passes 28/28 on API 26 and 28/28 on API 35, including real-TUN IPv4 UDP, IPv6 UDP, and TCP; lint reports 0 errors / 33 warnings. Exact APK SHA-256: `785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc`. No approved blocklist exists, so no filtering claim is possible. Platform revocation/force-stop/reboot/permission-withdrawal, WiFi/mobile handover, FGS interruption/Doze, API 27–34, physical/OEM DNS, and DoH/DoT bypass remain unverified. See `M4-vpn-dns-implementation.md`, `M4-dns-security-review.md`, `M4-platform-integration-results.md`, and `M4-test-report.md`.
**M3 exit decision:** **PASS WITH BLOCKERS** — a non-exportable P-256 Keystore identity, idempotent registration with same-key reconciliation, device list/detail/soft revocation, explicit re-enrollment, and real onboarding/Settings wiring are implemented. Backend device suites pass 46/46, core-data JVM tests pass 72/72 with the local backend, and instrumentation passes 23/23 on API 26 and API 35; lint reports 0 errors / 33 warnings. Registration remains bearer-only because the backend does not verify device signatures there; M6 owns possession proof. Physical-device/OEM Keystore, real OS invalidation, the 10-device cap through the UI, production configuration, and full live E2E remain unverified. See `M3-device-identity-implementation.md`, `M3-enrollment-security-review.md`, `M3-backend-integration-results.md`, and `M3-test-report.md`.
**M2 exit decision:** **PASS WITH BLOCKERS** — register/login/refresh/logout match the backend, refresh tokens are Keystore-encrypted, access tokens are memory-only, refresh is serialized with reuse/family revocation handling, logout is offline-aware, 50 JVM tests and 14/14 instrumentation on API 26/API 35 pass, 3 local-backend integration tests pass, and lint reports 0 errors / 33 warnings. Physical-device/OEM behavior, real OS key invalidation, production auth configuration, and full live E2E remain unverified. See `M2-authentication-implementation.md`, `M2-session-security-review.md`, `M2-backend-integration-results.md`, and `M2-test-report.md`.
**M1.1 exit decision:** **PASS WITH BLOCKERS** — the 9-test Compose suite passes on API 26 and API 35, unit tests pass 17/17, lint reports 0 errors / 33 pinned-version warnings, both flavors build, the 26-screen inventory and navigation are audited, and preview/production boundaries are gated. Manual TalkBack/physical-device validation remains blocked. See `M1.1-quality-report.md`, `M1.1-design-inventory-audit.md`, and `M1.1-accessibility-report.md`.
**M1 exit decision:** **SUPERSEDED BY M1.1** — the M1 foundation was implemented and has now been hardened. No production filtering, backend integration, secure token storage, physical-device validation, or release approval is claimed. See `M1-implementation-report.md`.
**M0 exit decision:** **PASS WITH BLOCKERS** — backend contracts and the disposable build path passed; Android runtime and hardware behavior did not.
**M0.1 exit decision:** **PASS WITH BLOCKERS** — API 35 install/launch, Keystore signing/persistence, enrollment, two signed heartbeats, process-death recovery, VPN establishment, and `protect()` passed. DNS routing, FGS startup, reboot, battery, WorkManager, accessibility, physical hardware, API 26, and OS key invalidation remain unverified.
**M0.2 exit decision:** **PASS WITH BLOCKERS** — API 35 state integrity, FGS promotion/notification, IPv4/IPv6 UDP/TCP DNS, system resolver, no-default-route, TUN closure, process-kill recovery, and Doze passed. Revocation is partial; reboot, API 26, physical hardware, WorkManager, live degraded-state heartbeat, and real policy/blocklist remain unverified.
**M0.3 exit decision:** **PASS WITH BLOCKERS** — final harness rebuild/source-equivalence, exact-v5 APK runtime, API 35 revocation callback and recovery, controlled reboot, live degraded heartbeat, and API 26 core runtime passed. Physical hardware/OEMs, API 26 revocation/reboot, API 29–34, WorkManager cadence, exact-v5 heartbeat/reboot reruns, and real policy/blocklist remain blocked or unverified.

This report summarizes the planning package, the M0 spike, the backend contract verification, unresolved decisions, and the M1 Android foundation. M1 is a preview implementation with sample data. It does not claim production filtering, a production Android release, a web token page, an iOS app, a backend change, a migration, or a deployment.

---

## 1. Exact files created or changed

### Planning package (created before M0)

1. `README.md`
2. `android-architecture.md`
3. `android-milestones.md`
4. `api-integration.md`
5. `security-and-privacy.md`
6. `testing-and-release.md`
7. `web-token-pages.md`
8. `ios-roadmap.md`
9. `open-questions.md`
10. `IMPLEMENTATION-PLAN-REVIEW.md` (this file)

### M0 outputs (created)

- `M0-platform-spike.md`
- `M0-backend-contract-verification.md`
- `M0-architecture-decisions.md`
- `M0-validation-results.md`
- `m0-spike/AndroidManifest.xml`
- `m0-spike/src/test/guardrail/m0/MainActivity.java`
- `m0-spike/src/test/guardrail/m0/TestVpnService.java`

### M0 disposable generated artifacts (not production)

- `.m0-build/` — `base.apk`, `aligned.apk`, `m0.apk`, `m0.apk.idsig`, `dex/classes.dex`, `debug.keystore`
- `.m0-avd/` — AVD data, emulator logs, `spike-result.txt`, `install-retry.log`

### M0.3 outputs (created or changed)

- `M0.3-final-apk-validation.md`
- `M0.3-revocation-and-recovery.md`
- `M0.3-heartbeat-consistency.md`
- `M0.3-platform-coverage.md`
- `M0.3-final-review.md`
- `m0.2-spike/src/test/guardrail/m02/M03Evidence.java` (created)
- `m0.2-spike/src/test/guardrail/m02/M03Heartbeat.java` (created)
- `m0.2-spike/src/test/guardrail/m02/M02VpnService.java` (watchdog and revocation evidence)
- `m0.2-spike/src/test/guardrail/m02/MainActivity.java` (heartbeat/evidence modes; consent off UI thread)
- `m0.2-spike/src/test/guardrail/m02/M02Application.java` (process-start evidence)
- `m0.2-spike/AndroidManifest.xml` (cleartext enabled for the local test backend)
- `.m03-build/` (rebuilds, APKs, DEX, source hashes)
- `.m03-avd/` (logs, screenshots/XML dumps, state and heartbeat evidence)

### Existing documents updated in M0

- `README.md` — canonical blocker IDs and M0 status.
- `android-milestones.md` — actual M0 spike result and runtime gate.
- `android-architecture.md` — canonical `PLAN-04` reference.
- `web-token-pages.md` — `PLAN-05 / Q-02` reference.
- `ios-roadmap.md` — `PLAN-08` reference.
- `open-questions.md` — canonical register, M0 status, runtime observations.
- `IMPLEMENTATION-PLAN-REVIEW.md` — this update.

No production application, backend, schema, migration, test, configuration, dependency, brand-kit, or specification file was changed. The repository has no commits, so Git cannot distinguish these files from pre-existing untracked project files; the file inventory is the evidence.

---

## 2. Existing architecture and API files inspected

### Architecture, product, and security documents

- `docs/engineering-spec.md`
- `docs/architecture.md`
- `docs/android-enrollment.md`
- `docs/ios-enrollment.md`
- `docs/api-contracts.md`
- `docs/frontend-api-handoff.md`
- `docs/decisions.md`
- `docs/security.md`
- `docs/threat-model.md`
- `docs/privacy-policy.md`
- `docs/phase-1-plan.md`
- `docs/m6-plan.md`
- `docs/m7-plan.md`
- `docs/m7-token-operations.md`

### Backend implementation

- `backend/app/main.py`, `config.py`, `dependencies.py`, `errors.py`
- `backend/app/api/v1/{auth,devices,protection,accountability,notifications}.py`
- `backend/app/schemas/{auth,devices,policy,heartbeat,contacts,events}.py`
- `backend/app/models/{constants,devices,accountability,protection}.py`
- `backend/app/services/{auth_service,device_service,policy_service,heartbeat_service,event_service,contact_service,notification_planner,notification_delivery,email_adapter}.py`
- `backend/app/security/{device_keys,device_signature,contact_tokens}.py`
- `backend/migrations/env.py` and the ten revisions in `backend/migrations/versions/`

### Tests

- `backend/tests/contract/test_heartbeat_contract.py`
- `backend/tests/contract/test_policy_document.py`
- `backend/tests/integration/{test_auth,test_devices,test_policy,test_heartbeat,test_m7_contacts,test_m7_delivery,test_m7_events,test_m7_state_alerts,test_staleness}.py`
- `backend/tests/security/{test_replay,test_token_reuse,test_contact_tokens}.py`
- `backend/tests/unit/{test_device_signature,test_device_keys}.py`

### Brand, design, and specification

- `Guardrail-Brand-Kit/README.md`
- `Guardrail-Brand-Kit/tokens/guardrail-tokens.json`
- `Guardrail-Brand-Kit/tokens/guardrail-tokens.css`
- `Guardrail-Brand-Kit/tokens/tailwind.guardrail.js`
- `Guardrail — Core Product & Engineering Specification.pdf` (source requirement, not edited)

### Design package: restored before M1

`docs/frontend-design/` was empty during the M0 planning review. Before M1, the approved package was restored with all eight deliverables:

- `README.md`
- `01-experience-spec.md`
- `02-design-system.md`
- `03-api-screen-map.md`
- `04-accessibility-responsive.md`
- `05-open-questions.md`
- `design-review.html`
- `FINAL-REVIEW.md`

M1 read the restored package and implemented the required auth/onboarding/core screen set. This assumes the task brief's direction that the restored package was approved; no separate product/design sign-off record is present. PLAN-01 is therefore **RESTORED / READ**, not a closed release gate. Font licensing remains PLAN-15.

---

## 3. Proposed technology choices and reasons

| Choice | Reason | M0 status |
|---|---|---|
| Kotlin + Jetpack Compose + Material 3 | Existing architecture specifies Kotlin/Compose; state-driven UI suits the five-state model. | Not runtime-tested; spike was Java-only. |
| Minimum API 26 (PROPOSED) | Mature `VpnService`, WorkManager, notification channels, EC Keystore, broad coverage. | APK compiled with min 26; API 26 runtime unavailable. Requires PLAN-04. |
| Hilt, Navigation Compose, Coroutines/Flow | Lifecycle-aware structure and testable boundaries. | Not tested. |
| OkHttp + kotlinx.serialization | Explicit DTOs, interceptors/authenticator for rotation, strict JSON. | Not tested. |
| Room + DataStore | Cached devices/contacts/status; sequence, session metadata, clock offset. | Design only. |
| Android Keystore EC P-256 | Matches backend `ES256-DER`; non-exportable private key; DER signature. | Code exists; runtime blocked. |
| Foreground `VpnService` + WorkManager | Five-minute reporting cannot be guaranteed by WorkManager alone; VPN is already visible and OS-managed. | Runtime blocked. |
| Static HTML/CSS/JS token pages behind Caddy | Two confirmation forms do not justify a SPA; smaller security surface. | Not implemented; PLAN-05 / Q-02. |
| SwiftUI + Keychain + FamilyControls/ManagedSettings/NetworkExtension for iOS | Native capabilities; explicitly feasibility-gated. | Not implemented; PLAN-08. |

The “M0 status” column is historical. M1 subsequently built the Kotlin/Compose/Hilt/Navigation foundation and ran 4 Compose tests on API 26; see §16. OkHttp/serialization, Room/DataStore, Keystore, and VPN/FGS remain unimplemented.

No dependency was installed or added by M0.

---

## 4. Milestone dependency map

```text
M0 spike ───────────────► M3 identity ─────────► M6 heartbeat/state
   │                          │                       │
M1 foundation ─► M2 auth ─────┘                       │
   │                                                  │
   └────────────► M4 VPN/DNS ─► M5 policy/apply ──────┘
                                   │
M2 + M3 ─────────► M7 contacts ────┼────────► M8 activity/settings
                                   │
                                   └────────► M9 hardening/release

Web token pages: independent of Android UI; blocked by PLAN-05 / Q-02.
iOS: independent, blocked by entitlements, Xcode, hardware, and PLAN-08.
```

Hard dependencies:

- M3 needs M0 key validation and M2 session. **M0 key validation is not yet executed; re-run required.**
- M4 needs M0 DNS/lifecycle validation. **M0 runtime validation is blocked; M4 cannot claim readiness.**
- M5 needs M4 and cannot ship real filtering until PLAN-02/PLAN-03 close.
- M6 needs M3, M4, and M5.
- M7 needs M2 and M3; can run parallel to M5/M6.
- M8 needs M7 and the status path.
- M9 needs all Android milestones and a restored design package.
- Web can start once hosting ownership is approved.
- iOS cannot be scheduled until its gates clear.

---

## 5. Security and privacy risks

| Risk | Planned control | Residual/blocked |
|---|---|---|
| Refresh-token theft | Keystore-encrypted storage; memory-only access token; rotation/reuse detection | Compromised device |
| Device key theft | Non-exportable EC Keystore key; no export path | Root/compromised OS; hardware backing unverified |
| Token in logs/URLs | No token routes in app; redaction; token-page query removal; proxy log policy | Proxy misconfiguration, OS/vendor logs |
| Heartbeat/event replay | Sequence + timestamp + signature; server gate | Clock manipulation/root |
| DNS bypass | DNS-only design + documented DoH/DoT/hardcoded-resolver limitation | Cannot guarantee universal filtering |
| False protection claim | Single state evaluator; no promotion without evidence; bounded copy | Platform/OEM behavior |
| Contact PII leakage | Owner-only access; minimal cache; no logging | Backend/operator access disclosed |
| Token-page leakage | Same-origin, CSP, no-referrer, no-store, no third-party assets, generic errors | PLAN-05 / Q-02 |
| Blocklist supply chain | License/provenance/signature requirements | No artifact contract (PLAN-02) |
| Overclaiming safe search/YouTube | Explicitly not acknowledged as enforced | PLAN-03 |
| Push/settings overclaim | No push transport planned | PLAN-09 |
| Accessibility failure | Explicit criteria and manual test plan | Not run; design package missing |

The client must never collect browsing history, URLs, domains, page titles, searches, messages, screenshots, or keystrokes, and must never add Accessibility/notification-listener surveillance.

---

## 6. Android hardware-validation requirements

Before any release claim, validate on physical devices at the proposed minimum and current API, across at least Pixel and two other OEMs:

1. Keystore EC P-256 creation, SPKI export, DER signing, and backend verification.
2. StrongBox availability/fallback and whether a hardware-backed claim is supportable.
3. `VpnService` split-tunnel DNS routing, UDP/TCP 53, IPv4/IPv6, and upstream `protect()`.
4. DoH/DoT/hardcoded-resolver bypass behavior.
5. Screen-off/Doze/battery-saver/reboot/force-stop/VPN-revoke behavior.
6. WorkManager cadence vs the five-minute expectation.
7. Sequence persistence across crash/restart; timestamp/clock skew.
8. Foreground notification behavior and VPN consent/revocation.
9. TalkBack, Switch Access, 320 dp, 200% font, reduced motion.
10. Battery impact and OEM background-kill behavior.

**M0 result:** No physical device was available. The API 37 emulator did not complete a usable boot for app installation. No item in this list is validated. Emulator results do not satisfy hardware validation.

---

## 7. Web token-page hosting blockers

- No `infrastructure/` directory or committed proxy configuration.
- No production hostname/TLS ownership.
- No GET `/accountability/accept` or `/accountability/unsubscribe` route.
- No static asset deployment location.
- No proxy log-redaction configuration; token query strings must not be logged.
- No security-header owner/reviewer.
- No one-click unsubscribe support; `List-Unsubscribe` URL only.
- No browser/accessibility test environment or executed tests.

The plan specifies same-origin static pages, confirmation-first POSTs, token capture/removal, generic errors, CSP, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`, no third-party assets, and scanner-safe GETs. None is implemented.

---

## 8. iOS capability limitations

- FamilyControls/Screen Time and Network Extension entitlements are not approved.
- Full Xcode and physical test devices are unavailable in this environment.
- `BGTaskScheduler` is opportunistic; a five-minute heartbeat cannot be promised.
- The backend’s 600/900-second warn/alert thresholds are global; iOS may read offline frequently (PLAN-08).
- Consumer iOS has no Device Owner equivalent; removal resistance requires supervision/MDM.
- DNS behavior differs from Android; without the entitlement, only ManagedSettings-style restrictions may be possible.
- No push/APNs transport exists (PLAN-09).
- No Android parity claim is supportable. Any such UI is a defect.

---

## 9. Estimated complexity and sequencing

No calendar estimates or delivery dates are fabricated. Relative complexity:

| Workstream | Relative size | Criticality |
|---|---|---|
| M0 platform/contract spike | M | Gate for identity/VPN; runtime re-run required |
| M1 foundation/design system | M | Foundation |
| M2 auth/session | M | Foundation |
| M3 device identity/enrollment | M | Foundation; M0 key evidence pending |
| M4 VPN/DNS foundation | L | High risk; M0 runtime evidence pending |
| M5 policy/blocklist application | L | Blocked by PLAN-02/03 |
| M6 heartbeat/state/recovery | L | High risk |
| M7 contacts/preferences | M | Parallelizable |
| M8 activity/settings | M | Depends on M7 |
| M9 hardening/release | L | Final gate |
| Web token pages | M | Separate; hosting-blocked |
| iOS | XL, externally gated | Not schedulable yet |

Recommended sequence: M1 planning/foundation can start; M2 can proceed; M3/M4 require a successful runtime re-run; M5 waits for M4 and contract closure; M6 follows; M7 runs in parallel; M8; M9. Web starts only after PLAN-05 / Q-02 ownership. iOS starts only after entitlements and hardware exist.

---

## 10. Decisions requiring approval before implementation

1. Restore the approved design package and confirm screen IDs/copy (PLAN-01).
2. Approve the Android dependency set and Gradle modules.
3. Approve minimum API 26 or another minimum, plus background-execution policy (PLAN-04).
4. Approve the blocklist artifact/license/signature/update model (PLAN-02).
5. Decide how `safe_search` and `youtube_restricted_mode` are enforced or excluded (PLAN-03).
6. Assign token-page hosting/TLS/proxy/log-redaction ownership (PLAN-05 / Q-02).
7. Decide one-click unsubscribe policy; keep POST confirmation unless backend changes (PLAN-07 / Q-03).
8. Decide iOS staleness thresholds or accept frequent offline states (PLAN-08).
9. Confirm email-only notifications and no push (PLAN-09).
10. Confirm no password reset/account deletion/profile edit until backend contracts exist (PLAN-10).
11. Approve privacy/retention/legal copy (PLAN-11).
12. Decide certificate pinning and attestation claims (PLAN-12/PLAN-13).
13. Approve font licensing/fallback and visual QA after design restoration (PLAN-15).
14. Assign Android signing/distribution/staged-rollout ownership (PLAN-16).
15. Approve local notification scope; do not invent an alert channel (PLAN-17).
16. Approve a runtime re-run environment (physical Android device or a stable API 26+ emulator) before M3/M4 validation.

---

## 11. Validation performed for this M0 update

### Executed successfully

```text
Command: cd backend && .venv/bin/python -m pytest -q
Result: 395 collected tests; all passed
Exit code: 0
Status: VERIFIED
```

```text
Command: aapt2 link / javac / d8 / zipalign / apksigner
Result: signed disposable APK; 16,811 bytes
Exit code: 0
Status: VERIFIED
```

```text
Command: aapt2 dump xmltree --file AndroidManifest.xml m0.apk
Result: minSdkVersion=26, targetSdkVersion=35
Exit code: 0
Status: VERIFIED
```

```text
Command: aapt2 dump badging m0.apk; stat; shasum -a 256
Result: package test.guardrail.m0; SHA-256 0b8b6824c6f5c92dc018b43089f5da35932f66b0df85c4f99d27cabff2db4e64
Exit code: 0
Status: VERIFIED
```

### Executed but blocked or failed

```text
Command: adb -s emulator-5554 install --no-incremental -r -g .m0-build/m0.apk
Result attempt 1: cmd: Failure calling service package: Broken pipe (32); appops/activity/package missing
Result attempt 2: Error: device is still booting; INSTALL_EXIT=1
Status: FAILED/BLOCKED (environment), no app installed
```

No `GuardrailM0` logcat output, Keystore result, VPN result, or backend device-signature verification exists. Those checks are **NOT VERIFIED**.

### Not executed

- Android Keystore runtime test.
- Android `VpnService` establishment, DNS forwarding, IPv4/IPv6, UDP/TCP, `protect()`.
- VPN consent, revocation, reboot, force-stop, battery saver, Doze.
- WorkManager cadence.
- Compose, accessibility, TalkBack, font-scale, responsive layout.
- Web token-page browser tests.
- iOS tests.
- Physical-device/OEM tests.

### Documentation checks

- All required M0/M0.1/M0.2 files exist.
- Relative links resolve; the package audit reports 27 Markdown files and 0 broken links or fence errors (audited 2026-11-16).
- Migration history was read to confirm the schema constraints; no migration was executed.
- Canonical IDs are PLAN-01…PLAN-09 with the `PLAN-05 / Q-02`, `PLAN-06 / Q-01`, and `PLAN-07 / Q-03` aliases.
- Only `docs/frontend-implementation/` was written.
- No production change occurred.

---

## 12. M0-era confirmation (historical)

This section records the M0 boundary. M1 supersedes it only for the Android foundation described in §16.

- No frontend production application was written.
- No backend application code was changed.
- No database schema or migration was changed.
- No test or configuration was changed.
- No dependency was added.
- No API contract was changed.
- No brand-kit or engineering-specification file was changed.
- No commit, staging, push, or deployment occurred.
- No real email, push, or external notification provider was contacted.
- No real filtering or blocklist integration was performed.

**M0-era final status:** Planning and M0/M0.1/M0.2/M0.3 are complete to the extent this environment permits. Production implementation remains gated by PLAN-02, PLAN-03, PLAN-04 runtime/OEM evidence, PLAN-05 / Q-02, PLAN-08, and PLAN-09. **M0.3 exit: PASS WITH BLOCKERS.**

---

## 13. M0.1 addendum — runtime evidence and limits

**Files created:** `M0.1-runtime-validation.md`, `M0.1-device-test-matrix.md`, `M0.1-architecture-decision-updates.md`, and the disposable `m0.1-spike/` harness plus `.m01-build/` and `.m01-avd/` evidence.

**Executed:** API 35 boot/install/launch; Keystore P-256/SPKI/DER signing; persistence; manual deletion/recreation; Android key enrollment (`201`); signed heartbeats sequence 1 and 2 after force-stop (`200`, `PROTECTED`); VPN `establish()` and `protect()`.

**Blocked/failed:** DNS routing (IPv6 packets ignored; probe incomplete); FGS timeout (`startForegroundCount=0`, 21.5 s); stale `ESTABLISHED` state after force-stop; reboot, permission revocation, battery/Doze, WorkManager, TalkBack traversal/200% layout, physical device, API 26, and OS key invalidation.

**Reconciled:** `POST /api/v1/devices/register`; no push-token enrollment; `/protection/events` implemented; database failure maps to `503 service_unavailable`; architecture notifications are email-only with push unresolved. Blocklist, Safe Search/YouTube, push, and one-click unsubscribe remain unresolved.

**Boundary:** The harness is disposable test code under `docs/frontend-implementation/`; no production Android app, backend source/schema/migration/config, web token page, iOS implementation, dependency change, email, push, or deployment occurred.

---

## 14. M0.2 addendum — VPN reliability and state integrity

**Files created:** `M0.2-state-integrity.md`, `M0.2-foreground-service.md`, `M0.2-dns-validation.md`, `M0.2-lifecycle-results.md`, `M0.2-decision-review.md`, the disposable `m0.2-spike/` harness, and `.m02-build/` / `.m02-avd/` evidence.

**Executed:** 10/10 state-machine tests; process-start and force-stop reset; fresh-TUN/policy/resolver/DNS gates; bad-upstream degradation; FGS declaration, promotion, channel, and notification; IPv4 and IPv6 client DNS over UDP; DNS over TCP; Android system resolver; no-default-route and ordinary-traffic probe; TUN closure; process-kill restart; Doze; simulated backend acknowledgement gating.

**Blocked/partial:** Explicit `onRevoke()` was not captured, so revocation is partial. Reboot did not complete because the emulator exited during `adb reboot`; a later cold boot reset the app process but is not a reboot pass. API 26, physical hardware, OEM background policy, WorkManager, live degraded-state heartbeat, and real blocklist/policy remain unverified.

**Findings:** Persisted state remains a stale-file hazard and must be reset at process start. A DNS server address must be routed to the TUN but not assigned to it. TCP DNS requires stream reassembly and length-prefix preservation. FGS promotion passed on a stable API 35 run and the M0.1 timeout did not reproduce.

**Boundary:** Disposable harness only. No production Android app, backend/schema/migration/config change, dependency change, blocklist, web, iOS, email, push, commit, staging, push, or deployment occurred.

**M0.2 exit: PASS WITH BLOCKERS.**

---

## 15. M0.3 addendum — release-critical Android validation

**Files created:** `M0.3-final-apk-validation.md`, `M0.3-revocation-and-recovery.md`, `M0.3-heartbeat-consistency.md`, `M0.3-platform-coverage.md`, `M0.3-final-review.md`, plus the M0.3 harness changes and `.m03-build/` / `.m03-avd/` evidence.

**Executed:** rebuild of the final M0.2 APK from recorded inputs; exact v5 install on API 35 and API 26; 10/10 state tests; exact-v5 FGS/DNS/routes/degradation/revocation on API 35; API 26 DNS/resolver/degraded behavior; captured `onRevoke()`; re-consent/recovery; controlled reboot; live local-backend heartbeat sequence `UNVERIFIED → DEGRADED → PROTECTED`; WorkManager constraint review.

**Key finding:** the first controlled revocation removed the interface but delivered no `onRevoke()` callback; the harness still reported `PROTECTED`. A TUN/VPN-transport watchdog now fails closed on loss. An interface-only watchdog later caused a false stop on healthy API 26; accepting a VPN-transport network as an alternative fixed the false positive. Production must make the watchdog ownership-aware and must not rely on `onRevoke()` alone.

**Still blocked/unverified:** physical hardware and OEMs; API 26 revocation/reboot; API 29/31/33/34; WorkManager implementation/cadence; exact-v5 heartbeat/reboot/re-consent reruns; deterministic signed-APK reproduction; production backend/TLS; PLAN-02/03 policy and blocklist. The final API 35 system resolver returned A records only; no IPv6 underlay was demonstrated after manual network restoration. The TUN IPv6 client paths passed.

**Boundary:** disposable harness only. No production Android, filtering, backend/schema/migration/config, blocklist, web, iOS, email, push, dependency, commit, staging, push, or deployment change.

**M0.3 exit: PASS WITH BLOCKERS.**

---

## 16. M1 addendum — Android foundation and preview design system

**Status:** **M1 foundation documented; M1.1 automated gate PASS on API 26 and API 35** (manual accessibility remains blocked)
**Date:** 2026-11-16
**Full report:** `M1-implementation-report.md`
**M1.1 reports:** `M1.1-quality-report.md`, `M1.1-design-inventory-audit.md`, `M1.1-accessibility-report.md`

### What was implemented

- A single-activity Kotlin/Compose/Material 3 app under `android/` with Hilt, Navigation Compose, and ten Gradle modules.
- 26 screen entry points for the M1 auth, onboarding, Home/protection, Activity, contacts/consent, and settings/account/device scope.
- A preview design system with semantic five-state colours, typography/spacing/shape tokens, custom state icons, reusable components, light/dark themes, and 48 dp interaction targets.
- A central demo repository and ViewModel with labelled sample data.
- A fail-closed state resolver: cached/server-only `PROTECTED` becomes `UNVERIFIED`; live `PROTECTED` also requires all four local evidence checks.
- Foundation interfaces for typed API contracts, session storage, repository actions, and allowlist-redacted logging.
- Secure-by-default app configuration: no VPN/accessibility/notification-listener permissions, backup disabled, release cleartext blocked, debug localhost exception only.

### Source files added

```text
android/settings.gradle.kts
android/build.gradle.kts
android/gradle.properties
android/gradle/libs.versions.toml
android/gradle/wrapper/gradle-wrapper.properties
android/gradlew
android/gradlew.bat
android/app/build.gradle.kts
android/app/proguard-rules.pro
android/app/src/main/AndroidManifest.xml
android/app/src/main/java/com/guardrail/android/{AppModule,GuardrailActions,GuardrailApp,GuardrailApplication,GuardrailViewModel,MainActivity}.kt
android/app/src/main/res/... (theme, strings, launcher, backup/network config)
android/app/src/debug/res/xml/network_security_config.xml
android/app/src/androidTest/java/com/guardrail/android/GuardrailAppTest.kt
android/core/model/... (models, tests)
android/core/data/... (repository, session store, API contracts, redacted logging, tests)
android/core/designsystem/... (tokens, theme, components, state visuals, tests support)
android/feature/{auth,onboarding,home,activity,contacts,settings}/...
```

Build logs and generated APKs/reports remain under ignored `android/**/build/` or the local `android/` working directory. They are evidence, not source.

### Verification

```text
./gradlew test
17 tests, 0 failures — VERIFIED (exit 0)

./gradlew :app:assembleDevelopmentDebug :app:assembleDevelopmentDebugAndroidTest :app:assembleProductionDebug :app:lintDevelopmentDebug
BUILD SUCCESSFUL — VERIFIED (exit 0)

./gradlew :app:lintDevelopmentDebug
0 errors, 33 pinned-version warnings — VERIFIED (exit 0)

adb instrumentation / API 26
OK (9 tests), 105.08 s — VERIFIED (exit 0)

adb instrumentation / API 35
OK (9 tests), 206.73 s — VERIFIED (exit 0)

API 35 / API 26 install and launch
Success / activity reached; final suites pass — VERIFIED
```

### Limitations

- No production filtering, VPN, blocklist, DNS engine, or policy enforcement.
- No real auth/API transport, tokens, secure token storage, or backend calls.
- No persistence; demo state is in-memory and sample-labelled.
- API 35 required a host-GPU AVD and ART precompilation to avoid System UI startup ANRs. The final suite passes 9/9 on API 35; low-end cold-start performance is not validated.
- No physical-device/OEM validation, manual TalkBack/Switch Access traversal, battery/performance testing, release signing, or deployment.
- Poppins/Inter binaries are absent; platform sans-serif fallback is used (PLAN-15).
- API 26 remains the implemented/proposed minimum, not an approved release baseline (PLAN-04).
- PLAN-02, PLAN-03, PLAN-05/Q-02, PLAN-06/Q-01, PLAN-07/Q-03, PLAN-08, and PLAN-09 remain open.

### Boundary

No backend/schema/migration/config, `docs/frontend-design/`, brand kit, engineering specification, web, iOS, email, push, commit, staging, push, or deployment change occurred. The documentation changes were the M1 report, the required review/register updates, and a `README.md` index correction to stop claiming M1/design work was absent.

## 17. M1.1 hardening addendum

**Status:** **PASS WITH BLOCKERS** — automated verification complete; manual TalkBack/physical-device validation blocked.

M1.1 re-ran and expanded verification on the final APKs:

- API 35: `OK (9 tests)` in 206.73 s, using a host-GPU AVD and ART precompilation.
- API 26: `OK (9 tests)` in 105.08 s.
- Unit tests: 17/17, 0 failures.
- Lint: 0 errors, 33 pinned-version warnings; unused resources removed.
- Development, production-debug, and test APKs build successfully.
- All 26 native screen entry points were audited and are connected; four-tab navigation and the preview first-run journey were exercised.
- State/navigation fixes, demo labelling, production fixture gate, contrast corrections, and two 320 dp layout defects were implemented and re-checked.

**Blocked:** manual TalkBack announcements/traversal, physical-device/OEM testing, API 29–34, release signing/distribution, and all production backend/filtering work. No automated result substitutes for those.

**M1.1 exit: PASS WITH BLOCKERS.** Automated verification is complete on API 26 and API 35; manual TalkBack and physical-device validation remain blocked and must not be inferred from the automated pass.

## 18. M2 addendum — authentication and session lifecycle

**Status:** **PASS WITH BLOCKERS** — auth is implemented and automated-verified; physical-device, production, and release gates remain open.
**Date:** 2026-11-16
**Reports:** `M2-authentication-implementation.md`, `M2-session-security-review.md`, `M2-backend-integration-results.md`, `M2-test-report.md`

### What was implemented

- Real auth transport for `POST /api/v1/auth/{register,login,refresh,logout}` with bounded `HttpURLConnection`, no redirects, HTTPS enforcement, and stable error-code extraction.
- Registration `202 accepted` with no session; login token pair; refresh rotation; reuse detection; logout `204`.
- Android Keystore AES-256-GCM store for one atomic email + refresh-token blob; access token memory-only; no token logging.
- Fail-closed session state machine with serialized refresh, single-flight replay, credential epochs, and stale-response rejection.
- Terminal interruption handling for expiry/revocation, reuse, disabled account, and storage invalidation; transient restore failure retains credentials with retry/local sign-out.
- Local-first logout with explicit offline copy and only `204` confirming server revocation.
- Auth UI wiring and reason-specific interruption screens; no password-recovery path.

### Verification

```text
backend auth/security suites
31 passed — VERIFIED (exit 0)

./gradlew test
50 passed, 3 opt-in skipped — VERIFIED (exit 0)

GUARDRAIL_TEST_API_URL=http://127.0.0.1:8000 integration tests
3 passed — VERIFIED (exit 0)

API 26 instrumentation
14/14 — VERIFIED (exit 0)

API 35 instrumentation
14/14 — VERIFIED (exit 0)

lint + production debug build
0 errors / 33 warnings; APK built — VERIFIED (exit 0)
```

### Limitations

- No physical-device/OEM validation; emulator Keystore behavior is not a hardware guarantee.
- Real OS key invalidation was simulated by deleting the wrapping key.
- Production auth is not configured; integration used a local `guardrail_test` backend.
- No full live UI E2E; UI tests use fixtures/fakes.
- No certificate pinning, screenshot protection, release signing, or deployment.
- Access tokens remain valid until their 15-minute expiry after logout; only the refresh family is revoked.
- Manual accessibility, API 29–34, WorkManager cadence, VPN/filtering, policy, contacts, push, web, and iOS remain out of scope or unverified.

### Boundary

No backend, schema, migration, config, brand-kit, design-package, or specification change occurred. No commit, staging, push, deployment, or production action was performed.

## 19. M3 addendum — device enrollment and cryptographic identity

**Status:** **PASS WITH BLOCKERS** — device identity is implemented and automated-verified; physical-device, server-possession, production, and release gates remain open.
**Date:** 2026-11-17
**Reports:** `M3-device-identity-implementation.md`, `M3-enrollment-security-review.md`, `M3-backend-integration-results.md`, `M3-test-report.md`

### What was implemented

- Android Keystore EC P-256 key with no private-key export path; 91-byte SPKI DER public key; SHA-256 ECDSA DER signatures.
- `guardrail-signature-v1` canonical bytes and a local sign/verify self-test before enrollment.
- Idempotent `POST /api/v1/devices/register` with `201`/`200` success, same-key retry, `pending` persistence, and `Uncertain` reconciliation.
- Terminal `409 key_already_registered` handling and distinct `device_limit_reached` handling; no automatic second key or retry loop.
- Persisted device metadata separated from account identity, with a one-way owner hash rather than an email.
- Device list, detail, and soft revocation through authenticated routes; server revocation reconciled into local state.
- Explicit re-enrollment only: revoke the known server device, then delete the local key and metadata.
- Real onboarding enrollment states and Settings device management with loading, success, failure, retry, key-invalidated, revoked, empty, and removal-confirmation states.
- Onboarding copy explicitly says device identity only; it makes no VPN, filtering, or protection-active claim.

### Verification

```text
backend device ownership/key/signature suites
46 passed — VERIFIED (exit 0)

core-data JVM tests with local backend
72 passed, 0 skipped, 0 failed — VERIFIED (exit 0)

M3 local-backend integration
2 passed — VERIFIED (exit 0)

API 26 instrumentation
23/23 — VERIFIED (exit 0)

API 35 instrumentation
23/23 — VERIFIED (exit 0)

lint
0 errors / 33 pre-existing warnings — VERIFIED (exit 0)

development debug compile and full ./gradlew test
BUILD SUCCESSFUL — VERIFIED (exit 0)
```

### Limitations

- The backend does not verify a device signature on register/list/detail/revoke. Registration is bearer-authenticated; possession proof remains M6.
- No physical-device/OEM or StrongBox validation; emulator Keystore is not a hardware guarantee.
- Real OS-triggered key invalidation was not exercised. Missing-key and wrong-curve aliases cover the fail-closed classification.
- The 10-device cap, foreign-device 404, and maximum-device state were not driven through the live UI; backend suites and repository tests cover the contract.
- No production backend/TLS configuration, full live login-to-enrollment UI E2E, release signing, or deployment.
- No key rotation, attestation, managed mode, remote wipe, VPN, policy, heartbeat, contacts, push, iOS, or web work.

### Boundary

No backend, schema, migration, config, brand-kit, design-package, or specification change occurred. No commit, staging, push, deployment, or production action was performed. Work stopped at M3; M4 was not started.

## 20. M4 addendum — DNS-only VPN and truthful protection state

**Status:** **PASS WITH BLOCKERS** — DNS-only enforcement is implemented and automated-verified; platform lifecycle, physical/OEM, policy, and release gates remain open.
**Date:** 2026-11-17
**Reports:** `M4-vpn-dns-implementation.md`, `M4-dns-security-review.md`, `M4-platform-integration-results.md`, `M4-test-report.md`

### What was implemented

- New `service:vpn` Android library with a non-exported `GuardrailVpnService` and `BIND_VPN_SERVICE`.
- DNS-only TUN: IPv4 `10.111.222.1/32` + `.2/32`, IPv6 `fd00:1111:2222::1/128` + `::2/128`; DNS routed but not assigned; no default route.
- Foreground promotion before `establish()`; stop, revocation, descriptor loss, and reader loss all clean up and fail closed.
- Strict A/AAAA parser, IPv4/IPv6 UDP forwarding, TCP DNS with two-byte framing and bounded reassembly, protected upstream sockets, bounded worker pool/flow map.
- Local-only `ProtectionReason`, process-start reset, live monitor, and a state evaluator that cannot produce `PROTECTED` without verified policy plus healthy local evidence.
- Real consent flow, home/details DNS-only banner and stop action, pass-through onboarding copy, and removal of M1-only status copy.
- Security review with no critical/high findings; plaintext upstream, public fallback, limited response validation, and DoH/DoT bypass are documented residual risks.

### Verification

```text
service:vpn JVM
28/28 passed — VERIFIED (exit 0)

full JVM suite
163 tests, 5 opt-in skips, 0 failures — VERIFIED (exit 0)

API 26 instrumentation
28/28 — VERIFIED (exit 0), 138.44 s

API 35 instrumentation
28/28 — VERIFIED (exit 0), 100.73 s

lint
0 errors / 33 pre-existing warnings — VERIFIED (exit 0)

development debug build
BUILD SUCCESSFUL — VERIFIED (exit 0)

final APK
debug APK SHA-256 785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc — VERIFIED
```

### Limitations

- No blocklist/policy, so no filtering and no `PROTECTED` state; `DEGRADED` is the correct healthy M4 state.
- Platform revocation, force-stop/process death, reboot, permission withdrawal, WiFi/mobile handover, FGS interruption/Doze, and API 27–34 were not exercised.
- Physical-device/OEM resolver, private-DNS, and background-policy behavior is unverified.
- DNS is plaintext and may reach public fallback resolvers; DoH/DoT and direct-IP traffic bypass the tunnel.
- The TCP proxy is minimal and not a general TCP stack.

### Boundary

No backend, schema, migration, config, brand-kit, design-package, or specification change occurred. No commit, staging, push, deployment, or production action was performed. Work stopped at M4; M5 was not started.

## 21. M5 addendum — filtering policy and signed blocklist assessment

**Status:** **PASS WITH BLOCKERS — DESIGN ONLY; NOT IMPLEMENTED**  
**Date:** 2026-11-17  
**Reports:** `M5-source-assessment.md`, `M5-policy-architecture.md`, `M5-signature-and-distribution-design.md`, `M5-filtering-capability-review.md`, `M5-implementation-plan.md`

### What was assessed

- Original specification/backend policy contract, M0.2/M0.3 DNS evidence, M1 architecture, M2 session transport, M3 device identity, M4 `service:vpn`, and all M4 reports.
- Eight candidate sources against adult, ads/tracker, malware/phishing coverage, licence, commercial redistribution, attribution, update cadence, format, false-positive posture, offline usability, and maintenance.
- A signed policy artifact and Android verification/keyring design.
- A category-separated matching design with normalization, allowlist precedence, expiry/rollback, atomic activation, and bounded memory/CPU.
- Protection-state reasons and UI copy that preserve the five-state model.
- Threat model, failure recovery, performance/storage estimates, and an ordered gated implementation plan.

### Key findings

1. **No source is approved for production.** 1Hosts (MPL-2.0) and Bon-Appetit (CC BY-SA 4.0) are the conditional technical priority, but both aggregate upstream lists with different terms. OISD and Hagezi are GPL-3.0. StevenBlack's MIT repository includes CC BY-NC-SA/non-commercial inputs. URLhaus is not a redistributable open-data feed for this use. Block List Project is archived.
2. **The current backend cannot deliver a signed domain artifact.** The policy response has flags/version/timestamp only; `custom_allowlist`/`custom_blocklist` are required empty. A future additive descriptor is required. No endpoint or migration was added.
3. **M4 pass-through is unchanged.** No policy means `DEGRADED / PASS_THROUGH_NO_POLICY`; M5 does not change DNS behavior, state code, manifests, dependencies, or VPN code.
4. **Expiry is a new product constraint.** The backend deliberately has no policy expiry; M5 proposes a signed 7-day freshness/14-day maximum lifetime and an expired last-known-good that continues filtering but reports `DEGRADED`.
5. **The design avoids common traps:** no private key in the app, no unsigned/partial activation, no version downgrade, no domain bytes in logs, no TLS interception/Accessibility/notification surveillance, and no claim that DNS filtering blocks all content.

### Verification performed

This milestone changed documentation only. No M5 build, artifact, signature, filter, or device test exists. License findings are source-page findings, not legal advice. M4’s previously recorded suites remain the last executed runtime evidence; they were not re-run because no code changed.

### Limitations / blockers

- Legal/provenance review for every source and upstream input.
- Adult-category default/opt-in and app-store policy decision.
- Backend artifact descriptor contract, CDN ownership/logging, and key-policy approval.
- Signing key ceremony/HSM and rotation/revocation procedure.
- Freshness/expiry reconciliation with the existing no-expiry backend.
- No M5 artifact tooling, local filter, state integration, API 26/35 tests, or performance benchmark.
- DoH/DoT, direct-IP, custom stacks, shared domains, CNAME cloaking, cached DNS and alternate VPNs remain bypasses.

### Boundary

No production filtering, blocklist download/bundle, endpoint, schema, migration, dependency, authentication, enrollment, VPN, M4 behavior, brand guide, or specification change occurred. No commit, staging, push, deployment, or release action was performed. Work stops at this assessment; implementation is not authorized.
