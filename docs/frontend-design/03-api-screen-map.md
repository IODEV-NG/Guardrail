# Guardrail — API-to-Screen Map

**Status:** Design mapping against the implemented M1–M7 contract. No API change is proposed
or implied by this document.

Source of truth: `docs/frontend-api-handoff.md`, `backend/app/api/v1/*`, and
`backend/app/schemas/*`. Base path is `/api/v1`; health is `GET /healthz`.

## 1. Endpoint ownership by surface

| Endpoint | Used by | Purpose / fields actually used |
|---|---|---|
| `POST /auth/register` | AUTH-02 | `email`, `password`; always `202 {status:"accepted"}`. |
| `POST /auth/login` | AUTH-03 | `access_token`, `refresh_token`, `expires_in`, `token_type`; tokens go to secure storage. |
| `POST /auth/refresh` | Launch, silent refresh, AUTH-04 | Rotating pair; `401 token_reuse_detected` forces re-auth. |
| `POST /auth/logout` | SET-04, ONB-01 | Refresh token in body; `204`; local clear even if network fails. |
| `POST /devices/register` | ONB-04 | `device_name`, `platform`, `os_version`, `app_version`, `enrollment_mode`, `algorithm`, `public_key`; response `device_id`, `key_id`, `protection_state`, `enrolled_at`. |
| `GET /devices` | AUTH-03 routing, HOME-01, HOME-03, DEV-01, SET-01 | Full list, no pagination/filtering. `device_id`, `device_name`, `platform`, `status`, `protection_state`, `last_heartbeat_at`, `enrolled_at`, `revoked_at`. |
| `GET /devices/{device_id}` | DEV-02 | Detail adds `key_id`, `algorithm`, `policy_version`; key ID is not shown in UI. |
| `DELETE /devices/{device_id}` | DEV-04 | `204` soft revocation; no contact alert; does not end account session. |
| `GET /protection/policy?device_id=…` | ONB-04, HOME-01, HOME-02 | `adult_content`, `adult_ads`, `safe_search`, `youtube_restricted_mode`, `known_proxies`, `policy_version`, `updated_at`; supports `ETag`/304. |
| `POST /protection/heartbeat` | ONB-04, device background only | Signed device payload; no human UI control. Response is server-evaluated state. |
| `GET /protection/status?device_id=…` | HOME-01, HOME-02, HOME-03, ONB-04/05, DEV-02 | Live evaluated `protection_state`, `last_heartbeat_at`, `heartbeat_age_seconds`, `policy_version`, `policy_version_latest`, `evaluated_at`. |
| `POST /protection/events` | Device background only | Signed event ingest; no read endpoint. |
| `GET /accountability/contacts` | HOME-01, CONT-01/03, ACT-01, SET-01 | `contact_id`, `contact_name`, `contact_email`, `verification_status`, `consent_timestamp`, `invite_expires_at`, `created_at`. |
| `POST /accountability/contacts` | CONT-02, ONB-06 | `{contact_name, contact_email}` → `contact_id`, `status:"pending"`, `expires_at`; raw token never returned. |
| `DELETE /accountability/contacts/{contact_id}` | CONT-04 | `204`; permanent delete; queued notifications/PII cascade. |
| `POST /accountability/contacts/{contact_id}/revoke` | CONT-04 | `204`; suspend; no restore endpoint. |
| `POST /accountability/contacts/{contact_id}/accept` | INV-01 | `{token, consents}`; `200 {status:"accepted"}`; single-use POST. |
| `POST /accountability/contacts/{contact_id}/decline` | INV-01 | `{token}`; `204`; invitation becomes revoked. |
| `POST /accountability/unsubscribe` | UNS-01 | `{token}`; `204`; marks the contact `revoked`, clears both token forms, deletes queued notifications, and retains the contact record and PII. |
| `GET /notifications/preferences` | HOME-01, CONT-01/03, NOTIF-01, SET-01 | `paused`; per-contact `consents` and `permissions` maps for five classes. |
| `PUT /notifications/preferences` | NOTIF-01, NOTIF-02 | `{paused?, contacts:[{contact_id, permissions}]}`; returns full preferences. Cannot change contact consent. |
| `GET /notifications/delivery-status` | HOME-01, CONT-03, ACT-01 | Up to 100 recent rows: `contact_id`, `class`, `status`, `attempts`, `created_at`, `last_error_code` (raw code hidden in UI). |

## 2. Screen-to-endpoint matrix

