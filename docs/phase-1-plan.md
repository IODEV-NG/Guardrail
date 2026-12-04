# Guardrail — Phase 1 Implementation Plan (Backend Foundation)

**Status:** PLANNING ONLY. Nothing in this document is implemented. No dependency is
installed, no migration exists, no endpoint exists, and no test has been run.

**Source of truth:** `Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft)
and `AGENTS.md`. Where this plan and the PDF disagree, the PDF wins and §2 records the
correction.

**Evidence note.** §2 comes from a re-extraction of the PDF performed for this plan, because
the Phase 0 extraction had lost table layout. The re-extraction recovered 30 pages and
21,911 positioned text segments. It still cannot pair table columns reliably, so anything
marked **UNRECOVERED** below was not visible in the PDF text and must be confirmed by eye.

Labels used throughout: **SPEC** (read from the PDF), **INFERRED** (reconstructed, unconfirmed),
**PROPOSED** (engineering design filling a gap, needs approval), **REQUIRES VALIDATION**
(needs hardware or a document).

---

## 1. Scope

Backend only: identity, device registry, policy distribution, signed heartbeat ingestion,
protection state, event ingestion, accountability contacts, notification delivery with
retry, audit logging. The device enforces; the backend never sits in the DNS path.

Explicitly out of scope for Phase 1: Android, iOS, blocklist ingestion, filtering schema
files, managed/MDM mode, hosted deployment, iOS capability work.

## 2. Corrections to Phase 0 (evidence-based)

These are corrections to my own Phase 0 documents, not new requirements. They are listed
because the plan depends on them and because leaving them uncorrected would mean building
against invented detail.

| # | Phase 0 claim | What the PDF actually shows | Action |
|---|---|---|---|
| X1 | ADR-0002: "the specification names Celery" | **No occurrence of "Celery" anywhere** — 0 matches across 21,911 text segments, including Form XObjects. The document says "Queue notifications" and nothing about a worker framework | Correct ADR-0002 / conflict C1. The kickoff's ARQ is **not** a deviation from a Celery requirement; the spec is simply silent. **REQUIRES APPROVAL before editing `decisions.md`** |
| X2 | C6: base URL garbled, `/api/v1` INFERRED | `Base URL: https://api.guardrail.example/api/v1` recovered verbatim | `/api/v1` is **SPEC**. No production hostname is implied by the `.example` domain |
| X3 | `docs/architecture.md` §5: "seven tables are named by §11", including `audit_logs` | §11 defines **six** tables: 11.1 `users`, 11.2 `devices`, 11.3 `protection_policies`, 11.4 `protection_events`, 11.5 `accountability_contacts`, 11.6 `notification_outbox`. There is **no `audit_logs` table and no `refresh_tokens` table** | Both are **PROPOSED additions**, not specified. Audit logging is a user-required Phase 1 capability, so it is designed as an addition |
| X4 | `POST /devices` ("SPEC paths, INFERRED methods") | Device paths recovered as `/devices`, `/devices/{device_id}`, **`/devices/register`**, `/devices/{device_id}` with methods POST/GET/GET/DELETE in a merged code block | `/devices/register` exists and was missing from the Phase 0 table. Method→path pairing is **UNRECOVERED** |
| X5 | Five `/protection/*` routes marked "SPEC paths, INFERRED methods" | §10.3 "Protection Endpoints" **exists as a heading**, but no `/protection/...` string appears anywhere in the PDF. Same for `/notifications/...`, though §10.5/§10.6 exist | The five protection routes and three notification routes are **PROPOSED, not SPEC**. They must not be described as inferred-from-PDF |
| X6 | Policy document uses booleans (`"adult_content": true`) | §6.4 recovered as `policy_version, adult_content, adult_ads, safe_search, youtube_restricted_mode, known_proxies, custom_allowlist, custom_blocklist, fail_mode, updated_at` with values `"block"`, `"block"`, `true`, `1`, `[]`, `[]`, `"fail_closed_when_enforced"` | Field **names** confirmed; value **types** differ (category fields are `"block"`, not booleans) and `updated_at` was missing. **Confirm by eye** — the value list is column-scrambled |
| X7 | Heartbeat carries `"protection_state": "PROTECTED"` (uppercase) | Payload recovered as `"protection_state": "protected"`, `"vpn_state": "connected"`, `"network_state": "online"`, `sequence: 102`, `policy_version: 12` | **Lowercase token values in the wire format.** Backend must accept the wire form and normalise to the five states. Uppercase is an internal representation only |
| X8 | `protection_events` modelled with a client id for idempotency | §11.4 columns: `id, device_id, event_type, severity, event_timestamp, received_at, metadata_json, notification_status` — **no client-supplied id** | Idempotency requires an additive `client_event_id` column. Spec NFR requires idempotency, so this is a required addition, not an invention |

