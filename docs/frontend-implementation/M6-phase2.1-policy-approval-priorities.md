# Android M6 Phase 2.1 — Policy Approval Priorities

**Status:** **0 APPROVED — ALL 19 AWAITING — POLICY WORK BLOCKED**
**Date:** 2026-11-21
**Scope:** Approval prioritization only. No approval status was changed. No policy artifact, source, key, parser, installer, matcher, or runtime behavior was created.
**Authoritative register:** [M5.3 approval evidence register](M5.3-approval-evidence-register.md)

---

## 1. Rule

No row may move from `AWAITING` without a durable written record identifying the authorized role, exact scope, evidence, date, and conditions. Code, a design document, this brief, a recommendation, or a meeting is not approval.

All 19 items remain `AWAITING`. **0 approved, 0 approved with conditions, 0 rejected, 0 deferred.**

---

## 2. Priority order

### P0 — Must close before any policy implementation

These decisions define the contract, trust root, parser, or release authority. No policy artifact, parser, installer, matcher, or signing-key implementation begins before the relevant P0 gate.

| Order | Approval | Why first |
|---:|---|---|
| 1 | `APV-03` | Defines descriptor, version model, and the only safe artifact delivery contract. |
| 2 | `APV-13` | Defines parser/JCS/ZIP/install limits without which signed bytes cannot be handled safely. |
| 3 | `APV-05`, `APV-06`, `APV-07` | Define freshness, first-install trust, and clock evidence required by parser/install/state. |
| 4 | `APV-08`, `APV-09`, `APV-10` | Define production signing custody, rotation, compromise, and trust.
| 5 | `APV-01`, `APV-04`, `APV-17`, `APV-19` | Define lawful content, category mapping, attribution, and per-category digest approval. |
| 6 | `APV-12` | Defines artifact host, CDN privacy, retention, and takedown. |
| 7 | `APV-14`, `APV-15`, `APV-16` | Define DNS behavior, disclosed limitations, state evidence, and user claims. |
| 8 | `APV-02` | Defines adult default/consent; the backend currently requests adult categories. |
| 9 | `APV-11` | Defines emergency release ownership and SLA before production. |
| 10 | `APV-18` | Authorizes historical notices so implementation does not rely on superseded text. |

The order is a dependency ordering, not permission to treat a later approval as sufficient for an earlier one.

### 2.1 Exact implementation gates

| Implementation activity | Minimum approvals |
|---|---|
| Build a signed policy artifact | `APV-01`, `APV-03`, `APV-04`, `APV-05`, `APV-08`, `APV-12`, `APV-17`, `APV-19`; plus `APV-02` if adult content is enabled. |
| Implement the parser/canonicalizer | `APV-13`, with `APV-03` and `APV-05`/`APV-07` for descriptor/expiry semantics. |
| Implement the installer/LKG | `APV-13`, `APV-03`, `APV-05`, `APV-06`, `APV-07`. |
| Implement domain matching | `APV-04`, `APV-13`, `APV-14`, `APV-15`. |
| Create production signing keys/keyring | `APV-08`, `APV-09`, `APV-10`; `APV-11` for emergency release. |
| Publish artifacts to a CDN | `APV-12`, `APV-08`, `APV-17`, `APV-19`. |
| Implement policy-backed `PROTECTED` | All artifact, parser, DNS, state, trust, source, and hosting gates above. |
| Release policy filtering | All 19, including `APV-11` and `APV-18`, or an explicitly narrower release scope approved in writing. |
| Heartbeat-only Android M6 | None of the 19, provided `policy_version = 0` and no policy-backed `PROTECTED` claim. |

---

## 3. All 19 approvals

