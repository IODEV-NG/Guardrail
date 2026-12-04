# Guardrail — Phase 0 Review

**Status:** **DECISION PACKAGE COMPLETE — 0 OF 19 APVS APPROVED; ANDROID MVP NOT AUTHORIZED OR LAUNCH-READY**
**Date:** 2026-11-23
**Scope:** Launch decision closure preparation and Android MVP scope freeze only.
**Runtime effect:** None. M4 remains `DEGRADED / PASS_THROUGH_NO_POLICY`; no filtering, policy, signing, API, schema, migration, dependency, Android behavior, deployment, or release change.

---

## 1. Outcome

Phase 0 produced an actionable launch decision set. It did not manufacture approvals.

| Measure | Result |
|---|---:|
| Launch documents created | 7 |
| Existing index files updated | 3 |
| APV records reconciled | 19 |
| APVs `AWAITING` | **19** |
| APVs approved | **0** |
| APVs approved with conditions | **0** |
| APVs rejected | **0** |
| APVs deferred | **0** |
| Written approval evidence received | **0** |
| Product-owner decision records prepared | 9 |
| Product-owner decisions approved | **0** |
| Runtime/source/schema/dependency changes | **0** |
| Sources, keys, artifacts, hosts, or deployments created | **0** |

**Why no APV is marked approved:** no written joint approval evidence exists for any record. APV-03 now has a recorded owner position, but that is not joint approval. A document that says “recommended” or “recorded position” is not an approval, and an agent cannot sign for the owner.

---

## 2. Files created

```text
docs/launch/README.md
docs/launch/approval-decision-matrix.md
docs/launch/product-owner-decisions.md
docs/launch/android-mvp-scope.md
docs/launch/mvp-acceptance-criteria.md
docs/launch/public-launch-roadmap.md
docs/launch/PHASE-0-REVIEW.md
```

## 3. Files modified

```text
README.md
docs/frontend-implementation/README.md
docs/frontend-implementation/android-milestones.md
```

The README updates replace stale “no application code exists” and “nothing to build” statements with the verified baseline. The frontend index and Android milestone index link the Phase 0 package and preserve all historical M0–M6 records.

No production Android or backend source, build file, manifest, schema, migration, dependency, policy, key, artifact, host, or deployment file was changed.

---

## 4. All 19 APVs and actual status

`M5.3-APV-nn` is the tracking alias for `M5.2-APR-nn`. The authoritative evidence register remains [`M5.3-approval-evidence-register.md`](../frontend-implementation/M5.3-approval-evidence-register.md).

| APV | Decision | Status | Class |
|---|---|---|---|
| APV-01 | Source approval and redistribution | `AWAITING` | 3 — External legal |
| APV-02 | Adult default, opt-in, age/store review | `AWAITING` | 5 — Joint |
| APV-03 | Artifact descriptor and version model | `AWAITING` | 5 — Joint |
| APV-04 | Category definitions and mappings | `AWAITING` | 5 — Joint |
| APV-05 | Freshness 7/14 days and publication cadence | `AWAITING` | 5 — Joint |
| APV-06 | Bounded first-install TOFU | `AWAITING` | 5 — Joint |
| APV-07 | Trusted-enough time and rollback | `AWAITING` | 4 — Independent security/ops |
| APV-08 | HSM, custody, backup, restore | `AWAITING` | 4 — Independent security/ops |
| APV-09 | Key rotation and overlap | `AWAITING` | 5 — Joint |
| APV-10 | Key-compromise response | `AWAITING` | 4 — Independent security/ops |
| APV-11 | Emergency release authority and SLA | `AWAITING` | 5 — Joint |
| APV-12 | Artifact hosting, CDN, logs, takedown | `AWAITING` | 5 — Joint |
| APV-13 | Parser, install, limits, fuzz, recovery | `AWAITING` | 4 — Independent security/ops |
| APV-14 | NXDOMAIN, EDNS, DNSSEC, TCP, qtypes | `AWAITING` | 5 — Joint |
| APV-15 | CNAME/qtype deferral and fallback | `AWAITING` | 5 — Joint |
| APV-16 | Five-state evidence and UI copy | `AWAITING` | 5 — Joint |
| APV-17 | Attribution text and placement | `AWAITING` | 3 — External legal |
| APV-18 | Historical M5 reconciliation | `AWAITING` | 2 — Technical-owner |
| APV-19 | Per-category digest and BOM approval | `AWAITING` | 5 — Joint |

