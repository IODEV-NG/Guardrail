# Guardrail — Android MVP Scope

**Status:** **PROPOSED MVP SCOPE — AWAITING PRODUCT-OWNER AND EXTERNAL APPROVALS; NOT IMPLEMENTED**
**Date:** 2026-11-23
**Platform:** Android only
**Related:** [Acceptance criteria](mvp-acceptance-criteria.md) · [Product-owner decisions](product-owner-decisions.md) · [Roadmap](public-launch-roadmap.md)

---

## 1. Launch promise

> **Guardrail for Android is a DNS-based domain filter with accountability reporting. When the user enables its DNS-only VPN, a fresh signed policy is installed, and the device's live evidence supports `PROTECTED`, Guardrail blocks DNS names in the selected approved categories. It does not inspect page content, images, video, encrypted traffic, or browsing history, and it does not promise to block every request or every route around DNS.**

The promise is deliberately narrower than “content protection.” It names the mechanism (DNS), the unit of enforcement (domain names), the evidence required (`PROTECTED`), and the principal exclusions.

### 1.1 What the user is promised

- A DNS-only VPN that does not route all traffic.
- Domain-level blocking for the categories the user selects, after an approved source and signed artifact exist.
- An honest five-state display; `PROTECTED` only when local enforcement evidence and a fresh verified policy exist.
- No browsing history, query log, URL, page title, search term, or content collection by Guardrail.
- Accountability notifications to consenting contacts when protection becomes unavailable or degraded, if the M7 accountability scope is separately authorized.
- A clear way to stop protection and a neutral `DISABLED` state.

### 1.2 What the user is not promised

- That every adult site, ad, tracker, malware host, or proxy is blocked.
- That explicit images or video inside an allowed domain or encrypted app are detected.
- That DoH, DoT, direct-IP connections, cached answers, alternate VPNs, or apps bypassing the VPN are prevented.
- That a missing heartbeat proves tampering.
- That filtering works identically on iOS or every Android OEM.
- That protection starts automatically after reboot unless a separately tested boot path exists.
- That the product is a parental-control, age-verification, antivirus, or complete-content-moderation system.

---

## 2. Scope classification

The classifications below are the freeze. “Implemented” requires repository and test evidence. “Approved” requires a written owner record. Design acceptance is not approval.

### 2.1 Implemented and verified

| Capability | Evidence | Launch status |
|---|---|---|
| Account register/login/refresh/logout | Android auth repository and local backend integration; API 26/35 instrumentation | Foundation verified; production TLS and physical device not verified |
| Encrypted refresh-token storage and offline-aware logout | Android Keystore AES-GCM implementation and tests | Implemented |
| Device enrollment with non-exportable P-256 key | Keystore enrollment; Android-to-local-backend E2E | Emulator verified; physical OEM Keystore not verified |
| Signed heartbeat with persisted sequence | M6 heartbeat E2E on API 35/26; duplicate/conflict/replay tests | Heartbeat-only M6 verified |
| DNS-only VPN with no default route | Real-TUN IPv4/IPv6 A/AAAA UDP/TCP forwarding on API 26/35 | Implemented as pass-through |
| Honest local degraded state without policy | M4 healthy tunnel reports `DEGRADED / PASS_THROUGH_NO_POLICY` | Implemented |
| Backend auth, device, heartbeat, status routes | Backend tests and local API | Code present; no production deployment |
| Backend policy flags and version | `GET /protection/policy`, ETag, monotonic per-device version | Flags only; no domain artifact |
| Backend events/contacts/notifications | Code, migrations, and tests exist | **Code-present but unauthorized; not deployed** |

### 2.2 Approved but not implemented

**None for the filtering MVP.** All 19 APVs are `AWAITING`. The M5.1 technical design is “accepted” as a design baseline, not a human approval to implement or release. The design package is awaiting formal sign-off; fonts are absent.

The existing Android VPN, auth, and heartbeat are implemented under prior task authorizations, but that does not approve filtering, policy artifacts, signing, or a launch claim.

### 2.3 Proposed

| Capability | Proposed MVP position | Gate |
|---|---|---|
| Adult-content DNS filtering | Included, off by default, explicit opt-in, approved source only | APV-01, APV-02, APV-04, APV-17, APV-19 |
| Advertising/tracking DNS filtering | Included only if the source and licence are approved and the category is enabled | APV-01, APV-04, APV-17, APV-19 |
| Malware/phishing DNS filtering | Optional later category; not part of the MVP promise unless the same approved source/digest supports it and claims are scoped | APV-01, APV-04, APV-19 |
| Signed policy artifact and atomic install | Required for any filtering claim | APV-03, APV-13 |
| DNS block response | Synthetic NXDOMAIN for blocked A/AAAA over UDP/TCP | APV-14 |
| Policy-backed `PROTECTED` | Only with live tunnel/FGS/DNS/upstream/fresh policy/time/category evidence | APV-16 |
| Accountability email for state transitions | Included as a launch requirement if M7 is authorized; heartbeat-driven, email-only, no event timeline promised | M7-AUTH-01, APV-16 |
| Android policy screens | Show enabled categories, policy freshness, limitations, and last check | APV-16 and design approval |

### 2.4 Unsupported

These are technically unsupported by the proposed DNS-only path and must not be sold, toggled, or implied:

