# Android M6 Phase 2.2 — Policy Approval Gates

**Status:** **0 OF 19 APPROVED — ALL POLICY IMPLEMENTATION GATES CLOSED**
**Date:** 2026-11-21
**Scope:** Approval-gate mapping only. No source, artifact, parser, installer, matcher, signing key, host, or runtime behavior was created or changed.
**Authoritative source:** [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md)

---

## 1. Rule

A policy gate opens only when the named authorized roles provide written evidence for the exact scope. The evidence must identify the approval ID, decision ID, exact source/digest/model/wording, decision date, conditions, and stable evidence location.

This document does not change any status. All 19 remain `AWAITING`. No implementation is authorized by a gate description, proposal, code, test, or this milestone.

---

## 2. Six distinct kinds of policy approval

These are not interchangeable. One does not imply another.

| Gate | What it authorizes | What it does **not** authorize | Required decisions |
|---|---|---|---|
| **G-1 Investigation** | Reading public licence/provenance metadata and preparing a paper review. | Downloading, transforming, bundling, signing, or distributing source data. | No APV approval is created by investigation; `APV-01` is the decision to use/redistribute after review. |
| **G-2 Legal use and redistribution** | Use of a named source revision and redistribution of a transformed artifact under identified obligations. | Category enablement, signing, hosting, or release. | `APV-01`, `APV-17`, `APV-19` for the named output and category. |
| **G-3 Category semantics** | Public category names, definitions, defaults, mappings, and claim limits. | A source licence, artifact format, or signing authority. | `APV-04`; `APV-02` if adult content is offered. |
| **G-4 Artifact format and distribution** | Descriptor/version contract, freshness, parser/install limits, and hosting model. | Source rights or signing custody. | `APV-03`, `APV-05`, `APV-06`, `APV-07`, `APV-12`, `APV-13`. |
| **G-5 Signing and key custody** | Production signing environment, key lifecycle, rotation, compromise, and trust root. | Source use, category approval, hosting, or release authority. | `APV-08`, `APV-09`, `APV-10`. |
| **G-6 Operational release and compromise** | Emergency release authority, SLA, and full release scope. | Any earlier gate by itself; all remain independently required. | `APV-11`, plus `APV-09`/`APV-10`, `APV-14`–`APV-16`, and all prior gates for release. |

`APV-18` is a documentation-governance gate: it authorizes historical notices, not filtering. It must not be bundled into technical approval.

---

## 3. Minimum set before policy implementation begins

The minimum policy-integration set is **13 approvals**:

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

This is the minimum for the **policy integration workstream**, not a release authorization. It does not include:

- `APV-02` unless adult content is offered;
- `APV-11` until release/emergency authority is required;
- `APV-14`–`APV-16` until DNS enforcement and protection-state UI are implemented;
- `APV-18`, which governs historical documentation.

Even with all 13, a specific implementation package still requires a written scope. This document is not that scope.

### 3.1 Package-specific gates

| Work package | Minimum approvals | Additional constraint |
|---|---|---|
| Descriptor parsing / fetcher / version alignment | `APV-03`, `APV-12` | No backend schema/migration or host without separate authorization. |
| Parser / canonicalization / installer | `APV-03`, `APV-05`, `APV-07`, `APV-13`; `APV-06` for first install | Parser cannot be implemented against an unapproved wire format. |
| Artifact build and signing | `APV-01`, `APV-03`, `APV-04`, `APV-05`, `APV-08`, `APV-09`, `APV-10`, `APV-12`, `APV-17`, `APV-19` | No source download, key creation, or artifact generation before written approval. |
| Matcher and DNS enforcement | `APV-04`, `APV-13`, `APV-14`, `APV-15` | No M4 behavior change or block claim before approval. |
| Protection-state UI and claims | `APV-05`, `APV-06`, `APV-07`, `APV-16` | No `PROTECTED` from flags, download, signature, or backend version alone. |
| Adult category | `APV-02` plus the artifact/category gates | Age/store/consent review required; adult is not a general source approval. |
| Release | All 19, or a narrower release scope explicitly approved in writing | `APV-11` release authority and `APV-18` documentation clarity are part of the full set. |
| Heartbeat-only Android M6 | None of the 19 | `policy_version = 0`; no policy-backed `PROTECTED`; no policy claim. |

---

## 4. All 19 gates

