# Guardrail — Decision Register

**Status:** Phase 0. ADR-lite records: decision, reason, status, and what would change it.
Statuses: **ACCEPTED** (approved for planning), **PROPOSED** (awaiting approval),
**REQUIRES VALIDATION** (needs evidence from a device or a document before it is final),
**SUPERSEDED**.

---

## ADR-0001 — Backend foundation precedes mobile implementation

**Status:** ACCEPTED (Phase 0 kickoff, decision 1)

The backend is the only component that can be built and verified in this environment, it
defines the contracts both clients depend on, and building clients first would freeze a
contract by accident. Mobile work follows once the API and policy schema are testable.

**Would change if:** a platform constraint (e.g. an entitlement answer) makes early native
prototyping necessary to avoid wasted work.

---

## ADR-0002 — Worker queue: ARQ

**Status:** ACCEPTED (Phase 0 kickoff; re-confirmed in Phase 1). **Corrected:** there is no
conflict with the specification.

**Correction (Phase 1, X1).** Phase 0 recorded that "the specification names Celery". A full
re-extraction of the PDF — 30 pages, 21,911 positioned text segments, including Form
XObjects — found **no occurrence of Celery, ARQ, or any queue technology**. The specification
is silent on the worker framework. The earlier claim was an extraction artifact, not a
requirement.

**Decision:** ARQ, because it is asyncio-native, needs only the Redis instance already
required, and adds little operational surface for a self-hosted product.

**Durability does not depend on this choice.** `notification_outbox` (SPEC §11.6) carries
`status`, `attempt_count`, and `next_attempt_at`, so retries, backoff, and dead-lettering are
Postgres state transitions; Redis only wakes a worker. A Redis flush costs promptness, not
notifications, and the same jobs could move to Celery without changing delivery semantics.

**Would change if:** scale later demands Celery's routing, or the specification starts
naming a framework.

---

## ADR-0003 — Filtering: one schema, native engines, Python reference

**Status:** ACCEPTED (kickoff decision 4); resolves a specification conflict

The specification §6.2 shows a Python decision function while §4.1 places enforcement in
native Kotlin. Running Python on the device is not viable.

Decision: the **policy semantics are defined once**, as a language-neutral JSON Schema plus
conformance vectors in `filtering/policy-schema/`. Kotlin and Swift implement them natively;
a Python reference implementation exists for tests, ingestion validation, and CI. An engine
that disagrees with the vectors is wrong.

**Consequence:** the conformance vectors become a release gate. Adding a filtering rule
means adding vectors, not just code.

---

## ADR-0004 — Device signing algorithm: ECDSA P-256, pending validation

**Status:** **REQUIRES VALIDATION**

The specification requires device-bound credentials and signed heartbeats but does not fix
an algorithm. Ed25519 support is not uniform across Android Keystore implementations and
Apple Keychain/Secure Enclave combinations, so it cannot be assumed.

Working choice: **ECDSA P-256** with a defined, written canonicalization of the signed
payload and a fixed signature encoding. The contract is frozen only after both platforms are
exercised on real hardware.

**Blocker for:** finalizing the heartbeat and event signature contract in
[`api-contracts.md`](api-contracts.md) §4.

**Would change if:** validation shows P-256 unavailable in a required keystore class, or
hardware attestation requirements force a different scheme.

---

## ADR-0005 — Accountability contacts without accounts

**Status:** ACCEPTED (kickoff decision 6)

Contacts accept via a hashed, single-use, expiring invitation token and never create a
Guardrail account. This lowers friction and reduces the data held about third parties.

**Consequences:** acceptance links are bearer credentials and must be treated as such
(short expiry, single use, revocation, rate limiting); there is no self-service password
recovery for contacts; and `accountability_contacts` carries `invite_token_hash` and
`invite_expires_at`.

**Open:** delivery channel (email provider vs shareable link vs QR) — see Q-3.

---

## ADR-0006 — Five protection states, never a boolean

**Status:** ACCEPTED (kickoff decision 7)

`PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE_OR_UNREACHABLE`. Semantics and
transition rules are in [`architecture.md`](architecture.md) §6. Missing telemetry maps to
`OFFLINE_OR_UNREACHABLE`; `POLICY_TAMPERED` requires device-side evidence.

**Why:** the product's only real asset is a truthful answer. Collapsing states would let the
UI claim protection that cannot be verified, which the specification forbids.

---

## ADR-0007 — No production hostname or hosting commitment in Phase 0

**Status:** ACCEPTED (kickoff decision 8)

`.env.example` carries development placeholders only. Choosing a provider or region early
would bake assumptions into TLS configuration, DNS, backups, and data residency before the
product needs them.

**Open:** Q-4.

---

## ADR-0008 — Blocklists gated on licensing and provenance

**Status:** ACCEPTED (kickoff decision 9)

No list is vendored or redistributed without documented license, provenance,
redistribution rights, and review recorded alongside it. Ingestion produces a normalized,
versioned, signed artefact.

**Consequence:** candidate lists named in the specification are candidates only. Evaluation
is Phase 2 work and may rule a list out.

---

## ADR-0009 — Documentation additions beyond the specified set

**Status:** ACCEPTED (within Phase 0 scope)

The specification's structure lists the nine documents created here. Two additions:

- `docs/decisions.md` — required by the kickoff ("document architecture decisions and
  unresolved questions"); there was no specified home for them.
- `docs/runbooks/` — specified as a directory; Phase 0 creates only its index because
  operational procedures require running software to be truthful.

`docs/architecture.md` also absorbs the filtering policy-schema design that the
specification places under `filtering/policy-schema/`; the schema files themselves are
Phase 2 work, not Phase 0.

---

## ADR-0010 — Session model: short access JWT, rotating opaque refresh token

**Status:** ACCEPTED (M3 implementation authorization)

- **Access token:** HS256 JWT, 15 minutes. Claims are `sub`, `jti`, `iat`, `exp`, `typ`,
  `iss`, `aud` — identity only. No email, no name, no role: the payload is readable by
  anyone holding the token. All seven claims are required on decode, the algorithm list is
  pinned to `HS256` (rejecting `alg: none` and algorithm confusion), and issuer/audience are
  checked so a token minted for another service or environment cannot authenticate here.
- **Refresh token:** 32 random bytes, base64url, opaque. Stored as SHA-256 only — a fast hash
  is correct because the token is already high-entropy, and lookup must stay cheap. Argon2 is
  reserved for human passwords.
- **Rotation:** every refresh consumes the presented token with a single conditional
  `UPDATE ... WHERE rotated_at IS NULL AND revoked_at IS NULL AND expires_at > now()`.
  Two concurrent refreshes cannot both succeed: the second blocks on the row lock, then sees
  `rotated_at` set.
- **Reuse:** replaying a consumed token revokes the whole family, sets `reuse_detected_at`
  on its rows, logs `auth.refresh_reuse_detected`, and returns 401. The client must sign in
  again — including the request that won the race, because the family is now untrusted.
- **Transport:** refresh token in the JSON body; no cookies (clients are native).
- **Logout** requires only the refresh token, not a live access token. Holding a refresh
  token already suffices to mint access tokens, so demanding one adds no security and breaks
  logout precisely when the access token has expired. Logout is idempotent: 204 always.

**Would change if:** third-party services need to verify tokens (then RS256/EdDSA and a
key set), or clients can hold cookies safely (then httpOnly cookies plus CSRF).

## ADR-0011 — Registration and login must not reveal account existence

**Status:** ACCEPTED (M3)

- `POST /auth/register` returns **202 with an identical body** whether the address is new or
  already registered, and never returns tokens. A new account is created; a duplicate
  changes nothing. The client proceeds to log in, which is where credentials are proven.
- `POST /auth/login` returns one message — "Invalid email or password." — for an unknown
  address, a wrong password, and a disabled account. An unknown address still performs a
  dummy Argon2 verification so the response time does not distinguish it.
- Registration always hashes the password before touching the database, so the duplicate
  path costs the same as the new-account path.
- Rate-limit keys use `SHA-256(email)`, so the rate-limit store never holds an address.

**Consequence:** a duplicate registration does not inform the address owner. Sending a
"this address is already registered" email would be the enumeration-safe way to do it, but
email delivery is not part of M3 (see Q-3), so the notification is deferred rather than
faked.

**Residual risk:** a determined attacker can still confirm existence by registering and then
attempting login with a known password only for addresses they control; that yields no
information about the victim's account.

## ADR-0012 — Auth rate limiting fails open when Redis is unavailable

**Status:** ACCEPTED (M3); previously decided in `phase-1-plan.md` §6, now implemented

- Sliding window per key, evaluated by a Lua script so the count and the append are atomic.
  A pipeline would let two concurrent requests both see a count below the limit.
- Keys: peer IP for register/login/refresh, plus `SHA-256(email)` for login. Limits are
  configuration, not constants.
- **On Redis failure the request is allowed and `rate_limit_unavailable` is logged at
  WARNING.** This is availability over strictness: a Redis outage must not lock every user
  out of logging in.
- The consequence is stated plainly: while Redis is down, login throttling is absent, so
  online password guessing is bounded only by Argon2 cost and is not metered.

**Would change if:** Redis becomes highly available, or the product decides that failing
closed (429 for everyone) is the better trade during an outage.

**Note on `X-Forwarded-For`:** per-IP limits use the peer address, not the header. The header
is client-controlled until a trusted reverse proxy is configured, so trusting it now would
make the limit trivially bypassable. Revisit with the proxy (M13).

## ADR-0013 — No password recovery in M3

**Status:** ACCEPTED (scope)

`/auth/password-reset` appears in the specification's route list, but M3 does not implement
it: recovery requires an email provider (Q-3, undecided) and a single-use token design that
is not yet approved. No endpoint is shipped rather than shipping one that cannot deliver.

## ADR-0014 — Device enrollment: canonical key as identity, soft revocation

**Status:** ACCEPTED (M4 implementation authorization)

- **Contract status.** `POST /devices/register` is the only device route whose path *and*
  method are recovered from the specification. `GET /devices`, `GET /devices/{device_id}`, and
  `DELETE /devices/{device_id}` are **PROPOSED** engineering decisions: §10.2's method-to-path
  pairing is UNRECOVERED (see `m4-plan.md` §2.3).
- **Key encoding.** `ES256-DER` — base64 of an SPKI DER P-256 public key — is a
  **project-specific contract**, not JOSE ES256. The canonical form is the DER re-serialisation
  of the parsed key, so two encodings of one key cannot both satisfy
  `uq_device_keys_public_key`. Algorithm validation lives in the service layer; a database
  CHECK is deferred until ADR-0004 freezes the algorithm.
- **Identity and idempotency.** The canonical public key is both. An identical retry for an
  active device returns 200 with the same ids; a key owned by another account or by a revoked
  device returns 409 with one message. The unique index, not a prior lookup, adjudicates races;
  the insert runs inside a SAVEPOINT.
- **Cap.** A configurable cap (default 10 active devices) is enforced while holding
  `SELECT ... FOR UPDATE` on the owner row, so concurrent enrollments cannot exceed it. The
  specification defines **no** device limit, so this is documented as an abuse control.
- **Revocation** is soft: `devices.revoked_at`, active keys revoked, device-bound refresh
  tokens revoked, rows preserved, `protection_state` untouched. Since review H1 the owner's
  accepted trusted contacts receive a fixed relationship notice (m7-plan §5.5); M4 originally
  sent none. Status is **derived** from `revoked_at`; no `status` column is added.
- **Storage.** `devices.public_key` stays NULL; `device_keys.public_key` is authoritative.
- **Not implemented, deliberately:** hardware attestation, any hardware-backed claim, key
  rotation (needs proof-of-possession, which is M6), and `managed` enrollment mode.

**Known limitation:** M3 refresh tokens carry `device_id = NULL`, so revoking a device does
not terminate the account session that enrolled it. Device-bound sessions would change the
login contract and are out of M4's scope.

**Would change if:** §10.2 is read off the PDF and contradicts these routes, ADR-0004 freezes
a different algorithm, or attestation becomes a product requirement.

### M4 security review — remediation and dispositions

An independent read-only review raised SEC-M4-01 … SEC-M4-08. Remediated:

- **SEC-M4-01 (redaction):** field-name matching is precise rather than substring-based.
  Exact credential/key names, credential fragments, and credential suffixes are redacted;
  operational fields are not. `public_key` and its representations are now covered, while
  `refresh_tokens_revoked`, `tokens_issued`, `token_count`, and `*_ttl_seconds` survive.
  Nested mappings and lists are scrubbed. Both directions are tested directly against the
  filter, because the previous test only proved that no call site logged a key.
- **SEC-M4-02 (error classification):** a duplicate response now requires SQLSTATE `23505`
  on the expected constraint (`uq_device_keys_public_key`, `uq_users_email`). Any other
  integrity error is re-raised; savepoint behaviour is unchanged and covered by tests.
- **SEC-M4-03 (idempotent identity):** the retry returns the **matched** key id and
  algorithm, and only qualifies while the device **and** the key are unrevoked. Detail still
  reports the newest key; the two questions are deliberately distinct.
- **SEC-M4-06 (documentation):** per-account enrollment limiting, the absence of a per-IP
  enrollment limit, malformed-UUID 422, and unknown-id 404 are recorded in
  `api-contracts.md` §3.2 and `security.md` §3.1 as deliberate current behaviour.

Dispositions of the remaining findings:

| ID | Finding | Disposition |
|---|---|---|
| SEC-M4-04 | Revocation does not take the owner-row lock | **Accepted.** A concurrent enrollment can be refused with a transient `device_limit_reached`; the cap cannot be exceeded because revocations only decrease the count. No deadlock cycle exists: enrollment alone takes the `users` lock, and revocation touches `devices` → `device_keys` → `refresh_tokens` in one order |
| SEC-M4-05 | A known public key can be pre-registered by another account, denying its owner that key | **Accepted for M4**, recorded as a one-shot denial of enrollment with no access or confidentiality impact. Proof of possession belongs to M6; until then clients generate the key immediately before enrolling and treat 409 as "regenerate" |
| SEC-M4-07 | `account_status` enforced on enrollment only | **Resolved (review M1).** `refresh` now refuses any account that is not `active` with `401 invalid_token` and revokes the token family, so a disabled account keeps at most the remaining access-token lifetime. M6 routes already return `403 account_disabled` |
| SEC-M4-08 | `private_key_material` reason unreachable for DER input | **Accepted.** Rejection is structural (`load_der_public_key` refuses private containers), which the review verified; only the reason code/monitoring is imprecise. Improving it is optional and has no security effect |

**Would change if:** M6 adds key rotation or single-key revocation (SEC-M4-03's criteria must be
re-checked then), or device-bound sessions are introduced (the revocation limitation disappears).

## ADR-0015 — M5: policy distribution is a versioned per-device snapshot

**Status:** ACCEPTED (M5 implementation authorization)

- **Route.** `GET /protection/policy` is a **PROPOSED** path (X5); the document's field *names* are
  SPEC §6.4. Value types remain REQUIRES VALIDATION (X6).
- **Selector (Q-24).** Required `?device_id=`. Before M6 there is no device identity on the wire,
  so the account token plus a server-side ownership check is the only honest mechanism.
- **Publication (Q-25).** Internal `PolicyService.publish()` only. No HTTP write route and no
  admin actor model, so nothing would be attributable until M10's audit table.
- **No policy (Q-26).** 404 `policy_not_found`. A policy is never synthesised, because a default
  could be reported to a contact as enforcement the user never configured.
- **`devices.policy_version` (Q-27).** Untouched by M5; M6 writes the version the device reports
  as applied.
- **Domain lists (Q-28).** `custom_allowlist` and `custom_blocklist` must be empty. This resolves
  conflict C8 conservatively: the §6.4 fields exist, but no domain is stored until a privacy
  decision is recorded, so "money-adjacent" data does not arrive by accident.
- **Staleness (Q-29).** The `DEGRADED`-after-tolerance transition belongs to M6's sweep; M5 has
  no worker, no tolerance setting, and no state write.
- **Disabled accounts (Q-30).** 403 `account_disabled` on policy reads, consistent with
  enrollment.
- **Idempotent publication (Q-31).** Identical content does not bump the version. Rollback still
  bumps, because it differs from the *latest* version; versions are never rewritten.
- **Rate limiting (Q-32).** Per account, 60 per 5 minutes, failing open per ADR-0012.
- **Concurrency.** Publication locks the `devices` row `FOR UPDATE`, serialising version
  computation and refusing revoked devices before insert; `uq_protection_policies_device_version`
  is the backstop, classified with the M4 `is_unique_violation` helper and retried at most once.
- **ETag.** Strong and device-scoped (`"<device_id>-v<version>"`), so a validator from another
  device cannot cause a false 304. A 304 is only reachable after authentication, account status,
  ownership, and revocation checks.

**Would change if:** an admin publish surface is approved (needs actor identity and audit), domain
lists are approved (needs a privacy decision), or M6 defines `devices.policy_version` differently.

## ADR-0016 — M6: signed heartbeats, replay identity, and honest protection state

**Status:** ACCEPTED and IMPLEMENTED (M6 implementation authorization)

- **Signature contract (Q-34, Q-35, Q-36, Q-44).** ES256-DER over a versioned, line-oriented
  canonical byte string that includes `network_state`. Timestamps are strictly
  `YYYY-MM-DDTHH:MM:SSZ`; skew is ±120 s. Enums are closed, and `offline_or_unreachable` is
  rejected on the wire because it is server-derived. Bearer auth **and** a valid signature are
  both required.
- **Rate-limit ordering (Q-42).** The per-device quota (20/60 s, `SHA-256(device_id)` key) runs
  after authentication, account status, ownership, and revocation. Ordering it first would let an
  unauthenticated caller spend a victim's budget and manufacture a false
  `OFFLINE_OR_UNREACHABLE`. No coarse IP limiter ships (Q-50).
- **Duplicate identity (Q-43, M6-DB-1).** `devices.last_heartbeat_digest` stores `SHA-256` of the
  accepted canonical bytes, written in the same UPDATE as `last_sequence`. Higher sequence is
  accepted; equal + identical is an idempotent 200 with no write; equal + different is 409
  `sequence_conflict`; lower is 409 `sequence_replayed`; equal with no digest is refused. A
  `heartbeat_receipts` history table was rejected because retention (Q-6) is unresolved and only
  the current sequence needs an idempotent answer.
- **Account status vs protection state (Q-38).** Account status is authorization (403) and never
  an input to the state value. Suspension is never rendered as `DISABLED`; the sweep is
  account-status-agnostic and never overwrites `DISABLED`.
- **Evaluation (Q-37, Q-40).** One evaluator: stale → `OFFLINE_OR_UNREACHABLE`; `PROTECTED`
  without VPN → `DEGRADED`; unknown acknowledged version → `UNVERIFIED`; drift past the 24-hour
  provisional tolerance → `DEGRADED`. Nothing upgrades a state. `network_state` has no effect
  (Q-49).
- **Status route (Q-33).** `GET /protection/status` is in M6, ownership-checked and read-only.
- **Sweep (Q-41).** Bounded batches, database time, `FOR UPDATE SKIP LOCKED`, an advisory lock
  against overlap, and no index migration without query-plan evidence.
- **M5 follow-ups (Q-47, Q-48).** The stored policy is validated before both 200 and 304. Current
  disabled-account refresh/list/revoke behaviour is pinned by tests; the M3 contract is unchanged.
- **Infrastructure honesty (Q-51).** Database unavailability returns **503**
  `service_unavailable`, not a 4xx that would make a client discard a valid heartbeat. Only the
  exception class is logged.

**Residual risks:** rejections are logged but not durably audited until M10; no transition
history until M9; rate limiting fails open during a Redis outage; a device that holds its key may
report any state it likes; sequence exhaustion requires re-enrollment (Q-52). The signature
contract remains REQUIRES VALIDATION on real hardware (ADR-0004).

**Would change if:** Q-46 defines the `adult_content` values (M5 schema only) or Q-49 gives
`network_state` a state effect.

## ADR-0017 — Password reset by emailed one-time code

**Status:** PROPOSED and IMPLEMENTED (go-live milestone 1). Supersedes ADR-0013.

- **Routes.** `POST /auth/password-reset/request {"email"}` always answers **202**
  `{"status": "accepted"}`. `POST /auth/password-reset/confirm {"email", "code",
  "new_password"}` answers **204**, or **400** `invalid_reset_code` with one message for
  every failure (unknown address, wrong, used, expired, or locked code). A new password
  that breaks the length policy answers **422** `invalid_password` and does not spend
  the code.
- **Why a typed code and not a link.** The app is sideloaded and has no deep links, and
  there are no web pages yet (review H5). A code needs neither, and a mail scanner that
  opens links cannot use it.
- **Code.** Eight random digits, valid for 30 minutes, one outstanding per account (a new
  request replaces the old one, and the old email is suppressed if it has not gone).
  Storage keeps `HMAC-SHA256(key, reset_id | code)`, the key derived from `JWT_SECRET`
  with a fixed label, because a plain hash of eight digits is reversible offline.
- **Guessing.** Five wrong tries lock the code. Confirm is also limited per account (10)
  and per IP (20) per 5-minute window; request is limited per account (3) and per IP (10).
- **Delivery.** A `password_reset` outbox row with no event, device, or contact reference.
  The code reaches the worker only in an AES-GCM envelope under the contact-token key,
  bound to the reset row, and the envelope is cleared on send. The worker sends only while
  the code is still live and the account active.
- **Effect.** The new password is saved, the code is marked used, and every refresh token of
  the account is revoked. Access tokens still live up to 15 minutes (ADR-0010). The app
  does not sign in; the person signs in with the new password.
- **Known limit.** Request timing differs slightly between an address with an account
  (one row written, one envelope encrypted) and one without. The response body and
  status are identical, and the per-IP limit bounds probing.

## ADR-0018 — Account deletion

**Status:** PROPOSED and IMPLEMENTED (go-live milestone 1). Closes Q-05 for the MVP.

- **Route.** `POST /auth/account/delete {"password"}` with a bearer token. A POST, not a
  `DELETE` with a body, because Android's `HttpURLConnection` does not reliably send one.
- **Re-authentication.** The current password is required. A wrong one answers **403**
  `password_incorrect`, not 401, so a client does not mistake it for a lost session and
  refresh. Limited to 5 tries per account per window.
- **What goes.** The `users` row is hard-deleted at once. Devices, keys, sessions, policies,
  events, trusted contacts, quotas, pending invitations, and reset codes cascade from it.
  Queued and sent reset emails for the account are deleted too. The address can register
  again.
- **Contacts are told.** In the same transaction, each accepted contact gets one
  `relationship_notice` with reason `account_deleted`, so deletion cannot end
  accountability silently (review H1). Because the owner row is gone by delivery time,
  that row carries the owner's address in its payload until it is sent or dead-lettered;
  settling removes it. This is a product choice: drop the notice to make deletion silent.
- **The phone.** The app clears its session and forgets the local device key and
  enrolment. Protection on the phone keeps running until it is turned off or the app is
  uninstalled; nothing reports from it any more.
- **Not done.** No grace period or undo, no data export, no email confirmation of the
  deletion to the owner, and sent alert rows still hold the contact's address as before
  (the open retention question Q-6).

## Conflict register

| # | Conflict | Parties | Resolution |
|---|---|---|---|
| C1 | ~~Worker is Celery in the specification~~ — **withdrawn in Phase 1** | Spec vs Phase 0 kickoff | Correction X1: the specification names no worker framework. No conflict; ARQ is a free choice (ADR-0002) |
| C2 | Filtering shown as Python in the specification's pipeline sample; enforcement is native | Spec §6.2 vs §4.1 | ADR-0003: shared schema + conformance vectors + native engines |
| C3 | Skills named by `AGENTS.md` §4 (`database-migrations`, `production-audit`, `delivery-gate`) are not available in this environment | AGENTS.md vs environment | Apply the equivalent requirements from `AGENTS.md` §9/§14; do not claim the skills were used |
| C4 | `AGENTS.md` §20 prefers `aictx` context before nontrivial work; `aictx` requires a Git repository | AGENTS.md vs repo state | Git initialized in Phase 0; `aictx init` run because the kickoff requested it and `AGENTS.md` permits init when asked |
| C5 | Kickoff forbids commits; `AGENTS.md` §13 also forbids committing unless asked | Consistent | No commit made |
| C6 | API base URL extracted as `https:api.guardrail.exampleapiv1` | Extraction artifact | **Resolved (X2):** recovered verbatim as `https://api.guardrail.example/api/v1` — `/api/v1` is SPEC. The `.example` domain is not a real host |
| C7 | No license declared | Repo state | Recorded as Q-1; no license invented |

## Phase 1 corrections (X1–X8)

Recorded during Phase 1 planning from a re-extraction of the PDF. Details and evidence in
[`phase-1-plan.md`](phase-1-plan.md) §2. Correcting claims, not adding requirements.

| # | Correction |
|---|---|
| X1 | The specification names no worker framework — the Celery claim was wrong (ADR-0002) |
| X2 | Base URL is `https://api.guardrail.example/api/v1`; `/api/v1` is SPEC |
| X3 | §11 defines **six** tables; `audit_logs` and `refresh_tokens` are additions, not specified |
| X4 | `/devices/register` exists and was missing from the Phase 0 route table |
| X5 | No `/protection/*` or `/notifications/*` path appears in the PDF — those routes are PROPOSED, not inferred from the specification |
| X6 | Policy document values recover as `"block"` strings plus `updated_at`, not booleans (column-scrambled: confirm by eye) |
| X7 | Heartbeat wire values are lowercase (`"protected"`, `"connected"`, `"online"`); uppercase is internal only |
| X8 | `protection_events` has no client-supplied id; idempotency needs the additive `client_event_id` |

Still unread by a human: §10 method↔path pairing, §10.3/§10.5 path lists, the `event_type`
enum, and §12.1–§12.4 requirement text.

## Open questions

| ID | Question | Blocks | Owner |
|---|---|---|---|
| Q-1 | License and distribution terms | Any public release | Product |
| Q-2 | ~~Policy scope: per device or per user~~ — **decided (Phase 1):** per device, materialised from account defaults, explicit overrides visible in responses | — | Closed |
| Q-3 | Invitation delivery channel and email provider | Invitations, notifications, `.env.example` provider vars | Product/Eng |
| Q-4 | Hosting target and API hostname | Infrastructure, TLS, backups | Product |
| Q-5 | Device signing algorithm and canonicalization | Heartbeat/event contract | Eng (validation) |
| Q-6 | Retention windows for events, heartbeats, audit, backups | Schema, cleanup jobs, privacy policy | Product/Legal |
| Q-7 | Minimum Android and iOS versions | Enrollment flows, capability matrix | Product |
| Q-8 | Whether managed (Device Owner/MDM) mode is in MVP scope | Milestone planning | Product |
| Q-9 | ~~Delta or snapshot~~ — **decided (Phase 1):** full snapshot with monotonic per-device version and ETag; no expiry, because expiry would break offline enforcement | — | Closed |
| Q-10 | API route/method table vs the PDF — **partially resolved (Phase 1):** base URL, auth paths, `/devices/register`, and the six accountability paths confirmed; method↔path pairing for §10.2, and all §10.3/§10.5 paths, remain **UNRECOVERED** | Phase 1 endpoints | Eng + human PDF check |
| Q-11 | Whether a hosted offering exists at all | Privacy policy controller section | Product |
| Q-12 | Blocklist candidates and their license review | Phase 2 filtering | Product/Eng |
| Q-13 | ~~§10.2 method→path pairing~~ — **implemented as approved (M4):** `/devices/register` is SPEC; list/detail/revoke are PROPOSED | — | Closed for M4; re-open if the PDF is read and disagrees |
| Q-14 | ~~Device limit~~ — **decided (M4):** no specification limit exists; a configurable abuse cap (default 10 active) is enforced | — | Closed |
| Q-17 | ~~`devices.public_key` mirror or NULL~~ — **decided (M4):** stays NULL; `device_keys` is authoritative | — | Closed |
| Q-24 | ~~Policy device selector~~ — **decided (M5):** required `?device_id=`, ownership-checked; device authentication is M6 | — | Closed |
| Q-25 | ~~Policy publisher~~ — **decided (M5):** internal `PolicyService.publish()` only; no HTTP write route | — | Closed |
| Q-26 | ~~Policy for an enrolled device with no policy~~ — **decided (M5):** 404 `policy_not_found`, never synthesised | — | Closed |
| Q-27 | ~~`devices.policy_version` meaning~~ — **decided (M5):** untouched by M5; M6 records the applied version | — | Closed |
| Q-28 | ~~Domain lists in `policy_json`~~ — **decided (M5):** non-empty allow/block lists rejected and never stored, pending a privacy decision (conflict C8) | — | Closed for M5; reopen with a privacy ruling |
| Q-29 | ~~Stale-policy `DEGRADED` transition~~ — **decided (M5):** deferred to M6's staleness sweep | — | Closed |
| Q-30 | ~~Disabled accounts reading policy~~ — **decided (M5):** 403 `account_disabled`, matching enrollment | — | Closed; SEC-M4-07 refresh behaviour still open |
| Q-31 | ~~Identical policy content~~ — **decided (M5):** no version bump; rollback publishes a new version | — | Closed |
| Q-32 | ~~Policy read rate limit~~ — **decided (M5):** 60 per account per 5 minutes, fail-open per ADR-0012 | — | Closed |
| Q-33–Q-45, Q-47, Q-48 | **Decided (M6)** — see ADR-0016: status route, signed `network_state`, strict timestamps, closed enums, 24 h tolerance, `DISABLED` preservation, transitions deferred to M9, unknown version → `UNVERIFIED`, bounded sweep without an index, 20/min after ownership, digest-based duplicate, dual auth, enrollment PoP deferred, stored-policy validation, disabled-session tests | — | Closed |
| Q-46 | `adult_content` / `adult_ads` allowed values remain **UNRECOVERED** (PDF §6.4 is glyph-encoded). No value is invented; the M5 schema still accepts only `"block"` | Any M5 schema extension | Product + human PDF read |
| Q-49 | Should `network_state = offline` change the evaluated state? **Deferred:** signed telemetry only in M6. A queued offline report is not a protection failure | Nothing in M6 | Product |
| Q-50 | Add a coarse pre-authentication IP limiter for heartbeat? **Deferred:** it is a DoS control, not a fairness control, and cannot replace the per-device limit | Nothing in M6 | Eng/Security |
| Q-51 | ~~Map database unavailability to 503~~ — **decided (M6):** `OperationalError` and pool `TimeoutError` return **503** `service_unavailable`; never 401/403/404/409. Only the exception class is logged | — | Closed |
| Q-52 | ~~Sequence exhaustion~~ — **decided (M6):** positive 64-bit, no wraparound, no reset; recovery requires fresh enrollment | — | Closed |
