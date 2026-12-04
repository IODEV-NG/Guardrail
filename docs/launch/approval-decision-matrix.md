# Guardrail — Approval Decision Matrix

**Status:** **19 OF 19 APVS AWAITING; 0 APPROVED; NO IMPLEMENTATION AUTHORIZED**
**Date:** 2026-11-23
**Authoritative status source:** [`M5.3-approval-evidence-register.md`](../frontend-implementation/M5.3-approval-evidence-register.md)
**Decision source:** [`M5.2-approval-register.md`](../frontend-implementation/M5.2-approval-register.md)

---

## 1. Reading the matrix

`M5.3-APV-nn` is a tracking alias for `M5.2-APR-nn`. The matrix does not create an approver identity, signature, or approval-evidence record. It may record a dated owner position; that position is not an APV approval and does not change `AWAITING`.

| Class | Meaning |
|---|---|
| **1 — Product-owner** | Product owner may decide the product scope, default, or claim, subject to any named co-approval |
| **2 — Technical-owner** | Engineering owner decides the internal technical/documentation choice |
| **3 — External legal** | Legal counsel and privacy authority must decide; the product owner cannot substitute |
| **4 — Independent security/ops** | Security or operations authority must independently approve |
| **5 — Joint** | Product, technical, legal, security, store, or operational owners must all sign the same exact scope |

**Product-owner authority** below means authority over the product portion, not authority to close the APV alone. No product-owner-only closure exists in this register.

### Workstream keys

| Key | Workstream |
|---|---|
| W1 | Policy source and generator |
| W2 | Signing, keys, and artifact production |
| W3 | Backend descriptor/distribution |
| W4 | Android verification, parser, install, state |
| W5 | DNS enforcement |
| W6 | Accountability integration |
| W7 | Physical-device and reliability testing |
| W8 | Production backend, hosting, and operations |
| W9 | Legal, privacy, store, and attribution |
| W10 | Closed beta |
| W11 | Google Play release |

These workstreams are the implementation milestones. The roadmap stage mapping is: W1/W2/W3 → Stage 2 (source-backed artifact); W4/W5 → Stages 1 and 3 (synthetic slice, then enforced policy); W6/W8 → Stage 4 (accountability and production backend); W7 → Stage 5 (physical/reliability); W9 → Stages 0 and 6 (legal/privacy/store); W10 → Stage 6 (closed beta); W11 → Stage 7 (Play release).

---

## 2. Complete 19-item matrix

