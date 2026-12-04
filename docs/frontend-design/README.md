# Guardrail — Frontend Design Phase 1

**Status:** Final design revision, awaiting approval. No frontend implementation has begun.
**Platform:** Android mobile first; the system is specified so it can adapt to iOS without
assuming iOS capability parity.
**Design direction:** *Steady clarity* — calm surfaces, explicit states, plain language, and
no judgment.

This package is derived from:

- `Guardrail-Brand-Kit/` and the brand guidelines (v1.0, November 2026).
- `Guardrail — Core Product & Engineering Specification.pdf`.
- `docs/frontend-api-handoff.md`, the FastAPI routes and schemas under `backend/app/`, and
  the existing enrollment, architecture, privacy, and security documents.
- `docs/android-enrollment.md` and `docs/ios-enrollment.md` for platform sequencing and
  honest capability limits.

For this revision, the M7 implementation, migrations, and tests were re-read. Backend-verified
behavior is recorded in `FINAL-REVIEW.md` and `03-api-screen-map.md`; unresolved hosting remains
a release blocker.

No endpoint has been invented. Where the shipped M7 contract cannot support a screen, the
limitation is documented in `03-api-screen-map.md` and `05-open-questions.md` rather than
hidden behind mock data.

## Deliverables

| # | Deliverable | File |
|---|---|---|
| 1 | Screen inventory and user journeys | `01-experience-spec.md` §2–§3 |
| 2 | Information architecture and navigation map | `01-experience-spec.md` §4 |
| 3 | Design system and component inventory | `02-design-system.md` |
| 4 | High-fidelity screen designs | `design-review.html` — 37 phone frames covering all 36 screens (Home has two state examples) and all 11 areas |
| 5 | API-to-screen mapping | `03-api-screen-map.md` |
| 6 | Accessibility and responsive behavior | `04-accessibility-responsive.md` |
| 7 | Open questions and implementation dependencies | `05-open-questions.md` |
| 8 | Final design review report | `FINAL-REVIEW.md` |

All screen-level detail required by the brief — purpose, hierarchy, components, actions,
loading/empty/success/error states, API data, and navigation — is in
`01-experience-spec.md` §5. The visual board is a design artefact only: it has no
production logic, no live API calls, and must not be shipped as the app.

## The core design decision

Guardrail never renders protection as a boolean. The interface has five distinct states and
one visual grammar:

| API state | User-facing label | Visual language | Promise |
|---|---|---|---|
| `PROTECTED` | **Protected** | Green shield-check | Filtering was verified on this device at the last check. |
| `DEGRADED` | **Partly protected** | Amber half-shield | Some protection is working, but not every check passed. |
| `UNVERIFIED` | **Checking protection** | Blue dotted shield | Guardrail has not confirmed the enforcing components yet. |
| `DISABLED` | **Protection off** | Neutral slate shield-off | Filtering is currently off on this device. |
| `OFFLINE_OR_UNREACHABLE` | **Not reporting** | Violet cloud-off | No recent check-in; the cause is unknown. |

`DISABLED` is intentionally neutral, not red. Turning protection off is a user/OS action,
and the product does not shame it. Error red is reserved for destructive actions and request
failures. Colour is never the only signal: every state has an icon, label, explanation, and
accessible description.

The “Protected” label always means *verified at the last check*, never “you are completely
safe.” Detail surfaces carry the scope statement and the last-check timestamp. Missing
telemetry is never described as tampering.

## What this phase did not do

- No Android, iOS, production web app, Compose, SwiftUI, React, or production component library was created. The only HTML/CSS is the static `design-review.html` review artefact.
- No backend route, schema, migration, configuration, email template, or test was changed.
- No brand-kit file or specification file was modified.
- No live API, SMTP provider, deployment, or production data was touched.
- No unsupported capability was designed as if it existed.

## Review gates

Approve the following before implementation planning:

1. The five-state visual language and user-facing labels.
2. The four-tab navigation model (Home, Activity, Contacts, Settings).
3. The conservative handling of unavailable features — no event timeline, no invitation
   context, no resend, no push, no password recovery, no account deletion.
4. The web consent/unsubscribe flow, including POST-only confirmation and the absence of
   contact accounts.
5. The dependency decisions in `05-open-questions.md`, especially owner-name context on
   invitations, the device-list status source, and token-page hosting.
6. The backend-verified unsubscribe semantics and the `filtering` /
   `filtering_unavailable` class translation.

## Next phase after approval

Only after written design approval: produce implementation tickets for the Android shell,
API client, state store, secure storage, and the two web landing pages. That is outside this
phase and is not scheduled by this package.
