# Guardrail — M2 Authentication Implementation Report

**Status:** IMPLEMENTED AND AUTOMATED-VERIFIED WITH BLOCKERS  
**Date:** 2026-11-16  
**Scope:** Android authentication and session lifecycle only  
**Verdict:** PASS WITH BLOCKERS  
**Related reports:** [`M2-session-security-review.md`](M2-session-security-review.md), [`M2-backend-integration-results.md`](M2-backend-integration-results.md), [`M2-test-report.md`](M2-test-report.md)

---

## 1. What M2 delivers

M2 replaces the M1 auth placeholders with a working client-side authentication state machine against the backend's implemented auth contract.

Implemented:

- Registration against `POST /api/v1/auth/register` with the backend's `202 {"status":"accepted"}` response and no token creation.
- Login against `POST /api/v1/auth/login`, accepting the access/refresh token pair.
- Refresh against `POST /api/v1/auth/refresh`, including rotation, reuse detection, and family revocation handling.
- Logout against `POST /api/v1/auth/logout`, where only `204` confirms server-side revocation.
- Restore-on-start from an encrypted refresh session.
- Access tokens held in memory only.
- Refresh tokens encrypted at rest with Android Keystore AES-256-GCM.
- A serialized refresh path with credential epochs and single-flight replay.
- A fail-closed interruption path for expiry, revocation, reuse, disabled accounts, and unusable local storage.
- Auth UI for loading, sign-in, registration, session interruption, restore-unavailable, and blocked states.
- Offline-aware logout wording that never claims server revocation without a `204`.
- Unit, HTTP transport, backend-integration, ViewModel, and instrumentation tests.

Not implemented, by scope:

- Password recovery, password reset, account deletion, profile editing, and session listing.
- Android enrollment, device signing, VPN/filtering, policy, contacts, push, web token pages, iOS, and release actions.
- Any backend, schema, migration, brand, design, or specification change.

---

## 2. Backend contract used

The backend implementation and its tests are authoritative. The Android client was reconciled to these exact behaviors:

| Operation | Method and path | Accepted response | Client behavior |
|---|---|---|---|
| Register | `POST /api/v1/auth/register` | `202 {"status":"accepted"}` | Shows a neutral "check your email" result. Creates no session and stores no token. |
| Login | `POST /api/v1/auth/login` | `200` token pair with `expires_in = 900` | Stores only email + refresh token; keeps the access token in memory. |
| Refresh | `POST /api/v1/auth/refresh` | `200` rotated token pair | Persists the rotated refresh token before making the new access token current. |
| Refresh reuse | `POST /api/v1/auth/refresh` | `401 token_reuse_detected` | Clears local credentials and reports a session-ending reuse event. |
| Logout | `POST /api/v1/auth/logout` | `204` | Local credentials are cleared first; `204` is the only server-revocation confirmation. |
| Login failure | `POST /api/v1/auth/login` | `401 authentication_failed` | Displays the approved generic "Invalid email or password." message. |
| Disabled account | Authorized request | `403 account_disabled` | Clears local credentials and stops retrying. |

Raw backend messages and response bodies are never displayed. Only stable error codes are retained to select approved local copy.

**Contract correction found during M2:** the integration test initially expected `invalid_credentials`; the implemented backend returns `authentication_failed`. The test was corrected to the backend, not the reverse.

---

## 3. Architecture

### Boundary

`core:data` remains a pure-JVM module with no new dependencies. HTTP and JSON are implemented with bounded, handwritten `HttpURLConnection` and a strict local parser. Auth state is exposed through `AuthSessionManager`; UI code does not receive tokens.

### Session store

`SessionStore` persists one `StoredSession(email, refreshToken)`.

