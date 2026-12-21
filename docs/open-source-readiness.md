# Open-Source Readiness

**Review status:** Preparation in progress  
**Repository:** [IODEV-NG/Guardrail](https://github.com/IODEV-NG/Guardrail)  
**Default branch:** `main`  
**Prepared on:** 2026-12-21

This document records repository-readiness work. It is not a claim of programme eligibility, production readiness, independent security certification, legal compliance, or community adoption.

## Current project description

Guardrail is an early-stage, privacy-conscious, cross-platform content-protection and accountability project. Its stated design avoids browsing-history collection, TLS interception, conversation monitoring, covert installation, and Accessibility-based surveillance.

The current implementation status is documented in [the main README](../README.md) and [Launch Phase 0](launch/README.md). In particular:

- Android has an implemented DNS-only pass-through VPN, but no policy filtering.
- Backend authentication, device registration, heartbeat, and status capabilities are implemented and tested locally.
- Some accountability and notification code is present but is not approved for deployment.
- iOS, production infrastructure, signed policy delivery, and a filtering release are not complete.
- The launch decision package records 0 of 19 approvals; do not present proposed work as approved.

## Repository community foundations

| Item | Status |
|---|---|
| Project README and status disclosure | Present; keep synchronized with implementation |
| Contribution guide, code of conduct, security policy, support guide | Added |
| Issue and pull-request templates | Added |
| OSI-approved licence | Apache License 2.0 added on this preparation branch |
| Trademark guidance | Added in `TRADEMARKS.md` |
| Release and versioning policy | Not established |
| Automated CI and dependency/security scanning | Must be inspected and validated |
| Public community activity and external contributors | Must be measured from GitHub; do not infer |

## Licence and ownership

The project source code covered by the repository's `LICENSE` file is licensed under the Apache License, Version 2.0. The copyright notice identifies **IODEV Innovations Limited**.

Apache 2.0 is an open-source, permissive licence. It permits commercial use, modification, redistribution, and the sale of copies or services based on the licensed code, subject to its conditions. It does **not** prevent someone from reproducing or selling a compliant copy of the code. It does require recipients to receive the licence, preserve applicable notices, and mark modified files; it also does not grant rights to the licensor's trademarks.

The Guardrail and IODEV names, logos, and other brand identifiers are addressed separately in `TRADEMARKS.md`. Trademark guidance is not a substitute for formal trademark registration or legal advice.

Before public release, confirm that IODEV Innovations Limited owns or is authorized to license every part of the code and that all third-party code, assets, fonts, datasets, and dependencies are compatible with the chosen licence. The Apache licence on this repository does not automatically relicense third-party materials that carry their own terms.

## Before inviting outside contributions

- Confirm copyright ownership and authority to license all first-party material.
- Review all tracked files for credentials, private keys, personal data, generated secrets, and accidental local configuration.
- Review dependencies and third-party asset licences.
- Reconcile stale documentation, especially architecture and security headers that still describe a Phase 0 design-only state while later sections and the README describe implemented milestones.
- Confirm CI commands match the actual Android and backend projects.
- Enable GitHub private vulnerability reporting if available.
- Decide who maintains the project, reviews contributions, publishes releases, and handles security reports.
- Add a release process only after reproducible builds and release evidence exist.

## Claude for Open Source application notes

Anthropic's programme requirements and eligibility criteria can change. Check the [official programme page](https://claude.com/contact-sales/claude-for-oss) and its linked terms immediately before applying.

Adding an OSI-approved licence does not establish ecosystem impact by itself. Guardrail's early stage and lack of verified external adoption must be disclosed. Do not claim package downloads, dependent repositories, external contributors, production users, or filtering capability without evidence.

## Validation checklist

- [x] Maintainer selected Apache License 2.0 for the repository's first-party project code.
- [x] Licence file added with IODEV Innovations Limited copyright notice.
- [x] Trademark guidance added separately from the code licence.
- [ ] Confirm legal entity ownership and authority to license all first-party contributions.
- [ ] Audit third-party code, assets, fonts, datasets, and dependency licences.
- [ ] README, architecture, security, and launch status are consistent.
- [ ] Backend tests and static checks run successfully in a clean environment.
- [ ] Android unit tests and build run successfully in a clean environment.
- [ ] Secret and dependency scans are configured and reviewed.
- [ ] Repository history and GitHub activity are checked for accurate programme eligibility.
- [ ] External usage, contributors, dependencies, and other impact claims are supported by public evidence.
- [ ] Maintainer confirms the project will be maintained as an open-source project.

## Honesty rule

The goal is to make Guardrail easier to understand, inspect, and contribute to—not to manufacture eligibility. If the project does not yet meet the programme's impact expectations, continue building and gathering genuine evidence rather than overstating its reach.
