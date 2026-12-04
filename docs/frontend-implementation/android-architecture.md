# Guardrail — Android Architecture

**Status:** PROPOSED, planning only. No Android project exists in this checkout. No build, device, Keystore, VPN, accessibility, or battery test has been performed.

**Design traceability:** The approved frontend design package is absent from this checkout (PLAN-01). This document specifies the technical architecture and component responsibilities; it does not invent screen IDs or claim frame-level fidelity.

---

## 1. Platform and technology choices

| Area | Proposed choice | Reason | Status |
|---|---|---|---|
| Language | Kotlin, current stable at implementation time | Matches the specification and the existing architecture. | PROPOSED |
| UI | Jetpack Compose + Material 3 | Declarative UI, accessible semantics, strong state separation, no XML duplication. | PROPOSED |
| Minimum SDK | API 26 (Android 8.0) | Provides notification channels, a mature `VpnService`, WorkManager, and EC Keystore support without carrying obsolete platform behavior. | **PLAN-04 approval required** |
| Compile/target SDK | Latest stable installed at implementation time; target the current Play requirement | Avoids planning against a stale platform level. | PROPOSED |
| Build | Gradle Kotlin DSL, version catalog, convention plugins | One place for versions and module conventions. | PROPOSED |
| DI | Hilt | Standard Android lifecycle-aware DI; test replacement at module boundaries. | PROPOSED |
| Async | Coroutines + Flow; `StateFlow` for UI state | Fits Compose and structured cancellation. | PROPOSED |
| HTTP | OkHttp + kotlinx.serialization | Mature interceptor/authenticator support and explicit JSON models. | PROPOSED |
| Local persistence | Room for cached server state; DataStore for preferences and small secure state | Room for queryable caches; DataStore for atomic scalar state. | PROPOSED |
| Background work | Foreground `VpnService` plus WorkManager recovery/fallback | WorkManager alone cannot provide a five-minute cadence; a VPN service is already a visible foreground service. | **REQUIRES VALIDATION** |
| Navigation | Navigation Compose, type-safe routes | Single-activity Compose app with nested graphs. | PROPOSED |
| Key storage | Android Keystore, EC P-256, non-exportable private key | Matches the backend's `ES256-DER` contract. | **REQUIRES VALIDATION** |
| Images/icons | Vector drawables; no network image loading in MVP | Avoids an image SDK and third-party asset fetches. | PROPOSED |
| Analytics/crash SDK | None | Privacy requirement; no third-party SDK without review. | ACCEPTED constraint |

### 1.1 Dependency policy

No dependency is added by this plan. Implementation must get explicit approval for the Gradle dependency set, including Compose, Hilt, Room, OkHttp, kotlinx.serialization, WorkManager, and test libraries. Prefer AndroidX/JetBrains libraries already implied by the specification. Avoid adding:

- Analytics, attribution, experimentation, or advertising SDKs.
- Crash reporters that upload payloads without a redaction review.
- WebView-based UI for token pages or account flows.
- A second HTTP stack or a second JSON library.

---

## 2. Planned repository/module structure

The Android project is planned under `android/`; it does not exist yet.

```text
android/
  settings.gradle.kts
  build.gradle.kts
  gradle.properties
  gradle/libs.versions.toml
  build-logic/                    convention plugins for Android/library/Compose
  app/                            single activity, application, navigation host, DI entry points
  core/
    model/                        domain models and state enums; no Android UI
    common/                       dispatchers, clock abstraction, result types, redaction
    designsystem/                 color, type, spacing, shapes, components, state badges
    ui/                           shared composables, insets, accessibility helpers
    network/                      OkHttp, JSON DTOs, auth interceptor, error mapping
    security/                     Keystore key store, token encryption, signature service
    database/                     Room entities, DAOs, migrations, cache policies
    datastore/                    preferences, sequence, server-clock offset, onboarding flags
    testing/                      fakes, fixture loaders, test dispatchers
  feature/
    auth/                         welcome, sign-in, create-account, session errors
    onboarding/                   explanation, device naming, VPN consent, first check-in
    home/                         protection summary, last-known state, next actions
    protection/                   protection detail, limitations, policy status
    devices/                      device list and detail, removal confirmation
    accountability/               contacts, invite, contact detail, preferences
    activity/                     delivery activity and status explanations
    settings/                     account, privacy, legal, about, sign-out
  service/
    vpn/                          VpnService, DNS engine, policy application, health monitor
    telemetry/                    heartbeat scheduler, event queue, sync coordinator
  testing/
    contract-fixtures/            JSON fixtures derived from implemented API behavior
```

