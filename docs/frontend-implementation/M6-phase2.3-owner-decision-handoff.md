# Android M6 Phase 2.3 — Owner Decision Handoff

**Status:** **READY FOR AUTHORIZED HUMAN REVIEW — 19/19 APVs `AWAITING`; NO DECISION RECEIVED**
**Date:** 2026-11-21
**Purpose:** One concise packet for the human owners of the remaining Android M6 decisions.
**Rule:** This packet asks questions. It does not answer them, contact owners, or record approval.

---

## 1. How to use this packet

For each decision, the owner should return a durable written record containing:

1. the exact decision ID;
2. the selected option, or an explicit rejection/deferral;
3. the authorized approver's name and role;
4. the decision date;
5. the exact scope, limits, and conditions;
6. a stable evidence location.

A verbal recommendation, meeting note without the above, code, test, or this packet is **not** approval. A response missing any required element is `EVIDENCE_INCOMPLETE` and does not close the gate.

**Current baseline:** 19 APVs `AWAITING`; 0 approved; 0 conditional; 0 rejected; 0 deferred; 0 confirmed deliveries. `Q-6` is `OPEN`. M7 authorization is not established; responsibility is unassigned.

---

## 2. Policy approvals — all 19 APV questions

Owner notation: **A** = accountable owner; **R** = required reviewer(s). Recommendations are engineering recommendations only, not owner decisions.

### 2.1 Source, legal, attribution, and category decisions

| ID / owner | Exact question | Choices | Engineering recommendation | Evidence required / dependent work |
|---|---|---|---|---|
| **APV-01** · `AWAITING`<br>A: Legal Counsel<br>R: Privacy Lead | May Guardrail use the named source revisions and commercially redistribute transformed, signed artifacts under their GPL/CC/MPL and upstream terms? | Pin a per-source BOM; approve a subset with conditions; reject all sources; defer. | Approve only a pinned per-source BOM with written obligations; no blanket “open source” approval. | Legal memo; exact revisions/BOM; generated-file digest/size; licence texts; transformation record; source-offer decision. **Blocks:** source BOM, artifact build, category activation, `APV-17`/`APV-19`. |
| **APV-17** · `AWAITING`<br>A: Legal Counsel<br>R: Brand Owner | What exact source attribution text, placement, change indication, licence links, and source-offer plan are approved? | Per-source notices plus About/Licenses; minimal legally sufficient notice; no source naming; defer. | Per-source notices plus About/Licenses, with approved copy and links. | Approved text per source; placement/mockups; licence-link targets; change indication; source-offer plan; logo permission if any. **Blocks:** attribution UI, artifact notices, source distribution. |
| **APV-19** · `AWAITING`<br>A: Legal Counsel<br>R: Product Owner + Security Lead | Is each named category approved against this exact generated-file digest, version, size, and source BOM? | Approve named categories/digests; reject specific categories; defer until `APV-01`/`APV-17` close. | Approve only named digests and categories; no general or future-revision approval. | Signed per-category decision naming digest, size, version, transformation, BOM, attribution, conditions. **Blocks:** signed artifact, category enablement, filtering, release. |
| **APV-04** · `AWAITING`<br>A: Product Owner<br>R: Backend Architect + Security Lead | Are these category names, definitions, defaults, flag mappings, `adult_ads`, `known_proxies`, and Safe Search/YouTube scope approved? | Approve the five-category set with unsupported flags unavailable; omit categories; defer unsupported controls; reject. | Approve the proposed five-category set only where DNS can enforce it; mark unsupported flags and Safe Search/YouTube as unavailable. | Category matrix; exact source-to-category mapping; capability fields; unsupported-flag copy; default-state approval. **Blocks:** matcher, capability UI, category claims. |
| **APV-02** · `AWAITING`<br>A: Product Owner<br>R: Legal Counsel + Store Compliance | What is the adult-content default, opt-in, age/store review, and disclosure? | Off by default with explicit opt-in; on by default; guardian/profile control; unavailable; defer. | Off by default with explicit opt-in and approved age/store disclosure. | Store-policy review; age-gate decision; consent copy; category limitations; default-state approval. **Blocks:** adult category, onboarding, consent UI. |
| **APV-18** · `AWAITING`<br>A: Engineering Owner | Should superseded M5 statements receive non-destructive historical notices, or another exact reconciliation? | Add notices pointing to M5.1/M5.2; archive with pointer; no change; defer. | Add non-destructive notices; do not rewrite history or the original specification. | Exact supersession list; exact notice text; diff review; owner sign-off. **Blocks:** documentation clarity only; not filtering. |

### 2.2 Artifact, distribution, freshness, and DNS decisions