| ID | Status | Exact decision required | Owner | Evidence needed | Dependent implementation | Heartbeat independent? | Blocks policy `PROTECTED`? |
|---|---|---|---|---|---|---|---|
| `APV-01` | `AWAITING` | Approve sources and redistribution of transformed signed artifacts. | Legal Counsel + Privacy Lead | Legal memo; BOM; exact digest/size; licence/transformation record. | Source use, artifact, categories. | Yes | Yes |
| `APV-02` | `AWAITING` | Adult filtering default, opt-in, age/store review, limitations. | Product Owner + Legal + Store Compliance | Store review; age-gate; consent copy. | Adult category/UI/claim. | Yes | Yes |
| `APV-03` | `AWAITING` | Approve optional descriptor, exact schema, three-way version equality, per-device/shared mapping, 304 behavior. | Backend Architect + Product Owner + Security Lead | Contract diff; version state; DT tests; migration impact. | Descriptor, fetch, backend distribution. | Yes | Yes |
| `APV-04` | `AWAITING` | Approve category definitions and flag mappings, including `adult_ads`, `known_proxies`, Safe Search/YouTube. | Product Owner + Backend Architect + Security Lead | Category matrix; source mapping; capability copy. | Category set, matcher, UI claims. | Yes | Yes |
| `APV-05` | `AWAITING` | Approve 7-day target/14-day maximum freshness and publication cadence. | Product Owner + Backend Architect + Security Lead | Publication SLA; holiday/incident plan; CT tests. | Expiry, scheduling, LKG, state. | Yes | Yes |
| `APV-06` | `AWAITING` | Accept bounded first-install TOFU and disclosure. | Security Lead + Product Owner | Threat acceptance; user copy; CT tests. | First install. | Yes | Yes |
| `APV-07` | `AWAITING` | Approve wall floor, `elapsedRealtime`, boot marker, skew, rollback. | Security Lead + Android Tech Lead | Clock threat model; CT tests; device matrix. | Clock, expiry, first install. | Yes | Yes |
| `APV-08` | `AWAITING` | Approve HSM/offline custody, two-person control, backup/restore. | Security Lead + Operations Owner | Vendor; ceremony; custodians; backup/restore. | Production signing. | Yes | Yes |
| `APV-09` | `AWAITING` | Approve current/next overlap, rotation cadence, release integration. | Security Lead + Release Owner | Release calendar; KT tests; support policy. | Keyring lifecycle. | Yes | Yes |
| `APV-10` | `AWAITING` | Approve compromise response, including app-update-only revocation. | Security Lead + Engineering Leadership | Runbook; tabletop; key-status design; communications. | Production signing/incident readiness. | Yes | Yes |
| `APV-11` | `AWAITING` | Name emergency release authority and response SLA. | CTO + Security Lead + Release Owner | On-call; authority matrix; store access; rollback build. | Production release. | Yes | Yes, for release claim |
| `APV-12` | `AWAITING` | Approve artifact hosting, CDN privacy, cache/log retention, takedown. | Infrastructure Owner + Privacy Lead + Legal Counsel | Hosting/log/cache design; runbook; DT tests. | Fetch/CDN. | Yes | Yes |
| `APV-13` | `AWAITING` | Approve parser, JCS, ZIP, install, limits, fuzz/recovery. | Security Lead + Android Tech Lead | Parser threat model; PA tests; fuzz/crash harness. | Parser, installer, index. | Yes | Yes |
| `APV-14` | `AWAITING` | Approve NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA-only boundaries. | Product Owner + Security Lead + Android Tech Lead | DN tests; resolver/device matrix; copy. | DNS enforcement. | Yes | Yes |
| `APV-15` | `AWAITING` | Approve CNAME/non-A/AAAA deferral and disclosed bypasses. | Product Owner + Security Lead | Bypass analysis; UI/help copy; future trigger. | Coverage claims. | Yes | Yes |
| `APV-16` | `AWAITING` | Approve five-state evidence, reasons, precedence, UI/accessibility. | Product Owner + Design Lead + Android Tech Lead + Security Lead | ST tests; state matrix; copy; accessibility. | Policy state/UI/heartbeat claim. | Yes | Yes |
| `APV-17` | `AWAITING` | Approve exact attribution text, placement, change indication, source offer. | Legal Counsel + Brand Owner | Approved copy; mockups; licence links; offer plan. | Artifact distribution/UI. | Yes | Yes |
| `APV-18` | `AWAITING` | Authorize historical M5 notices or exact reconciliation. | Engineering Owner | Supersession list; notice text; review; sign-off. | Implementation clarity. | Yes | Yes, governance |
| `APV-19` | `AWAITING` | Approve each category against exact digest/BOM. | Legal Counsel + Product Owner + Security Lead | Per-category signed approval; digest/size/BOM/attribution. | Artifact/category activation. | Yes | Yes |

**Heartbeat independence:** all 19 do not block the existing heartbeat-only path, but that path must keep `policy_version = 0` and must not render policy-backed `PROTECTED`.

**Blocks `PROTECTED`:** every row blocks the complete production claim; `APV-11` is specifically a release gate, and `APV-18` is a governance/implementation-clarity gate. None blocks the local `DEGRADED` pass-through behavior.

---

## 4. Critical path

```text
APV-03 descriptor/version
  → APV-13 parser/install
  → APV-05/06/07 expiry/TOFU/time
  → APV-14/15 DNS
  → APV-16 state/UI

APV-01 source rights
  → APV-17 attribution
  → APV-19 per-category digest
  → APV-04 category mapping

APV-08/09/10 signing/custody/rotation/compromise
  → APV-12 hosting
  → signed production artifact
  → APV-11 emergency release owner
```

No one path substitutes for another. For example, a cleared source without a descriptor or signing custody cannot produce a trusted artifact.

---

## 5. Work that remains independent

| Work | Independent? | Boundary |
|---|---|---|
| M6 heartbeat transport, sequence, status, recovery | Yes | No policy claim; `policy_version = 0`. |
| Local DNS pass-through | Yes | Must remain `DEGRADED / PASS_THROUGH_NO_POLICY`. |
| Session/Keystore/VPN reliability | Yes | Existing M2–M4 contracts only. |
| Approval evidence tracking | Yes | Coordination only; no agent approval. |
| Paper threat/test design | Yes | No source, key, artifact, or runtime. |
| Policy parser/installer/matcher | No | P0 approvals absent. |
| Policy source/artifact/key/CDN | No | Legal/security/backend gates absent. |
| Policy-backed `PROTECTED` | No | All policy gates absent. |

---

## 6. Required next actions

1. Deliver the 19 requests through authorized humans.
2. Resolve `APV-03` and `APV-13` designs first; they define the contract and safe parser.
3. Resolve `APV-05`–`APV-07` together; time/expiry cannot be split safely.
4. Resolve signing custody and hosting before any artifact creation.
5. Wait for source/category/attribution approval before generating a real artifact.
6. Keep `APV-18` separate from technical approval; it authorizes historical notices, not filtering.
7. Record written evidence in the M5.3 register; do not copy approval claims into planning docs.

---

## 7. Verdict

**POLICY APPROVAL READINESS: NOT READY.**

- All 19 approvals are `AWAITING`.
- No policy artifact, parser, installer, matcher, signing key, or `PROTECTED` implementation may begin.
- Heartbeat-only Android M6 work remains independent and must stay honest about `policy_version = 0`.
- The critical path is contract/parser/time, then source/category/attribution, then signing/hosting, then DNS/state/release.
