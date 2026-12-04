# Guardrail — Android Milestones

**Status:** PLANNING + M0 SPIKE COMPLETE WITH BLOCKERS. M0 validated the disposable build and backend contracts; Android runtime is blocked. No production milestone has started. Each milestone is independently reviewable and must leave the app in an honest state; a partially built screen must not claim protection it cannot verify.

**Sequencing principle:** prove the platform primitives before building screens around them. The cryptographic and VPN spikes come first because a failure there changes the product, not just the UI.

**Launch Phase 0 — decision closure and Android MVP scope freeze (2026-11-23): COMPLETE AS A DECISION PACKAGE; 19 OF 19 APVS AWAITING; FILTERING NOT IMPLEMENTED.** The launch index and decision matrix reconcile the actual repository: M1–M4 and M6 heartbeat-only behavior exist; the backend policy route returns flags and a per-device version but no signed domain artifact; M7 code/migrations are present but remain unauthorized; no source is legally cleared. The proposed Android MVP is DNS-only domain filtering for approved categories, with adult content off by default and explicit opt-in, no custom lists, no TLS interception, no query history, no image/video claim, no universal DoH/DoT bypass claim, and no iOS parity. No decision is approved. The recommended first implementation step is **M5.4 — Synthetic Signed-Policy Vertical Slice**, using synthetic domains and test keys only, after APV-03/13/14/16 are recorded. Physical-device, production TLS, reboot/handover/Doze, policy-backed `PROTECTED`, accountability authorization, store compliance, and release evidence remain **NOT VERIFIED / NOT AUTHORIZED**. See [`docs/launch/README.md`](../launch/README.md), [`approval-decision-matrix.md`](../launch/approval-decision-matrix.md), [`android-mvp-scope.md`](../launch/android-mvp-scope.md), [`mvp-acceptance-criteria.md`](../launch/mvp-acceptance-criteria.md), [`public-launch-roadmap.md`](../launch/public-launch-roadmap.md), and [`PHASE-0-REVIEW.md`](../launch/PHASE-0-REVIEW.md).

---

## Dependency map

```text
M0 platform/contract spike ──┬──> M3 device identity ──> M6 heartbeat/state
                             │                             │
M1 foundation/design system ─┼──> M2 auth/session ─────────┤
                             │                             │
                             └──> M4 VPN/DNS foundation ──> M5 policy/apply
                                                           │
M2 + M3 ─────────────────────> M7 contacts/preferences ────┤
                                                           ▼
                                                     M8 activity/settings
                                                           │
                                                           ▼
                                                     M9 hardening/release
```

M4 may start after M1 and does not need a real policy; it can use test vectors. M5 cannot ship real filtering until PLAN-02 and PLAN-03 are resolved. M6 needs M3, M4, and M5 because the heartbeat acknowledges an applied policy and reports verified enforcement. M7 can proceed in parallel with M5/M6 once auth/enrollment exists. M8 depends on M7 and the heartbeat/status read path. M9 is last.

---

## M0 — Platform and contract feasibility spike

**Objective:** Validate the assumptions that would invalidate the architecture before production code is committed.

**Scope:** A throwaway or `android/spike` harness, not a shippable app. No production UI, no release signing, no backend changes.

**Files/modules expected:**

- `android/spike/keystore/` — EC P-256 generation, SPKI export, DER signature, verification with backend-compatible vectors.
- `android/spike/dns-vpn/` — minimal `VpnService` with synthetic DNS route, UDP/TCP DNS parse, protected upstream socket.
- `android/spike/lifecycle/` — foreground service + WorkManager behavior after screen-off, reboot, force-stop, and OEM battery modes.
- `android/spike/README.md` — device/model/API results and limitations.

**Dependencies/prerequisites:** Android SDK/Gradle installation approval; physical devices at the proposed minimum and current API; a staging/local backend; no production data.

**API contracts:** None consumed for release. Signature vectors come from `backend/tests/unit/test_device_signature.py`, `backend/tests/contract/test_heartbeat_contract.py`, and the canonical `guardrail-signature-v1` contract.

**Tasks:**

1. Generate an EC P-256 key in Keystore, export SPKI DER, and sign the exact canonical heartbeat bytes.
2. Verify the signature with the backend verifier on the same vectors; record DER vs raw encoding behavior.
3. Determine whether StrongBox is available, whether it changes behavior, and whether fallback is seamless.
4. Build a DNS-only split tunnel: synthetic resolver address, host route, UDP/TCP 53, IPv4/IPv6, upstream `protect()`.
5. Measure whether apps using DoH/DoT or hardcoded resolvers bypass the tunnel.
6. Test service survival after screen-off, Doze, reboot, force-stop, VPN revoke, and aggressive OEM battery management.
7. Test WorkManager’s real cadence against the five-minute product expectation.
8. Record which claims are supportable; explicitly reject hardware-backed/uninterrupted claims that fail.

**Acceptance criteria:**

- A Kotlin-generated signature verifies in the Python backend test fixture.
- The tunnel resolves allowed test domains and returns NXDOMAIN for a blocked test domain without logging the domain.
- The spike documents at least one supported and one unsupported/limited OEM behavior.
- No production key, account, or real contact data is used.
- The spike result either confirms the architecture or records a blocking platform change.

