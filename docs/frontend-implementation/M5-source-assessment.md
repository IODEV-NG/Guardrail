# M5 — Source and Policy Feasibility Assessment

**Status:** RESEARCHED — NO BLOCKLIST SOURCE IS APPROVED FOR PRODUCTION  
**Date:** 2026-11-17  
**Phase:** 1 (research and design only; no filtering implemented)

---

## 1. Executive finding

The M5 architecture is viable, but **no candidate is safe to ship yet** for two independent reasons:

1. **Licensing/provenance is unresolved.** The most usable aggregate lists are GPL-3.0, CC BY-SA 4.0, or MPL-2.0 at the repository level, but their contents are compiled from upstream lists with different terms. A permissive repository licence does not automatically relicense every upstream dataset. StevenBlack's MIT repository is the clearest example: its own source table names CC BY-NC-SA 4.0 and “non-commercial with attribution” inputs.
2. **The current backend policy contract has no artifact to verify.** `GET /protection/policy` returns category flags, empty custom lists, `policy_version`, and `updated_at`; it has no domain data, artifact URL, digest, signature, key id, or expiry. It cannot support signed local filtering without a future contract addition.

The proposed primary/fallback composition is therefore **conditional**, not approved:

- **Adult:** Bon-Appetit/porn-domains (CC BY-SA 4.0), subject to upstream compatibility review.
- **Ads/trackers and malware/phishing:** 1Hosts Lite (MPL-2.0), subject to upstream compatibility review; OISD or Hagezi are fallbacks only if GPL-3.0 data distribution is approved by counsel.
- **No source may be activated in a shipped policy until legal review is recorded in `filtering/blocklists/<list>/PROVENANCE.md` and the backend contract is approved.**

This is an engineering assessment, not legal advice.

---

## 2. Inspection basis

The assessment was made against:

- `Guardrail — Core Product & Engineering Specification.pdf` (read through the existing extraction and the recorded X5–X7 corrections; the PDF itself was not modified).
- `docs/decisions.md` ADR-0008 (blocklists gated on licensing/provenance) and ADR-0015 (M5 policy distribution).
- `docs/api-contracts.md` §3.3/§4.3 and `docs/m5-plan.md` (implemented backend policy retrieval/versioning).
- `backend/app/schemas/policy.py`, `backend/app/services/policy_service.py`, and the policy route/service tests.
- M0.2/M0.3 DNS/TUN evidence, M1 architecture, M2 session/transport, M3 device identity, and M4 `service:vpn`.
- `docs/frontend-implementation/M4-*` reports and the current open questions.

### Contract facts

- Backend policy response today: `policy_version`, `adult_content`, `adult_ads`, `safe_search`, `youtube_restricted_mode`, `known_proxies`, `custom_allowlist=[]`, `custom_blocklist=[]`, `fail_mode`, `updated_at`.
- The schema forbids unknown fields and rejects non-empty custom domain lists (`Q-28`). It has no signed artifact concept.
- Android declares `PolicyResponse`/`GuardrailApi.policy()` but **has no implementation**; M4 does not fetch a policy. M4's demo repository still contains sample `PROTECTED` data, but the real M4 monitor reports `DEGRADED` because no policy exists.
- The backend is per-device and versioned; its “no expiry” rule was chosen to preserve offline enforcement. M5's artifact expiry requirement is a deliberate new constraint, not a current backend behaviour.

---

## 3. Candidate sources

All URLs were checked on 2026-11-17. “Coverage” is the maintainer's stated scope unless marked as an assumption; no independent coverage measurement was performed.

### 3.1 1Hosts

- **Official source:** <https://github.com/badmojr/1Hosts>
- **Licence:** Mozilla Public License 2.0 (`MPL-2.0`), confirmed by the repository `LICENSE` and GitHub licence metadata.
- **Redistribution:** permitted.
- **Modification:** permitted; modifications to MPL-covered files must remain MPL-2.0, with source available. A larger proprietary work can combine the covered files.
- **Commercial use:** permitted under MPL-2.0.
- **Attribution:** preserve licence/notices; MPL does not require a specific end-user credit beyond the licence terms.
- **Update mechanism:** Git repository, generated files, releases and mirrors; last repository push 2026-09-03, so update cadence is not as strong as daily sources.
- **Format:** hosts, domains, wildcard, dnsmasq, AdGuard/ABP, RPZ.
- **Coverage:** ads, trackers, malware; Lite is the balanced list; Xtra is aggressive with higher false positives. It is not an adult-specific list.
- **Known limitation:** the repository `assets.txt` lists upstream sources including OISD, URLhaus, OpenPhish, EasyList and `someonewhocares`; those have different or restrictive terms. The MPL-2.0 repository licence does not prove that every compiled entry is redistributable. This is a **legal-review blocker**, not a reason to ignore the list's technical quality.
- **Observed size:** Lite `domains.txt` is 4,933,386 bytes and 202,970 lines (fetched metadata/count; not bundled).