**Not recoverable at all (must be read off the PDF by a human):** the method↔path pairing in
§10, the §10.3 and §10.5 path lists, the exact `event_type` enum (the column is drawn
letter-interleaved), and the §12.1–§12.4 requirement text. §12 headings recovered:
12.1 Authentication Security, 12.2 Data Protection, 12.3 Authorization, 12.4 API Security.

**Correction procedure:** `decisions.md` C1/C6 and the architecture table count should be
amended in one commit after approval, with the PDF cited. Until then this plan is the record.

## 3. Decisions

### A. Worker framework — ARQ

| Criterion | ARQ | Celery |
|---|---|---|
| Self-hosting simplicity | One process, one Redis URL, `WorkerSettings` class | Multi-module config, broker/backend split, CLI flags |
| Retry / failure | `max_tries`, `Retry(defer=)`, per-job timeout, `keep_result` | Rich: `autoretry_for`, `retry_backoff`, `acks_late` |
| Dead-letter | No primitive | Broker-level on RabbitMQ; Redis has no native DLX, needs workarounds |
| Redis dependency | Required, already in the stack | Required (broker + result backend) |
| Operational complexity | Low | Moderate: beats, workers, queues, monitoring |

**Recommendation: ARQ**, as approved in the kickoff — and per X1 there is no Celery
requirement to deviate from.

**The decisive design point is that neither choice should own durability.** The
`notification_outbox` table (SPEC §11.6) is the queue of record: rows carry `status`,
`attempt_count`, `next_attempt_at`, so retries, backoff, and dead-lettering are Postgres
state transitions, not broker features. Redis only wakes a worker. Consequences:

- a Redis flush loses no notifications, only promptness;
- dead-lettering is `status='dead'` with the last error, queryable and replayable;
- dedup is a unique index, not a broker guarantee;
- the same jobs can move to Celery later without changing delivery semantics.

Scheduled work (staleness sweep, outbox sweep, retention) uses ARQ's cron, one scheduler
process.

### B. Device signing — ECDSA P-256, contract intentionally unfrozen

Both platforms can sign P-256 with non-exportable keys, but **I have not run this on
hardware**, so every claim below is a design expectation, not a verified fact.

| Concern | Android Keystore | Apple Keychain / Secure Enclave |
|---|---|---|
| Key generation | `KeyPairGenerator("EC")` + `ECGenParameterSpec("secp256r1")`, `setUserAuthenticationRequired(false)` | `SecKeyCreateRandomKey` with `kSecAttrKeyTypeECSECPrimeRandom`, `kSecAttrTokenIDSecureEnclave` |
| Storage | Non-exportable; hardware-backed when the device has TEE/StrongBox | Non-exportable in SEP; SEP is P-256 only |
| Signing | `Signature("SHA256withECDSA")` → **DER** | `SecKeyCreateSignature(.ecdsaSignatureMessageX962SHA256)` → **DER** |
| Encoding trap | DER, not JOSE raw `r‖s`. A JOSE-style contract would force conversion on both sides | Same |
| Ed25519 | Not uniformly available; do not assume | CryptoKit yes, Secure Enclave no |

**Decision:** ECDSA P-256 with **DER-encoded** signatures (`ES256-DER`), and the signed bytes
defined explicitly rather than as canonical JSON:

```
guardrail-signature-v1\n
device_id=<uuid>\n
key_id=<uuid>\n
sequence=<int>\n
timestamp=<RFC3339 UTC>\n
protection_state=<wire-token>\n
vpn_state=<wire-token>\n
policy_version=<int>
```

