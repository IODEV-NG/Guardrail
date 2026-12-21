# Open-Source Readiness

**Review status:** Preparation in progress  
**Repository:** [IODEV-NG/Guardrail](https://github.com/IODEV-NG/Guardrail)  
**Default branch:** `main`  
**Prepared on:** 2026-12-21

This document records repository-readiness work and remaining decisions. It is not a claim of programme eligibility, production readiness, independent security certification, legal compliance, or community adoption.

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
| Clear project README and status disclosure | Present; keep synchronized with implementation |
| Contribution guide | Added on this preparation branch |
| Code of conduct | Added on this preparation branch |
| Security reporting policy | Added on this preparation branch |
| Support guide | Added on this preparation branch |
| Issue and pull-request templates | To be added |
| OSI-approved licence | **Not selected; maintainer decision required** |
| Release and versioning policy | Not established |
| Automated CI and dependency/security scanning | Must be inspected and validated |
| Public community activity and external contributors | Must be measured from GitHub; do not infer |

## Licence decision — blocking

The repository currently has no `LICENSE` file. A public GitHub repository without a licence does not automatically grant the public permission to use, modify, or redistribute its contents.

Before calling Guardrail an open-source project, the maintainer must select and add an OSI-approved licence that matches the intended distribution and governance model. This is a project-owner decision, not an administrative detail. Confirm that the intended licence is compatible with all existing code, assets, fonts, datasets, and third-party dependencies. Do not add a licence until the maintainer has explicitly approved it.

## Before inviting outside contributions

- Confirm the licence and any third-party notices.
- Review all tracked files for credentials, private keys, personal data, generated secrets, and accidental local configuration.
- Review dependencies and their licences.
- Reconcile stale documentation, especially the architecture and security document headers that still describe a Phase 0 design-only state while later sections and the README describe implemented milestones.
- Confirm that CI commands match the actual Android and backend projects.
- Enable GitHub private vulnerability reporting if available.
- Decide who maintains the project, reviews contributions, publishes releases, and handles security reports.
- Add a release process only after reproducible builds and release evidence exist.

## Claude for Open Source application notes

Anthropic's current programme terms require an individual applicant, a GitHub account at least two years old in good standing, public open-source activity in the preceding 90 days, and maintenance or contribution to at least one OSI-licensed project. Applicants must also qualify under a maintainer criterion or the discretionary Ecosystem Impact Track. See the [official programme page](https://claude.com/contact-sales/claude-for-oss) and [official terms](https://www.anthropic.com/claude-for-oss-terms).

A newly added licence does not establish ecosystem impact by itself. Guardrail's early stage and lack of verified external adoption must be disclosed. Do not claim package downloads, dependent repositories, external contributors, production users, or filtering capability without evidence.

## Validation checklist

- [ ] Maintainer approves an OSI licence and its scope.
- [ ] Licence and third-party notices are committed.
- [ ] README, architecture, security, and launch status are consistent.
- [ ] Backend tests and static checks run successfully in a clean environment.
- [ ] Android unit tests and build run successfully in a clean environment.
- [ ] Secret and dependency scans are configured and reviewed.
- [ ] Repository history and GitHub activity are checked for accurate programme eligibility.
- [ ] External usage, contributors, dependencies, and other impact claims are supported by public evidence.
- [ ] Maintainer confirms the project will be maintained as an open-source project.

## Honesty rule

The goal is to make Guardrail easier to understand, inspect, and contribute to—not to manufacture eligibility. If the project does not yet meet the programme's impact expectations, continue building and gathering genuine evidence rather than overstating its reach.
