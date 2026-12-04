# Guardrail — Product-Owner Decision Records

**Status:** **NINE DECISION RECORDS PREPARED — APV-03 OWNER POSITION RECORDED; ALL APVS AWAITING; NONE APPROVED**
**Date:** 2026-11-23
**Authority:** Product Owner for product and technical direction, with the co-approvals named in each record.
**Related:** [Approval matrix](approval-decision-matrix.md) · [MVP scope](android-mvp-scope.md) · [Acceptance criteria](mvp-acceptance-criteria.md)

---

## 1. How to use this document

These records turn the M5.1/M5.2/M5.3 material into decisions the product owner can actually review. They **do not replace** M5.1; they preserve its accepted technical baseline and identify the choices that still need a human signature.

A recommendation is not an approval. A decision becomes approved only when the record below contains:

- the exact decision and scope;
- the authorized role and, where supplied, the person;
- a date;
- a durable evidence reference;
- conditions and exclusions;
- review or expiry date where applicable.

No approval record exists today. APV-03 has a recorded owner position, but its joint approval and approval evidence remain pending; that position is not an APV approval.

---

## 2. Decision map

| Record | Decision | APVs | Class | Required co-approvals |
|---|---|---|---|---|
| **PO-01** | Policy source composition | 01, 04, 17, 19 | Joint/legal | Legal Counsel, Privacy Lead, Security Lead |
| **PO-02** | Artifact format and versioning | 03, 13 | Joint/technical | Backend Architect, Security Lead, Android Tech Lead |
| **PO-03** | Signing-key custody and recovery | 08, 09, 10 | Security/ops | Security Lead, Operations Owner, Release Owner |
| **PO-04** | Backend artifact distribution | 03, 12 | Joint/technical | Backend Architect, Infrastructure Owner, Privacy/Legal |
| **PO-05** | Policy freshness and expiry | 05, 06, 07 | Joint | Security Lead, Backend Architect, Android Tech Lead |
| **PO-06** | Rule precedence and normalization | 04, 13, 14 | Technical/security | Security Lead, Android Tech Lead |
| **PO-07** | Category enforcement and defaults | 02, 04, 15 | Product/legal/security | Legal, Store Compliance, Security Lead |
| **PO-08** | Protection-state evidence and claims | 16 | Product/design/security | Design Lead, Android Tech Lead, Security Lead |
| **PO-09** | Emergency policy updates and rollback | 10, 11 | Security/release | Security Lead, Release Owner, CTO |

---

## 3. PO-01 — Policy source composition

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Use a category-separated source composition, not one merged global list. For MVP, propose:

| Category | Proposed source | Launch condition |
|---|---|---|
| `adult_content` | Bon-Appetit/porn-domains | Only after APV-01, APV-17, and APV-19 clear the exact generated digest and attribution |
| `ads_trackers` | 1Hosts Lite | Only after the same legal/digest gates; source is optional, not promised |
| `malware_phishing` | 1Hosts Lite initially; Hagezi TIF mini only after separate GPL review | Not part of the MVP promise unless the same approved artifact supports it |
| `adult_ads` | None | Disabled; no source approved |
| `known_proxies` | None | Disabled; no source approved and no reliable DNS boundary |

**What it means.** The artifact is built from approved snapshots, with every category carrying its own provenance and licence record. Source allowlists only affect their own category. An adult allow cannot remove a malware block; an ad allow cannot remove an adult block.

**Why this is recommended.** No source is approved today. Repository-level licences do not clear compiled upstream entries, and the current candidates include GPL, CC BY-SA, MPL, and restrictive URLhaus terms. Category separation preserves legal provenance and prevents a false-positive allowlist in one category from weakening another.

**Security and privacy consequences.**
- No query history, URL, or browsing data is collected.
- Every source input must have a pinned revision, exact generated-file digest, licence, attribution, transformation note, and redistribution decision.
- `URLhaus` is rejected for this distribution model; `StevenBlack` is rejected unless rebuilt from cleared inputs; archived or low-cadence sources are not primary.
- A category without a legally cleared source ships disabled and is never counted toward `PROTECTED`.

**Implementation consequences.**
- The policy generator must preserve category boundaries and emit per-category shards.
- The manifest must carry provenance and category metadata.
- A source change requires a new digest and a new approval; a repository-level licence change cannot silently expand scope.
- If no adult source clears, the adult MVP promise cannot launch.

**Remaining external approvals.** APV-01, APV-17, APV-19; APV-04 for category/source mapping; APV-02 for adult default.

---

## 4. PO-02 — Policy artifact format and versioning

**Status:** `AWAITING — NOT APPROVED`
**Owner-position field:** `RECORDED — 2026-11-23`
**APV-03 status:** `AWAITING`
**Joint approval:** `PENDING — NOT RECORDED`

