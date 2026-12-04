# Guardrail — Frontend Open Questions

**Status:** Planning register. Items marked BLOCKER prevent implementation or release of the affected area. Closing a question requires a recorded decision; a client must not invent backend behavior.

## M0/M0.1/M0.2 result — 2026-11-15

**M0 exit: PASS WITH BLOCKERS.** Backend contract verification and the disposable APK build passed; Android runtime, physical-device, design, blocklist, safe-search, hosting, iOS, and push items remain blocked or unverified. See `M0-validation-results.md`, `M0-platform-spike.md`, `M0-backend-contract-verification.md`, and `M0-architecture-decisions.md`.

**M0.1 exit: PASS WITH BLOCKERS.** API 35 runtime validates install/launch, Keystore P-256/SPKI/DER signing, persistence, enrollment, signed heartbeats, process-death heartbeat recovery, VPN establishment, and `protect()`. DNS routing, FGS startup, reboot, battery/Doze, WorkManager, accessibility, physical hardware, API 26, and OS key invalidation remain unverified. See `M0.1-runtime-validation.md`, `M0.1-device-test-matrix.md`, and `M0.1-architecture-decision-updates.md`.

**M0.2 exit: PASS WITH BLOCKERS.** API 35 now validates process-start state reset, persisted-state rejection, fresh-TUN/policy/resolver/DNS gates, fail-closed upstream failure, FGS promotion and notification, IPv4/IPv6 client DNS over UDP/TCP, system-resolver use, no default route, TUN closure, process-kill recovery, and Doze survival. Revocation is partial; reboot, API 26, physical hardware, WorkManager, live degraded-state heartbeat, and real policy/blocklist remain unverified. See `M0.2-state-integrity.md`, `M0.2-foreground-service.md`, `M0.2-dns-validation.md`, `M0.2-lifecycle-results.md`, and `M0.2-decision-review.md`.

**M0.3 exit: PASS WITH BLOCKERS.** Exact-v5 APK validates 10/10 state tests, FGS, IPv4/IPv6 UDP/TCP DNS, routes, degradation, captured `onRevoke()`, TUN/service closure, and `UNVERIFIED / vpn_revoked` on API 35; API 26 core install/state/FGS/DNS/resolver/degraded paths pass. Controlled reboot, re-consent, and live degraded heartbeat pass on evidence builds. A no-callback revocation initially left a false `PROTECTED` claim; a TUN/VPN-transport watchdog now fails closed. Physical/OEM, API 26 revocation/reboot, API 29–34, WorkManager cadence, exact-v5 heartbeat/reboot reruns, and real policy/blocklist remain blocked or unverified. See `M0.3-final-apk-validation.md`, `M0.3-revocation-and-recovery.md`, `M0.3-heartbeat-consistency.md`, `M0.3-platform-coverage.md`, and `M0.3-final-review.md`.

**M1.1 exit: PASS WITH BLOCKERS.** The restored design package was read and a preview Android foundation was implemented under `android/`. 17 unit tests pass (fail-closed state resolver and repository fixtures); the expanded 9-test Compose suite passes on API 26 (105.08 s) and API 35 (206.73 s); lint reports 0 errors / 33 pinned-version warnings; all 26 native screens were audited; and both flavors build. Manual TalkBack announcement/traversal, physical-device/OEM testing, and API 29–34 remain unverified. No production filtering, VPN, API transport, tokens, secure token storage, persistence, or release claim exists. See `M1.1-quality-report.md`, `M1.1-design-inventory-audit.md`, `M1.1-accessibility-report.md`, and `M1-implementation-report.md`.

**M2 exit: PASS WITH BLOCKERS.** Android authentication now implements the backend's register/login/refresh/logout contract, stores only the refresh token encrypted with Android Keystore AES-256-GCM, keeps access tokens in memory, serializes refresh with single-flight and credential epochs, handles reuse/family revocation/disabled accounts/storage invalidation fail-closed, and clears local credentials before an offline-aware logout. Backend auth/security suites pass 31/31; Android JVM tests pass 50/50 (3 opt-in integration tests skipped); 3 local-backend integration tests pass when enabled; instrumentation passes 14/14 on API 26 and 14/14 on API 35; lint reports 0 errors / 33 warnings; the production debug APK builds. Physical-device/OEM Keystore behavior, real OS key invalidation, production backend configuration, full live UI E2E, release signing, and manual accessibility remain unverified. See `M2-authentication-implementation.md`, `M2-session-security-review.md`, `M2-backend-integration-results.md`, and `M2-test-report.md`.

**M3 exit: PASS WITH BLOCKERS.** Android now has a non-exportable P-256 Keystore identity, idempotent registration with same-key reconciliation, local metadata separated from account identity, device list/detail/soft revocation, explicit re-enrollment, and real onboarding/Settings wiring. Backend device suites pass 46/46; core-data JVM tests pass 72/72 with the local backend enabled; instrumentation passes 23/23 on API 26 and 23/23 on API 35; lint reports 0 errors / 33 warnings. Registration, list, detail, and revocation are bearer-authenticated; the backend does **not** verify a device signature on those routes, so server-side possession proof remains M6. Physical-device/OEM Keystore behavior, real OS-triggered key invalidation, the 10-device cap through the UI, production configuration, and full live UI E2E remain unverified. See `M3-device-identity-implementation.md`, `M3-enrollment-security-review.md`, `M3-backend-integration-results.md`, and `M3-test-report.md`.