**Automated tests:** Signature vector test on JVM/device; DNS parser unit tests; a small instrumentation test for tunnel establishment.  
**Manual device tests:** Screen-off, reboot, force-stop, VPN revoke, airplane mode, battery saver, at least two OEM families.  
**Security/privacy checks:** No query logging, no token logging, no private key export, no Accessibility/notification-listener permissions, no cleartext.  
**Risks/rollback:** Spike code is deleted or quarantined; production modules are not built on unverified assumptions. If Keystore or DNS-only routing fails, stop and revise the architecture before M3/M4.  
**Out of scope:** Production UI, backend changes, blocklist selection, Play release, iOS.

**M0 result (2026-11-15):** The spike was built as a disposable Java APK under `docs/frontend-implementation/m0-spike/`, not as the `android/spike/` Kotlin project listed above. The APK compiled with `minSdk 26`, linked, dexed, aligned, and signed. The only available emulator was API 37 x86_64; the first boot lost the package/appops/activity services and the retry returned `Error: device is still booting`, so the APK never installed or launched. No Keystore, `VpnService`, lifecycle, WorkManager, or accessibility result exists. The acceptance criteria above are therefore **not met**; M3 and M4 remain gated on a runtime re-run. No physical device was available. See `M0-validation-results.md`.

---

## M1 — Android foundation and design system

**Objective:** Create a buildable, testable, accessible Compose shell with Guardrail tokens, navigation, and module boundaries.

**Files/modules expected:**

- `android/settings.gradle.kts`, root `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`.
- `android/build-logic/` convention plugins.
- `android/app/` — application, activity, navigation host, Hilt entry points, `AndroidManifest.xml`.
- `android/core/model/` — protection state, contacts, devices, delivery status domain models.
- `android/core/designsystem/` — `GuardrailTheme`, color/type/spacing/shape tokens, `ProtectionStateCard`, `StateBadge`, `OfflineBanner`.
- `android/core/ui/` — insets, focus, `TimestampText`, accessible list rows.
- `android/core/common/` — dispatchers, clock, result/error types, redaction helpers.
- `android/core/testing/` — test rules, fake clock, fixture loader.
- `android/feature/home/` — placeholder home state only; no API claims.
- `android/feature/settings/` — shell for privacy/limitations/about.
- `android/app/src/main/res/values/strings.xml`, `values-night/`, `xml/network_security_config.xml`.
- `.github/workflows/android.yml` or the repository's existing CI location (do not add CI until approved).

**Dependencies/prerequisites:** M0 architecture decision; dependency approval; Android toolchain.

**API contracts:** None. Build a fake repository interface so UI never invents network behavior.

**Tasks:**

1. Configure Compose, Hilt, Navigation, Room/DataStore dependencies, and convention plugins.
2. Implement brand token mapping from `Guardrail-Brand-Kit/tokens/guardrail-tokens.json`; do not modify the brand kit.
3. Implement the five-state component with icon + label + text; verify contrast.
4. Implement the single-activity nav shell and Auth/Onboarding/Main graph boundaries.
5. Add string resources, 48 dp targets, edge-to-edge insets, font-scale-friendly layouts, reduced-motion handling.
6. Add a debug-only fake API and fake clock.
7. Configure release `allowBackup=false`, cleartext disabled, and a debug-only localhost exception.
8. Add lint/detekt/unit-test tasks and a minimal compose UI test.

**Acceptance criteria:**

- Debug build assembles; lint/type checks pass; placeholder screens show honest “not configured” states.
- No screen displays “Protected” without a state object that includes verification evidence.
- All five states render distinctly without colour alone.
- 320 dp width and 200% font scale do not clip the shell.
- No production hostname, secret, or analytics SDK is present.

**Automated tests:** Theme/state snapshot or semantics tests; navigation back-stack test; string-resource presence test; lint.  
**Manual tests:** TalkBack pass over the shell; keyboard/switch focus; light/dark; 320 dp; 200% font.  
**Security/privacy checks:** Manifest permission review (no Accessibility, no notification listener, no unused package visibility); backup disabled; no logging of fake secrets.  
**Risks/rollback:** Module setup churn; revert convention plugins independently. Missing design package means visual fidelity is provisional (PLAN-01).  
**Out of scope:** Real auth, enrollment, VPN, server data, final screen copy.

---

## M2 — Authentication and secure session management

**Objective:** Implement account creation, sign-in, token rotation, logout, and a session state machine that preserves local enforcement when the backend is unavailable.

**Files/modules expected:**

- `feature/auth/` — welcome, create account, sign in, session-expired, account-unavailable.
- `core/network/` — `ApiClient`, `AuthApi`, DTOs, error envelope parser, auth interceptor.
- `core/security/` — refresh-token encryption/Keystore AES-GCM wrapper.
- `core/datastore/` — session metadata, onboarding flags, server-clock offset.
- `core/model/` — `SessionState` (`SignedOut`, `Active`, `Refreshing`, `Expired`, `AccountUnavailable`).
- `app/` — auth graph and Hilt bindings.
- Tests: `feature/auth/src/test/`, `core/network/src/test/`, `core/security/src/androidTest/`.

**Dependencies/prerequisites:** M1; API base URL configuration; TLS trust decision; no password reset contract.