**Recorded owner position — M5.4 synthetic slice only.** On 2026-11-23 the product/technical owner adopted the proposed `GRDPOL1` versioned policy-artifact format and authenticated descriptor approach for the M5.4 synthetic vertical slice only. The recorded scope is: versioned manifest with explicit schema and policy versions; signed manifest metadata; hashed payload shards and explicit category metadata; provenance and source metadata fields; authenticated backend artifact descriptor; synthetic domains and test signing keys only. **Exclusions:** no real blocklist data or source approval; no production signing keys or HSM authorization; no public CDN or production artifact distribution; no production deployment or launch claims.

**Not an approval.** APV-03 remains `AWAITING`; joint backend/security approval is pending. No approver name, signature, acknowledgement, or approval evidence is recorded. This position does not by itself authorize M5.4 execution; APV-13, APV-14, and APV-16 remain separate gates.

**Recommended decision:** Preserve the M5.1 format and adopt **Model A** from the M5.3 backend brief:

- `GRDPOL1\0` container;
- unsigned payload length and signed manifest;
- restricted RFC 8785 JCS manifest with duplicate-key rejection;
- bounded ZIP payload, no extraction;
- ECDSA P-256/SHA-256 DER signatures;
- `policy_version` as an exact JSON safe integer in `1..9007199254740991`;
- two verified install slots and atomic `state.json`;
- descriptor version = authenticated policy version = signed manifest version;
- category set equality;
- a higher version for every legitimate rollback or identical-content re-sign;
- no lower-version downgrade.

**What it means.** The backend's per-device policy version remains the ordering authority. Shared shard bytes may be deduplicated, but each device's accepted policy resolves to a canonical signed container. A client never invents an artifact URL or synthesizes a default policy.

**Why this is recommended.** Model A is the only model that preserves the accepted per-device version equality without a contract amendment. Model B (shared artifact version) adds an explicit mapping and requires an amendment; Model C (global version) destroys per-device policy behavior.

**Security and privacy consequences.**
- The signature authenticates authorization, not parser safety; parsing remains hostile-input handling.
- A descriptor is an untrusted hint. The signed manifest and bytes are authoritative.
- Unknown schema, algorithm, category, or field rejects the artifact.
- The format contains domain bytes, not browsing history, and no account/device identity.

**Implementation consequences.**
- Backend needs an additive optional descriptor and a version-to-container mapping.
- Android needs a strict parser, keyring, verifier, atomic installer, and matcher.
- The full PA/DT/RV/CT test families are required before activation.
- The first slice can use synthetic domains and test keys, but no production signing or real source.

**Remaining external approvals.** APV-03 joint approval (owner position recorded; backend/security pending), APV-13 (parser/install), APV-05 (timestamps), APV-08/09 (keys), APV-12 (hosting).

---

## 5. PO-03 — Signing-key custody and recovery

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Production policy signing uses an HSM or approved offline signing host with:

- ECDSA P-256/SHA-256/DER only;
- non-exportable private key where supported;
- two-person approval for every production signing operation;
- a frozen manifest and reviewed release, not a general signing API;
- one current and at most one next public key embedded in the app;
- overlap of at least 90 days or one supported release tail plus 14 days, whichever is longer;
- separate development, staging, and production keys;
- encrypted split-custody backup and annual restore drill;
- no key in backend runtime, CI variables, APK, source control, or logs.

**Recovery position.** A suspected key compromise is contained, evidence is preserved, a pre-embedded next key signs a higher version if possible, affected artifacts are withdrawn, CDN credentials are rotated, and an app update removes the compromised key. Unauthenticated remote revocation files are forbidden. App-update-only revocation is a real limitation, not a recovery guarantee.

**What it means.** The product owner is accepting that key compromise cannot be fixed by a signature alone and that installed clients may trust a compromised key until updated.

**Security and privacy consequences.** Custody reduces but does not eliminate insider/HSM compromise. Short artifact lifetimes bound damage but do not replace revocation. Signing logs contain artifact digest, version, actor, and approval reference, not rules or user data.

**Implementation consequences.** Production signing cannot start until a vendor, custody roster, ceremony, backup, and incident authority exist. A test keyring may be used only in synthetic tests and must never be represented as production.

**Remaining external approvals.** APV-08, APV-09, APV-10, APV-11; security and operations/CTO sign-off.

---

## 6. PO-04 — Backend artifact distribution

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Add an optional `artifact` descriptor to the authenticated policy response, with:

- `schema_version`, `url`, `sha256`, `size`, `key_id`, `expires_at`, and `categories`;
- three-way version equality and category set equality;
- an immutable HTTPS URL containing version and digest, with no account, device, token, cookie, or per-user query;
- a compiled artifact-host allowlist;
- no cross-host redirects; TLS validation; no cleartext fallback;
- one-year immutable cache with `ETag`;
- bounded retries and no DNS-path blocking;
- backend stores metadata only, never the private key;
- descriptor absent means no artifact, not a default policy;
- 304 continues to work, but a 304 is not proof that a local artifact exists.