| Approval | Gate | Exact decision | Status | Implementation blocked |
|---|---|---|---|---|
| `APV-01` | G-2 | Source use and commercial redistribution of transformed artifacts. | `AWAITING` | Source BOM, artifact, category activation. |
| `APV-02` | G-3 | Adult default, opt-in, age/store review, disclosure. | `AWAITING` | Adult category, consent UI, claims. |
| `APV-03` | G-4 | Descriptor, version model, mapping, 304 behavior. | `AWAITING` | Descriptor, fetcher, backend distribution. |
| `APV-04` | G-3 | Category definitions, mappings, unsupported flags. | `AWAITING` | Category set, matcher, capability UI. |
| `APV-05` | G-4 | 7/14-day freshness and publication cadence. | `AWAITING` | Expiry, scheduling, LKG, state. |
| `APV-06` | G-4 | Bounded first-install TOFU and disclosure. | `AWAITING` | First install. |
| `APV-07` | G-4 | Wall floor, boot marker, skew, rollback, offline time. | `AWAITING` | Expiry, first install, `PROTECTED`. |
| `APV-08` | G-5 | HSM/custody, two-person control, backup/restore. | `AWAITING` | Production signing, trusted artifact. |
| `APV-09` | G-5 | Key overlap, rotation cadence, release integration. | `AWAITING` | Keyring lifecycle. |
| `APV-10` | G-5 | Compromise response, app-update-only revocation. | `AWAITING` | Incident readiness, production signing. |
| `APV-11` | G-6 | Emergency release authority and SLA. | `AWAITING` | Production/emergency release. |
| `APV-12` | G-4 | Hosting, CDN privacy, logs/cache, takedown. | `AWAITING` | Fetch path, CDN, distribution. |
| `APV-13` | G-4 | Parser, JCS, ZIP, install, limits, fuzz/recovery. | `AWAITING` | Parser, installer, LKG, index. |
| `APV-14` | G-6 | NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA boundaries. | `AWAITING` | DNS enforcement, resolver behavior. |
| `APV-15` | G-6 | CNAME/non-A/AAAA deferral and disclosed bypasses. | `AWAITING` | Coverage claims, UI/help copy. |
| `APV-16` | G-6 | Five states, evidence, reasons, precedence, copy, accessibility. | `AWAITING` | Policy state, `PROTECTED`, UI claims. |
| `APV-17` | G-2 | Exact attribution text, placement, change indication, offer. | `AWAITING` | Attribution UI, source distribution. |
| `APV-18` | Governance | Historical M5 notices or exact reconciliation. | `AWAITING` | Documentation clarity; not filtering. |
| `APV-19` | G-2 | Per-category approval against exact digest/BOM. | `AWAITING` | Artifact/category activation, release. |

**Counts:** 19 records; 19 `AWAITING`; 0 approved; 0 approved with conditions; 0 rejected; 0 deferred.

---

## 5. Legal and source-chain requirements

### 5.1 Investigation is not clearance

Public licence metadata and repository HEAD observations are not a legal opinion. The M5.3 legal request records candidate sources and unresolved provenance, but:

- no source data was downloaded;
- no source BOM or generated-file digest exists;
- no source has a redistribution decision;
- no attribution text is approved;
- no per-category digest is approved.

`APV-01` cannot be satisfied by a repository README or an “open source” label. It requires a written decision on the exact revision, transformation, derived artifact, CDN distribution, and obligations.

### 5.2 Category semantics are separate from rights

`APV-04` defines what a category means. It does not grant the right to use a source. `APV-02` decides adult behavior. It does not approve an adult source. `APV-19` approves a named digest for a category; it does not approve a different digest or a later source revision.

### 5.3 Attribution and digest are separate

`APV-17` approves the exact notice and placement. `APV-19` approves the exact generated output. A source approval without either cannot produce a distributable artifact. A changed upstream snapshot requires new digest/category approval.

---

## 6. Signing, hosting, and operational release

- `APV-08` selects the signing environment and custody. No key, HSM, or ceremony exists.
- `APV-09` defines overlap/rotation. A single key or insufficient overlap is not approved.
- `APV-10` defines compromise response. No unauthenticated remote revocation file is approved.
- `APV-11` names emergency release authority and SLA. No owner or on-call roster is recorded.
- `APV-12` defines the host, logs, cache, and takedown. No host exists.
- `APV-14`–`APV-16` define DNS behavior, disclosed gaps, and state/UI claims.
- No policy-backed `PROTECTED` claim is allowed before all applicable gates and implementation evidence.

---

## 7. Prohibited actions in this milestone

This Phase 2.2 package did **not** and does **not** authorize:

- downloading, transforming, or committing a blocklist;
- creating a policy artifact, signature, key, HSM, or CDN object;
- implementing a parser, installer, matcher, or DNS policy path;
- changing M4 behavior or claiming policy-backed `PROTECTED`;
- adding a backend descriptor, route, schema, migration, or dependency;
- marking any APV approved without written evidence;
- editing the original specification or brand guide.

---

## 8. Verdict

**POLICY APPROVAL GATES: ALL CLOSED — 0/19 APPROVED, NOT READY.**

The minimum implementation-start set is **13 approvals**, but no gate is open. Policy integration remains blocked; heartbeat-only Android M6 remains independent only with `policy_version = 0` and no policy-backed claim.