- `AndroidKeystoreSessionStore` creates a non-exportable AES-256 key in Android Keystore.
- The email and refresh token are serialized into one payload and encrypted with AES-256-GCM, a 128-bit tag, and a fixed session-schema AAD.
- The ciphertext and IV are stored as one Base64 value in one atomic SharedPreferences `commit()`.
- No access token is written to disk.
- A missing, invalidated, or corrupt key/ciphertext throws `SessionStorageException`; it is never converted into "no session."
- Logout removes the ciphertext and deletes the wrapping key.
- Backup and device transfer are disabled application-wide, and the extraction rules exclude all domains.

### State machine

`AuthSessionRepository` owns the only access token in the process and exposes:

- `Restoring`
- `SignedOut`
- `SignedIn(email)`
- `Interrupted(reason)` for terminal session endings
- `RestoreUnavailable(email, failure)` for transient refresh failure where credentials are retained
- `Blocked` when local credentials cannot be cleared

### Refresh serialization

Refresh is not idempotent. The implementation therefore:

1. Serializes refresh through a `Mutex`.
2. Coalesces concurrent callers onto one refresh result.
3. Uses a `credentialEpoch` to prevent a slow refresh from overwriting a newer login or resurrecting credentials after logout.
4. Re-reads persisted state before saving and refuses to write if the stored refresh token no longer matches the token that was refreshed.
5. Persists the rotated refresh token before making the new access token current.
6. Forces a refresh on an authorized `401` even when the in-memory access token still looks fresh.
7. Replays the original request exactly once with the new access token.
8. Treats reuse detection as a terminal session end and clears local credentials.

A failed rotation does not replace the stored refresh token. The next restore fails closed rather than inventing a session.

### Logout

Logout clears memory and local credentials first, then calls `/auth/logout` with the refresh token read before clearing. `serverRevoked` is true only for `204`.

User-visible outcomes:

- Local clear failed: "Guardrail couldn't clear this session. Restart Guardrail to continue." and the blocked screen.
- `204`: "Signed out on this device. The server session was revoked."
- Offline/failure with a prior session: "Signed out on this device. The server could not be contacted, so the server session may remain valid until it expires or is revoked."
- No prior session: "Signed out on this device."

### Transport

`HttpAuthApi`:

- Requires HTTPS unless cleartext is explicitly enabled for a local debug backend.
- Never follows redirects.
- Uses finite connect/read timeouts.
- Bounds response bodies.
- Sends only the exact JSON fields for each route.
- Discards server messages and retains only error codes.
- Logs no URL, header, request body, response body, or token.

A critical transport bug was found and fixed: `setFixedLengthStreamingMode` caused the JDK to discard `401` response bodies, hiding `token_reuse_detected`. Removing streaming mode restored reuse handling and is covered by a transport regression test.

### UI and navigation

`AuthViewModel` maps stable failure kinds to approved local messages, tracks form loading/error state, and coordinates restore, registration, login, logout, and interruption acknowledgement. `MainActivity`/`GuardrailApp` route by auth state:

- `Restoring` → session-check screen
- `SignedIn` → signed-in app
- `SignedOut` → welcome/sign-in
- `Interrupted` → reason-specific sign-in-again screen
- `RestoreUnavailable` → retry or local sign-out
- `Blocked` → restart-required screen

Registration success is neutral: it tells the user to check email and does not claim that an account is active, signed in, or verified.

Session interruption copy is reason-specific:

- Reuse: "This session ended because its credentials were used somewhere else. Sign in again to continue."
- Expiry/revocation: "Your session expired or was revoked. Sign in again to continue."
- Storage invalidation: "Guardrail can't read the saved session securely on this phone. Sign in again to create a new session."
- Disabled: "This account can't be used right now. For your privacy, Guardrail can't share more detail here."

No password-recovery path is offered.

---

## 4. Files changed or added

### Production source

