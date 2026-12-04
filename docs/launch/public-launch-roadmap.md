# Guardrail — Public Launch Roadmap

**Status:** **PHASE 0 COMPLETE AS A DECISION PACKAGE; IMPLEMENTATION NOT AUTHORIZED; LAUNCH NOT READY**
**Date:** 2026-11-23
**Planning basis:** Verified repository behavior, the 19 `AWAITING` APVs, the current flags-only policy contract, M6 heartbeat evidence, and the unauthorized M7 code.
**Related:** [MVP scope](android-mvp-scope.md) · [Acceptance criteria](mvp-acceptance-criteria.md) · [Approval matrix](approval-decision-matrix.md)

---

## 1. Roadmap rule

This is a **gate-based** roadmap, not a calendar commitment. Dates require named staffing, vendor selection, store access, and approval evidence that do not exist. The sequence is chosen to reduce the largest unknowns first and to let safe work proceed in parallel.

No implementation starts from this document alone. Every stage below remains subject to the named APVs and to a separate implementation authorization.

---

## 2. Workstreams

| Key | Workstream | Primary output | Entry gates | Can run in parallel with |
|---|---|---|---|---|
| **W1** | Policy source and generator | Approved source BOM, transformation pipeline, category-separated policy content, provenance record | APV-01, APV-04, APV-17, APV-19 | W2, W3, W9 |
| **W2** | Signed policy artifacts | Reproducible `GRDPOL1` artifact, manifest, signature, keyring, release record | APV-03, APV-05, APV-08, APV-09, APV-13 | W1, W3, W4 |
| **W3** | Backend distribution | Optional descriptor, version mapping, immutable artifact URLs, CDN, 304/failure behavior | APV-03, APV-05, APV-12 | W1, W2, W4 |
| **W4** | Android policy verification | Fetcher, strict parser, signature/digest/version verification, two-slot installer, LKG, state evidence | APV-03, APV-06, APV-07, APV-13, APV-16 | W2, W3, W5 |
| **W5** | DNS enforcement | Exact/suffix matcher, category isolation, synthetic NXDOMAIN, UDP/TCP, IPv4/IPv6, block/forward states | APV-04, APV-13, APV-14, APV-15, APV-16 | W4, W6 |
| **W6** | Accountability integration | Authorized M7 scope, contact consent UI, server-derived notifications, honest email status, withdrawal | M7-AUTH-01, event/storage decisions, APV-16 | W4, W5, W7 |
| **W7** | Physical-device and reliability | Device matrix, OEM lifecycle, reboot, handover, Doze, battery, accessibility, rollback evidence | W4/W5 build, APV-16 copy | W6, W8, W9 |
| **W8** | Production backend and operations | TLS endpoint, secrets, PostgreSQL/Redis/SMTP, migration execution, backups, monitoring, incident runbooks | APV-08/09/10/11/12, M7 authorization | W7, W9 |
| **W9** | Privacy, legal, and store | Source clearance, attribution, privacy policy, data safety, VPN disclosure, content rating, account deletion | APV-01/17/19, APV-02, legal review | W1–W8 |
| **W10** | Closed beta | Signed beta candidate, small cohort, telemetry-free feedback, rollback build | All prior gates | W11 |
| **W11** | Google Play release | Store listing, data-safety/privacy disclosure, staged rollout, support and incident readiness | W10 and all prior gates | None; final gate |

---

## 3. Stage sequence

### Stage 0 — Decision closure and evidence

**Current state:** Phase 0 decision package complete; 0 approvals.

Required:

- Product owner records decisions PO-01..PO-09 where authorized.
- Legal delivers written source/attribution answers.
- Security/operations records HSM, rotation, compromise, parser, time, and release authority.
- Engineering owner resolves `M7-AUTH-01`, `M7-RESP-01`, and `M7-DOC-01`.
- Store/privacy identifies age, VPN, data-safety, and account-deletion requirements.

**Exit:** exact written scopes exist; no APV is marked approved by a document or code.

