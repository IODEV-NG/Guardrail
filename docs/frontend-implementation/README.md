# Guardrail — Frontend Implementation Plan

> **Launch Phase 0 (2026-11-23): DECISION PACKAGE COMPLETE — 19 OF 19 APVS AWAITING; FILTERING NOT IMPLEMENTED.** The launch scope, decision matrix, product-owner recommendations, acceptance criteria, and dependency roadmap are in [`docs/launch/`](../launch/README.md). The Android MVP is not authorized or launch-ready. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; M7 remains unauthorized despite code and migrations being present.

**Status:** PLANNING + M0/M0.1/M0.2/M0.3 VALIDATION COMPLETE WITH BLOCKERS; M1 FOUNDATION AND M1.1 HARDENING IMPLEMENTED AS A LABELLED PREVIEW; M2 AUTHENTICATION AND M3 DEVICE IDENTITY IMPLEMENTED; M4 DNS-ONLY VPN IMPLEMENTED; **M4.1 PROTECTION RELIABILITY HARDENING IMPLEMENTED — JVM/BUILD/LINT VERIFIED, ANDROID RUNTIME SCENARIOS NOT VERIFIED;** **M5 POLICY/FILTERING ASSESSMENT COMPLETE; M5.1 POLICY ARCHITECTURE HARDENING COMPLETE WITH BLOCKERS — DESIGN ONLY, NO FILTERING IMPLEMENTED; M5.2 APPROVAL READINESS AND M5.3 APPROVAL COORDINATION COMPLETE — 19 APPROVAL ITEMS AWAITING, NO EXTERNAL APPROVALS RECEIVED, NO FILTERING IMPLEMENTED.** API 26 and API 35 M4 suites pass, including real-TUN IPv4/IPv6 UDP and TCP DNS; M2 auth and M3 device integration pass against a local test backend. M5 found that **no blocklist source is approved for production**: candidate licences are workable in principle, but upstream provenance and GPL/CC share-alike obligations require legal review, and the current backend policy endpoint has no signed artifact field. M4 therefore remains pass-through and a healthy tunnel reports `DEGRADED / PASS_THROUGH_NO_POLICY`, never `PROTECTED`. Platform revocation/force-stop/reboot/permission-withdrawal, physical/OEM DNS behavior, DoH/DoT bypass, and production configuration remain blocked or unverified. No production filtering, token page, migration, deployment, or release has been implemented or approved. M5.1 closes the matching, parser, expiry, signing, distribution, provenance, DNS, and protection-state design gaps, but **all source, backend, product, and key-custody gates remain open**. See [`M5.1-DECISION-REVIEW.md`](M5.1-DECISION-REVIEW.md) for the consolidated 61-decision register, [`M5.2-approval-register.md`](M5.2-approval-register.md) for the authoritative 19-item approval register, [`M5.3-MILESTONE-REVIEW.md`](M5.3-MILESTONE-REVIEW.md) and [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md) for the M5.3 coordination status and evidence protocol, and [`M5-source-assessment.md`](M5-source-assessment.md), [`M5-policy-architecture.md`](M5-policy-architecture.md), [`M5-signature-and-distribution-design.md`](M5-signature-and-distribution-design.md), [`M5-filtering-capability-review.md`](M5-filtering-capability-review.md), and [`M5-implementation-plan.md`](M5-implementation-plan.md) for the superseded M5 design.

**Scope:** Android first, web invitation/unsubscribe pages as a separate workstream, and a feasibility-gated iOS roadmap. The backend remains authoritative for contracts; the device remains authoritative for enforcement.

---

## 1. Planning basis and a material limitation

This package was prepared from:

- The implemented backend route, schema, service, security, and test code for M1–M7.
- `docs/frontend-api-handoff.md`, which records the implemented API contract.
- `docs/architecture.md`, `docs/android-enrollment.md`, `docs/ios-enrollment.md`, `docs/security.md`, `docs/threat-model.md`, `docs/privacy-policy.md`, and `docs/decisions.md`.
- The Guardrail brand tokens in `Guardrail-Brand-Kit/`.
- The M0 source reconciliation, disposable Android build, backend contract test run, and the recorded `M0-*` reports.
- The approved frontend design decisions recorded during the preceding design review.

**The approved `docs/frontend-design/` package was restored before M1.** The eight deliverables are present and were read for M1 (`README.md`, `01-experience-spec.md`, `02-design-system.md`, `03-api-screen-map.md`, `04-accessibility-responsive.md`, `05-open-questions.md`, `design-review.html`, `FINAL-REVIEW.md`). The task brief directed implementation against the restored package; a separate product/design sign-off record is still absent. Font binaries are also absent, so visual QA and PLAN-15 remain open.

