# Guardrail — Testing and Release

**Status:** Strategy only. No test, build, device run, browser run, or accessibility session has been performed. This document distinguishes required evidence from claims.

---

## 1. Test strategy

Use a pyramid with contract fixtures at the boundary:

```text
many   unit/domain tests
       policy-engine conformance vectors
       signing/canonicalisation golden tests
       repository/cache tests
       MockWebServer API contract tests
       Compose UI/semantics tests
some   instrumentation: Keystore, Room, DataStore, VpnService, notifications
few    end-to-end device tests on real hardware
       manual accessibility, battery, OEM, browser tests
```

No test calls a live email provider or a real contact. No test uses production data.

---

## 2. Tooling (PROPOSED, not added)

| Layer | Candidate |
|---|---|
| JVM unit | JUnit 5 or the project's standard JUnit 4 setup; Kotlin test |
| Coroutines | `kotlinx-coroutines-test`, Turbine |
| HTTP contract | OkHttp MockWebServer with fixtures from backend contract tests |
| JSON | kotlinx.serialization test parsing; golden request bodies |
| Room | in-memory Room instrumentation/unit tests with migration tests |
| Compose | Compose UI test, semantics assertions, screenshot tests only if reviewed |
| Android integration | AndroidX Test, Espresso only where Compose semantics are insufficient |
| Security | Keystore instrumentation, log-capture assertions, dependency/license scan |
| Web | Playwright or equivalent only after dependency approval; axe or equivalent accessibility scan |
| Performance | Macrobenchmark/Perfetto only after a measurable question is defined |

Dependencies require explicit approval. Do not add a test library just to match this table.

---

## 3. Required test categories

### 3.1 Unit/domain

- Protection-state precedence and no-promotion rule.
- `DISABLED` vs account authorization failure.
- `OFFLINE_OR_UNREACHABLE` copy/state never implies tampering.
- Domain normalization (case, trailing dot, IDNA/punycode, invalid input).
- Policy decision vectors: allow, block, allowlist precedence, malformed query.
- Delivery status/class mapping and invitation exclusion.
- Error-code-to-UI mapping.
- Date/time formatting at DST/locale/time-zone boundaries.

### 3.2 Cryptographic and canonicalisation

- Exact `guardrail-signature-v1` bytes, LF, no trailing newline, ASCII.
- ECDSA DER signature base64; no JOSE raw encoding.
- Backend fixture verifies Kotlin output.
- Sequence increment persisted before send; crash skips rather than reuses.
- Timestamp exact seconds, UTC `Z`; reject fractional/offset/local forms.
- Event canonical bytes and metadata digest match backend vectors.
- Key invalidation recovery.

### 3.3 API contract

For every endpoint used:

- Method, path, headers, body fields, and status codes.
- Error envelope and `fields` without echoed secrets.
- 401 refresh-once; no refresh loop.
- 409 duplicate/conflict/replay semantics.
- 429 `Retry-After`.
- 503 retry, no session/policy loss.
- ETag 304 uses cache and refreshes check time.
- 404 policy does not become a permissive default.
- Contact invite returns no token; `sent` is relay acceptance.

### 3.4 Persistence/offline

- Restart with valid policy keeps enforcement.
- Corrupt/missing policy does not show Protected.
- Cached status displays timestamp and “current enforcement not verified.”
- No stale heartbeat replay.
- Event queue bounded; duplicate handling; no domain/PII in DB.
- Room migration from each shipped version; destructive migration is not a release strategy.
- Sign-out clears session material but does not silently stop an active enforcement path.

### 3.5 VPN/DNS device tests

- Allowed domain resolves; blocked synthetic domain returns NXDOMAIN.
- UDP and TCP DNS, IPv4/IPv6, truncation/TCP fallback.
- Upstream socket is protected; no loop.
- Screen-off, Doze, battery saver, reboot, force-stop, VPN revocation.
- Airplane mode and network handoff.
- DoH/DoT/custom resolver bypass is observed and documented, not “fixed” by interception.
- No query/domain in logs, notification, crash output, or database.
- Foreground notification is non-sensitive and dismissibility matches platform rules.
- State is `UNVERIFIED` until health checks pass.

### 3.6 Compose/UI

- Loading, content, empty, offline-cache, error, permission-denied, account-disabled.
- Every state label/icon/colour combination; no colour-only.
- Long device/contact names and long localized strings.
- 320 dp width, 200% font, dark theme, RTL/pseudo-locale.
- Destructive confirmation for contact remove and device removal.
- No raw key ID, token, SMTP error, or internal code on screen.
- Timestamp accessible label includes absolute date/time.

### 3.7 Accessibility

Required checks:

- TalkBack traversal and labels for every primary flow.
- Switch Access or keyboard focus order and visible focus.
- Live-region announcements for async state changes, not every tick.
- 200% font scaling without clipping or hidden actions.
- 320 dp width and scrollable bottom sheets.
- Contrast for all five state treatments and semantic text.
- Reduced-motion behavior.
- Safe-area/bottom-navigation insets.
- Error messages associated with fields and announced.