### 2.1 Module rules

- `core:model` has no Android or network dependency.
- `core:network` owns wire DTOs and mapping to domain models. DTOs never appear in UI state.
- `core:security` is the only module that touches Keystore key material.
- `service:vpn` owns the packet path and policy engine. It must not call Compose or navigation.
- `service:telemetry` owns signed heartbeat/event scheduling and the durable event queue.
- Feature modules depend on domain/network/design-system but not on each other.
- `app` wires navigation, DI, and process-level lifecycle.

---

## 3. Application and navigation architecture

Single-activity Compose app with three top-level graphs:

1. **Auth graph** — welcome, create account, sign in, session-expired/account-unavailable states.
2. **Onboarding graph** — bounded protection explanation, device naming, OS VPN consent, first policy fetch, first verified state, optional contact invitation.
3. **Main graph** — Home, Accountability, Activity, Settings, with nested detail screens.

Proposed top-level destinations:

| Destination | Responsibility |
|---|---|
| Home | Current/last-known protection state, last check-in, policy version, immediate recovery action. |
| Protection details | What is enforced, what is not, policy details, limitations, state history warnings. |
| Devices | Owned device list and detail; removal. Removal is server-side revocation, not remote wiping. |
| Accountability | Contact list, invite, pending/accepted/revoked state, per-class owner permissions. |
| Activity | Alert-delivery activity only; invitation delivery is excluded. |
| Settings | Account pause, notification preferences, privacy/limitations, legal, sign-out. |

Navigation requirements:

- Type-safe route arguments; no raw JSON or token in navigation arguments.
- Onboarding is not dismissible into a false “protected” Home.
- If the session is expired, preserve local enforcement and show a non-blocking re-authentication path; do not stop the VPN merely because the account token expired.
- If the account is disabled, enforcement continues locally; only server reporting and remote management are unavailable. Show an authorization issue, not `DISABLED`.
- Deep links are not used for contact tokens. Contact links open the web token pages, not the Android app.

The final screen inventory and copy must be reconciled with the restored design package (PLAN-01) before UI implementation.

---

## 4. State and presentation architecture

Each feature uses:

```text
UI event -> ViewModel -> use case/repository -> local cache and/or API
                         |
                         +-> immutable UiState via StateFlow
                         +-> one-shot effects for navigation, snackbars, permission prompts
```

Rules:

- A `UiState` distinguishes `loading`, `content`, `empty`, `offline-cache`, and `error`.
- Server data and local observations are separate. A cached “Protected” is never rendered as current until the most recent local verification is shown with its timestamp.
- `OFFLINE_OR_UNREACHABLE` is rendered as “Last applied policy” plus “Current enforcement not verified,” not as a protection success.
- No composable decides whether protection is active. It renders an evaluated state from a single state evaluator.
- Relative timestamps are generated from an injectable `Clock` so tests are deterministic.
- All user-visible strings come from resources; no concatenated sentences.

---

## 5. Design system

### 5.1 Brand tokens

Use `Guardrail-Brand-Kit/tokens/guardrail-tokens.json` as the source palette:

- Primary blue: `primary-50…900`.
- Midnight/secondary: `secondary-50…900`.
- Signal cyan: `accent-cyan-100…700`.
- Ultraviolet: `accent-violet-100…700`.
- Semantic success, warning, error, and neutral ramps.
- Spacing base 4 dp; radii 8, 12, 20, 28 dp.
- Display: Poppins; body: Inter; mono: JetBrains Mono.

The brand kit does not contain font binaries. Do not fetch Google Fonts at runtime. Until licensed font files are added to the app, use the platform sans-serif fallback and record the visual difference. Fonts must never be loaded from a third-party CDN on token pages.

### 5.2 Protection-state presentation

The state is communicated by **label + icon + text + colour**, never colour alone.

| State | User-facing label | Proposed semantic treatment | Icon cue |
|---|---|---|---|
| `PROTECTED` | Protected | success-700 on success-50 | shield/check |
| `DEGRADED` | Partly protected | warning-700 on warning-50 | shield with dash |
| `UNVERIFIED` | Checking protection | primary-700 on primary-50 | question/checking |
| `DISABLED` | Protection off | neutral-700 on neutral-100; neutral, not red | power/off |
| `OFFLINE_OR_UNREACHABLE` | Not reporting | neutral-700 on neutral-50; not error red | cloud-off |

Requirements:

- Verify every text/background pair against WCAG AA at the final token values; do not assume the palette passes.
- `warning-500` is not used as text on `warning-50`; use the 700 step or darker.
- State badges include `contentDescription` and a visible label.
- The same state component is used on Home, device detail, and protection details.
- `DISABLED` must not use alarm red, “failed,” “violated,” or accusatory copy.
- `OFFLINE_OR_UNREACHABLE` must not use a tamper icon or “removed” language.

### 5.3 Components

Expected shared components:

- `ProtectionStateCard`
- `StateBadge`
- `LastKnownPolicyBlock`
- `TimestampText` (relative + accessible absolute)
- `ContactStatusRow`
- `PreferenceToggleRow`
- `DeliveryStatusRow`
- `InlineError` / `FullScreenError`
- `ConfirmationSheet`
- `PermissionRationaleCard`
- `EmptyState`
- `OfflineBanner`

Components use Material 3 semantics but Guardrail tokens rather than stock dynamic colour. Dynamic colour is disabled to preserve brand and contrast.

### 5.4 Typography and layout

- Use `sp` for all text; never fixed `dp` text sizes.
- Support 200% font scale without clipping; avoid fixed-height cards around text.
- Use `WindowInsets` for status/navigation bars and safe areas.
- Bottom navigation uses a scroll-aware inset; content must not sit beneath it.
- Minimum touch target 48×48 dp.
- Layout must work at 320 dp width, in portrait and at large font scale, with scrolling rather than truncation.

---

## 6. Networking, authentication, and session lifecycle

### 6.1 Client configuration

- `API_BASE_URL` comes from build configuration; no production hostname is committed.
- HTTPS only. `android:usesCleartextTraffic="false"`; a debug-only network security exception may permit a local emulator host, never release.
- Connect/read/write timeouts are explicit; no infinite call.
- JSON uses explicit DTOs with unknown fields ignored for forward-compatible additive changes. Unknown enum values are handled as an explicit error, not silently mapped to a safe-looking state.
- Error envelope: `{"error":{"code","message","fields"?}}`. UI maps stable codes to localized strings; it does not display server messages as final copy.
- No certificate pinning in the first release unless a certificate rotation and backup-pin procedure is approved. System trust plus TLS is the baseline; pinning without operations ownership creates an outage risk.

### 6.2 Token lifecycle

- Access token: kept in memory only, 15-minute lifetime.
- Refresh token: opaque, 30-day lifetime, stored encrypted at rest.
- Refresh is single-flight: one mutex/authenticator refresh at a time; concurrent 401s await the same result.
- On a normal 401, refresh once and replay the original request. On refresh failure, clear the session and route to sign-in.
- On `token_reuse_detected`, discard the entire pair and require sign-in. Never retry the old refresh token.
- On `account_disabled`, stop server-dependent actions and show an account state. Do not disable local DNS enforcement and do not relabel it `DISABLED`.
- On `503 service_unavailable`, retry with bounded backoff. Do not re-enroll, discard the policy, or treat it as an auth failure.
- Logout calls `/auth/logout` with the refresh token, then clears local session material. A network failure must still allow local sign-out; the server token expires or can be revoked later.

### 6.3 Server clock

Signed heartbeat timestamps must be within ±120 seconds of database time. Use the HTTP `Date` response header, when present, to maintain a conservative server-clock offset. Do not silently rewrite a timestamp after signing. If the offset cannot be established and the server rejects the timestamp, show a “Check this phone’s date and time” recovery state rather than pretending the heartbeat succeeded.

---

## 7. Secure storage and device identity

### 7.1 Device signing key

- Generate an EC P-256 keypair in Android Keystore with `SHA256withECDSA` signing.
- Private key is non-exportable. Do not request user-authentication binding for the background heartbeat key; the heartbeat must work while the screen is off.
- StrongBox is optional. Attempt only if the device reports support, and fall back without claiming hardware backing.
- Export the public key as SPKI DER, base64-encode it, and register exactly that canonical form.
- Store `device_id`, `key_id`, `algorithm`, and enrollment metadata in DataStore.
- If the key is invalidated (factory reset, keystore reset, biometric changes if auth-bound), the app must detect signing failure and require re-enrollment; it must not invent a new device silently.

### 7.2 Other secrets and cached data