**API contracts:** `POST /auth/register`, `/login`, `/refresh`, `/logout`.

**Tasks:**

1. Build strict DTOs and parse the error envelope; ignore additive unknown fields but reject unknown enums.
2. Store refresh token encrypted; keep access token in memory only.
3. Implement single-flight refresh with a mutex; retry original request once.
4. Map `401 token_reuse_detected` to session termination; map `503` to retry.
5. Implement neutral registration success and generic login failure copy.
6. Ensure sign-out works offline and does not stop an active VPN.
7. Add a server-clock offset from the HTTP `Date` header.
8. Redact Authorization/refresh/token fields from all log paths.

**Acceptance criteria:**

- Register always presents the same neutral result, regardless of account existence.
- A valid login reaches Home/Onboarding; an invalid login shows one generic message.
- Concurrent 401s produce one refresh request; the old token is never reused.
- Reuse detection clears the session and explains that it ended.
- 503 does not clear the session or show “wrong password.”
- No token appears in DataStore plaintext, logs, or UI.

**Automated tests:** MockWebServer success/401/403/429/503; concurrent refresh; token reuse; logout idempotence; encrypted-store instrumentation; log-redaction assertion.  
**Manual tests:** Bad credentials, offline sign-in, process death, token-expiry routing.  
**Security/privacy checks:** Keystore usage; no access-token persistence; no credentials in logs; no clipboard; no WebView.  
**Risks/rollback:** Refresh race or encryption migration. Roll back auth feature flag while preserving server session; never roll back by weakening token storage.  
**Out of scope:** Password reset, account deletion, profile edit, social login, biometric unlock.

---

## M3 — Device enrollment and cryptographic identity

**Objective:** Give the device a non-exportable signing identity, register it idempotently, and expose device management without exposing key material.

**Files/modules expected:**

- `core/security/` — `DeviceKeyStore`, `CanonicalHeartbeat`, `SignatureEncoder`, key invalidation detection.
- `feature/onboarding/` — device naming and enrollment step.
- `feature/devices/` — list, detail, removal confirmation.
- `core/network/` — `DevicesApi`, DTOs.
- `core/database/` — device cache DAO/entity.
- `core/datastore/` — `device_id`, `key_id`, enrollment metadata.
- Tests: signature vectors, device registration, device ownership UI states.

**Dependencies/prerequisites:** M0 key validation; M2 active session; dependency approval.

**API contracts:** `POST /devices/register`, `GET /devices`, `GET /devices/{id}`, `DELETE /devices/{id}`.

**Tasks:**

1. Generate EC P-256 in Keystore; export base64 SPKI DER.
2. Register with platform/OS/app version and consumer mode.
3. Persist IDs; support 200 idempotent retry.
4. Handle 409 key conflict and device limit without loops.
5. Build device list/detail with state, last heartbeat, policy version, revocation status.
6. Implement removal confirmation with exact soft-revocation language.
7. Detect key invalidation and route to re-enrollment, not silent replacement.
8. Add signing self-test using the canonical heartbeat bytes.

**Acceptance criteria:**

- A new device is registered once and survives app restart with the same `device_id`/`key_id`.
- Retrying the same registration returns 200 and does not create a duplicate.
- No screen or log exposes `key_id`, public key, or private key.
- Removal is idempotent, does not claim remote wipe, and does not rewrite protection state.
- A keystore invalidation is surfaced as a recovery state.

**Automated tests:** Keystore instrumentation; registration 201/200/409; device list/detail; removal; canonical bytes golden test.  
**Manual tests:** Reinstall/key loss; two devices; max-device state (test account); foreign device 404.  
**Security/privacy checks:** Private key nonexportability test where supported; no key logging; no backup of key material; no attestation claim.  
**Risks/rollback:** Keystore behavior varies by OEM/StrongBox. Do not ship a fallback that exports private keys. Roll back enrollment feature, not the key.  
**Out of scope:** Key rotation, attestation, managed/Device Owner mode, remote wipe.

---

## M4 — VPN/DNS protection foundation

**Objective:** Establish a DNS-only filtering path that can be started, stopped, verified, and reported honestly, using a test policy.

**Files/modules expected:**

- `service/vpn/` — `GuardrailVpnService`, `TunController`, `DnsPacketParser`, `DnsResponseWriter`, `UpstreamResolver`, `VpnHealthMonitor`.
- `core/model/` — local enforcement state, policy decision, DNS engine error.
- `feature/onboarding/` — VPN consent explanation.
- `feature/protection/` — protection detail and limitations.
- `app/` — foreground service declaration, boot receiver, notification channel.
- Tests: DNS parser, policy engine test vectors, instrumentation tunnel test.

**Dependencies/prerequisites:** M1; M0 DNS routing validation; no real blocklist required (test vectors).

**API contracts:** None in this milestone; policy input is a local test fixture.

**Tasks:**

1. Implement split-tunnel synthetic DNS routing; do not route all traffic.
2. Parse UDP/TCP DNS for IPv4/IPv6; bound sizes and concurrency.
3. Normalize domains without logging them.
4. Return NXDOMAIN for test blocked domains; forward allowed queries through protected sockets.
5. Implement health verification and a single state evaluator.
6. Handle VPN consent denial, OS revocation, reboot, and force-stop as `DISABLED`/`UNVERIFIED`, never tamper.
7. Add persistent foreground notification with no sensitive detail.
8. Document DoH/DoT/hardcoded-resolver bypass in limitations.