No TalkBack, VoiceOver, Switch Access, browser, 320 dp, 200% font, or hardware test has been performed in this planning task.

### 3.8 Web token pages

- GET never accepts/unsubscribes.
- POST confirmation path success/failure.
- Token removed from address bar before interaction.
- No token in proxy/application/analytics logs or Referer.
- Invalid/expired/used/revoked all generic.
- 320 px width, 200% zoom, keyboard-only, screen reader, no-JS behavior.
- CSP blocks inline/third-party scripts; no external fonts/assets.
- Mail-scanner prefetch does not mutate.
- One-click unsubscribe unsupported is explained.

### 3.9 Security

- Manifest: no Accessibility/notification-listener permissions; exported components minimized.
- No plaintext token in storage; no private key export.
- Log capture across all flows; no secrets/PII/DNS.
- Backup/extraction excludes session/contact data.
- TLS validation; no cleartext; debug interceptor absent in release.
- Dependency/license scan; no analytics/tracking SDK.
- Token-page headers and script inventory.
- Blocklist artifact signature/provenance (once PLAN-02 exists).

---

## 4. Device matrix

Minimum planning matrix (final matrix requires approval):

| Dimension | Values |
|---|---|
| API level | Proposed minimum 26; 29; 31; 33; current stable/target |
| OEM | Google/Pixel; Samsung; one additional aggressive-battery OEM |
| Form factor | Phone; small width (320 dp equivalent); tablet/large screen if supported |
| Network | Wi-Fi, mobile, airplane, IPv6-only, captive portal, high-latency |
| Power | Normal, battery saver, Doze, low battery |
| Lifecycle | Fresh install, upgrade, reboot, force-stop, VPN revoke, uninstall/reinstall |
| Accessibility | TalkBack, Switch Access, 200% font, reduced motion |

No hardware is available in this environment. Device results must be recorded with model, API, build, and exact steps; emulator results are not hardware validation.

---

## 5. CI and local checks

Proposed gates, to be adapted to the repository's actual CI:

```bash
# from android/ once it exists
./gradlew lint detekt testDebugUnitTest
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest   # requires emulator/device
```

Additional gates:

- Compose UI tests on a representative emulator.
- Backend contract fixtures regenerated/compared rather than hand-edited.
- Dependency/license scan.
- Release build with minification; verify no debug logging/network interceptor.
- Web token-page checks in a browser matrix.

No command above has been run because `android/` does not exist.

---

## 6. Release gates

How to configure and build the signed production APK:
[release-build.md](release-build.md).

A build is not releasable until:

1. M1–M9 acceptance criteria are met, with PLAN-01 resolved for visual acceptance.
2. PLAN-02 and PLAN-03 are resolved or the affected filtering claims are removed and the limitation is explicit.
3. Unit, contract, instrumentation, and UI tests pass on the final commit.
4. Device matrix results are recorded, including failures and limitations.
5. Accessibility checks are recorded; no unresolved blocker in primary flows.
6. Security/privacy review passes: no secrets/PII/DNS in logs, no analytics, no backup leakage, manifest minimal.
7. Legal/privacy copy is approved; no unsupported claim of universal image/video filtering.
8. Web token pages meet headers, confirmation-first, redaction, and browser tests.
9. Store data-safety/privacy disclosures match actual behavior.
10. Release signing, versioning, rollback, and staged rollout ownership are assigned.

A release candidate must not be described as “fully verified” if hardware, browser, accessibility, or token-page tests are missing.

---

## 7. Manual test record template

```text
Build:
Device/model:
API level:
OEM/build:
Network:
Test:
Steps:
Expected:
Observed:
Status: PASS | FAIL | BLOCKED
Evidence:
Privacy-sensitive data observed? (none required)
```

---

## 8. Release rollback

- Android app rollback: ship a previous version; do not silently disable local policy.
- Policy rollback: publish a new higher version with older content; never lower a device's stored version.
- Blocklist rollback: signed artifact version + last-known-good; no unsigned hotfix.
- Token pages: retain last known-good static build and proxy config; rollback must preserve redaction and headers.
- Backend contract: no client-side workaround that changes server semantics.

---

## 9. Current verification status

| Check | Status |
|---|---|
| Android build/lint/unit tests | NOT RUN — no project/toolchain |
| Keystore/signature hardware validation | NOT RUN |
| VPN/DNS device tests | NOT RUN |
| TalkBack/Switch Access/browser tests | NOT RUN |
| 320 dp/200% font tests | NOT RUN |
| Web token pages | NOT IMPLEMENTED — no routes/assets |
| Backend tests | NOT RUN in this planning task; implementation and tests inspected |
| Design-package traceability | BLOCKED — PLAN-01 |