- Encrypt the refresh token with an AES-GCM key held in Keystore; store only ciphertext, IV, and version metadata.
- Do not persist access tokens, raw invitation tokens, signatures, or private key material.
- Disable Android backup and device-transfer extraction for app data containing session or contact PII.
- Room may cache contact names/emails and device names because the UI needs offline access. Minimize fields; never cache DNS query history because it is never collected.
- Clear caches and cryptographic material on sign-out only after confirming the user’s intent. Local enforcement policy may remain so filtering does not stop merely because the session ended; it must be tied to an enrolled device and be removable by uninstall.

### 7.3 Signature production

Canonical heartbeat bytes, exactly:

```text
guardrail-signature-v1
device_id=<uuid>
key_id=<uuid>
sequence=<int>
timestamp=<YYYY-MM-DDTHH:MM:SSZ>
protection_state=<wire-token>
vpn_state=<wire-token>
network_state=<wire-token>
policy_version=<int>
```

- LF separators, no trailing newline, ASCII.
- Use lowercase UUIDs, decimal sequence, exact seconds, lowercase wire enums.
- Sign the exact string sent; never normalise after signing.
- Base64 standard encoding of the DER ECDSA signature.
- Event bytes use the backend's `guardrail-event-v1` layout and metadata digest; the client must share one canonicaliser with tests, not duplicate string assembly in UI code.

---

## 8. Device enrollment

Flow:

1. Authenticate and obtain a token pair.
2. Generate the device key in Keystore.
3. Collect a user-visible device name and platform metadata.
4. `POST /api/v1/devices/register` with `platform="android"`, `os_version`, `app_version`, `enrollment_mode="consumer"`, `algorithm="ES256-DER"`, and base64 SPKI public key.
5. Persist returned `device_id`, `key_id`, `algorithm`, and enrollment timestamp.
6. Fetch/apply policy only after enrollment.
7. Request VPN consent through the system dialog.
8. Send the first signed heartbeat only after local verification.

Rules:

- A 200 response is an idempotent retry; treat it as success and keep the returned IDs.
- A 409 `key_already_registered` is not retried blindly. The key belongs to another account/device or a revoked device; require support/recovery, never generate a second key under the same enrollment attempt.
- A 409 `device_limit_reached` is a product limit, not a transient error.
- A 403 `account_disabled` stops enrollment; do not loop.
- Never surface `key_id`, public key, or private material in user-facing UI or logs.
- Revocation is soft and server-side. Device removal does not remotely wipe the phone and does not claim to disable filtering remotely.

---

## 9. VPN and DNS enforcement

### 9.1 Enforcement boundary

The MVP is a **DNS filtering service**, not a content-inspection or TLS-intercepting proxy.

- `VpnService` captures DNS traffic only.
- No TLS interception, certificate installation, packet payload inspection, or browsing-history storage.
- No Accessibility Service or notification-listener surveillance.
- Non-DNS traffic must not be routed into a userspace tunnel that the app cannot forward. Use a split-tunnel DNS design: a synthetic resolver address with a host route, not a default route.

### 9.2 Proposed packet path

```text
system/app DNS query
  -> TUN interface (synthetic DNS address, host route)
  -> DNS parser (UDP 53, TCP 53, IPv4/IPv6)
  -> domain normaliser (lowercase, trailing dot, IDNA/punycode)
  -> local policy decision
       -> allow: resolve via protected upstream socket
       -> block: synthetic NXDOMAIN (no block page)
  -> response to TUN
```

Implementation requirements:

- Protect upstream sockets with `VpnService.protect()` to avoid a routing loop.
- Support UDP and TCP DNS; handle truncation and TCP fallback.
- Bound query size, response size, concurrent queries, and timeouts.
- Do not log query names, resolved addresses, or per-domain decisions.
- Do not keep a browsing history. An in-memory TTL cache is acceptable; it must not be persisted as a user history.
- The synthetic resolver address is a private address chosen after checking for local route collisions. It must be documented in code and tests.
- The app cannot intercept apps that use their own DNS-over-HTTPS/TLS resolver or hardcoded resolvers outside the captured route. This limitation is shown in Protection details; it is not hidden behind a “blocks all adult content” claim.

### 9.3 Policy engine

The policy engine is local and synchronous with respect to the packet path:

- Immutable in-memory policy snapshot, swapped atomically after validation.
- Domain normalization and allowlist/blocklist lookup must be deterministic and unit-tested against conformance vectors.
- A missing/corrupt policy must not silently allow everything while the UI says Protected. The state becomes `UNVERIFIED` or `DEGRADED`, and an eligible `filtering_unavailable` event is queued.
- Block response is a normal DNS negative answer; no HTTP block page and no query detail.

