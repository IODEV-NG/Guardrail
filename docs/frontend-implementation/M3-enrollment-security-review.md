# M3 — Enrollment and Device Identity Security Review

**Status:** REVIEWED — no critical or high-severity defect found in the implemented scope  
**Date:** 2026-11-17  
**Scope:** Android device key, enrollment transport, local metadata, revocation, and logging boundaries.

---

## 1. Security properties claimed

| Property | Implementation | Evidence |
|---|---|---|
| Private key is non-exportable | Android Keystore EC P-256 key; no `getEncoded()` path; only public SPKI and signatures leave the store | Instrumentation asserts `PrivateKey.encoded == null` on API 26 and API 35 |
| Correct curve and encoding | P-256 `secp256r1`; 91-byte SPKI DER; standard base64 for transport | Instrumentation and JVM tests parse the key and check field/order size |
| Backend-compatible signatures | `SHA256withECDSA`, DER sequence, 70–72 bytes; no JOSE `r \|\| s` | JVM golden vector plus JVM/instrumentation verification; backend vector test passes |
| No silent key replacement | Missing/invalidated key becomes `KeyInvalidated`; only explicit setup-again deletes it | JVM missing/invalidated tests; real Keystore wrong-curve test proves no replacement |
| No duplicate enrollment on ambiguity | `pending` written before request; timeout/5xx becomes `Uncertain`; retry reuses same public key | JVM timeout/reconciliation test; concurrent test asserts one key and one registration |
| Duplicate key is terminal | `409 key_already_registered` maps to `KEY_CONFLICT`; no loop or second key | JVM test and real-backend second-account test |
| Foreign/unknown device is not manageable | All management uses the authenticated account routes; unknown ID surfaces 404 | JVM 404 mapping; backend ownership/security suite 46/46 |
| No key material at rest | Metadata store contains no public/private key and no account address | Instrumentation reads the preferences XML and asserts absence |
| No key/token logging | Transport has no logging; ViewModel maps only stable failure kinds; no signature/token in UI copy | Code inspection; existing `RedactedLoggingTest` still passes |
| No backup of app data | Existing manifest keeps `allowBackup=false` and excludes all app data | Instrumentation checks `FLAG_ALLOW_BACKUP == 0` |
| Fail-closed transport | HTTPS required unless the explicit debug local-cleartext flag is set; redirects disabled; bodies bounded | Existing M2 transport tests plus shared transport code |
| Revocation does not overclaim | UI says reports/policy stop; no remote-wipe claim; protection state unchanged | Settings copy and route behavior |

---

## 2. Threat review

### 2.1 Private-key extraction

The key is generated in `AndroidKeyStore` with sign/verify purposes. The app never calls an export API; `AndroidKeystoreDeviceKeyStore` returns only `DevicePublicKey` and `ByteArray` signatures. The instrumentation test asserts the platform reports no encoded private key.

Residual risk: a rooted or compromised OS, a malicious system component, or an OEM Keystore implementation could bypass normal guarantees. M3 does not claim hardware-backed storage, StrongBox, or attestation; those were not tested.

### 2.2 Silent re-enrollment after key loss

`restore()` checks the alias **and probes the public key**, so a surviving alias with an invalidated key is classified as unusable rather than enrolled. `enroll()` tests the existing key with a real sign/verify self-test before reusing it. A missing or invalid key never produces a new key inside `restore()` or `getPublicKey()`.

Re-enrollment is a separate explicit action. It revokes the known server device first, and only then deletes the key and metadata.

### 2.3 Ambiguous registration

The app writes `pending=true` before calling the backend. A network timeout, connection loss, or `5xx` result becomes `Uncertain`. Retry uses the persisted name and the same Keystore key. The registration request is idempotent at the backend for the same public key, so this reconciles rather than duplicates.

Residual risk: if the backend accepted the registration but this process died before persisting the response, the user sees `Uncertain` after restart. Retry returns the same device (backend idempotency). This is the intended reconciliation path and does not create a second identity.

### 2.4 Account separation

Device identity is local to the phone, not to the account session. A one-way SHA-256 owner hash of the normalized email prevents a different signed-in account from reusing the key silently. Mismatch produces a blocking error and no API call.

Limitations:

- The hash is unsalted. It is not a secret and is only a local binding check; an attacker with the device’s app data can compute candidate hashes. It is not used as an authentication factor.
- The backend itself prevents a public key from being registered to a second account. The real-backend test confirms `key_already_registered`.
- The app does not store the account email with the device record.

