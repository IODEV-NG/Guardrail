# Guardrail frontend API handoff

Status: implemented backend contract for M1–M7. This document is derived from the
FastAPI OpenAPI output and the actual route/schema code, not from planned endpoints.
It is a handoff only; no frontend code or UI is included.

Base URL: `http://localhost:8000` in development. API prefix: `/api/v1`.
Health probe is outside the prefix: `GET /healthz`.

All request and response bodies are JSON except `204 No Content`. Send
`Authorization: Bearer <access_token>` on every owner/device route marked “Bearer”
below. Contact-token routes are accountless and must not receive an account token.

## 1. Implemented endpoints

| Method | Path | Auth | Success |
|---|---|---|---|
| `POST` | `/auth/register` | none | `202` `{status: "accepted"}` |
| `POST` | `/auth/login` | none | `200` token pair |
| `POST` | `/auth/refresh` | refresh token in body | `200` token pair |
| `POST` | `/auth/logout` | refresh token in body | `204` |
| `POST` | `/devices/register` | Bearer | `201` new, `200` idempotent retry |
| `GET` | `/devices` | Bearer | `200` device list |
| `GET` | `/devices/{device_id}` | Bearer | `200` device detail |
| `DELETE` | `/devices/{device_id}` | Bearer | `204` |
| `GET` | `/protection/policy?device_id=...` | Bearer | `200` policy, `304` unchanged |
| `POST` | `/protection/heartbeat` | Bearer + device signature | `200` |
| `GET` | `/protection/status?device_id=...` | Bearer | `200` |
| `POST` | `/protection/events` | Bearer + device signature | `200` |
| `GET` | `/accountability/contacts` | Bearer | `200` contact list |
| `POST` | `/accountability/contacts` | Bearer | `201` invitation summary |
| `DELETE` | `/accountability/contacts/{contact_id}` | Bearer | `204` |
| `POST` | `/accountability/contacts/{contact_id}/revoke` | Bearer | `204` |
| `POST` | `/accountability/contacts/{contact_id}/accept` | contact token | `200` |
| `POST` | `/accountability/contacts/{contact_id}/decline` | contact token | `204` |
| `POST` | `/accountability/unsubscribe` | unsubscribe token | `204` |
| `GET` | `/notifications/preferences` | Bearer | `200` |
| `PUT` | `/notifications/preferences` | Bearer | `200` |
| `GET` | `/notifications/delivery-status` | Bearer | `200` |

Not implemented: contact-facing account, event read/history endpoint, invitation
resend, push, SMS, delivery receipts, pagination, CORS configuration.

## 2. Authentication and token lifecycle

- `POST /auth/register` takes `{email, password}` and always returns `202` with
  `{"status":"accepted"}`. It does not disclose whether the email already exists.
- `POST /auth/login` takes `{email, password}` and returns:
  ```json
  {
    "access_token": "<jwt>",
    "token_type": "bearer",
    "expires_in": 900,
    "refresh_token": "<opaque>"
  }
  ```
- Access tokens expire after 900 seconds. Refresh tokens expire after 30 days and
  rotate on every successful refresh.
- `POST /auth/refresh` takes `{"refresh_token":"..."}` and returns a new pair.
  Reusing an already-rotated refresh token returns `401 token_reuse_detected` and
  revokes that session family. The frontend must discard the old pair and sign in.
- `POST /auth/logout` takes `{"refresh_token":"..."}` and returns `204`.
  It revokes the family; an unknown token is still `204`.
- Never put access/refresh tokens in URLs, analytics, or logs. Keep refresh tokens
  in platform-secure storage, not `localStorage` on a web surface if avoidable.

## 3. Error convention

All expected API errors use one envelope:

```json
{
  "error": {
    "code": "contact_not_found",
    "message": "Contact not found."
  }
}
```

Validation errors are `422` and add field names:

```json
{
  "error": {
    "code": "validation_error",
    "message": "Request validation failed.",
    "fields": ["body", "contact_email"]
  }
}
```

Stable codes used by implemented routes include: `authentication_failed`,
`invalid_password`, `invalid_token`, `token_reuse_detected`, `rate_limited`,
`validation_error`, `account_disabled`, `device_not_found`, `device_revoked`,
`device_limit_reached`, `key_already_registered`, `sequence_conflict`,
`sequence_replayed`, `timestamp_out_of_window`, `invalid_signature`,
`event_conflict`, `policy_not_found`, `contact_exists`, `contact_limit_reached`,
`contact_not_found`, `internal_error`, and `service_unavailable`.