**Acceptance criteria:**

- A test blocked domain returns NXDOMAIN; an allowed domain resolves; no payload/history is stored.
- The service starts only after explicit consent and stops on revocation.
- “Protected” requires interface + route + resolver self-check + applied test policy.
- No domain or query appears in logs, crash data, or notification.
- No default-route userspace forwarding is attempted.

**Automated tests:** DNS parser fuzz/edge cases; conformance vectors; service lifecycle instrumentation; log-redaction test.  
**Manual tests:** Airplane mode, Wi-Fi/mobile switch, IPv6-only network, VPN revoke, reboot, battery saver, two OEMs.  
**Security/privacy checks:** No TLS interception; no Accessibility/notification listener; no persistent query log; `protect()` upstream; no exported service without permission.  
**Risks/rollback:** DNS-only route may miss apps with custom resolvers; document, do not overclaim. Roll back by shipping with the service disabled, not by faking state.  
**Out of scope:** Real blocklist, policy sync, heartbeat, full-tunnel forwarding, content filtering.

---

## M5 — Policy synchronization and application

**Objective:** Fetch, validate, cache, apply, and acknowledge policy without breaking offline enforcement.

**Files/modules expected:**

- `core/network/` — `PolicyApi`, policy DTOs, ETag store.
- `core/database/` — policy snapshot + ETag cache.
- `service/vpn/` — `PolicyRepository`, `PolicyApplier`, immutable `DomainPolicyEngine`.
- `feature/protection/` — policy version, last applied policy, limitations.
- `core/model/` — policy capability matrix.
- Tests: contract fixtures, atomic apply, offline/corrupt policy.

**Dependencies/prerequisites:** M4; **PLAN-02 resolved** for a real blocklist; **PLAN-03 resolved** for unsupported flags.

**API contracts:** `GET /protection/policy?device_id=...` with `If-None-Match`.

**Tasks:**

1. Fetch with ETag; handle 200/304/404/403/503.
2. Validate types and empty custom lists; reject unknown/invalid snapshots.
3. Build an immutable engine snapshot and swap atomically.
4. Persist only after apply; expose applied version for heartbeat acknowledgement.
5. Keep last valid policy on fetch/parse/apply failure.
6. Integrate a licensed, versioned blocklist artifact once approved; verify provenance/signature before use.
7. Implement capability reporting internally; do not claim unsupported safe-search/YouTube enforcement.
8. Show “Last applied policy” and “Current enforcement not verified” when appropriate.

**Acceptance criteria:**

- 304 uses cache; 200 applies; 404 never becomes a permissive policy.
- A corrupt snapshot keeps the prior engine and produces a degraded/unverified state.
- Offline restart still enforces the last valid policy.
- Acknowledged version equals the version actually loaded.
- No unsupported policy field is reported as enforced.
- No real blocklist is used without recorded license/provenance.

**Automated tests:** Contract fixture 200/304/404; atomic-apply under failure injection; restart; invalid/malformed document; ETag; no-ack-before-apply.  
**Manual tests:** Publish new policy, rollback-as-new-version, airplane-mode restart, corrupted local cache.  
**Security/privacy checks:** No document logging; custom lists stay empty; artifact verification; no query logging.  
**Risks/rollback:** Policy lockout or bad blocklist. Rollback publishes a new policy version or ships a new artifact; never silently lower local version. PLAN-02/03 may block release.  
**Out of scope:** Policy editing UI, custom allow/block lists, delta sync, server-side filtering.

---

## M6 — Heartbeat, protection state, and recovery

**Implementation readiness (2026-11-19):** **READY WITH BLOCKERS.** Heartbeat transport, sequence persistence, in-service scheduling, and local `DEGRADED`/`UNVERIFIED`/`DISABLED` reporting can be implemented independently. Policy-backed `PROTECTED`, non-zero policy acknowledgement, and durable event reporting remain blocked by the 19 outstanding M5.3 approvals, the unresolved sequence-loss recovery choice, and the absent event-queue storage decision. See [`M6-android-implementation-readiness.md`](M6-android-implementation-readiness.md), the [`test matrix`](M6-android-test-matrix.md), and the [`implementation plan`](M6-android-implementation-plan.md).

**Phase 1 status (2026-11-19): IMPLEMENTED — HEARTBEAT-ONLY; FULL M6 NOT COMPLETE.** Signed `DEGRADED`/`UNVERIFIED`/`DISABLED` reporting, fail-closed sequence persistence, five-minute in-service scheduling, retry/refresh/recovery handling, last check-in presentation, and best-effort final `DISABLED` are implemented. Sequence loss is resolved conservatively for this phase: stop reporting and require explicit re-enrollment; sequence 1 is never inferred for an existing device. `PROTECTED`, non-zero policy acknowledgement, policy download, filtering, and event delivery remain out of scope. JVM, backend contract, lint, development build, and API 35 instrumentation checks passed; physical-device, older-API, and OEM lifecycle behavior remain **NOT VERIFIED**. See [`M6-phase1-heartbeat-implementation-report.md`](M6-phase1-heartbeat-implementation-report.md).

