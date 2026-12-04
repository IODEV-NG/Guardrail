# Android M6 Phase 2 — Approval Dependency Matrix

**Status:** **19 OF 19 APPROVALS AWAITING — POLICY IMPLEMENTATION BLOCKED**
**Date:** 2026-11-21
**Scope:** Approval reconciliation and dependency planning only. No approval was inferred, changed, or fabricated.
**Authoritative status source:** [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md)

---

## 1. Status rule

A status may be `APPROVED` or `APPROVED WITH CONDITIONS` only when a durable written record identifies:

- the authorized role and, where provided, the person;
- the exact approval and decision ID;
- the exact scope, source, digest, model, wording, or release;
- conditions, exclusions, and review/expiry;
- a stable evidence reference;
- the decision date.

No such record exists in this repository. Therefore:

| Measure | Count |
|---|---:|
| Approval records | 19 |
| `AWAITING` | **19** |
| `APPROVED` | **0** |
| `APPROVED WITH CONDITIONS` | **0** |
| `REJECTED` | **0** |
| `DEFERRED` | **0** |
| Written responses with evidence | **0** |
| Confirmed request deliveries | **0** |

Decision owners are identified by **role only**. No named authorized individual has been established. A role name is not an approval.

---

## 2. Full 19-item matrix

Every heartbeat-only answer means: the existing M6 Phase 1 path can continue to report `DEGRADED`, `UNVERIFIED`, or `DISABLED` with `policy_version = 0`; it cannot report policy-backed `PROTECTED` or acknowledge a policy.