### 4.1 Classification count

| Class | Count |
|---|---:|
| 1 — Product-owner only | 0 |
| 2 — Technical-owner | 1 |
| 3 — External legal | 2 |
| 4 — Independent security/ops | 4 |
| 5 — Joint | 12 |
| **Total** | **19** |

There is no APV the product owner may close alone. Product authority is real but is coupled to legal, security, store, or operational evidence.

---

## 5. Decisions within product-owner authority

The product owner is the deciding role for the product portions of:

- **PO-01 / APV-01/04/17/19:** source composition and category launch, subject to legal and per-digest sign-off.
- **PO-02 / APV-03/13:** artifact shape and versioning, subject to backend/security co-approval.
- **PO-03 / APV-08/09/10:** signing policy, subject to independent security/operations approval.
- **PO-04 / APV-03/12:** distribution model, subject to backend, infrastructure, privacy, and legal approval.
- **PO-05 / APV-05/06/07:** freshness and expiry, subject to security/backend/technical approval.
- **PO-06 / APV-04/13/14:** rule precedence and normalization, subject to security/Android approval.
- **PO-07 / APV-02/04/15:** category defaults, opt-in, and accepted coverage gaps, subject to legal/store/security approval.
- **PO-08 / APV-16:** state language and protection claims, subject to design/technical/security approval.
- **PO-09 / APV-10/11:** emergency rollback and release policy, subject to security/release/CTO approval.

**The product owner cannot approve source licensing, legal redistribution, independent security controls, store policy, or a migration on behalf of another role.**

---

## 6. Decisions requiring external review

### Legal / privacy

- APV-01 — source, transformation, and redistribution.
- APV-17 — attribution, source offer, change indication.
- APV-19 — per-category digest and BOM.
- APV-12 — artifact host logging, retention, and privacy terms.
- APV-02 — adult default, age gating, store policy.

### Independent security / operations

- APV-06/07 — TOFU and trusted-enough time.
- APV-08/09/10 — HSM, rotation, compromise.
- APV-11 — emergency release authority and SLA.
- APV-13 — parser, install, and resource limits.
- APV-14/15 — DNS boundaries and coverage risk.
- APV-03/12 — descriptor security and CDN exposure.

### Engineering / technical

- APV-18 — historical M5 reconciliation.
- Technical implementation choices inside an approved contract, without changing scope, evidence, or a public claim.

### M7 governance

The existing backend event/contact/notification code and migrations are **not authorization**. `M7-AUTH-01` is `AWAITING`, responsibility is `UNASSIGNED`, and `M7-DOC-01` is `AWAITING`. No Android accountability launch claim is permitted until that record changes with genuine evidence.

---

## 7. Recommended Android MVP protection promise

> **Guardrail for Android filters matching DNS names in approved categories when the user enables its DNS-only VPN, a fresh signed policy is installed, and live local evidence supports `PROTECTED`. It does not inspect page content, images, video, or encrypted traffic, does not keep browsing history or query logs, and does not promise to block every request or every route around DNS.**

The proposed launch scope is:

- DNS-based adult-content domain blocking from an approved source, off by default with explicit opt-in.
- DNS-based advertising/tracking blocking only if the source and licence are approved.
- No custom allow/block lists in MVP.
- No TLS interception.
- No browsing-history or query logging.
- No image/video/in-app content promise.
- No universal ad, direct-IP, DoH, or DoT bypass promise.
- No iOS parity claim.

This is a **proposed** promise. No source, category, artifact, key, host, or filtering enforcement is approved.

---

## 8. Explicit exclusions and limitations