### 3.2 Bon-Appetit/porn-domains

- **Official source:** <https://github.com/Bon-Appetit/porn-domains>
- **Licence:** Creative Commons Attribution-ShareAlike 4.0 International (`CC-BY-SA-4.0`), confirmed by `LICENSE` and GitHub metadata.
- **Redistribution:** permitted, including commercial use, with attribution and share-alike for adapted material.
- **Modification:** permitted; adaptations must be shared under the same or a compatible licence, with credit and an indication of changes.
- **Commercial use:** permitted.
- **Attribution:** the project requests the credit form in its README; CC BY-SA also requires a licence link and change indication.
- **Update mechanism:** generated block/allow files with filenames resolved through `meta.json`; updated 2026-11-17 (daily in the observed repository).
- **Format:** one domain per line plus an allowlist and metadata.
- **Coverage:** adult/explicit domains only; maintainer states it is not exhaustive and may contain errors.
- **Known limitation:** it combines external sources. Its `block-sources.csv` includes OISD (GPL-3.0), EasyList derivatives (GPL/CC BY-SA), and smaller community lists. The project's CC BY-SA 4.0 dedication may not cure incompatible upstream terms. **Legal review required before redistribution.**
- **Observed size:** 432,591 block lines, 6,917,928 bytes; 15,109 allowlist lines; updated 2026-11-17.

### 3.3 OISD

- **Official source:** <https://oisd.nl/> and <https://github.com/sjhgvr/oisd>
- **Licence:** GNU General Public License v3.0, confirmed by the official FAQ and repository metadata.
- **Redistribution/modification/commercial use:** GPL-3.0 permits these, but distribution of a covered derivative triggers GPL source/licence/notice obligations. The boundary between a data artifact and the proprietary Android application requires legal review.
- **Attribution:** GPL notices and source availability; no separate brand attribution is stated.
- **Update mechanism:** at least daily; repository pushed 2026-11-17.
- **Format:** ABP, dnsmasq, hosts/domains variants; separate `big`, `small`, `nsfw`, `nsfw small`.
- **Coverage:** ads, mobile ads, phishing, malvertising, malware, spyware, ransomware, cryptojacking, analytics/tracking; NSFW list covers adult.
- **Known limitation:** curated aggregation of other lists; the FAQ documents known breakage and “too big” warnings. GPL-3.0 is the main commercial-distribution blocker.

### 3.4 Hagezi DNS blocklists

- **Official source:** <https://github.com/hagezi/dns-blocklists>
- **Licence:** GNU General Public License v3.0, confirmed in README/FAQ/LICENSE.
- **Redistribution/modification/commercial use:** allowed under GPL-3.0 terms, with source/licence obligations. README explicitly warns that third-party inputs have their own terms.
- **Attribution:** GPL notices/source; no separate attribution requirement stated.
- **Update mechanism:** frequently regenerated (the project advertises an update interval and mirrors); repository pushed 2026-11-17.
- **Format:** wildcard, domains, AdGuard/ABP, dnsmasq, RPZ.
- **Coverage:** Multi tiers (ads, trackers, telemetry, phishing, malware, scams), TIF threat intelligence, NSFW, gambling, social and other categories. TIF is large and time-sensitive; NSFW is separate.
- **Observed sizes:** `tif-onlydomains.txt` 26,657,460 bytes; `nsfw-onlydomains.txt` 1,373,333 bytes; `pro-onlydomains.txt` 4,818,675 bytes. TIF mini is 3,289,477 bytes / 182,763 lines.
- **Known limitation:** strongest technical candidate for threat coverage, but GPL-3.0 plus upstream terms; TIF's scale and false-positive/age risk need an update and rollback policy.