**M4 exit: PASS WITH BLOCKERS.** A real DNS-only `VpnService` now owns a TUN with no default route, forwards IPv4/IPv6 A/AAAA over protected UDP/TCP sockets, handles TCP length framing and bounded reassembly, resets local state on process start, and reports a healthy no-policy tunnel as `DEGRADED / PASS_THROUGH_NO_POLICY`. `service:vpn` passes 28/28 JVM tests; the full suite passes 163 tests with 5 opt-in skips; instrumentation passes 28/28 on API 26 and 28/28 on API 35, including real-TUN IPv4 UDP, IPv6 UDP, and TCP. Lint reports 0 errors / 33 warnings. Exact APK SHA-256: `785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc`. No approved blocklist exists, so no filtering or `PROTECTED` claim is possible. Platform revocation, live force-stop/process death, reboot, permission withdrawal, Wi-Fi/mobile handover, FGS interruption/Doze, API 27–34, physical/OEM DNS behavior, and DoH/DoT bypass remain unverified. See `M4-vpn-dns-implementation.md`, `M4-dns-security-review.md`, `M4-platform-integration-results.md`, and `M4-test-report.md`.

**M5.1 policy-architecture hardening: design complete; implementation blocked.** M5.1 resolves the M5 gaps for per-category precedence, normalization, untrusted artifact parsing, atomic installation, expiry/clock trust, key lifecycle, backend distribution, source provenance, DNS boundaries, and protection-state claims. It records 188 proposed runtime test cases but adds **no runtime code and no tests**. No source is approved, no key exists, and the current backend still has no signed artifact descriptor. M4 remains pass-through and `DEGRADED / PASS_THROUGH_NO_POLICY`. See `M5.1-DECISION-REVIEW.md` and the eight linked M5.1 specifications. The prior M5 statements identified as superseded in M5.1 §4 must not be implemented unchanged.

**M5 assessment: PASS WITH BLOCKERS — design only, no filtering implemented.** The assessment defines a versioned, category-separated `.grdpol` artifact, ECDSA P-256 signing, an embedded public-key keyring, monotonic version/rollback protection, atomic staging, expiry with last-known-good degradation, a bounded suffix/exact matcher, and NXDOMAIN behavior. It also establishes that the current `GET /protection/policy` response cannot carry a domain artifact and that **no blocklist source is approved**: 1Hosts (MPL-2.0) and Bon-Appetit (CC BY-SA 4.0) aggregate upstream lists with different terms; OISD/Hagezi are GPL-3.0; StevenBlack's MIT repository includes CC BY-NC-SA/non-commercial sources; URLhaus terms are restrictive; Block List Project is archived. M4 behavior remains unchanged and still reports `DEGRADED / PASS_THROUGH_NO_POLICY`. Required closures: source/provenance legal review, adult-category product decision, backend artifact descriptor approval, signing-key ceremony, freshness/offline policy, and API 26/35 implementation tests. See `M5-source-assessment.md`, `M5-policy-architecture.md`, `M5-signature-and-distribution-design.md`, `M5-filtering-capability-review.md`, and `M5-implementation-plan.md`.

| ID | Question | Why it matters | Blocking | Proposed default | Owner |
|---|---|---|---|---|---|
| **PLAN-01** | Where is the approved `docs/frontend-design/` package? It was restored before M1, but formal product/design sign-off is not recorded. | No screen-ID, copy, or frame-level traceability without a stable source. | Android UI beyond M1; visual QA | Treat the restored package as approved per the M1 task brief; record formal sign-off and resolve PLAN-15 fonts before visual QA. | Product/design |
| **PLAN-02** | What blocklist artifact does the client consume, from where, under what license, signature, and update/rollback scheme? | Policy has flags but no domains; a DNS filter cannot block anything real. | M5 implementation and release | **M5 assessment found no approved source.** Proposed conditional composition: Bon-Appetit (adult, CC BY-SA 4.0) + 1Hosts Lite (ads/malware, MPL-2.0), with OISD/Hagezi GPL-3.0 only after legal review. Requires a signed, versioned artifact and provenance record. | Product/legal/backend/security |
| **PLAN-03** | How are `safe_search` and `youtube_restricted_mode` enforced or reported unsupported? | DNS cannot enforce them; acknowledging them would be false. | M5 and all “Protected” claims | **M5 design keeps these outside DNS artifact enforcement.** Add a capability contract or explicitly exclude them from MVP enforcement and copy. | Product/backend |
| **PLAN-04** | What minimum Android API and background-execution policy are approved? | Determines Keystore, VpnService, FGS, WorkManager, and test matrix. | M5 implementation/M6/release | API 26 is implemented/proposed. M4 passes 28/28 instrumentation on API 26 and API 35, including real-TUN IPv4/IPv6 UDP and TCP, but platform revocation/force-stop/reboot, API 27–34, physical/OEM behavior, and production VPN configuration remain unvalidated. M5 policy loading/atomic activation on API 26 is still only designed, not implemented. Do not treat M4 or M5 as approval. | Engineering/product |
| **PLAN-05 / Q-02** | Who owns same-origin token-page hosting, hostname, TLS, proxy config, and log redaction? | Email links point at `API_BASE_URL`, but no GET pages or proxy exist. | Web workstream and invitation flow | Static pages behind the existing reverse proxy; assign infra owner and security review. | Infra/security |
| **PLAN-06 / Q-01** | Can the accept page show who invited the contact? | The link does not carry inviter identity; the page has no authenticated read. | Copy only | Do not show an inviter name on the page; the email may name the inviter. | Product |
| **PLAN-07 / Q-03** | Is one-click unsubscribe required? | Backend only supports POST JSON; adapter emits `List-Unsubscribe` URL, not `List-Unsubscribe-Post`. | Email compliance/product | Keep confirmation-first POST; do not fake one-click. | Product/backend |
| **PLAN-08** | Does iOS need platform-specific heartbeat warn/alert thresholds? | Global 600/900 s will mark opportunistic iOS devices offline frequently. | iOS-4 | Decide per-platform thresholds or explicitly display the limitation. | Product/backend |
| **PLAN-09** | Is push (FCM/APNs) in the backend roadmap? | No token registration or push transport exists; app must not plan push settings. | Activity/settings | Email-only for this phase; defer push to a backend milestone. | Product/backend |
| **PLAN-10** | What happens to password reset, account deletion, and profile editing? | No endpoints exist; UI cannot offer them. | Settings/auth | Omit; add only after backend contracts exist. | Product/backend |
| **PLAN-11** | What are retention windows for events, contacts, delivery rows, and logs? | Legal/privacy copy and data lifecycle depend on them. | Privacy/release | No client-side retention invention; use backend policy. | Legal/product |
| **PLAN-12** | Is certificate pinning required? | Pinning without rotation ownership creates outages. | Network/release | System trust for MVP; add pinning only with backup-pin operations. | Security/infra |
| **PLAN-13** | Are hardware attestation or Play Integrity claims required? | No attestation is implemented; hardware-backed storage is unverified. | Enrollment/release copy | Make no hardware-backed/attestation claim. | Security/product |
| **PLAN-14** | How should lists behave without pagination? | Device/contact lists are unbounded; delivery status is capped at 100. | UI scale | Render all returned rows; add backend pagination before large accounts. | Backend/product |
| **PLAN-15** | Which font files may ship? | Brand kit references Poppins/Inter but contains no font binaries. | Design system/visual QA | Use platform fallback until licensed, self-hosted fonts are approved. | Design/legal |
| **PLAN-16** | What is the Android distribution/signing owner and staged rollout plan? | Release cannot be verified or rolled back without ownership. | M9/release | Assign Play/signing owner; stage rollout with rollback build. | Product/engineering |
| **PLAN-17** | Should the app show local notifications for protection state? | Backend email is for contacts; no push exists. Local notifications are a separate design decision. | Settings/notification UX | Only the mandatory VPN foreground notification; no invented alert channel. | Product/design |
| **PLAN-18** | How are inherited brand/design tokens reconciled if the design package differs from the brand kit? | Missing design package and absent fonts create visual drift. | UI/visual QA | Treat brand kit as palette source, design package as layout source; reconcile after restore. | Design |

