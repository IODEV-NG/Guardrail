# Guardrail — M2 Backend Integration Results

**Status:** LOCAL TEST-BACKEND INTEGRATION VERIFIED  
**Date:** 2026-11-16  
**Scope:** Android auth client against the implemented backend auth routes  
**Verdict:** PASS for the tested local contract; production configuration NOT VERIFIED

---

## 1. Purpose

This report records the backend contract reconciliation and the executed Android-to-backend integration tests. The backend implementation and its tests remain authoritative; no backend file was modified.

---

## 2. Source-of-truth review

The following backend behavior was verified from implementation and tests before writing the Android client:

| Behavior | Contract |
|---|---|
| Registration | `POST /api/v1/auth/register` → `202 {"status":"accepted"}`. No tokens. |
| Login | `POST /api/v1/auth/login` → `200` with `access_token`, `token_type: bearer`, `expires_in: 900`, `refresh_token`. |
| Login failure | `401` with code `authentication_failed` (not `invalid_credentials`). |
| Refresh | `POST /api/v1/auth/refresh` → `200` with a **rotated** refresh token and a new access token. |
| Reuse | Refreshing a consumed token → `401 token_reuse_detected`, and the token family is revoked. |
| Family revocation | A second refresh token from a reused family also returns `401`. |
| Logout | `POST /api/v1/auth/logout` → `204`. |
| Disabled account | Authorized requests return `403 account_disabled`; the client clears local credentials. |
| Rate limiting | Login can return `429` with `Retry-After`; the client maps it to bounded local copy. |

### Discrepancy found and corrected on the client

The initial Android integration expectation used `invalid_credentials` for a failed login. The backend returns `authentication_failed`. The test and client mapping were corrected to the backend. No backend change was proposed or made.

---

## 3. Local environment

| Item | Value |
|---|---|
| Backend host | `127.0.0.1:8000` |
| Database | `guardrail_test` |
| Redis | database 15 |
| Rate limiting | disabled for the integration run |
| Android transport | `HttpAuthApi` with `allowCleartext=true` for the local URL only |
| Integration switch | `GUARDRAIL_TEST_API_URL=http://127.0.0.1:8000` |
| Test type | JVM `core:data` tests; no emulator or production endpoint |

The integration tests are skipped by default when `GUARDRAIL_TEST_API_URL` is unset. Normal unit runs never contact a live server.

---

## 4. Executed Android integration tests

Command:

```bash
GUARDRAIL_TEST_API_URL='http://127.0.0.1:8000' \
  ./gradlew :core:data:test --tests 'com.guardrail.core.data.AuthBackendIntegrationTest'
```

Result: **3/3 passed, exit 0 — VERIFIED.**

### Test 1 — register, login, rotate, reuse, logout contract

Verifies:

- Registration returns `accepted`.
- Wrong password returns `401 authentication_failed`.
- Login accepts an uppercase email and returns `bearer` with `expires_in=900`.
- Refresh rotates both tokens.
- Reusing the first refresh token returns `401 token_reuse_detected`.
- The second token is also rejected after family revocation.

### Test 2 — repository restore and confirmed logout

Verifies:

- Registration creates no stored session.
- Login stores only the refresh session.
- A new repository instance restores from the stored token and rotates it.
- The rotated token differs from the original.
- Logout returns `localCleared=true`, `serverRevoked=true`, and `hadSession=true` on `204`.
- Stored session is removed and state becomes `SignedOut`.

### Test 3 — reuse fails closed end to end

Verifies:

- A real login and rotation produce old and new refresh tokens.
- A second process restored with the old token enters `Interrupted(REUSE_DETECTED)`.
- The client does not create a new session after reuse.

---

## 5. Backend auth and security suites

Command (from `backend/`):

```bash
./.venv/bin/pytest \
  tests/integration/test_auth.py \
  tests/security/test_token_reuse.py \
  tests/security/test_disabled_account_sessions.py \
  tests/integration/test_auth_rate_limit.py -q
```

Result: **31 passed, exit 0 — VERIFIED.**  
Warnings: pytest-asyncio default-loop-scope deprecation and a Starlette `httpx` deprecation. Neither failed a test.

These suites independently confirm registration, login, refresh rotation, reuse/family revocation, disabled-account session invalidation, logout, and rate limiting on the backend.

---

## 6. Transport regression found during integration

**Defect:** the first transport implementation used `HttpURLConnection.setFixedLengthStreamingMode`. In that mode the JDK discarded error response bodies, so a `401 token_reuse_detected` body was unavailable and reuse was misclassified.

**Fix:** removed fixed-length streaming mode and write the body through `outputStream` without it. The client now reads the bounded error body and retains only the stable code.

**Regression coverage:** `HttpAuthApiTest` includes a `401` case that asserts the stable error code is preserved while the server message is not exposed. The backend integration test also asserts `token_reuse_detected` against the live local server.

---

## 7. What is verified and what is not

### Verified

- The four auth routes match the Android DTOs.
- Register is `202` and creates no client session.
- Login is `200` with a 900-second access lifetime.
- Refresh rotates tokens.
- Reuse returns `token_reuse_detected` and revokes the family.
- Logout is `204` and is the only confirmed revocation.
- A real repository restore rotates and persists the new refresh token.
- The local test backend and the Android client agree on failure codes used for UI mapping.

### Not verified

- Production backend URL, TLS certificate chain, proxy behavior, WAF, or rate-limit configuration.
- Production database/Redis state, migrations, or operational monitoring.
- Real email delivery or registration verification.
- Disabled-account behavior through the Android UI against a live backend (the repository path is unit-tested; the backend path is tested separately).
- Network partitions, captive portals, high latency, or retry behavior under real mobile networks.
- Backend deployments or changes of any kind.

---

## 8. Conclusion

The Android auth client is integrated with the backend's implemented contract at the repository and HTTP layers, and the tested local flows pass. **Backend integration verdict: PASS for the local test contract.** Production integration, operational behavior, and full-app E2E remain **NOT VERIFIED**.
