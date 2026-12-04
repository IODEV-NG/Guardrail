# Guardrail — M2 Test Report

**Status:** AUTOMATED VERIFICATION COMPLETE  
**Date:** 2026-11-16  
**Scope:** M2 Android authentication and session lifecycle  
**Verdict:** PASS WITH BLOCKERS

---

## 1. Summary

| Layer | Result | Status |
|---|---|---|
| Backend auth/security suites | 31 passed | VERIFIED |
| Android JVM unit suite | 50 passed, 3 opt-in skipped | VERIFIED |
| Auth backend integration | 3 passed | VERIFIED |
| Instrumentation API 26 | 14/14 passed | VERIFIED |
| Instrumentation API 35 | 14/14 passed | VERIFIED |
| Lint | 0 errors, 33 warnings | VERIFIED |
| Production debug APK | Built | VERIFIED |
| Source log-leak scan | No logging calls found | VERIFIED |
| Manifest backup/cleartext inspection | Backup disabled; release cleartext denied | VERIFIED |
| Production fixture instrumentation | Passed as part of the 14 | VERIFIED |
| Full production auth E2E | Not run | NOT VERIFIED |
| Physical device/OEM | Not run | NOT VERIFIED |
| Real OS key invalidation | Not run | NOT VERIFIED |

All commands below were executed against the final source state except where explicitly marked otherwise. Instrumentation and lint were re-run after the final test-code edits.

---

## 2. Backend auth and security suites

```bash
cd backend
./.venv/bin/pytest \
  tests/integration/test_auth.py \
  tests/security/test_token_reuse.py \
  tests/security/test_disabled_account_sessions.py \
  tests/integration/test_auth_rate_limit.py -q
```

```text
Result: 31 passed
Exit code: 0
Status: VERIFIED
```

Warnings were deprecation warnings from pytest-asyncio and Starlette/httpx; no test failed.

Coverage from these suites:

- Registration and login contract.
- Refresh rotation.
- Reuse detection and family revocation.
- Disabled-account session invalidation.
- Logout.
- Login rate limiting.

---

## 3. Android JVM unit suite

Command:

```bash
cd android
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew test
```

```text
Result: BUILD SUCCESSFUL
Exit code: 0
Status: VERIFIED
```

Unique result counts from the final test XML:

| Test class | Tests | Failures | Skipped |
|---|---:|---:|---:|
| `AuthSessionRepositoryTest` | 18 | 0 | 0 |
| `HttpAuthApiTest` | 8 | 0 | 0 |
| `AuthViewModelTest` | 7 | 0 | 0 |
| `AuthBackendIntegrationTest` | 3 | 0 | 3 |
| `DemoGuardrailRepositoryTest` | 7 | 0 | 0 |
| `ProtectionSnapshotTest` | 7 | 0 | 0 |
| `RedactedLoggingTest` | 3 | 0 | 0 |
| **Total** | **53** | **0** | **3** |

**50 tests executed and passed; 3 integration tests skipped by default.** The integration tests are opt-in and are reported separately in §4.

### Repository tests (18)

Covered:

1. Login stores only the refresh session and keeps the access token in memory.
2. Invalid login stays signed out and persists nothing.
3. Restore rotates and persists a valid refresh session.
4. Restore keeps credentials on `503` and exposes a retryable state.
5. Restore clears an invalid refresh session.
6. Reuse detection clears the family and explains session end.
7. A failed rotation does not replace the stored refresh token.
8. An expired access token refreshes before the request.
9. Concurrent `401` responses share exactly one refresh and replay once.
10. A stale refresh cannot overwrite a newer login.
11. Disabled account clears local credentials and blocks retry.
12. Key invalidation is not treated as a new session.
13. A persistence failure after login never reports `SignedIn`.
14. Process death before refresh persistence fails closed on the old token.
15. Process death after persistence restores the rotated token.
16. Logout with `204` clears local state and confirms server revocation.
17. Offline logout still clears locally and does not claim server revocation.
18. Registration does not create a session.

### HTTP transport tests (8)

Covered:

1. Login sends the exact contract body and parses the token pair.
2. Registration accepts only the `202 accepted` body and never creates tokens.
3. Refresh failure retains the stable code and retry metadata.
4. Login `401` keeps the backend error code without exposing its message.
5. Logout succeeds only for `204` and does not expose the token.
6. Malformed success body is rejected without using partial fields.
7. Redirects are not followed.
8. Cleartext is refused unless explicitly allowed for a local backend.

Test 4 is the regression test for the `setFixedLengthStreamingMode` defect that previously hid `token_reuse_detected`.

### ViewModel tests (7)

Covered:

1. Restore runs on creation.
2. Invalid credentials use the approved generic message.
3. Rate-limit copy uses the server `Retry-After` value.
4. Registration success is neutral and carries the email.
5. Offline logout says the server session may remain valid.
6. Confirmed logout says the server session was revoked.
7. Reuse interruption moves to sign-in without creating new credentials.

These tests assert approved local copy and verify that raw backend messages are not rendered.

### Existing M1 tests

`DemoGuardrailRepositoryTest` (7), `ProtectionSnapshotTest` (7), and `RedactedLoggingTest` (3) remain green. The fail-closed protection resolver and log allowlist were not weakened.

---

## 4. Auth backend integration

Command:

```bash
cd android
GUARDRAIL_TEST_API_URL='http://127.0.0.1:8000' \
  ./gradlew :core:data:test --tests 'com.guardrail.core.data.AuthBackendIntegrationTest'
```

```text
Result: 3 passed
Exit code: 0
Status: VERIFIED
```

Environment: local backend on `127.0.0.1:8000`, `guardrail_test` database, Redis database 15, rate limiting disabled. Tests are skipped unless `GUARDRAIL_TEST_API_URL` is set, so normal runs do not contact a live server.

Detailed contract evidence is in [`M2-backend-integration-results.md`](M2-backend-integration-results.md).

---

## 5. Instrumentation

### API 26

```bash
cd android
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' \
ANDROID_SERIAL=emulator-5556 \
  ./gradlew :app:connectedDevelopmentDebugAndroidTest
```

```text
Device: m03-api26 (Android 8.0.0, API 26)
Result: Finished 14 tests, 0 failed, 0 skipped
Exit code: 0
Status: VERIFIED
```

### API 35

```bash
cd android
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' \
ANDROID_SERIAL=emulator-5554 \
  ./gradlew :app:connectedDevelopmentDebugAndroidTest
```

```text
Device: m01-api35 (API 35)
Result: Finished 14 tests, 0 failed, 0 skipped
Exit code: 0
Status: VERIFIED
```

Both suites ran after the final test-code edits.

### Test inventory (14 per device)

`AndroidKeystoreSessionStoreTest` (5):

1. Round-trips both fields through encrypted storage.
2. Plaintext fields never appear in SharedPreferences.
3. Clear removes ciphertext and wrapping key.
4. Missing key invalidates the saved session without returning empty.
5. Application does not allow backup.

`GuardrailAppTest` (9):

1. Welcome sign-in navigates to the sign-in form.
2. Main tabs navigate between root screens.
3. All five states render with approved vocabulary.
4. Onboarding "Not now" shows Protection off without demo Protected.
5. Disabled Home action opens the protection-enable flow.
6. Demo fixtures are labelled as sample data.
7. Detail screen moves keyboard focus to its heading.
8. Production flavor does not render development fixtures.
9. Home remains usable at 320 dp and 200% text.

The production-fixture check is test 8: it asserts the production flavor does not expose development data.

---

## 6. Lint and build

Command (re-run on final state):

```bash
cd android
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' \
  ./gradlew :app:lintDevelopmentDebug :app:assembleProductionDebug
```

```text
Result: BUILD SUCCESSFUL
Exit code: 0
Status: VERIFIED
Lint: 0 errors, 33 warnings
Production debug APK: assembled
```

The 33 warnings are the same pinned-dependency/version warnings recorded in M1.1. No new error or suppression was introduced.

### Lint issue encountered and resolved