| ID / owner | Exact question | Choices | Engineering recommendation | Evidence required / dependent work |
|---|---|---|---|---|
| **APV-03** · `AWAITING`<br>A: Backend Architect<br>R: Product Owner + Security Lead | Is an optional artifact descriptor, exact schema, three-way version model, per-device/shared mapping, and 304 behavior approved? | Model A per-device containers with shared shards; Model B shared artifacts plus mapping; Model C global alignment; reject; defer. | **Model A** preserves version equality and avoids silent per-device drift. | Contract diff; descriptor schema/version mapping; `DT-01..DT-28`; migration-impact review; 304/malformed behavior; rollback. **Blocks:** descriptor, fetcher, backend distribution. |
| **APV-05** · `AWAITING`<br>A: Product Owner<br>R: Backend Architect + Security Lead | Are the 7-day target / 14-day maximum freshness and publication cadence approved? | 7/14 days; owner-specified cadence with hard expiry; defer. | 7-day target, 14-day hard maximum, with named publication backup and monitoring. | Named owner/backup; monitoring/alerts; holiday plan; `CT-01..CT-30`; UI states. **Blocks:** expiry, scheduling, LKG, `PROTECTED`. |
| **APV-06** · `AWAITING`<br>A: Security Lead<br>R: Product Owner | Is bounded first-install TOFU accepted and disclosed? | Bounded 24-hour TOFU with all checks; stricter anchor with no bounded TOFU; defer. | Bounded 24-hour TOFU only after signature, digest, schema, version, category, and parser checks; disclose the limitation. | Threat-model acceptance; exact bounds; disclosure copy; `CT-14..CT-16`; rollback evidence. **Blocks:** first-install activation, `PROTECTED`. |
| **APV-07** · `AWAITING`<br>A: Security Lead<br>R: Android Tech Lead | Are the persisted wall floor, `elapsedRealtime`, boot marker, skew, rollback, and offline time rules approved? | Approve the proposed model; require a separately approved trusted-time source; reject/defer. | Approve the proposed conservative model; backend time may not extend expiry; rollback/corruption yields untrusted time. | Clock threat model; `CT-08/12/17/29/30`; API 26/35 and device matrix; exact skew behavior. **Blocks:** expiry, first install, state, `PROTECTED`. |
| **APV-12** · `AWAITING`<br>A: Infrastructure Owner<br>R: Privacy Lead + Legal Counsel | Is the artifact hosting, CDN privacy, cache retention, log minimization, and takedown model approved? | Public HTTPS CDN with immutable content-addressed paths and minimized logs; private/authenticated host; self-hosted; reject/defer. | Public HTTPS CDN, immutable content-addressed paths, no cookies/device IDs, short IP logs, documented takedown. | Hosting/region design; log schema/retention; cache policy; WAF/DDoS plan; takedown runbook; `DT-16..DT-24`; privacy terms. **Blocks:** fetcher, CDN, publication. |
| **APV-13** · `AWAITING`<br>A: Security Lead<br>R: Android Tech Lead | Are the parser, restricted JCS, ZIP handling, installation, resource limits, fuzz criteria, and recovery model approved? | Approve proposed format and limits; tighten limits after measurement; alternate format; reject/defer. | Approve the proposed format only with strict bounds, atomic install, LKG, fuzz plan, and crash recovery. | Wire format/version; exact limits; `PA-01..PA-40`; fuzz plan; crash/atomicity harness; low-storage/process-death behavior. **Blocks:** parser, installer, LKG, index. |
| **APV-14** · `AWAITING`<br>A: Product Owner<br>R: Security Lead + Android Tech Lead | Are the NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA-only, and qtype boundaries approved? | Approve proposed boundaries; expand qtype/DoH with a new design; reject/defer. | Approve the proposed boundaries; do not expand DoH/DoT or qtype behavior in this milestone. | `DN-01..DN-30`; resolver/device matrix; DoH/DoT/private-DNS behavior; limitations copy. **Blocks:** DNS enforcement, resolver behavior, claims. |
| **APV-15** · `AWAITING`<br>A: Product Owner<br>R: Security Lead | Is CNAME/non-A/AAAA deferral approved with disclosed bypass limitations? | Defer and disclose; expand coverage with a new parser/DNS design; reject/defer. | Defer and disclose; do not claim complete coverage. | Bypass analysis; exact UI/help copy; future design trigger; support expectations. **Blocks:** coverage UI, help copy, release claims. |
| **APV-16** · `AWAITING`<br>A: Product Owner<br>R: Design Lead + Android Tech Lead + Security Lead | Is the five-state evidence model, reason vocabulary, precedence, scoped UI copy, and accessibility treatment approved? | Approve the proposed five states and conservative copy; alternative copy with the same evidence; defer. | Approve the five-state model with conservative copy; `PROTECTED` requires live enforcement plus valid policy/time evidence. | `ST-01..ST-24`; state matrix; reason list; copy review; accessibility check. **Blocks:** policy state, `PROTECTED`, UI claims. |

