# Android M6 — Heartbeat, Protection State and Recovery: Implementation Readiness

**Status:** **READY WITH BLOCKERS**  
**Date:** 2026-11-19  
**Scope:** Documentation and architecture assessment only. No Android runtime code, backend code, schema, migration, dependency, policy, signing, or release change was made.  
**Milestone under assessment:** Android M6 — Heartbeat, protection state, and recovery, as defined in [`android-milestones.md`](android-milestones.md).  
**Backend milestone:** M6 — Heartbeat authentication and replay protection, implemented in the repository and recorded in ADR-0016. This assessment does not redefine it.

---

## 1. Verdict

Android M6 can safely start on a **heartbeat-only phase** using the implemented Android device identity, Android Keystore, local protection monitor, and authenticated session. It cannot yet satisfy the full milestone because:

1. The app has **no heartbeat, sequence store, protection API, scheduler, or event queue**.
2. The app has **no approved filtering policy**, so its healthy-tunnel claim is `DEGRADED / PASS_THROUGH_NO_POLICY`; `UNVERIFIED`, `DISABLED`, and offline remain valid local states.
3. All 19 M5.2/M5.3 approval items are **AWAITING**; no M5 filtering artifact, signing key, category completeness rule, expiry model, or policy-backed `PROTECTED` claim is authorized.
4. The backend exposes no way to read `last_sequence`. Loss or corruption of the local sequence cannot be reconciled by reading server status; the conservative recovery is explicit re-enrollment.
5. A durable Android event queue has no approved storage mechanism or dependency in this project. It must remain a separate, gated workstream.

**What is ready now:** signed heartbeat transport for `DEGRADED`, `UNVERIFIED`, and `DISABLED` states with `policy_version = 0`; sequence persistence and fail-closed recovery; five-minute in-service scheduling; status/last-check-in presentation; and error/recovery handling.  
**What is not ready:** `PROTECTED` reporting backed by policy, policy-version acknowledgement, category-completeness claims, and durable event reporting.

---

## 2. Evidence reviewed

### 2.1 Documentation

- [`docs/m6-plan.md`](../m6-plan.md) — backend M6 design and implementation record.
- [`docs/decisions.md`](../decisions.md) — ADR-0016 and the M6 decision record.
- [`docs/api-contracts.md`](../api-contracts.md) — heartbeat/status wire contract.
- [`docs/security.md`](../security.md) — signature, replay, and protection-state controls.
- [`docs/frontend-implementation/android-milestones.md`](android-milestones.md) — Android M6 definition and dependencies.
- [`docs/frontend-implementation/android-architecture.md`](android-architecture.md) — planned heartbeat, state, storage, and recovery architecture.
- [`docs/frontend-implementation/M4.1-protection-reliability-report.md`](M4.1-protection-reliability-report.md), [`M4.1-runtime-validation-report.md`](M4.1-runtime-validation-report.md), and [`M4.1-runtime-findings-remediation.md`](M4.1-runtime-findings-remediation.md) — current local-state evidence.
- [`docs/frontend-implementation/M0.3-heartbeat-consistency.md`](M0.3-heartbeat-consistency.md) — prior local-backend heartbeat consistency evidence.
- [`docs/frontend-implementation/M3-device-identity-implementation.md`](M3-device-identity-implementation.md) — device identity, Keystore, enrollment, and re-enrollment behavior.
- [`docs/frontend-implementation/M5.1-protection-state-matrix.md`](M5.1-protection-state-matrix.md), [`M5.2-approval-register.md`](M5.2-approval-register.md), [`M5.3-implementation-readiness.md`](M5.3-implementation-readiness.md), and [`M5.3-approval-evidence-register.md`](M5.3-approval-evidence-register.md) — policy/state gates and approval status.

### 2.2 Implementation

- `backend/app/api/v1/protection.py`
- `backend/app/schemas/heartbeat.py`
- `backend/app/services/heartbeat_service.py`
- `backend/app/security/device_signature.py`
- `backend/app/repositories/devices.py`
- `backend/app/models/devices.py`
- `backend/app/errors.py`
- `backend/migrations/versions/f3a91b7c2d84_m6_heartbeat_identity.py`
- `backend/app/schemas/events.py`, `backend/app/services/event_service.py`, `backend/app/security/event_signature.py`
- `android/core/data/.../DeviceIdentity.kt`, `DeviceIdentityManager.kt`, `AuthSessionRepository.kt`, `ApiContracts.kt`
- `android/app/.../AndroidKeystoreDeviceKeyStore.kt`, `SharedPreferencesDeviceIdentityStore.kt`, `GuardrailViewModel.kt`
- `android/service/vpn/.../ProtectionState.kt`, `GuardrailVpnService.kt`
- `android/core/model/.../Protection.kt`, `HealthEvidence.kt`

### 2.3 Execution evidence

The focused backend suite was executed on this checkout:

```text
Command:
cd backend
uv run pytest tests/unit/test_heartbeat_schemas.py tests/contract/test_heartbeat_contract.py \
  tests/integration/test_heartbeat.py tests/security/test_replay.py \
  tests/integration/test_m7_events.py -q
Result: 92 tests, 0 failures, 0 errors, 0 skipped; exit 0
Status: VERIFIED
```

This verifies the backend contract and the currently implemented event endpoint. It does **not** verify Android-produced signatures against the backend, production transport, Android runtime scheduling, or device lifecycle behavior.

### 2.4 Repository state

The working tree was already entirely untracked in this workspace (`git status` showed the repository directories as untracked before this assessment). Branch: `main`. No staging, commit, push, deployment, or release was performed.

