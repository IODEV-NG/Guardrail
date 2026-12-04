# Android M6 Phase 2.6 — Security Acceptance

**Status:** **HEARTBEAT SECURITY INVARIANTS VERIFIED AGAINST LOCAL BACKEND; RESIDUAL GAPS RECORDED**
**Date:** 2026-11-23
**Scope:** Evaluate the Phase 2.6 Android-to-backend flow against the requested security invariants.
**Related:** [E2E results](M6-phase2.6-heartbeat-e2e-results.md) · [Milestone review](M6-phase2.6-MILESTONE-REVIEW.md)

---

## 1. Invariant results

| Invariant | Evidence | Status |
|---|---|---|
| Private keys never leave Android Keystore | Enrollment used `AndroidKeystoreDeviceKeyStore`; public key was 91-byte SPKI DER; `KeyStore.getKey(...)` returned a `PrivateKey` whose `encoded` value was `null`; only signatures and public bytes crossed the API | **VERIFIED** |
| Heartbeat signatures use the existing canonical contract | `HeartbeatSigner` signed `DeviceSignature.canonicalHeartbeat`; the backend accepted sequences 1, 2, and 3 with `ES256-DER` | **VERIFIED** |
| No sequence reset or unsafe reuse | The sequence store persisted 1, 2, and 3; a fresh store instance returned reservation 4; conflict and replay did not advance or reset stored sequence 3 | **VERIFIED** |
| Identical retries preserve exact signed bytes | The same `SignedHeartbeat` object was sent twice; the backend returned `200` with `duplicate:true`; a different payload at the same sequence returned `409 sequence_conflict` | **VERIFIED** |
| Server acknowledgements never upgrade local protection state | The app reported `UNVERIFIED` with policy 0; the coordinator stored the server’s check-in metadata only; no local protection evidence was synthesized and no `PROTECTED` claim was accepted | **VERIFIED** |
| Backend errors never produce false `PROTECTED` | Conflict, replay, and unreachable-backend paths were exercised; the coordinator’s server state remained `UNVERIFIED`, and the session remained `SignedIn` after a network failure | **VERIFIED** |
| Authentication secrets and signatures are not logged | Full API 35/26 logcat scans found no test email, password, `access_token`, `refresh_token`, `Bearer` authorization, signature prefix, or `signature=` value; backend logs contained no request bodies or signatures | **VERIFIED** |
| Local sign-out remains distinct from confirmed server revocation | Confirmed logout returned `localCleared=true`/`serverRevoked=true` and rejected the old refresh token; offline logout returned `localCleared=true`/`serverRevoked=false` | **VERIFIED** |
| Authentication expiry and refresh | API 35 old bearer returned `401 invalid_token` after the 60-second TTL; refresh returned `200`; the new bearer was accepted. The app’s accelerated clock also triggered a refresh and refresh-token rotation | **VERIFIED** |
| Device revocation is authoritative for server reporting | Server revocation returned `204`; local metadata and the device list reported `REVOKED`; the key row was revoked | **VERIFIED** |
| Ownership checks remain server-side | The flow used the authenticated account’s own device; backend ownership and foreign-device behavior are covered by the existing backend integration suite, not re-proven in this Android run | **PARTIAL** |
| Tampered-signature rejection | The Android E2E exercised a valid signature over different bytes at the same sequence (conflict), not a corrupted signature; the backend security suite covers corrupt/foreign signatures | **NOT REPROVEN** |

---

## 2. Detailed evidence

### 2.1 Private-key boundary

`AndroidKeystoreDeviceKeyStore` generated a P-256 key with:

- `PURPOSE_SIGN | PURPOSE_VERIFY`;
- `DIGEST_SHA256`;
- `setUserAuthenticationRequired(false)`;
- no export API.

The test asserted:

```text
public key: 91-byte SPKI DER
privateKey.encoded: null
```

The backend received only the base64 SPKI public key and base64 DER signatures.

### 2.2 Canonical payload and duplicate identity

The accepted heartbeat path uses one canonical encoder:

```text
guardrail-signature-v1
device_id=...
key_id=...
sequence=...
timestamp=...
protection_state=...
vpn_state=...
network_state=...
policy_version=...
```

The backend’s acceptance of the Android signature proves the Android encoder and backend verifier agree for the exercised payloads. The identical retry reused the same frozen `SignedHeartbeat`; the server’s `duplicate:true` response confirms the same canonical bytes and digest were recognized.

