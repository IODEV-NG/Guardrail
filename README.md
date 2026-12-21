# Guardrail

**Protection without judgment.**

Guardrail is a cross-platform content-protection and accountability system. It reduces
exposure to pornography, explicit media, adult websites, and adult advertising on mobile
devices, and tells trusted contacts when protection becomes unavailable or degraded.

Guardrail is intended to be free for users and practical to self-host.

---

## Status

**Development preview — launch decision phase complete; no filtering release.** The repository
owns an Android app, a local FastAPI backend, migrations, tests, policy-architecture records,
and a Phase 0 launch decision package. It is not a production release, and no blocklist
source, policy artifact, signing key, host, deployment, or store listing is approved.

| Area | State |
|---|---|
| Android (Kotlin, `VpnService`, local DNS engine) | Auth, device identity, signed heartbeat, and DNS-only pass-through VPN implemented; no policy filtering; physical-device release evidence absent |
| Backend (FastAPI, PostgreSQL, Redis, ARQ) | Auth, devices, policy flags, heartbeat, and status implemented; events/contacts/notifications are code-present but not authorized or deployed |
| Filtering policy and sources | Design and approval material complete; **no source approved, no signed artifact, no filtering implemented**, 19 APVs `AWAITING` |
| Launch decisions | Phase 0 matrix, owner decisions, MVP scope, acceptance criteria, and roadmap prepared in [`docs/launch/`](docs/launch/README.md); implementation not authorized |
| iOS (SwiftUI, Screen Time / Network Extension) | Not started — feasibility-gated (entitlements, Xcode) |
| Infrastructure and deployment | Not started — no production backend, TLS endpoint, CDN, signing key, or Play release |

## Operating principles

These are product constraints, not aspirations. They constrain the architecture and are
carried into `docs/` as testable rules.

- **Android first, iOS second.** Native protection engines; shared backend.
- **Local enforcement must keep working offline.** The backend is never in the DNS hot path.
- **No TLS interception, no browsing-history collection, no conversation monitoring, no
  covert installation, and no Accessibility-based surveillance.**
- **Never claim protection is active unless the device can verify it.**
- **A missed heartbeat means `OFFLINE_OR_UNREACHABLE`, not confirmed tampering.**
- **Distinct states.** `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, and
  `OFFLINE_OR_UNREACHABLE` are never collapsed into a single "on/off" indicator.
- **Free for users; self-hosted infrastructure where practical.**
- **No blocklist ships without documented licensing, provenance, redistribution rights,
  and review.**

## Repository layout

```
AGENTS.md                                   Engineering policy (governs all work)
Guardrail — Core Product & Engineering Specification.pdf   Product source of truth
Guardrail-Brand-Kit/                        Brand assets and design tokens (canonical)
android/                                    Android app, modules, and instrumentation tests
backend/                                    FastAPI backend, migrations, and tests
docs/                                       Architecture, contracts, security, runbooks
  launch/                                   Phase 0 decision package and launch scope
  frontend-implementation/                  Android milestones and M0–M6 evidence
  architecture.md                           System design and boundaries
  engineering-spec.md                       Index and transcription status of the PDF spec
  security.md                               Security baseline and controls
  threat-model.md                           Adversaries, trust boundaries, residual risk
  api-contracts.md                          API surface (inferred paths clearly labelled)
  android-enrollment.md                     Android onboarding and managed-mode design
  ios-enrollment.md                         iOS design, capability-gated
  privacy-policy.md                         Draft privacy posture — requires legal review
  decisions.md                              Decision register and open questions
  runbooks/                                 Operational procedures (Phase 1+)
.env.example                                Variable names and safe placeholders only
```Not implemented: `ios/`, `filtering/`, and `infrastructure/`. There is no production
deployment or release.

## Open-source readiness

Repository governance documents and the current open-source readiness checklist are in [`docs/open-source-readiness.md`](docs/open-source-readiness.md). First-party project code is licensed under Apache 2.0. This permits commercial reuse and redistribution under its conditions; it does not grant rights to the Guardrail or IODEV brands. See [`TRADEMARKS.md`](TRADEMARKS.md).

## Documentation index

| Document | Purpose |
|---|---|
| [`AGENTS.md`](AGENTS.md) | Governing engineering instructions (v1.4). Read first. |
| [`docs/engineering-spec.md`](docs/engineering-spec.md) | Navigation into the canonical PDF specification |
| [`docs/architecture.md`](docs/architecture.md) | Components, boundaries, data model, filtering design |
| [`docs/api-contracts.md`](docs/api-contracts.md) | Endpoint surface and payload contracts |
| [`docs/security.md`](docs/security.md) | Security controls baseline |
| [`docs/threat-model.md`](docs/threat-model.md) | Threats and residual risk |
| [`docs/android-enrollment.md`](docs/android-enrollment.md) | Android enrollment and managed mode |
| [`docs/ios-enrollment.md`](docs/ios-enrollment.md) | iOS enrollment, feasibility-gated |
| [`docs/privacy-policy.md`](docs/privacy-policy.md) | Privacy posture draft |
| [`docs/decisions.md`](docs/decisions.md) | Decisions, conflicts, open questions |
| [`docs/runbooks/`](docs/runbooks/README.md) | Operational procedures |
| [`docs/launch/README.md`](docs/launch/README.md) | Phase 0 launch decisions, MVP scope, acceptance criteria, and roadmap |
| [`docs/frontend-implementation/android-milestones.md`](docs/frontend-implementation/android-milestones.md) | Android milestone index and implementation evidence |
| [`docs/m7-plan.md`](docs/m7-plan.md) | Accountability plan; implementation remains unauthorized |

## Getting started

The repository contains a development Android application and a local backend. It does not
contain a production deployment. Use only the documented local/test configuration; do not
treat an emulator pass, a documentation command, or a present route as a release approval.

Filtering is not implemented: the current app has a DNS-only pass-through VPN, and a healthy
tunnel reports `DEGRADED / PASS_THROUGH_NO_POLICY`. See
[`docs/launch/android-mvp-scope.md`](docs/launch/android-mvp-scope.md) before making any
protection claim.

## Brand

`Guardrail-Brand-Kit/` is the source of truth for brand assets and design tokens: palette,
typography, gradients, component specifications, logo, and favicons. It is an input to the
product, is not modified by engineering work, and should be consumed as-is when UI work
begins. Any visual change to the product must trace back to the kit or to an approved
addition to it.

## Contributing

All work follows `AGENTS.md`: understand before planning, plan before implementing,
implement the smallest correct change, verify with evidence, and never claim a result that
was not observed. Nontrivial and high-risk work requires a confirmed plan, and destructive,
dependency-changing, or externally visible actions require approval before they happen.

## License

First-party project code is licensed under the [Apache License, Version 2.0](LICENSE). Copyright 2026 IODEV Innovations Limited. Apache 2.0 permits commercial use, modification, and redistribution subject to its terms. It does not grant permission to use IODEV or Guardrail trademarks; see [`TRADEMARKS.md`](TRADEMARKS.md). Third-party components may have separate licences.
