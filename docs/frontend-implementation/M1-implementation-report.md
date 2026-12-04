# Guardrail — M1 Implementation Report

**Status:** **PASS WITH BLOCKERS** — M1.1 hardening complete; the Android preview foundation passes automated verification on API 26 and API 35. Manual TalkBack/physical-device validation remains blocked. Not production-release-ready.
**Date:** 2026-11-16
**Scope:** Production-path Android app foundation under `android/`, using labelled demo data. No production filtering, backend, schema, migration, web, iOS, email, or push work.
**Artifact:** `android/app/build/outputs/apk/development/debug/app-development-debug.apk`
**SHA-256:** `ca1db83e53b12dde289b9dfeaa0964217ddf3a87392aba38afb084647337a7ee`

**M1.1 reports:** [`M1.1-quality-report.md`](M1.1-quality-report.md) · [`M1.1-design-inventory-audit.md`](M1.1-design-inventory-audit.md) · [`M1.1-accessibility-report.md`](M1.1-accessibility-report.md)
**Package:** `com.guardrail.android.dev.debug` · version `0.1.0-dev` · min 26 · target/compile 35

---

## 1. What M1 actually delivers

- A single-activity Kotlin/Jetpack Compose Android app with Material 3.
- Ten Gradle modules: `app`, `core:model`, `core:data`, `core:designsystem`, and six feature modules.
- The restored approved design package was read before implementation. Its screen vocabulary, five-state language, colour roles, type/spacing/shape intent, and accessibility scope informed the implementation.
- A persistent, non-dismissible preview banner on every screen: **“Preview build · sample data — content filtering is not active in M1.”**
- 26 Compose screen entry points covering authentication, onboarding, Home/protection, Activity, contacts/consent, and settings/account/devices. M1.1 verified each against the approved inventory in `M1.1-design-inventory-audit.md`.
- Centralised Navigation Compose graph, four-tab main shell, Hilt-injected ViewModel, and an in-memory `DemoGuardrailRepository`.
- Fail-closed state resolver: `PROTECTED` is impossible from persisted, cached, or server-only data; it requires `isLive=true` and all four local evidence checks.
- Foundation contracts for typed API DTOs/interfaces, session storage, redacted logging, and repository actions. **No transport, tokens, auth API calls, VPN, or filtering are implemented.**

M1 is a UI/architecture foundation using sample data. It must not be described as providing working content protection.

---

## 2. Screen and navigation coverage

### Authentication
- `WelcomeScreen`
- `CreateAccountScreen`
- `SignInScreen`
- `SessionInterruptedScreen` (implemented; route exists but is not triggered by a real session check in M1)

### Onboarding
- `WhatGuardrailDoesScreen`
- `NameDeviceScreen`
- `EnableProtectionScreen`
- `SettingUpScreen` (clearly labelled preview sequence; no key or network call)
- `SetupResultScreen`
- `InviteSomeoneScreen`

### Core protection
- `HomeScreen`
- `ProtectionDetailsScreen`
- `DeviceSelectorScreen`
- `StateGuideScreen`

### Activity
- `ActivityScreen`
- `AlertTypesScreen`

### Trusted contacts and consent
- `ContactsScreen`
- `InviteContactScreen`
- `ContactDetailScreen`
- `AlertPreferencesScreen`

### Settings, privacy, account, devices
- `SettingsScreen`
- `PrivacyScreen`
- `AccountScreen`
- `DevicesScreen`
- `DeviceDetailScreen`
- `AddDeviceScreen`

Navigation includes auth/onboarding flows, four root tabs, detail routes, argument routes for contacts/devices, back handling, and root-stack reset on sign-out.

---

## 3. Design system

Implemented in `core:designsystem`:

- Brand palette and semantic palettes for five protection states, light and dark schemes.
- Typography, spacing, shape, and elevation tokens derived from the approved design/brand kit intent.
- Reusable components: top bar/screen scaffold, cards, primary/secondary/text buttons, text/password fields, banners, empty states, confirmation dialogs, dividers, settings rows, section headers.
- Protection hero, state badge, state guide rows, policy rows, evidence rows, contact rows/avatars/status chips, delivery rows/status chips.
- Custom five-state shield icons, not a colour-only signal.
- Timestamp component with relative and exact UTC descriptions.
- Semantics on primary state surfaces, content descriptions on icon-only actions, 48 dp minimum interactive targets, scrollable content for enlarged text.

### Font limitation

Brand kit references Poppins/Inter but contains no font binaries. M1 uses the platform sans-serif fallback. Visual metrics therefore differ from the final brand typography; PLAN-15 remains open.

---

## 4. State honesty and data behaviour

The state model in `core:model` enforces:

```text
PROTECTED requires:
  state == PROTECTED
  AND isLive == true
  AND freshTun && policyVerified && resolverHealthy && dnsForwardingHealthy
```

