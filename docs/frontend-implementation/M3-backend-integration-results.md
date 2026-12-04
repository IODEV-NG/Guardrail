# M3 — Android-to-Backend Integration Results

**Status:** VERIFIED against the local `guardrail_test` backend  
**Date:** 2026-11-17  
**Backend:** `http://127.0.0.1:8000` (local development instance; no production system was touched)

---

## 1. What was reconciled

Before implementation, the backend routes, schemas, services, ownership checks, and device tests were inspected. M3 uses the implemented contract, not the older milestone shorthand or handoff prose.

| Operation | Implemented route | Auth | Success | Notes |
|---|---|---|---|---|
| Register device | `POST /api/v1/devices/register` | Bearer access token | `201` new; `200` same-key idempotent | Public key is base64 SPKI DER. |
| List devices | `GET /api/v1/devices` | Bearer access token | `200` `{ "devices": [...] }` | Summaries only. |
| Device detail | `GET /api/v1/devices/{device_id}` | Bearer access token | `200` | Adds `key_id`, `algorithm`, `policy_version`. |
| Revoke device | `DELETE /api/v1/devices/{device_id}` | Bearer access token | `204` | Soft and idempotent. Foreign/unknown is `404 device_not_found`. |

Registration request fields:

```json
{
  "device_name": "M3 Integration Phone",
  "platform": "android",
  "os_version": "integration",
  "app_version": "0.1.0",
  "enrollment_mode": "consumer",
  "algorithm": "ES256-DER",
  "public_key": "<base64 SPKI DER>"
}
```

The app sends `platform=android`, `enrollment_mode=consumer`, `algorithm=ES256-DER`, and a 91-byte P-256 SPKI public key encoded as standard base64.

Registration response fields consumed by the app:

```json
{
  "device_id": "<uuid>",
  "key_id": "<uuid>",
  "algorithm": "ES256-DER",
  "status": "active",
  "protection_state": "<string>",
  "enrolled_at": "<timestamp>"
}
```

Summaries additionally consume:

```text
device_name, platform, os_version, app_version, enrollment_mode,
last_heartbeat_at, revoked_at
```

Detail adds `policy_version` and may include `key_id`/`algorithm`. The app does not persist or display `key_id`.

---

## 2. Error contract observed

| Status | Stable code | App mapping |
|---|---|---|
| `401` | `invalid_token` | Authentication failure |
| `403` | `account_disabled` | Account disabled |
| `404` | `device_not_found` | Not found |
| `409` | `key_already_registered` | Terminal key conflict |
| `409` | `device_limit_reached` | Device limit |
| `422` | `invalid_public_key` | Key unusable |
| `422` | `unsupported_algorithm` | Key unusable |
| `422` | validation error | Validation |
| `429` | `rate_limited` | Rate limited; bounded `Retry-After` retained |
| `503` | `service_unavailable` | Uncertain during enrollment; server failure for management |

The backend default cap is `10` devices per account. No cap endpoint is exposed, and M3 does not invent one.

---

## 3. Executed integration results

### 3.1 Device backend integration

```text
Command:
  cd android
  GUARDRAIL_TEST_API_URL='http://127.0.0.1:8000' \
    ./gradlew :core:data:test \
    --tests 'com.guardrail.core.data.DeviceBackendIntegrationTest'

Result: BUILD SUCCESSFUL
Tests: 2 passed
Exit code: 0
Status: VERIFIED
```

Test 1 — `enrollListDetailRestartRevokeAndExplicitReenroll`:

1. Created and signed in a throwaway account.
2. Enrolled a real P-256 key under `M3 Integration Phone`.
3. Verified successful new-key registration and one local key generation.
4. Listed devices and found the enrolled device as active and current.
5. Read device detail and confirmed the returned `policy_version` field.
6. Recreated the repository with the same metadata/key (restart); `restore()` returned enrolled.
7. Repeated enrollment; no second key was generated.
8. Revoked the device; local state became `Revoked`; the backend list showed `revoked`.
9. Ran explicit re-enrollment; the local key and metadata were cleared and state became `NotEnrolled`.

Test 2 — `theSameKeyCannotRegisterToASecondAccount`:

1. Created two throwaway accounts.
2. Enrolled the same in-memory P-256 public key to the first account.
3. Attempted enrollment to the second account.
4. Backend returned `409 key_already_registered`; the app mapped it to `KEY_CONFLICT`.
5. No second key was generated and no local device ID was stored.

### 3.2 Android JVM suite with the backend enabled

```text
Command:
  cd android
  GUARDRAIL_TEST_API_URL='http://127.0.0.1:8000' \
    ./gradlew :core:data:test --rerun-tasks

Result: BUILD SUCCESSFUL
Tests: 72 passed, 0 skipped, 0 failed
Exit code: 0
Status: VERIFIED
```

This includes the three M2 auth integration tests and the two M3 device integration tests.

### 3.3 Backend device suites

```text
Command:
  cd backend
  ./.venv/bin/pytest \
    tests/security/test_device_ownership.py \
    tests/unit/test_device_keys.py \
    tests/unit/test_device_signature.py \
    -q

Result: 46 passed
Exit code: 0
Status: VERIFIED
```

No backend file was modified. An earlier baseline run had one flaky failure in `test_whitespace_and_urlsafe_base64_are_refused` caused by URL-safe base64 being identical to standard base64 when the payload contains no `+` or `/`; the final repeated run passed 46/46. That test is pre-existing and outside M3.

---

## 4. Contract discrepancies recorded

1. **Registration is bearer-only.** The backend does not verify a device signature on `POST /devices/register`. The milestone and architecture prose describe device signing, but possession proof is only enforced on signed heartbeat/event routes. M3 does not claim otherwise; M6 owns the signed heartbeat.
2. **The app paths include `/api/v1`.** Milestone shorthand says `/devices/register`; the implemented contract is `/api/v1/devices/register`.
3. **`200` is idempotent success, not a conflict.** The client treats both `200` and `201` as successful registration responses.
4. **There is no public device-cap endpoint.** The cap is backend configuration (default `10`); the UI must not query an invented route.
5. **List response is wrapped.** `GET /devices` returns `{ "devices": [...] }`, not a bare array.
6. **Device summaries do not include `key_id`.** Only detail does. The app therefore does not display or depend on `key_id` in the list.

---

## 5. Limitations

- Local backend only; no production or staging backend was contacted.
- Throwaway accounts and devices were created in the local `guardrail_test` database.
- The backend test account was not manually driven to the 10-device cap; cap behavior is covered by the backend suite and the client's stable `device_limit_reached` mapping.
- Integration is repository/HTTP-level, not a full Compose UI E2E login-and-enroll journey.
- Device registration performed here does not prove possession to the server, for the contract reason above.
- No heartbeat, protection status, policy, VPN, contacts, or push traffic was implemented or verified.

**Integration result: PASS WITH BLOCKERS.**