**Phase 1 F-01/F-02 remediation (2026-11-21): REMEDIATED — JVM, LINT, BUILD, AND FOCUSED API 35 INSTRUMENTATION VERIFIED.** Enrollment persistence and coordinator restoration now run off the Main dispatcher, and sequence initialization failure can no longer produce a successful enrollment. All 182 unique Android JVM cases have 0 failures/errors (5 opt-in backend integration tests skipped); lint reports 0 errors/33 warnings; the development APK was rebuilt; the nine focused API 35 Keystore/storage instrumentation tests passed. The full API 35 instrumentation suite did not complete because the existing VPN foreground-service test hit a foreground-start timeout on the headless emulator. Physical-device, API 26, Doze/reboot, and OEM behavior remain **NOT VERIFIED**. See [`M6-phase1-remediation-report.md`](M6-phase1-remediation-report.md).

**Phase 2 policy/event planning (2026-11-21): POLICY — NOT READY; EVENT REPORTING — READY WITH BLOCKERS; FULL M6 — NOT READY.** The complete policy integration design is documented against the M5.1 baseline, but all 19 M5.3 approvals remain `AWAITING` (0 approved), the backend has no artifact descriptor or distribution path, and Android has no policy fetch, parser, keyring, installer, matcher, or policy state. M4 therefore remains `DEGRADED / PASS_THROUGH_NO_POLICY`, and policy-backed `PROTECTED` remains unavailable. The backend `POST /api/v1/protection/events` route, canonical identity, idempotency, outbox, and tests are implemented, but the M7 authorization/documentation record is unresolved, Android has no durable event queue, event retention is undecided, and the ±120-second new-event window prevents indefinite offline capture. See [`M6-phase2-policy-integration-readiness.md`](M6-phase2-policy-integration-readiness.md), [`M6-phase2-event-reporting-architecture.md`](M6-phase2-event-reporting-architecture.md), [`M6-phase2-approval-dependency-matrix.md`](M6-phase2-approval-dependency-matrix.md), and [`M6-phase2-implementation-plan.md`](M6-phase2-implementation-plan.md).

**Phase 2.1 decision package (2026-11-21): PREPARED — NO DECISIONS MADE; NO RUNTIME AUTHORIZED.** Six owner-review documents now make the remaining event-timestamp, durable-queue, M7 documentation, policy-approval, and sequencing decisions explicit. The recommended event option is strict near-real-time handling (Option A); Room remains a conditional queue recommendation with no dependency or database created; Q-6 retention is unresolved; all 19 M5.3 approvals remain `AWAITING`; and the M7 backend code is not treated as authorized. Full Android M6 remains `NOT READY`. See [`M6-phase2.1-event-timestamp-decision-brief.md`](M6-phase2.1-event-timestamp-decision-brief.md), [`M6-phase2.1-event-queue-approval-brief.md`](M6-phase2.1-event-queue-approval-brief.md), [`M6-phase2.1-documentation-reconciliation-proposal.md`](M6-phase2.1-documentation-reconciliation-proposal.md), [`M6-phase2.1-policy-approval-priorities.md`](M6-phase2.1-policy-approval-priorities.md), [`M6-phase2.1-next-step-plan.md`](M6-phase2.1-next-step-plan.md), and [`M6-phase2.1-MILESTONE-REVIEW.md`](M6-phase2.1-MILESTONE-REVIEW.md).

**Phase 2.2 decision intake (2026-11-21): PREPARED — NO DECISIONS RECEIVED; NO RUNTIME AUTHORIZED.** Six records reconcile all 19 M5.3 approvals, the event timestamp/queue/storage/retention decisions, the policy implementation gates, and the M7 authorization/documentation discrepancy. All 19 APVs remain `AWAITING`; Q-6 remains `OPEN`; formal M7 authorization is not established and responsibility is unassigned. Heartbeat-only M6 is `READY WITH BLOCKERS`; event reporting, policy integration, M7 authorization, and overall Android M6 are `NOT READY`. Option A remains the timestamp recommendation; Room remains conditional with no dependency or database; policy implementation remains blocked. See [`M6-phase2.2-owner-decision-register.md`](M6-phase2.2-owner-decision-register.md), [`M6-phase2.2-event-decision-records.md`](M6-phase2.2-event-decision-records.md), [`M6-phase2.2-policy-approval-gates.md`](M6-phase2.2-policy-approval-gates.md), [`M6-phase2.2-M7-authorization-record.md`](M6-phase2.2-M7-authorization-record.md), [`M6-phase2.2-readiness-assessment.md`](M6-phase2.2-readiness-assessment.md), and [`M6-phase2.2-MILESTONE-REVIEW.md`](M6-phase2.2-MILESTONE-REVIEW.md).