| Screen | Read | Write | Refresh behavior |
|---|---|---|---|
| AUTH-01 | none | optional refresh | Check secure storage; silent refresh. |
| AUTH-02 | none | `POST /auth/register` | No optimistic account. |
| AUTH-03 | `GET /devices` after login | `POST /auth/login` | Route by active devices. |
| AUTH-04 | none | `POST /auth/refresh` already failed | Clear session. |
| ONB-01 | none | optional logout | Static explanation. |
| ONB-02 | none | none | Name only; key generated after this step. |
| ONB-03 | none | none | System VPN consent. |
| ONB-04 | policy, status | register, heartbeat | Resume failed step. |
| ONB-05 | status | none | Refetch status. |
| ONB-06 | contacts (optional) | invite via CONT-02 | Optional skip. |
| HOME-01 | devices, status, policy, contacts, preferences, delivery | none | Pull-to-refresh all. |
| HOME-02 | status, policy | none | Status refresh. |
| HOME-03 | devices, status after select | none | List refresh. |
| HOME-04 | none | none | Static. |
| CONT-01 | contacts, preferences | none | Pull-to-refresh. |
| CONT-02 | none | invite | Server response only. |
| CONT-03 | contacts, preferences, delivery | none | Refresh on focus. |
| CONT-04 | none | revoke or delete | Server confirmation. |
| INV-01 | none | accept or decline | Token from URL only. |
| INV-02 | none | none | Terminal success. |
| INV-03 | none | none | Terminal error. |
| ACT-01 | delivery, contacts | none | Pull-to-refresh. |
| ACT-02 | none | none | Static. |
| NOTIF-01 | preferences | update preferences | Load then dirty-save. |
| NOTIF-02 | none | update paused | Dialog. |
| DEV-01 | devices | none | Pull-to-refresh. |
| DEV-02 | device detail, status | none | Status refresh. |
| DEV-03 | none | none | Static. |
| DEV-04 | none | delete device | Confirmation. |
| SET-01 | devices, contacts, preferences | none | Best-effort aggregate. |
| SET-02 | none | none | Static. |
| SET-03 | none | none | Local identity. |
| SET-04 | none | logout | Local clear. |
| UNS-01 | none | unsubscribe | Token from URL only. |
| UNS-02 | none | none | Terminal success. |
| UNS-03 | none | none | Terminal error. |

## 3. Data semantics the UI must preserve

### 3.1 Protection status

- `GET /protection/status` is the only live, account-facing state read. Use it for the Home
  hero and state details.
- `GET /devices.protection_state` is a stored, last-reported value. In `DEV-01` and
  `HOME-03`, label it “Last reported,” never “Current.”
- `OFFLINE_OR_UNREACHABLE` is server-derived from missing/stale heartbeat. It is never a
  tamper conclusion.
- `policy_version_latest` may be null. Do not show “up to date” when either policy value is
  unavailable.
- `heartbeat_age_seconds` may be null. Render “No check-in yet,” not “0 seconds ago.”
- A cached status may be shown only with a cache timestamp and a “not live” banner.

### 3.2 Contact consent

Five classes: `offline`, `tampered`, `filtering`, `disabled`, `recovery`.
Defaults: `offline=true`, `tampered=true`, `filtering=false`, `disabled=false`,
`recovery=false`.

An alert is eligible only when:
1. The contact is `accepted` and not revoked.
2. The contact’s `consents[class]` is true.
3. The owner’s `permissions[class]` is true.
4. The account is not paused.
5. Other server-side dedup/quota/state checks pass.

The UI must not promise delivery. It can say “Allowed” or “On” for the two-sided setting.
At invitation, `contact_consents` and `owner_permissions` are both seeded from the same
default map; the owner can change only `owner_permissions` later.
`PUT /notifications/preferences` changes only owner permissions and pause; never render it as
changing what the contact agreed to.

Unsubscribe is a relationship revocation, not only a consent flag. M7 marks the contact
`revoked`, stamps `revoked_at`, clears the invitation and unsubscribe token material, and
deletes queued outbox rows. It retains the contact record, contact PII, and stored consent
map; it does not delete the contact or create an account. The owner must remove the contact
before the same email can be invited again.

### 3.3 Invitations

- `POST /accountability/contacts` returns no raw token and no delivery receipt.
- Invitation status is `pending`; accepted and revoked come from the list.
- Expiry is server-provided; render relative + exact.
- Single-use, expiring, random token; all invalid cases look the same to the contact.
- No resend or reinvite endpoint. The only recovery is remove and invite again; copy must say
  this without pretending a resend button exists. A revoked contact still occupies the
  per-owner email uniqueness slot, so “invite again” is not possible until removal.

### 3.4 Delivery status and class translation

Two related vocabularies exist; they are not interchangeable:

| Purpose | Values |
|---|---|
| Contact consent / owner permission | `offline`, `tampered`, `filtering`, `disabled`, `recovery` |
| Delivery `class` | `offline`, `disabled`, `tampered`, `filtering_unavailable`, `recovery`, `invitation` |