- Safe Search enforcement.
- YouTube Restricted Mode enforcement.
- Explicit image/video detection.
- Page-path or in-app content inspection.
- TLS interception.
- Blocking every advertisement or tracker.
- Blocking direct-IP connections.
- Preventing DoH/DoT or apps using their own resolver.
- Blocking cached DNS answers.
- CNAME answer-chain coverage in MVP.
- Detecting alternate VPNs or rooted/modified OS bypass.
- Blocking non-A/AAAA qtypes in MVP.
- Universal protection, “complete” protection, or “all threats blocked.”
- iOS parity.
- Parental-control, age-verification, or “family safe” claims.
- Hardware-backed/StrongBox attestation claims on unverified devices.

### 2.5 Explicitly excluded from MVP

| Exclusion | Reason | Revisit condition |
|---|---|---|
| Custom allow/block lists | Backend schema currently requires empty lists (`max_length=0`); overlays risk cross-category suppression | A separately approved contract, security review, and category-isolation design |
| `adult_ads` | No approved source or mapping | Separate legal/product/security approval |
| `known_proxies` | No approved source and no reliable DNS boundary | Separate product/security source decision |
| Android event timeline / push / SMS | No Android durable event queue or push transport; M7 code is unauthorized | Separate event-storage, retention, and M7 authorization decisions |
| Automatic boot restart | Current app has no boot receiver; auto-start is not tested or promised | Separate lifecycle design and physical-device evidence |
| Managed/Device Owner mode | Not designed or implemented | Separate enterprise design |
| iOS client | Feasibility-gated; no entitlement or build evidence | Separate iOS milestone |
| Account deletion and password reset | No backend endpoints; Google Play account-deletion requirements may block release | Separate backend/API and UI work |
| Contact web accept/unsubscribe pages | Same-origin hosting and pages are absent; email links are not end-to-end usable | Separate web workstream and hosting decision |

---

## 3. Evaluation of the proposed initial scope

| Proposed item | Decision | Rationale |
|---|---|---|
| DNS-based blocking of approved adult-content domains | **Proposed, gated** | Core product intent, but no source is legally approved and the adult default needs store/legal review |
| DNS-based blocking of approved advertising/tracking domains, only if source/licence approved | **Proposed, optional** | Useful secondary category; must not imply all ads/trackers are blocked |
| Custom allow/block lists only if the zero-capacity restriction is formally changed | **Excluded from MVP** | Existing backend forbids non-empty lists; changing it is a contract/security decision, not a launch shortcut |
| Local DNS filtering without TLS interception | **Required** | The only supportable mechanism in the current architecture |
| No browsing history or query logging | **Required** | Product and privacy constraint; must be proven by log/storage tests |
| No promise to filter explicit images inside encrypted applications | **Required exclusion** | DNS cannot inspect content or encrypted traffic |
| No promise to block every advertisement or direct-IP connection | **Required exclusion** | Both are outside QNAME/DNS enforcement |
| No universal protection against DoH/DoT bypass | **Required exclusion** | Encrypted DNS and alternate resolvers are outside the tunnel path |
| No claim of iOS parity | **Required exclusion** | Android is the only launch platform with evidence |

---

## 4. Claim boundaries

### 4.1 Allowed claim patterns

- “Guardrail filters matching DNS names in the selected categories while its DNS-only VPN is active.”
- “Adult-content filtering is optional and incomplete.”
- “Guardrail does not collect browsing history or DNS query logs.”
- “Protection is verified only when Guardrail can confirm its tunnel, DNS path, policy, and freshness.”
- “A missed check-in means the device is not reporting; it is not proof of tampering.”
- “Known blocked names can still be blocked offline; other names may not resolve while offline.”

### 4.2 Prohibited claim patterns

- “Blocks all adult content,” “keeps your family safe,” “complete protection.”
- “Blocks all ads, trackers, or malware.”
- “Filters images and video,” “scans content,” “works in every app.”
- “DNSSEC-secured,” “tamper-proof,” “uninstall-proof,” “bypass-proof.”
- “Anonymous,” “untraceable,” or “private” as a claim about `known_proxies`.
- “Protected” when policy is absent, invalid, expired, time-untrusted, or category-incomplete.
- “Delivered” or “read” for an email that was only accepted by the relay.
- Any percentage, threat count, or source-coverage claim not derived from measured approved data.

---

## 5. Product and privacy constraints

1. The device enforces filtering locally; the backend is never in the DNS hot path.
2. No TLS interception, packet payload inspection, browsing-history collection, or content inspection.
3. No Accessibility Service surveillance or notification-listener surveillance.
4. No domain, URL, query, page title, or search term in logs, crash data, analytics, or notifications.
5. No analytics or third-party SDK without a separate privacy review.
6. No source name or logo before legal approval and attribution review.
7. No silent enablement of adult filtering; the user makes an explicit choice.
8. No false `PROTECTED` claim from VPN connectivity, a downloaded file, a valid signature, or a heartbeat acknowledgement.
9. No silent fallback to an unfiltered resolver while showing protected UI.
10. No remote unauthenticated kill switch or key-revocation file.

---

## 6. Launch gates for this scope

The scope is launchable only when all of the following are true:

- [ ] APV-01/17/19 approve the exact source, BOM, digest, and attribution.
- [ ] APV-02/04 approve adult default and category mapping.
- [ ] APV-03/05/12/13/14/15/16 approve descriptor, freshness, hosting, parser, DNS, and state.
- [ ] APV-08/09/10/11 approve production signing and emergency response.
- [ ] M7-AUTH-01 authorizes the exact accountability scope and migration execution.
- [ ] Physical-device, reboot, handover, Doze, outage, and rollback acceptance passes.
- [ ] Store, privacy, data-safety, and account-deletion requirements are closed.
- [ ] No prohibited claim appears in the app, store listing, website, or support material.

Until then, the only honest product state is **M4 pass-through with no filtering claim**, or an explicitly labelled pre-release build that is not presented as protection.
