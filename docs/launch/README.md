# Guardrail — Launch Phase 0

**Status:** **DECISION PACKAGE COMPLETE — 0 OF 19 APVS APPROVED; MVP IMPLEMENTATION NOT AUTHORIZED**
**Date:** 2026-11-23
**Scope:** Decision reconciliation, product-owner decision preparation, Android MVP scope freeze, acceptance criteria, and launch planning.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`. Filtering remains unimplemented.

---

## 1. What this package is

Phase 0 turns the existing milestone, approval, policy, M7, API, Android, design, and brand records into one reviewable launch decision set. It separates four things that must never be conflated:

1. **Implemented and verified behavior** — code and test evidence in the repository.
2. **Approved behavior** — a written decision by an authorized human owner.
3. **Proposed behavior** — an engineering or product recommendation awaiting that decision.
4. **Unsupported or excluded behavior** — capability the product must not claim.

The product owner has authority to approve Guardrail's product and technical decisions. The product owner does **not** replace legal counsel, store compliance, independent security review, or operational ownership. No approval has been recorded in this package.

---

## 2. Verified baseline

| Area | Repository truth | Launch meaning |
|---|---|---|
| Android authentication | Register, login, refresh, encrypted session storage, offline-aware logout implemented and tested | Usable foundation; physical-device and production TLS still unverified |
| Android device identity | P-256 Android Keystore key, SPKI enrollment, signed heartbeat sequence | Implemented and emulator-verified; physical OEM Keystore remains unverified |
| Android heartbeat | Signed heartbeat via production clients, sequence persistence, conflict/replay/recovery handling | Heartbeat-only M6 is emulator E2E verified; not full M6 |
| Android VPN/DNS | DNS-only split tunnel, IPv4/IPv6 A/AAAA over UDP/TCP, protected upstream, no default route | Pass-through only; no approved policy or domain filtering |
| Android policy | No policy download, signature verification, artifact parser, installer, matcher, or policy-backed `PROTECTED` | Not implemented |
| Backend auth/devices/heartbeat/status | Implemented and covered by local backend tests | Code present; not a production deployment |
| Backend policy | Flags and per-device version; no artifact descriptor, URL, digest, key, or expiry | Cannot deliver a signed domain policy today |
| Backend events/accountability/notifications | Routes, services, repositories, migrations, and tests are present | **Code-present but not formally authorized; not deployed** |
| Filtering | No approved source, no signed artifact, no enforcement | Must not be claimed |
| Production | No production backend, host, TLS endpoint, signing key, CDN, or Play release | Launch not ready |

**Current protection truth:** a healthy Android tunnel without a policy is `DEGRADED / PASS_THROUGH_NO_POLICY`. No backend heartbeat acknowledgement may independently establish `PROTECTED`.

---

## 3. Approval truth

All 19 records are `AWAITING`. There are:

- 0 `APPROVED`;
- 0 `APPROVED WITH CONDITIONS`;
- 0 `REJECTED`;
- 0 `DEFERRED`;
- 0 written responses with evidence;
- 0 confirmed external deliveries recorded in the repository.

**Recorded owner position, not an approval:** APV-03's owner-position field is `RECORDED` as of 2026-11-23 for the M5.4 synthetic slice only. APV-03 remains `AWAITING`; joint backend/security approval is `PENDING`; no approver, signature, acknowledgement, or approval evidence is recorded. See the [APV-03 record](approval-decision-matrix.md).

`M5.3-APV-01..19` are tracking aliases for `M5.2-APR-01..19`; they are not new decisions. See the [approval decision matrix](approval-decision-matrix.md) and the authoritative [M5.3 evidence register](../frontend-implementation/M5.3-approval-evidence-register.md).

---

## 4. Document map

| Document | Purpose |
|---|---|
| [`approval-decision-matrix.md`](approval-decision-matrix.md) | All 19 APVs, exact decision, status, authority, external review, dependencies, recommendation, evidence, and unlocked workstream |
| [`product-owner-decisions.md`](product-owner-decisions.md) | Nine proposed owner decisions covering source composition, artifact/versioning, keys, distribution, freshness, rules, categories, state, and emergency rollback |
| [`android-mvp-scope.md`](android-mvp-scope.md) | Launch capability statement and implemented/approved/proposed/unsupported/excluded classification |
| [`mvp-acceptance-criteria.md`](mvp-acceptance-criteria.md) | Measurable content, state, accountability, and reliability criteria |
| [`public-launch-roadmap.md`](public-launch-roadmap.md) | Dependency-aware workstreams, gates, parallel work, blockers, and first implementation milestone |
| [`PHASE-0-REVIEW.md`](PHASE-0-REVIEW.md) | Closure review, exact files, findings, verification, limitations, and readiness |

Historical records remain in place: [`android-milestones.md`](../frontend-implementation/android-milestones.md), [`open-questions.md`](../frontend-implementation/open-questions.md), the M5.1–M5.3 decision set, [`m7-plan.md`](../m7-plan.md), [`api-contracts.md`](../api-contracts.md), and the original specification.

---

## 5. Decision authority boundary

| Decision type | Who may close it | What this package does |
|---|---|---|
| Product default, claims, category presentation, freshness policy | Product Owner | Proposes the decision and its consequences |
| Technical format, parser, backend descriptor, client state | Product Owner with Backend Architect / Android Tech Lead and Security Lead | Proposes an implementation-ready choice; does not approve it |
| Source licensing, redistribution, attribution | Legal Counsel + Privacy Lead | Prepares the exact questions and evidence requirements; does not answer them |
| HSM, custody, rotation, compromise, release authority | Security Lead + Operations/Release/CTO | Proposes controls and requires independent sign-off |
| Store policy, age gating, data safety | Store Compliance + Legal + Product | Identifies the evidence and gates |
| M7 authorization and responsibility | Engineering Owner / CTO | Records the discrepancy; does not infer authorization from code |

**No APV can be closed by the product owner alone.** The product owner is the deciding role for the product portions of APV-02, APV-04, APV-05, APV-14, APV-15, and APV-16, and a required co-approver for APV-03 and APV-19. Legal, security, store, and operational co-approvals remain mandatory where named.

---

## 6. MVP protection promise (summary)

> **Guardrail for Android filters matching DNS names in approved categories when the user has enabled its DNS-only VPN, a valid signed policy is installed, and the device's live evidence supports `PROTECTED`. It does not inspect page content, images, video, encrypted traffic, or browsing history, and it does not promise to block every request.**

The launch scope proposed for approval is:

- DNS-based blocking of approved adult-content domains;
- DNS-based blocking of approved advertising/tracking domains only if the source and licence are approved;
- no custom allow/block lists in MVP;
- no TLS interception and no query history;
- no claim to filter images or video inside encrypted apps;
- no claim to block every advertisement or direct-IP connection;
- no claim of universal DoH/DoT bypass protection;
- no iOS parity claim.

This is a **proposed** promise. No source, category, artifact, or filtering claim is approved today.

---

## 7. Current launch blockers

1. **No source is legally cleared.** APV-01, APV-17, and APV-19 are unresolved.
2. **No signed artifact path exists.** The backend has flags only; APV-03 and APV-12 are unresolved.
3. **No production signing authority exists.** APV-08, APV-09, and APV-10 are unresolved.
4. **No client policy verification or enforcement exists.** APV-13, APV-14, and APV-15 are unresolved.
5. **No approved protection-state copy.** APV-16 is unresolved.
6. **No physical-device or production-operations evidence exists.** Emulator evidence is not a launch acceptance result.
7. **M7 is code-present but not authorized.** Event reporting, contact UI, delivery claims, and migrations cannot be represented as approved.
8. **No store, privacy, data-safety, or release approval exists.**

The full dependency map is in the [roadmap](public-launch-roadmap.md). The current acceptance status is in the [criteria](mvp-acceptance-criteria.md).

---

## 8. Recommended first implementation milestone

**M5.4 — Synthetic Signed-Policy Vertical Slice.** After the written technical decisions for APV-03, APV-13, APV-14, and APV-16 exist, implement the smallest end-to-end path using **synthetic test domains and test keys only**:

```text
synthetic policy source
  → signed GRDPOL1 test artifact
  → backend descriptor fixture
  → Android signature/digest/version verification
  → atomic install
  → exact/suffix matcher
  → synthetic NXDOMAIN over UDP/TCP
  → five-state evidence
```

This milestone must not use a real blocklist, a production signing key, a public CDN, production data, or a release build. It is the fastest way to prove the format, parser, version model, matcher, and state gate before source legal clearance or production key custody is complete. It remains **unauthorized** until the named approvals are recorded.

---

## 9. What this package does not do

- It does not implement policy generation, filtering, DNS blocking, signing, key generation, artifact hosting, backend APIs, schemas, migrations, dependencies, Android behavior, or UI.
- It does not download or incorporate blocklist data.
- It does not change any approval status, authorize M7, or treat existing M7 code as approved.
- It does not publish marketing or legal documents as approved.
- It does not stage, commit, push, deploy, or release anything.