**What it means.** Artifact retrieval is public and identity-free; the authenticated policy read remains separate and device-scoped. CDN logs must not be joinable to account identity.

**Why this is recommended.** It is backward-compatible at the JSON level, keeps the signed artifact authoritative, and avoids placing domain lists in `policy_json` or putting the backend in the DNS path.

**Security and privacy consequences.**
- The CDN sees client IP and transport metadata; retention must be minimized and approved.
- A mutable URL is forbidden because it permits silent replacement.
- A malicious descriptor cannot activate bytes that fail signature/digest/schema checks.
- A 304 with no local artifact cannot be used to invent a URL.

**Implementation consequences.**
- Backend contract and possibly schema/migration work; no change is authorized yet.
- Model A container mapping and publication tooling.
- Android fetcher, verifier, installer, and LKG path.
- CDN host, certificate, WAF/DDoS, takedown, and logging ownership.

**Remaining external approvals.** APV-03, APV-12, APV-05; Infrastructure/Privacy/Legal.

---

## 7. PO-05 — Policy freshness and expiry

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Keep the M5.1 model:

- signed `created_at` and `expires_at`;
- 7-day recommended lifetime, 14-day absolute maximum;
- strict `now > expires_at`, no positive grace;
- publish at least twice weekly so one missed run does not consume the margin;
- alert operations at 10 days or earlier;
- 24-hour skew only for `created_at` and rollback tolerance;
- bounded first-install TOFU, disclosed;
- expired LKG remains enforced but is `DEGRADED / POLICY_EXPIRED`, never `PROTECTED`;
- backend `updated_at` never extends expiry;
- re-signing identical content uses a higher version.

**What it means.** Freshness is a claim about signed data, not about a successful download or a backend timestamp. An expired list can still block known names, but it cannot support a fresh protection claim.

**Security and privacy consequences.** A stolen or compromised key can sign at most a 14-day artifact, but can keep signing until the app trust update. Clock manipulation is contained after first observation but not eliminated; there is no trusted wall clock. No browsing history is needed for freshness.

**Implementation consequences.** Publication staffing, monitoring, key availability, and a holiday/incident plan are launch requirements. The client needs time evidence, LKG handling, and state mapping. The backend needs an expiry field and re-sign/version semantics.

**Remaining external approvals.** APV-05, APV-06, APV-07; security and backend/operations.

---

## 8. PO-06 — Rule precedence and normalization

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Adopt M5.1 without weakening:

- per-category longest-specific match;
- exact outranks suffix at the same domain;
- block outranks allow at identical specificity;
- categories are independent and ORed;
- an allow never suppresses another category;
- producer rejects contradictions; client fails closed to block;
- producer uses NFC + UTS #46 non-transitional and emits lowercase ASCII A-labels;
- client accepts only validated A-label rules;
- any invalid rule rejects the whole artifact;
- duplicates collapse only on identical category/effect/kind/domain;
- fixed limits: 253-byte domain, 63-byte label, 2–127 labels, 1M rules, 32 MiB index.

**What it means.** A false-positive allow in adult content cannot unblock a malware/phishing domain. An ad allow cannot remove an adult block. This is the security correction to the earlier global-allowlist design.

**Security and privacy consequences.** The matcher operates on QNAME only; no content inspection. Category isolation prevents cross-category suppression. Normalization differences are a parser-risk surface and require frozen vectors.

**Implementation consequences.** A shared producer/client vector suite, strict ASCII shards, a bounded trie/index, and no Unicode conversion in the DNS hot path. A test-only matcher with different normalization is not evidence.

**Remaining external approvals.** APV-04 (category semantics), APV-13 (parser), APV-14 (DNS boundaries).

---

## 9. PO-07 — Category enforcement and defaults

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** For MVP:

| Category/feature | Decision |
|---|---|
| `adult_content` | Off by default; explicit informed opt-in; no complete-blocking or family-safety claim |
| `ads_trackers` | On when the user enables DNS protection, only if the source/licence is approved; no “all ads/trackers” claim |
| `malware_phishing` | Optional additional category only if the same approved source/digest supports it; not part of the MVP promise |
| `adult_ads` | Disabled; absent from MVP |
| `known_proxies` | Disabled; absent from MVP |
| Safe Search | Unsupported by DNS; no toggle and no enforcement claim |
| YouTube Restricted Mode | Unsupported by DNS; no toggle and no enforcement claim |
| Custom allow/block lists | Keep the existing zero-capacity restriction; excluded from MVP |
| CNAME/non-A/AAAA | Deferred and disclosed; no coverage claim |