`401` responses include `WWW-Authenticate: Bearer`. Foreign resources are `404`,
not `403`, so IDs do not disclose ownership. `503` means retry, not re-enroll.

## 4. Device and protection conventions

`DeviceSummary` fields: `device_id`, `device_name`, `platform`, `os_version`,
`app_version`, `enrollment_mode`, `status`, `protection_state`,
`last_heartbeat_at`, `enrolled_at`, `revoked_at`. `DeviceDetail` also has
`key_id`, `algorithm`, `policy_version`. No response exposes public-key material.

Device `status`: `active | revoked`.

Protection states returned by the server:
`PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE_OR_UNREACHABLE`.
A device may submit only `protected`, `degraded`, `unverified`, or `disabled`;
`OFFLINE_OR_UNREACHABLE` is server-derived. A missing heartbeat is never evidence
of tampering.

Heartbeat request fields: `device_id`, `key_id`, `sequence`, `timestamp`,
`protection_state`, `vpn_state` (`connected|disconnected|unknown`),
`network_state` (`online|offline`), `policy_version`, `signature`.
Timestamp format is exactly `YYYY-MM-DDTHH:MM:SSZ`; offsets, fractional seconds,
and lowercase `z` are rejected.

Event request fields: `device_id`, `key_id`, `client_event_id` (UUID), `event_type`,
`timestamp`, `protection_state`, `policy_version`, `evidence`, `signature`.
Event types and evidence keys:

| `event_type` | Allowed evidence keys |
|---|---|
| `protection_disabled` | `error_code` |
| `vpn_disconnected` | none |
| `filtering_unavailable` | `error_code` |
| `policy_tampered` | `kind`, `layer` (both required) |
| `protection_restored` | none |

`timestamp` is the same exact UTC format. `event_id` is returned; `duplicate`
means the same accepted ID/digest was replayed; `notification_enqueued` means an
eligible alert row was created, not that mail was delivered.

## 5. Contact and consent workflow

1. Owner invites:
   ```json
   POST /api/v1/accountability/contacts
   {"contact_name":"Alex","contact_email":"alex@example.test"}
   ```
   Response `201`:
   ```json
   {"contact_id":"<uuid>","status":"pending","expires_at":"2026-11-11T12:00:00Z"}
   ```
   The raw invitation token is never returned. The worker emails the link.
2. Contact opens the consent page and submits:
   ```json
   POST /api/v1/accountability/contacts/<contact_id>/accept
   {
     "token":"<from-email-link>",
     "consents":{"offline":true,"tampered":true,"filtering":false,
                 "disabled":true,"recovery":false}
   }
   ```
   `consents` is optional; omitted classes use defaults. Unknown classes are `422`.
   Acceptance is single-use and POST-only.
3. Contact may decline with `{"token":"..."}` at `/decline`; this revokes.
4. Owner may revoke with `POST /contacts/{id}/revoke` or hard-delete with
   `DELETE /contacts/{id}`. Removal cascades queued notifications and recipient PII.
5. Contact may withdraw all consent at any time:
   ```json
   POST /api/v1/accountability/unsubscribe
   {"token":"<from-email-link>"}
   ```
   This is token-only, single-use, and returns `204`. Expired, used, unknown, and
   revoked tokens all return the same `400 invalid_token`.

Contact list fields: `contact_id`, `contact_name`, `contact_email`,
`verification_status`, `notification_channel`, `created_at`, `invite_expires_at`,
`consent_timestamp`. `verification_status` is `pending | accepted | revoked`.
There is no contact account and no contact read surface.

Consent defaults: `offline=true`, `tampered=true`, `filtering=false`,
`disabled=false`, `recovery=false`. Delivery also requires the owner permission
for the same class. Owner permissions are changed with
`PUT /notifications/preferences`; contact consents are set by the contact at
acceptance.

The invitation link path emitted by the backend is
`/accountability/accept?contact_id=...&token=...`; the unsubscribe link is
`/accountability/unsubscribe?token=...`. The backend does not serve GET consent
or unsubscribe HTML pages, so the frontend/reverse proxy must provide those pages
or rewrite the links. Do not accept on GET: scanners prefetch links.

