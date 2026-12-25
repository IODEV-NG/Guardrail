# Guardrail — API Integration

**Status:** The endpoint behavior below is VERIFIED against the M1–M7 backend implementation and `docs/frontend-api-handoff.md`. No client code or contract test has been written.

Base path: `/api/v1`, except `GET /healthz`.
Content type: JSON, except `204 No Content`.
Bearer header: `Authorization: Bearer <access_token>` on owner/device routes.
Contact-token routes are accountless and must not receive an account bearer token.

---

## 1. Implemented endpoint surface

| Method | Path | Auth | Client use |
|---|---|---|---|
| `POST` | `/auth/register` | none | Create account; always `202 accepted`. |
| `POST` | `/auth/login` | none | Exchange email/password for a token pair. |
| `POST` | `/auth/refresh` | refresh token in body | Rotate refresh token and get a new pair. |
| `POST` | `/auth/logout` | refresh token in body | Revoke session family; always `204`. |
| `POST` | `/devices/register` | Bearer | Register device public key; `201` new, `200` idempotent retry. |
| `GET` | `/devices` | Bearer | List owned devices. |
| `GET` | `/devices/{device_id}` | Bearer | Device detail; no public key. |
| `DELETE` | `/devices/{device_id}` | Bearer | Soft-revoke device; `204`, idempotent. |
| `GET` | `/protection/policy?device_id=...` | Bearer | Fetch full policy snapshot with ETag. |
| `POST` | `/protection/heartbeat` | Bearer + device signature | Signed state report. |
| `GET` | `/protection/status?device_id=...` | Bearer | Read effective server state; read-only. |
| `POST` | `/protection/events` | Bearer + device signature | Submit one signed event. |
| `GET` | `/accountability/contacts` | Bearer | List contacts and invitation/consent state. |
| `POST` | `/accountability/contacts` | Bearer | Invite contact; returns contact ID and expiry only. |
| `DELETE` | `/accountability/contacts/{contact_id}` | Bearer | Hard-delete contact and PII/cascaded queued rows. |
| `POST` | `/accountability/contacts/{contact_id}/revoke` | Bearer | Revoke/suspend contact; keeps row. |
| `POST` | `/accountability/contacts/{contact_id}/accept` | contact token | Accept invitation with optional per-class consents. |
| `POST` | `/accountability/contacts/{contact_id}/decline` | contact token | Decline invitation. |
| `POST` | `/accountability/unsubscribe` | unsubscribe token | Withdraw all consent and revoke relationship. |
| `GET` | `/notifications/preferences` | Bearer | Read pause, contact consents, owner permissions. |
| `PUT` | `/notifications/preferences` | Bearer | Update pause and owner permissions only. |
| `GET` | `/notifications/delivery-status` | Bearer | Up to 100 recent delivery rows. |
| `GET` | `/healthz` | none | Liveness only; outside `/api/v1`. |

### 1.1 Not implemented

Do not plan UI or network calls for:

- Profile editing or email change. (Password reset and account deletion now exist:
  see [account-recovery-and-deletion.md](account-recovery-and-deletion.md).)
- Contact account, contact sign-in, or contact-facing read surface.
- Invitation resend/re-invite; remove and invite again.
- Event read/history or transition history.
- Push token registration, FCM, APNs, SMS, or delivery receipts.
- Pagination, filtering, or search on device/contact lists.
- A GET HTML route for accept or unsubscribe.
- A blocklist/artifact download route.
- Capability negotiation for policy fields.

These are contract gaps, not missing client screens to invent.

---

## 2. Authentication and session behavior

### 2.1 Registration

`POST /auth/register`

```json
{"email":"user@example.test","password":"..."}
```

Response: `202 {"status":"accepted"}` for both new and existing addresses. It does not return tokens and does not disclose account existence.

Client rule: after `202`, navigate to sign-in. Do not show “account created” in a way that confirms an existing address; use neutral “Check your details and sign in.”

### 2.2 Login

`POST /auth/login`

Response:

```json
{
  "access_token":"<jwt>",
  "token_type":"bearer",
  "expires_in":900,
  "refresh_token":"<opaque>"
}
```

Failure is a generic `401 authentication_failed`. Do not distinguish unknown email, bad password, or disabled account in UI.