Consequences, recorded as blocker **PLAN-01**:

- M1 claims traceability only for the screen set it implements, not for all 36 design screens.
- Exact screen identifiers, final copy, and frame-level layout decisions still require formal design sign-off.
- The architecture, backend integration, security boundaries, milestone dependencies, and test strategy derive from implemented backend contracts and existing engineering documents.
- M1's 26 screen entry points are a preview foundation, not a release-complete design implementation.

---

## 2. Product and engineering constraints

These are inherited from the specification, `AGENTS.md`, and the verified backend behavior:

1. The device enforces filtering locally. Backend availability never gates a DNS decision.
2. The backend is never in the DNS hot path.
3. No TLS interception, packet payload inspection, browsing-history collection, or content inspection.
4. No Accessibility Service surveillance and no notification-listener surveillance.
5. No browsing history, URLs, domains, page titles, searches, messages, screenshots, or keystrokes are collected or logged.
6. `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, and `OFFLINE_OR_UNREACHABLE` remain distinct. A missing heartbeat is not evidence of tampering.
7. `DISABLED` uses neutral, non-shaming language.
8. A device may claim only `protected`, `degraded`, `unverified`, or `disabled`; `OFFLINE_OR_UNREACHABLE` is server-derived.
9. `sent` means the SMTP relay accepted a message. It does not mean delivered or read.
10. Contact withdrawal is a relationship revocation, not deletion and not merely a preference toggle.
11. No analytics or third-party SDK is added without an explicit privacy review.
12. No secret, raw token, private key, signature, or token-bearing URL enters logs, analytics, crash reports, or documentation examples.

---

## 3. Deliverable map

| Document | Purpose |
|---|---|
| [`android-architecture.md`](android-architecture.md) | Recommended Android stack, modules, navigation, design system, networking, storage, VPN/DNS, policy, heartbeat, offline behavior, and privacy boundaries. |
| [`android-milestones.md`](android-milestones.md) | Sequential Android milestones with files, dependencies, contracts, acceptance criteria, tests, risks, rollback, and exclusions. |
| [`api-integration.md`](api-integration.md) | Implemented endpoint mapping, auth and refresh behavior, signed payloads, idempotency, error handling, and contract gaps. |
| [`security-and-privacy.md`](security-and-privacy.md) | Client threat model, key and token storage, logging rules, VPN privacy boundaries, supply chain, and residual risks. |
| [`testing-and-release.md`](testing-and-release.md) | Test pyramid, device matrix, accessibility and VPN testing, CI gates, release criteria, and evidence rules. |
| [`web-token-pages.md`](web-token-pages.md) | Separate invitation/unsubscribe page workstream, same-origin hosting, headers, token capture, and blockers. |
| [`ios-roadmap.md`](ios-roadmap.md) | Feasibility-gated iOS roadmap and explicit platform limitations. |
| [`M0-platform-spike.md`](M0-platform-spike.md) | Disposable Android build and runtime spike, including the blocked emulator result. |
| [`M0-backend-contract-verification.md`](M0-backend-contract-verification.md) | Executed backend contract verification and documentation discrepancies. |
| [`M0-architecture-decisions.md`](M0-architecture-decisions.md) | M0 recommendations for API, VPN lifecycle, heartbeat, Keystore recovery, persistence, sign-out, and support matrix. |
| [`M0-validation-results.md`](M0-validation-results.md) | Evidence table, exit decision, and conditions. |
| [`M0.1-runtime-validation.md`](M0.1-runtime-validation.md) | M0.1 API 35 install, Keystore, enrollment/heartbeat, and VPN-establishment evidence. |
| [`M0.2-state-integrity.md`](M0.2-state-integrity.md) | M0.2 state-machine tests and process-boundary protection evidence. |
| [`M0.2-foreground-service.md`](M0.2-foreground-service.md) | M0.2 FGS declaration, promotion, notification, consent, and recovery evidence. |
| [`M0.2-dns-validation.md`](M0.2-dns-validation.md) | M0.2 IPv4/IPv6 UDP/TCP DNS, resolver, and routing evidence. |
| [`M0.2-lifecycle-results.md`](M0.2-lifecycle-results.md) | M0.2 force-stop, TUN closure, process-kill, Doze, revocation, and reboot results. |
| [`M0.2-decision-review.md`](M0.2-decision-review.md) | M0.2 decision summary, blockers, and conditions. |
| [`M0.3-final-apk-validation.md`](M0.3-final-apk-validation.md) | M0.3 rebuild, hashes, exact-v5 install/state/DNS/routes/FGS/degradation. |
| [`M0.3-revocation-and-recovery.md`](M0.3-revocation-and-recovery.md) | Revocation defect, watchdog, callback, re-consent, and reboot evidence. |
| [`M0.3-heartbeat-consistency.md`](M0.3-heartbeat-consistency.md) | Live degraded heartbeat, no-upgrade rule, and scheduling limits. |
| [`M0.3-platform-coverage.md`](M0.3-platform-coverage.md) | API 26/35 coverage, FGS crash, and physical/OEM blockers. |
| [`M0.3-final-review.md`](M0.3-final-review.md) | M0.3 verdict, critical findings, and blocker update. |
| [`M1-implementation-report.md`](M1-implementation-report.md) | M1 Android foundation, design system, screens, state honesty, verification evidence, and limitations. |
| [`M1.1-quality-report.md`](M1.1-quality-report.md) | M1.1 hardening: API 35 reliability, lint, builds, unit/UI tests, demo/production boundaries, verdict. |
| [`M1.1-design-inventory-audit.md`](M1.1-design-inventory-audit.md) | Approved-screen inventory, 26-entry-point traceability, navigation/journey checks, and deviations. |
| [`M1.1-accessibility-report.md`](M1.1-accessibility-report.md) | Semantics, keyboard focus, rendered contrast, 320 dp/200% checks, and blocked manual validation. |
| [`M2-authentication-implementation.md`](M2-authentication-implementation.md) | Android auth state machine, encrypted session storage, refresh rotation, logout, UI wiring, and scope. |
| [`M2-session-security-review.md`](M2-session-security-review.md) | Session security review: Keystore storage, transport, rotation races, logout, backup, logging, and residual risks. |
| [`M2-backend-integration-results.md`](M2-backend-integration-results.md) | Reconciled auth contract and executed Android-to-local-backend integration results. |
| [`M2-test-report.md`](M2-test-report.md) | M2 test inventory, commands, evidence, coverage traceability, and limitations. |
| [`M3-device-identity-implementation.md`](M3-device-identity-implementation.md) | Android Keystore identity, enrollment state machine, device management, UI wiring, and scope. |
| [`M3-enrollment-security-review.md`](M3-enrollment-security-review.md) | Key nonexportability, enrollment reconciliation, authorization, logging, backup, and residual risks. |
| [`M3-backend-integration-results.md`](M3-backend-integration-results.md) | Reconciled device routes and executed Android-to-local-backend integration results. |
| [`M3-test-report.md`](M3-test-report.md) | M3 test inventory, commands, API 26/35 evidence, acceptance traceability, and limitations. |
| [`M4-vpn-dns-implementation.md`](M4-vpn-dns-implementation.md) | M4 DNS-only VPN architecture, reconciliation, exact files, behavior, and verification. |
| [`M4-dns-security-review.md`](M4-dns-security-review.md) | DNS privacy boundary, upstream trust, parser/TCP controls, findings, and prohibited claims. |
| [`M4-platform-integration-results.md`](M4-platform-integration-results.md) | Executed API 26/35 TUN, IPv4/IPv6 UDP, TCP, foreground, and stop results, plus platform gaps. |
| [`M4-test-report.md`](M4-test-report.md) | Exact M4 APK hash, JVM/device test inventory, commands, coverage traceability, and limitations. |
| [`M4.1-protection-reliability-report.md`](M4.1-protection-reliability-report.md) | M4.1 stale-evidence fix, notification-denial messaging, JVM/build/lint evidence, scenario matrix, and unverified device cases. |
| [`M5-source-assessment.md`](M5-source-assessment.md) | Candidate blocklist sources, exact licence findings, coverage, provenance risks, and no-approval conclusion. |
| [`M5-policy-architecture.md`](M5-policy-architecture.md) | Versioned artifact format, normalization, matching, categories, rollback, and backend contract gap. |
| [`M5-signature-and-distribution-design.md`](M5-signature-and-distribution-design.md) | ECDSA signing, Android keyring, rotation/revocation, download, atomic activation, offline behavior, threats. |
| [`M5-filtering-capability-review.md`](M5-filtering-capability-review.md) | M4 integration, blocked DNS behavior, state semantics, bypass limits, performance/storage estimates. |
| [`M5-implementation-plan.md`](M5-implementation-plan.md) | Gated implementation sequence, test matrix, acceptance criteria, risks, and boundaries. |
| [`M5.1-rule-precedence-and-normalization.md`](M5.1-rule-precedence-and-normalization.md) | Per-category precedence, normalization, allow isolation, and rule vectors. |
| [`M5.1-artifact-parser-security.md`](M5.1-artifact-parser-security.md) | Container/JCS/ZIP parsing, limits, atomic install, and parser attacks. |
| [`M5.1-expiry-and-clock-model.md`](M5.1-expiry-and-clock-model.md) | Signed expiry, clock floors, first-install TOFU, expired LKG, and time scenarios. |
| [`M5.1-signing-key-lifecycle.md`](M5.1-signing-key-lifecycle.md) | Keyring, custody, rotation, compromise, revocation limits, and deferred root delegation. |
| [`M5.1-backend-distribution-contract.md`](M5.1-backend-distribution-contract.md) | Proposed descriptor, version/category consistency, CDN privacy, caching, and retries. |
| [`M5.1-source-provenance-and-legal-gates.md`](M5.1-source-provenance-and-legal-gates.md) | Source/upstream provenance, licence statuses, category definitions, and legal gates. |
| [`M5.1-dns-enforcement-boundaries.md`](M5.1-dns-enforcement-boundaries.md) | NXDOMAIN/EDNS/DNSSEC construction, TCP, QTYPE limits, and bypass boundaries. |
| [`M5.1-protection-state-matrix.md`](M5.1-protection-state-matrix.md) | Five-state evidence rules, category-scoped claims, UI copy, and state scenarios. |
| [`M5.1-DECISION-REVIEW.md`](M5.1-DECISION-REVIEW.md) | Consolidated 61 decisions, security findings, traceability, blockers, and approvals. |
| [`M5.2-approval-register.md`](M5.2-approval-register.md) | Canonical counts, descriptor classification, historical supersessions, and 19 approval items. |
| [`M5.2-legal-clearance-package.md`](M5.2-legal-clearance-package.md) | Per-source provenance, licences, attribution, commercial redistribution, and legal gates. |
| [`M5.2-backend-approval-package.md`](M5.2-backend-approval-package.md) | Current API versus proposed descriptor, version model, hosting, CDN privacy, and contract tests. |
| [`M5.2-operational-security-decisions.md`](M5.2-operational-security-decisions.md) | TOFU, time, freshness, HSM, rotation, compromise, emergency release, adult default, and mappings. |
| [`M5.2-MILESTONE-REVIEW.md`](M5.2-MILESTONE-REVIEW.md) | M5.2 closure review, reconciled counts, blockers, evidence gaps, and scope confirmation. |
| [`M5.3-legal-review-request.md`](M5.3-legal-review-request.md) | M5.3 per-source legal review request, five written questions, provenance gaps, and blank counsel response sheet. |
| [`M5.3-backend-decision-brief.md`](M5.3-backend-decision-brief.md) | M5.3 descriptor decision brief comparing Models A/B/C across storage, signing, cacheability, consistency, operations, privacy, and migration. |
| [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) | M5.3 decisions for TOFU, trusted time, freshness, HSM custody, rotation, compromise, emergency release, parser limits, hosting, and DNS boundaries. |
| [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) | M5.3 adult default, category semantics, Safe Search/YouTube limits, protection-state copy, coverage disclosures, and attribution. |
| [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md) | M5.3 evidence protocol and 19-row approval register; all records are AWAITING with no invented responses. |
| [`M5.3-implementation-readiness.md`](M5.3-implementation-readiness.md) | M5.3 dependency matrix, readiness classes, critical path, and safe non-filtering work. |
| [`M5.3-MILESTONE-REVIEW.md`](M5.3-MILESTONE-REVIEW.md) | M5.3 closure review, exact deliverables, requests, approval evidence, readiness, verification, and limits. |
| [`open-questions.md`](open-questions.md) | Decisions and blockers that must be closed before or during implementation. |
| [`IMPLEMENTATION-PLAN-REVIEW.md`](IMPLEMENTATION-PLAN-REVIEW.md) | Final planning review, evidence, dependency map, risks, and approvals required. |

---

## 4. Proposed delivery shape

```
Android foundation
  └─ auth/session
      └─ device enrollment and signing identity
          ├─ VPN/DNS foundation
          │   └─ policy synchronization and application
          │       └─ heartbeat, status, events, recovery
          ├─ contacts and accountability preferences
          │   └─ alert-delivery activity and settings
          └─ accessibility, reliability, release hardening

