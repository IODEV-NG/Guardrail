# Android M6 Phase 2.2 — Owner Decision Register

**Status:** **19 OF 19 M5.3 APPROVALS AWAITING — NO WRITTEN DECISION EVIDENCE RECEIVED**
**Date:** 2026-11-21
**Scope:** Decision coordination and documentation only. No implementation, approval, authorization, or status change is made by this register.
**Authoritative approval source:** [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md)
**Related records:** [Event decisions](M6-phase2.2-event-decision-records.md) · [Policy gates](M6-phase2.2-policy-approval-gates.md) · [M7 authorization](M6-phase2.2-M7-authorization-record.md) · [Readiness](M6-phase2.2-readiness-assessment.md)

---

## 1. Purpose and evidence rule

This register gives authorized human owners a complete, separate decision record for every outstanding item. It reconciles the 19 M5.3 approval aliases and the separate event, retention, documentation, and M7 authorization decisions.

A decision enters `APPROVED`, `APPROVED WITH CONDITIONS`, `REJECTED`, or `DEFERRED` only when a durable written record establishes:

1. the exact decision and decision ID;
2. the identity and role of the authorized approver;
3. an explicit approval, rejection, conditional approval, or deferral;
4. the decision date;
5. the exact scope, limitations, and conditions;
6. a stable evidence location.

No such record exists in the repository for any item. A recommendation, proposed wording, meeting, code, test, commit, or agent summary is not approval. The coding agent has not contacted any owner and has not fabricated a name, date, signature, or response.

---

## 2. Reconciled baseline

| Measure | Verified result |
|---|---:|
| M5.3 approval records | 19 |
| Records `AWAITING` | **19** |
| Records `APPROVED` | 0 |
| Records `APPROVED WITH CONDITIONS` | 0 |
| Records `REJECTED` | 0 |
| Records `DEFERRED` | 0 |
| Written approval/rejection evidence | 0 |
| Confirmed request deliveries | 0 |
| Named authorized individuals | 0 |
| Decision dates supplied | 0 |
| Conditions supplied | 0 |

**Alias rule:** `APV-nn` = `M5.3-APV-nn` = `M5.2-APR-nn`. The alias does not create an additional decision.

The register does not infer delivery from preparation. The M5.3 documents record that requests were prepared; they do not record that an authorized recipient received them.

---

## 3. Status vocabulary

| Status | Meaning |
|---|---|
| `AWAITING` | No authorized written decision is recorded. |
| `APPROVED` | The authorized role approved the exact scope in writing with evidence. |
| `APPROVED WITH CONDITIONS` | The authorized role approved a defined scope subject to written, attributable conditions. |
| `REJECTED` | The authorized role declined the requested decision or scope. |
| `DEFERRED` | The authorized role explicitly postponed the decision. Deferral is not approval. |

`OPEN` is used only for Q-6 retention, which is a separate product/legal decision, not an M5.3 APV. `UNASSIGNED` means the accountable human has not been established.

---

## 4. Policy source, category, and distribution approvals

### 4.1 Group 1 — Policy sources, licensing, attribution, and categories

