# Guardrail — Security Baseline

**Status:** Phase 0 design baseline. No control below is implemented or verified.
Controls marked **REQUIRES VALIDATION** depend on platform behaviour that has not been
tested on a device.

This document states what must be true. Threats, adversaries, and residual risk live in
[`threat-model.md`](threat-model.md).

## 1. Non-negotiables

These are inherited from `AGENTS.md` §10 and the specification §12, and no feature may
relax them:

1. **No TLS interception, no certificate installation, no traffic decryption.**
2. **No browsing-history collection, content inspection, screenshot capture, keystroke
   logging, or conversation monitoring** — including in logs, crash reports, or metrics.
3. **No Accessibility-service based surveillance.**
4. **No covert installation.** The device holder is informed and consents.
5. **No secrets in the repository, logs, audit records, error responses, or AI context.**
6. **Device identity alone never authorizes a request.**
7. **Never present an unverified state as protected.**

## 2. Identity and credentials

| Area | Requirement |
|---|---|
| Password storage | Argon2id with per-hash salt and tuned cost; parameters recorded in configuration, not code |
| Access tokens | Short-lived JWT; no sensitive data in claims; signature verified with a server-held key |
| Refresh tokens | Opaque, random, stored **hashed**, rotated on every use; reuse of a consumed token revokes the entire family and is audited |
| Password reset | Single-use, expiring, hashed token; response identical whether or not the email is registered (no account enumeration) |
| Login abuse | Rate limiting per IP and per account; generic failure messages |
| Session revocation | Logout, password change, and device removal invalidate the relevant tokens |

### 2.1 Implemented in M3

| Area | Implementation | Residual risk |
|---|---|---|
| Password storage | Argon2id, t=3, m=64 MiB, p=4, per-hash salt, parameters from configuration; transparent rehash on login when parameters change | Chosen parameters are not yet benchmarked on production hardware |
| Access tokens | HS256, 900 s; `sub`/`jti`/`iat`/`exp`/`typ`/`iss`/`aud` required; algorithm pinned; issuer and audience verified | A stolen token is valid for up to 15 minutes; there is no revocation list for access tokens |
| Refresh tokens | Opaque 32 bytes, SHA-256 at rest, rotated per use, family revocation on reuse, `reuse_detected_at` recorded | A stolen refresh token that is never replayed stays usable until it expires (30 days) |
| Login abuse | Per-IP and per-account (hashed address) sliding windows; one generic failure message; dummy Argon2 work for unknown accounts | **Fails open when Redis is unreachable** (ADR-0012): throttling is absent during an outage |
| Session revocation | Logout revokes the entire refresh family, idempotently | Access tokens already issued remain valid until expiry; see the gap list |
| Account enumeration | Registration is uniform 202; login is uniform 401; validation errors never echo input | Duplicate registration is silent (no email yet; ADR-0011) |

## 3. Device trust

- Each enrolled device generates a keypair in the platform keystore; the private key is
  **non-exportable** and never leaves the device.
- The backend stores the public key and binds it to one device record.
- Security-sensitive device reports (heartbeat, events) are signed.
- Replay resistance: strictly increasing per-device sequence plus bounded clock skew;
  rejected requests are counted and audited.
- **Algorithm:** ECDSA P-256 is the working candidate. Ed25519 must not be assumed available
  across Android Keystore and Apple Keychain/Secure Enclave. Final choice and the exact
  signature encoding are **REQUIRES VALIDATION** (ADR-0004). The cross-platform contract is
  frozen only after both platforms are exercised on real hardware.
- Device removal revokes the device key server side and stops all policy and notification
  delivery to it.

### 3.1 Implemented in M4

