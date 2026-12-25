# Guardrail — API Contracts

**Status:** Phase 0. **Nothing here is implemented.** This is a design contract for Phase 1.

## Status legend

| Label | Meaning |
|---|---|
| **SPEC** | Transcribed from the specification with confidence |
| **INFERRED** | Reconstructed from a text extraction that lost table layout — must be confirmed against the PDF before implementation |
| **PROPOSED** | Engineering design filling a gap the specification leaves open; requires approval |

**Phase 1 correction (X5).** The table below was over-claimed in Phase 0. A re-extraction of
the PDF confirmed the base URL, the auth paths, `/devices/register`, and the six
accountability paths. It confirmed **no** `/protection/...` or `/notifications/...` path, and
it could not pair methods with paths for §10.2. Those routes are **PROPOSED engineering
design**, not transcribed requirements.

## 1. Base URL and versioning

- Specification base URL (**SPEC**, recovered verbatim in Phase 1):
  `https://api.guardrail.example/api/v1`.
- Development base URL: `http://localhost:8000` (placeholder, see `.env.example`).
- Path prefix: `/api/v1` — the earlier INFERRED label is withdrawn (correction X2).
- `.example` is a documentation domain, not a real host; no production hostname is committed.
- Breaking changes require a new path version. Additive fields within a version are allowed;
  clients must ignore unknown fields.

## 2. Authentication model

| Credential | Form | Lifetime | Notes |
|---|---|---|---|
| Access token | JWT bearer, `Authorization: Bearer <token>` | Short (minutes) | Signed by backend; no secrets in claims |
| Refresh token | Opaque, rotating | Long (days) | Stored hashed server side; reuse of a rotated token revokes the family |
| Device key | Public key registered at enrollment; private key non-exportable in Keystore/Keychain | Device lifetime | Signs heartbeats and other security-sensitive device reports (**SPEC**) |

**Rules (SPEC §12):**

- Device identity alone never authorizes a request. Every device route checks that the
  authenticated user owns the device.
- Replayed requests are rejected: monotonic sequence plus a bounded timestamp window.
- Passwords are hashed with Argon2id; authentication endpoints are rate limited.
- All traffic is HTTPS. No plaintext fallback, no query-string tokens.
- Device signing algorithm is **not final** (ADR-0004) — ECDSA P-256 is the working
  candidate, to be validated on both platforms before the contract is frozen.

## 3. Endpoint surface

