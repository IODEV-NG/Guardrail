# M3 — Device Enrollment and Cryptographic Identity

**Status:** IMPLEMENTED AND AUTOMATED-VERIFIED WITH BLOCKERS  
**Date:** 2026-11-17  
**Verdict:** **PASS WITH BLOCKERS**  
**Scope:** Android device enrollment, Keystore identity, device list/detail/revocation, and enrollment UI wiring.

This report covers only M3. M2 authentication remains functionally unchanged. No backend, schema, migration, deployment, brand, or specification change was made.

---

## 1. Objective and result

M3 gives the Android app a per-device, non-exportable P-256 signing identity and registers its public key through the backend's implemented device routes. It persists only local identity metadata, retries ambiguous enrollment with the same key, reconciles an uncertain outcome instead of creating a second identity, surfaces key invalidation as a recovery state, and exposes device management in Settings.

Implemented:

- EC P-256 key generation in Android Keystore with no private-key export path.
- SPKI DER public key, base64 encoded for `POST /api/v1/devices/register`.
- Canonical `guardrail-signature-v1` bytes, SHA-256 ECDSA, DER signatures, and local verification self-test.
- Enrollment state machine: restoring, not enrolled, enrolling, enrolled, uncertain, failed, key invalidated, revoked.
- Persisted device ID, key ID, enrolled-at, enrollment name, status, pending flag, and a one-way account-owner hash.
- Device list, device detail, and soft revocation through the implemented bearer-authenticated routes.
- Onboarding enrollment screen and Settings device management connected to real repository state.
- Explicit re-enrollment that revokes the known server device before deleting the local key.
- Tests for crypto, state transitions, error semantics, concurrency, restart, key loss, list/detail/revoke, and the real local backend.

### Material contract limitation

The implemented backend authenticates `POST /devices/register`, `GET /devices`, `GET /devices/{id}`, and `DELETE /devices/{id}` with the account bearer token. It does **not** verify a device signature on those routes. Server-side proof of possession is enforced only on signed heartbeat/event routes, which are M6 scope.

M3 therefore implements and tests device signing, but does not claim that registration proves possession of the private key to the server. That remains an M6 dependency.

---

## 2. Exact files

### Production code

| File | Change |
|---|---|
| `android/core/data/src/main/java/com/guardrail/core/data/ApiContracts.kt` | Added device request/response DTOs, `DeviceApi`, and extended `GuardrailApi`; removed the M1 stub `devices()` declaration. |
| `android/core/data/src/main/java/com/guardrail/core/data/HttpApiClient.kt` | New shared bounded transport for auth and device routes. HTTPS enforcement, no redirects, bounded bodies, stable error-code parsing, no logging. |
| `android/core/data/src/main/java/com/guardrail/core/data/HttpAuthApi.kt` | Refactored to delegate to `HttpApiClient`; contract bodies, status handling, and parsing remain M2-compatible. |
| `android/core/data/src/main/java/com/guardrail/core/data/HttpDeviceApi.kt` | New strict client for register/list/detail/revoke. Rejects malformed UUIDs, oversized fields, unexpected algorithms/statuses, and invalid responses. |
| `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentity.kt` | Key/store interfaces, stored identity model, owner hash, canonical heartbeat bytes, strict DER checks, local signature verification. |
| `android/core/data/src/main/java/com/guardrail/core/data/DeviceIdentityManager.kt` | Enrollment state machine, same-key retry/reconciliation, explicit re-enrollment, list/detail/revoke, revocation reconciliation, failure mapping. |
| `android/app/src/main/java/com/guardrail/android/AndroidKeystoreDeviceKeyStore.kt` | Non-exportable Keystore P-256 key, 91-byte SPKI validation, DER signing, missing/invalidated classification, no automatic replacement. |
| `android/app/src/main/java/com/guardrail/android/SharedPreferencesDeviceIdentityStore.kt` | Local metadata persistence with atomic commits and fail-closed read validation. Stores no key material and no account address. |
| `android/app/src/main/java/com/guardrail/android/DeviceViewModel.kt` | UI state/actions for enrollment, retry, list, detail, revoke, re-enroll, and user-facing failure text. |
| `android/app/src/main/java/com/guardrail/android/AppModule.kt` | Hilt providers for device transport, Keystore key store, metadata store, and identity repository. |
| `android/app/src/main/java/com/guardrail/android/GuardrailApp.kt` | Device state/actions wiring, real onboarding enrollment route, real Settings device list/detail, explicit setup-again navigation. |
| `android/app/src/main/java/com/guardrail/android/MainActivity.kt` | Hosts `DeviceViewModel` and passes device state/actions to the app graph. |
| `android/feature/onboarding/src/main/java/com/guardrail/feature/onboarding/OnboardingScreens.kt` | Added real `DeviceEnrollmentScreen` and status model; no timer-based success or protection claim. |
| `android/feature/settings/src/main/java/com/guardrail/feature/settings/SettingsScreens.kt` | Real device count, loading/error/empty states, retry, and explicit re-enrollment confirmation. |