**Phase 2.3 heartbeat validation and owner handoff (2026-11-21): PREPARED — VALIDATION PARTIAL; ALL DECISIONS STILL OPEN.** Four records define the heartbeat-only validation matrix, the complete 19-APV owner packet, the independent work sequence, and this review. The focused JVM baseline passes **104 tests** with 0 failures/exit 0; nine focused API 35 Keystore/storage tests passed previously; the last full API 35 instrumentation run remains failed at the existing foreground-service timeout. No device is attached and the `emulator` command is unavailable, so physical-device Keystore, API 26, real-backend acceptance, process death, FGS interruption, Doze/handover, and reboot remain **NOT VERIFIED**. All 19 APVs remain `AWAITING`; Q-6 remains `OPEN`; M7 authorization is not established and responsibility is unassigned. Heartbeat-only M6 is `READY WITH BLOCKERS`; event reporting, policy integration, M7 authorization, and overall Android M6 remain `NOT READY`. See [`M6-phase2.3-heartbeat-validation-plan.md`](M6-phase2.3-heartbeat-validation-plan.md), [`M6-phase2.3-owner-decision-handoff.md`](M6-phase2.3-owner-decision-handoff.md), [`M6-phase2.3-independent-work-plan.md`](M6-phase2.3-independent-work-plan.md), and [`M6-phase2.3-MILESTONE-REVIEW.md`](M6-phase2.3-MILESTONE-REVIEW.md).

**Phase 2.4 Android environment recovery and FGS investigation (2026-11-23): ENVIRONMENT RECOVERED — API 35/26 FOCUSED EVIDENCE CAPTURED; FULL API 35 SUITE AND PHYSICAL EVIDENCE STILL BLOCKED.** The SDK, Android Studio JBR, platform-tools, emulator, existing API 35/26 AVDs, and Gradle SDK resolution were available; the earlier failure was a session PATH/broken-default-Java problem, not a missing SDK. API 35 passed **9/9** focused Keystore/storage tests and reproduced the VPN foreground-service crash; API 26 passed **9/9** Keystore/storage and **2/2** VPN tests with the same APKs. The API 35 failure is isolated to the VPN test calling `ACTION_STOP` before any successful start: the OS records a foreground-start requirement with `startForegroundCount:0`, the stop path correctly does not call `startForeground()`, and the process is killed. The production `ACTION_START` path is not proven faulty; a test-only correction is recommended under separate scope. No runtime/source change was made. Physical-device, real-backend, full API 35 suite, Doze/handover, reboot, and OEM evidence remain **NOT VERIFIED**; all 19 APVs remain `AWAITING`, Q-6 remains `OPEN`, and M7 authorization remains unestablished. Heartbeat-only M6 is `READY WITH BLOCKERS`; event reporting, policy integration, M7 authorization, and overall Android M6 remain `NOT READY`. See [`M6-phase2.4-android-environment-assessment.md`](M6-phase2.4-android-environment-assessment.md), [`M6-phase2.4-foreground-service-investigation.md`](M6-phase2.4-foreground-service-investigation.md), [`M6-phase2.4-runtime-validation-runbook.md`](M6-phase2.4-runtime-validation-runbook.md), and [`M6-phase2.4-MILESTONE-REVIEW.md`](M6-phase2.4-MILESTONE-REVIEW.md).

**Phase 2.5 VPN instrumentation harness correction and cross-API verification (2026-11-23): COMPLETE — TEST-ONLY; API 35 34/34 AND API 26 11/11 PASSED; PRODUCTION UNCHANGED.** The VPN test setup now uses `Context.stopService()` instead of `GuardrailVpnService.stop()` before a successful start, so it cannot create an `ACTION_STOP` foreground-service start request. The consent assertion, assertions, explicit production stop test, service startup path, foreground promotion, VPN/DNS behavior, permissions, manifest, and Gradle configuration are unchanged. The production APK hash is identical to Phase 2.4 (`fe0a…`); only the test source/APK changed. API 35 passed the complete instrumentation suite **34/34**, including both VPN tests; API 26 passed VPN **2/2** and Keystore/sequence **9/9**. One API 35 cold-boot attempt hit a system-startup ANR before tests and was not counted; the settled retry is the recorded pass. Physical-device, real-backend, full API 26, Doze/handover, reboot, and OEM evidence remain **NOT VERIFIED**; all 19 APVs remain `AWAITING`, Q-6 remains `OPEN`, and M7 authorization remains unestablished. Heartbeat-only M6 is `READY WITH BLOCKERS`; event reporting, policy integration, M7 authorization, and overall Android M6 remain `NOT READY`. See [`M6-phase2.5-harness-correction.md`](M6-phase2.5-harness-correction.md), [`M6-phase2.5-runtime-validation.md`](M6-phase2.5-runtime-validation.md), and [`M6-phase2.5-MILESTONE-REVIEW.md`](M6-phase2.5-MILESTONE-REVIEW.md).