| Area | Implementation | Residual risk |
|---|---|---|
| Key registration | `ES256-DER` only: base64(SPKI DER), ECDSA P-256; size-bounded before parsing; private material refused without echo; canonicalised before storage | No proof of possession is proven at enrollment; that requires the M6 verifier |
| Key uniqueness | The canonical key is globally unique (`uq_device_keys_public_key`), so one key cannot be bound to two accounts or devices | An attacker can still enrol their *own* device on their *own* account |
| Ownership | Every device query filters by `user_id` from the token; foreign devices return 404 | — |
| Enrollment cap | Configurable (default 10 active), enforced under a `FOR UPDATE` lock on the owner row; revoked devices excluded | The cap is an abuse control, not a product rule — **the specification defines none** |
| Revocation | Soft: `devices.revoked_at`, active keys revoked, device-bound refresh tokens revoked, rows kept, no protection-state rewrite, no notification | **Account sessions are not device-bound** (M3), so revoking a device does not end the session that enrolled it |
| Enrollment rate limiting | Per **account** (`SHA-256(user_id)` key, default 10 per 5 minutes), applied before key parsing; fails open on Redis failure with `rate_limit_unavailable` logged (ADR-0012) | **No per-IP enrollment limit in M4.** Per-IP limits exist on `register`/`login`/`refresh` only — deliberate, not an assumed protection |
| Device id handling | Malformed UUID → **422** `validation_error`; unknown or foreign id → **404** `device_not_found`, identical for both | The 422/404 split follows from framework path validation, not from an ownership check |
| Key identity and idempotency | A retry returns the **matched** key id and only qualifies while both the device and that key are unrevoked | Key rotation and single-key revocation do not exist yet (M6) |
| Hardware-backed keys | **Not implemented and not claimed.** No attestation is requested or recorded | Whether a platform key is non-exportable or TEE/SEP-backed is unverified |

### 3.2 Implemented in M5

| Area | Implementation | Residual risk |
|---|---|---|
| Policy integrity | Strict schema (`extra="forbid"`), §6.4 field set, 64 KiB defensive bound; validated before storage **and** again before response | §6.4 value types remain REQUIRES VALIDATION (X6) |
| Versioning | Monotonic per device, append-only, unique `(device_id, version)`; identical content is a no-op; rollback is a new version | History is retained indefinitely; retention is Q-6 |
| Ownership | `device_id` must satisfy `user_id = token.sub`; foreign and unknown devices return the identical 404 | — |
| Conditional reads | `If-None-Match` yields 304 only after authentication, account status, ownership, and revocation checks; ETags are device-scoped | — |
| Revoked devices | No policy is served (404 `device_revoked`), and publication refuses a revoked device under a `FOR UPDATE` device-row lock | M4 sessions remain unbound to devices (unchanged) |
| Domain data | `custom_allowlist` / `custom_blocklist` must be empty; no domain is stored (Q-28) | Custom lists are unbuilt; enabling them needs a privacy decision |
| Rate limiting | Per account, 60 per 5 minutes, failing open with a warning | As ADR-0012 |
| Logging | Policy documents are never logged; only ids, version, and a truncated content hash | Redaction is field-name based (the SEC-M4-01 follow-up), so the rule — not the filter — is what protects the document |
| Disabled accounts | 403 `account_disabled` on policy reads | SEC-M4-07's refresh behaviour remains UNVERIFIED |

### 3.3 Implemented in M6