### Tests

| File | Coverage |
|---|---|
| `android/core/data/src/test/java/com/guardrail/core/data/DeviceIdentityTest.kt` | 26 JVM tests: SPKI, signing/verification, golden canonical bytes, DER rejection, enrollment, retry, restart, concurrency, 409/401/429/5xx, account mismatch, missing/invalidated key, list/detail/revoke, server revocation, explicit re-enrollment. |
| `android/core/data/src/test/java/com/guardrail/core/data/HttpDeviceApiTest.kt` | 5 JVM tests: exact register body/bearer header, stable 409 code, list/detail parsing, 204-only revoke, path-ID rejection, malformed response rejection. |
| `android/core/data/src/test/java/com/guardrail/core/data/DeviceBackendIntegrationTest.kt` | 2 opt-in real-backend tests: enroll/list/detail/restart/revoke/re-enroll; same key refused for a second account. |
| `android/app/src/androidTest/java/com/guardrail/android/AndroidKeystoreDeviceKeyStoreTest.kt` | 7 instrumentation tests: real Keystore non-exportability, 91-byte SPKI, DER signing, key reuse/deletion, missing key, wrong-curve invalidation, metadata privacy, backup disabled. |
| `android/app/src/androidTest/java/com/guardrail/android/GuardrailAppTest.kt` | Updated for device state; added uncertain-enrollment and registered-device UI assertions. |

---

## 3. Backend contract used

The backend implementation was inspected before coding. M3 consumes only these implemented routes:

| Method | Path | Auth | Result used by M3 |
|---|---|---|---|
| `POST` | `/api/v1/devices/register` | Bearer access token | `201` new device, `200` idempotent re-registration |
| `GET` | `/api/v1/devices` | Bearer access token | `{ "devices": [ ... ] }` |
| `GET` | `/api/v1/devices/{device_id}` | Bearer access token | summary plus `key_id`, `algorithm`, `policy_version` |
| `DELETE` | `/api/v1/devices/{device_id}` | Bearer access token | `204` soft/idempotent revocation |

Registration body:

```json
{
  "device_name": "Pixel 8",
  "platform": "android",
  "os_version": "15",
  "app_version": "0.1.0-dev",
  "enrollment_mode": "consumer",
  "algorithm": "ES256-DER",
  "public_key": "<base64 SPKI DER>"
}
```

Registration response fields consumed: `device_id`, `key_id`, `algorithm`, `status`, `protection_state`, `enrolled_at`.

Implemented error semantics:

| Status | Stable code | M3 behavior |
|---|---|---|
| `401` | `invalid_token` | Authentication failure; pending identity retained; no second key. |
| `403` | `account_disabled` | Account-disabled failure. |
| `409` | `key_already_registered` | Terminal key conflict; one key only; no retry loop. |
| `409` | `device_limit_reached` | Distinct product-limit failure; no retry loop. |
| `422` | validation, `invalid_public_key`, `unsupported_algorithm` | Device identity marked unusable. |
| `429` | `rate_limited` | Failure with bounded `Retry-After`. |
| `503` / `5xx` | `service_unavailable` | Uncertain; same-key reconciliation allowed. |
| `404` | `device_not_found` | Removal/detail not-found. |

The backend's default device cap is `10` per account. There is no public cap endpoint, so M3 does not invent one or query a hidden value.

---

## 4. Identity and enrollment design

### Keystore identity