| ID / status | Exact decision and available options | Accountable owner; required reviewers | Technical consequences | Security / privacy / legal / product consequences | Dependent implementation | Required evidence | Date / conditions / evidence location |
|---|---|---|---|---|---|---|---|
| `M5.3-APV-01` — `AWAITING` | Approve specific sources and commercial redistribution of transformed, signed artifacts under GPL/CC/MPL and upstream terms. **Options:** approve a pinned per-source BOM; approve a subset with conditions; reject all sources; defer. | **Legal Counsel** accountable; Privacy Lead required. | Enables or blocks source BOM, artifact generation, category content, and filtering. No approved source means no real policy. | Legal: exact rights, derivative/compilation analysis, source offer. Privacy: source provenance and redistribution. Product: no source means pass-through only. | Source BOM, artifact build, `APV-17`, `APV-19`, category activation, policy `PROTECTED`. | Written legal memo; exact source revision/BOM; generated-file SHA-256 and size; licence texts; transformation record; attribution/source-offer decision. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-legal-review-request.md`](M5.3-legal-review-request.md); status row in the authoritative register. |
| `M5.3-APV-04` — `AWAITING` | Approve category names, definitions, defaults, flag mappings, `adult_ads`, `known_proxies`, and Safe Search/YouTube scope. **Options:** approve the proposed five-category set with adult-ads/proxies unavailable; omit categories; defer unsupported controls; reject. | **Product Owner** accountable; Backend Architect and Security Lead required. | Defines matcher categories, capability reporting, backend flags, and UI coverage. Unsupported flags cannot be enforced by DNS. | Legal: category definitions must match approved sources. Privacy: category visibility can reveal intent. Product: claims must disclose gaps and must not imply complete blocking. | Category matrix, matcher, capability fields, category UI, `APV-02`, `APV-19`, policy `PROTECTED`. | Category matrix; exact source-to-category mapping; capability-field proposal; unsupported-flag and Safe Search/YouTube copy; default-state approval. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) §3–§5. |
| `M5.3-APV-17` — `AWAITING` | Approve exact source attribution text, placement, change indication, licence links, and source-offer plan. **Options:** per-source notices plus About/Licenses; minimal legally sufficient notice; no source naming; defer. | **Legal Counsel** accountable; Brand Owner required. | Defines attribution UI and artifact notice metadata. No source may be named or displayed before approval. | Legal: CC BY-SA/MPL/GPL obligations and source offers. Brand: approved copy only; no implied endorsement. Product: attribution must survive offline use. | Attribution UI, artifact notices, source distribution, release. | Approved text per source; placement/mockups; licence-link targets; change indication; source-offer plan; logo permission if any. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-legal-review-request.md`](M5.3-legal-review-request.md) §4. |
| `M5.3-APV-19` — `AWAITING` | Approve each category against an exact generated-file digest, version, size, and approved source BOM. **Options:** approve named categories and digests; reject one or more categories; defer until `APV-01`/`APV-17` close. | **Legal Counsel** accountable; Product Owner and Security Lead required. | Enables a specific signed artifact and category set. A general source approval does not satisfy this per-release gate. | Legal: exact rights attach to the named output. Privacy: category scope is explicit. Product: only approved categories can be shown as covered. | Signed artifact, category enablement, filtering, policy `PROTECTED`, release. | Signed per-category decision naming digest, size, version, transformation, BOM, attribution, and any conditions. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-legal-review-request.md`](M5.3-legal-review-request.md) §5. |

### 4.2 Group 2 — Policy artifact and backend distribution contract

| ID / status | Exact decision and available options | Accountable owner; required reviewers | Technical consequences | Security / privacy / legal / product consequences | Dependent implementation | Required evidence | Date / conditions / evidence location |
|---|---|---|---|---|---|---|---|
| `M5.3-APV-03` — `AWAITING` | Approve an optional artifact descriptor, exact schema, three-way version model, per-device/shared mapping, and 304 behavior. **Options:** Model A per-device containers with shared shards; Model B shared artifacts with mapping; Model C global alignment; reject descriptor; defer. | **Backend Architect** accountable; Product Owner and Security Lead required. | Model A preserves version equality and is recommended. B needs a contract amendment. C conflicts with per-device policy. Descriptor requires backend/API and possibly schema/migration work only after separate authorization. | Security: descriptor must bind digest, key, version, categories. Privacy: no device ID in artifact URLs or logs. Product: flags alone never prove artifact-backed protection. | Descriptor parsing, fetcher, version alignment, backend distribution, client activation, `APV-05`–`APV-07`. | Contract diff; exact descriptor schema and version mapping; `DT-01..DT-28`; migration-impact review; 304 and malformed/absent behavior; rollback plan. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-backend-decision-brief.md`](M5.3-backend-decision-brief.md). |

