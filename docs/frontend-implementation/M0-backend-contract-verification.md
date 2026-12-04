# Guardrail — M0 Backend Contract Verification

**Status:** VERIFIED against the implemented backend; documentation drift recorded.
**Scope:** Read-only verification. No backend source, schema, migration, route, test, or configuration was changed.
**Date:** 2026-11-15.

---

## 1. Method and source of truth

The implemented FastAPI routes, schemas, services, security modules, and tests were treated as the source of truth. The planning documents were checked against them, not the reverse. No endpoint, field, status code, or enum was inferred from UI needs.

Primary files inspected:

- `backend/app/api/v1/{auth,devices,protection,accountability,notifications}.py`
- `backend/app/schemas/{auth,devices,heartbeat,policy,events,contacts}.py`
- `backend/app/security/{device_keys,device_signature,event_signature,tokens}.py`
- `backend/app/services/{auth_service,device_service,policy_service,heartbeat_service,event_service,contact_service,notification_planner,notification_delivery,email_adapter}.py`
- `backend/migrations/env.py` and all ten revision files under `backend/migrations/versions/`
- `backend/tests/contract/`, `backend/tests/integration/`, `backend/tests/security/`, `backend/tests/unit/`
- `docs/frontend-api-handoff.md`, `docs/api-contracts.md`, `docs/decisions.md`, `docs/m6-plan.md`, `docs/m7-plan.md`, and the frontend implementation package

The test fixtures use software P-256 keys, not Android Keystore or Apple Keychain. That distinction is important: passing tests prove the backend verifier and wire contract, not device-side key production.

---

## 2. Executed evidence

### Full backend suite

```text
Command: cd backend && .venv/bin/python -m pytest -q
Result: all tests passed; no skips reported in the summary
Exit code: 0
Status: VERIFIED
```

The progress output totals 395 test cases (five lines of 72 plus 35). The suite exercised PostgreSQL-backed integration tests and Redis-backed rate-limit tests against local services; the test configuration skips those tests only when the services are unreachable, and they were reachable during this run.

### Contract-relevant test groups included

- `tests/contract/test_heartbeat_contract.py`
- `tests/contract/test_policy_document.py`
- `tests/integration/test_auth.py`
- `tests/integration/test_devices.py`
- `tests/integration/test_policy.py`
- `tests/integration/test_heartbeat.py`
- `tests/integration/test_m7_events.py`
- `tests/integration/test_m7_contacts.py`
- `tests/integration/test_m7_delivery.py`
- `tests/integration/test_m7_state_alerts.py`
- `tests/integration/test_staleness.py`
- `tests/security/test_replay.py`
- `tests/security/test_token_reuse.py`
- `tests/security/test_contact_tokens.py`
- `tests/unit/test_device_signature.py`
- `tests/unit/test_device_keys.py`

No live SMTP provider, real contact, production database, or production credential was used. Delivery tests use a fake adapter.

---

## 3. Verified contracts