### Stage 1 — Synthetic signed-policy vertical slice

**Recommended first implementation milestone: M5.4.**

Use synthetic test domains and test keys only. No real blocklist, production key, public CDN, production data, or release build.

Build:

```text
synthetic source fixture
  → GRDPOL1 manifest + ZIP
  → test signature/keyring
  → backend descriptor fixture
  → Android verify/install
  → exact/suffix/category matcher
  → NXDOMAIN over IPv4/IPv6 UDP/TCP
  → state evidence gate
```

**Entry approvals:** APV-03, APV-13, APV-14, APV-16. APV-18 is recommended for documentation clarity. No source legal clearance is needed because no real source data is used; no production signing approval is needed because no production key is created.

**Exit evidence:** signature/digest/version rejection corpus; PA/RV/DN/ST focused tests; atomic install; no false `PROTECTED`; no query logging. This proves the contract before legal or HSM procurement delays.

### Stage 2 — Source-backed artifact and production signing

Parallel after Stage 1 contracts and legal clearance:

- Build the approved source BOM and exact digest.
- Generate category-separated shards and signed artifacts.
- Select/configure HSM custody, ceremony, current/next keys.
- Publish to an approved immutable CDN.
- Implement descriptor/version mapping and withdrawal.
- Record attribution and provenance.

**Entry approvals:** APV-01, APV-03, APV-04, APV-05, APV-08, APV-09, APV-12, APV-17, APV-19.

**Exit:** a signed artifact for one approved category can be fetched by a test client without identity leakage, verified, installed, and rolled back. No production user traffic yet.

### Stage 3 — Android policy-backed enforcement

- Implement fetcher, parser, keyring, installer, LKG, time evidence, matcher, and DNS block response.
- Wire state evidence to the five-state evaluator.
- Implement category-scoped UI and limitations.
- Keep `PROTECTED` unreachable until all evidence is live.
- Integrate policy freshness, expiry, rollback, and offline behavior.

**Entry approvals:** APV-03, APV-05, APV-06, APV-07, APV-13, APV-14, APV-15, APV-16.

**Exit:** all CF and PS criteria pass on emulators and at least one physical device; no blocking claim from a download or heartbeat.

### Stage 4 — Accountability and production backend

- Resolve M7 authorization and responsibility.
- Implement only the authorized contact/notification scope.
- Wire consent, permission, pause, and withdrawal.
- Implement/verify honest email status and suppression.
- Prepare production DB/Redis/SMTP/TLS/migrations/backups/monitoring.
- Implement account deletion if required by store policy.

**Entry:** `M7-AUTH-01` and the exact event/storage/retention decisions; APV-08/09/10/11/12 for production operations.

**Exit:** accountability criteria pass for the authorized scope; no M7 code is described as approved merely because it exists.

### Stage 5 — Physical-device and release hardening

- Two-OEM physical matrix, API 26–28 and API 33–35.
- Reboot, force-stop, process death, VPN revoke, permission denial.
- Wi-Fi/mobile/IPv6-only/NAT64 handover.
- Doze/background cadence and battery/latency measurement.
- TalkBack, switch access, 320 dp, 200% font.
- Rollback, key-compromise tabletop, and support runbook.
- Final log/storage scan for domains, tokens, emails, and signatures.

**Exit:** RL-01..RL-09 pass with recorded evidence; no false claims.

### Stage 6 — Closed beta (W10)

- Signed release candidate with a distinct beta track.
- Test accounts and synthetic contacts only; no production user data.
- Small cohort with explicit disclosure of limitations.
- No analytics/PII collection without privacy approval.
- Daily triage of state, crash, battery, and support reports.
- Exit criteria: no P0/P1 security or false-protection defect; crash-free target met; accessibility blockers closed; rollback build proven.

### Stage 7 — Google Play release (W11)

- Store listing with exact approved claims and limitations.
- Data-safety declaration, privacy policy, VPN disclosure, content rating.
- Account deletion path if the app creates accounts.
- Target API, signing, staged rollout, rollback plan.
- Support and incident contacts.
- No launch until all gates have written evidence.