### 2.3 Refresh and reuse

`POST /auth/refresh` with `{"refresh_token":"..."}` returns a new pair. Every successful refresh rotates the token; the old token is dead.

- `401 invalid_token`: refresh session is no longer usable; clear and sign in.
- `401 token_reuse_detected`: the family was revoked. Clear both tokens, stop retrying, and require sign-in with an explanation that the session ended.
- `503 service_unavailable`: temporary; keep the refresh token and retry later. Do not clear the session on 503.

Client rule: one refresh at a time. If multiple requests receive 401, they wait for the same refresh result. Never send the old refresh token in parallel.

### 2.4 Logout

`POST /auth/logout` with the refresh token returns `204` even for an unknown token. Clear local session material after the call attempt regardless of connectivity; do not keep a dead token in use.

### 2.5 Access-token failure

Access tokens last 900 seconds. There is no access-token revocation list. A live token may remain valid until expiry after logout or device revocation. The client cannot fix this; it must not persist the access token beyond memory.

---

## 3. Error envelope and UI mapping

```json
{"error":{"code":"device_not_found","message":"Device not found."}}
```

Validation errors add `fields` and are `422`; they never echo submitted values. The UI maps codes to local strings and does not display raw server messages.

| HTTP | Code examples | Client behavior |
|---|---|---|
| 400 | `invalid_token` (contact token) | Generic invalid/expired/used link page; no retry. |
| 401 | `invalid_token`, `authentication_failed`, `invalid_signature` | Auth failure: refresh once if access token; device signature failure is a device/key recovery path. |
| 403 | `account_disabled` | Account authorization issue; local filtering continues; do not relabel as `DISABLED`. |
| 404 | `device_not_found`, `device_revoked`, `contact_not_found`, `policy_not_found` | Treat foreign resource as not found; do not infer ownership. |
| 409 | `device_limit_reached`, `key_already_registered`, `contact_exists`, `contact_limit_reached`, `sequence_conflict`, `sequence_replayed`, `timestamp_out_of_window`, `event_conflict` | Context-specific recovery; never blind retry on conflict. |
| 422 | `validation_error`, `invalid_public_key`, `unsupported_algorithm` | Client contract bug or unsupported platform; report generic failure and diagnostics without payload. |
| 429 | `rate_limited` | Honor `Retry-After`; exponential backoff for background work. |
| 500 | `internal_error` | Generic retry later; do not show internals. |
| 503 | `service_unavailable` | Retry; keep local enforcement and cached state. |

Foreign devices/contacts return 404, not 403. The client must preserve that indistinguishability.

---

## 4. Device registration and management

### 4.1 Register

`POST /devices/register`

```json
{
  "device_name":"Pixel",
  "platform":"android",
  "os_version":"...",
  "app_version":"...",
  "enrollment_mode":"consumer",
  "algorithm":"ES256-DER",
  "public_key":"<base64 SPKI DER P-256>"
}
```

- `201` new or `200` idempotent retry returns `device_id`, `key_id`, `algorithm`, `status`, `protection_state`, `enrolled_at`.
- `409 key_already_registered` means the canonical key is bound elsewhere or revoked. Do not generate a replacement key in a loop.
- `409 device_limit_reached` is the active-device cap (default 10).
- `422 invalid_public_key`/`unsupported_algorithm`: a client/platform capability failure.
- Public key is canonicalized server-side; send base64 of SPKI DER, not JOSE raw `r||s`.

### 4.2 List/detail/remove

`DeviceSummary` fields: `device_id`, `device_name`, `platform`, `os_version`, `app_version`, `enrollment_mode`, `status`, `protection_state`, `last_heartbeat_at`, `enrolled_at`, `revoked_at`.

`DeviceDetail` adds `key_id`, `algorithm`, `policy_version`. **No response exposes public-key material.** Do not render key IDs.

`DELETE /devices/{device_id}` is a soft revocation:

- Stamps `devices.revoked_at` and active `device_keys.revoked_at`.
- Revokes device-bound refresh tokens (currently account sessions are not device-bound).
- Keeps rows and policy; does **not** rewrite protection state.
- Sends no accountability notification.
- Does not remotely disable filtering or wipe the phone.

UI must say “Remove this device from your account” and explain that it stops server management/reporting for that device, not that it cleans or disables the phone.