**Phase 2.6 Android-to-backend heartbeat E2E (2026-11-23): COMPLETE — LOCAL E2E VERIFIED ON API 35 AND API 26; PRODUCTION UNCHANGED; FULL M6 NOT READY.** The existing FastAPI app was run against the existing `guardrail_test` PostgreSQL database at Alembic head `c5d8b9e0f1a2`, with Redis DB 15, and reached from the Android emulator at `10.0.2.2:8000`. A test-only instrumentation suite used the production auth/session, device-enrollment, Android Keystore, signing, sequence, and HTTP code. API 35 passed **2/2**, including a real `401` after the 60-second access-token TTL followed by refresh and a successful retry; API 26 passed the focused enrollment/heartbeat/security scenario **1/1**. The device persisted sequence **3**, a 32-byte heartbeat digest, `UNVERIFIED`, and policy 0; identical retry returned `duplicate:true`, same-sequence/different-payload returned `409 sequence_conflict`, and older sequence returned `409 sequence_replayed`. Outage produced `network_error` without a false `PROTECTED`; recovery succeeded; confirmed and local-only sign-out remained distinct. Full logcat scans found no tokens, passwords, signature prefix, or Authorization values. The app APK hash is unchanged (`fe0a…`); only the test source/APK and documentation changed. Physical-device, UI-driven, TLS, Doze/handover/reboot, and policy/event/M7 evidence remain **NOT VERIFIED**; all 19 APVs remain `AWAITING`, Q-6 remains `OPEN`, and M7 authorization remains unestablished. Heartbeat-only M6 is `EMULATOR E2E VERIFIED; READY WITH BLOCKERS`; full M6 remains `NOT READY`. See [`M6-phase2.6-heartbeat-e2e-results.md`](M6-phase2.6-heartbeat-e2e-results.md), [`M6-phase2.6-security-acceptance.md`](M6-phase2.6-security-acceptance.md), and [`M6-phase2.6-MILESTONE-REVIEW.md`](M6-phase2.6-MILESTONE-REVIEW.md).

**Objective:** Report signed state on a supported cadence, handle replay/clock errors, queue events, and display truthful online/offline states.

**Files/modules expected:**

- `service/telemetry/` — `HeartbeatScheduler`, `SequenceStore`, `HeartbeatSigner`, `EventQueue`, `EventSigner`, `SyncCoordinator`.
- `core/network/` — `ProtectionApi`, heartbeat/status/event DTOs.
- `core/database/` — event queue DAO, status cache.
- `feature/home/` — current/last-known state, last check-in.
- `feature/protection/` — recovery and limitations.
- `feature/devices/` — server status freshness.
- Tests: canonical bytes, sequence, duplicate/conflict/replay, offline queue.

**Dependencies/prerequisites:** M3, M4, M5; M0 scheduling validation; backend contract fixtures.

**API contracts:** `POST /protection/heartbeat`, `GET /protection/status`, `POST /protection/events`.

**Tasks:**

1. Persist sequence before send; sign exact canonical bytes.
2. Send every five minutes while service runs; WorkManager fallback; no exact-alarm promise.
3. Evaluate local state from verified health; never send `offline_or_unreachable`.
4. Handle duplicate, conflict, replay, timestamp, 429, 503.
5. Maintain status cache and last successful check-in.
6. Queue signed events with stable client IDs and bounded retry; handle duplicate/conflict.
7. On reconnect, send a fresh heartbeat, not stale queued reports.
8. Display “Last applied policy” / “Current enforcement not verified” offline.

**Acceptance criteria:**

- Signed heartbeat verifies against backend vectors; sequence never decreases.
- A duplicate is treated as success; a conflict triggers recovery, not a loop.
- The app never reports `PROTECTED` from a stale or unverified state.
- Offline Home shows last check-in and does not claim current enforcement.
- Events never change the server state and are not duplicated.
- A 503 preserves session and policy.

**Automated tests:** Signing golden vectors; duplicate/conflict/replay; timestamp; 403/429/503; event queue idempotency; offline display.  
**Manual tests:** Screen-off, Doze, reboot, airplane mode, clock skew, network handoff, backend down, backend recovery.  
**Security/privacy checks:** No token/signature/query logs; no event metadata beyond allowlist; no heartbeat history storage; no tamper claim from silence.  
**Risks/rollback:** Battery/OEM kills; sequence corruption; clock skew. Roll back scheduler to WorkManager-only (with honest degraded status), never fake heartbeat success.  
**Out of scope:** Transition history, push alerts, iOS cadence, audit table.

---

## M7 — Contacts, consent, and accountability preferences

**Objective:** Let the owner invite/revoke/remove contacts and configure per-class owner permissions, while keeping contact consent separate and authoritative.

**Files/modules expected:**

- `feature/accountability/` — list, invite, detail, remove/revoke, preferences.
- `core/network/` — `ContactsApi`, `PreferencesApi`, DTOs.
- `core/database/` — contact cache.
- `core/model/` — contact status, consent/permission classes.
- Tests: contact states, preference conflicts, no-token handling.

**Dependencies/prerequisites:** M2, M3; backend M7 contact endpoints; no push requirement.

**API contracts:** `GET/POST /accountability/contacts`, `DELETE /contacts/{id}`, `POST /contacts/{id}/revoke`, `GET/PUT /notifications/preferences`.

**Tasks:**

1. List contacts with pending/accepted/revoked/expiry/consent timestamp.
2. Invite with neutral “scheduled” copy; handle duplicate and limit.
3. Revoke vs remove with exact consequences.
4. Read-only display of contact consents; owner can edit permissions only.
5. Account-wide pause; explain it suppresses future handoffs but does not recall in-flight email.
6. Class mapping: `filtering_unavailable` ↔ `filtering`; `invitation` has no consent key.
7. Empty/error/offline states.

**Acceptance criteria:**

- Owner cannot change contact consent in UI.
- Effective class needs both sides; disabled defaults off.
- `invitation` is not presented as an alert class.
- Revoke keeps the contact; remove deletes it and queued rows.
- No raw invitation token is expected, displayed, or logged.
- Pause copy does not promise recall.