---

## 3. Verified backend heartbeat contract

### 3.1 Endpoint and authentication

| Item | Verified value |
|---|---|
| Method/path | `POST /api/v1/protection/heartbeat` |
| Authentication | Bearer access token **and** a valid device signature |
| Content | One JSON heartbeat object; unknown fields are rejected |
| Response | JSON object on `200`; stable `{"error":{"code","message","fields"?}}` envelope on errors |
| Transport | HTTPS in production; the development flavor may use a debug-only cleartext localhost exception |
| Backend state evaluation | One evaluator; a heartbeat may be downgraded, never upgraded |

### 3.2 Request fields

The schema is strict (`extra="forbid"`). These are the exact fields:

| Field | Rule |
|---|---|
| `device_id` | UUID; must belong to the authenticated account and be unrevoked |
| `key_id` | UUID; must belong to that device, be unrevoked, be within `not_before`/`not_after`, and use `ES256-DER` |
| `sequence` | Integer `1..2^63-1`; strictly increasing per device; no wraparound |
| `timestamp` | Exactly `YYYY-MM-DDTHH:MM:SSZ`; no fractional seconds, offset, lowercase `z`, or space separator |
| `protection_state` | Closed lowercase enum: `protected`, `degraded`, `unverified`, `disabled` |
| `vpn_state` | Closed lowercase enum: `connected`, `disconnected`, `unknown` |
| `network_state` | Closed lowercase enum: `online`, `offline` |
| `policy_version` | Integer `0..2^31-1`; the applied policy version, not the latest published version |
| `signature` | Standard base64, no whitespace/URL-safe alphabet, ES256 DER, decoded length at most 128 bytes |

`offline_or_unreachable` is deliberately rejected on the wire. It is a server-derived state and is not a valid device claim.

### 3.3 Canonical signed bytes

The signature is **ES256-DER** — ECDSA P-256 with SHA-256, DER-encoded, standard base64. The signed bytes are ASCII, LF-separated, with no trailing newline and this fixed order:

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

The server canonicalises UUIDs as lowercase hyphenated strings; integers are base 10; every value is the wire token as sent. The client signs the exact timestamp string it sends; the server does not normalise it before verification.

### 3.4 Server check order

The implementation follows this order:

```text
1. schema validation                 422
2. bearer authentication             401
3. account status                    403
4. device ownership                  404 device_not_found
5. device revocation                 404 device_revoked
6. per-device rate limit             429
7. key lookup and validity           401 invalid_signature
8. signature verification            401 invalid_signature
9. sequence/digest classification    200 duplicate, 409 conflict/replay
10. timestamp window                 409 timestamp_out_of_window
11. atomic sequence gate             200
```

The rate limit is applied only after the caller owns an active device. A foreign caller cannot spend a victim's quota. Duplicate/replay classification precedes the timestamp check so an identical accepted retry is not mislabelled as a clock error.

### 3.5 Sequence, duplicate and replay behavior

The server stores `devices.last_sequence` and `devices.last_heartbeat_digest` (`SHA-256` of the accepted canonical bytes). Both are written in the same conditional `UPDATE` that advances the sequence.

| Case | Server response | Write |
|---|---|---|
| `sequence > last_sequence`, timestamp in window | `200`, evaluated state | Sequence, digest, timestamp, state, acknowledgement |
| `sequence == last_sequence`, identical canonical bytes | `200`, `duplicate: true` | None |
| `sequence == last_sequence`, different bytes | `409 sequence_conflict` | None |
| `sequence < last_sequence` | `409 sequence_replayed` | None |
| Equal sequence with no stored digest | `409 sequence_replayed` | None |
| `sequence = 2^63-1` with different bytes | `409 sequence_conflict` | None; no wraparound |
| `sequence > 2^63-1` | `422 validation_error` | None |

An identical retry is idempotent **only** when the canonical bytes are identical, including the timestamp. Re-signing the same sequence with a new timestamp is a conflict, not a duplicate.

### 3.6 Error contract and client meaning

| HTTP | Code | Client interpretation |
|---|---|---|
| `401` | `invalid_token` | Access token missing/expired/malformed; use the normal session refresh path, then stop reporting if it remains invalid |
| `403` | `account_disabled` | Authorization issue; keep local enforcement, stop server reporting, show account state, never relabel local protection as `DISABLED` |
| `404` | `device_not_found` | Unknown or foreign device; stop reporting and require explicit identity recovery |
| `404` | `device_revoked` | Device was revoked; stop reporting, mark enrollment revoked, require explicit re-enrollment |
| `429` | `rate_limited` | Retry after `Retry-After` (`60` seconds by default); do not tight-loop |
| `401` | `invalid_signature` | Key unknown, revoked, outside its window, unsupported, or wrong; stop reporting and require key/re-enrollment recovery; never auto-generate a key |
| `409` | `sequence_conflict` | Same sequence used with different bytes; do not reuse it; recover without a tight loop |
| `409` | `sequence_replayed` | Local counter is behind the server; there is no status field that reveals the server's sequence |
| `409` | `timestamp_out_of_window` | Device/server clock disagreement or stale request; refresh clock evidence, do not loop |
| `422` | `validation_error` | Client contract bug; field names only, never values |
| `503` | `service_unavailable` | Database/infrastructure outage; retry with backoff, preserve session, policy, and local enforcement |
| `500` | `internal_error` | Unexpected server failure; retry conservatively; never re-enroll automatically |