---

## 5. Policy

`GET /protection/policy?device_id=<uuid>` with optional `If-None-Match`.

- `200`: full snapshot with `policy_version`, `updated_at`, and §6.4 fields.
- `304`: unchanged; use cached snapshot.
- `404 policy_not_found`: no policy exists; do not synthesize one.
- ETag is strong and device-scoped.
- Response is private and must not be cached by shared intermediaries.

Fields:

```json
{
  "policy_version": 7,
  "adult_content": "block",
  "adult_ads": "block",
  "safe_search": true,
  "youtube_restricted_mode": true,
  "known_proxies": true,
  "custom_allowlist": [],
  "custom_blocklist": [],
  "fail_mode": "fail_closed_when_enforced",
  "updated_at": "2026-11-08T12:00:00Z"
}
```

Client rules:

- Validate all fields and types before applying.
- Apply atomically and acknowledge only the version actually loaded.
- Keep the last valid snapshot indefinitely for offline enforcement.
- `custom_allowlist`/`custom_blocklist` must be empty; reject a non-empty list rather than inventing local semantics.
- **No domain list is delivered.** `adult_content`, `adult_ads`, and `known_proxies` are flags, not data. A filtering release needs a separately approved, licensed, signed blocklist artifact or an approved bundled-list strategy (PLAN-02).
- `safe_search` and `youtube_restricted_mode` cannot be enforced by DNS alone. Do not acknowledge or advertise them as active until a supported mechanism and API capability contract exist (PLAN-03).
- `fail_mode` is only honest when the OS actually enforces the closed state. Do not claim fail-closed merely because the string says so.

---

## 6. Heartbeat

`POST /protection/heartbeat` requires both bearer auth and an `ES256-DER` signature.

```json
{
  "device_id":"<uuid>",
  "key_id":"<uuid>",
  "sequence":42,
  "timestamp":"2026-11-08T12:00:00Z",
  "protection_state":"protected",
  "vpn_state":"connected",
  "network_state":"online",
  "policy_version":7,
  "signature":"<base64 DER ECDSA>"
}
```

### 6.1 Canonical bytes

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

ASCII, LF separators, no trailing newline. Sign exactly these bytes and send the same values.

### 6.2 Rules

- Wire states: `protected`, `degraded`, `unverified`, `disabled`. `offline_or_unreachable` is rejected.
- VPN states: `connected`, `disconnected`, `unknown`.
- Network states: `online`, `offline`.
- Timestamp exactly `YYYY-MM-DDTHH:MM:SSZ`, within ±120 seconds of server time.
- Sequence is a positive 64-bit integer, strictly increasing per device; no wraparound.
- `duplicate: true` means the same accepted sequence and bytes; it is success and must not trigger a local event.
- `409 sequence_conflict` means equal sequence, different bytes.
- `409 sequence_replayed` means lower sequence or missing stored digest.
- `409 timestamp_out_of_window` is a clock problem; refresh offset and retry once with a new sequence.
- `503` is retryable and never means re-enroll.
- A heartbeat proves key possession and a declared state, not that content was filtered.

### 6.3 Response

```json
{
  "device_id":"<uuid>",
  "protection_state":"PROTECTED",
  "policy_version":7,
  "sequence":42,
  "last_heartbeat_at":"2026-11-08T12:00:01Z",
  "duplicate":false
}
```

The response's evaluated state can be lower than the claim. The client displays the server state when online; local state remains the source for immediate UI but cannot promote itself.

---

## 7. Protection status

`GET /protection/status?device_id=<uuid>` is read-only and evaluates staleness on read.

```json
{
  "device_id":"<uuid>",
  "protection_state":"OFFLINE_OR_UNREACHABLE",
  "last_heartbeat_at":"2026-11-08T11:50:00Z",
  "heartbeat_age_seconds":600,
  "policy_version":7,
  "policy_version_latest":7,
  "evaluated_at":"2026-11-08T12:00:00Z"
}
```

- `OFFLINE_OR_UNREACHABLE` is not tampering.
- `heartbeat_age_seconds` and `last_heartbeat_at` are displayed without claiming current enforcement.
- `policy_version_latest` may be null when no policy exists.
- Use status for device detail and Home freshness; use local VPN health for the current device's actionable state.