**Automated tests:** Contact state transitions; preferences PUT; permission/consent separation; 409/429; offline cache.  
**Manual tests:** Invite real/fake address in staging only, revoke, remove, re-invite requirement, pause.  
**Security/privacy checks:** Contact PII access only owner; no token in UI/log; no contact read surface; no email address in analytics/logs.  
**Risks/rollback:** Misleading invite delivery copy; contact deletion is irreversible. Confirm destructive remove.  
**Out of scope:** Contact account, consent editing, resend, push, SMS, event history.

---

## M8 — Alert delivery activity and notification settings

**Objective:** Show honest email delivery status, not delivery/read claims, and finish the settings/privacy surfaces.

**Files/modules expected:**

- `feature/activity/` — activity list, class/status labels, empty/error/offline.
- `feature/settings/` — notification pause, privacy, limitations, about, sign-out.
- `core/network/` — `DeliveryStatusApi`.
- `core/model/` — delivery classes/statuses.
- Tests: class filter, `sent` copy, no invitation row, 100-row cap.

**Dependencies/prerequisites:** M7; M6 for device/status context.

**API contracts:** `GET /notifications/delivery-status`.

**Tasks:**

1. Filter out `invitation` rows from Activity.
2. Map `sent` to “Accepted by email relay.”
3. Map `handed_off` to “In progress,” `dead` to “Could not send,” `retrying` to “Retrying.”
4. Resolve contact names from cache/list; no raw IDs.
5. Do not surface `last_error_code` as user copy.
6. Explain no push/SMS/receipts and the 100-row limit.
7. Add privacy/limitations copy with no invented legal promises.

**Acceptance criteria:**

- Activity contains alert-delivery rows only.
- No status is described as delivered/read.
- Unknown class/status renders a safe “Unknown status,” not a false success.
- Empty state explains that no delivery activity exists yet.
- Privacy page lists exactly what is not collected and acknowledges operator access.

**Automated tests:** All class/status permutations; invitation exclusion; unknown values; empty/error.  
**Manual tests:** Seeded fake statuses; long list; large font; screen reader.  
**Security/privacy checks:** No recipient email in logs; no message body; no provider identifiers; no analytics.  
**Risks/rollback:** Copy overclaim. Roll back activity feature; do not change backend status meaning.  
**Out of scope:** Push settings, delivery receipts, resend, notification history beyond 100 rows.

---

## M9 — Accessibility, reliability, and release hardening

**Objective:** Make the app releasable with evidence, not confidence: accessibility, OEM behavior, battery, security, localization, and store compliance.

**Files/modules expected:**

- Cross-cutting fixes in all modules.
- `android/testing/` — device test scripts, accessibility checklist, release checklist.
- `docs/frontend-implementation/testing-and-release.md` evidence appendix or a linked release report.
- `app/proguard-rules.pro`, signing config placeholders (no secrets committed).
- `app/src/main/res/xml/` backup/data-extraction/locale config.

**Dependencies/prerequisites:** M1–M8; restored design package for visual acceptance; legal/privacy review; release signing ownership.

**API contracts:** All implemented endpoints, exercised against staging with test data only.

**Tasks:**

1. TalkBack/Switch Access pass on every primary flow; fix labels, focus, and announcements.
2. 320 dp, 200% font, landscape/scroll, RTL/pseudo-locale, dark theme.
3. Contrast validation for all five states and semantic text.
4. Device matrix across API levels/OEMs; battery/Doze; VPN revocation; reboot.
5. Security review: storage, logs, manifest, exported components, network config, dependency scan.
6. Remove debug logging/interceptors from release; verify no analytics/third-party trackers.
7. Store listing/data-safety/privacy disclosures; no unsupported filtering claims.
8. Staged rollout and rollback plan; crash/kill monitoring absent or privacy-approved.

**Acceptance criteria:**

- All release gates in `testing-and-release.md` pass with recorded evidence.
- No accessibility blocker remains in primary flows; limitations are documented.
- No secret, token, domain, or contact email appears in release logs.
- VPN behavior is reported honestly on every tested OEM.
- The app does not claim universal image/video filtering, hardware-backed keys, or uninterrupted background enforcement.
- A rollback build can be shipped without changing backend contracts.

**Automated tests:** Full unit/contract/instrumentation suite; lint/detekt; dependency/security scan; release build.  
**Manual tests:** Device matrix, accessibility, battery, network, VPN, upgrade.  
**Security/privacy checks:** Final manifest/permission review, log capture, proxy inspection, backup extraction, dependency review.  
**Risks/rollback:** OEM/FGS regressions, Play rejection, inaccessible UI. Roll back the release; keep server contracts unchanged; preserve local policy so filtering is not silently disabled.  
**Out of scope:** iOS, push, managed mode, new product features, legal advice.

---

## Milestone completion rule

A milestone is not complete because code compiles. It is complete when:

- Acceptance criteria are demonstrated against the final code.
- Automated tests pass and manual tests are recorded separately.
- Security/privacy checks are evidenced.
- No unsupported claim appears in UI or logs.
- Out-of-scope work was not silently added.
- Any FAILED/BLOCKED/NOT VERIFIED check is reported rather than hidden.