- `filtering_unavailable` is the delivery class. `consent_key()` maps it to the `filtering`
  contact-consent and owner-permission key. Preferences requests must use `filtering`; never
  send `filtering_unavailable` as a preference key.
- `invitation` is a delivery-only class. It is not a consent or permission class. Invitation
  delivery is gated by a pending unexpired invitation, an active unpaused account, and the
  invitation quota. It has no `List-Unsubscribe` header.
- A protection alert uses one of the five alert classes. An invitation is not a protection
  alert even though both appear in notification delivery records.
- Activity is limited to the five protection-alert classes. The API may return `invitation`
  rows; the client filters them out rather than labelling them as alerts.
- Statuses: `pending | retrying | handed_off | sent | dead`. UI labels are Queued, Trying
  again, Handed to email service, Email service accepted, and Couldn’t send.
- `sent` = SMTP relay accepted; not delivered/read. There are no read receipts.
- `handed_off` is an in-flight handoff state, not a completed send.
- `dead` is terminal; recipient is redacted server-side. Do not show an address.
- `last_error_code` is internal; map only to “Delayed” or “Couldn’t send” copy.
- API returns up to 100 rows. No pagination, total, device filter, or date filter. The UI may
  group locally but must not claim a complete history.

### 3.5 Devices

- Active cap is 10 by default. Server returns `409 device_limit_reached`.
- Deletion is a soft revocation. It stamps the device and keys, does not rewrite protection
  state, and sends no contact notification.
- `DeviceSummary` has `protection_state` and `last_heartbeat_at` but no `policy_version`.
  Lists may show “Last reported” state; only `DeviceDetail` carries the applied policy version.
- Removal does not remotely disable local filtering and does not end the account session.
- There is no rename, restore, or transfer endpoint.
- `key_id` and `algorithm` exist in detail but are not user-facing; public keys are never
  returned.

### 3.6 Authentication

- Access token: 900 seconds. Refresh: 30 days, rotating.
- Refresh reuse revokes the family and returns `401 token_reuse_detected`.
- No password reset, email verification, change-password, MFA, or account-deletion endpoint.
- No `/me` or profile endpoint. Any displayed email must come from the last successful
  authentication and be stored securely; it is not server-verified in the UI.
- Registration deliberately does not disclose account existence. The UI must preserve that
  property.

### 3.7 Contact-token page hosting and link construction

Verified M7 behavior:

- The worker builds invitation links as
  `{API_BASE_URL}/accountability/accept?contact_id=<uuid>&token=<opaque>` and unsubscribe
  links as `{API_BASE_URL}/accountability/unsubscribe?token=<opaque>`.
- The API serves only POST JSON routes under `/api/v1`. There is no GET route that serves
  invitation or unsubscribe HTML.
- `API_BASE_URL` is the public deployment base URL. No reverse-proxy or Caddy configuration
  exists in this repository; `docs/architecture.md` records the proxy as unconfigured.
- No CORS middleware is configured. Same-origin hosting is therefore the intended and only
  approved approach.

**Intended same-origin routing — unconfirmed, release blocker Q-02:**

| Public URL | Web route | API call |
|---|---|---|
| `https://<host>/accountability/accept?contact_id=<uuid>&token=<opaque>` | Invitation review page | `POST /api/v1/accountability/contacts/<uuid>/accept` with `{token, consents}` |
| `https://<host>/accountability/unsubscribe?token=<opaque>` | Unsubscribe review page | `POST /api/v1/accountability/unsubscribe` with `{token}` |

The reverse proxy must route `/accountability/*` to the web page application and `/api/v1/*`
to FastAPI. This route configuration does not exist in the repository; until it is committed
and tested, the links emitted by M7 have no confirmed production destination.

Requirements for the token pages:

1. Opening either URL performs a GET and changes nothing. Acceptance and unsubscribe happen
   only after explicit confirmation through the POST contract.
2. Read `contact_id` and `token` (or `token` alone) from the query string into page memory,
   then remove them with `history.replaceState` before rendering interactive controls.
3. Never render, copy, prefill, or persist the raw token. Do not put it in `localStorage`,
   session storage, service-worker caches, or URL fragments.
4. Send `Referrer-Policy: no-referrer`. Add `rel="noreferrer"` to any outbound link. Do not
   load third-party fonts, scripts, images, analytics, or error-reporting SDKs.
5. Serve with `Content-Security-Policy` restricted to self (`default-src 'self'`;
   `frame-ancestors 'none'`; `base-uri 'none'`; `form-action 'self'`), `X-Content-Type-Options:
   nosniff`, `Cache-Control: no-store`, and `Permissions-Policy` denying camera, microphone,
   geolocation, and payment. HSTS belongs at the production proxy.