- `adult_ads` and `known_proxies` are disabled/absent.
- Safe Search and YouTube Restricted Mode are unsupported by DNS.
- CNAME-chain and non-A/AAAA coverage are deferred and disclosed.
- Custom lists remain forbidden by the current backend schema and are outside MVP.
- Account deletion, password reset, and web invitation/unsubscribe pages are absent and are launch blockers for the affected flows.
- Automatic boot restart is not implemented or promised; post-reboot honesty is still required.
- No claim of hardware-backed/StrongBox attestation, tamper-proofing, DNSSEC-authenticated blocking, or complete protection.
- M7 code presence is not approval, deployment, or Android functionality.

---

## 9. Measurable acceptance criteria

The complete set is in [`mvp-acceptance-criteria.md`](mvp-acceptance-criteria.md). The launch gate covers:

- **Content filtering:** approved source/BOM, signed authenticity, digest/size integrity, normalization, exact/suffix matching, category isolation, UDP/TCP, IPv4/IPv6, install/rollback, expiry/offline, malformed/corrupt artifacts, and no query logging.
- **Protection state:** `PROTECTED` only with live tunnel/FGS/DNS/upstream/fresh verified policy/time/category evidence; `DEGRADED`, `UNVERIFIED`, `DISABLED`, and server-derived `OFFLINE_OR_UNREACHABLE`; no heartbeat acknowledgement upgrades state.
- **Accountability:** explicit consent, permission enforcement, durable event delivery if authorized, honest `sent` status, withdrawal/unsubscribe, and pause.
- **Reliability:** physical Android devices, VPN lifecycle, reboot honesty, handover, Doze, backend outage/recovery, safe rollback, performance/privacy budgets, and store/privacy readiness.

**Current result:** no filtering criterion can pass; no APV is approved; physical and production evidence are absent. Foundation tests do not substitute for MVP acceptance.

---

## 10. Dependencies and parallel work

| Lane | Work | Can proceed now? |
|---|---|---|
| Legal | Source BOM, redistribution, attribution, adult/store review | Yes, by authorized humans; no source download until APV-01 permits |
| Technical | APV-03/13/14/16 decisions; then synthetic policy slice | Decision review now; implementation only after written approvals |
| Signing/ops | HSM selection, ceremony, hosting, rotation, incident plan | Procurement/review can start; no production key |
| Android | Policy verifier/installer/matcher/state | Blocked until the technical approvals; synthetic slice recommended |
| Accountability | M7 authorization, consent UI, email semantics | Blocked by M7 authorization; backend code is not permission |
| Device/reliability | Physical device acquisition, accessibility, reboot/handover plan | Planning/device access can start; no filtering build yet |
| Store/privacy | Data safety, VPN disclosure, account deletion, privacy policy | Can start; account deletion and token pages need separate work |

**Parallel rule:** synthetic contract work can run alongside source legal review and HSM procurement, but it cannot substitute for either. A valid artifact without legal source rights, or a source without a trusted signing path, is not launchable.

---

## 11. Remaining launch blockers

1. **No source or per-category digest is approved.**
2. **No signed artifact descriptor or production artifact exists.**
3. **No production HSM, custody, rotation, or compromise authority exists.**
4. **No approved artifact host/CDN or privacy/logging terms exist.**
5. **No Android policy verifier, parser, installer, matcher, or policy-backed state exists.**
6. **No physical-device, reboot, handover, Doze, or performance evidence exists.**
7. **M7 accountability remains unauthorized and Android event reporting is unimplemented.**
8. **Token web pages, account deletion, and password reset are absent.**
9. **No production backend, TLS endpoint, SMTP, migration execution, backups, or monitoring exists.**
10. **No Play listing, data-safety declaration, content rating, or release approval exists.**

---

## 12. Recommended first implementation milestone

**M5.4 — Synthetic Signed-Policy Vertical Slice.**

Scope:

```text
synthetic test domains
  → GRDPOL1 test artifact and manifest
  → test signing keyring
  → backend descriptor fixture
  → Android signature/digest/version verification
  → atomic two-slot install
  → exact/suffix/category matcher
  → NXDOMAIN over UDP/TCP, IPv4/IPv6
  → five-state evidence gate
```