```text
android/core/data/src/main/java/com/guardrail/core/data/Json.kt
android/core/data/src/main/java/com/guardrail/core/data/ApiContracts.kt
android/core/data/src/main/java/com/guardrail/core/data/SessionStore.kt
android/core/data/src/main/java/com/guardrail/core/data/HttpAuthApi.kt
android/core/data/src/main/java/com/guardrail/core/data/AuthSessionRepository.kt
android/core/data/src/main/java/com/guardrail/core/data/DemoGuardrailRepository.kt
android/app/src/main/java/com/guardrail/android/AndroidKeystoreSessionStore.kt
android/app/src/main/java/com/guardrail/android/AuthViewModel.kt
android/app/src/main/java/com/guardrail/android/AuthActions.kt
android/app/src/main/java/com/guardrail/android/AppModule.kt
android/app/src/main/java/com/guardrail/android/GuardrailApp.kt
android/app/src/main/java/com/guardrail/android/GuardrailViewModel.kt
android/app/src/main/java/com/guardrail/android/MainActivity.kt
android/feature/auth/src/main/java/com/guardrail/feature/auth/AuthScreens.kt
```

### Tests

```text
android/core/data/src/test/java/com/guardrail/core/data/AuthSessionRepositoryTest.kt
android/core/data/src/test/java/com/guardrail/core/data/HttpAuthApiTest.kt
android/core/data/src/test/java/com/guardrail/core/data/AuthBackendIntegrationTest.kt
android/app/src/test/java/com/guardrail/android/AuthViewModelTest.kt
android/app/src/androidTest/java/com/guardrail/android/AndroidKeystoreSessionStoreTest.kt
android/app/src/androidTest/java/com/guardrail/android/GuardrailAppTest.kt
```

No backend, schema, migration, brand-kit, design-package, or specification file was modified.

---

## 5. Verification summary

| Check | Result | Status |
|---|---|---|
| Backend auth/security suites | 31 passed | VERIFIED |
| Android unit suite | 50 passed, 3 opt-in skipped | VERIFIED |
| Auth backend integration | 3 passed against local test backend | VERIFIED |
| Instrumentation API 26 | 14/14 passed | VERIFIED |
| Instrumentation API 35 | 14/14 passed | VERIFIED |
| Development debug lint | 0 errors, 33 pinned-version warnings | VERIFIED |
| Production debug APK | Build successful | VERIFIED |
| Source log-leak scan | No logging calls in changed main sources | VERIFIED |
| Manifest backup/cleartext inspection | Backup disabled; release cleartext denied | VERIFIED |
| Full production end-to-end auth | Not executed | NOT VERIFIED |

Detailed commands and test inventories are in [`M2-test-report.md`](M2-test-report.md).

---

## 6. Remaining limitations and blockers

1. **No physical-device validation.** API 26 and API 35 emulator results do not cover OEM Keystore behavior, backup tooling, or device-transfer implementations.
2. **OS-level key invalidation is simulated.** The store test deletes the wrapping key and verifies fail-closed behavior; it does not force a real OS invalidation event.
3. **No production backend configuration or live production auth.** The production flavor remains gated by `DEMO_MODE=false` and "backend not configured." The integration test used a local test backend.
4. **No full-app E2E test with a live backend.** Backend integration is exercised at the repository/HTTP layer; the ViewModel and UI are tested with fakes and instrumentation fixtures.
5. **No release approval.** Signing, distribution, staged rollout, and production monitoring remain out of scope.
6. **No password recovery.** This is deliberate and must remain explicit in support material.
7. **No Android enrollment or authorized-request feature UI yet.** `authorized()` exists and is tested as the session path for future authenticated calls; M2 does not add a production API feature that uses it.
8. **Access tokens cannot be revoked before expiry.** Logout revokes the refresh family; an already-issued access token remains valid until its short lifetime ends.

---

## 7. Exit statement

**M2 authentication is implemented and automated-verified with blockers.** The session lifecycle, encrypted storage, serialized rotation, reuse handling, offline-aware logout, UI wiring, and required test layers are present and pass. Physical-device/OEM behavior, real OS key invalidation, production backend configuration, and release readiness are not verified and are not claimed.