Rationale: JSON canonicalisation is a recurring source of cross-language interop bugs
(number formatting, unicode escapes, key order). A length-delimited line format is trivial
to produce identically in Kotlin, Swift, and Python, and is testable with fixed vectors.

**Key lifecycle (PROPOSED addition):** a `device_keys` table (key_id, device_id, algorithm,
public_key, created_at, revoked_at, not_before, not_after) because §11.2 has a single
`public_key` column and rotation/revocation is otherwise impossible. Heartbeats carry
`key_id`; verification selects the key by id and rejects unknown or revoked keys.

**Must be tested on physical hardware before freezing:**

1. Keystore EC key creation, signing, and DER output on the minimum supported API level and
   on current Android — including a device without StrongBox.
2. Whether the key reports as hardware-backed, and whether that changes behaviour.
3. Secure Enclave key creation and signing on a real iPhone; confirm the simulator path
   (no SEP) and decide the fallback.
4. Cross-verification: signatures produced on each platform verified by Python
   `cryptography` against the same vectors.
5. Behaviour after biometric enrolment changes, if auth-bound keys are ever used.
6. Clock skew: device clock manipulation versus the server window.

Until 1–4 pass, the signature block in `api-contracts.md` stays **REQUIRES VALIDATION** and
the backend ships a verification abstraction with a single implementation, so swapping the
scheme later is one module.

### C. Policy scope — per device, materialised from user defaults

Evidence: §11.3 `protection_policies` has `device_id REFERENCES devices(id)`. The schema is
already per device.