---

## 8. Protection events

`POST /protection/events`

```json
{
  "device_id":"<uuid>",
  "key_id":"<uuid>",
  "client_event_id":"<uuid>",
  "event_type":"filtering_unavailable",
  "timestamp":"2026-11-08T12:05:00Z",
  "protection_state":"protected",
  "policy_version":3,
  "evidence":{"error_code":"dns_engine_stopped"},
  "signature":"<base64 DER ECDSA>"
}
```

Closed event types and evidence:

| Event | Allowed evidence |
|---|---|
| `protection_disabled` | `error_code` |
| `vpn_disconnected` | none |
| `filtering_unavailable` | `error_code` |
| `policy_tampered` | `kind`, `layer` (both required) |
| `protection_restored` | none |

- Server derives severity and notification class. The client does not send either.
- A `policy_tampered` without evidence is downgraded to `filtering_unavailable`.
- Event identity is SHA-256 of the canonical event bytes; same ID + same digest is a duplicate, same ID + different digest is `409 event_conflict`.
- `notification_enqueued` means an eligible outbox row was created, not that email was sent.
- Events never change `devices.protection_state`.
- Queue events locally with stable `client_event_id`; retry only on transient failures.

Canonical event bytes are defined by the backend (`guardrail-event-v1`) and are not reproduced as a client-side alternative format. Use the backend's contract tests as fixtures.

---

## 9. Contacts and consent

### 9.1 List

`GET /accountability/contacts` returns contacts with `contact_id`, `contact_name`, `contact_email`, `verification_status`, `notification_channel`, `created_at`, `invite_expires_at`, `consent_timestamp`.

No contact account or read surface exists.

### 9.2 Invite

`POST /accountability/contacts`

```json
{"contact_name":"Alex","contact_email":"alex@example.test"}
```

`201` returns `contact_id`, `status:"pending"`, `expires_at`. The raw invitation token is never returned; the worker emails it.

- `409 contact_exists` means the normalized email is already invited/known for this account.
- `409 contact_limit_reached` is the 5-contact default cap.
- `429` is the invitation quota.
- UI must say “Invitation scheduled” rather than “Delivered.” A `201` does not prove SMTP acceptance.

### 9.3 Revoke vs remove

- `POST /contacts/{id}/revoke`: sets revoked, clears invitation/unsubscribe material, deletes queued notifications, keeps the contact row and PII.
- `DELETE /contacts/{id}`: hard delete; cascades queued notifications and recipient PII.
- Neither restores filtering or changes device state.
- There is no resend. Re-invite requires remove then invite again.

### 9.4 Accept, decline, unsubscribe

These are contact-token operations for the web pages, not Android UI.

Accept body:

```json
{
  "token":"<from-email-link>",
  "consents":{"offline":true,"tampered":true,"filtering":false,
              "disabled":true,"recovery":false}
}
```

- `consents` optional; omitted classes use defaults.
- Unknown classes are `422`.
- Acceptance is single-use and POST-only.
- Accepting creates a random hashed unsubscribe token.

Decline body: `{"token":"..."}` → `204`.
Unsubscribe body: `{"token":"..."}` → `204`.

Verified unsubscribe behavior:

- Sets `verification_status="revoked"` and `revoked_at`.
- Clears invitation and unsubscribe token hash, expiry, and ciphertext.
- Deletes `pending`/`retrying` outbox rows.
- Retains the contact row, PII, and stored consent map.
- Re-invite is blocked until the owner deletes the contact.
- In-flight `handed_off` email cannot be recalled.

---

## 10. Preferences and delivery status

### 10.1 Preferences

`GET /notifications/preferences`:

```json
{
  "paused": false,
  "contacts": [
    {
      "contact_id":"<uuid>",
      "consents":{"offline":true,"tampered":true,"filtering":false,
                  "disabled":false,"recovery":false},
      "permissions":{"offline":true,"tampered":true,"filtering":false,
                     "disabled":false,"recovery":false}
    }
  ]
}
```

`PUT /notifications/preferences` accepts `paused` and `{contact_id, permissions}`. It cannot change a contact's consents.

Effective class delivery requires:

- contact accepted and not revoked;
- contact consent true;
- owner permission true;
- account active and not paused;
- device active;
- class not obsolete at the handoff gate.