### M5.1 open questions

| ID | Question | Why it matters | Blocking | Proposed default | Owner |
|---|---|---|---|---|---|
| **M5.1-Q1** | Is any source category legally cleared with a complete upstream bill of materials, exact generated-file digests, and attribution? | Repository-level licences do not clear compiled upstream entries; no source is approved. | All filtering and artifact signing | Keep pass-through; approve only after the §6 legal gates in `M5.1-source-provenance-and-legal-gates.md` close. | Legal/product |
| **M5.1-Q2** | Is adult filtering opt-in, on by default, or gated by store/age requirements? | Changes consent, UI, store compliance, and category claims. | Adult category and `PROTECTED` scope | No default until product/legal approval; never claim universal adult-content blocking. | Product/legal |
| **M5.1-Q3** | Does the backend descriptor belong to a device policy version or a shared artifact version, and how are identical-content re-signings handled? | Per-device `policy_version` must align with the signed manifest; current backend has no descriptor or expiry. | Backend contract, distribution, `PROTECTED` | Additive optional descriptor only after backend approval; three-way version equality; no client-invented URL. | Backend architecture |
| **M5.1-Q4** | Which categories satisfy `adult_ads` and `known_proxies`? | The backend flags exist, but no approved source/category mapping exists. | Required-flag coverage and UI claims | Keep unsupported until separately sourced and cleared; never invent a shard. | Product/backend/legal |
| **M5.1-Q5** | Is 7-day freshness / 14-day maximum artifact lifetime compatible with backend publication cadence? | Expiry controls stale-policy risk but conflicts with the current no-expiry policy. | Expiry, LKG, protection state | 7-day recommendation, 14-day hard maximum; no grace extension. | Product/backend |
| **M5.1-Q6** | Is bounded first-install TOFU acceptable, and how is it disclosed? | First install has no prior clock floor; trust-on-first-use is a real limitation. | Clock model, first-install `PROTECTED` | Accept only inside `[created_at - 24h, created_at + 24h]`; otherwise degraded. | Security/product |
| **M5.1-Q7** | Who owns HSM custody, two-person signing, key rotation, and emergency app-release authority? | Key compromise cannot be remotely revoked; recovery depends on an app update. | Key lifecycle and production signing | No key creation until custody/ceremony/incident ownership is approved. | Security/operations |
| **M5.1-Q8** | Are the NXDOMAIN-without-SOA, A/AAAA-only, EDNS, and CNAME limitations acceptable? | These are protocol/coverage limits that affect compatibility and bypass claims. | Filtering implementation and product copy | Preserve honest limits; no SOA/DNSSEC/universal claim; defer CNAME and QTYPE expansion. | Product/security |
| **M5.1-Q9** | How should `safe_search` and `youtube_restricted_mode` appear when DNS cannot enforce them? | A `PROTECTED` DNS state must not imply these flags are enforced. | UI claims and backend capability contract | Show “not enforced by DNS policy” or add a capability field; never count toward `PROTECTED`. | Product/backend/design |
| **M5.1-Q10** | May the conflicting M5 statements be edited or archived? | Prior M5 text contains superseded allowlist, skew, version, install, TTL, and first-install assumptions. | Implementation clarity | Treat M5.1 as authoritative; reconcile/archive M5 only with engineering-owner approval. | Engineering owner |

### M5.2 approval status and question mapping

M5.2 is approval readiness only. It creates no new technical questions and grants no approval. All **19** items `M5.2-APR-01..19` are **AWAITING — NOT APPROVED**; the exact questions, evidence, approver roles, consequences, and blocked milestones are in [`M5.2-approval-register.md`](M5.2-approval-register.md). The M5.1 questions above remain open and map as follows:

| M5.1 question | M5.2 approval item(s) | Current status |
|---|---|---|
| M5.1-Q1 | APR-01, APR-17, APR-19 | Awaiting legal/product/security |
| M5.1-Q2 | APR-02 | Awaiting product/legal/store |
| M5.1-Q3 | APR-03 | Awaiting backend/product/security |
| M5.1-Q4 | APR-04 | Awaiting product/backend/security |
| M5.1-Q5 | APR-05 | Awaiting product/backend/security |
| M5.1-Q6 | APR-06 | Awaiting security/product |
| M5.1-Q7 | APR-08, APR-09, APR-10, APR-11 | Awaiting security/operations/release/CTO |
| M5.1-Q8 | APR-14, APR-15 | Awaiting product/security/android |
| M5.1-Q9 | APR-04, APR-16 | Awaiting product/design/backend/security |
| M5.1-Q10 | APR-18 | Awaiting engineering owner |