| Area | Implementation | Residual risk |
|---|---|---|
| Signature verification | `ES256-DER` over the versioned canonical byte string (§4.1 of `api-contracts.md`), including `network_state`. Strict base64 (no whitespace/URL-safe alphabet), signature bounded to 128 decoded bytes, P-256 curve asserted, verified before any heartbeat content is trusted | ADR-0004 remains **REQUIRES VALIDATION**: software keys prove the backend contract, not Android Keystore or Apple Keychain byte production |
| Dual authentication | Bearer token **and** a valid signature (Q-44). A stolen token alone cannot report; a stolen token plus key can, which is the point | Device-side key compromise is out of scope (threat model T1) |
| Replay identity | `SHA-256` of the canonical bytes stored per device (`devices.last_heartbeat_digest`), written in the same UPDATE as `last_sequence`. Equal sequence + identical bytes → idempotent 200; equal sequence + different bytes → 409 `sequence_conflict`; lower sequence → 409 `sequence_replayed`; no stored digest → refuse to claim a duplicate | Rejections are logged, not durably counted, until M10 |
| Atomic gate | One conditional `UPDATE ... WHERE last_sequence < :sequence AND revoked_at IS NULL RETURNING …`; the loser of a race re-reads and is classified as duplicate/conflict/replay. Redis is never the source of truth, so a flush cannot reopen a window | Sequence exhaustion (2^63-1) requires re-enrollment (Q-52) |
| Rate limiting | Per device, 20 per 60 s by default, applied **after** auth, account status, ownership, and revocation (Q-42); keyed on `SHA-256(device_id)`. Fail-open with a warning (ADR-0012) | No pre-authentication IP limiter (Q-50): a distributed flood is bounded only by request capacity while Redis is up |
| State vs account | Account status gates access (403) only; it never rewrites `devices.protection_state` and is never rendered as `DISABLED`. `DISABLED` means the user/OS turned protection off and is preserved by the sweep (Q-38) | — |
| Evaluation | One evaluator: stale heartbeat → `OFFLINE_OR_UNREACHABLE`; `PROTECTED` without VPN → `DEGRADED`; unknown acknowledged version → `UNVERIFIED`; drift past 24 h → `DEGRADED`. Nothing promotes a state; an upgrade needs a new signed heartbeat | `network_state` has no state effect in M6 (Q-49); no durable transition history until M9 |
| Status read | Read-only: no lock, no UPDATE, no sequence or acknowledgement write. Effective state computed on read, so silence reads as unreachable between sweeps | — |
| Error honesty | Unknown/foreign devices are indistinguishable 404s; every key failure is one 401 `invalid_signature`; database unavailability returns **503** `service_unavailable` (Q-51) and is never translated into 401/403/404/409 | Only the exception class is logged; no statement or bound value |
| Accounting | A signed heartbeat proves key possession and a declared state, **not** enforcement. No response claims content was filtered | — |

## 4. Authorization

- Every device-scoped route verifies that the authenticated user owns the device
  (server-side lookup, not a client-supplied claim).
- Accountability contacts may see only what the specification permits: protection state and
  protection events. Never browsing data, never content, never account credentials.
- Contact revocation takes effect immediately and is audited.
- Administrative or support access, if ever added, is separate, explicit, and audited.

## 5. Transport and infrastructure

- HTTPS only; HSTS at the reverse proxy; modern TLS configuration.
- No plaintext listener exposed beyond the local development network.
- Strict CORS: no wildcard in any environment beyond local development.
- Security headers at the proxy (content type options, frame denial, referrer policy).
- Secrets supplied by environment or a secret store, never baked into images or committed.
- Container images pinned and rebuilt from recorded dependency versions.

## 6. Input handling and abuse resistance

- Validate every external input at the boundary using strict schemas; reject unknown enum
  values; bound string lengths, list sizes, and payload size.
- Treat all client-reported state as untrusted: a device can lie, and the UI must not
  upgrade a device's claim into a verified fact.
- Rate limit auth, invitation, heartbeat, and event endpoints independently.
- Invitations: single-use, expiring, hashed at rest, rate limited per account, and revocable.
- Custom allowlists are user-scoped data, not code; they are never evaluated as patterns
  supplied by another user.
- No server-side URL fetching driven by user input in Phase 1 (avoids SSRF surface).

## 7. Data protection and retention

| Data | Handling |
|---|---|
| Browsing history | **Never collected, at any layer** |
| Domains | Not stored per user. Only aggregate list membership and, where required for policy, the user's own custom allow/block entries |
| Protection events | Stored with minimal detail; no URLs, no page titles |
| Audit logs | Actor, action, target, result, timestamp; no secrets, no browsing data |
| Backups | Encrypted; access restricted; restore procedure tested |
| Deletion | Account deletion removes personal data and revokes devices, except where audit or legal retention is required — retention windows still an open question |

## 8. Logging

- Structured logs with a request/correlation identifier.
- **Never log:** passwords, tokens, refresh token values, invitation tokens, device private
  material, full request bodies containing credentials, or any browsing data.
- Log redaction is implemented centrally, not per call site.
- Audit events are separate from application logs and are append-only in intent.

## 9. Dependencies and supply chain

- Dependency additions require explicit approval (`AGENTS.md` §11).
- Lockfiles are committed; restores use locked installs.
- No blocklist or third-party dataset is added without documented license, provenance,
  redistribution rights, and review.
- Signed policy and blocklist artefacts so a device can verify what it enforces.

## 10. Required verification for security-sensitive change

Per the specification and `AGENTS.md` §6, tests are mandatory for changes touching:

- authentication, token rotation, session revocation
- device key registration, signature verification, replay rejection
- authorization checks on device and contact routes
- invitation acceptance and revocation
- event idempotency and notification deduplication
- anything that could surface browsing data or secrets

Tests must not call live third-party services by default.

## 11. Known gaps in this baseline

1. Signature algorithm not final (ADR-0004).
2. Retention windows and deletion scope not decided.
3. Email provider for invitations and alerts not selected.
4. No dependency scanning, SAST, or secret scanning is configured yet — Phase 1 proposes
   them; none are installed in Phase 0.
5. Certificate/key rotation procedure not written.
6. Incident response runbook not written (see [`runbooks/`](runbooks/README.md)).
7. **M3:** no access-token revocation list, so logout and family revocation stop *refresh*
   but a live access token remains valid for up to 15 minutes (ADR-0010).
8. **M3:** auth rate limiting fails open when Redis is unreachable (ADR-0012).
9. **Milestone 1:** password reset is an emailed 8-digit code (ADR-0017). Its strength rests
   on the attempt cap and rate limits, and request timing differs slightly between known and
   unknown addresses.
10. **M3:** auth audit events are written to logs only — the `audit_logs` table is M10, so
    login and reuse detection are not yet durable audit records.
11. **M4:** device enrollment and revocation are logged, not yet written to `audit_logs`
    (M10).
12. **M4:** no hardware attestation and no hardware-backed claim; non-exportable keystore
    behaviour still requires physical Android/iOS validation (ADR-0004).
13. **M4:** M3 sessions remain unbound to devices (`refresh_tokens.device_id IS NULL`), so a
    revoked device does not terminate the account session used to enroll it. Changing that
    means changing the login contract, which is out of M4's scope.
14. **M4 (accepted, SEC-M4-04):** revocation does not take the owner-row lock that enrollment
    takes, so an enrollment racing a revoke can be refused with a transient
    `device_limit_reached`. The cap cannot be exceeded, because revocations only decrease the
    count.
15. **M4 (accepted, SEC-M4-07), verified in M6 (Q-48):** `account_status` is *not* enforced by
    `refresh`, device list, or revocation. A disabled account holding a live refresh token can
    keep minting access tokens and can list/revoke its own devices; heartbeat, status, and policy
    reads do return 403. `tests/security/test_disabled_account_sessions.py` pins the observed
    behaviour. Changing it changes the M3 contract and is a separate decision.
16. **M4 (accepted, SEC-M4-08):** `private_key_material` is reported only for PEM input; a
    base64 private DER document is refused structurally and reported as `invalid_public_key`,
    so monitoring of that reason undercounts private-key submissions.
17. **M5:** stale-policy `DEGRADED` transitions are not implemented; they are deferred to M6's
    staleness sweep (Q-29). A device keeps enforcing from its last policy regardless.
18. **M5:** policy publication and reads are logged, not yet written to `audit_logs` (M10),
    and there is no publisher identity to record — publication is internal only (Q-25).
19. ~~**M5:** `devices.policy_version` is deliberately not written~~ — **closed in M6:** it now
    records the highest version a device has acknowledged (Q-27, Q-40); unknown non-zero
    versions are never stored.
20. **M6:** rejected heartbeats are logged as stable events, not written to `audit_logs` (M10).
    "Counted and audited" is only half satisfied; no durable counter exists yet.
21. **M6:** no durable protection-state transition history. State is overwritten in place, so
    "became offline" and "recovered" are not recoverable after the fact (Q-39 → M9).
22. **M6:** `network_state` is signed telemetry only and does not change the evaluated state
    (Q-49). Treating `offline` as a protection failure could accuse a user for a network
    condition or a queued report.
23. **M6:** the staleness sweep ships without a supporting index. Q-41 requires
    `EXPLAIN (ANALYZE, BUFFERS)` evidence before an index migration; the bounded batch is the
    current mitigation.
24. **M6:** enrollment proof-of-possession is still deferred (Q-45). Signature verification closes
    the forgery half of SEC-M4-05; the enrollment-denial half remains accepted.
25. **M6:** the 503 mapping (Q-51) covers `OperationalError` and pool `TimeoutError`. A failure
    wrapped in a different exception type would still surface as 500 `internal_error`; both are
    retryable, and neither is ever reported as an authentication, ownership, or replay failure.