### 3.1 Auth (SPEC)

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/auth/register` | Create account |
| `POST` | `/auth/login` | Exchange credentials for access + refresh tokens |
| `POST` | `/auth/refresh` | Rotate refresh token, issue new access token |
| `POST` | `/auth/logout` | Revoke the presented refresh token (and family) |
| `POST` | `/auth/password-reset/request` | Email a one-time reset code (ADR-0017; the spec's single path is split in two) |
| `POST` | `/auth/password-reset/confirm` | Set a new password with the code (ADR-0017) |
| `POST` | `/auth/account/delete` | Delete the signed-in account (ADR-0018; not in the spec) |

**Implemented in M3.** The first four paths exist under the `/api/v1` prefix. Concrete
behaviour, since it is now a contract:

| Endpoint | Request | Response |
|---|---|---|
| `POST /auth/register` | `{"email", "password"}` | **202** `{"status": "accepted"}` — identical for new and existing addresses |
| `POST /auth/login` | `{"email", "password"}` | **200** `{"access_token", "token_type": "bearer", "expires_in": 900, "refresh_token"}`; **401** with one generic message otherwise |
| `POST /auth/refresh` | `{"refresh_token"}` | **200** same shape as login; **401** for unknown/expired/revoked tokens or an account that is not active (`invalid_token`; the family is revoked) or replayed (`token_reuse_detected`, which revokes the family) |
| `POST /auth/logout` | `{"refresh_token"}` | **204** always, including for an unknown token |
| `POST /auth/password-reset/request` | `{"email"}` | **202** `{"status": "accepted"}` — identical whether or not the address has an account |
| `POST /auth/password-reset/confirm` | `{"email", "code", "new_password"}` | **204**, and every session of the account is revoked; **400** `invalid_reset_code` for any bad code; **422** `invalid_password` for a password that breaks the policy |
| `POST /auth/account/delete` (bearer) | `{"password"}` | **204**, and the account and everything it owns are deleted; **403** `password_incorrect`; **401** if the account is already gone |

Errors use the `{"error": {"code", "message"}}` envelope. Validation failures return **422**
with field names only — never the submitted values, because the body contains a password.
Limits: login 5 per account / 10 per IP per 5 minutes, register 5 per IP, refresh 30 per IP
(configurable); exceeding them returns **429** with `Retry-After`.

### 3.2 Devices (SPEC paths; methods UNRECOVERED)

The PDF proves these **paths** exist and lists methods `POST GET GET DELETE` in one merged
block; the pairing is not recoverable from the text. `POST /devices/register` is the only
pairing that is unambiguous (correction X4 — it was missing from the Phase 0 table).

| Method | Path | Purpose | Contract status |
|---|---|---|---|
| `POST` | `/devices/register` | Register a device and its public key | **Implemented (M4)** — SPEC path *and* method |
| `GET` | `/devices` | List the caller's devices | **Implemented (M4)** — PROPOSED |
| `GET` | `/devices/{device_id}` | Device detail (no public-key material) | **Implemented (M4)** — PROPOSED |
| `DELETE` | `/devices/{device_id}` | Revoke a device (soft revocation) | **Implemented (M4)** — PROPOSED |
| `POST` | `/devices` | Alternative registration path | Not implemented; superseded by `/devices/register` |

**M4 behaviour that is now a contract.** Every route requires a bearer access token; the
owner is taken from the token's `sub` only, and a client-supplied `user_id` or `device_id` is
a 422, never ignored. A device belonging to another account returns **404**, not 403.

| Aspect | Behaviour |
|---|---|
| Key encoding | `ES256-DER`: base64 of an SPKI DER P-256 public key, ≤ 2 KB decoded. **This is a project-specific contract, not JOSE ES256** (which uses raw `r‖s`). The stored form is the re-serialised DER, so two encodings of one key collide on `device_keys.public_key` |
| Identity / idempotency | The canonical public key is the anchor: an identical retry for the same active device returns **200** with the same `device_id`/`key_id`; a key owned by another account, or by a revoked device, returns **409** `key_already_registered` |
| Response | `POST` → 201 (new) or 200 (retry) with `device_id`, `key_id`, `algorithm`, `status`, `protection_state` (`UNVERIFIED`), `enrolled_at`. **No public-key material in any response** |
| Cap | Configurable, default 10 **active** devices per account (`MAX_DEVICES_PER_ACCOUNT`), enforced while holding a lock on the owner row, so concurrent enrollments cannot exceed it. Revoked devices do not count. Not a specification requirement — an abuse control |
| Modes | `consumer` only; `managed` is rejected (422) pending a separately defined design |
| Revocation | `DELETE` → 204, idempotent. Stamps `devices.revoked_at` and active `device_keys.revoked_at`, revokes device-bound refresh tokens, keeps all rows, does **not** rewrite `protection_state`, and sends each accepted trusted contact a fixed relationship notice (review H1) |
| Enrollment rate limit | **Per account only**: `DEVICE_ENROLL_LIMIT_PER_ACCOUNT` (default 10) per `AUTH_RATE_LIMIT_WINDOW_SECONDS` (300 s), keyed on a digest of the account id, failing open during a Redis outage (ADR-0012) |
| Per-IP enrollment limit | **Not implemented in M4.** Per-IP limits cover the auth endpoints (`register`, `login`, `refresh`) only. This is a deliberate current boundary, not a protection to assume |
| Path parameters | A malformed `device_id` (not a UUID) returns **422** `validation_error`; a well-formed but unknown **or foreign** id returns **404** `device_not_found`. The distinction is deliberate: format validation happens before any ownership lookup |

### 3.3 Protection (PROPOSED — no such path appears in the specification)

| Method | Path | Purpose | Contract status |
|---|---|---|---|
| `GET` | `/protection/policy` | Fetch the current policy for one owned device | **Implemented (M5)** — PROPOSED path; document fields SPEC §6.4 |
| `POST` | `/protection/heartbeat` | Signed periodic status report | **Implemented (M6)** — PROPOSED path; fields SPEC §4.1 plus the approved `key_id` |
| `GET` | `/protection/status` | Current evaluated state for a device | **Implemented (M6, Q-33)** |
| `POST` | `/protection/events` | Report protection events (idempotent) | **Implemented (M7)** — signed event submission; see §3.3 |
| `POST` | `/protection/sync` | Pull policy/state changes since a version | Not implemented (M7) |

**M5 behaviour that is now a contract.** `GET /protection/policy?device_id=…` requires a bearer
access token. The device is resolved with `device_id = :id AND user_id = :sub`; the selector is a
query parameter because no device identity exists on the wire until M6. Checks run in this order:
**401** → **403** `account_disabled` → **404** `device_not_found` (unknown **or** foreign) →
**404** `device_revoked` → **404** `policy_not_found` → **304**/**200**. A conditional request
never short-circuits those checks.

| Aspect | Behaviour |
|---|---|
| Document | Complete snapshot, flattened §6.4 field names, plus `policy_version` and `updated_at` (publication time, RFC 3339 UTC). No deltas |
| Versions | Monotonic per device, append-only. Identical content does **not** bump the version; a rollback publishes a **new** version carrying older content |
| `ETag` | Strong and device-scoped: `"<device_id>-v<version>"`. `If-None-Match` (including `W/` and comma lists) → **304** with no body. Policies never expire, because expiry would break offline enforcement |
| Caching | `Cache-Control: private, max-age=0, must-revalidate`, `Vary: Authorization` |
| Domain lists | `custom_allowlist` / `custom_blocklist` must be **empty**; a non-empty list is refused at publication and never stored (Q-28) |
| Publication | Internal `PolicyService.publish()` only — **no HTTP write route**. A revoked device is refused before any row is written |
| Rate limit | Per account, 60 requests per 5 minutes (configurable), failing open during a Redis outage with a warning (ADR-0012) |
| No policy | **404** `policy_not_found`; a policy is never synthesised |

**M6 heartbeat contract.** `POST /protection/heartbeat` requires a bearer access token **and** a
valid `ES256-DER` signature (Q-44). Checks run in this order: **422** schema → **401**
`invalid_token` → **403** `account_disabled` → **404** `device_not_found` (unknown **or** foreign)
→ **404** `device_revoked` → **429** `rate_limited` → **401** `invalid_signature` → **409**
`sequence_conflict` / `sequence_replayed` → **409** `timestamp_out_of_window` → **200**.

The per-device quota (Q-42, default 20 requests per 60 s, keyed on `SHA-256(device_id)`) is
applied only **after** authentication, account status, ownership, and revocation. Keying a quota
on a body-supplied `device_id` before ownership would let a stranger exhaust a victim's budget
and induce a false `OFFLINE_OR_UNREACHABLE`. A coarse pre-authentication IP limiter is a separate
control and is not implemented (Q-50).

A database outage is **never** reported as 401/403/404/409; it surfaces as **503**
`service_unavailable` (Q-51), which tells a client to retry rather than to discard a valid
heartbeat or re-enroll.

**M6 status contract.** `GET /protection/status?device_id=…` is read-only: no row lock, no
UPDATE, no `last_sequence` advance, and no policy acknowledgement. It reports the **effective**
state, evaluated on read, so a device that has not reported within the warn window reads
`OFFLINE_OR_UNREACHABLE` between sweeps. Account status gates access with 403; it is never
reported as the device's protection state and never rendered as `DISABLED`.

### 3.4 Accountability (SPEC paths, INFERRED methods)

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/accountability/contacts` | List contacts and invitation state |
| `POST` | `/accountability/contacts` | Invite a contact (hashed, single-use, expiring token) |
| `DELETE` | `/accountability/contacts/{contact_id}` | Remove a contact |
| `POST` | `/accountability/contacts/{contact_id}/accept` | Contact accepts an invitation |
| `POST` | `/accountability/contacts/{contact_id}/revoke` | Revoke access or consent |
| `GET` | `/accountability/events` | Events visible to contacts |
| `GET` | `/accountability/alerts` | Alerts delivered to contacts |