The backend descriptor is **AWAITING BACKEND APPROVAL**, not deferred; implementation is blocked. No source is approved. The backend version model remains a choice among per-device artifacts, shared artifacts with a separate `artifact_version`, or globally aligned policy versions; none is approved.

### M5.3 approval coordination and evidence status

M5.3 prepares the external review package and evidence protocol. It creates no new technical decision IDs and grants no approval. `M5.3-APV-01..19` are tracking aliases for `M5.2-APR-01..19`; all **19** remain `AWAITING`. No source, category, model, key, host, or claim is approved.

| Workstream | M5.3 document | Approval records covered | Current status |
|---|---|---|---|
| Legal | [`M5.3-legal-review-request.md`](M5.3-legal-review-request.md) | APV-01, APV-17, APV-19; eight `M5.3-LEG-01..08` source subrequests | AWAITING |
| Backend | [`M5.3-backend-decision-brief.md`](M5.3-backend-decision-brief.md) | APV-03 | AWAITING |
| Security and operations | [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) | APV-05 through APV-15 | AWAITING |
| Product and design | [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) | APV-02, APV-04, APV-05, APV-16, APV-17 | AWAITING |
| Evidence register | [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md) | APV-01..19 | 0 approved, 0 conditional, 0 rejected, 0 deferred, 19 awaiting |
| Readiness | [`M5.3-implementation-readiness.md`](M5.3-implementation-readiness.md) | All implementation dependencies | 0 ready, 20 blocked; 3 paper-only tasks ready with conditions |

**M5.3 observations:**

1. The requests were prepared on 2026-11-18, but no authorized delivery receipt or written external response exists in the project. Prepared is not delivered, and delivered is not approved.
2. APV-18 is a documentation-governance request, not an external source/security approval. APV-19 cannot be requested until APV-01, APV-03, APV-04, and APV-17 have exact approved scopes.
3. The backend brief recommends Model A for a first correctness review because it preserves per-device version equality; the recommendation is not a backend decision. Models B and C remain unapproved alternatives.
4. No source has a complete BOM, exact generated digest, attribution decision, or per-category approval. The legal request lists all eight candidates but clears none. URLhaus remains rejected for this distribution model; StevenBlack remains rejected unless rebuilt from cleared inputs.
5. The 7/14-day freshness values, TOFU bounds, trusted-time behavior, HSM/custody model, rotation overlap, compromise response, emergency SLA, parser limits, and hosting/logging design remain proposals requiring the exact owner roles in the M5.2 register.
6. Adult filtering remains off by default in the product proposal, but the default, consent, age/store review, `adult_ads`, `known_proxies`, Safe Search, and YouTube limits are all unapproved.
7. No artifact-backed filtering claim is possible. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; the current flags-only API has no descriptor, digest, expiry, URL, or category coverage.
8. No implementation dependency can be classified `READY` or `READY WITH CONDITIONS`. Only evidence administration, paper decision reviews/tabletops, and documentation hygiene are conditionally safe; they do not change runtime behavior.

**Current conclusion:** 19 approvals awaiting, 0 approvals received, 20 implementation dependencies blocked. M5.3 is coordination complete, not approval complete. See [`M5.3-MILESTONE-REVIEW.md`](M5.3-MILESTONE-REVIEW.md) for the closure record and exact limits.

---

## 1. M0 status by canonical blocker

This table is the historical M0 snapshot. The M1 status table after it records the restored design package and the M1 implementation; neither table closes a release gate by itself.

| Blocker | M0 evidence | Status |
|---|---|---|
| PLAN-01 | `docs/frontend-design/` still contains only `.DS_Store`; all eight deliverables absent. | **OPEN / BLOCKING** |
| PLAN-02 | Policy response contains flags (`adult_content`, `adult_ads`, `known_proxies`) but no domain artifact, signature, license, or URL. | **OPEN / BLOCKING M5** |
| PLAN-03 | `safe_search` and `youtube_restricted_mode` exist as flags; no enforceable DNS mechanism or capability field. | **OPEN / BLOCKING M5** |
| PLAN-04 | M0.3 API 35 exact-v5 runtime passed state integrity, FGS, DNS, routes, degradation, revocation callback, TUN/service closure, and reboot (evidence build). API 26 passed core state/FGS/DNS/resolver/degraded paths. API 26 revocation/reboot, API 29–34, WorkManager, and physical/OEM behavior remain unverified. | **OPEN / PARTIAL RUNTIME** |
| PLAN-05 / Q-02 | No GET token routes, hostname, TLS/proxy config, or log-redaction owner. | **OPEN / BLOCKING WEB** |
| PLAN-06 / Q-01 | Invitation link carries no inviter identity or authenticated read. | **OPEN / COPY ONLY** |
| PLAN-07 / Q-03 | Backend is POST JSON only; no `List-Unsubscribe-Post`. | **OPEN / EMAIL POLICY** |
| PLAN-08 | iOS `BGTaskScheduler` cannot guarantee five-minute cadence; global thresholds remain. | **OPEN / iOS ONLY** |
| PLAN-09 | No FCM/APNs registration or transport route. | **OPEN / NO PUSH UI** |

### M1 status by canonical blocker