The current implementation and tests return **503** for database unavailability. `docs/m6-plan.md` §15.3 still describes 503 as deferred; ADR-0016 and the implementation are newer and were verified. This assessment follows the code and tests, not the stale plan row.

### 3.7 Success response

The `200` response has exactly these keys:

```json
{
  "device_id": "uuid",
  "protection_state": "PROTECTED",
  "policy_version": 7,
  "sequence": 4211,
  "last_heartbeat_at": "2026-01-01T12:00:02Z",
  "duplicate": false
}
```

- `protection_state` is the server's evaluated, stored state in uppercase internal form, not an echo of the claim.
- `last_heartbeat_at` is database time, not the device timestamp.
- No key material, public key, signature, digest, policy document, or server internals are returned.

### 3.8 Status endpoint

`GET /api/v1/protection/status?device_id=<uuid>` is implemented and read-only.

- It requires bearer auth and ownership.
- It checks `401` → `403 account_disabled` → `404 device_not_found` → `404 device_revoked` → `200`.
- It never takes a row lock, updates a sequence, or acknowledges a policy.
- It returns `device_id`, `protection_state`, `last_heartbeat_at`, `heartbeat_age_seconds`, `policy_version`, `policy_version_latest`, and `evaluated_at`.
- It evaluates staleness on read, so a device can be `OFFLINE_OR_UNREACHABLE` between sweeps.
- It does **not** return `last_sequence` or `last_heartbeat_digest`.

### 3.9 Cadence and server-side staleness

| Setting | Value |
|---|---|
| Expected report interval | 300 seconds |
| Warn/offline threshold | 600 seconds |
| Alert threshold | 900 seconds; reserved for the notification milestone |
| Per-device heartbeat/event rate limit | 20 requests per 60 seconds by default |
| Server clock skew allowance | ±120 seconds |
| Stale-device sweep | Every 60 seconds, bounded batches |
| `last_heartbeat_at` source | Database `now()` |

The server does not infer tampering from a missing heartbeat. It reports `OFFLINE_OR_UNREACHABLE` with cause unknown.

### 3.10 Event endpoint — implemented, but not part of the heartbeat dependency

The repository also contains `POST /api/v1/protection/events` with:

- Bearer auth plus an ES256-DER device signature;
- request fields `device_id`, `key_id`, `client_event_id`, `event_type`, `timestamp`, `protection_state`, `policy_version`, `evidence`, `signature`;
- closed event types `protection_disabled`, `vpn_disconnected`, `filtering_unavailable`, `policy_tampered`, `protection_restored`;
- canonical `guardrail-event-v1` bytes with a SHA-256 metadata digest;
- idempotency by `(device_id, client_event_id)` plus payload digest;
- response `{event_id, duplicate, notification_enqueued}`;
- no device-state change.

A focused event integration test passed. However, `docs/m7-plan.md` still says `/protection/events` is unimplemented and that migration head is `f3a91b7c2d84`; the repository now has an event migration and the implemented route/service/tests. The current Alembic head is `c5d8b9e0f1a2`. This is a **documentation/authorization drift**, not permission to redefine M7 or to add Android event behavior in this assessment. Android M6 should treat events as a separate, gated contract and must not implement a durable event queue until its storage and ownership are approved.

---

## 4. Verified Android integration points

### 4.1 Device identity and signing

Implemented:

- `AndroidKeystoreDeviceKeyStore` generates an EC P-256 key in Android Keystore with `SHA256withECDSA`, no user-authentication requirement, and no private-key export path.
- The public key is X.509 SPKI DER, required to be exactly 91 bytes, base64 standard encoded.
- `DeviceIdentityRepository` persists `device_id`, `key_id`, `enrolled_at`, owner hash, status, and pending enrollment metadata; it does not persist key material.
- `DeviceSignature.canonicalHeartbeat` already assembles the correct v1 line order and rejects non-ASCII values.
- `DeviceSignature.verify` uses JCA and rejects non-DER/trailing signature shapes; it does not impose low-S normalisation.
- Enrollment retries reuse the same key; a key conflict is terminal; key invalidation is surfaced rather than replaced silently.

Gaps relevant to M6:

- `DeviceSignature.canonicalHeartbeat` does **not** validate or normalise UUIDs, the timestamp form, sequence bounds, or enum values. It should not be used as the M6 signer without a shared validator that exactly mirrors the backend schema.
- The production Android signer has not been exercised against the live backend in this assessment. The M0.3 disposable harness proved a Java-signed heartbeat was accepted; that is historical harness evidence, not final-app evidence.
- There is no `HeartbeatSigner`/`ProtectionApi` consuming this identity yet.

### 4.2 Session and authentication

Implemented:

- Access token is memory-only; refresh token is stored through `SessionStore` and the Android Keystore implementation.
- `AuthSessionRepository.authorized` performs single-flight refresh, replays a request once after a `401`, and maps `account_disabled` to session termination.
- `503` is treated as transient and does not clear the session.
- Logout clears local credentials before the best-effort server logout and returns `localCleared`, `serverRevoked`, and `hadSession` separately.
- The VPN service is in the same application process as the Hilt singletons, so it can use `AuthSessionManager` once wired.

Gaps and constraints:

- There is no heartbeat API client and no telemetry coordinator.
- A local sign-out is not proof of confirmed server-side refresh-token revocation. The UI must use `serverRevoked`; it must not say “signed out everywhere” when it is false.
- If the refresh token is invalid, the app can still run local DNS protection; only server reporting stops.
- An account-disabled response must not be rendered as the device's `DISABLED` protection state.

### 4.3 VPN and local state

Implemented:

- `GuardrailVpnService` owns the TUN descriptor and reports service/tunnel loss through `LocalProtectionMonitor`.
- `LocalProtectionMonitor` separates `serviceActive`, `tunnelOwned`, `foregroundService`, last health evidence, and health freshness.
- Health checks run every 60 seconds with a 3-second timeout; the freshness threshold is 180 seconds.
- `HealthEvidencePolicy` returns `MISSING`, `INVALID`, `STALE`, or `FRESH` conservatively for absent, pre-session, future, and backwards-clock timestamps.
- `ProtectionSnapshot.displayState` fails closed: `PROTECTED` requires a live read, `FRESH` health, and all local evidence.
- No service restart restores `PROTECTED`; `processStart()` is `UNVERIFIED / PROCESS_START`.
- The current service passes `policyVerified = false`, so a healthy M4 tunnel is `DEGRADED / PASS_THROUGH_NO_POLICY`.
- `LocalProtectionStatus.isLive` means the last local health observation is fresh, not that filtering is active.

Gaps relevant to M6:

- The evaluator has four booleans, not the M5 policy evidence model. It does not verify a signed policy, expiry, trusted time, or category completeness.
- `GuardrailViewModel` sets `policyVersion = null` and `policy = null`; it does not derive the heartbeat policy version from an applied artifact.
- `ProtectionSnapshot.backendAcknowledged` exists but is never set. It must remain diagnostic if M6 uses it.
- `lastHeartbeatAt` currently comes from the demo/device summary, not from a locally observed successful heartbeat.

### 4.4 Persistence available today

There is no Room database and no DataStore module in the Android build. The implemented stores are:

- `SharedPreferencesDeviceIdentityStore` — device identity metadata, synchronous `commit()`, fail-closed read validation, backup disabled.
- `AndroidKeystoreSessionStore` — encrypted refresh token and session metadata.
- No sequence store.
- No event queue.
- No last-successful-heartbeat store.

The planned architecture document describes Room/DataStore, but those do not exist. M6 must not assume them.

### 4.5 Missing M6 surfaces

- `core/data` declares `GuardrailApi.protectionStatus` and `policy`, but `HttpDeviceApi` implements only registration/list/detail/revoke. There is no `ProtectionApi` implementation.
- There is no `service/telemetry` module and no heartbeat scheduler.
- There is no sequence reserve/persist/advance implementation.
- There is no event queue, event DTO, event signer, or event retry state.
- There is no server-clock offset store; `Clock.systemUTC()` is injected directly.

---

## 5. Protection-state ownership

### 5.1 Authority

The Android app is authoritative for **local protection state**. The backend is authoritative for **server-side acknowledgement and accountability state**. These are different facts and must not be merged.

The single UI state remains `ProtectionSnapshot.displayState` plus `healthFreshness`. A server response may be displayed as a separate “last check-in” or “server acknowledgement” fact, but it may not set, raise, or lower `displayState`.

### 5.2 Evidence combination

| Evidence | Local source | Effect |
|---|---|---|
| Process is live and just evaluated | `LocalProtectionMonitor` / process start | A persisted state is never current authority |
| Service running | `serviceActive` | Required for a protection claim; absence is `UNVERIFIED`/`DISABLED` |
| Foreground service | `foregroundService` | Required by the M5.1 model; currently service is foreground while running |
| Tunnel owned | `tunnelOwned`, descriptor validity, reader loop | Required; ownership is not inferred from an interface name |
| DNS reader healthy | service reader/watchdog | Required; loss fails closed |
| Upstream path healthy | recent bounded DNS/upstream check | Required; do not infer from policy download |
| Health freshness | `HealthEvidencePolicy.freshness` | Only `FRESH` can support `Live` or `PROTECTED`; `STALE`, `MISSING`, `INVALID` cannot |
| Policy snapshot active | M5 policy application | Not implemented; currently false |
| Policy signature/payload valid | M5 verifier | Not implemented; currently false |
| Policy fresh and time-trusted | M5 expiry/time model | Not implemented; currently false |
| Category coverage complete | M5 category model | Not implemented; currently false |
| Device enrolled | `DeviceIdentityRepository` | Required for server reporting, not a local DNS evidence input |
| Device revoked | server 404 / explicit removal | Stops reporting and changes enrollment UX; not a tamper claim |
| Backend heartbeat acknowledgement | response to a signed report | Diagnostic only; cannot upgrade local state |

### 5.3 Preserved rules

1. **Backend acknowledgement cannot upgrade local protection.** A server `PROTECTED` response while local evidence is `DEGRADED` leaves local state `DEGRADED`.
2. **A successful heartbeat does not prove DNS filtering is working.** It proves key possession and a declared claim.
3. **A functioning DNS tunnel without an approved filtering policy remains degraded/pass-through.** This is the current M4 behavior and must remain until M5 is approved.
4. **Stale, missing, or invalid health evidence cannot establish `PROTECTED`.** The 180-second rule and `displayState` fail-closed behavior remain.
5. **A missed heartbeat is ambiguous.** It is not tampering, bypass, or proof of user misconduct.
6. **An unavailable backend must not silently disable otherwise functioning local protection.** No heartbeat is not a reason to stop the TUN.
7. **A revoked device must not report itself as successfully enrolled.** Heartbeat stops; enrollment is shown revoked; local protection may continue unless a separate product decision says otherwise.
8. **Process restart must not restore stale `PROTECTED`.** `processStart()` remains `UNVERIFIED / PROCESS_START`.

### 5.4 Local state to heartbeat claim

The heartbeat claim is derived from the **local evaluated state**, not from the UI title alone and not from the last server response.