### 9.4 Service lifecycle and state

- `VpnService.prepare()` consent is requested only after an explanation screen.
- If consent is denied, state is `DISABLED`, with neutral copy.
- The service uses a persistent, low-detail foreground notification. It must not show domains, contact names, or alert bodies.
- If the OS or user revokes the VPN, `onRevoke()` updates local state to `DISABLED`; no tamper accusation.
- After reboot, state is `UNVERIFIED` until the interface, resolver, policy, and health checks are all re-established.
- Always-on VPN is a user/OS setting; the app must not claim it can force it on a consumer device.
- WorkManager is a recovery/fallback mechanism, not a five-minute exact scheduler.
- On process death, the service must restart only through supported lifecycle paths; no hidden persistent process.

### 9.5 Health verification

`PROTECTED` requires all of:

1. VPN interface established.
2. Synthetic DNS route present.
3. Resolver loop running and responsive to a local self-check that does not contain a user domain.
4. A valid policy snapshot applied.
5. No unresolved fatal engine error.

If any condition is false, report `DEGRADED` or `UNVERIFIED` as appropriate. The app must never infer `PROTECTED` from “service started.”

---

## 10. Policy synchronization and application

- `GET /api/v1/protection/policy?device_id=...` with `If-None-Match`.
- Store the last valid snapshot and ETag. A 304 keeps the current snapshot.
- A 200 is a full snapshot; validate all fields before applying.
- Apply atomically: parse → validate → build immutable engine snapshot → swap → persist → acknowledge.
- Persist only after a successful apply; send the applied `policy_version` in the next heartbeat.
- If apply fails, keep the last valid snapshot and report the failure state/event. Never acknowledge a version that was not applied.
- Policy does not expire for offline enforcement. A stale policy may produce `DEGRADED` after the backend tolerance, but the device keeps enforcing.
- `custom_allowlist`/`custom_blocklist` are empty by backend contract and must not be invented locally.
- **No blocklist artifact endpoint exists.** The policy's `adult_content`/`adult_ads`/`known_proxies` flags do not carry domains. M5 cannot ship a real filter until PLAN-02 is resolved with a licensed, versioned, signed artifact or an approved bundled-list strategy.
- `safe_search` and `youtube_restricted_mode` cannot be enforced by DNS alone. Until a capability contract or supported platform mechanism exists, the client must not acknowledge them as applied and must not claim them in UI (PLAN-03).

---

## 11. Heartbeat, status, events, and recovery

### 11.1 Scheduler

- While the VPN service is active, a coroutine loop sends a signed heartbeat every five minutes, subject to OS restrictions.
- WorkManager provides a 15-minute minimum periodic fallback and one-off retry after boot/network changes.
- No exact alarms and no wake-lock loop. Battery optimization behavior is an OEM limitation, not something the app can promise away.
- A heartbeat is sent only after local state evaluation; the claimed state is one of `protected`, `degraded`, `unverified`, `disabled`.
- Do not send `offline_or_unreachable`; the server derives it.

### 11.2 Sequence and clock

- Persist the next sequence before sending, so a crash skips a value rather than reusing one.
- Use a monotonic local counter; never derive sequence from time.
- Use the server-clock offset for the timestamp; format exactly to seconds with `Z`.
- A `sequence_conflict` is a bug or a stale copy of app state: stop, re-read server status, and require recovery; do not increment in a tight loop.
- A `sequence_replayed` is treated as a superseded report; refresh status and continue.
- `timestamp_out_of_window`: refresh clock offset, show a time-recovery state, retry once with a new sequence.
- `duplicate: true` is success; do not create an event or notification for it.

### 11.3 Events and durable queue

- Queue protection events locally in Room with a UUID `client_event_id`, event type, timestamp, protection state, policy version, evidence, and signature state.
- Cap the queue (for example 100 events); drop oldest non-critical only with an explicit policy, never silently lose a tamper/integrity event without recording the drop.
- Send one event per request with bounded retry and exponential backoff + jitter.
- A 200 duplicate marks the local event as accepted. A 409 conflict marks it as invalid and requires diagnosis; do not keep retrying identical bytes.
- Events never change the device's protection state locally or on the server.
- Only allowlisted evidence keys are sent. No domains, URLs, page titles, or free text.

### 11.4 State evaluation and offline display