- Alias: `guardrail.device.identity.v1`.
- Algorithm: EC P-256 (`secp256r1`), 256-bit field and order.
- Purposes: sign and verify; SHA-256 digest; no user-authentication requirement.
- Public material: X.509 SPKI DER, required to be exactly 91 bytes.
- Private material: no encoded form is exposed; no export, backup, or transfer path exists.
- Missing or permanently invalidated keys are surfaced. The store never generates a replacement as part of a read.

### Local metadata

`SharedPreferencesDeviceIdentityStore` stores only:

- `device_id`
- `key_id`
- `enrolled_at`
- `owner_hash` — SHA-256 of the normalized account email
- `status` — active or revoked
- `pending`
- `pending_name`

It does not store the email, public key, private key, access token, refresh token, or signatures. A malformed or incomplete record throws a storage error rather than being treated as “not enrolled,” which prevents a silent second enrollment.

### Enrollment state machine

```text
Restoring
  ├─ no record ─────────────────────────────► NotEnrolled
  ├─ key missing/invalidated ───────────────► KeyInvalidated
  ├─ pending ───────────────────────────────► Uncertain
  ├─ revoked ───────────────────────────────► Revoked
  └─ complete + key usable + owner match ───► Enrolled

NotEnrolled / Failed / Revoked
  └─ enroll(name) ──────────────────────────► Enrolling
       ├─ success ──────────────────────────► Enrolled
       ├─ ambiguous network/5xx ────────────► Uncertain
       ├─ 409 conflict/limit ───────────────► Failed (terminal)
       └─ key/validation problem ───────────► KeyInvalidated/Failed

Uncertain
  └─ retryEnrollment() ── same persisted key ─► Enrolled / Uncertain / Failed
```

Key rules:

- A `pending` record is written **before** the network request.
- Any ambiguous timeout/network/5xx result becomes `Uncertain`.
- Retry reuses the same Keystore key and public key; it never generates a second identity.
- A local `200` idempotent registration completes normally.
- A `409 key_already_registered` is terminal; there is no automatic loop or new key.
- A `409 device_limit_reached` is a product limit, not a key conflict.
- Re-enrollment is explicit only: revoke the known server device, then delete the local key and metadata.
- A process restart with pending metadata restores `Uncertain`; with complete metadata restores `Enrolled`; with a lost key restores `KeyInvalidated`.
- Enrollment is serialized with a mutex, so concurrent attempts create one key and one registration.

---

## 5. UI wiring

- Onboarding naming now starts real enrollment and routes to a real status screen.
- The status screen shows:
  - in-progress registration;
  - successful registration with the registered device name;
  - uncertain state with “Check registration”;
  - failures with retry/back;
  - key-invalidated/revoked states with explicit “Set up this phone again.”
- Success says only that the **device identity** is registered. It does not claim VPN, filtering, or protection is active.
- Settings shows the real account device count and list, with loading, error, retry, and empty states.
- Device detail loads the authenticated detail route and shows enrollment, last check-in, applied policy when present, and last-reported state.
- Removal uses the existing soft-revocation confirmation language and calls `DELETE`; it does not claim remote wipe or alter protection state.
- Explicit setup-again revokes the known device, clears the local key and metadata, and returns to naming.

---

## 6. Deviations from the milestone file list

The M3 milestone expected `core/security/`, `feature/devices/`, `core/database/`, and `core/datastore/`. The existing Android project has `core/data`, `app`, `feature/onboarding`, and `feature/settings`; no Room database or DataStore module exists. M3 therefore used the established structure rather than creating new modules:

- identity and repository live in `core/data`;
- Android Keystore and SharedPreferences implementations live in `app`;
- device management UI lives in the existing `feature/settings` module;
- no Room cache was added because the backend list is small and there was no existing cache/DAO convention to extend.

This preserves the smallest correct change and avoids new dependencies or modules.

---

## 7. Explicitly not implemented

- Server-side signature verification at registration (not present in the backend).
- Heartbeat/event signing integration (M6).
- Key rotation, attestation, StrongBox selection, managed/Device Owner mode, remote wipe.
- Protection/VPN/policy changes.
- Push, contacts, iOS, deployment.
- Production backend configuration or real-device enrollment.

---

## 8. Boundary

No backend code, schema, migration, environment configuration, brand kit, design package, or specification was changed. No file was staged, committed, pushed, or deployed.