**What it means.** The category label means “domains assigned to this category in the approved snapshot,” not “all content of this type.” Adult filtering is optional and incomplete. The app must not use “family safe,” “child safe,” “complete,” or “all adult content blocked.”

**Why this is recommended.** It aligns the product with what DNS can actually enforce, avoids an unsupported parental-control claim, and keeps the first release's legal/store surface narrower.

**Security and privacy consequences.** An adult opt-in reveals only a local category choice, not browsing history. The backend must not require an adult flag the client cannot satisfy. A disabled or unsupported category cannot contribute to `PROTECTED`.

**Implementation consequences.** Onboarding needs explicit consent copy and a clear default. The backend’s `adult_content = "block"` default may conflict with an off-by-default client; the exact capability/flag mapping must be approved. The custom-list schema remains `max_length=0`; changing it is a separate contract and security decision, not an MVP task.

**Remaining external approvals.** APV-02, APV-04, APV-15; Legal and Store Compliance.

---

## 10. PO-08 — Protection-state evidence and claims

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Keep exactly five public states:

| State | Evidence and claim |
|---|---|
| `PROTECTED` | Live service/foreground/tunnel/DNS reader/upstream; verified fresh signed policy; trusted-enough time; category coverage; live process re-evaluation. No download, heartbeat, version, or signature alone qualifies. |
| `DEGRADED` | Enforcement path exists but policy is expired/invalid/untrusted/category-incomplete, or upstream is failing; known rules may still apply. |
| `UNVERIFIED` | Tunnel ownership/health or policy evidence cannot be established; no protection claim. |
| `DISABLED` | User stopped protection, consent/permission was lost, or service startup failed. |
| `OFFLINE_OR_UNREACHABLE` | Server-derived reporting state when recent evidence is absent; never a local enforcement claim. |

**Required rule.** The app must display specific reasons and the selected categories. It must not show a green shield from VPN connectivity alone. A backend heartbeat acknowledgement never establishes `PROTECTED`. A missing heartbeat never proves tampering.

**Security and privacy consequences.** State evidence stays local; server state is a report, not an authority on local enforcement. Unsupported categories are shown as unsupported, not active. Error copy must not leak internals.

**Implementation consequences.** A single local state evaluator, evidence freshness, category-scoped UI, accessible text + icon, and a test for every transition. `upstreamPathHealthy` needs a concrete privacy-preserving probe before it can be claimed.

**Remaining external approvals.** APV-16, APV-05, APV-13, APV-14; Design/accessibility and security.

---

## 11. PO-09 — Emergency policy updates and rollback

**Status:** `AWAITING — NOT APPROVED`
**Recommended decision:** Use signed, higher-version rollback and withdrawal, never an unsigned remote switch:

1. A bad policy is replaced by a **higher policy version** carrying the last known-good content.
2. The bad artifact is withdrawn from the CDN; a new artifact is signed and published.
3. A category can be disabled only through a new signed manifest; the app then reports `DEGRADED` or `UNVERIFIED`, not `PROTECTED`.
4. A compromised key uses the pre-embedded next key if possible, plus an app update to remove the old key.
5. No unauthenticated “kill switch,” revocation file, or remote trust-root change is permitted.
6. A failed update leaves the active verified slot and LKG intact; it never activates a partial artifact.
7. Emergency release authority and the 24-hour containment / 7-day store-submission target are approved separately by APV-11.

**What it means.** Rollback is a controlled publication, not a silent downgrade. A lower version is always rejected. The app must preserve known blocking rules during an outage or expired policy while stopping the freshness claim.

**Security and privacy consequences.** A stolen key can sign a higher-version malicious artifact until the app is updated; short lifetimes and custody reduce but do not eliminate this. No emergency path may weaken signature or parser checks. No user data is needed for rollback.

**Implementation consequences.** Backend publication tooling, version retention, CDN withdrawal, Android two-slot recovery, and an incident runbook. The rollback must be tested as a normal signed release, not a special unsigned path.

**Remaining external approvals.** APV-10, APV-11, APV-12, APV-13; Security, Operations, Release, CTO.

---

## 12. Decision record template

The product owner may complete one record per decision. Until then, every status remains `AWAITING`.

| Field | Entry |
|---|---|
| Record | PO-___ |
| Decision | |
| Scope and exact wording | |
| Status | `APPROVED` / `APPROVED WITH CONDITIONS` / `REJECTED` / `DEFERRED` / `AWAITING` |
| Authorized role and person | |
| Date | |
| Evidence reference | |
| Conditions / exclusions | |
| Review or expiry date | |
| Co-approvals required | |
| Co-approval evidence | |

**No field above is pre-filled. No recommendation in this document is an approval.**