6. Redact query strings from web-server, reverse-proxy, CDN, and application access logs for
   `/accountability/*`; disable URL capture in analytics and crash reporting; ensure framework
   request logging cannot record the token. Application logs must not contain URLs, bodies,
   recipients, or tokens.
7. Invalid, expired, used, unknown, and revoked tokens share one generic result. A network
   failure is distinct and retryable because validity is unknown.
8. Same-origin avoids CORS. If a separate origin is ever approved, CORS and credential policy
   require a separate security review; do not assume them.
9. Mail scanners and link prefetchers must be unable to mutate state. Do not implement GET
   acceptance, GET unsubscribe, or automatic POST on page load.
10. No-JavaScript behavior may explain the consequence, but the POST controls must not appear
    as working if the application layer is unavailable.

## 4. Error handling contract

All expected errors use:

```json
{"error":{"code":"...","message":"...","fields":["..."]}}
```

| HTTP | UI rule |
|---|---|
| `400 invalid_token` | Generic invalid/expired link message; never enumerate why. |
| `401` | Clear session if refresh fails; generic credentials message on login. |
| `403 account_disabled` | Account-unavailable surface; do not retry in a loop. |
| `404` | Resource missing; remove stale local row after refresh. |
| `409` | Specific business copy: duplicate contact, contact/device limit, key conflict, event conflict. |
| `422` | Field-level validation; use `fields` only for mapping, not raw messages. |
| `429` | Respect `Retry-After`; preserve input; no countdown pressure. |
| `503` | Temporary unavailable; retry; never instruct re-enrollment. |
| Network | Preserve input and state; distinguish “nothing changed” from “unknown.” |

`401` responses include `WWW-Authenticate: Bearer`; foreign resources are 404, not 403. The
UI must not explain ownership differences.

## 5. Explicit API limitations

| Missing capability | UX consequence | Handling |
|---|---|---|
| Event history read | No activity timeline of protection state changes | ACT-01 shows alert delivery only; ACT-02 explains events. |
| Contact/inviter lookup by token | Invite page cannot show who invited the contact | Generic cautious copy; open question Q-01. |
| Invitation resend | No resend button | The owner removes the contact, then sends a new invitation. |
| Contact account/preferences portal | No contact sign-in or preference management | Consent at acceptance; withdraw via unsubscribe link. |
| Push/SMS registration | No push or SMS preferences | Email only; do not show permission controls. |
| Password reset/change | No recovery screen | Omit; open question Q-04. |
| Account deletion | No delete-account flow | Omit or label unavailable after product decision. |
| Profile endpoint | No name/email source beyond local auth | Account card uses locally stored email; no avatar. |
| Pagination/filtering | Full contact/device lists; 100 delivery rows | Group locally; no total-history claims. |
| Batch protection status | Per-device status only | Selected device gets live status; lists say “Last reported.” |
| CORS / token hosting | Separate-origin pages fail; no proxy route is configured | Serve both token pages same-origin at `API_BASE_URL` and proxy `/api/v1`; Q-02 remains a release blocker. |
| One-click unsubscribe | Mail-client POST will not match JSON API | Coordinate reverse proxy/API behavior; open question Q-03. |
| iOS parity | Platform capabilities differ | Use `ios-enrollment.md`; no Android promise reuse. |

## 6. Privacy and security boundaries

- Never send browsing history, domains, URLs, titles, or content to the frontend because the
  API does not expose them. Do not infer them from alert classes.
- Never render invitation/unsubscribe tokens; strip query parameters from the address bar
  after capture.
- Keep tokens out of analytics, crash reports, deep-link logs, and screenshots.
- Contact email is owner PII: show only in authenticated owner surfaces; not on web token
  pages.
- Do not cache contact PII or raw status in plaintext. Secure storage is required for tokens;
  any cached PII must be encrypted or session-only.
- Do not add third-party fonts/scripts to token pages without a privacy review.
- Query strings must be stripped or redacted at every log layer; a token in an access log is
  a credential leak.

## 7. Handoff discrepancies resolved in this revision

| Handoff statement | Verified M7 behavior | Resolution |
|---|---|---|
| “Withdraws all consent” | Also marks the contact `revoked`, clears token material, and deletes queued notifications; retains the contact record and PII. | Screen and API-map copy now describe revocation, retention, and the remove-then-reinvite requirement. |
| Delivery class `filtering_unavailable` listed beside consent classes | Consent/permission uses `filtering`; `filtering_unavailable` is delivery-only. | Added explicit translation table; preferences use `filtering`. |
| `invitation` listed as a delivery class | It is delivery-only and gated differently; it has no consent key or unsubscribe header. | Activity filters it out; it is documented as an invitation, not an alert. |
| Same-origin “frontend or reverse proxy” must provide pages | No proxy route exists; no CORS config exists. | Documented as intended architecture and an unconfirmed release blocker. |