| ID | Status | Decision still needed | Android functionality blocked | Heartbeat-only independent? | Evidence required before implementation | Decision owner |
|---|---|---|---|---|---|---|
| **M5.3-APV-01** (`M5.2-APR-01`) | `AWAITING` | Approve specific sources and redistribution of the transformed, signed artifact under the applicable GPL/CC/MPL and upstream obligations. | Any real source, source BOM, artifact content, category enablement, filtering, policy-backed `PROTECTED`. | **Yes** — heartbeat with `policy_version = 0`. | Written legal memo; pinned upstream BOM; exact generated-file SHA-256/size; licence texts; transformation record. | Legal Counsel + Privacy Lead |
| **M5.3-APV-02** (`M5.2-APR-02`) | `AWAITING` | Decide whether adult-content filtering is opt-in, on by default, or unavailable in the first release, including age/store review and disclosure. | Adult category, consent UI, category defaults, any policy claim that depends on `adult_content`. | **Yes.** | Store-policy review; age-gate design; consent copy; explicit category limitations. | Product Owner + Legal + Store Compliance |
| **M5.3-APV-03** (`M5.2-APR-03`) | `AWAITING` | Approve the optional artifact descriptor, exact descriptor schema, three-way version model, per-device versus shared artifact mapping, and 304 behavior. | Policy descriptor parsing; fetcher; version alignment; artifact activation; backend distribution integration. | **Yes.** | Contract diff; version-state diagram; `DT-01..DT-28` test plan; migration-impact review; resolved descriptor version field. | Backend Architect + Product Owner + Security Lead |
| **M5.3-APV-04** (`M5.2-APR-04`) | `AWAITING` | Approve category definitions and flag mappings, including `adult_ads`, `known_proxies`, Safe Search, and YouTube restricted mode. | Enabled category set; capability reporting; UI copy; category-completeness check; `PROTECTED`. | **Yes.** | Category matrix; exact source-to-category mapping; capability-field proposal; unsupported-flag copy. | Product Owner + Backend Architect + Security Lead |
| **M5.3-APV-05** (`M5.2-APR-05`) | `AWAITING` | Approve 7-day target / 14-day maximum freshness and the backend publication cadence. | Policy expiry, update scheduling, LKG freshness, `PROTECTED`, degraded-on-expiry behavior. | **Yes.** | Publication SLA; holiday/incident plan; `CT-01..CT-30` evidence; backend expiry reconciliation. | Product Owner + Backend Architect + Security Lead |
| **M5.3-APV-06** (`M5.2-APR-06`) | `AWAITING` | Accept bounded first-install TOFU and approve its disclosure. | First policy activation and any first-install `PROTECTED` claim. | **Yes.** | Threat-model acceptance; user copy; `CT-14..CT-16`; rollback/evidence plan. | Security Lead + Product Owner |
| **M5.3-APV-07** (`M5.2-APR-07`) | `AWAITING` | Approve the persisted wall-clock floor, `elapsedRealtime`, boot marker, skew, and rollback model. | Expiry evaluation, clock-trust reason, first install, `PROTECTED`, offline freshness. | **Yes.** | Clock threat model; `CT-08/12/17/29/30`; API 26/35 device matrix. | Security Lead + Android Tech Lead |
| **M5.3-APV-08** (`M5.2-APR-08`) | `AWAITING` | Approve HSM/offline custody, two-person control, backup, and restore. | Production artifact signing; production keyring; trusted production artifacts; release. | **Yes.** | Vendor assessment; ceremony script; custodian roster; backup/restore plan. | Security Lead + Operations Owner |
| **M5.3-APV-09** (`M5.2-APR-09`) | `AWAITING` | Approve current/next key overlap, rotation cadence, and release integration. | Production keyring lifecycle and safe rotation; long-lived artifact trust. | **Yes.** | Release calendar; `KT-05..KT-13`; supported-version policy. | Security Lead + Release Owner |
| **M5.3-APV-10** (`M5.2-APR-10`) | `AWAITING` | Approve emergency key-compromise response, including app-update-only revocation. | Production signing readiness, incident response, compromised-key recovery. | **Yes.** | Incident runbook; tabletop result; key-status design record; communications plan. | Security Lead + Engineering Leadership |
| **M5.3-APV-11** (`M5.2-APR-11`) | `AWAITING` | Name the emergency release authority and approve the response-time commitment. | Production release, incident release, store-response readiness. | **Yes.** | On-call roster; release authority matrix; store-account access evidence; rollback build. | CTO + Security Lead + Release Owner |
| **M5.3-APV-12** (`M5.2-APR-12`) | `AWAITING` | Approve artifact hosting, CDN privacy, cache retention, log minimization, and takedown ownership. | Artifact URL, fetch path, CDN integration, update delivery, production distribution. | **Yes.** | Hosting design; log schema/retention; cache policy; takedown runbook; `DT-16..DT-24`. | Infrastructure Owner + Privacy Lead + Legal Counsel |
| **M5.3-APV-13** (`M5.2-APR-13`) | `AWAITING` | Approve parser, restricted JCS, ZIP, installation, resource limits, fuzz criteria, and recovery behavior. | `GRDPOL1` parser, manifest verifier, ZIP reader, index builder, two-slot installer, crash recovery. | **Yes.** | Parser threat model; `PA-01..PA-40`; fuzz plan; crash/atomicity harness; final limits. | Security Lead + Android Tech Lead |
| **M5.3-APV-14** (`M5.2-APR-14`) | `AWAITING` | Approve NXDOMAIN, EDNS, DNSSEC, TCP, A/AAAA-only, and qtype handling. | DNS block responses, resolver behavior, policy enforcement path, honest block claims. | **Yes** — current M4 forwarding remains. | `DN-01..DN-30`; resolver/device matrix; limitations copy. | Product Owner + Security Lead + Android Tech Lead |
| **M5.3-APV-15** (`M5.2-APR-15`) | `AWAITING` | Approve deferral of CNAME-chain and non-A/AAAA expansion and disclose the bypass limitations. | Coverage claims, UI/help copy, release scope, support expectations. | **Yes.** | Bypass analysis; UI/help copy; future design trigger. | Product Owner + Security Lead |
| **M5.3-APV-16** (`M5.2-APR-16`) | `AWAITING` | Approve the five-state evidence model, reason vocabulary, precedence, scoped UI copy, and accessibility treatment. | Policy evidence model, `PROTECTED` gate, policy reasons, status UI, heartbeat claims. | **Yes** — heartbeat can still report conservative `DEGRADED`/`UNVERIFIED`/`DISABLED`. | `ST-01..ST-24`; state matrix; reason list; copy review; accessibility check. | Product Owner + Design Lead + Android Tech Lead + Security Lead |
| **M5.3-APV-17** (`M5.2-APR-17`) | `AWAITING` | Approve exact source attribution text, placement, change indication, links, and source-offer plan. | Source distribution, attribution UI, legal release of any artifact. | **Yes.** | Approved copy; screenshots/mockups; licence-link targets; source-offer plan. | Legal Counsel + Brand Owner |
| **M5.3-APV-18** (`M5.2-APR-18`) | `AWAITING` | Authorize non-destructive historical notices that point superseded M5 statements to M5.1/M5.2, or approve another exact reconciliation. | Implementation clarity; avoids engineers following superseded allowlist/expiry/install/DNS text. | **Yes.** | Supersession list; exact notice text; documentation review; owner sign-off. | Engineering Owner |
| **M5.3-APV-19** (`M5.2-APR-19`) | `AWAITING` | Approve each category against an exact generated-file digest and approved source BOM. | Any category enablement, signed artifact release, filtering, policy-backed `PROTECTED`. | **Yes.** | Signed per-category approval naming digest, size, version, transformation, BOM, attribution. | Legal Counsel + Product Owner + Security Lead |