| Local `displayState` | Heartbeat claim | `vpn_state` | `network_state` | Policy version |
|---|---|---|---|---|
| `PROTECTED` and all M5 evidence passes | `protected` | `connected` | `online` | Applied, verified version |
| `DEGRADED` | `degraded` | `connected` if the tunnel is owned, otherwise `disconnected`/`unknown` | `online` | Applied version or `0` |
| `UNVERIFIED` | `unverified` | `unknown` if ownership is not established; `connected` only with current ownership | `online` | `0` or applied verified version if one exists |
| `DISABLED` | `disabled` | `disconnected` for a user/OS stop; `unknown` if the cause is not established | `online` | `0` |
| `OFFLINE_OR_UNREACHABLE` | **Do not send** | — | — | — |

`OFFLINE_OR_UNREACHABLE` is not sent because a device that just reached the server is not unreachable. If the local state is offline, skip the heartbeat; the server's stale sweep will report absence. On network recovery, re-evaluate and send a fresh heartbeat with a new sequence, never a queued old report.

`vpn_state` must reflect actual local ownership, not the user's intent or the last server state. `network_state` is `online` for a request that is being sent; do not manufacture an `offline` heartbeat.

### 5.5 Policy version acknowledgement

`policy_version` means the highest policy version the device has **applied and verified**, not the latest version the backend published.

- Until M5 is approved and implemented, send `0`.
- Never send the demo policy version or a downloaded-but-not-applied version.
- Never increase the value based on a backend response alone.
- After M5, the value must come from the same atomic policy application that made the local state `PROTECTED`; an acknowledgement is invalid if the artifact was not installed.
- The server never decreases the stored value; a lower claim cannot roll it back.

### 5.6 Server response handling

The heartbeat response may be stored as:

```text
last successful heartbeat at (server timestamp)
last accepted sequence
last server-evaluated state
duplicate flag
```

It may be displayed as “Last check-in” and “Server reports …” with the server evaluation clearly labelled. It must not overwrite `ProtectionSnapshot.state`, `displayState`, `healthFreshness`, or the local reason. A server-side downgrade is not a local failure; a server-side `PROTECTED` is not local proof.

---

## 6. Persistence and recovery design

### 6.1 Sequence record — reuse existing storage

No new database or DataStore dependency is justified for a single 64-bit sequence. The existing device identity `SharedPreferences` file already provides synchronous `commit()` writes, fail-closed validation, and backup exclusion. Extending the existing identity store to own the sequence record is the smallest compatible design.

Recommended record, keyed by the enrolled `device_id`:

```text
format_version = 1
device_id = UUID
last_reserved_sequence = Long
last_acknowledged_sequence = Long?
last_successful_heartbeat_at = String?
last_server_state = String?
```

Rules:

- The sequence is scoped to the current enrolled `device_id`; a different device identity must not inherit it.
- `last_reserved_sequence` is the highest value that has been persisted for a send attempt. `last_acknowledged_sequence` is diagnostic and never decreases.
- Reserve under a process-wide mutex; the app currently has one application process.
- `reserveNext` reads the record, validates the device ID, computes `max(reserved, acknowledged) + 1`, checks `<= 2^63-1`, writes the new reserved value with `commit()`, and returns only after the write succeeds.
- If `commit()` fails or the record is corrupt, **do not send**. Surface `SEQUENCE_UNAVAILABLE` / reporting recovery. Never reset to `1` for an already enrolled device.
- On `200`, persist `last_acknowledged_sequence`, `last_successful_heartbeat_at`, `last_server_state`, and `duplicate` after the response. A failure to persist this diagnostic metadata does not undo the accepted heartbeat, but it must be surfaced as a local storage warning.
- On an uncertain network/timeout outcome, keep the reserved value. Within the same process, retry the **exact frozen canonical bytes** if the local state has not changed; otherwise abandon that attempt and reserve the next value. Never re-sign the same sequence with different bytes.
- On process death, the reserved value is durable; the next process reserves the next value. Gaps are valid; the server only requires strictly increasing values.
- On `409 sequence_conflict`, do not reuse the sequence. Make at most one controlled recovery attempt with the next sequence after a bounded delay; if it still fails, enter recovery. Do not loop.
- On `409 sequence_replayed`, there is no read-only server sequence to reconcile against. The conservative recovery is explicit re-enrollment after the user confirms; never silently reset or guess the sequence.
- On `MAX_SEQUENCE`, report exhaustion and require re-enrollment.

This is not a transactional database. `SharedPreferences.commit()` is the strongest existing scalar-write primitive in this project. It is sufficient for one integer; it is **not** sufficient for a durable event queue.

### 6.2 Crash-consistency truth

The design deliberately prefers a skipped sequence over a reused one:

```text
reserve N and persist  ->  sign N  ->  send N  ->  receive outcome
                              |            |
                              |            +-- crash: N may be accepted; next process uses N+1
                              +-- crash before send: N is skipped; next process uses N+1
```

A gap in `sequence` is valid. Reusing `N` with different bytes is not.

### 6.3 Sequence loss

There is no `GET /protection/status` field for `last_sequence`, and no device-detail field for it. If the local sequence record is missing or corrupt while the device identity is active:

- Do not send `sequence = 1`.
- Do not infer the sequence from the last heartbeat timestamp.
- Do not silently generate a new device/key.
- Stop heartbeat reporting and show a recovery state.
- Require explicit re-enrollment, which revokes the known server device and creates a new device identity, only after user confirmation.