Contacts do **not** need a Guardrail account (kickoff decision 6). Acceptance is
token-based; the token is stored hashed and expires. How the token reaches the contact
(email, link, QR) is an open question — see `decisions.md`.

### 3.5 Notifications (PROPOSED — no such path appears in the specification)

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/notifications/preferences` | Read channel preferences |
| `PUT` | `/notifications/preferences` | Update channel preferences |
| `GET` | `/notifications/delivery-status` | Delivery outcome per notification |

### 3.6 Operational (PROPOSED)

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/healthz` | Liveness |
| `GET` | `/readyz` | Readiness, including database and queue connectivity |

## 4. Payloads

### 4.1 Heartbeat request (**SPEC**, confirm field names)

```json
{
  "device_id": "uuid",
  "key_id": "uuid",
  "sequence": 4211,
  "timestamp": "2026-01-01T12:00:00Z",
  "protection_state": "protected",
  "vpn_state": "connected",
  "policy_version": 7,
  "network_state": "online",
  "signature": "base64"
}
```

`key_id` is the approved M4 addition to the payload (phase-1 §3B). It is required: without it a
rotated key could not be identified, and the sample above was stale (conflict C18).

**Wire values are lowercase (correction X7).** The PDF shows `"protected"`, `"connected"`,
`"online"`, `sequence: 102`. Uppercase state tokens are an internal representation only; the
API must accept the wire form and normalise on ingress.