Otherwise a server/cached `PROTECTED` is displayed as **Checking protection (`UNVERIFIED`)** and labelled as the last received status, not a live check. Non-protected states remain distinct:

| API state | UI vocabulary |
|---|---|
| `PROTECTED` (live + evidence) | Protected |
| `DEGRADED` | Partly protected |
| `UNVERIFIED` | Checking protection |
| `DISABLED` | Protection off |
| `OFFLINE_OR_UNREACHABLE` | Not reporting |

The demo snapshot is generated only after the preview onboarding sequence and is clearly labelled sample data. M1.1 added `ProtectionSnapshot.isDemo`, a visible `Sample` badge, a details banner, and the semantics “Sample data, not a real device state.” Selecting a non-current demo device clears evidence and marks the state non-live. Offline is never described as tampering.

---

## 5. Security and architecture foundation

- Only `INTERNET` permission is declared. No VPN, accessibility, notification-listener, contacts, location, or usage-access permission.
- `allowBackup=false`; data-extraction rules exclude app data.
- Release/development base network config blocks cleartext; only debug permits `localhost`/`10.0.2.2` for a future local backend.
- Both flavors build; the development flavor sets `DEMO_MODE=true` and shows the preview banner. The production flavor sets `DEMO_MODE=false`; `ProductionBuildGate()` replaces the app with “Production build · backend not configured” instead of rendering demo fixtures.
- No hardcoded API keys, passwords, tokens, or private keys.
- `SessionStore` is in-memory only and explicitly documents that token storage is not implemented. No bearer/refresh token is persisted or logged.
- `RedactedLogger` uses a strict field allowlist; token/password/email/URL/raw-body fields are discarded. Covered by unit tests.
- Typed API DTOs and `GuardrailApi` declaration match verified backend shapes for auth tokens, protection status, policy, and device summaries. No HTTP client is wired.
- Repository actions are separate from screen composables through `GuardrailActions`; errors are not fabricated as success states.
- `DemoGuardrailRepository` is sample-only and not a production source of protection truth.

This is not a security-complete production architecture. Transport, Keystore, session rotation, certificate/trust policy, device signing, VPN watchdog ownership, and backend integration remain later milestones.

---

## 6. Dependencies and toolchain

| Component | Version |
|---|---|
| Gradle | 8.9 |
| AGP | 8.7.3 |
| Kotlin | 2.0.21 |
| Compose BOM | 2024.12.01 |
| Hilt | 2.52 |
| KSP | 2.0.21-1.0.28 |
| Navigation Compose | 2.8.5 |
| compileSdk / targetSdk / minSdk | 35 / 35 / 26 |
| JDK used | Android Studio JBR 21 |

No dependencies were added beyond the approved project setup. `java.time` is used with min 26; no desugaring is required.

---

## 7. Verification evidence

### Build

```text
Command: ./gradlew :app:assembleDevelopmentDebug :app:assembleDevelopmentDebugAndroidTest
Result: BUILD SUCCESSFUL
Exit code: 0
Status: VERIFIED
```

```text
Command: ./gradlew :app:assembleProductionDebug
Result: BUILD SUCCESSFUL
Exit code: 0
Status: VERIFIED
```

Both flavors build. Production debug still uses demo data by design in M1 and is not a release artifact.

### Unit tests

```text
Command: ./gradlew test
Result: BUILD SUCCESSFUL — 17 tests, 0 failures
  ProtectionSnapshotTest: 7
  DemoGuardrailRepositoryTest: 7
  RedactedLoggingTest: 3
Exit code: 0
Status: VERIFIED
```

Coverage includes cached Protected downgrade, missing/partial evidence, backend acknowledgement alone, unknown wire state, fixture truthfulness, invitation filtering, permission/pause mutations, contact/device removal, and log redaction.

### Android lint

```text
Command: ./gradlew :app:lintDevelopmentDebug
Result: BUILD SUCCESSFUL — 0 errors, 33 warnings
Exit code: 0
Status: VERIFIED
```

All 33 remaining warnings are pinned-version notices: 6 `AndroidGradlePluginVersion` and 27 `GradleDependency`. The prior unused-resource warnings were removed by deleting seven unused strings. No lint baseline or global suppression was added; the sole suppression is the narrow manifest `tools:targetApi="tiramisu"` for the API 33-only back-callback attribute.

### Compose UI tests

The expanded 9-test suite was run directly against the final APKs on both API levels.

```text
Command: adb shell am instrument -w -r com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
API 35: OK (9 tests), 206.73 s — VERIFIED (exit 0)
API 26: OK (9 tests), 105.08 s — VERIFIED (exit 0)
```

Tests executed on both:
- Welcome → Sign in navigation.
- Four-tab root navigation (Home, Activity, Contacts, Settings).
- All five protection-state renderings plus cached Protected → Checking protection/“not a live check”.
- 320 dp width at 200% font scale.
- Declined VPN path shows Protection off, not demo Protected.
- Disabled Home action opens the enable-protection flow.
- Demo fixtures expose visible/semantic sample labelling.
- Production flavor does not render development fixtures.
- Detail-screen heading receives keyboard focus.