**Recommendation:** policy row per **device**; the user edits account-level defaults, which
are copied onto each device row at enrolment and fanned out on change; per-device overrides
are permitted but must be visible in the API response so a device never silently diverges.
Rejected: pure per-user (contradicts the schema, blocks managed mode, and makes one
compromised device's policy divergence invisible) and pure per-device with no account level
(N devices means N edits, which is hostile for a family).

### D. Policy synchronization — full snapshot, monotonic version

- `GET /protection/policy` returns the **complete** document (it is small, single-digit KB).
- Response carries `policy_version` (integer, monotonic **per device**) and `updated_at`.
- `ETag` + `If-None-Match` for cheap 304s; a version mismatch is not an error.
- Device keeps the last-known-good policy indefinitely — **no hard expiry**, because expiry
  would break offline enforcement (NFR-005).
- Staleness is a state input, not a stop: policy older than a configured tolerance makes the
  device report `DEGRADED`, and it keeps filtering.
- Rollback = publish a **new** version containing the old document. Versions are append-only;
  a device rejects any version lower than the highest it has applied unless the response
  carries an explicit `force` flag (used only for recovery, and audited).
- No deltas in the MVP: a delta protocol adds failure modes for no measurable gain at this
  document size. Revisit if policy documents grow beyond ~100 KB.

### E. API contract status

**Confirmed (SPEC):** `/api/v1` prefix; `POST /auth/{register,login,refresh,logout,password-reset}`;
paths `/devices`, `/devices/register`, `/devices/{device_id}`; the six accountability paths;
`POST /devices/register` is the only method pairing that is unambiguous.

**Unrecovered (UNRECOVERED):** methods for `/devices` and `/devices/{device_id}`; §10.3
protection paths; §10.5/§10.6 notification paths.

**Proposed, previously mislabelled as inferred (PROPOSED):**

```
GET  /protection/policy
POST /protection/heartbeat
GET  /protection/status
POST /protection/events
POST /protection/sync        (snapshot semantics per D; no delta)
GET  /notifications/preferences
PUT  /notifications/preferences
GET  /notifications/delivery-status
GET  /healthz, /readyz       (operational, never versioned)
```

**Recommendation:** implement the PROPOSED set, keep them behind a documented namespace, and
do **not** describe them as specification requirements in OpenAPI descriptions until a human
confirms §10.3/§10.5 by eye. If the PDF names different paths, changing them is a
route-table edit, not an architecture change — which is exactly why the service layer must
not depend on route strings.

### F. Database schema

Entities from §11 plus the required additions. No DDL here; the migration is milestone M2.

| Table | Source | Key constraints |
|---|---|---|
| `users` | SPEC 11.1 | PK `id`; **unique** `email` (normalised lowercase); `account_status` enum |
| `devices` | SPEC 11.2 | PK `id`; FK `user_id`; unique `(user_id, device_name)` optional; index `user_id`; **ADD** `last_sequence BIGINT` (replay) |
| `protection_policies` | SPEC 11.3 | PK `id`; FK `device_id`; **unique `(device_id, version)`**; index `device_id, version DESC` |
| `protection_events` | SPEC 11.4 | PK `id`; FK `device_id`; **ADD** `client_event_id` with **unique `(device_id, client_event_id)`** (idempotency); index `(device_id, event_timestamp DESC)` |
| `accountability_contacts` | SPEC 11.5 | PK `id`; FK `user_id`; **ADD** `invite_token_hash` (unique), `invite_expires_at`; index `user_id` |
| `notification_outbox` | SPEC 11.6 | PK `id`; FK `event_id`; **ADD** `dedup_key` unique; partial index `(status, next_attempt_at) WHERE status IN ('pending','retrying')` |
| `refresh_tokens` | **ADD** | `token_hash` unique; `family_id` index; `rotated_at`, `revoked_at`, `reuse_detected_at` |
| `device_keys` | **ADD** | PK `key_id`; FK `device_id`; unique `public_key`; `revoked_at` |
| `audit_logs` | **ADD** | append-only intent; index `(created_at DESC)`, `(actor_type, actor_id)` |

Design rules:

- **Token storage:** refresh tokens are 32 random bytes, stored as SHA-256 — not Argon2,
  because the token is high-entropy and lookup must stay cheap. Invitation tokens likewise,
  with Argon2 only for passwords.
- **Idempotency:** event ingest is `INSERT ... ON CONFLICT (device_id, client_event_id) DO
  NOTHING RETURNING id`; a duplicate returns the existing event id and 200, never a second row.
- **Notification dedup:** `dedup_key` = SHA-256 of `(device_id, event_type, window_bucket)`;
  the unique index turns contact spam into a no-op at the database level.
- **Retention:** heartbeats are **not** append-only rows — they update `devices.last_heartbeat_at`,
  which avoids accumulating a movement/location-ish history. Events carry a retention window;
  outbox rows are pruned after delivery + window; audit is retained longest.
- **Deletion:** account deletion cascades devices, policies, contacts, tokens, and key
  material; events are deleted or anonymised per the retention decision (Q-6). Audit records
  are retained in minimal form where security requires it.
- **Money-adjacent rule:** no column stores a domain, URL, page title, SSID, or IP address.

### G. Blocklist licensing — framework only, no list selected

No list is downloaded, vendored, or integrated in this phase, and no license is asserted from
memory. Each candidate must be recorded in `filtering/blocklists/<list>/PROVENANCE.md` with:

| Field | Required content |
|---|---|
| License | Exact identifier and a link to the license text as seen on the source |
| Attribution | Required notice text, and where it appears in the product |
| Redistribution | Whether redistribution inside a signed artefact is permitted; copyleft lists need an explicit ruling |
| Provenance | Upstream URL, retrieval date, content hash per release |
| Update mechanism | Pull cadence, signature/verification, and how a bad release is rolled back |
| False positives | Adult-adjacent health, education, support, and LGBTQ+ resources; a documented allowlist and appeal path |

Candidate shortlist to **verify** (status: license UNVERIFIED for all): community DNS
blocklists such as StevenBlack/hosts aggregations, OISD, Hagezi, AdGuard DNS filter, plus
specialist categories. The evaluation must reject any list whose license forbids
redistribution into the shipped policy artefact, and any list with no identifiable maintainer.

Decision deferred to Phase 2 with Q-12. Nothing here blocks Phase 1.

## 4. Target backend architecture

```
backend/
  pyproject.toml            uv-managed, locked
  Dockerfile
  alembic.ini
  migrations/versions/
  app/
    main.py                 app factory, lifespan, routers, middleware
    config.py               pydantic-settings; fails fast on missing secrets
    database.py             async engine, session factory, transaction helper
    dependencies.py         auth, current_user, current_device, rate-limit deps
    errors.py               error taxonomy → stable machine codes
    logging.py              structlog + redaction filter
    middleware/{request_id,security_headers,rate_limit}.py
    api/v1/
      auth.py devices.py protection.py accountability.py
      notifications.py ops.py
    models/                 SQLAlchemy 2 declarative
    schemas/                Pydantic request/response, strict
    services/               business rules; no FastAPI imports
    repositories/           queries only
    security/{passwords,tokens,device_signature,redaction}.py
    workers/{settings,jobs,outbox}.py
    notifications/{base,email,push}.py
    tests/{unit,integration,security,contract}/
```

Rules: routes validate → authorize → call a service; services own business rules and never
import FastAPI; workers call the same services; repositories are the only place with SQL.
Signature verification sits behind `DeviceSignatureVerifier` so ADR-0004 can change without
touching routes.

Request lifecycle for a signed heartbeat:

1. Parse and validate the schema strictly (unknown enum values rejected).
2. Authenticate the caller; resolve the device and confirm `device.user_id == caller`.
3. Load the active key by `key_id`; reject unknown/revoked.
4. Verify DER signature over the versioned byte string.
5. Reject skew outside ±120 s.
6. Atomic sequence gate: `UPDATE devices SET last_sequence = :seq WHERE id = :id AND
   last_sequence < :seq RETURNING last_sequence` — one statement, no read-modify-write race.
7. Evaluate state transitions in a service; enqueue notifications through the outbox in the
   same transaction.
8. Respond with the evaluated state, never echoing back an unverified claim as fact.

## 5. Milestone plan

Each milestone is independently reviewable. "Verify" lists the command that will prove it —
**none of these commands can run yet.**

### M1 — Project configuration and dependencies

- **Files:** `backend/pyproject.toml`, `backend/Dockerfile`, `.dockerignore`, `backend/app/config.py`,
  `backend/app/logging.py`, `backend/app/main.py`, `backend/tests/conftest.py`.
- **Dependencies (REQUIRES APPROVAL):** `fastapi`, `uvicorn[standard]`, `pydantic-settings`,
  `sqlalchemy[asyncio]`, `asyncpg`, `alembic`, `arq`, `redis`, `argon2-cffi`, `pyjwt`,
  `cryptography`, `structlog`; dev: `pytest`, `pytest-asyncio`, `httpx`, `ruff`, `mypy`.
- **Security:** config fails closed when a secret is missing; secrets have no defaults; log
  formatter redacts token-shaped keys.
- **Acceptance:** `uv run python -c "from app.main import create_app"` succeeds; `/healthz`
  returns 200; settings reject a missing `JWT_SECRET`.
- **Verify:** `uv run ruff check . && uv run mypy app && uv run pytest -q`.

### M2 — Database and migrations

- **Files:** `app/database.py`, `app/models/*.py`, `alembic.ini`, `migrations/env.py`,
  `migrations/versions/0001_initial.py`, `tests/integration/test_migrations.py`.
- **Dependencies:** none beyond M1.
- **Security:** no plaintext tokens; FKs enforce ownership chains; `ON DELETE` behaviour chosen
  per table and documented.
- **Acceptance:** `alembic upgrade head` on an empty database creates all nine tables with the
  constraints in §3F; `downgrade base` reverses cleanly; a second `upgrade head` is a no-op.
- **Verify:** `uv run alembic upgrade head && uv run pytest tests/integration/test_migrations.py -q`.

### M3 — Authentication and token rotation

- **Files:** `app/api/v1/auth.py`, `app/services/auth_service.py`,
  `app/repositories/{users,refresh_tokens}.py`, `app/security/{passwords,tokens}.py`,
  `tests/unit/test_passwords.py`, `tests/integration/test_auth.py`,
  `tests/security/test_token_reuse.py`.
- **Dependencies:** `argon2-cffi`, `pyjwt`, `redis` (rate limiting).
- **Security:** Argon2id (t=3, m=64 MiB, p=4, per-hash salt, rehash on parameter change);
  access token 15 min, `sub`/`jti`/`iat`/`exp` only; refresh 32 bytes, SHA-256 at rest,
  rotated per use, family revocation on reuse; identical responses for unknown email and bad
  password; registration and login rate limited per IP **and** per account.
- **Acceptance:** login returns access+refresh; refresh rotates and the old token is dead;
  replaying a consumed refresh returns 401 **and** revokes the family; password reset always
  answers 202; no response body reveals whether an account exists.
- **Verify:** `uv run pytest tests/integration/test_auth.py tests/security/test_token_reuse.py -q`.

### M4 — Device enrollment and key registration

- **Files:** `app/api/v1/devices.py`, `app/services/device_service.py`,
  `app/repositories/devices.py`, `app/security/device_signature.py`,
  `tests/integration/test_devices.py`, `tests/security/test_device_ownership.py`.
- **Dependencies:** `cryptography` (verification only).
- **Security:** public key parsed and validated on ingest; one key per active `key_id`; every
  device route scopes by `user_id`; deletion revokes keys and stops policy/notification
  delivery; cross-account access returns 404, not 403.
- **Acceptance:** `/devices/register` stores a SPKI public key and returns a `device_id`;
  a second device with the same key is rejected; user A cannot read, list, or delete user B's
  device; revocation is visible to the signature verifier immediately.
- **Verify:** `uv run pytest tests/integration/test_devices.py tests/security/test_device_ownership.py -q`.

### M5 — Policy retrieval and versioning

- **Files:** `app/api/v1/protection.py` (policy route), `app/services/policy_service.py`,
  `app/schemas/policy.py`, `tests/integration/test_policy.py`,
  `tests/contract/test_policy_document.py`.
- **Dependencies:** none.
- **Security:** policy JSON validated against a strict schema before storage and before
  response; a device only ever receives its own policy.
- **Acceptance:** version increments monotonically per device; `If-None-Match` yields 304;
  rollback publishes a new version with old content; a stale device keeps enforcing and is
  marked `DEGRADED` only after the tolerance window.
- **Verify:** `uv run pytest tests/integration/test_policy.py tests/contract/test_policy_document.py -q`.

### M6 — Heartbeat authentication and replay protection

- **Files:** `app/api/v1/protection.py` (heartbeat route), `app/services/heartbeat_service.py`,
  `app/security/device_signature.py`, `app/workers/jobs.py` (staleness sweep),
  `tests/integration/test_heartbeat.py`, `tests/security/test_replay.py`.
- **Dependencies:** none.
- **Security:** signature over the versioned byte string; ±120 s skew; single-statement
  monotonic sequence gate; duplicate sequence is idempotent-200 with no state change;
  rejected replays are counted and audited; a missing heartbeat yields
  `OFFLINE_OR_UNREACHABLE`, never tampering.
- **Acceptance:** valid heartbeat updates state and `last_sequence`; replayed sequence is
  refused; a signature over different bytes is refused; future/past timestamps outside skew
  are refused; staleness sweep flips state without creating a "tampered" event.
- **Verify:** `uv run pytest tests/integration/test_heartbeat.py tests/security/test_replay.py -q`.

### M7 — Protection events and idempotency

- **Files:** `app/api/v1/protection.py` (events route), `app/services/event_service.py`,
  `app/repositories/events.py`, `tests/integration/test_events.py`,
  `tests/security/test_event_idempotency.py`.
- **Dependencies:** none.
- **Security:** strict `event_type` enum; `POLICY_TAMPERED` without local evidence is
  downgraded and audited; no metadata field may carry a domain, URL, or page title (validated
  by an allowlist of keys, not a denylist).
- **Acceptance:** the same `client_event_id` twice creates one row and returns 200 both times;
  unknown event types are rejected with a stable error code; a state change enqueues exactly
  one outbox row per dedup window.
- **Verify:** `uv run pytest tests/integration/test_events.py tests/security/test_event_idempotency.py -q`.

### M8 — Trusted-contact invitation flow

- **Files:** `app/api/v1/accountability.py`, `app/services/contact_service.py`,
  `app/repositories/contacts.py`, `tests/integration/test_contacts.py`,
  `tests/security/test_invitation_tokens.py`.
- **Dependencies:** `email` adapter interface (provider NOT selected, Q-3).
- **Security:** token 32 bytes, hashed at rest, single use, expiry from config, rate limited
  per account; acceptance does not create a Guardrail account; revocation takes effect
  immediately; contacts see protection state and events only.
- **Acceptance:** invite → accept → visible; a second acceptance with the same token fails; an
  expired token fails; revocation is immediate; contact cannot read another account's events.
- **Verify:** `uv run pytest tests/integration/test_contacts.py tests/security/test_invitation_tokens.py -q`.

### M9 — Notification outbox and worker

- **Files:** `app/workers/{settings,jobs,outbox}.py`, `app/notifications/{base,email,push}.py`,
  `app/api/v1/notifications.py`, `tests/integration/test_outbox.py`,
  `tests/unit/test_dedup.py`.
- **Dependencies:** `arq`, `redis`.
- **Security:** outbox payloads carry the minimum text (no domains, no history); dedup unique
  index prevents contact spam; retries bounded with backoff then `status='dead'`; provider
  credentials from config only.
- **Acceptance:** enqueue → worker delivers via a **fake** provider; transient failure retries
  with backoff; permanent failure dead-letters once; the same event within the window produces
  one notification; preference opt-out is honoured.
- **Verify:** `uv run pytest tests/integration/test_outbox.py tests/unit/test_dedup.py -q`.

### M10 — Audit logging

- **Files:** `app/models/audit.py`, `app/services/audit_service.py`,
  `app/middleware/request_id.py`, `tests/security/test_audit_no_secrets.py`.
- **Dependencies:** none.
- **Security:** append-only intent; actor/action/target/result/timestamp only; a test asserts
  no password, token, key material, or domain can reach an audit row.
- **Acceptance:** login, refresh reuse, device revocation, invitation acceptance, and policy
  publish all produce audit rows; secrets never appear.
- **Verify:** `uv run pytest tests/security/test_audit_no_secrets.py -q`.

### M11 — OpenAPI contract

- **Files:** `app/openapi.py`, `tests/contract/test_openapi_snapshot.py`,
  `docs/api-contracts.md` (status corrections from §3E).
- **Dependencies:** none.
- **Security:** error schemas documented and stable; no internal field names leak.
- **Acceptance:** the snapshot is committed and diffs are reviewed; every PROPOSED route is
  described as provisional in its description.
- **Verify:** `uv run pytest tests/contract/test_openapi_snapshot.py -q`.

### M12 — Integration and security test pass

- **Files:** `tests/security/test_authorization_matrix.py`, `tests/integration/test_end_to_end.py`,
  `tests/security/test_rate_limits.py`, `tests/security/test_no_enumeration.py`.
- **Dependencies:** dev only.
- **Security:** an explicit matrix of (resource × role) assertions; rate-limit thresholds
  asserted; enumeration checks; no live third-party calls.
- **Acceptance:** the matrix has no unasserted cell for device, contact, and admin-absent cases;
  the suite runs green with no network.
- **Verify:** `uv run pytest -q && uv run ruff check . && uv run mypy app`.

### M13 — Local Docker Compose

- **Files:** `infrastructure/docker-compose.yml`, `infrastructure/caddy/Caddyfile.dev`,
  `backend/Dockerfile`, `docs/runbooks/local-development.md`.
- **Dependencies:** none new (images only).
- **Security:** no secret defaults in Compose; `.env` git-ignored; ports bound to localhost;
  Postgres not exposed beyond the network.
- **Acceptance:** `docker compose up` reaches healthy for `api`, `worker`, `scheduler`,
  `postgres`, `redis`; migrations run on start; a heartbeat round-trip works against the
  compose stack.
- **Verify:** `docker compose -f infrastructure/docker-compose.yml config && docker compose up -d && curl -fsS localhost:8000/healthz`.

**Sequencing:** M1→M2 are hard prerequisites. M3 and M4 can proceed in parallel after M2. M5
depends on M4 (device identity). M6/M7 depend on M4 and M5. M8 is independent of M6/M7 and can
start after M3. M9 depends on M7 (event source) and M8 (recipients). M10 spans M3–M9 but lands
after M9. M11–M13 close the phase.

## 6. Security review (decisions, not aspirations)

| Area | Decision |
|---|---|
| Password hashing | Argon2id, t=3, m=64 MiB, p=4, per-hash salt, parameters in config and recorded per hash; transparent rehash on login when parameters change; passwords never logged or echoed |
| Access token lifetime | 15 minutes, HS256 with a server-held secret (single-issuer, no third-party verification need); claims limited to `sub`, `jti`, `iat`, `exp`, `typ`; no email, no roles, no PII |
| Refresh rotation | 30-day absolute lifetime; opaque 32-byte token; SHA-256 at rest; rotated on every use; family id; reuse of a rotated token revokes the family, audits, and returns 401 |
| Device credential revocation | `devices.revoked_at` + `device_keys.revoked_at`; verifier rejects revoked keys immediately; policy and notification delivery stop; audit row written |
| Heartbeat replay | Strictly increasing `sequence` per device enforced by one conditional UPDATE; ±120 s timestamp window; duplicates idempotent; rejects counted and audited |
| Event idempotency | Unique `(device_id, client_event_id)`; `ON CONFLICT DO NOTHING`; duplicate returns the original id with 200 |
| Authorization | Every device/contact route resolves ownership server-side from the session, never from a body or query parameter; cross-account access returns 404 to avoid existence disclosure; an explicit authorization matrix test is a merge gate |
| Rate limiting | Redis sliding window; per-IP **and** per-account on auth; per-device on heartbeat and events; per-account on invitations; limiter failure fails open with an alert (availability over strictness) and is logged |
| Notification dedup | `dedup_key` unique index over (device, event type, window); suppression window configurable; bounded retries with backoff then dead-letter |
| Secret management | Environment/secret store only; no defaults; startup fails closed; `.env` git-ignored; images carry no secrets; no secret in logs, audit, or error bodies |
| Privacy-preserving logs | Structured logs with request id; central redaction of token/password/key fields; auth request bodies never logged; audit is a separate table; no domain, URL, SSID, IP, or page title is ever stored |
| Backup and restore | Encrypted `pg_dump` on schedule; restore drill documented in `docs/runbooks/` and executed before any real deployment; backup retention configurable |
| Retention and deletion | Heartbeats stored as a single `last_heartbeat_at`, not history; event retention window (Q-6) enforced by a scheduled job; account deletion cascades devices, policies, contacts, tokens, keys; audit retained minimally per policy |

Additional rules carried into code: unknown enum values rejected at ingress; payload and list
sizes bounded; no server-side URL fetching (no SSRF surface); no cookies (native clients);
HTTPS enforced at the proxy with HSTS; CORS empty by default.

## 7. Approvals required before implementation

1. **Dependency set** in M1 (`AGENTS.md` §11 requires explicit approval).
2. **Corrections X1–X8** to `decisions.md` / `architecture.md`, especially deleting the
   Celery claim.
3. **Policy scope** (C) and **sync model** (D).
4. **API path set** (E): accept PROPOSED routes, or have §10.3/§10.5 read off the PDF first.
5. **Schema additions** (F): `device_keys`, `refresh_tokens`, `audit_logs`,
   `client_event_id`, `last_sequence`, `dedup_key`, invite columns.
6. **Argon2id parameters and token lifetimes** in §6, on the target hardware.
7. **Retention windows** (Q-6) — no retention period may be invented in code.
8. **Email provider** (Q-3) — needed for M8/M9, not for M1–M7.

## 8. Definition of done for Phase 1

All thirteen milestones' acceptance criteria met; `pytest`, `ruff`, and `mypy` green from a
clean checkout; `alembic upgrade head` and `downgrade base` both clean; compose stack healthy;
OpenAPI snapshot reviewed; the authorization matrix fully asserted; no seed data containing
real personal information; `docs/` updated where behaviour was confirmed or corrected; and a
report that lists what was **not** verified — starting with the fact that no test in this plan
has ever run.

## 9. What this plan does not claim

- No test has been executed; no command in §5 has been run.
- No platform capability is verified; §3B is expectations plus a test list.
- The §10 route pairing, §10.3/§10.5 path lists, the `event_type` enum, and §12.1–§12.4 text
  remain unread by a human.
- No blocklist license has been checked; §3G is a framework, not a finding.