No row has an approval date, approver identity, approved wording, or evidence reference. A dash in the source register means “not received,” not “not applicable.”

---

## 3. Blocker groups

### 3.1 Policy implementation blockers

These approvals block policy runtime work. No parser, installer, fetcher, artifact, category, DNS enforcement, or policy state may be implemented ahead of them.

| Group | Approvals | Effect |
|---|---|---|
| Source and distribution | `APV-01`, `APV-17`, `APV-19` | No real rule data, no attribution, no category digest. |
| Product/category semantics | `APV-02`, `APV-04` | Adult default and flag/category mapping unresolved. |
| Backend descriptor/version | `APV-03` | No descriptor schema, no version alignment, no artifact delivery. |
| Freshness/time | `APV-05`, `APV-06`, `APV-07` | No expiry, TOFU, or trusted-clock claim. |
| Parser/install | `APV-13` | No safe artifact parsing or atomic installation. |
| DNS enforcement | `APV-14`, `APV-15` | No NXDOMAIN behavior or approved coverage/limitations. |
| State/UI claims | `APV-16` | No `PROTECTED` evidence gate or honest policy UI. |
| Hosting | `APV-12` | No artifact host, CDN, cache, log, or takedown model. |
| Production signing | `APV-08`, `APV-09`, `APV-10` | No trusted production artifact or safe key lifecycle. |
| Documentation | `APV-18` | Historical M5 text remains ambiguous and cannot be edited yet. |

### 3.2 Event delivery blockers

These are **not** M5 approval IDs and do not change the count of 19. They are separate engineering/authorization gates.

| ID | Blocker | Effect | Evidence/owner needed |
|---|---|---|---|
| `E-01` | M7 authorization/documentation drift | Backend code exists, but `m7-plan.md` says implementation is unauthorized; no owner record closes the gap. | Owner-approved authorization or documentation correction naming the implemented scope. |
| `E-02` | No approved Android durable storage/dependency | No multi-record queue exists; Room would add dependencies; framework SQLite is a fallback. | Storage/dependency decision; privacy review; migration/backup decision. |
| `E-03` | Event retention Q-6 unresolved | Queue/backend retention and cleanup cannot be finalized; no cleanup job authorized. | Product/Legal retention decision. |
| `E-04` | ±120-second new-event timestamp window | A never-transmitted offline event older than the window cannot be accepted; re-signing changes identity. | Owner decision: accept near-real-time semantics or version the event contract. |
| `E-05` | Policy-derived `policy_tampered` source absent | No policy verifier exists, so the event cannot be produced honestly. | Policy implementation after its own approvals. |
| `E-06` | No Android event DTO/signer/queue/sender | Event implementation has not started. | M7 authorization plus storage decision. |
| `E-07` | No physical lifecycle evidence | Process death, Doze, reboot, sign-out, revocation, auth expiry, identity change unverified. | Device/emulator test matrix and evidence. |

### 3.3 Release and operations blockers

| Approval | Release effect |
|---|---|
| `APV-08` | No production signing environment or trusted production artifact. |
| `APV-09` | No approved key rotation/release overlap. |
| `APV-10` | No approved key-compromise recovery. |
| `APV-11` | No named emergency release authority or response SLA. |
| `APV-12` | No approved artifact host/privacy/log/takedown arrangement. |
| `APV-17` | No approved legal attribution surface. |
| `APV-19` | No category is approved for production. |

### 3.4 Independent Android work