### 4.3 Group 3 — Trust, signing, operations, hosting, and incident response

| ID / status | Exact decision and available options | Accountable owner; required reviewers | Technical consequences | Security / privacy / legal / product consequences | Dependent implementation | Required evidence | Date / conditions / evidence location |
|---|---|---|---|---|---|---|---|
| `M5.3-APV-05` — `AWAITING` | Approve 7-day target / 14-day maximum freshness and backend publication cadence. **Options:** 7/14 days; owner-specified cadence with hard expiry; defer. | **Product Owner** accountable; Backend Architect and Security Lead required. | Defines expiry, update scheduling, warning states, LKG behavior, and `PROTECTED` eligibility. | Security: stale data cannot be called fresh. Product: missed publication degrades honestly. Operations: staffing and holiday coverage must be real. | Expiry, scheduling, LKG, state evaluation, `PROTECTED`. | Named publication owner/backup; monitoring/alerts; holiday plan; `CT-01..CT-30`; UI states. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §5. |
| `M5.3-APV-06` — `AWAITING` | Accept bounded first-install TOFU and its disclosure. **Options:** bounded 24-hour TOFU with all checks; stricter anchor with no bounded TOFU; defer. | **Security Lead** accountable; Product Owner required. | First install can accept a bounded clock only when signature, digest, schema, version, category, and parser checks pass. | Security: wrong clock can misclassify expiry. Product: limitation must be disclosed. No `PROTECTED` on first install without approved trust evidence. | First-install activation, clock model, user copy, policy `PROTECTED`. | Threat-model acceptance; exact bounds; disclosure copy; `CT-14..CT-16`; rollback evidence. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §3. |
| `M5.3-APV-07` — `AWAITING` | Approve persisted wall floor, `elapsedRealtime`, boot marker, skew, rollback, and offline behavior. **Options:** approve the proposed model; require a separately approved trusted-time source; reject/defer. | **Security Lead** accountable; Android Tech Lead required. | Defines expiry evaluation after reboot, manual clock changes, and offline use. The backend time may not extend expiry. | Security: rollback/corruption must produce untrusted time, not protection. Privacy: no new time telemetry. Product: first install and offline states depend on this. | Clock/expiry, first install, state, `PROTECTED`, policy acknowledgement. | Clock threat model; `CT-08/12/17/29/30`; API 26/35 and device matrix; exact skew behavior. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §4. |
| `M5.3-APV-08` — `AWAITING` | Approve HSM/offline custody, two-person control, backup, and restore. **Options:** managed HSM/KMS; on-premises HSM; offline signing workstation; software key (not recommended); defer. | **Security Lead** accountable; Operations Owner required. | Selects production signing environment and recovery path. No key may be created before approval. | Security: compromise can sign arbitrary artifacts. Operations: custodian roster and restore drills. Privacy: signing logs must not contain secrets. | Production signing, keyring, trusted artifacts, release. | Vendor/region assessment; ceremony script; custodian roster; access matrix; backup/restore test; break-glass process. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §6. |
| `M5.3-APV-09` — `AWAITING` | Approve current/next key overlap, rotation cadence, release integration, and supported-version tail. **Options:** at least 90 days or one release tail + 14 days; shorter overlap with explicit risk acceptance; app-update-only rotation; defer. | **Security Lead** accountable; Release Owner required. | Defines embedded current/next key lifecycle and rotation. Unknown keys fail closed. | Security: insufficient overlap causes valid clients to lose trust. Operations: release calendar and emergency rotation. Product: long-lived clients may be cut off. | Keyring lifecycle, signing operations, release. | Release calendar; `KT-05..KT-13`; supported-version policy; authority for normal/emergency rotation. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §7. |
| `M5.3-APV-10` — `AWAITING` | Approve emergency key-compromise response, including app-update-only revocation. **Options:** pre-embedded next key plus app update; stop publication; remote revocation design (not recommended without a new trust design); defer. | **Security Lead** accountable; Engineering Leadership required. | Defines containment, artifact withdrawal, key removal, and recovery. No unauthenticated remote revocation file is approved. | Security: compromised key invalidates artifact trust. Legal/Privacy: notification duties. Product: user notice must not expose exploit detail. | Production signing readiness, incident response, recovery release. | Incident runbook; tabletop; key-status design; communications plan; evidence retention; containment criteria. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §8. |
| `M5.3-APV-11` — `AWAITING` | Name emergency release authority and approve the response-time commitment. **Options:** proposed CTO/Security/Release roles with 24-hour containment decision and 7-day store submission; alternate SLA; defer. | **CTO** accountable; Security Lead and Release Owner required. | Defines who declares and executes an emergency app/artifact release. | Security: incident command and rollback. Legal/Privacy: external communications. Product: user-facing claims. Operations: on-call and store access. | Emergency release, production launch, incident recovery. | Named roles/deputies; on-call roster; authority matrix; store-account access evidence; rollback build; accepted SLA. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §9. |
| `M5.3-APV-12` — `AWAITING` | Approve artifact hosting, CDN privacy, cache retention, log minimization, and takedown ownership. **Options:** public HTTPS CDN with immutable content-addressed paths and minimized logs; private/authenticated host requiring client changes; self-hosted distribution; reject/defer. | **Infrastructure Owner** accountable; Privacy Lead and Legal Counsel required. | Defines artifact URL, fetch path, cache behavior, and takedown. No host exists today. | Privacy: no cookies, device IDs, or long-lived IP logs. Security: TLS, WAF/DDoS, immediate withdrawal. Legal: processor terms and takedown. | Fetcher, CDN, artifact publication, distribution, `PROTECTED`. | Hosting/region design; log schema/retention; cache policy; WAF/DDoS plan; takedown runbook; `DT-16..DT-24`; privacy terms. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §10. |
| `M5.3-APV-13` — `AWAITING` | Approve parser, restricted JCS, ZIP, installation, resource limits, fuzz criteria, and recovery. **Options:** approve proposed format and limits; tighten limits after measurement; alternate format requiring redesign; reject/defer. | **Security Lead** accountable; Android Tech Lead required. | Defines the only safe way to parse and install signed bytes. No parser may be written against an unapproved format. | Security: malformed input, ZIP bombs, partial install, and corruption are primary risks. Privacy: parser must not log untrusted content. Product: install failure must be honest. | Parser, manifest verifier, installer, LKG, crash recovery. | Wire format/version; exact limits; `PA-01..PA-40`; fuzz plan; crash/atomicity harness; low-storage and process-death behavior. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §11. |