| ID | Exact decision required | Status | Class | Product-owner authority | External review required | Dependencies | Recommended decision and rationale | Evidence required | Implementation unlocked |
|---|---|---|---|---|---|---|---|---|---|
| **APV-01** | Approve specific sources and redistribution of a signed, transformed artifact under GPL/CC/MPL and upstream terms. | `AWAITING` | 3 — External legal | No; legal/privacy decision | Legal Counsel + Privacy Lead | None; feeds APV-17 and APV-19 | Keep every source disabled until a complete upstream BOM, exact generated-file digest, and written redistribution decision exist. A repository-level licence is not clearance for compiled upstream entries. | Per-source BOM, exact commit/generated-file SHA-256 and size, licence texts, transformation record, written memo. | W1, W9 |
| **APV-02** | Decide whether adult-content filtering is off by default, on by default, or unavailable, including consent, age, and store review. | `AWAITING` | 5 — Joint | Yes for product default and copy; legal/store co-sign | Legal + Store Compliance | APV-01, APV-17 | Off by default with explicit informed opt-in during onboarding; no age-verification or complete-blocking claim. This avoids imposing a value judgment and keeps the store/privacy case narrower. | Store-policy review, age-gate design or explicit no-age-gate rationale, consent copy, category limitations, UI mockups. | W1, W4, W9 |
| **APV-03** | Approve optional artifact descriptor, descriptor schema, three-way version equality, per-device versus shared artifact model, and 304 behavior. | `AWAITING` | 5 — Joint | Partial; product approves shape, backend/security co-sign. **Owner position recorded 2026-11-23** for the M5.4 synthetic slice only; **joint approval pending** (§2.1). | Independent security review + backend architecture | None; feeds APV-05, APV-12, APV-13 | Model A remains the production recommendation. For M5.4 only, adopt the `GRDPOL1` versioned artifact, signed manifest metadata, hashed category shards, provenance/source fields, and authenticated descriptor; synthetic domains and test keys only. | Contract diff, exact schema, version-state diagram, Model A migration/rollback review, DT-01..DT-28 plan. Owner position recorded; joint approval evidence remains empty. | W2, W3, W4 (M5.4 planning only; execution still gated) |
| **APV-04** | Approve category definitions and flag mappings, including `adult_ads`, `known_proxies`, Safe Search, and YouTube. | `AWAITING` | 5 — Joint | Yes for names/defaults/visibility; backend/security/legal co-sign | Independent security + legal source mapping | APV-01, APV-17 | Use the five fixed category definitions exactly. Disable `adult_ads` and `known_proxies`; report Safe Search and YouTube as unsupported by DNS; enable only categories with an approved source and digest. | Category matrix, exact source-to-category mapping, capability-field proposal, unsupported-flag copy, source approvals. | W1, W4, W5, W6 |
| **APV-05** | Approve 7-day recommended / 14-day maximum freshness and the backend publication cadence. | `AWAITING` | 5 — Joint | Yes for freshness/claims; backend/security co-sign | Independent security + publication operations | APV-03 | Keep the M5.1 7-day target and 14-day hard cap, with no positive grace. Recommend publishing at least twice weekly so a missed run still leaves margin. Expired LKG remains enforced but is `DEGRADED`, never `PROTECTED`. | Publication owner/backup, SLA and holiday plan, monitoring/escalation, CT-01..CT-30 evidence, re-sign/version rule. | W2, W3, W4 |
| **APV-06** | Accept bounded first-install TOFU and approve its disclosure. | `AWAITING` | 5 — Joint | Joint; product accepts disclosure, security decides | Independent security | APV-07 | Accept only inside `[created_at − 24h, created_at + 24h]`, with all signature, digest, schema, version, category, and parser checks passing and `wall <= expires_at`. Disclose the limitation; never use TOFU for an expired reinstall. | Threat-model acceptance, user copy, CT-14..CT-16 evidence, rollback plan, support runbook. | W4 |
| **APV-07** | Approve persisted wall-floor, `elapsedRealtime`, boot-marker, skew, and rollback model. | `AWAITING` | 4 — Independent security/ops | No product decision | Independent security + Android technical review | APV-06 | Adopt the M5.1 model: monotonic time only within one boot, wall floor across reboot, strict expiry, 24-hour skew only for created-time/rollback. Never use backend time to extend validity. | Clock threat model, CT-08/12/13/17/23/24/29/30, API 26/35 device matrix, no-backup storage review. | W4 |
| **APV-08** | Approve HSM/offline custody, two-person control, backup, and restore. | `AWAITING` | 4 — Independent security/ops | No; security/operations decision | Independent security + Operations + procurement | None; feeds APV-09/10 | FIPS 140-validated HSM (target Level 3) or approved air-gapped signing host; non-exportable key where supported; two-person signing; split-custody backup; annual restore drill; no key in backend, CI, APK, or logs. | Vendor assessment, ceremony script, custodian roster, access review, backup/restore test, key-loss procedure, cost approval. | W2 |
| **APV-09** | Approve current/next key overlap, rotation cadence, and release integration. | `AWAITING` | 5 — Joint | No; security/release decision | Independent security + release operations | APV-08 | Embed one current and at most one next key; pre-publish next in an app release; overlap at least 90 days or one supported release tail plus 14 days, whichever is longer; never reuse a key ID. | Release calendar, supported-version policy, KT-05..KT-13, emergency revocation procedure. | W2 |
| **APV-10** | Approve emergency key-compromise response, including app-update-only revocation. | `AWAITING` | 4 — Independent security/ops | No; security/leadership decision | Independent security + engineering leadership | APV-08, APV-09 | Contain signing, preserve evidence, use a pre-embedded next key if possible, withdraw artifacts and rotate CDN credentials, ship an app update, and forbid unauthenticated remote revocation files. | Incident runbook, tabletop result, key-status record, communications/legal plan, CDN takedown procedure. | W2, W8 |
| **APV-11** | Name the emergency release authority and approve the response-time commitment. | `AWAITING` | 5 — Joint | Partial; product owns user notice; CTO/security/release own authority | Security + release operations + CTO | APV-10 | Security incident commander declares; Android release owner executes; CTO approves; containment decision within 24 hours, store submission within 7 calendar days excluding review. | On-call roster, authority matrix, store-account access proof, rollback build, communication template. | W8, W10, W11 |
| **APV-12** | Approve artifact hosting, CDN privacy, cache retention, log minimization, and takedown ownership. | `AWAITING` | 5 — Joint | No; infrastructure/privacy/legal decision | Legal + Privacy Lead + Infrastructure | APV-03 | Public unauthenticated HTTPS CDN, immutable version+digest paths, no cookies/auth/device ID, one-year immutable cache, minimized edge logs not joined to account identity, named takedown owner. | Hosting design, log schema/retention, cache policy, WAF/DDoS plan, incident/takedown runbook, DT-16..DT-24. | W3, W8 |
| **APV-13** | Approve parser, canonicalization, ZIP, installation, resource limits, fuzz criteria, and recovery. | `AWAITING` | 4 — Independent security/ops | No; security/Android technical decision | Independent security + Android technical review | APV-03 | Adopt the M5.1 limits and verification order: 64 MiB artifact, 256 KiB manifest, 16 entries, 8 categories, 32 MiB shards, 100:1 ratio, 1M rules, strict JCS/duplicate rejection, no extraction, two slots and atomic state. | Parser threat model, PA-01..PA-40, fuzz plan, crash/atomicity harness, final limits, low-storage/process-death tests. | W4 |
| **APV-14** | Approve NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA-only, and qtype handling. | `AWAITING` | 5 — Joint | Yes for coverage claims; security/tech co-sign | Independent security + Android technical review | APV-13 (artifact parser separate, but both gate enforcement) | Preserve ID/question, synthetic NXDOMAIN for blocked A/AAAA, no SOA/RRSIG/AD, minimal EDNS with BADVERS, A/AAAA over UDP/TCP only, no upstream forward for blocked names, no block claim for unsupported qtypes. | DN-01..DN-30, resolver/device matrix, limitations copy, API 26/35 results. | W5 |
| **APV-15** | Approve CNAME/non-A/AAAA deferral, disclosed bypass, and fallback behavior. | `AWAITING` | 5 — Joint | Yes for accepted gaps and connectivity tradeoff; security co-sign | Independent security | APV-14 | Defer CNAME-chain and non-A/AAAA expansion; disclose the gaps; fail closed for protection claims, not necessarily for all networking; never silently use an unfiltered resolver while showing protected UI. | Bypass analysis, UI/help copy, fallback decision, latency/battery plan, future design trigger. | W5, W9 |
| **APV-16** | Approve five-state evidence model, reason vocabulary, precedence, and scoped UI copy. | `AWAITING` | 5 — Joint | Yes for state language and claims; design/tech/security co-sign | Independent security + design/accessibility review | APV-05, APV-13, APV-14 | Keep exactly five public states. `PROTECTED` requires live tunnel, FGS, DNS reader, upstream, verified fresh policy, trusted-enough time, category coverage, and a live process. A backend heartbeat or download never upgrades state. | ST-01..ST-24, state matrix, reason list, copy review, accessibility check, screen-reader evidence. | W4, W5, W6 |
| **APV-17** | Approve exact source attribution text, placement, change indication, and source-offer plan. | `AWAITING` | 3 — External legal | No; legal/brand decision | Legal Counsel + Brand Owner | APV-01; feeds APV-19 | One About/Licenses surface linked from Settings, plus source-specific notices; exact wording from counsel; indicate modification where required; no source logo or “powered by” without permission. | Approved copy, screenshots/mockups, licence-link destinations, source-offer plan, per-source fields. | W1, W9 |
| **APV-18** | May superseded M5 statements be marked historical or reconciled? | `AWAITING` | 2 — Technical-owner | Technical-owner decision; no external approval | None | None | Keep historical M5 text but add a non-destructive authoritative notice pointing to M5.1/M5.2; do not rewrite the specification or silently alter decisions. This removes implementer ambiguity without erasing history. | Approved notice text, exact statement list, owner sign-off, link check. | Documentation clarity for W1–W5 |
| **APV-19** | Enable each category against an exact generated-file digest and approved BOM. | `AWAITING` | 5 — Joint | Partial; product approves launch category; legal/security co-sign | Legal + independent security | APV-01, APV-04, APV-17 | Enable no category until APV-01, APV-04, and APV-17 close and a signed per-category approval names the digest, version, transformation, and attribution. | Signed category approval, exact digest/size, source BOM, attribution proof, provenance manifest. | W1, W2 |