| Work | Independent of M5 approvals? | Boundary |
|---|---|---|
| M6 Phase 1 heartbeat transport and sequence recovery | **Yes** | `policy_version = 0`; never policy-backed `PROTECTED`. |
| Conservative local state and pass-through UI | **Yes** | Must remain `DEGRADED / PASS_THROUGH_NO_POLICY`; no policy claim. |
| Session refresh, redaction, Keystore, VPN reliability | **Yes** | Existing M2–M4 contracts only. |
| Event-contract vectors and queue design | **Yes, as paper/design** | No storage dependency, no runtime queue, no event sender. |
| Approval delivery/evidence tracking | **Yes, coordination only** | Authorized humans make decisions; agent records nothing as approved. |
| Documentation hygiene after `APV-18` | **Only after approval** | Exact scope and notice text must be authorized. |
| Policy parser, descriptor, fetcher, installer, keyring | **No** | Blocked by policy approvals. |
| Policy-backed `PROTECTED` or non-zero policy acknowledgement | **No** | Blocked by policy approvals and implementation. |
| Downloading/transforming any blocklist | **No** | Blocked by `APV-01/17/19`. |
| Creating keys/HSM/artifacts | **No** | Blocked by `APV-08`–`APV-10`. |
| Android event queue/runtime | **No** | Blocked by `E-01`, `E-02`, `E-03`, `E-04`. |

---

## 4. Critical paths

### 4.1 Policy critical path

```text
APV-01 (source rights)
  → source BOM + exact digest
  → APV-17 (attribution)
  → APV-19 (per-category digest)

APV-03 (descriptor + version model)
  → APV-05/06/07 (freshness, TOFU, time)
  → APV-13 (parser/install)
  → APV-14/15 (DNS boundaries)
  → APV-16 (state/UI)

APV-08/09/10/11 (signing/custody/rotation/emergency release)
APV-12 (hosting/CDN/privacy)
APV-02/04 (adult default, category mapping)
APV-18 (historical reconciliation)
  → production artifact, category enablement, honest PROTECTED
```

Closing one path cannot substitute for another. For example, an approved parser without an approved source cannot produce a lawful artifact; an approved source without a descriptor cannot reach the device.

### 4.2 Event critical path

```text
E-01 M7 authorization/documentation correction
  → E-02 storage/dependency decision
  → E-03 retention decision
  → E-04 offline timestamp decision
  → Android event DTO/signer/queue/sender
  → E-07 physical lifecycle evidence
```

The event path is independent of the 19 policy approvals for non-policy events. It does not make policy events (`policy_tampered`) available.

---

## 5. Work that can proceed now

| Activity | Classification | Conditions |
|---|---|---|
| Continue M6 Phase 1 heartbeat verification/maintenance | `READY` | No policy claim; `policy_version = 0`; no policy-backed `PROTECTED`. |
| Deliver approval requests through authorized humans | `READY WITH CONDITIONS` | Agent does not send external email, impersonate an owner, or record approval. |
| Paper reviews/tabletops for descriptor/version/time designs | `READY WITH CONDITIONS` | No keys, sources, artifacts, production data, or runtime changes. |
| Write event contract fixtures/test vectors | `READY WITH CONDITIONS` | No storage dependency, no runtime queue, no M7 approval claim. |
| Maintain links/decision IDs/status hygiene | `READY WITH CONDITIONS` | No semantic changes to approved decisions; no historical rewrite without `APV-18`. |
| Physical-device validation of existing M6 heartbeat | `READY` | No new runtime functionality; evidence collection only. |
| Implement any policy path | `BLOCKED` | Approvals absent. |
| Implement Android event queue | `BLOCKED` | `E-01`–`E-04` absent. |
| Change M4 pass-through behavior | `NOT APPLICABLE` | No approved policy or reason to change the safe fallback. |

---

## 6. What must not be claimed

- No approval is implied by a design document, code, a test, a recommendation, a meeting, or this matrix.
- `AWAITING` must never be changed to `APPROVED` without evidence in the authoritative register.
- The backend event implementation existing does not authorize Android event reporting or M7 release.
- The M5 design existing does not authorize policy implementation.
- `PROTECTED` must not be claimed from a pass-through tunnel, a downloaded file, a server version, or a policy signature alone.
- A delivered event does not mean an email was delivered or read.
- A missed heartbeat does not prove tampering.

---

## 7. Final approval verdict

**M5 APPROVALS: 0 APPROVED, 19 AWAITING.**

- **Policy integration:** NOT READY — all policy-critical approvals remain open.
- **Event reporting:** READY WITH BLOCKERS — separate M7 authorization and Android storage/timestamp decisions remain open.
- **Overall Android M6 completion:** NOT READY.

The approval matrix is a planning record, not an authorization. A human owner must supply the missing written evidence before any dependent runtime work begins.