Constraints: `sequence` is a positive 64-bit integer that strictly increases per device (no
wraparound, Q-52); `timestamp` is exactly `YYYY-MM-DDTHH:MM:SSZ` and must be within ±120 s
(Q-35); enums are closed (Q-36), and `offline_or_unreachable` is rejected on the wire (422).

**Approved canonical bytes (Q-34).** The signature covers these bytes exactly — `\n` between
lines, no trailing newline, ASCII, fixed order:

```text
guardrail-signature-v1
device_id=<uuid>
key_id=<uuid>
sequence=<int>
timestamp=<RFC3339 UTC>
protection_state=<wire-token>
vpn_state=<wire-token>
network_state=<wire-token>
policy_version=<int>
```

`network_state` is signed so no claim the product repeats is left mutable. The client signs the
timestamp string it sends; the server never normalises it first. The layout is versioned by the
first line, and an unknown version is refused rather than guessed.

**Duplicate identity (Q-43, M6-DB-1).** The identity of an accepted heartbeat is `SHA-256` of
the canonical bytes, stored per device and written in the same UPDATE that advances
`last_sequence`. Therefore: higher sequence → accepted; equal sequence with identical bytes →
**200** `duplicate: true` with no write; equal sequence with different bytes → **409**
`sequence_conflict`; lower sequence → **409** `sequence_replayed`; equal sequence with no stored
digest → **409** `sequence_replayed`, because identity cannot be proven. The digest is never
returned, never logged, and never used for authentication.

**What this asserts.** A valid signature proves the caller holds the registered private key and
is reporting the declared state. It does **not** prove that any content was filtered, blocked, or
clean, and a missing heartbeat is never tampering.

Heartbeat cadence per the specification: report every 5 minutes, warn after 10 minutes
without a heartbeat, alert contacts after 15 minutes — all configurable and expressed in
`.env.example` as defaults, not hard-coded constants.