### 2.1 APV-03 — recorded owner position (not approval)

| Field | Record |
|---|---|
| Owner-position field | **`RECORDED`** |
| Decision date | 2026-11-23 |
| Position holder | Product/technical owner — role only; individual identity not recorded |
| Decision | Adopt the proposed `GRDPOL1` versioned policy-artifact format and authenticated descriptor approach for the M5.4 synthetic vertical slice only. |
| APV status | **`AWAITING`** |
| Joint approval | **`PENDING — NOT RECORDED`** |
| Approval evidence | **`NONE`** |
| Signature / acknowledgement | **`NONE`** |
| Production effect | **None** |

**Recorded scope of the owner position:**

- Versioned manifest with explicit schema and policy versions.
- Signed manifest metadata.
- Hashed payload shards and explicit category metadata.
- Provenance and source metadata fields.
- Authenticated backend artifact descriptor.
- Synthetic domains and test signing keys only.

**Explicit exclusions:**

- No real blocklist data or source approval.
- No production signing keys or HSM authorization.
- No public CDN or production artifact distribution.
- No production deployment or launch claims.

**Governance effect:** This is not APV-03 approval. Joint backend/security approval is still required, and no approver name, signature, acknowledgement, or approval evidence is recorded. The position also does not authorize M5.4 execution by itself; APV-13, APV-14, and APV-16 remain separate gates.