**Required approvals before starting:** APV-03, APV-13, APV-14, APV-16; APV-18 recommended for document clarity.
**Explicitly excluded:** real blocklist data, production signing keys, public CDN, production data, backend schema/migration changes, Android release, and any marketing claim.
**Why first:** it proves the highest-risk contract boundary while legal source clearance and HSM procurement proceed in parallel. It produces the conformance vectors needed for the source-backed artifact stage.

---

## 13. Verification

| Check | Result |
|---|---|
| Seven launch documents exist | **VERIFIED** |
| Each APV has one matrix decision row and one review row | **VERIFIED** |
| All APV rows show `AWAITING` | **VERIFIED** |
| No approval date, approver name, signature, or approved wording fabricated | **VERIFIED** |
| Nine product-owner records present | **VERIFIED** |
| Product-owner records state `AWAITING` | **VERIFIED** |
| MVP scope includes implemented/approved/proposed/unsupported/excluded classes | **VERIFIED** |
| Acceptance criteria cover content, state, accountability, reliability | **VERIFIED** |
| Roadmap covers all eleven requested workstreams | **VERIFIED** |
| Relative links resolve | **VERIFIED** |
| Markdown fences balanced | **VERIFIED** |
| README and Android milestone index updated | **VERIFIED** |
| No runtime/source/schema/dependency change | **VERIFIED** — documentation-only edits |
| No source, key, artifact, host, deployment, or release created | **VERIFIED** |
| Build/lint/runtime tests | **NOT APPLICABLE** — no code or configuration changed |
| External delivery, legal response, security approval | **NOT VERIFIED / NONE RECORDED** |

The exact commands and observed output are recorded in the final implementation report for this documentation task.

---

## 14. Limitations

- No named authorized individual exists for any approval role.
- No external document was delivered or answered by this work.
- The product owner has not signed PO-01..PO-09.
- Source revisions in the historical M5.1 record were observed earlier and were not re-fetched.
- The M7 plan and API contract contain stale statements; this Phase 0 package records the discrepancy rather than rewriting either source.
- No production environment, test data set, physical device, or store account was used.
- No calendar estimate is made because staffing, vendor, legal, and store timelines are unknown.
- The repository is untracked; `git diff` cannot provide a committed baseline, so change verification is limited to the documented edit set.

---

## 15. Final position

**PHASE 0 DECISION PACKAGE: COMPLETE.**
**APPROVALS: 0 OF 19.**
**PRODUCT-OWNER DECISIONS: 9 PREPARED, 0 APPROVED.**
**ANDROID MVP: PROPOSED, NOT IMPLEMENTED, NOT LAUNCH-READY.**
**FILTERING: NOT IMPLEMENTED.**
**M4 RUNTIME: `DEGRADED / PASS_THROUGH_NO_POLICY`.**
**M7: CODE-PRESENT, NOT AUTHORIZED.**
**PRODUCTION: NOT DEPLOYED.**
**NEXT SAFE ACTION: PRODUCT-OWNER REVIEW OF PO-01..PO-09 AND WRITTEN TECHNICAL APPROVALS FOR M5.4.**

---

## 16. Addendum — APV-03 owner position (2026-11-23)

**Owner-position field:** `RECORDED`
**APV-03 status:** `AWAITING`
**Joint approval:** `PENDING — NOT RECORDED`
**Approval evidence:** `NONE`

On 2026-11-23 the product/technical owner recorded adoption of the proposed `GRDPOL1` versioned policy-artifact format and authenticated descriptor approach for the M5.4 synthetic vertical slice only: versioned manifest with explicit schema and policy versions; signed manifest metadata; hashed payload shards and explicit category metadata; provenance/source metadata fields; authenticated backend artifact descriptor; synthetic domains and test signing keys only.

Excluded: real blocklist data/source approval; production signing keys/HSM authorization; public CDN/production artifact distribution; production deployment/launch claims.

This is not an APV approval, does not satisfy joint approval, and does not authorize M5.4 execution. APV-13/14/16 remain separate gates. Counts in §1 remain unchanged: 19 `AWAITING`, 0 approved.

**Files changed by this addendum:** [`approval-decision-matrix.md`](approval-decision-matrix.md), [`product-owner-decisions.md`](product-owner-decisions.md), [`README.md`](README.md), and this review.