`disabled` therefore needs both sides to opt in. `filtering_unavailable` maps to the `filtering` consent/permission key.

### 10.2 Delivery status

`GET /notifications/delivery-status`:

```json
{"notifications":[
  {"contact_id":"<uuid>","class":"tampered","status":"sent",
   "attempts":1,"created_at":"2026-11-08T12:00:00Z","last_error_code":null}
]}
```

Classes: `offline | disabled | tampered | filtering_unavailable | recovery | invitation`.
Statuses: `pending | retrying | handed_off | sent | dead`.

- `sent` = SMTP relay accepted; never delivered/read.
- `handed_off` = in flight; no delivery claim.
- `dead` = terminal; recipient redacted.
- Activity excludes `invitation` rows.
- No pagination; at most 100 rows.
- `last_error_code` is diagnostic; do not render it as user copy.
- Resolve contact names from the contacts cache; do not show raw IDs.

---

## 11. Rate limits and retry policy

| Operation | Limit |
|---|---|
| Login | 5/account and 10/IP per 300 s |
| Register | 5/IP per 300 s |
| Refresh | 30/IP per 300 s |
| Heartbeat/events | 20/device per 60 s |
| Policy reads | 60/account per 300 s |
| Invitations | 10/account/hour |
| Contact token attempts | 10/token/300 s |
| Email delivery | 20/account/day, 10/device/day, 4/contact/day |

- Honor `Retry-After` on 429.
- Background retries use exponential backoff with jitter; no tight loops.
- Do not retry 401/403/404/409/422 blindly.
- 503 is retryable.
- Redis rate-limit outages fail open server-side; the client still needs local backoff to avoid floods.

---

## 12. Offline and synchronization rules

- The app is offline-first for display of last-known server data and last-known policy.
- Do not queue heartbeats across long offline periods. Send one fresh heartbeat when connectivity returns.
- Queue protection events with their original event timestamp and client ID; the server's ±120 s timestamp window applies at submission. An event older than the window cannot be accepted as new. Therefore queue drain must happen promptly; if it cannot, the event is a local diagnostic, not a server fact.
- Cached status is labeled with its timestamp and never presented as current enforcement.
- A 304 policy response refreshes the “last checked” time but does not change the applied version.
- A 404 policy means configuration is missing; do not fall back to permissive defaults and call it Protected.
- A 403 account issue does not stop local filtering.

---

## 13. Contract gaps and discrepancies

| Gap | Effect |
|---|---|
| No blocklist endpoint or artifact | A real DNS filter cannot be delivered from the current policy response (PLAN-02). |
| No capability field for safe search/YouTube | The client cannot honestly acknowledge these defaults; PLAN-03. |
| No push transport | No Android FCM token registration; Activity is email delivery only. |
| No pagination | Device/contact lists must handle unbounded accounts; delivery status is capped at 100. |
| No profile edit or email change | Settings cannot offer those actions. Password reset and account deletion are implemented (ADR-0017, ADR-0018). |
| No invitation resend | Remove and invite again, with a new token. |
| No event history | Activity is delivery status, not protection history. |
| No CORS | Native client is unaffected; browser token pages must be same-origin. |
| No GET token pages | Web workstream required. |
| No one-click unsubscribe | `List-Unsubscribe` URL only; POST JSON confirmation required. |
| `sent` overstates delivery if misread | UI must say “Accepted by email relay.” |
| iOS heartbeat cadence | Global 10/15-minute thresholds may mark iOS offline frequently; platform-specific decision required. |

---

## 14. Contract test fixtures

Implementation should derive fixtures from the backend's OpenAPI and contract tests, not hand-written optimistic examples:

- Auth success/failure/token reuse.
- Device register new/idempotent/conflict/limit.
- Policy 200/304/404/invalid document.
- Heartbeat valid/duplicate/conflict/replay/timestamp/signature failure.
- Event valid/duplicate/conflict/evidence downgrade.
- Contact invite/accept/unsubscribe/preferences.
- Delivery status all classes/statuses.
- Error envelope with fields and no echoed secrets.

MockWebServer tests must assert request headers, exact JSON field names, canonical signing bytes, and redaction of Authorization/token/signature in logs.