- The device evaluates local state from actual components; the server response may downgrade it, never upgrade it.
- `UNVERIFIED` is used after boot, restored state, or before health checks complete.
- `DISABLED` is only user/OS-intentional; an account authorization failure is not `DISABLED`.
- If the backend is unreachable, keep enforcing from the last valid policy and display:
  - “Last applied policy”
  - configured rows, not current enforcement claims
  - policy version
  - last successful check-in
  - “Current enforcement not verified” when the app cannot verify current local health or the server view is stale.
- Do not queue old heartbeats to replay later; they would misrepresent current state. Send a fresh heartbeat on reconnect.

---

## 12. Contacts, consent, preferences, and activity

- Owner-authenticated endpoints only; there is no contact account or contact read surface in the app.
- Contact list shows name, email, verification status, consent timestamp, invitation expiry.
- Invite returns a pending summary; the raw token is never returned. UI says the invitation is scheduled/queued, not “delivered.”
- Revoke and remove are distinct: revoke keeps the contact record; remove hard-deletes and cascades queued notifications.
- Per-class consent is set by the contact on the web page; the owner cannot edit it.
- Owner permissions are per class; effective delivery requires both consent and permission.
- `filtering_unavailable` is the delivery class; it maps to the `filtering` consent/permission key.
- `invitation` is a delivery class with no consent key and no unsubscribe header; exclude invitation rows from Activity.
- Activity shows only alert-delivery rows: offline, disabled, tampered, filtering_unavailable, recovery. `sent` is displayed as “Accepted by email relay,” never “Delivered.”
- No push, SMS, resend, event history, or contact read surface is planned because the backend does not implement them.

---

## 13. Error, logging, and privacy boundaries

### 13.1 UI error mapping

| Condition | UI behavior |
|---|---|
| No connectivity / timeout | Keep cached content, show offline/last-known banner, retry with backoff. |
| 401 `invalid_token` | Refresh once; on failure, sign-in required. |
| 401 `token_reuse_detected` | Clear session, explain that the session ended, sign in again. |
| 403 `account_disabled` | Account issue; local filtering continues; no `DISABLED` relabel. |
| 404 `device_not_found` / `device_revoked` | Device is no longer manageable; explain removal and re-enrollment. |
| 409 device/key conflict | Do not retry blindly; show recovery/support path. |
| 409 sequence/timestamp | Recover sequence/clock; do not spam. |
| 422 | Treat as a client contract bug; report a generic failure, not raw fields. |
| 429 | Honor `Retry-After`; show retry time. |
| 503 | Retry later; keep local enforcement and cached data. |
| Invalid token page response | Handled by web pages, not Android. |

### 13.2 Logging

- Release builds log only stable event names and non-sensitive IDs/digests where necessary.
- Never log Authorization headers, refresh tokens, raw tokens, signatures, public/private keys, contact emails, token URLs, DNS queries, resolved domains, or response bodies containing those fields.
- Network logging interceptors are debug-only and must redact sensitive headers. They must not log request bodies for auth, contacts, heartbeat, or events.
- No analytics, no session replay, no crash payload upload. If crash reporting is later proposed, it needs a privacy review and a redaction test.

---

## 14. Accessibility, responsive behavior, and localization

- TalkBack-compatible semantics for every state card, toggle, chart-free status, and error.
- Announce asynchronous state changes with a polite live region; do not announce every countdown tick.
- Visible focus for keyboard/switch access; logical focus order.
- 48 dp minimum targets; 320 dp width; 200% font scale; scrolling content and bottom sheets.
- No colour-only state; icons/text accompany colour.
- Timestamps expose a full localized absolute time in the accessibility label and a relative time visually.
- Reduced-motion setting disables non-essential transitions.
- Safe-area and bottom-navigation insets are respected.
- Strings externalized; no concatenation; plurals via resources; RTL layouts; protocol values use `Locale.ROOT`.
- Use `java.time` with the user’s locale/time zone for display; UTC for wire values.

These are requirements, not evidence. No TalkBack, Switch Access, 320 dp, 200% font, or hardware test has been run.

---

## 15. Explicit non-goals

- Full-tunnel traffic forwarding, TLS interception, or packet payload inspection.
- Blocking explicit images/video inside arbitrary apps.
- Bypassing OS VPN consent, always-on settings, or uninstall controls.
- Covert installation or surveillance.
- Remote wipe or remote disabling of filtering from the backend.
- Accessibility-service or notification-listener monitoring.
- FCM push, because the backend has no push transport.
- In-app contact consent editing, contact accounts, invitation resend, password reset, account deletion, or profile editing, because those contracts do not exist.
- Claiming hardware-backed key storage before physical validation.
