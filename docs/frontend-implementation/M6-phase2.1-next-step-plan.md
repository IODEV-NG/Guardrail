# Android M6 Phase 2.1 — Next-Step Plan

**Status:** **PLANNING ONLY — NO IMPLEMENTATION AUTHORIZED**
**Date:** 2026-11-21
**Scope:** Safest next sequence after the Phase 2.1 decision package. No Android/backend runtime, API, schema, migration, dependency, key, artifact, or release change was made.

---

## 1. Starting position

The Phase 2.1 package makes the remaining decisions reviewable. It does not make them.

| Item | Current state |
|---|---|
| Event timestamp/offline semantics | No decision; strict near-real-time is verified; Option A recommended. |
| Android event queue | No decision; Room recommended conditionally; no dependency or database. |
| M7 authorization | Unresolved; backend code exists, plan says implementation not authorized. |
| M7/API documentation | Proposed corrections prepared; source documents unchanged. |
| Event retention Q-6 | Unresolved; no cleanup job. |
| M5 approvals | 19 of 19 `AWAITING`; 0 approved. |
| Policy runtime | Not implemented; M4 pass-through remains. |
| Android M6 | Heartbeat-only phase implemented; full M6 incomplete. |

---

## 2. Identifier discipline

These are distinct scopes and must not be merged by labels:

| Identifier | Scope |
|---|---|
| **Backend M6** | Heartbeat ingestion, sequence/replay, state evaluation, status, sweep. |
| **Android M6** | Android heartbeat/status integration and, separately, Phase 2 policy/event planning. |
| **Backend M7** | Event ingestion, contacts, outbox, notification delivery, preferences. |
| **Android M6 Phase 2** | Planning for Android policy and event-reporting integration. |
| **M5.3 / APV** | External policy approvals; not backend M6 or M7 authorization. |

Backend M7 code presence does not authorize Android M6 event delivery. Backend M6 does not depend on M5 policy approval.

---

## 3. Work classes

### 3.1 Can proceed independently now

| Work | Conditions |
|---|---|
| M6 heartbeat-only maintenance and physical-device validation | `policy_version = 0`; no policy-backed `PROTECTED`; no runtime policy claim. |
| Approval request delivery and evidence tracking | Authorized humans decide; agent does not impersonate, send external email, or record approval. |
| Paper review of event timestamp options | No API/schema/queue implementation. |
| Paper review of Room versus framework SQLite | No dependency, database, or migration. |
| Documentation correction review | Source docs remain unchanged until an owner authorizes exact edits. |
| Test-vector and threat-model design | No real source data, keys, artifacts, or production data. |
| Existing M6 heartbeat reliability tests | No new telemetry or policy behavior. |

### 3.2 Requires event contract decision

- Android event DTO and canonical signer implementation.
- Event queue status/expiry behavior.
- Event producer integration.
- Event sender retry/error mapping.
- Any offline-delivery guarantee.
- Any change to the ±120-second boundary.

### 3.3 Requires storage/dependency approval

- Adding Room artifacts.
- Creating an Android database.
- Schema/migration work.
- Queue retention/cleanup implementation.
- SQLCipher or any additional encryption dependency.
- Any WorkManager/new background scheduling if later requested.

### 3.4 Requires legal/security approval

- Any source use or blocklist transformation.
- Any policy artifact.
- Any production signing key, HSM, keyring, or ceremony.
- Artifact hosting/CDN/logging.
- Parser/installer implementation.
- DNS block responses and coverage claims.
- Any `PROTECTED` claim or policy-backed heartbeat version.
- Any new retention of sensitive event metadata beyond the approved decision.

### 3.5 Requires backend API/schema change

- Policy artifact descriptor and three-way version model (`APV-03`).
- Artifact publication/storage fields, if any.
- Event v2 occurrence/reporting fields, only if Option C is chosen.
- Any change to event timestamp validation semantics, only after an owner decision.
- Any migration execution, which remains separately unauthorized.

### 3.6 Requires physical-device/platform validation

- Policy parser/installer on API 26 and 35.
- Atomic slot recovery under process death/reboot/disk pressure.
- DNS NXDOMAIN/EDNS/TCP behavior on real resolvers.
- Clock rollback/TOFU/reboot behavior.
- Event queue process death, force-stop, reboot, auth expiry, sign-out, revocation.
- Foreground-service lifecycle and no unintended boot/restart behavior.
- CDN/TLS behavior only after a host exists.

---

## 4. Safest sequence

### Stage 0 — Decision closure, no runtime

1. Resolve M7 authorization/documentation status (Engineering Owner).
2. Decide event timestamp option A/B/C (Product + Backend + Security + Android).
3. Decide Room/framework SQLite/storage/privacy (Android + Security + Privacy).
4. Resolve Q-6 retention (Product + Legal + Privacy).
5. Approve or reject the documentation correction list.
6. Record all decisions as evidence; do not alter the 19 APV statuses without evidence.

**Exit:** every dependent workstream has a written gate, not a verbal assumption.

### Stage 1 — Event contract foundations, if authorized

1. Implement event DTO/canonical encoder and independent vectors.
2. Implement event signer using the existing device key.
3. Implement strict request/response parsing.
4. Implement error mapping for 401/403/404/409/422/429/500/503.
5. Test without queue or network delivery.

**Gate:** M7 authorization and timestamp decision.