### 2.3 Signing and operational authority

| ID / owner | Exact question | Choices | Engineering recommendation | Evidence required / dependent work |
|---|---|---|---|---|
| **APV-08** · `AWAITING`<br>A: Security Lead<br>R: Operations Owner | Is the HSM/offline custody, two-person control, backup, and restore model approved? | Managed HSM/KMS; on-premises HSM; offline signing workstation; software key; defer. | Managed HSM/KMS with two-person control, tested backup/restore, and a documented break-glass process. | Vendor/region assessment; ceremony script; custodian roster; access matrix; backup/restore test; break-glass process. **Blocks:** production signing, keyring, trusted artifacts. |
| **APV-09** · `AWAITING`<br>A: Security Lead<br>R: Release Owner | Are current/next key overlap, rotation cadence, release integration, and supported-version tail approved? | At least 90 days or one release tail + 14 days; shorter overlap with risk acceptance; app-update-only rotation; defer. | At least 90 days or one supported release tail + 14 days, whichever is longer. | Release calendar; `KT-05..KT-13`; supported-version policy; normal/emergency rotation authority. **Blocks:** keyring lifecycle, release. |
| **APV-10** · `AWAITING`<br>A: Security Lead<br>R: Engineering Leadership | Is the emergency key-compromise response, including app-update-only revocation, approved? | Pre-embedded next key plus app update; stop publication; remote revocation design; defer. | Pre-embedded next key plus app update; no unauthenticated remote revocation file. | Incident runbook; tabletop; key-status design; communications plan; evidence retention; containment criteria. **Blocks:** production signing readiness, incident recovery. |
| **APV-11** · `AWAITING`<br>A: CTO<br>R: Security Lead + Release Owner | Who is the emergency release authority, and is the response-time commitment approved? | Proposed CTO/Security/Release roles with 24-hour containment decision and 7-day store submission; alternate SLA; defer. | Name the proposed roles and deputies, with a 24-hour containment decision and 7-day store submission target. | Named roles/deputies; on-call roster; authority matrix; store-account access evidence; rollback build; accepted SLA. **Blocks:** emergency/production release. |

---

## 3. Event, storage, and retention decisions

These are separate from the 19 APVs.

| ID / owner | Exact question | Choices | Engineering recommendation | Evidence required / dependent work |
|---|---|---|---|---|
| **EVT-TS-01**<br>A: Product Owner<br>R: Backend Architect + Security Lead + Android Tech Lead | Should an event never successfully submitted remain deliverable after the ±120-second window, and under what signed contract? | **A** strict near-real-time; **B** wider v1 window; **C** versioned v2 occurrence/reporting; **D** local-only. | **A.** Keep ±120 seconds for new events; exact retries of accepted events remain duplicates; never-accepted stale events become `EXPIRED_UNSENT`. | Exact option/limits; affected event types; v1/v2 rules if C; queue expiry; duplicate/conflict/rate-limit behavior; privacy consequence; accepted offline limitation; approver/date. **Blocks:** event DTO/signer, queue expiry, sender, v2 if C. |
| **EVT-Q-01**<br>A: Android Tech Lead<br>R: Security Lead; Privacy Lead | Should Android implement a durable event queue, and may it use Room over SQLite in a dedicated no-backup database? | Room; framework SQLite; SharedPreferences; no queue. | **Room conditionally**; framework SQLite is fallback; SharedPreferences is unsuitable for a multi-row transactional queue. | Exact mechanism; database path; transaction/claim model; migration/corruption tests; capacity; deletion. **Blocks:** queue implementation. |
| **EVT-DEP-01**<br>A: Android Tech Lead<br>R: Security Lead | Are the exact Room artifacts and versions approved? | Approve named Room runtime/compiler/test artifacts; deny Room and use framework SQLite; defer. | No new dependency until the queue is approved; if Room is approved, pin reviewed versions and record removal/rollback. | Artifact coordinates/versions; licence/security review; KSP/compiler compatibility; APK impact; rollback. **Blocks:** Room dependency. |
| **EVT-STO-01**<br>A: Privacy Lead + Android Tech Lead | Is app-private no-backup storage with strict data minimization approved? | `noBackupFilesDir`, backup/device-transfer excluded, no export; alternative requires privacy review. | Approve no-backup app-private storage; no queue data in SharedPreferences or external storage. | Storage path; backup/data-extraction rules; retention; log/crash exclusion; deletion behavior. **Blocks:** database creation. |
| **EVT-ENC-01**<br>A: Security Lead + Privacy Lead + Android Tech Lead | What encryption model protects the queue at rest? | Android file-based encryption; SQLCipher with separate dependency/key/rotation design; deny queue. | File-based encryption first; SQLCipher only with a separate approved dependency, key, rotation, and restore design. | Threat model; at-rest protection; key management; rotation/restore; performance; corruption tests. **Blocks:** queue storage design. |
| **Q-6**<br>A: Product Owner<br>R: Legal Counsel + Privacy Lead | What retention, deletion, and cleanup rules apply to Android queued events, backend events, outbox rows, delivery status, and diagnostics? | Bounded retention; explicit bounded interim policy; deny cleanup. | Adopt a written bounded interim policy; the proposed 7-day queue/diagnostic value is a proposal, not an approval. | Exact retention by data class; deletion triggers; cleanup owner; legal hold; jurisdiction requirements; privacy notice. **Status: `OPEN`.** |