---

## 3. Current status counts

| Measure | Count |
|---|---:|
| Approval records | 19 |
| `AWAITING` | **19** |
| `APPROVED` | **0** |
| `APPROVED WITH CONDITIONS` | **0** |
| `REJECTED` | **0** |
| `DEFERRED` | **0** |
| Written responses with evidence | **0** |
| Confirmed deliveries with evidence | **0** |

No APV row has an approval date, approver name, signature, approved wording, or approval-evidence reference. The APV-03 owner-position date is not an approval date.

---

## 4. Authority summary

### Product-owner can decide, with co-approval

- Adult default/consent and category presentation — APV-02.
- Category names, defaults, and visibility — APV-04.
- Freshness policy and launch claims — APV-05.
- Coverage boundaries and disclosed bypasses — APV-14/APV-15.
- Protection-state language and claim scope — APV-16.
- Product portion of the artifact/distribution model — APV-03 (owner position recorded for the M5.4 synthetic slice; joint approval pending).
- Launch-category composition — APV-19.

### Technical-owner can decide

- Historical M5 reconciliation — APV-18.
- Technical implementation choices inside an already approved definition, without changing a public contract.

### External legal review required

- Any source use, transformation, redistribution, or derivative-work decision — APV-01.
- Attribution, source offer, and change indication — APV-17.
- Hosting/log/privacy terms — APV-12 (with infrastructure).
- Per-category digest and BOM approval — APV-19 (joint).
- Store/age policy — APV-02.

### Independent security/operations approval required

- HSM, custody, ceremony, backup — APV-08.
- Rotation and release overlap — APV-09.
- Compromise response — APV-10.
- Emergency release authority — APV-11.
- Parser and install limits — APV-13.
- Trusted-time/TOFU — APV-06/APV-07.
- Descriptor/version contract security review — APV-03.
- Artifact hosting/privacy — APV-12.
- DNS enforcement boundaries — APV-14/APV-15.

### Not a valid approval

- A code review, architecture document, recommendation, meeting note, or agent output.
- A repository commit that adds code without a decision record.
- A verbal “looks good” or an unverified screenshot.
- An approval that does not name the exact scope, role, date, evidence, and conditions.
- An owner-position record without the required joint approvals or approval evidence.

---

## 5. Critical path

```text
Source legal clearance (APV-01)
  → attribution (APV-17)
  → per-category digest (APV-19)
  → source-backed artifact (W1/W2)

Descriptor/version model (APV-03)
  → parser/install (APV-13)
  → state model (APV-16)
  → DNS enforcement (APV-14/15)
  → Android policy-backed PROTECTED (W4/W5)

HSM/rotation/compromise/hosting (APV-08/09/10/12)
  → production signing and artifact distribution (W2/W3/W8)

Physical-device/reliability + accountability authorization
  → closed beta → Play release (W6/W7/W10)
```

Closing one path cannot substitute for another. A valid source without a signing key, or a signing key without an approved artifact format, still cannot produce a truthful `PROTECTED` state.