### 4.4 Group 7 — Documentation governance

| ID / status | Exact decision and available options | Accountable owner; required reviewers | Technical consequences | Security / privacy / legal / product consequences | Dependent implementation | Required evidence | Date / conditions / evidence location |
|---|---|---|---|---|---|---|---|
| `M5.3-APV-18` — `AWAITING` | Authorize non-destructive historical notices on superseded M5 statements, or another exact reconciliation. **Options:** add notices pointing to M5.1/M5.2; archive with a pointer; no change; defer. | **Engineering Owner** accountable. | Removes conflicting implementation guidance without rewriting history or the original specification. | Governance: prevents engineers following superseded allowlist/expiry/install/DNS text. No runtime or legal effect. | Documentation hygiene; implementation planning clarity. | Exact supersession list; exact notice text; diff review; owner sign-off. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-MILESTONE-REVIEW.md`](M5.3-MILESTONE-REVIEW.md) §3. |

### 4.5 Group 8 — Product behavior, UI claims, and protection-state semantics

| ID / status | Exact decision and available options | Accountable owner; required reviewers | Technical consequences | Security / privacy / legal / product consequences | Dependent implementation | Required evidence | Date / conditions / evidence location |
|---|---|---|---|---|---|---|---|
| `M5.3-APV-02` — `AWAITING` | Decide adult-content default, opt-in, age/store review, and disclosure. **Options:** off by default with explicit opt-in (recommended); on by default; guardian/profile control (not designed); unavailable; defer. | **Product Owner** accountable; Legal and Store Compliance required. | Enables or disables adult category, consent UI, and any claim depending on `adult_content`. | Legal: age/store review. Privacy: adult interest disclosure. Product: no child-safety or complete-blocking claim. | Adult category, onboarding, UI, policy scope. | Store-policy review; age-gate decision; consent copy; category limitations; default-state approval. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) §2. |
| `M5.3-APV-14` — `AWAITING` | Approve NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA-only, and qtype handling. **Options:** approve proposed boundaries; expand qtype/DoH behavior with a new design; reject/defer. | **Product Owner** accountable; Security Lead and Android Tech Lead required. | Defines DNS block responses, resolver compatibility, and enforcement path. No DNS behavior change is authorized. | Security: synthetic NXDOMAIN and EDNS handling can break resolvers. Privacy: no query logging. Product: coverage and bypass disclosures. | DNS enforcement, resolver behavior, policy claims. | `DN-01..DN-30`; resolver/device matrix; DoH/DoT/private-DNS behavior; limitations copy. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-security-operations-review.md`](M5.3-security-operations-review.md) §12. |
| `M5.3-APV-15` — `AWAITING` | Approve CNAME/non-A/AAAA deferral and disclosed bypass limitations. **Options:** defer and disclose; expand coverage with new parser/DNS design; reject/defer. | **Product Owner** accountable; Security Lead required. | Keeps CNAME and other qtypes out of scope, or requires a larger DNS design. | Security: CNAME cloaking and custom resolvers are real bypasses. Product: must not claim complete coverage. | Coverage UI, help copy, DNS scope, release claims. | Bypass analysis; exact UI/help copy; future design trigger; support expectations. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) §7. |
| `M5.3-APV-16` — `AWAITING` | Approve five-state evidence model, reason vocabulary, precedence, scoped UI copy, and accessibility treatment. **Options:** approve proposed five states and conservative copy; alternative copy with same evidence; defer. | **Product Owner** accountable; Design Lead, Android Tech Lead, and Security Lead required. | Controls `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, and `OFFLINE_OR_UNREACHABLE` presentation. | Security: `PROTECTED` requires live enforcement plus valid policy/time evidence. Privacy: status must not reveal browsing. Product: no universal-protection or antivirus claim; accessible text plus icon. | Policy state, UI, heartbeat claims, `PROTECTED`. | `ST-01..ST-24`; state matrix; reason list; copy review; accessibility check. | No decision date supplied. No conditions recorded. No evidence artifact; request in [`M5.3-product-design-decisions.md`](M5.3-product-design-decisions.md) §6–§7. |

---

## 5. Separate event, retention, documentation, and M7 decisions

These are **not** additional M5.3 policy approvals and do not change the 19-item count. They are tracked here so no outstanding decision is hidden.

| ID | Decision | Accountable owner | Options / current proposal | Status | Evidence location |
|---|---|---|---|---|---|
| `EVT-TS-01` | Event timestamp and offline-delivery semantics. | Product Owner + Backend Architect + Security Lead + Android Tech Lead | A strict ±120 s (recommended); B wider v1 window; C versioned v2 occurrence/reporting; D local-only. | `AWAITING` | [Event decision records](M6-phase2.2-event-decision-records.md) §2 |
| `EVT-Q-01` | Whether Android implements a durable event queue and which storage mechanism. | Android Tech Lead + Security Lead | Room (preferred, gated); framework SQLite (fallback); SharedPreferences (rejected). | `AWAITING` | [Event decision records](M6-phase2.2-event-decision-records.md) §3 |
| `EVT-DEP-01` | Dependency approval for Room or any queue library. | Android Tech Lead + Security Lead | Approve exact Room artifacts; deny and use framework SQLite; defer. | `AWAITING` | [Event decision records](M6-phase2.2-event-decision-records.md) §3.2 |
| `EVT-STO-01` | App-private no-backup storage and queue data minimization. | Privacy Lead + Android Tech Lead | `noBackupFilesDir`, no backup/transfer, no export; alternative requires privacy review. | `AWAITING` | [Event decision records](M6-phase2.2-event-decision-records.md) §3.3 |
| `EVT-ENC-01` | Encryption model for the queue. | Security Lead + Privacy Lead + Android Tech Lead | Android file-based encryption (proposed); SQLCipher with separate dependency/key design; deny queue. | `AWAITING` | [Event decision records](M6-phase2.2-event-decision-records.md) §3.3 |
| `Q-6` | Event and notification retention, including queue/server cleanup. | Product Owner + Legal Counsel + Privacy Lead | Bounded retention; explicit bounded interim policy; deny cleanup. | **`OPEN`** | [Event decision records](M6-phase2.2-event-decision-records.md) §5 |
| `M7-AUTH-01` | Whether existing backend M7 code and migrations are formally authorized. | Engineering Owner | Record retrospective authorization with exact scope; authorize prospectively; direct remediation; retain unauthorized status. | `AWAITING` | [M7 authorization record](M6-phase2.2-M7-authorization-record.md) §2 |
| `M7-RESP-01` | Who accepts responsibility for the plan/code discrepancy. | Engineering Owner | Name an accountable owner and remediation plan; assign to CTO/Security; no owner. | **`UNASSIGNED`** | [M7 authorization record](M6-phase2.2-M7-authorization-record.md) §3 |
| `M7-DOC-01` | Whether to authorize a documentation-only reconciliation. | Engineering Owner | Factual corrections only; all corrections except authorization status; full reconciliation; defer. | `AWAITING` | [M7 authorization record](M6-phase2.2-M7-authorization-record.md) §5 |

---

## 6. Evidence intake record

| Evidence received | Count | Disposition |
|---|---:|---|
| Complete written approvals | 0 | None recorded. |
| Complete written conditional approvals | 0 | None recorded. |
| Complete written rejections | 0 | None recorded. |
| Complete written deferrals | 0 | None recorded. |
| Incomplete submissions | 0 | No submission exists to classify as `EVIDENCE_INCOMPLETE`. |
| Confirmed deliveries | 0 | No delivery receipt or recipient acknowledgement is recorded. |

No decision date, approver identity, signature, condition, or evidence reference has been supplied. The register therefore leaves every APV at `AWAITING` and Q-6 at `OPEN`.

---

## 7. Counts and current gate state

| Measure | Count |
|---|---:|
| Distinct M5.2/M5.3 decisions | 19 |
| `AWAITING` | **19** |
| `APPROVED` | 0 |
| `APPROVED WITH CONDITIONS` | 0 |
| `REJECTED` | 0 |
| `DEFERRED` | 0 |
| Event/timestamp decisions awaiting | 1 |
| Queue, dependency, storage, encryption decisions awaiting | 4 |
| Retention decisions open | 1 |
| M7 authorization/reconciliation decisions awaiting or unassigned | 3 |
| Policy implementation gates closed | 0 |

**No approval is inferred from the existence of this register, a Phase 2.1 proposal, backend code, tests, or a recommendation.**

---

## 8. Verdict

**OWNER DECISION BASELINE: 19/19 `AWAITING`, 0 WRITTEN DECISIONS, 0 GATES CLOSED.**

The register is ready for authorized human review and evidence intake. It is not an approval record and does not authorize Android or backend implementation, policy sources, artifacts, keys, hosting, event storage, M7, or release.
