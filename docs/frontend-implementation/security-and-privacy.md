# Guardrail — Client Security and Privacy

**Status:** Planning baseline. No Android or web control has been implemented or tested. Statements marked REQUIRES VALIDATION depend on device, browser, or platform behavior.

---

## 1. Non-negotiable boundaries

1. No TLS interception, certificate installation, or traffic decryption.
2. No browsing-history, URL, domain, page-title, search, message, screenshot, or keystroke collection.
3. No packet payload inspection and no content classification in the MVP.
4. No Accessibility Service surveillance and no notification-listener surveillance.
5. No covert installation or hidden enrollment.
6. No analytics, advertising, session-replay, or third-party SDK without explicit privacy review.
7. No secrets, tokens, private keys, signatures, or token-bearing URLs in logs, crash reports, or UI.
8. Local enforcement never depends on backend availability.
9. The backend is never in the DNS hot path.
10. A missing heartbeat is never presented as tampering.

---

## 2. Data inventory

| Data | Where it lives | Why | Retention/removal |
|---|---|---|---|
| Account email | Backend; not cached beyond session display | Sign-in/account identity | Backend policy; no client analytics |
| Access token | Android process memory only | API authorization | Cleared on process death/sign-out |
| Refresh token | Android Keystore-encrypted DataStore | Session renewal | Cleared on sign-out/reuse/expiry |
| Device private key | Android Keystore | Sign heartbeats/events | Non-exportable; invalidated on uninstall/factory reset |
| Device public key, `device_id`, `key_id` | Backend; IDs cached locally | Enrollment/identity | Key ID not displayed |
| Policy snapshot/ETag | Room/file cache | Offline enforcement | Kept while enrolled; removed on app data clear |
| Cached device/contact display data | Room | Offline UI | Cleared on sign-out or app data clear as appropriate |
| Protection state, last check-in, policy version | Local cache + backend | Honest status | Local cache overwritten; no history |
| Event queue | Room, bounded | Retry signed protection events | Deleted after acceptance/expiry policy |
| Contact email/name | Backend; limited local cache | Owner contact management | Removed with contact/account; never logged |
| Delivery status | Backend; local cache | Activity display | 100 recent rows server-side |
| DNS queries | In-memory processing only | Filtering decision | Never persisted or logged |
| VPN health signals | In-memory/derived | State evaluation | No browsing detail |

No client database stores domains, URLs, page titles, searches, messages, screenshots, or keystrokes.

---

## 3. Threat model for the client

| Threat | Impact | Mitigation | Residual risk |
|---|---|---|---|
| Malware steals refresh token | Account takeover | Keystore-encrypted storage; access token memory-only; rotation/reuse detection | Compromised unlocked device |
| Malware extracts device private key | Forged heartbeats | Non-exportable Keystore key; StrongBox where available | Rooted/compromised OS |
| Token in URL/log/crash | Account takeover | No token in app routes; redaction; no analytics; no query logs | OS/vendor logging outside app control |
| Replay of heartbeat/event | False history/alerts | Server sequence/timestamp/signature; client persists sequence | Clock manipulation/root |
| User disables VPN | Lost enforcement | Honest `DISABLED`; no covert countermeasure; OS consent model | User intent cannot be prevented |
| Force-stop/uninstall | Monitoring gap | `OFFLINE_OR_UNREACHABLE`/unknown cause; no tamper claim | Cannot distinguish malice from breakage |
| DNS bypass via DoH/DoT/custom resolver | False sense of filtering | Document limitation; do not claim universal filtering | Unavoidable in DNS-only design |
| Malicious blocklist/update | Wrong blocking/legal exposure | License/provenance review; signed artifact; rollback | Upstream list quality |
| Contact-token phishing | Unauthorized acceptance | Single-use/expiring tokens; generic errors; HTTPS; no GET mutation | Email account compromise |
| Mail scanner prefetch | Premature action | Token pages require explicit POST | Scanner may still fetch GET safely |
| Proxy logs token query | Token exposure | Strip query before logging; no third-party logs | Misconfigured proxy |
| Accidental PII in logs | Privacy harm | Central redaction; no body logging; tests | Third-party OS logs outside control |
| Overclaiming protection | Safety harm | Bounded copy; state evaluator; capability matrix | Platform limitations |

---

## 4. Android key and credential handling

### 4.1 Device key

- EC P-256 in Android Keystore, `SHA256withECDSA`, private key non-exportable.
- `setUserAuthenticationRequired(false)` for background heartbeats; do not bind to biometrics unless a later design proves background behavior.
- StrongBox optional; attempt only when reported supported, fall back without a hardware-backed claim.
- Public key: base64 of SPKI DER. Do not use JOSE raw `r||s`.
- Key invalidation is a recovery event; never silently create a new identity under the old device record.

### 4.2 Session tokens

- Access token in memory only; no disk, no backup, no logs.
- Refresh token encrypted with AES-GCM using a Keystore key; store ciphertext/IV/version in DataStore.
- No tokens in URLs, intents, deep links, notifications, or clipboard.
- Single-flight refresh; reuse detection clears the session.
- Logout clears local material even if the network call fails.

### 4.3 Local files