| Blocker | M1 evidence | Status |
|---|---|---|
| PLAN-01 | Restored eight-file design package read before implementation; M1 screen set and state copy follow it. Formal approval and licensed fonts are not recorded. | **RESTORED / READ; FORMAL SIGN-OFF OPEN** |
| PLAN-02 | No blocklist artifact; M1 policy rows say “Configured” and explicitly disclaim current enforcement. | **OPEN / BLOCKING M5** |
| PLAN-03 | No enforcement path for Safe Search or restricted YouTube; copy does not claim universal filtering. | **OPEN / BLOCKING M5** |
| PLAN-04 | M1.1 compiles with min 26; 9/9 Compose tests pass on API 26 and API 35; no production VPN. API 29–34 and physical/OEM remain unvalidated. | **OPEN / PARTIAL M1.1** |
| PLAN-05 / Q-02 | No web token pages or hosting. | **OPEN / BLOCKING WEB** |
| PLAN-06 / Q-01 | No inviter identity on links; M1 does not show one. | **OPEN / COPY ONLY** |
| PLAN-07 / Q-03 | No one-click unsubscribe; M1 email copy makes no such claim. | **OPEN / EMAIL POLICY** |
| PLAN-08 | Not addressed by M1. | **OPEN / iOS ONLY** |
| PLAN-09 | No push UI or token registration; M1 is email-only in copy and does not imply push. | **OPEN / NO PUSH UI** |
| PLAN-10 | Password reset, profile editing, and account deletion are absent; M1 explicitly states no contract. | **OPEN / OMITTED** |
| PLAN-11 | Privacy screen states legal/retention copy is not final. | **OPEN / LEGAL** |
| PLAN-12 | No certificate pinning or transport exists. | **OPEN / M2+** |
| PLAN-13 | No attestation/hardware-backed claim. | **OPEN / RELEASE** |
| PLAN-14 | M1 renders all demo rows and documents the 100-row delivery cap; no backend pagination. | **OPEN / SCALE** |
| PLAN-15 | No Poppins/Inter binaries; platform sans-serif fallback used and documented. | **OPEN / VISUAL QA** |
| PLAN-16 | No release signing, distribution, or rollout. | **OPEN / RELEASE** |
| PLAN-17 | No local alert notifications; only copy and architecture boundaries. | **OPEN / UX** |
| PLAN-18 | Palette/design intent reconciled; no formal visual diff. | **PARTIAL** |

### M2 status by affected blocker

| Blocker | M2 evidence | Status |
|---|---|---|
| PLAN-04 | Auth is implemented with min 26 and passes JVM/UI instrumentation on API 26 and API 35. Production auth configuration, physical/OEM behavior, API 29–34, real OS key invalidation, and release VPN behavior remain unvalidated. | **OPEN / PARTIAL M2** |
| PLAN-10 | Password reset/account deletion/profile editing remain absent; the auth UI explicitly has no recovery flow. | **OPEN / OMITTED** |
| PLAN-12 | No certificate pinning; HTTPS/system trust only. Redirects are refused and release cleartext is disabled. | **OPEN / PINNING NOT IMPLEMENTED** |
| PLAN-13 | Keystore storage is implemented, but no hardware-backed or attestation claim is made or verified. | **OPEN / RELEASE** |
| PLAN-15 | Visual QA still depends on absent Poppins/Inter binaries; M2 adds auth screens using the existing fallback. | **OPEN / VISUAL QA** |
| PLAN-16 | No release signing, distribution, or staged rollout; production auth is not configured. | **OPEN / RELEASE** |

### M3 status by affected blocker

| Blocker | M3 evidence | Status |
|---|---|---|
| PLAN-04 | Device identity and enrollment pass 23/23 instrumentation on API 26 and API 35. Physical/OEM Keystore, real OS invalidation, and API 29–34 remain unvalidated. | **OPEN / PARTIAL M3** |
| PLAN-13 | No attestation, Play Integrity, StrongBox, or hardware-backed claim. The app verifies the key is non-exportable and P-256 but does not prove hardware backing. | **OPEN / RELEASE** |
| PLAN-14 | Device list renders all returned rows; backend returns at most the configured device cap (default 10). No pagination added. | **OPEN / SCALE** |
| PLAN-16 | No release signing/distribution; production device backend is not configured. | **OPEN / RELEASE** |

### M4 status by affected blocker

| Blocker | M4 evidence | Status |
|---|---|---|
| PLAN-02 | The DNS engine is pass-through; no blocklist artifact, license, signature, or update path exists. A healthy tunnel is `DEGRADED`. | **OPEN / BLOCKING M5** |
| PLAN-03 | No Safe Search or YouTube enforcement; M4 makes no filtering claim. | **OPEN / BLOCKING M5** |
| PLAN-04 | Real-TUN IPv4/IPv6 UDP and TCP pass on API 26/35; platform revocation/force-stop/reboot, API 27–34, and physical/OEM behavior remain unverified. | **OPEN / PARTIAL M4** |
| PLAN-12 | DNS upstream is plaintext; no pinning/DNSSEC/DoH. | **OPEN / DESIGN DECISION** |
| PLAN-16 | No release signing or distribution; production VPN configuration absent. | **OPEN / RELEASE** |
| PLAN-17 | Mandatory VPN foreground notification exists; no separate protection-alert channel. | **PARTIAL** |

---

## 2. Recorded observations