No app `FATAL EXCEPTION` or `ANR in com.guardrail` appeared in the final API 35 or API 26 logcat captures.

### API 26 install and launch

```text
Command: adb install -r app-development-debug.apk
Result: Success
Command: adb shell am start -W -n com.guardrail.android.dev.debug/com.guardrail.android.MainActivity
Result: Status: ok; TotalTime: 3018 ms; SDK 26
Exit code: 0
Status: VERIFIED
```

### API 35 install, launch, and instrumentation

```text
Command: adb install -r app-development-debug.apk
Result: Success
Command: adb shell cmd package compile -m speed -f com.guardrail.android.dev.debug
Result: Success
SDK: 35 (Android 15)
Status: VERIFIED
```

Earlier API 35 attempts repeatedly hit System UI startup ANRs under headless software rendering. M1.1 used a host-GPU AVD and ART precompilation of both app and test packages. The final suite then passed 9/9, and the app was visually walked through onboarding and all four tabs. The emulator workaround is documented in `M1.1-quality-report.md`; it is not a claim about low-end cold-start performance.

---

## 8. Requirements not delivered or not verified

- **No production VPN/filtering, blocklist, DNS engine, policy application, or protection service.** The app must not claim content filtering works.
- No real authentication, token issuance/rotation, refresh, logout API, or secure token storage.
- No API transport/client, network retries, error mapping from a live backend, or live data.
- No persistence across process death; the demo repository is in-memory.
- No production session-expiry detection, so `SessionInterruptedScreen` is implemented but not reachable through a real flow.
- No password reset, profile editing, account deletion, notification/push settings, or invitation resend; backend contracts do not exist.
- No quantitative “Protected” guarantee for every app, network, download, image, or video. Copy explicitly limits scope.
- No physical-device or OEM testing; no TalkBack/Switch Access manual traversal; no performance/battery validation.
- API 35 runs required a host-GPU AVD and ART precompilation to avoid System UI startup ANRs; the final suite passes, but low-end cold-start performance is not validated.
- Manual TalkBack announcement/traversal and physical-device/OEM accessibility are not verified. See `M1.1-accessibility-report.md`.
- No release signing, Play distribution, staged rollout, or production deployment.
- `aictx` is installed but this repository has no initialized AI Context (`aictx status` returns “No AI Context found”). No handoff was written; run `aictx init` only with authorization if persistent context is wanted.
- `minSdk 26` remains a proposed/implemented baseline, not a formally approved release minimum (PLAN-04).
- PLAN-02, PLAN-03, PLAN-05/Q-02, PLAN-06/Q-01, PLAN-07/Q-03, PLAN-08, and PLAN-09 remain open. M1 does not silently close them.

---

## 9. Git and change boundary

- No commit, staging, push, tag, or deployment was performed.
- The repository has no baseline commit; `git status` reports the pre-existing project tree and `android/` as untracked. A conventional diff cannot separate pre-existing files from this work; the file inventory in this report is the M1 evidence.
- No backend application, schema, migration, test, or configuration file was changed.
- No file under `docs/frontend-design/`, `Guardrail-Brand-Kit/`, or the engineering specification was changed.
- Only `android/` was added, plus the required M1 documentation files (`M1-implementation-report.md`, `IMPLEMENTATION-PLAN-REVIEW.md`, `open-questions.md`) and the index correction in `README.md` so it no longer says M1/design work is absent.
- No real email, push, SMS, payment, or third-party service was contacted.
- No secrets were read, printed, or committed. `local.properties` contains only the local SDK path.

---

## 10. Correct next step

Do not start M2 by assuming the UI is production truth. The next implementation step should connect the typed contracts to a real transport and secure session storage, then implement the approved device identity/enrollment path and real protection service before any screen may display a live Protected state.

---

## 11. M1.1 addendum

M1.1 hardened the preview foundation without adding production capability:

- Expanded the Compose suite to 9 tests and passed it on API 26 and API 35 against the final APKs.
- Reduced lint to 0 errors / 33 pinned-version warnings.
- Added state-specific setup-result actions, declined-VPN handling, disabled-Home routing, full policy rows on Details, Activity date grouping/legend, contact and device metadata, and exact-time semantics.
- Added visible and semantic sample-data labelling plus a production fixture gate.
- Fixed light-surface contrast and two 320 dp layout defects (truncated Activity titles, mid-word Contacts filter chips).
- Verified the 26-screen inventory, four-tab shell, first-run journey, and five-state vocabulary.

Detailed evidence and remaining blockers are in `M1.1-quality-report.md`, `M1.1-design-inventory-audit.md`, and `M1.1-accessibility-report.md`. The most important unresolved verification items are manual TalkBack traversal and physical-device/OEM testing. No production filtering, auth, API transport, or release claim is added.