**Semantics that are part of the contract:** a missing heartbeat produces
`OFFLINE_OR_UNREACHABLE`. It never produces a tampering claim and never triggers a
"protection removed" notification.

### 4.2 Protection event (**SPEC**, enum transcribed)

```json
{
  "device_id": "uuid",
  "event_type": "VPN_DISCONNECTED",
  "occurred_at": "2026-01-01T12:00:00Z",
  "protection_state": "DEGRADED",
  "policy_version": 7,
  "detail": {},
  "client_event_id": "uuid",
  "signature": "base64"
}
```

Event types as extracted: `PROTECTION_ENABLED`, `PROTECTION_DISABLED`, `VPN_DISCONNECTED`,
`FILTERING_UNAVAILABLE`, `POLICY_TAMPERED`, `DEVICE_OFFLINE`, `DEVICE_REBOOTED`,
`APP_REMOVED_OR_UNREACHABLE`, `PROTECTION_RECOVERED`. Confirm the list against the PDF; new
types are additive and must not break older clients.

`POLICY_TAMPERED` is only valid when the device reports local evidence. The backend must
reject or downgrade it if it arrives without the corresponding evidence field.

### 4.3 Policy response (**SPEC** field names, §6.4)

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
  "updated_at": "2026-11-04T00:00:00Z"
}
```

**Correction (X6):** category fields recover as `"block"` strings, not booleans, and
`updated_at` is part of the document. The extracted value list is column-scrambled — confirm
per field against the PDF before this becomes a contract.

`fail_mode` is only honest when the operating system enforces the closed state; the device
must not report `PROTECTED` otherwise.

### 4.4 Protection status response (**PROPOSED**, Q-33)

```json
{
  "device_id": "uuid",
  "protection_state": "OFFLINE_OR_UNREACHABLE",
  "last_heartbeat_at": "2026-01-01T11:00:00Z",
  "heartbeat_age_seconds": 3602,
  "policy_version": 7,
  "policy_version_latest": 9,
  "evaluated_at": "2026-01-01T12:00:02Z"
}
```

`protection_state` is the effective state, so the answer is truthful between sweeps.
`policy_version_latest` is `null` when no policy exists, and `heartbeat_age_seconds` is `null`
when the device has never reported. The body carries no account-status field: account state is
an authorization fact, not part of a device's protection state.

## 5. Cross-cutting rules

| Rule | Detail |
|---|---|
| Idempotency | Event ingestion keyed on `client_event_id`; duplicate submissions are accepted and ignored, never double-counted |
| Pagination | Cursor-based, opaque cursor, bounded page size |
| Errors | Stable machine-readable `code`, human `message`, no internals, no stack traces, no secrets |
| Timestamps | RFC 3339 UTC everywhere |
| Validation | Strict schemas; unknown enum values rejected at ingress, unknown object fields tolerated where the client is older |
| Rate limits | Per-IP and per-account on auth; per-device on heartbeat and events |
| Notifications | Outbox with `dedup_key`, bounded retries, dead-lettering, delivery status recorded |
| Audit | Security-relevant actions recorded; never includes secrets or browsing data |

Error envelope (**PROPOSED**):

```json
{ "error": { "code": "device_not_found", "message": "Device not found." } }
```

## 6. What must be settled before implementation

1. ~~Confirm every path/method above against the PDF.~~ Partially done (X2–X5). Still
   **UNRECOVERED**: §10.2 method↔path pairing, §10.3/§10.5 paths, and the `event_type` enum.
   A human must read those off the PDF; the PROPOSED routes are implemented meanwhile.
2. Confirm the heartbeat signature algorithm and canonicalization (ADR-0004) on hardware.
3. ~~Policy scope~~ — **decided:** per device, materialised from account defaults.
4. Invitation delivery channel (Q-3) — still open; M8 needs it, M1–M2 do not.
5. ~~Delta or snapshot~~ — **decided:** full snapshot, monotonic per-device version, ETag.
6. Refresh-token transport: request body only, no cookies (native clients).