---

## 4. Parallel lanes

### Lane A — Legal and source (W1/W9)

Starts immediately with authorized humans. No download or artifact generation until APV-01 permits it. Can run alongside synthetic engineering and HSM procurement.

### Lane B — Contract and synthetic engineering (W2/W3/W4/W5 partial)

After APV-03/13/14/16, build the synthetic vertical slice. This is the best use of engineering time while source legal review is unresolved. It must not use real blocklist data or production keys.

### Lane C — Signing and hosting (W2/W3/W8)

After APV-08/09/12, select custody and host, run a test ceremony, and prove signing/withdrawal. Can proceed while Android UI work is in progress.

### Lane D — Accountability (W6)

Can proceed only after M7 authorization and the event/storage/retention decisions. Do not treat the existing backend code as permission. Android contact UI should not claim live email delivery before the backend and web pages are ready.

### Lane E — Store, privacy, and device estate (W7/W9)

Physical device acquisition, accessibility testing, privacy policy, data safety, account deletion, VPN disclosure, and store account access can start now; none requires filtering code. They do require human owners.

---

## 5. Critical path

```text
Owner/APV decisions
  ├─ source legal ──→ source BOM/digest ──→ per-category approval ──┐
  ├─ descriptor/version ──→ parser/install ──→ state ──→ DNS ───────┤
  └─ HSM/hosting ──→ production signing ──→ artifact publication ───┤
                                                                    ▼
                                                         Android enforcement
                                                                    │
                                      physical/reliability ◄─────────┤
                                                                    │
                                      accountability ◄───────────────┤
                                                                    ▼
                                                          closed beta → Play
```

The critical path is **legal source clearance + production signing + Android enforcement**. Synthetic engineering can de-risk the contract but cannot replace any of those three.

---

## 6. Current blockers

| Blocker | Effect | Decision/evidence needed |
|---|---|---|
| No approved source | No real domain filtering | APV-01, APV-17, APV-19 |
| No descriptor/artifact contract | Backend cannot deliver policy | APV-03 |
| No approved parser/install | Client cannot safely consume artifact | APV-13 |
| No approved DNS/state semantics | No truthful block/`PROTECTED` claim | APV-14, APV-15, APV-16 |
| No production signing/custody | No trusted production artifact | APV-08, APV-09, APV-10 |
| No emergency release authority | No recovery commitment | APV-11 |
| No approved host/CDN | No production distribution | APV-12 |
| M7 unauthorized | Accountability cannot launch as approved | `M7-AUTH-01`; responsibility assignment |
| No physical-device evidence | Emulator success is insufficient | W7 |
| No account deletion / token web pages | Store and invitation flows incomplete | Separate authorized backend/web work |
| No production deployment | No real environment, TLS, SMTP, backups | W8 |

---

## 7. First implementation milestone

**M5.4 — Synthetic Signed-Policy Vertical Slice.**

Why this first:

- It tests the riskiest contract boundary: Android parser/verifier versus backend descriptor and signed bytes.
- It can use synthetic domains and test keys, so it does not require source legal clearance or production HSM custody.
- It produces reusable conformance vectors for later source-backed artifacts.
- It prevents “build the UI first and hope the policy path works” sequencing.
- It keeps the launch honest: a passing synthetic slice is evidence of contract behavior, not a filtering launch.

**Not authorized yet.** Required approvals: APV-03, APV-13, APV-14, APV-16; recommended APV-18. No production key, real blocklist, public host, schema migration, or release is part of M5.4.

---

## 8. Release readiness statement

**Current:** `NOT READY`.
**Decision package:** complete.
**Approvals:** 0 of 19.
**Runtime filtering:** not implemented.
**Production backend:** not deployed.
**Physical-device evidence:** not present.
**Earliest safe next step:** product-owner review and written technical approvals for the synthetic slice, while legal and security work proceeds in parallel.