| Area | Verified behavior | Evidence |
|---|---|---|
| Registration | `POST /api/v1/auth/register` returns `202 {"status":"accepted"}` for both new and existing addresses, never returns tokens, and does not echo the password. | `test_auth.py` |
| Login | `POST /api/v1/auth/login` returns a bearer access token, `expires_in=900`, and an opaque refresh token; failures are generic. | `test_auth.py` |
| Refresh rotation | Every successful refresh rotates the token; a consumed token cannot be reused. | `test_auth.py` |
| Refresh reuse | Replaying a consumed token returns `401 token_reuse_detected` and revokes the family, including a token that won a concurrent race. | `test_auth.py`, `test_token_reuse.py` |
| Logout | `POST /auth/logout` returns `204` even for an unknown token and revokes the presented family when known. | `test_auth.py` |
| Access-token lifetime | Access tokens last 900 seconds; there is no access-token revocation list. | `test_auth.py`, `docs/decisions.md` |
| Device enrollment | `POST /api/v1/devices/register` is the implemented route. A new key returns `201`; an identical active retry returns `200` with the same IDs. | `test_devices.py` |
| Device key format | `algorithm="ES256-DER"` means base64 of a P-256 SPKI DER public key, not JOSE raw `r||s`. The server canonicalizes the parsed key. | `test_device_keys.py`, `test_devices.py` |
| Device key exposure | No enrollment, list, or detail response contains public-key material. | `test_devices.py`, `test_heartbeat_contract.py` |
| Device conflicts | A key owned by another account or revoked device returns `409 key_already_registered`; the active-device cap returns `409 device_limit_reached`. | `test_devices.py` |
| Device revocation | `DELETE /devices/{id}` is soft, idempotent, returns `204`, preserves rows, and does not rewrite protection state or send a notification. | `test_devices.py` |
| Heartbeat authentication | A heartbeat requires both a bearer token and a valid `ES256-DER` signature. | `test_heartbeat.py`, `test_replay.py` |
| Canonical heartbeat bytes | Fixed `guardrail-signature-v1` layout, LF separators, no trailing newline, ASCII, lowercase UUIDs, exact timestamp, all states including `network_state`. | `test_device_signature.py` |
| Signature encoding | Standard base64 of DER ECDSA; whitespace, URL-safe base64, non-P-256 keys, and raw JOSE format are rejected. | `test_device_signature.py`, `test_device_keys.py` |
| Sequence | Positive 64-bit, strictly increasing per device; no wraparound. | `test_heartbeat.py`, `test_heartbeat_contract.py` |
| Duplicate identity | Equal sequence plus identical canonical bytes returns `200 duplicate:true`; equal sequence plus different bytes returns `409 sequence_conflict`; lower sequence returns `409 sequence_replayed`. | `test_heartbeat.py`, `test_replay.py` |
| Timestamp | Exactly `YYYY-MM-DDTHH:MM:SSZ`, within ±120 seconds of database time; offsets and fractional seconds are `422`. | `test_heartbeat_contract.py`, `test_replay.py` |
| Offline claim | `offline_or_unreachable` is rejected on the device wire; it is server-derived. | `test_heartbeat.py` |
| Heartbeat state | The server may downgrade a claim (for example `PROTECTED` with disconnected VPN → `DEGRADED`) and never upgrades it. | `test_heartbeat.py` |
| Database outage | Database unavailability is mapped to `503 service_unavailable`, not 401/403/404/409. | `test_heartbeat_contract.py`, `app/errors.py` |
| Policy document | The wire document contains the §6.4 fields plus `policy_version` and `updated_at`; `custom_allowlist` and `custom_blocklist` must be empty. | `test_policy_document.py` |
| Policy ETag | Strong device-scoped ETag; `If-None-Match` returns `304` with no body after authentication and ownership checks. | `test_policy.py`, `test_policy_document.py` |
| Policy missing/revoked | Missing policy is `404 policy_not_found`; revoked device is `404 device_revoked`; a policy is never synthesized. | `test_policy.py` |
| Policy version | Monotonic, append-only per device; identical content is a no-op; rollback creates a new version. | `test_policy.py` |
| Event signature | `guardrail-event-v1` canonical bytes use a metadata digest; evidence is allowlisted per event type. | `test_m7_events.py` |
| Event idempotency | Same `client_event_id` plus same digest is a duplicate; same ID plus different bytes is `409 event_conflict`. | `test_m7_events.py` |
| Tamper evidence | A `policy_tampered` event without required evidence is downgraded to `filtering_unavailable`; it is not sent as a tamper alert. | `test_m7_events.py` |
| Event state effect | An event does not change `devices.protection_state`. | `test_m7_events.py` |
| Contact invitation | `POST /accountability/contacts` returns `contact_id`, `status:"pending"`, and `expires_at`; the raw token is never returned. | `test_m7_contacts.py`, `test_contact_tokens.py` |
| Contact acceptance | Invitation acceptance is POST-only, single-use, token-based, and records per-class consent defaults/overrides. | `test_m7_contacts.py` |
| Contact authorization | Contacts have no account or read surface; owner routes are scoped by the bearer token. Foreign contacts return 404. | `test_m7_contacts.py` |
| Consent vs permission | Contact consent and owner permission are separate; effective delivery requires both plus acceptance and non-revocation. | `test_m7_contacts.py`, `notification_planner.py` |
| Delivery status | Classes are `offline`, `disabled`, `tampered`, `filtering_unavailable`, `recovery`, `invitation`; statuses include `pending`, `retrying`, `handed_off`, `sent`, `dead`. | `test_m7_delivery.py`, `contact_service.py` |
| `sent` meaning | `sent` records SMTP relay acceptance; `delivered_at` remains NULL. It does not mean delivered or read. | `test_m7_delivery.py`, `notification_delivery.py` |
| Unsubscribe | `POST /accountability/unsubscribe` sets `verification_status="revoked"`, stamps `revoked_at`, clears token hash/expiry/ciphertext, deletes pending/retrying outbox rows, and retains contact/PII. | `test_m7_contacts.py`, `contact_service.py` |
| Re-invite after withdrawal | The retained contact blocks a new invitation until the owner removes it. | `test_m7_contacts.py`, `contact_service.py` |
| One-click unsubscribe | The adapter emits `List-Unsubscribe` URL only; there is no `List-Unsubscribe-Post` flow and no mailbox-provider one-click POST shape. | `email_adapter.py`, `docs/m7-token-operations.md` |
| Push | No FCM/APNs registration route or push transport exists. | route inventory, `app/main.py`, `notifications.py` |

### Schema and migration evidence

The revision chain was inspected read-only; no migration was executed.

```text
d9bf0c2d5a26 (initial)
  → f3a91b7c2d84 (heartbeat digest)
  → b7c1a2d3e4f5 (outbox kinds/integrity)
  → c8d2b3e4f5a6 (handoff boundary)
  → d9e3c4f5a6b7 (event payload digest)
  → e1f4d5a6b7c8 (contact consent/permissions)
  → f2a5e6b7c8d9 (account pause)
  → a3b6f7c8d9e0 (state_changed_at)
  → b4c7a8d9e0f1 (notification quotas)
  → c5d8b9e0f1a2 (contact token material)
```

Verified constraints and implications:

- `devices.last_sequence` is `BigInteger`; `last_heartbeat_digest` is a 32-byte SHA-256 value written with the sequence advance.
- `device_keys.algorithm` defaults to `ES256-DER`; `public_key` is unique; keys are bound to a device and soft-revoked by timestamp.
- `protection_policies` is unique on `(device_id, version)`, confirming append-only per-device versions.
- `refresh_tokens` has a unique `token_hash` and a `family_id`; rotation/revocation state is stored per family.
- `protection_events` is unique on `(device_id, client_event_id)` and stores a 32-byte payload digest.
- `accountability_contacts` retains `verification_status`, `revoked_at`, invite/unsubscribe token hashes, and per-contact consent/permission JSON; the normalized email is unique per owner.
- `notification_outbox` statuses include `handed_off`, `sent`, `retrying`, `pending`, and `dead`; kinds include `event_alert`, `device_alert`, and `invitation`; the only notification channel is `email`.
- `notification_quotas` stores scope UUIDs only, with no recipient PII.

The migrations confirm that the API is backed by constraints, not only service-layer checks. They also show two operational preconditions: `b7c1a2d3e4f5` requires an empty outbox and `d9e3c4f5a6b7` requires an empty events table during upgrade. The older deterministic invitation scheme is invalidated by `c5d8b9e0f1a2`; pending invitations must be removed and recreated. These are migration-history facts, not client-side API behavior, and no migration was run in M0.

---

## 4. Documentation discrepancies

The implementation is internally consistent; the following documents are stale or describe planned rather than implemented behavior. They were not edited outside the permitted `docs/frontend-implementation/` boundary.

| Location | Discrepancy | Resolution |
|---|---|---|
| `docs/architecture.md` §3 | Lists FCM/APNs as the notification stack. | No push transport exists. Use email-only and PLAN-09; do not plan FCM/APNs. |
| `docs/android-enrollment.md` §3 | Steps 4 and 9 say `POST /devices` and “register the push token.” | Implemented enrollment is `POST /devices/register`; no push token endpoint exists. |
| `docs/api-contracts.md` §3.3 | Says `POST /protection/events` is “Not implemented (M7).” | The route and tests exist and are implemented. The event contract is authoritative. |
| `docs/m6-plan.md` §3.6 | Says database failure surfaces as `500 internal_error` “today.” | `app/errors.py` now maps database unavailability to `503 service_unavailable`; ADR-0016 records the newer decision. |
| `docs/frontend-implementation/README.md` | Earlier blocker numbering used `PLAN-04` for hosting and `PLAN-05` for minimum API, and `PLAN-06`/`PLAN-07` for iOS/push. | Corrected to the canonical register: PLAN-04 minimum API, PLAN-05/Q-02 hosting, PLAN-08 iOS, PLAN-09 push. |
| `docs/frontend-design/` | Only `.DS_Store` is present. | PLAN-01 remains open; no design fidelity claim is possible. |

No API endpoint, field, status code, or enum was invented to resolve these discrepancies.

---

## 5. Findings that affect the client

1. **No blocklist artifact.** `adult_content`, `adult_ads`, and `known_proxies` are flags only. The policy response carries no domains, signature, license, or artifact URL. A DNS engine cannot enforce the flags from this payload (PLAN-02).
2. **No capability contract.** `safe_search` and `youtube_restricted_mode` are present in the policy document but have no enforceable DNS mechanism or client capability field. The client must not acknowledge them (PLAN-03).
3. **No push.** The backend has no token registration, push provider, or push delivery route (PLAN-09).
4. **Offline event window.** Events carry a timestamp that must be within ±120 seconds of server time. A queued event older than the window cannot be submitted as a new event. The client must treat an offline event queue as a bounded local diagnostic, not as durable server history. `notification_enqueued` means an outbox row was created, not that email was sent.
5. **Local sign-out is not server revocation.** A local sign-out can always clear the device. Server-side refresh-token revocation is confirmed only by a successful `POST /auth/logout` (`204`); if offline, that confirmation does not exist and the refresh family may remain valid until expiry. See `M0-architecture-decisions.md`.
6. **Policy drift and state.** The server evaluates staleness and policy drift; a device's local claim can be downgraded. The client must display the evaluated state with its evidence, not a cached “Protected” label.

---

## 6. Limitations

- Tests use software-generated P-256 keys. They do not prove Android Keystore or Apple Keychain behavior.
- No live SMTP server was used. `sent` behavior is verified with a fake adapter and database state.
- No production database, account, contact, or email was used.
- No Android, iOS, browser, accessibility, or hardware test was performed by this backend verification.
- The test suite’s local PostgreSQL and Redis instances are development/test services, not production infrastructure.

---

## 7. Verdict

**Backend contract verification: PASS.**

The implemented backend matches the client-facing planning assumptions for auth, device key registration, heartbeat canonicalization and replay handling, policy ETag behavior, event evidence, contact consent separation, delivery status semantics, and unsubscribe revocation. The remaining gaps are product/backend contract gaps (PLAN-02, PLAN-03, PLAN-09, one-click unsubscribe), design-package absence (PLAN-01), and stale documentation, not a frontend implementation defect.