## 6. Notification preferences and status

`GET /notifications/preferences` returns:
```json
{
  "paused": false,
  "contacts": [
    {
      "contact_id": "<uuid>",
      "consents": {"offline": true, "tampered": true, "filtering": false,
                   "disabled": false, "recovery": false},
      "permissions": {"offline": true, "tampered": true, "filtering": false,
                      "disabled": false, "recovery": false}
    }
  ]
}
```

`PUT /notifications/preferences` accepts `paused` and a list of
`{contact_id, permissions}`. It cannot change a contact's consents. Account pause
stops future handoffs; it does not recall a message already handed to the relay.

`GET /notifications/delivery-status` returns up to 100 recent rows:
```json
{
  "notifications": [
    {"contact_id":"<uuid>","class":"tampered","status":"sent",
     "attempts":1,"created_at":"2026-11-08T12:00:00Z","last_error_code":null}
  ]
}
```

`class`: `offline | disabled | tampered | filtering_unavailable | recovery |
invitation`. `status`: `pending | retrying | handed_off | sent | dead`. `sent`
means the SMTP relay accepted the message; it does **not** mean delivered or read.
`handed_off` is an in-flight transient state. `dead` is terminal and its recipient
is redacted.

## 7. Pagination, filtering, and limits

No list endpoint implements pagination or filtering. Device and contact lists
return the caller's full permitted set. Delivery status is capped at the 100 most
recent rows. Account caps include 10 active devices and 5 contacts by default.

## 8. Rate limits relevant to the frontend

- Auth window: 300 seconds. Login: 5/account and 10/IP; register: 5/IP;
  refresh: 30/IP.
- Heartbeat and event submissions: 20 per device per 60 seconds.
- Policy reads: 60 per account per auth window.
- Invitations: 10 per account per hour.
- Contact token attempts: 10 per token per 300 seconds. This is intentionally
  per-token; random invalid tokens are not globally capped at this layer.
- Durable email caps: 20/account/day, 10/device/day, 4/contact/day.

`429` includes `Retry-After` where implemented. Redis rate-limit outages fail open
with a server-side warning; PostgreSQL quotas remain authoritative for email.

## 9. Sanitized examples

Login response:
```json
{"access_token":"<jwt>","token_type":"bearer","expires_in":900,
 "refresh_token":"<opaque-refresh>"}
```

Event response:
```json
{"event_id":"33333333-3333-4333-8333-333333333333",
 "duplicate":false,"notification_enqueued":true}
```

Protection status response:
```json
{"device_id":"<uuid>","protection_state":"OFFLINE_OR_UNREACHABLE",
 "last_heartbeat_at":"2026-11-08T11:50:00Z","heartbeat_age_seconds":600,
 "policy_version":7,"policy_version_latest":7,
 "evaluated_at":"2026-11-08T12:00:00Z"}
```

Signed heartbeat/event examples intentionally show placeholders:
```json
{"device_id":"<uuid>","key_id":"<uuid>","sequence":42,
 "timestamp":"2026-11-08T12:00:00Z","protection_state":"protected",
 "vpn_state":"connected","network_state":"online","policy_version":7,
 "signature":"<base64-es256-der-signature>"}
```

## 10. Known limitations and frontend work

- No frontend/consent page exists. Invitation and unsubscribe email links currently
  point at `API_BASE_URL`; the frontend or reverse proxy must host those pages and
  call the POST endpoints. There is no GET acceptance or GET unsubscribe route.
- No `List-Unsubscribe-Post` one-click implementation; the adapter emits a
  `List-Unsubscribe` URL only. A mail client that performs a one-click POST to the
  query-token URL will not receive the JSON body shape this API requires.
- No invitation resend/re-invite; remove the contact and invite again.
- No event history/read endpoint; M9 transition history is deferred.
- No push or SMS, and no delivery/read receipts. `delivered_at` remains `NULL`.
- No CORS middleware is configured. Use same-origin deployment or add an approved
  CORS policy before a separate browser frontend calls this API cross-origin.
- No pagination, search, or filtering on device/contact lists.
- Device signature production for Android Keystore/Apple Keychain remains
  **REQUIRES VALIDATION** under ADR-0004; backend tests use software keys.