### 3.5 StevenBlack/hosts

- **Official source:** <https://github.com/StevenBlack/hosts>
- **Licence:** MIT for the repository (`license.txt`), confirmed by GitHub metadata.
- **Redistribution/modification/commercial use:** MIT permits these if the copyright/licence notice is retained.
- **Attribution:** retain the MIT notice.
- **Update mechanism:** daily generated hosts files; repository pushed 2026-11-15.
- **Format:** hosts file variants, including adult extension.
- **Coverage:** adware/malware base, optional porn/social/gambling/fakenews extensions.
- **Critical limitation:** this is an aggregator. Its own source table lists inputs under CC BY 3.0, CC BY 4.0, CC BY-NC-SA 4.0, “non-commercial with attribution”, and other terms. The top-level MIT file cannot be assumed to relicense those inputs. The adult extension adds further sources. **Do not treat “MIT” as a blanket clearance.**
- **Potential use:** only after a source-by-source provenance audit and replacement/removal of non-compatible inputs.

### 3.6 Spam404

- **Official source:** <https://github.com/Spam404/lists>
- **Licence:** CC BY-SA 4.0, stated in `LICENSE.md` (GitHub API metadata does not expose a licence).
- **Redistribution/commercial/modification:** permitted with attribution and share-alike.
- **Update mechanism:** repository push 2025-09-17; lower maintenance cadence than the primary candidates.
- **Format:** AdBlock/simple domain list.
- **Coverage:** scams/phishing, not broad malware or adult.
- **Known limitation:** small and specialized; not a primary full-category source.

### 3.7 URLhaus (abuse.ch)

- **Official source:** <https://urlhaus.abuse.ch/>; terms <https://abuse.ch/terms-of-use>
- **Licence/terms:** not a simple open-data licence. Authenticated access; free for not-for-profit/fair use; commercial use may require a paid Spamhaus subscription. The terms prohibit copying/adapting/modifying the platforms or making derivative works without consent, and prohibit AI training without consent.
- **Redistribution:** not permitted as a general blocklist feed without express terms; current terms are not compatible with shipping the data in a commercial app.
- **Verdict:** **reject** for this design.

### 3.8 Block List Project

- **Official source:** <https://github.com/blocklistproject/Lists>
- **Licence:** The Unlicense (public-domain dedication), confirmed by `LICENSE` and GitHub metadata.
- **Commercial/redistribution:** permitted, no attribution required.
- **Update mechanism:** repository is **archived** (GitHub metadata, 2026-10-27) despite a rebuilt README; maintenance continuity is a blocker.
- **Coverage:** ads, tracking, malware, phishing, porn, fraud, scam and other categories.
- **Known limitation:** archived; no acceptable long-term update guarantee. Usable only as a fallback/seed after a quality audit, not as the production primary.

---

## 4. Recommendation

### Conditional primary composition

| Category | Proposed primary | Reason |
|---|---|---|
| Adult content | **Bon-Appetit/porn-domains** | Explicit CC BY-SA 4.0, daily updates, adult-only domain list, known allowlist. |
| Ads and trackers | **1Hosts Lite** | MPL-2.0, balanced list, multiple formats, manageable size. |
| Malware/phishing | **1Hosts Lite** initially; consider Hagezi TIF mini after legal review | Lite includes malware; TIF has stronger threat coverage but is GPL-3.0 and much larger. |

Do **not** silently merge these into one signed shard. Each category keeps its own provenance, licence, counts, and digest. A category can be disabled without invalidating the others, but a policy that enables a category with no non-empty verified shard is invalid.

### Fallback

- Adult: OISD NSFW (GPL-3.0) only if GPL data distribution is approved.
- Ads/trackers: OISD Big (GPL-3.0) only if approved; otherwise Block List Project after a quality audit.
- Malware/phishing: Hagezi TIF mini (GPL-3.0) or OISD Big, subject to the same review.

### Approval status

**No source is currently approved for production distribution.** The technical recommendation is conditional on:

1. Counsel confirming that the chosen repository licence covers all compiled entries, or that incompatible upstream entries are removed.
2. A recorded provenance file per source, including the exact upstream commit/digest, licence, attribution, and transformation.
3. A commercial redistribution decision for GPL-3.0 data if OISD/Hagezi are used.
4. Product approval of adult-category sourcing and false-positive handling.

---