- `android:allowBackup="false"` and extraction rules exclude session/contact/policy data.
- Room contains only what the UI needs; no DNS history.
- Debug builds may use a localhost exception; release denies cleartext.
- Do not log database contents or dump Room in crash reports.

---

## 5. DNS/VPN privacy

- `VpnService` captures DNS only via a synthetic resolver host route. It does not route all traffic into a userspace stack.
- Upstream sockets use `VpnService.protect()`.
- Query processing is in memory; no per-query logs, metrics labels, analytics events, or crash breadcrumbs.
- Blocked responses are synthetic NXDOMAIN; no HTTP block page.
- The persistent notification contains no domain, contact, or alert detail.
- The app does not use Accessibility Service, notification listener, screen capture, or a local proxy.
- DoH/DoT and apps with hardcoded resolvers may bypass the tunnel; this is disclosed and is not “fixed” with interception.
- The app must not claim to block explicit images/video inside apps, because DNS filtering cannot establish that.

---

## 6. Network security

- HTTPS only; system trust by default.
- Certificate pinning is **not** in the first release unless a rotation/backup-pin procedure is owned and approved. A bad pin is an outage; an unowned pin is worse than none.
- No cleartext fallback; no user-added CA trust for the app.
- Timeouts and bounded retries; no retry storm.
- Treat all API responses as untrusted input: validate schema/enums and bound payloads.
- 503 is retryable; 401/403/404/409/422 are not blindly retryable.
- No server-controlled URL fetching or WebView navigation from API data.

---

## 7. Token-page security (web workstream)

The full plan is in [`web-token-pages.md`](web-token-pages.md). Non-negotiables:

- Same-origin hosting at `API_BASE_URL`; `/api/v1/*` proxies to FastAPI.
- GET displays confirmation only; POST performs accept/decline/unsubscribe.
- Token captured then removed from the address bar with `history.replaceState`.
- `Referrer-Policy: no-referrer`; `Cache-Control: no-store`; restrictive CSP; no third-party scripts/fonts/analytics.
- Proxy/application/access logs redact or omit query strings for token routes.
- Generic invalid/expired/used/revoked response.
- No token in localStorage, cookies, analytics, error reports, or outbound links.

---

## 8. Logging and observability

Allowed in release logs:

- Stable event names such as `heartbeat_rejected`.
- Non-sensitive durations/counts.
- Device/contact ID digests only where operationally necessary.
- Error categories, not response bodies.

Forbidden:

- Authorization headers, access/refresh tokens, invitation/unsubscribe tokens.
- Private/public keys, signatures, canonical payloads.
- Contact emails, names, device names, token URLs.
- DNS queries, domains, resolved IPs, page titles, search terms.
- Full request/response bodies for auth, contacts, heartbeat, events.
- Analytics identifiers or advertising IDs.

Debug HTTP logging must be disabled in release and must redact sensitive headers even in debug. No crash-reporting SDK is planned; if added later, it needs a redaction test and privacy approval.

---

## 9. Supply chain and dependencies

- Every dependency requires approval under `AGENTS.md`; no analytics/ads SDK.
- Use locked versions and dependency verification where the Gradle setup supports it.
- Review licenses for fonts, icons, and blocklists. The brand kit has no font binaries; do not ship fonts without a license review.
- No dynamic code loading, plugin downloads, or remote WebView content.
- Blocklist artifacts require provenance, license, redistribution rights, content hash, signature, update path, and rollback. A device must verify before applying.
- No blocklist is vendored by this plan; PLAN-02 remains open.

---

## 10. Abuse, consent, and interpersonal risk

- Enrollment explains what is filtered, what is reported, who can see it, and how to turn it off.
- No covert install, no Accessibility-based monitoring, no notification-listener monitoring.
- Contacts see protection state/delivery, never browsing data.
- Either party can revoke; owner removal is immediate and hard-deletes PII.
- `DISABLED` is factual and neutral; no shaming.
- A missed heartbeat is “not reporting,” not “tampering.”
- The product cannot determine intent and must not imply it.

---

## 11. Security verification gates

Before release:

1. Manifest permission/exported-component review.
2. Keystore instrumentation on minimum/current API and at least two OEMs.
3. Signature vectors match backend; no private key export.
4. Token storage inspection: no plaintext refresh/access token.
5. Log capture during auth, enrollment, heartbeat, event, contacts, and token-page flows; assert no secrets/PII.
6. Proxy/network capture confirms HTTPS and no token query in logs.
7. Backup/extraction test confirms session/contact data excluded.
8. Dependency/license scan; no analytics/tracker SDK.
9. Accessibility and privacy review against the copy shipped.
10. Web token-page header/script/network inspection.

No item is VERIFIED until executed with recorded evidence.

---

## 12. Accepted residual risks

- A rooted/compromised device can defeat local enforcement or extract data.
- A user can disable the VPN; the product reports it rather than preventing it.
- DNS-only filtering cannot intercept DoH/DoT/hardcoded resolvers or inspect content.
- iOS background execution cannot guarantee Android-like heartbeat cadence.
- Self-hosted operators can access their database; this is disclosed.
- Email providers see recipient address and message metadata.
- No hardware-backed key claim is made until validated.