### 2.5 Device cap and authorization

M3 relies on the backend’s account authorization and configured device cap. It does not invent a cap endpoint, bypass the cap, or create a second key to work around `device_limit_reached`. All list/detail/revoke calls use the shared authenticated session.

### 2.6 Logging and observability

The shared transport does not log URLs, headers, bodies, tokens, public keys, or signatures. User-facing text is derived from `DeviceFailureKind`, not from server messages. No analytics or crash SDK was added.

Residual risk: platform/vendor logs, debugger memory, or a compromised process remain outside app control. M3 makes no “no logging anywhere” claim.

### 2.7 Local metadata tampering

The app validates record completeness and refuses to interpret a malformed record as “not enrolled.” A tampered `device_id` would cause management calls to 404 or fail; it would not grant access to another account’s device because the backend authorizes by bearer session.

Residual risk: a local attacker who can modify app data can cause denial of service or force the explicit recovery path. They cannot extract the Keystore private key through this code.

---

## 3. Important backend limitation

The backend does **not** verify a device signature on registration, list, detail, or revoke. Those routes are bearer-authenticated account operations. Consequently:

- M3 can prove the app generated a valid key and signed the canonical bytes locally.
- M3 cannot prove to the server, at registration time, that the caller possesses the private key.
- Possession proof is deferred to signed heartbeat/event routes in M6.

This is a contract limitation, not a client defect. The app must not display “verified device” or “hardware-backed” language.

---

## 4. Data handling

| Data | Location | Persistence |
|---|---|---|
| Private key | Android Keystore | Non-exportable, no backup path |
| Public key | Request body only | Not persisted locally |
| Device ID | SharedPreferences metadata | Persisted; not secret |
| Key ID | SharedPreferences metadata | Persisted; not secret, never shown in UI |
| Enrolled-at | SharedPreferences metadata | Persisted |
| Pending name | SharedPreferences metadata | Persisted until enrollment completes/clears |
| Owner hash | SharedPreferences metadata | Persisted; one-way, unsalted |
| Access token | Existing M2 session manager | Memory only |
| Refresh token | Existing M2 encrypted store | Keystore AES-GCM, unchanged |

No device secret is placed in an analytics event, crash report, exception message, or Snackbar.

---

## 5. Verification relevant to security

```text
Backend device ownership/key/signature suites
46 passed — VERIFIED (exit 0)

Android JVM tests with local backend
72 passed, 0 failed, 0 skipped — VERIFIED (exit 0)

Android instrumentation
23/23 on API 26 — VERIFIED (exit 0)
23/23 on API 35 — VERIFIED (exit 0)

Lint
0 errors, 33 pre-existing version warnings — VERIFIED (exit 0)
```

Specific tests:

- real Keystore private key has no encoding;
- 91-byte SPKI and P-256 parameters;
- DER signature verifies against the canonical vector;
- missing key and wrong-curve alias fail closed without replacement;
- metadata XML contains no account address or key text;
- app backup flag is disabled;
- timeout reconciliation uses an identical public key;
- duplicate key maps to a terminal conflict and generates no second key.

---

## 6. Residual risks and blockers

| Risk / gap | Status |
|---|---|
| Physical-device/OEM Keystore behavior | NOT VERIFIED — emulators only |
| Real OS-triggered key invalidation | NOT VERIFIED — wrong-curve/missing-key simulations only |
| StrongBox/hardware-backed claim | NOT IMPLEMENTED / NOT CLAIMED |
| Attestation / Play Integrity | NOT IMPLEMENTED |
| Server-side possession proof at registration | NOT AVAILABLE in backend; M6 scope |
| Rooted/compromised OS | Out of scope; no claim |
| Production backend/TLS configuration | NOT CONFIGURED |
| Full live UI E2E | NOT VERIFIED — repository/HTTP integration plus Compose fixtures |
| Max-device manual test with 10 real devices | NOT VERIFIED |
| Foreign-device 404 through live UI | Backend security suite covers ownership; UI path covered by repository test |
| Certificate pinning / screenshot protection | NOT IMPLEMENTED (PLAN-12) |

No critical or high-severity defect was found in the implemented M3 scope. The unresolved items are environmental, contract-level, or explicitly out of scope, and they prevent a clean PASS.

**Security conclusion: PASS WITH BLOCKERS.**