This is a product/engineering decision recorded in §10. The alternative — adding a read-only sequence field to the backend — is a backend contract change and is outside this planning task.

### 6.4 Last-successful metadata

Store only diagnostic metadata:

- server `last_heartbeat_at`;
- accepted sequence;
- server-evaluated state;
- duplicate flag;
- last local attempt time and last error category.

Do not store the access token, refresh token, signature, canonical bytes, public key, or policy document in this record. A missing or invalid record means “No check-in yet” or “Check-in history unavailable”; it never creates a protection claim.

### 6.5 Pending heartbeats across restart

Do not queue heartbeats across process death, reboot, long offline periods, or force-stop. A stale heartbeat would misrepresent current state. On resume:

1. re-evaluate local state;
2. if offline, do not send;
3. reserve a new sequence;
4. send one fresh heartbeat.

The exact frozen request may be retried only within the same process and only while its local state and timestamp remain representative.

### 6.6 Event queue

A durable event queue is **not** part of the heartbeat-only path and has no approved storage in the current project.

- SharedPreferences is insufficient for an ordered, bounded, idempotent event queue with per-row retry state and crash-safe updates.
- The project has no Room dependency or database.
- Adding Room (or a new framework SQLite database) is a dependency/storage decision that requires approval under the project rules.
- Until that decision, event reporting remains blocked. Do not fake durability with an in-memory list or a SharedPreferences JSON blob.

If approved later, the queue must persist a stable `client_event_id` before send, retain the exact signed event bytes for identity, bound the queue, define a drop policy that never silently discards integrity events, and send one event per request with bounded retry. Events never change local or server protection state.

### 6.7 Authentication refresh

- Heartbeat uses `AuthSessionManager.authorized`; it must never read or persist the access token directly.
- A `401` triggers the existing single-flight refresh and one replay.
- If refresh is transient (`0`, network, `5xx`, `503`), keep local protection and retry with backoff; do not sign out and do not stop the TUN.
- If refresh is invalid, expired, reused, or the account is disabled, stop server reporting and show the appropriate session/account state. Local DNS protection continues.
- A successful refresh must not change the heartbeat claim, sequence, or local state.
- Keep heartbeat and refresh single-flight; never send two heartbeats concurrently with the same sequence.

### 6.8 Local sign-out versus server-side revocation

`AuthSessionRepository.logout()` clears local credentials first and then makes a best-effort server logout. It returns:

- `localCleared` — local refresh-token storage was cleared;
- `serverRevoked` — the logout request returned success;
- `hadSession` — a stored session existed.

The UI and reporting logic must distinguish:

- **Local sign-out:** heartbeat stops; the device remains enrolled server-side; local protection may continue; the server may still hold a valid refresh token until it expires or is revoked.
- **Confirmed server-side refresh-token revocation:** `serverRevoked = true`; still not the same as device revocation.
- **Device revocation:** heartbeat/status return `404 device_revoked`; the device is no longer manageable; re-enrollment is required; local DNS protection is not automatically stopped by this assessment.

Never claim “signed out on all devices” from a local clear alone.

### 6.9 Device revocation and key invalidation

- On `404 device_revoked`: stop heartbeat, mark the stored identity `REVOKED`, show the existing re-enrollment path, and do not claim successful enrollment. Do not auto-delete the key or auto-generate a replacement.
- On `404 device_not_found`: treat as an identity/account mismatch recovery; do not retry in a loop.
- On `401 invalid_signature`: stop reporting, classify key/reporting recovery, and require explicit re-enrollment if the key is invalid. Do not silently create a second key.
- On local Keystore `INVALIDATED`/`MISSING`: stop reporting, surface `KeyInvalidated`, and require explicit re-enrollment. Local VPN protection may continue but cannot be reported as enrolled.
- Re-enrollment revokes the known server device, deletes the local key and metadata, and resets sequence state because a new `device_id` is created.

### 6.10 Clock changes

- The server accepts only timestamps within ±120 seconds of database time.
- Use UTC `Clock` and format exactly to seconds with `Z`.
- Capture a conservative server-clock offset from the HTTP `Date` header on normal API responses; do not depend on a new endpoint.
- Do not use `evaluated_at`, policy timestamps, or a prior response as a substitute for the current clock.
- Do not rewrite a timestamp after signing.
- On `409 timestamp_out_of_window`, refresh the offset from a response, retry once with a new sequence and timestamp if the local state is still current, then enter a time-recovery state. Do not loop.
- A backwards device clock must not restore `PROTECTED`; the health-freshness policy already treats pre-session/future evidence as invalid.
- A clock change does not invalidate an already accepted heartbeat; it affects the next report and local policy freshness (M5).

### 6.11 Process, service, and reboot behavior

| Event | Heartbeat behavior | Local behavior |
|---|---|---|
| Process start | No restoration of old claim; start `UNVERIFIED`, then send fresh if service is active and local evaluation permits | `processStart()` resets |
| Service stop by user | Best-effort one `disabled` heartbeat if network/auth allow; do not block stop; stop loop | `DISABLED / USER_STOPPED` |
| VPN revocation | Stop loop; no false report | `DISABLED / VPN_REVOKED` |
| Service/process death | No heartbeat; server eventually offline | No persisted authority |
| Force-stop | No heartbeat; no restart guarantee | No boot/WorkManager path |
| Reboot | No boot receiver; no automatic heartbeat or VPN | `UNVERIFIED` on next launch |
| Backend outage | Retry with backoff; keep local | Local enforcement unchanged |
| Auth failure | Stop reporting; keep local | Show session/account issue |
| Key invalidation | Stop reporting | Show re-enrollment |