Web token pages (separate)
  depends on: hosting decision, reverse-proxy ownership, security-header review
  independent of: Android UI milestones

iOS (separate, feasibility-gated)
  depends on: Apple entitlements, provisioned devices, Xcode, capability validation
```

Android is sequenced so that no screen claims protection before the enforcement and reporting path exists. The web pages are not a dependency of Android, but PLAN-05 / Q-02 must close before email invitations are usable end to end.

---

## 5. Status vocabulary

| Label | Meaning in this package |
|---|---|
| **VERIFIED** | Read from implemented backend code or executed documentation checks. |
| **PROPOSED** | Recommended engineering choice; requires approval. |
| **REQUIRES VALIDATION** | Depends on real hardware, an entitlement, a browser, or an operational environment. |
| **BLOCKED** | Cannot be completed correctly until a named decision is made. |
| **NOT IMPLEMENTED** | No code or configuration exists. |

M0 executed a disposable APK build and the backend test suite. M1 builds and runs a preview Android app with demo data; M1.1 passes the 9-test Compose suite on API 26 and API 35 (API 35 requires host GPU plus ART precompilation). The app does not execute production filtering, backend integration, a web page, iOS, or deployment. Exact evidence is in `M1.1-quality-report.md`; no documentation review is treated as runtime validation.

---

## 6. Release blockers at planning time

| ID | Blocker | Why it blocks |
|---|---|---|
| **PLAN-01** | Design package restored; formal design sign-off and licensed fonts absent | M1 implements a preview subset; full visual QA and remaining screens cannot be closed. |
| **PLAN-02** | No blocklist artifact delivery contract | The backend policy has category flags but serves no domain list, signature, or artifact URL. A DNS engine needs a versioned, licensed, verifiable list. |
| **PLAN-03** | `safe_search` and `youtube_restricted_mode` have no enforceable DNS mechanism or capability contract | The API can set these flags, but the client cannot honestly apply or acknowledge them through DNS alone. |
| **PLAN-05 / Q-02** | Token-page same-origin hosting and proxy route are not configured | Email links point at `API_BASE_URL`, but the API serves no GET HTML. |
| **PLAN-04** | Minimum Android API and background-execution policy are not approved | Determines `VpnService`, foreground-service, WorkManager, Keystore, and test matrix choices. |
| **PLAN-08** | iOS heartbeat cadence cannot meet the backend's 10/15-minute global thresholds | Background execution is opportunistic; iOS will often read `OFFLINE_OR_UNREACHABLE` unless thresholds or platform behavior are decided. |
| **PLAN-09** | No push transport exists | Backend has email only; Android must not plan FCM-based accountability alerts or delivery receipts. |

**Current validation result:** Backend contracts and disposable APK builds passed. M0.3 validates exact-v5 API 35 state integrity, FGS, IPv4/IPv6 UDP/TCP DNS, routes, degradation, revocation callback, TUN/service closure, and reboot (evidence build); API 26 passes core install/state/FGS/DNS/resolver/degraded paths; live degraded heartbeat respects local state. A no-callback revocation initially left a false `PROTECTED` claim and now requires a fail-closed watchdog. M1 adds a preview Android foundation; M1.1 passes 17 unit tests and 9/9 Compose UI tests on both API 26 and API 35, audits all 26 native screens, and reports 0 lint errors. M2 adds real auth transport, Android Keystore refresh-token storage, serialized rotation, fail-closed session interruption, offline-aware logout, and 50 passing JVM tests plus 14/14 instrumentation on API 26 and API 35; 31 backend auth/security tests and 3 opt-in local-backend Android integration tests pass. M3 adds a non-exportable P-256 device key, idempotent enrollment with same-key reconciliation, device list/detail/revocation, explicit re-enrollment, 72 passing core-data JVM tests (with the local backend enabled), 46 backend device tests, and 23/23 instrumentation on API 26 and API 35; registration remains bearer-only because the backend does not verify device signatures on that route. M4 adds a real DNS-only `VpnService`, protected UDP/TCP upstream sockets, bounded parsing/flow handling, local protection state, and truthful no-policy reporting: 163 JVM tests pass (28/28 in `service:vpn`, 5 opt-in skips), 28/28 instrumentation passes on API 26 and API 35, lint reports 0 errors / 33 warnings, and real-TUN IPv4 UDP, IPv6 UDP, and TCP DNS are verified. A healthy M4 tunnel is `DEGRADED`, not `PROTECTED`; no blocklist exists. M4.1 hardens stale health evidence and notification-denial messaging: 168 JVM tests pass (5 opt-in skips), lint reports 0 errors / 33 warnings, the development APK assembles, and instrumentation sources compile; no attached device or AVD is available, so all device lifecycle scenarios remain **NOT VERIFIED**. M5 is a research/design assessment only: it defines a signed artifact and local filtering architecture, but **no source is approved** and the current backend policy response cannot carry an artifact descriptor. No filtering code or contract change was made. Platform revocation/force-stop/reboot, physical/OEM DNS, API 27–34, and production filtering remain blocked or unverified. `PLAN-02`, `PLAN-03`, `PLAN-04`, and `Q-12` remain open. M5.1 adds the authoritative design decisions and 188 proposed test cases, but no M5.1 runtime test was executed because there is no runtime change; source, backend, product, and key-custody blockers remain. The canonical register and observations are in [`open-questions.md`](open-questions.md).

---

## 7. Reading order

0. [`docs/launch/PHASE-0-REVIEW.md`](../launch/PHASE-0-REVIEW.md), [`docs/launch/approval-decision-matrix.md`](../launch/approval-decision-matrix.md), [`docs/launch/android-mvp-scope.md`](../launch/android-mvp-scope.md), and [`docs/launch/public-launch-roadmap.md`](../launch/public-launch-roadmap.md) for the launch decision set and the current 19-APV status.

1. [`M5.3-MILESTONE-REVIEW.md`](M5.3-MILESTONE-REVIEW.md), [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md), [`M5.3-implementation-readiness.md`](M5.3-implementation-readiness.md), [`M5.2-MILESTONE-REVIEW.md`](M5.2-MILESTONE-REVIEW.md), and [`M5.2-approval-register.md`](M5.2-approval-register.md) for the current approval state, then [`M5.1-DECISION-REVIEW.md`](M5.1-DECISION-REVIEW.md) for the authoritative 61 decisions and security findings; then the eight M5.1 specifications it links. Read the original [`M5-source-assessment.md`](M5-source-assessment.md), [`M5-policy-architecture.md`](M5-policy-architecture.md), [`M5-signature-and-distribution-design.md`](M5-signature-and-distribution-design.md), [`M5-filtering-capability-review.md`](M5-filtering-capability-review.md), and [`M5-implementation-plan.md`](M5-implementation-plan.md) as historical design, noting the superseded assumptions in M5.1 §4; then the M4 documents for the shipped DNS-only path, the M3/M2 documents for identity and auth, [`IMPLEMENTATION-PLAN-REVIEW.md`](IMPLEMENTATION-PLAN-REVIEW.md) for the cumulative review, and [`open-questions.md`](open-questions.md) for the blocker register. Read [`M1-implementation-report.md`](M1-implementation-report.md) and [`M0.3-final-review.md`](M0.3-final-review.md) for the foundation and platform-validation history.
2. [`android-architecture.md`](android-architecture.md) for the technical shape.
3. [`android-milestones.md`](android-milestones.md) for sequencing and acceptance.
4. [`api-integration.md`](api-integration.md) for exact contracts.
5. [`security-and-privacy.md`](security-and-privacy.md) and [`testing-and-release.md`](testing-and-release.md) before coding.
6. [`web-token-pages.md`](web-token-pages.md) and [`ios-roadmap.md`](ios-roadmap.md) for the separate workstreams.

---

## 8. What this package does not authorize

The M1 foundation, M2 authentication client, M3 device identity, and M4 DNS-only VPN exist under explicit task authorization for `android/`. The M5, M5.1, M5.2, and M5.3 documents are assessments/specifications/decision-management artifacts only and do not authorize production filtering, blocklist bundling, backend changes, migrations, brand/specification changes, deployment, or sending email. M5.3 grants no approval, approves no source or model, creates no key, downloads no list, and implements no filtering; its requests are not evidence of delivery or response. M5/M5.1/M5.2/M5.3 implementation, release claims, and any change outside the implemented Android scope require the approvals listed in the M5.2 approval register; nothing there is approved. The disposable M0 harness and preview app are not release artifacts; M4 is a development preview, not a release, and M5/M5.1 are not implemented. The Phase 0 launch package is also decision-only: it does not approve a source, category, key, artifact, API, migration, backend deployment, accountability scope, or store release.