---

## 4. M7 authorization and documentation decisions

| ID / owner | Exact question | Choices | Engineering recommendation | Evidence required / dependent work |
|---|---|---|---|---|
| **M7-AUTH-01**<br>A: Engineering Owner<br>R: Backend Architect + Security Lead; CTO for release | Is the existing backend M7 implementation formally authorized, and for what exact scope? | **A** retrospective authorization with exact scope; **B** prospective authorization; **C** direct remediation; **D** retain unauthorized status. | **B** is the conservative default: treat existing code as an unapproved prototype and authorize only named future scope. Choose A only with contemporaneous evidence. | Exact routes/services/schema/migrations/workers/tests; basis/date; retrospective vs prospective; conditions; migration/deployment status; out-of-scope remediation; explicit “authorization ≠ release.” **Blocks:** Android events, M7 release, migration execution. |
| **M7-RESP-01**<br>A: Engineering Owner | Who accepts responsibility for the gap between the plan's “not authorized” status and the implemented code/migrations? | **A** Engineering Owner accepts and names a remediation owner; **B** CTO/Security accepts governance; **C** joint backend/security review; **D** no owner. | **A.** Engineering Owner accepts accountability and names a remediation owner with a dated plan. | Written acceptance; scope; remediation plan; deadline; authority basis. **Status: `UNASSIGNED`.** |
| **M7-DOC-01**<br>A: Engineering Owner<br>R: Backend Architect + Security Lead; Product/legal for historical label | Does the owner authorize a documentation-only reconciliation of `docs/m7-plan.md` and `docs/api-contracts.md` without authorizing implementation, migration, deployment, release, or Android events? | **A** factual corrections only; **B** factual corrections plus non-authorizing status block; **C** full reconciliation; **D** defer. | **B.** Correct facts and add “code present; authorization not recorded,” without changing the authorization gate. | Exact corrections; exact wording; diff review; owner approval; no source-spec rewrite. **Blocks:** documentation correction only. |

No option above is selected. `M7-AUTH-01` and `M7-DOC-01` remain `AWAITING`; `M7-RESP-01` remains `UNASSIGNED`.

---

## 5. Minimum policy implementation set

The minimum set to begin policy integration is **13 approvals**:

```text
APV-01  source rights and redistribution
APV-03  descriptor / version contract
APV-04  category semantics
APV-05  freshness and publication cadence
APV-06  first-install TOFU
APV-07  trusted-enough time
APV-08  signing custody
APV-09  key rotation
APV-10  compromise response
APV-12  hosting / CDN privacy
APV-13  parser / installer / limits
APV-17  attribution
APV-19  per-category digest approval
```

This is **not** release authorization. Release still requires all 19 APVs, or a narrower release scope explicitly approved in writing. `APV-02`, `APV-11`, `APV-14`–`APV-16`, and `APV-18` remain separately required where their scope applies.

---

## 6. What this packet does not do

- It does not change any APV status, Q-6, or M7 status.
- It does not contact an owner or send a message.
- It does not infer approval from code, tests, prior milestones, or the existence of this packet.
- It does not authorize Android/backend runtime, API, schema, migration, dependency, database, policy artifact, key, CDN, or release work.
- It does not authorize a policy-backed `PROTECTED` claim.
- It does not authorize WorkManager, a boot receiver, an alarm, or automatic reboot restart.

## 7. Verdict

**OWNER HANDOFF: READY FOR HUMAN REVIEW — 19 APVs AWAITING; EVENT DECISIONS AWAITING; Q-6 OPEN; M7 AUTHORIZATION NOT ESTABLISHED.**