## 5. Source evaluation matrix

| Criterion | 1Hosts | Bon-Appetit | OISD | Hagezi | StevenBlack | Spam404 | URLhaus | Block List Project |
|---|---|---|---|---|---|---|---|---|
| Adult coverage | No (separate need) | Strong (adult only) | NSFW list | NSFW list | Porn extension | No | No | Porn list |
| Ads/tracker coverage | Strong | No | Strong | Strong | Base adware | No | No | Ads/tracking |
| Malware/phishing | Moderate | No | Strong | Strong (TIF) | Base malware | Phishing/scam | Strong but URL-level | Malware/phishing |
| Licence clarity | MPL-2.0 repo; upstream mixed | CC BY-SA 4.0 repo; upstream mixed | GPL-3.0 | GPL-3.0 | MIT repo; upstream mixed | CC BY-SA 4.0 | Restrictive terms | Unlicense |
| Commercial redistribution | Yes under MPL; upstream audit | Yes under CC; upstream audit | Yes under GPL terms | Yes under GPL terms | Not safely assumed | Yes under CC | Paid/consent required | Yes |
| Modification | Yes, MPL obligations | Yes, share-alike | Yes, GPL | Yes, GPL | Yes, but upstream | Yes, share-alike | Restricted | Yes |
| Attribution | Notices | Required | GPL notices | GPL notices | MIT notice | Required | Per terms | None |
| Update cadence | Last push 2026-09-03 | Daily (2026-11-17) | Daily | Frequent (4h advertised) | Daily | Last push 2025-09-17 | Five-minute feeds/API | Archived 2026-10-27 |
| Domain format | hosts/domains/wildcard/ABP | domains + allowlist | ABP/hosts/domains | domains/wildcard/ABP | hosts | ABP/domains | URL/CSV/JSON | domains/hosts/ABP |
| False-positive posture | Lite balanced; Xtra aggressive | Adult-only; allowlist | Curated, documented breakage | Tiered risk | Aggregated, limited QA | Specialized | Malware URLs need host extraction | Community lists |
| Offline usability | Yes | Yes | Yes | Yes | Yes | Yes | Time-sensitive; not suitable | Yes |
| Long-term sustainability | Active but last push stale | Active, daily | Active, daily | Very active | Active | Low cadence | Corporate/paid direction | Archived |
| Disposition | Conditional | Conditional | Fallback | Fallback/strong threat | Reject without audit | Supplemental | Reject | Fallback/seed only |

---

## 6. Coverage and false-positive caution

- Adult coverage is inherently incomplete. No list can enumerate every explicit image or video, especially on shared domains, user-generated platforms, or CDNs.
- Ads/tracker lists intentionally break some site functionality; 1Hosts Lite and OISD Big document this. M5 must expose an allowlist and a way to report a false positive without collecting browsing history.
- Malware/phishing lists are time-sensitive and can block compromised legitimate hosts. TIF-scale lists need expiry and rollback protection.
- None of these lists proves that a page is safe. `PROTECTED` means “the verified policy was applied to DNS queries,” not “all explicit content is blocked.”
- A domain block can affect unrelated content on a shared domain. Product copy must say so.

---

## 7. Unresolved legal/product questions

1. May Guardrail redistribute GPL-3.0-derived list bytes in a signed artifact, and what source offer/licence notice must accompany it?
2. Does the Android app become a “larger work” or a derivative when it embeds only a separately licensed data artifact? Counsel must answer; engineering will not assume.
3. Which entity signs the licence/attribution notices in-app and on the website?
4. Is adult-content filtering opt-in, on by default, or account-policy controlled? This affects consent copy and app-store policy.
5. What false-positive correction channel is acceptable without collecting a user's browsing history?
6. What update cadence and maximum policy age are product-acceptable for offline use? This assessment proposes 7 days for `PROTECTED`, with expired last-known-good continuing in `DEGRADED`.
7. Is a public source URL acceptable, or must Guardrail mirror the approved bytes? Mirroring shifts bandwidth/provenance responsibility and may trigger licence obligations.
8. Are custom allow/block lists (currently rejected by `Q-28`) required for M5? If so, a privacy decision must be recorded before storing domains.

No source is approved until these are closed. The architecture in `M5-policy-architecture.md` and `M5-signature-and-distribution-design.md` is therefore a design, not an activation authorization.