1. **Android runtime is partially validated on API 35.** M0.1 installed/launched the harness; Keystore generated a non-exportable P-256 key and valid DER signatures; enrollment returned 201; heartbeats returned 200; VPN `establish()` and `protect()` succeeded. DNS routing, FGS startup, WorkManager, reboot, battery/Doze, accessibility, physical-device, and API 26 behavior remain unverified. Emulator results do not satisfy physical-device validation.
2. **API 26 is a build target, not a proven minimum.** The APK manifest has `minSdkVersion=26`; no API 26 runtime was available. API 37 is not a substitute.
3. **Offline events cannot be queued indefinitely.** Event timestamps must be within ±120 seconds of server time. The client may keep a bounded local diagnostic queue, but it must not promise that an old offline event becomes server history.
4. **Local sign-out is not server-side revocation.** A successful `POST /auth/logout` (`204`) confirms family revocation. If the network fails, the app can complete local sign-out but must say the server session may remain valid until expiry; it must not claim “signed out everywhere.”
5. **The backend has no push transport and no blocklist delivery.** Documentation that says otherwise is stale; the implementation and tests are authoritative.
6. **FGS startup is not validated.** The M0.1 `startForegroundService()` attempt timed out after 21.5 s (`startForegroundCount=0`) on a contended emulator. The core VPN test used `startService`; do not claim foreground-service reliability.
7. **Persisted VPN state can go stale.** After force-stop, the harness state file still said `ESTABLISHED`. A new process must start `UNVERIFIED` and re-verify the TUN/resolver/policy before any protected claim.
8. **DNS routing is not proven.** `establish()` and `protect()` passed, but the resolver emitted IPv6 DNS packets and the IPv4-only probe did not complete. IPv4/IPv6 UDP/TCP DNS remain unverified (PLAN-03/PLAN-04).
9. **WorkManager is not tested.** The harness has no AndroidX/WorkManager; no cadence, constraint, backoff, reboot, or Doze behavior was measured. Manual heartbeat recovery after process death is not a WorkManager result.
10. **The DNS server address must be routed but not assigned to the TUN.** M0.2 initially assigned both the interface and DNS server to `10.111.222.1`; Linux treated the DNS address as local and the TUN reader saw no query. Using interface `.1` and routed DNS `.2` made IPv4/IPv6 UDP, TCP, and system-resolver tests pass.
11. **TCP DNS needs stream reassembly.** Android split the length-prefixed DNS frame into a 1-byte segment plus the remainder. The disposable proxy had to buffer the per-flow stream and preserve the two-byte response prefix; forwarding segments independently failed.
12. **The M0.1 FGS timeout did not reproduce on the stable API 35 run.** `startForeground()` before `establish()` produced `startForegroundCount=1` and an ongoing notification. This is one emulator result, not a cross-OEM guarantee.
13. **Revocation and reboot remain blockers.** A second VPN removed the original VPN and reset state to `UNVERIFIED`, but no explicit `onRevoke()` callback was captured. The emulator process exited during `adb reboot`; reboot recovery is not validated.
14. **A false protection claim was found and fixed in the harness.** After a Settings “Forget VPN”, `tun0` was down and `ACTIVATE_VPN` was `ignore`, but no `onRevoke()` arrived and the harness still stored `PROTECTED`. A watchdog now requires positive tunnel/VPN-transport evidence and fails closed after two failed checks. Production must not rely on `onRevoke()` alone.
15. **Interface-only liveness is not portable.** A healthy API 26 tunnel was falsely stopped because `NetworkInterface.getByName("tun0")` was unusable. The watchdog now also accepts a VPN-transport network, but that fallback does not prove tunnel ownership; production needs a session-bound check.
16. **API 26 FGS had a non-root-caused crash.** The first run threw `Context.startForegroundService() did not then call Service.startForeground()` after logging `FGS_STARTED`. Moving post-consent work off the UI thread removed it in the tested run; the platform-versus-harness cause was not isolated.
17. **The controlled reboot passed on the evidence build.** The persisted file still said `PROTECTED`, but no service/VPN/TUN existed after boot; the next process started `UNVERIFIED / process_start`. Stale files must remain advisory only. Post-reboot network was down, so post-boot DNS/heartbeat is unverified.
18. **The live local backend heartbeat respected local state.** Sequence 1/2/3 returned `UNVERIFIED`, `DEGRADED`, and `PROTECTED`; the degraded 200 did not upgrade local or server state. The server trusts the signed device claim and does not independently verify DNS.
19. **WorkManager cannot promise the cadence.** The platform minimum periodic interval is 15 minutes, scheduling is inexact, and Doze/app-standby/constraints can delay or skip work. No WorkManager component exists in the harness; no cadence was measured.
20. **Exact-final evidence is narrower than aggregate evidence.** v5 covered state, DNS, routes, FGS, degradation, revocation, and API 26 DNS/degraded. Heartbeat, reboot, and re-consent were captured on v2/v4. Do not relabel those as exact-v5 results.
21. **M1 `PROTECTED` is sample data, not a runtime filtering result.** The demo repository returns all four evidence flags and a live snapshot only after the preview setup flow, and the persistent banner says filtering is inactive. The resolver still downgrades any cached/server-only Protected value to Unverified.
22. **M1 has typed contracts but no transport.** `GuardrailApi`, auth/status/policy/device DTOs, and `ApiResult` describe verified backend shapes; there is no HTTP client, token, retry, or live call. Do not describe these declarations as integration.
23. **M1 has no secure session storage.** `InMemorySessionStore` stores only a remembered email and explicitly excludes tokens. No refresh token is persisted, so session restoration and rotation remain M2 work.
24. **API 35 needed a host-GPU AVD and ART precompilation.** Under headless software rendering, System UI repeatedly ANRed and instrumentation failed to start. With `-gpu host` plus `cmd package compile -m speed`, the final suite passes 9/9 on API 35. No app `FATAL EXCEPTION` or app ANR appeared. Low-end cold-start behavior is still unmeasured.
25. **M1 added redacted logging, not logging coverage.** The allowlist logger drops tokens, emails, URLs, raw bodies, and names, but M1 emits no production telemetry. Adding event calls must not expand the allowlist without privacy review.
26. **The design package is restored, not formally re-approved.** The task brief directed implementation against it, but no separate product/design sign-off record exists. Fonts remain absent, so visual QA is not closed.
27. **M1 did not add local alert notifications or push.** The app has no notification permission or alert channel; only future VPN foreground-notification work is referenced. Email remains the backend transport.
28. **M1 account screens deliberately omit unavailable actions.** Password reset, profile editing, account deletion, and session listing have no backend contract and are shown as unavailable, not faked.
29. **M1.1 production builds do not expose demo fixtures.** Development keeps `DEMO_MODE=true`; production sets `DEMO_MODE=false` and `ProductionBuildGate()` renders “Production build · backend not configured.” A regression test covers this. Production is still not a usable app.
30. **The declined setup path is now honest.** ONB-03 “Not now” routes to Protection off, not a synthetic Protected state. The demo Protected result is reachable only through the explicit preview setup path and is labelled Sample.
31. **Two 320 dp defects were found visually, not by tests.** Activity titles were truncated by status chips and Contacts filter chips broke mid-word. Both were fixed and re-checked. No automated test asserts text non-truncation, so this remains a visual-verification dependency.
32. **Manual TalkBack and physical-device accessibility remain blockers.** Semantics dumps, keyboard heading focus, and measured contrast are automated evidence; they do not prove spoken announcements, traversal order, gestures, OEM behavior, or certification. Do not claim full accessibility sign-off.
33. **M1.1 did not add web screens or backend behavior.** The six invitation/unsubscribe pages, real auth/API, secure tokens, VPN/filtering, push, and release signing remain out of scope.
34. **M2 reconciles to `authentication_failed`, not `invalid_credentials`.** The implemented backend returns the generic `401 authentication_failed`; the Android integration test was corrected rather than the backend.
35. **M2 found a transport bug that would have hidden token reuse.** `setFixedLengthStreamingMode` caused the JDK to discard `401` bodies. Removing it preserves `token_reuse_detected`; a regression test covers the stable-code path.
36. **Rotation is serialized and epoch-guarded.** Concurrent `401`s share one refresh, a stale refresh cannot overwrite a newer login, and process death before persistence fails closed on the old token.
37. **Logout is local-first and does not overclaim.** Only HTTP `204` confirms server revocation; offline copy says the server session may remain valid. A failed local clear blocks the app instead of showing signed-out.
38. **M2 stores refresh tokens, not access tokens.** Email + refresh token are one AES-256-GCM blob under a non-exportable Keystore key; backup and device transfer exclude all app data. The key is intentionally not user-authentication-bound.
39. **Key invalidation is simulated, not OS-triggered.** Deleting the wrapping key proves the store surfaces an error rather than an empty session, but a real OS invalidation event was not exercised.
40. **M2 integration is repository/HTTP-level, not full-app E2E.** Three opt-in tests ran against a local `guardrail_test` backend; Compose UI tests use fixtures and fakes, and production auth remains unconfigured.
41. **Access tokens remain valid until expiry after logout.** M2 revokes the refresh family; it cannot revoke an already-issued 15-minute access token.
42. **M2 adds no pinning or screenshot protection.** System trust and HTTPS apply; `FLAG_SECURE` and certificate pinning remain product/security decisions (PLAN-12).
43. **Device registration is bearer-only.** The implemented backend verifies account authorization on register/list/detail/revoke but does not verify a device signature there. M3 proves the app has a valid key and can sign the canonical bytes, but cannot claim server-verified possession until M6’s signed heartbeat/event routes exist.
44. **Uncertain enrollment is reconciled, not restarted.** The app persists `pending` before the request; timeout/network/5xx becomes `Uncertain`; retry uses the same Keystore key and public key. A duplicate key is a terminal `409` and never triggers a second key.
45. **Device identity outlives a sign-out but is account-bound locally.** The private key remains in Keystore; only device metadata is cleared on explicit re-enrollment. A one-way owner hash prevents silent reuse under another signed-in account, and the backend independently refuses the same key for a second account.
46. **Key invalidation is detected by probing the public key and signing self-test.** This covers missing keys and an alias with a wrong curve. A real OS-triggered invalidation or OEM failure was not exercised.
47. **No screen shows the key ID or public key.** The app displays device name, platform/OS/app version, enrollment time, last check-in, last-reported state, and policy version. It does not present a hardware-backed or attestation claim.
48. **The 10-device cap is backend configuration, not a client contract.** There is no cap endpoint. M3 maps `device_limit_reached` to a product error and does not bypass it; a manual 10-device UI test was not run.
49. **M3 integration is repository/HTTP-level.** Two opt-in tests ran against local `guardrail_test`; Compose coverage uses fake state. Full live login → enroll → Settings E2E, production backend, and physical devices remain unverified.
50. **M4 is DNS-only and pass-through.** The TUN routes only the synthetic DNS addresses, not `0.0.0.0/0` or `::/0`. No approved blocklist exists, so a healthy tunnel is `DEGRADED / PASS_THROUGH_NO_POLICY`. M4 never reports `PROTECTED` and does not block any test domain.
51. **The DNS address is routed but not assigned.** IPv4 `.2/32` and IPv6 `::2/128` are route/DNS endpoints; only `.1` is assigned to the tunnel. Assigning `.2` to the interface would make Linux treat it as local and starve the TUN reader.
52. **Protected TCP sockets must be bound first.** A fresh Java `Socket` has no descriptor, so `VpnService.protect(Socket)` returns false until the socket is bound. M4 binds to `::` or `0.0.0.0` before protection; otherwise TCP DNS fails even though UDP works.
53. **The test process cannot observe the notification through `activeNotifications`.** The VPN foreground state is asserted through the app's own `getRunningServices()` entry (`foreground=true`) instead. The platform FGS start is visible in logcat. Do not claim a notification-manager observation that was not made.
54. **Platform lifecycle evidence is incomplete.** Revocation, live force-stop/process death, reboot, permission withdrawal, Wi-Fi/mobile handover, FGS interruption/Doze, and API 27–34 were not exercised end to end. State-machine unit tests prove fail-closed logic, not platform delivery of the callback.
55. **The upstream fallback can reach public resolvers.** Network DNS is preferred, then `1.1.1.1`/`8.8.8.8` are appended within the bounded resolver list. This is a deliberate availability tradeoff and a privacy decision for production; M4 does not encrypt DNS.
56. **DoH/DoT and direct-IP traffic bypass this design.** A DNS-only tunnel cannot inspect encrypted DNS or arbitrary traffic. M4 makes no universal filtering claim, and M5 policy work must not assume DNS interception captures every connection.
57. **M5 found no legally approved blocklist source.** 1Hosts is MPL-2.0 at the repository level but aggregates OISD, URLhaus, OpenPhish, EasyList and other inputs. Bon-Appetit is CC BY-SA 4.0 but aggregates OISD, EasyList derivatives and other lists. OISD and Hagezi are GPL-3.0. StevenBlack's MIT repository explicitly includes CC BY-NC-SA and non-commercial sources. A repository licence is not a per-entry provenance clearance.
58. **The current backend cannot distribute a signed list.** `GET /protection/policy` returns flags, version and `updated_at`; it has no artifact URL, digest, signature, key id, expiry or provenance. The Android `GuardrailApi.policy()` declaration also has no transport implementation. M5 proposes an additive descriptor for a later milestone; no endpoint or migration was added.
59. **The policy artifact is deliberately separate from the policy JSON.** Domain bytes are not put in `policy_json` or the authenticated response. A future immutable artifact URL can be public/cacheable; the per-device policy read remains authenticated. The descriptor is a hint and the artifact's signature/digest are authoritative.
60. **Rollback protection is version-based, not clock-based.** The client accepts only a higher version (or an identical digest at the same version) and stores the highest accepted version. A legitimate rollback is a new higher version carrying old content. `created_at` is not used for ordering.
61. **Expiry changes M4's state semantics.** M5 proposes a required signed expiry (7-day freshness, 14-day maximum lifetime) and 24-hour clock skew. A fresh LKG may remain `PROTECTED`; an expired LKG continues in fail-closed filtering but must report `DEGRADED / POLICY_EXPIRED`. This conflicts with the backend's current no-expiry design and needs product/backend reconciliation.
62. **Filtering does not mean complete content blocking.** DNS rules do not cover DoH/DoT, direct-IP connections, custom app networking stacks, explicit images on permitted domains, shared domains, CNAME cloaking, cached DNS, or alternate VPNs. M5 must not claim otherwise, and no TLS interception or surveillance is proposed.
63. **M5 performance numbers are estimates.** Observed sources total roughly 818k rules / 15 MB raw; the design estimates a 4–7 MB compressed payload, 15–32 MB index, and sub-millisecond lookups. No M5 artifact was downloaded, built, or benchmarked on device.
64. **No M5 source or private key was added.** This assessment did not bundle a list, download a list into the app, create a production signing key, or change M4/DNS/state code. Existing M4 suites and behavior are unchanged.
65. **M5.1 is specification-only.** It adds nine design/review documents, updates this index and open questions, and changes no Android, backend, schema, migration, API, dependency, brand, or specification file. No build or test was run for M5.1 because there is no runtime change; the 188 proposed cases are not executed evidence.
66. **M5.1 supersedes several M5 statements.** The prior global allowlist, 24-hour expiry skew, arbitrary 64-bit versions, single-slot install, synthetic TTL/SOA, and unbounded first-install trust must not be implemented unchanged. Reconciliation of those M5 documents is an open approval (M5.1-Q10).
67. **No source was downloaded.** M5.1 queried repository HEAD metadata only to record revision context; it did not fetch list files, generate an artifact, or verify generated-file digests. A HEAD commit is not provenance clearance or a signed revision.
68. **Key revocation is an app-update problem.** An installed app that trusts a compromised key cannot be cryptographically told to stop; stopping backend distribution is mitigation, not revocation. M5.1 documents this limitation rather than proposing an unauthenticated remote revocation list.
69. **DNS blocking remains name-level and protocol-bounded.** NXDOMAIN has no SOA/RRSIG or guaranteed cache TTL; only A/AAAA is in first scope; CNAME chains, DoH/DoT, direct IP, cached answers, alternate VPNs, and content remain outside enforcement.
70. **`PROTECTED` now has a stricter evidence gate.** A valid downloaded artifact or backend response is never sufficient. Live tunnel/foreground/DNS/upstream evidence, a verified fresh payload, trusted-enough time, and category coverage are all required; unsupported flags cannot be counted.
71. **M5.2 reconciles the M5.1 count without changing it.** The population remains 61 unique IDs: 43 accepted, 14 accepted with limitations, 2 deferred, and 2 blocked. Program approvals and the contract-level descriptor row in the M5.1 §2.4 table are not additional decision IDs.
72. **The backend descriptor is awaiting approval, not deferred.** Its design exists, but the additive contract, version model, hosting, and privacy terms are unapproved and unimplemented. Treating it as “deferred” would hide a live authorization gate.
73. **No legal source is approved.** M5.2 records repository HEAD metadata only; it did not download list content and does not have exact generated-file digests, complete upstream BOMs, or written redistribution analysis.
74. **The backend version model is unresolved.** Per-device `policy_version` cannot equal one shared signed artifact's manifest version across devices with different versions. The backend must choose per-device containers, a separate shared `artifact_version` with a contract amendment, or global version alignment; none is approved.
75. **Every operational/security proposal is awaiting an owner.** TOFU, trusted time, 7/14-day freshness, HSM custody, rotation, compromise response, emergency release, adult default, and category mappings are recommendations, not approvals.
76. **M5.2 is documentation-only.** It adds five decision documents, updates this register and the README, and adds a reconciliation note to M5.1; it edits no historical M5 content, Android/backend runtime, schema, migration, dependency, source, key, artifact, or deployment, and makes no Git commit or push.

---

## 3. Contract gaps that are not client questions

These require backend/product action, not a frontend workaround:

- No blocklist artifact delivery.
- No capability field for policy features the client cannot enforce.
- No push transport.
- No password reset/account deletion/profile editing.
- No event history.
- No pagination.
- No invitation resend.
- No one-click unsubscribe.
- No GET token pages.
- No iOS-specific staleness thresholds.

---

## 4. Decision rules

- Never infer a backend route, field, enum, or state to unblock UI.
- Never label an unverified state as `PROTECTED`.
- Never claim delivery/read when the API says `sent` (relay acceptance).
- Never claim universal image/video filtering, hardware-backed keys, or uninterrupted background enforcement without evidence.
- A decision that changes a public contract requires a separate approved change, not a frontend plan amendment.
- Never turn a documentation review into a runtime validation claim.