The conflict used sequence 3 with a different protection claim. It received `409 sequence_conflict`, and the database retained sequence 3 and its original digest. The older sequence 2 received `409 sequence_replayed`.

### 2.3 Local state versus server acknowledgement

The heartbeat claim was `UNVERIFIED` with `policy_version=0`, which is the only honest phase-one claim available without an applied policy. The server returned `UNVERIFIED`.

The coordinator updates `HeartbeatCheckIn` with the server timestamp, server state, sequence, duplicate flag, and acknowledgement status. It does not write local protection evidence or promote the local protection state. The test asserted that the server state was never `PROTECTED` after conflict, replay, or outage.

### 2.4 Log redaction

The scan covered full logcat buffers, not only test-run lines. The searched values were:

```text
phase26-
integration-pass-123
guardrail-signature-v1
access_token
refresh_token
Authorization: Bearer
signature=
```

Both API 35 and API 26 scans returned `NO_MATCHES`.

Backend structured logs recorded:

- user ID;
- device ID;
- sequence;
- evaluated protection state;
- policy version;
- duplicate flag;
- rejection reason.

They did not record request bodies, signatures, passwords, tokens, or canonical bytes.

### 2.5 Sign-out boundary

Confirmed logout:

```text
localCleared=true
serverRevoked=true
hadSession=true
old refresh token -> 401
```

Offline logout, using an unreachable API while the valid refresh session was still in local storage:

```text
localCleared=true
serverRevoked=false
hadSession=true
```

The offline test then revoked the remaining server session through the real API. The two outcomes are distinct and are not collapsed into a false “revoked everywhere” claim.

---

## 3. Security boundaries preserved

| Boundary | Result |
|---|---|
| Production auth/crypto protocol changed | **NO** |
| Backend API/schema/migration changed | **NO** |
| Policy/filtering added | **NO** |
| `PROTECTED` claimed without policy evidence | **NO** |
| Event queue, Room, WorkManager, or boot receiver added | **NO** |
| Production credentials or data used | **NO** |
| Backend exposed publicly | **NO** |
| Repository staged, committed, or pushed | **NO** |
| Android app APK changed | **NO** — hash unchanged |
| Production service/manifest/Gradle changed | **NO** — hashes unchanged |

The only source addition is the test-only `HeartbeatBackendE2ETest.kt` file. The backend ran against the existing `guardrail_test` database with session-only configuration.

---

## 4. Residual risks and limitations

1. **Physical hardware:** Emulator Keystore behavior is not proof of OEM/StrongBox behavior. Physical-device key generation, invalidation, and signing remain **NOT VERIFIED**.
2. **Corrupt-signature E2E:** The Android run did not send a corrupted signature. The backend’s existing security tests cover this; a future Android test should include a deliberately corrupted DER signature.
3. **Foreign-device E2E:** The Android run did not attempt a second account’s device. Backend ownership tests cover the contract.
4. **Transport:** The test used debug-only cleartext to `10.0.2.2`. Production HTTPS, certificate validation, and a deployed backend were not exercised.
5. **UI:** The app’s Compose sign-in/enrollment flow was not driven; production repositories were used directly in the instrumentation process.
6. **Minimum-TTL refresh behavior:** At `ACCESS_TOKEN_TTL_SECONDS=60`, the 30-second client skew causes refresh on each authorized call. This is documented as an observation in the E2E results; it was not changed because production auth behavior is outside the authorized scope.
7. **Policy-backed protection:** `PROTECTED`, policy download/filtering, non-zero policy acknowledgement, and event reporting remain unauthorized/not implemented.

---

## 5. Verdict

**KEYSTORE PRIVATE-KEY BOUNDARY: VERIFIED.**
**CANONICAL SIGNATURE ACCEPTANCE: VERIFIED.**
**SEQUENCE / DUPLICATE / CONFLICT / REPLAY: VERIFIED.**
**NO FALSE `PROTECTED` FROM SERVER RESPONSES OR ERRORS: VERIFIED.**
**TOKEN/SIGNATURE LOG REDACTION: VERIFIED.**
**LOCAL VS CONFIRMED SIGN-OUT: VERIFIED.**
**PHYSICAL DEVICE, UI, TLS, AND CORRUPT-SIGNATURE E2E: NOT VERIFIED.**