---

## 7. Scheduling recommendation

### 7.1 In-service cadence

- Send the first heartbeat only after the local state and health evidence have been evaluated.
- While the VPN foreground service is running, target **every 300 seconds**, with a small jitter (recommended 0–30 seconds) to avoid synchronized bursts. Do not jitter past the 600-second warn threshold.
- Send an immediate heartbeat on a meaningful local state transition (for example `UNVERIFIED` → `DEGRADED`, `DEGRADED` → `DISABLED`, or recovery to `DEGRADED`) after a short debounce. Do not send on every 60-second health check.
- Never send `OFFLINE_OR_UNREACHABLE`; skip while offline and send fresh after recovery.
- Do not send a heartbeat while the app has no enrolled identity, no auth session, or a revoked/invalidated key.

### 7.2 Retry and backoff

| Outcome | Recommendation |
|---|---|
| Network timeout / no connectivity | No tight retry; wait for connectivity, then fresh heartbeat. Same-process frozen request may be retried once if still current. |
| `429` | Honor `Retry-After`; do not retry before it expires |
| `503` | Retry with bounded exponential backoff (30 s, 60 s, 120 s, 240 s; cap at the next 300 s cadence) |
| `401 invalid_token` | Existing session refresh path; one replay; then stop reporting if still unauthorized |
| `401 invalid_signature` | Stop; key/re-enrollment recovery |
| `409 sequence_conflict` | One controlled next-sequence recovery; then stop and require recovery |
| `409 sequence_replayed` | Stop; explicit re-enrollment/reconciliation; no guessing |
| `409 timestamp_out_of_window` | Refresh clock offset; one retry; then time-recovery state |
| `404 device_revoked` | Stop; enrollment-revoked state |
| `422` | Treat as a contract bug; stop the loop and report diagnosis |

### 7.3 Process death, force-stop, reboot, offline

- **Process death:** no heartbeat; no background resurrection beyond supported Android service behavior. On restart, re-evaluate and send fresh.
- **Force-stop:** no heartbeat and no automatic restart. The server reports absence; this is not tampering.
- **Reboot:** no boot receiver and no automatic protection or heartbeat. This preserves the approved M4.1 no-covert-activation behavior.
- **Offline recovery:** no queued old heartbeat; send one fresh report.
- **FGS interruption:** the heartbeat loop is owned by the foreground VPN service; when that service is gone, no report is sent. The server's 600/900-second thresholds handle absence.
- **WorkManager:** do not add it as a five-minute substitute. Its minimum periodic interval is 15 minutes, it is inexact, and it cannot keep a VPN service alive. The current project has no WorkManager dependency. WorkManager remains a separate, approved design decision if ever used as a best-effort recovery channel; it is not part of M6 readiness.
- **Final disabled report:** best-effort only. The user's stop action must not wait on the network. If the final report cannot be sent, the server sees offline rather than disabled; the UI must not claim the server was notified.

### 7.4 What the app must not promise

- A heartbeat every five minutes under Doze, force-stop, reboot, or OEM battery management.
- That a missed heartbeat means tampering.
- That a successful heartbeat means DNS filtering is active.
- That a server acknowledgement keeps local protection alive after the app stops.

---

## 8. Security and privacy review

| Area | Requirement |
|---|---|
| Key material | Private key remains non-exportable in Android Keystore; never log or persist it |
| Signatures | Sign exact canonical bytes; standard base64 DER; no JOSE raw `r‖s`; do not log signature or canonical bytes |
| Access/refresh tokens | Use the existing session manager; never log, persist access tokens, or put tokens in heartbeat/event payloads |
| Heartbeat content | Only the nine contract fields; no domains, URLs, IP addresses, SSIDs, browsing history, or free text |
| Event content | Only closed event types and allowlisted evidence; no domains, page titles, or free text |
| Sequence | Not a secret, but integrity-sensitive; persist before send and fail closed on corruption |
| Server trust | A 200 is an acknowledgement, not proof of local enforcement; never upgrade local state |
| Revocation | Neutral language; no tamper accusation; no remote-wipe claim |
| Backend outage | Keep local enforcement; do not disable DNS because reporting failed |
| Logging | Stable event names and non-sensitive IDs only; no tokens, signatures, payloads, domains, or contact PII |
| Transport | HTTPS in production; cleartext only for the existing debug localhost path |
| Permissions | No new permissions for M6; INTERNET and existing VPN/FGS permissions only |
| Background behavior | No boot receiver, no hidden process, no exact-alarm loop, no Accessibility/notification listener |
| Storage | Sequence/last-check-in are diagnostic; refresh token remains encrypted; no new database without approval |
| Clock | Server time is the only authority for freshness; device timestamp is a signed claim checked by the server |
| Test data | Use generated keys and test accounts only; do not send real user data to tests |

The heartbeat does not collect browsing content. The event contract has a bounded evidence allowlist, but Android must not implement event emission until the event queue and event semantics are approved.

---

## 9. M5 dependency gates

All 19 M5.2/M5.3 items remain **AWAITING — NOT APPROVED**. The M5.3 readiness document records 0 approved and 20 blocked implementation dependencies. The M5.1 decisions are accepted design, not approvals.