Lint crashed on `assertThrows` in `AndroidKeystoreSessionStoreTest`. The test was rewritten with explicit `try`/`catch` handling to assert the exception type and message. Lint then completed successfully. No lint suppression, rule disable, or weakened assertion was added.

---

## 7. Log-leak audit

Command:

```bash
grep -R -n -E 'Log\.|println\(|printStackTrace|access_token|refresh_token' \
  android/app/src/main android/core/data/src/main/java
```

Result:

- No `Log.`, `println`, or `printStackTrace` call in the changed main sources.
- `access_token` and `refresh_token` appear only in the HTTP request/response contract in `HttpAuthApi.kt`.
- No authorization header, credential body, or token value is logged.

`RedactedLoggingTest` (3 tests) remains green.

Status: **VERIFIED for source-level logging.** Crash-reporter configuration was not tested.

---

## 8. Backup and cleartext inspection

Merged manifests:

```text
productionDebug:
  android:allowBackup="false"
  android:dataExtractionRules="@xml/data_extraction_rules"
  android:fullBackupContent="false"

developmentDebug:
  android:allowBackup="false"
  android:dataExtractionRules="@xml/data_extraction_rules"
  android:fullBackupContent="false"
```

`data_extraction_rules.xml` excludes `root`, `file`, `database`, `sharedpref`, and `external` from both cloud backup and device transfer.

`main/res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="false"`. The debug override permits cleartext only for `10.0.2.2` and `localhost`.

Status: **VERIFIED by manifest/resource inspection.** No backup or device-transfer operation was executed on a real device.

---

## 9. Requirements traceability

| Requirement | Evidence | Status |
|---|---|---|
| Restart/session restore | Repository tests 3, 4, 5; process-death tests 14–15 | VERIFIED |
| Access-token expiry | Repository test 8 | VERIFIED |
| Refresh and rotation | Tests 3, 7, 8, 9; integration test 1 | VERIFIED |
| Concurrent `401`s | Test 9 | VERIFIED |
| Reuse and revoked family | Tests 6; integration tests 1, 3 | VERIFIED |
| Disabled account | Test 11; backend disabled-session suite | VERIFIED |
| Server unavailable | Test 4 (`503`) | VERIFIED |
| Offline logout | Test 17; ViewModel test 5 | VERIFIED |
| Logout success | Test 16; integration test 2 | VERIFIED |
| Logout failure | Test 17; ViewModel test 5 | VERIFIED |
| Key invalidation fail-closed | Store test 4; repository test 12 | VERIFIED (simulated) |
| No silent replacement session | Tests 12, 13 | VERIFIED |
| Serialized refresh / no stale overwrite | Tests 7, 9, 10, 14, 15 | VERIFIED |
| Error-message mapping | ViewModel tests 2, 3, 5, 6, 7 | VERIFIED |
| Log-leak audit | Source scan; `RedactedLoggingTest` | VERIFIED |
| Production fixture check | `GuardrailAppTest` test 8 | VERIFIED |
| API 26 and API 35 UI/build | 14/14 each; lint/build | VERIFIED |
| Physical-device/OEM | Not run | NOT VERIFIED |
| Real OS key invalidation | Not run | NOT VERIFIED |
| Production backend E2E | Not run | NOT VERIFIED |

---

## 10. Failures and limitations

No test failed in the final runs.

Limitations that must not be hidden:

1. Emulator Keystore behavior is not a physical-device guarantee.
2. Key invalidation is simulated by deleting the key, not by an OS invalidation event.
3. The 3 backend integration tests are opt-in and were not part of the default `./gradlew test` pass.
4. The UI tests use development/demo state and fakes; they do not perform a live sign-in through Compose against a backend.
5. No manual TalkBack, Switch Access, physical-device, OEM, battery, or network-condition testing was performed.
6. Production auth is gated and not configured.
7. No release signing, distribution, deployment, or production monitoring was exercised.

---

## 11. Conclusion

All required automated layers pass on the final source state. The implementation is **PASS WITH BLOCKERS**: automated verification is complete, while physical-device/OEM behavior, real OS key invalidation, production configuration, and full live E2E remain unverified.