### Stage 2 — Durable queue, if storage approved

1. Add only the approved storage dependency.
2. Implement schema, migrations, DAO, claim, retry, purge, and quarantine.
3. Add process-death, auth-expiry, sign-out, revocation, key-change, and capacity tests.
4. Add no boot receiver, no automatic reboot restart, no WorkManager, and no new always-on service.
5. Implement event producers only for honestly observable non-policy events.

**Gate:** storage/dependency approval + Q-6 or a bounded interim retention decision.

### Stage 3 — Event delivery validation

1. Verify exact retry and idempotency against the local backend.
2. Verify duplicate/conflict/timestamp behavior.
3. Verify sign-out/revocation purge.
4. Verify no event is represented as email delivery/read.
5. Record API 26/35 and physical-device evidence.

**Gate:** event runtime authorization and test evidence.

### Stage 4 — Policy P0 decisions

1. `APV-03`: descriptor/version.
2. `APV-13`: parser/install.
3. `APV-05`–`APV-07`: expiry/TOFU/time.
4. `APV-08`–`APV-10`: signing custody/rotation/compromise.
5. `APV-12`: hosting/privacy.
6. `APV-01`, `APV-04`, `APV-17`, `APV-19`: source/category/attribution/digest.
7. `APV-02`: adult default.
8. `APV-14`–`APV-16`: DNS/state/UI.
9. `APV-11`: emergency release.
10. `APV-18`: historical reconciliation.

**Gate:** no policy artifact, parser, installer, matcher, signing key, or `PROTECTED` claim before the applicable approvals.

### Stage 5 — Backend descriptor contract

1. Approve backend API/schema changes separately.
2. Implement descriptor/response/version model only if authorized.
3. Preserve current policy flags and 304 semantics.
4. Verify no artifact URL is synthesized.
5. Do not deploy or migrate without separate authorization.

**Gate:** `APV-03`, `APV-12`, and explicit backend change authorization.

### Stage 6 — Parser and installer

1. Restricted JCS/canonical verification.
2. `GRDPOL1`/ZIP/container bounds.
3. Keyring and signature windows.
4. Two-slot atomic install and startup recovery.
5. Adversarial/fuzz/crash tests.
6. No source data required for synthetic fixtures.

**Gate:** `APV-13`, `APV-08`–`APV-10`, and approved test scope.

### Stage 7 — Matcher, DNS, and state

1. Per-category indexes and precedence.
2. Snapshot swap outside DNS hot path.
3. A/AAAA NXDOMAIN behavior and disclosed limitations.
4. Policy evidence/clock/LKG state.
5. Policy version acknowledgement after activation.
6. UI copy and accessibility review.

**Gate:** `APV-04`, `APV-13`, `APV-14`, `APV-15`, `APV-16`, `APV-05`–`APV-07`.

### Stage 8 — Trusted artifact and release

1. Approve source BOM and per-category digests.
2. Create signing keys only after custody approval.
3. Build/sign/publish immutable artifacts.
4. Verify descriptor/manifest/policy version equality.
5. Validate expiry/rotation/emergency response.
6. Release only after all gates and physical evidence.

**Gate:** all 19 approvals or an explicitly narrower, approved release scope.

---

## 5. What must not be introduced by implication

This plan does **not** authorize:

- a boot receiver;
- automatic restart after reboot;
- WorkManager or a new scheduler;
- a new always-on background service;
- push notifications;
- Room or any database;
- event queue code;
- policy parser/installer/matcher;
- policy artifacts, blocklists, signing keys, or CDN setup;
- backend API/schema/migration changes;
- `PROTECTED` claims;
- M7 approval;
- filtering or M4 behavior changes.

Those require separate explicit decisions.

---

## 6. Decision dependencies

| Decision | Blocks | Owner | Evidence |
|---|---|---|---|
| M7 authorization | Android event implementation and release | Engineering Owner | Written authorization or explicit remediation record. |
| Timestamp option | Event queue expiry semantics, contract, migration | Product + Backend + Security + Android | Written option/scope/limits. |
| Storage/dependency | Android queue implementation | Android Tech Lead + Security | Exact artifacts/storage/no-backup/encryption. |
| Q-6 retention | Queue and server cleanup | Product + Legal + Privacy | Exact retention/deletion policy. |
| Policy approvals | All policy work | Named M5.2 roles | M5.3 evidence register. |
| Physical validation | Release evidence | Android Tech Lead + QA | API 26/35 and device results. |

---

## 7. Exit criteria

1. No approval is inferred from code, a plan, this document, or a recommendation.
2. Event decision and M7 authorization are recorded before event runtime work.
3. Queue dependency and Q-6 retention are recorded before database creation.
4. All policy P0 approvals are recorded before parser/signing/artifact work.
5. M4 remains pass-through and `DEGRADED` until policy activation is implemented and verified.
6. Heartbeat continues independently with `policy_version = 0` until policy activation.
7. No release claims `PROTECTED` or email delivery without evidence.

---

## 8. Verdict

**NEXT-STEP READINESS: BLOCKED ON DECISIONS.**

The safe next step is **Stage 0 only**: close the event authorization, timestamp, storage, retention, documentation, and policy approval gates. Heartbeat-only M6 work and document review can continue independently. No event queue or policy runtime work should start by treating this plan as authorization.