| Workstream | Required approvals/artifacts | Can proceed now? |
|---|---|---|
| Heartbeat transport, canonical signing, sequence, scheduler, status, last-check-in | None from M5, provided the claim is `DEGRADED`/`UNVERIFIED`/`DISABLED` and `policy_version = 0` | **Yes, heartbeat-only phase** |
| Policy-backed `PROTECTED` and applied policy version | `APV-03`, `APV-04`, `APV-05`, `APV-06`, `APV-07`, `APV-08`, `APV-09`, `APV-13`, `APV-14`, `APV-15`, `APV-16`, `APV-19` | **No** |
| Source/legal/category activation | `APV-01`, `APV-02`, `APV-04`, `APV-17`, `APV-19` | **No** |
| Parser/install and DNS enforcement | `APV-13`, `APV-14`, `APV-15` | **No** |
| Production signing/rotation/compromise/release/hosting | `APV-08`, `APV-09`, `APV-10`, `APV-11`, `APV-12` | **No for production**; local heartbeat development does not require them |
| State/UI claims and copy | `APV-16` | **No for new policy-backed claims**; existing M4.1 five-state behavior is the current baseline |
| Historical M5 reconciliation | `APV-18` | Can remain outstanding for heartbeat-only; it is an implementation-clarity risk |

### 9.1 Heartbeat functionality that can be developed independently

- Contract DTOs and exact canonical signer with backend vectors.
- Sequence store, reservation, crash-gap, overflow, and corruption handling.
- Authenticated heartbeat client with refresh integration.
- Local state → wire claim mapper for `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE` skip.
- Five-minute in-service scheduler, transition triggers, backoff, and 429/503 handling.
- Last-check-in and server-acknowledgement presentation that cannot upgrade local state.
- Process restart, stop, revocation, key invalidation, auth expiry, and offline recovery UX.
- Backend contract tests against a local/staging backend with generated test keys.

### 9.2 Functionality blocked by M5

- Any claim of `PROTECTED` backed by a policy.
- Any non-zero applied policy version acknowledgement.
- Policy signature, expiry, time-trust, category-completeness, and LKG evaluation.
- Policy-dependent event semantics (`filtering_unavailable`, `policy_tampered`, recovery).
- Source attribution, category enablement, and filtering claims.

Android M6 may implement the transport and display scaffolding for these, but it must not activate or claim them.

---

## 10. Open questions and decisions required

| ID | Question | Recommendation | Effect if unresolved |
|---|---|---|---|
| D-01 | How should the app recover if sequence storage is lost while the device identity remains? | Fail closed; explicit re-enrollment after user confirmation. Do not reset to 1. | Device cannot report; a backend read field would be a separate contract change |
| D-02 | Should one best-effort `disabled` heartbeat be sent when the user stops protection? | Yes, best effort only; never block the stop; otherwise the server reports offline | Server may not learn `DISABLED`; UI must not claim it did |
| D-03 | Is durable event reporting in Android M6 or a separate milestone? | Separate gated workstream; heartbeat-only path first | Event queue storage/dependency and M7 contract ownership remain unresolved |
| D-04 | How is server acknowledgement displayed? | Separate “Last check-in / Server reports” fact, never state authority | Risk of a server response upgrading local UI |
| D-05 | What server-clock source is used before the first successful response? | HTTP `Date` header where available; otherwise system UTC with one bounded retry | First heartbeat may be rejected with `timestamp_out_of_window` |
| D-06 | Which M5 artifact/state decisions are required for the first policy-backed claim? | APV-03..09, 13..16, 19 at minimum; source/legal APV-01/17/19 for any source | No `PROTECTED` claim |
| D-07 | Does local DNS protection continue after sign-out or device revocation? | Continue local enforcement; stop server reporting only; never claim enrolled | Product ambiguity; avoid silently disabling safety |
| D-08 | Are 10 s connect / 15 s read the heartbeat timeouts? | Reuse the existing `HttpApiClient` timeouts; no infinite request | Uncertain outcomes must be handled as retries, not failures |
| D-09 | What is the exact re-enrollment UX after `sequence_replayed` or `device_revoked`? | Explicit confirmation; revoke known device; new identity; never automatic | User could be stuck without a recovery path |
| D-10 | Is physical-device validation of Android-produced ES256-DER signatures a release gate? | Yes; ADR-0004 remains REQUIRES VALIDATION | Backend software-key tests do not prove Keystore byte production |
| D-11 | Who owns the `m7-plan`/event contract drift? | Backend/M7 owner; Android must not infer approval from code alone | Event integration could be built against an unauthorized contract |
| D-12 | Is WorkManager ever permitted as a fallback? | Not in M6; if later, separate dependency/design approval and no five-minute promise | Avoid a false cadence claim |

---

## 11. Final recommendation

**READY WITH BLOCKERS.**

The heartbeat-only Android M6 phase is ready to begin because:

- the backend endpoint, signature format, sequence/replay rules, status route, errors, and 503 behavior are implemented and verified by tests;
- Android already has the non-exportable P-256 identity, DER signer, session refresh, VPN ownership monitor, five-state model, and 180-second health freshness;
- the state-ownership rules preserve the M4.1 fail-closed behavior and the “no upgrade from a backend acknowledgement” invariant.

It is not ready for full milestone acceptance because:

- no M5 approval is in place, no policy artifact path exists, and the current app cannot verify policy freshness or category completeness;
- no sequence-loss recovery contract exists without re-enrollment;
- no durable event queue storage/dependency is approved;
- Android-produced signatures have not been validated against the backend on a physical device;
- the event documentation and implementation are out of sync, so event work needs an owner decision before Android consumes it.

**Implementation must stop at the heartbeat-only phase until D-01, D-03, D-06, and the relevant M5 gates are decided. It must not claim `PROTECTED`, acknowledge a non-zero policy version, implement filtering, or add a durable event queue in this assessment.**
