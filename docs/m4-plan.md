# Guardrail — M4 Plan: Device Enrollment and Key Registration

**Status:** PLANNING ONLY. Nothing here is implemented. This document proposes work; it does
not perform it. No application code was written, no migration created, no dependency
installed, no endpoint added, and no existing file was modified to produce it.

**Authorization for this document:** "M4 planning and specification review only."

**Source hierarchy:** the PDF (`Guardrail — Core Product & Engineering Specification.pdf`,
v1.0 Draft) wins over this plan; `AGENTS.md` governs process; where this plan and the PDF
disagree, the PDF wins and the disagreement is recorded in `decisions.md` in a later,
authorized change.

**Labels used:** **SPEC** (read from the PDF), **PROPOSED** (engineering design, needs
approval), **REQUIRES APPROVAL** (a decision this document explicitly does not make),
**REQUIRES VALIDATION** (needs physical hardware), **UNRECOVERED** (not recoverable from the
PDF text extraction).

---

## 0. Scope summary

M4 makes a device a first-class, owned entity with a registered signing key. It is the
milestone that lets every later device-scoped feature (policy fetch, heartbeat verification,
event ingest) identify *which* device is calling and *whether the account owns it*.

| In scope (M4) | Out of scope (later) |
|---|---|
| Authenticated enrollment of a device to the calling account | Heartbeat ingest and signature verification of reports (M6) |
| Registration of a P-256 public key with a server-assigned key id | Policy retrieval and versioning (M5) |
| Ownership checks on device routes | Protection events (M7) |
| Device listing and device detail for the owner | Contact invitations (M8) |
| Device revocation, including its key and bound refresh tokens | Notification delivery and workers (M9) |
| Key material validation and canonicalisation | Key rotation endpoint (deferred — see §6) |
| Abuse controls on enrollment | Attestation / hardware-backed verification (not specified — see §7, Q-15) |

**Explicit exclusions carried from the authorization:** no heartbeat processing, no policy
synchronisation, no notifications or workers, no mobile code, no deployment.

---

## 1. Existing implementation assessment

Assessed from the repository at the time of writing, not from memory. Evidence at the end of
this section.

### 1.1 What M1–M3 already provide that M4 must reuse

| Capability | Location | How M4 uses it |
|---|---|---|
| Fail-closed configuration | `app/config.py` | New enrolment settings go here, with validation, never as constants |
| Async engine/session factory on `app.state` | `app/database.py`, `app/main.py` | Reuse the request-scoped `get_session` dependency |
| Bearer authentication producing a `UUID` user id | `app/dependencies.py::get_current_user` | The **only** source of `user_id` for enrolment |
| Stable error envelope + generic messages | `app/errors.py` | New codes (`device_not_found`, `key_already_registered`, …) join this taxonomy |
| Atomic single-winner writes | `app/repositories/refresh_tokens.py` | Same pattern for the ownership/duplicate race in §5.4 |
| Unique-violation-to-"nothing happened" handling via savepoint | `app/repositories/users.py` | Reused for `device_keys.public_key` collisions |
| Redis sliding-window limiter | `app/security/rate_limit.py` | Enrolment limit keyed by hashed user id |
| Central log redaction | `app/logging.py` | Must be checked to cover `public_key`/key material decisions (§7, A9) |
| Layering: route → service → repository → model | whole backend | M4 follows it; no SQL or business rules in routes |

### 1.2 Schema already present (from M2 — no change proposed)

`devices` (14 columns): `id`, `user_id` FK→`users` `ON DELETE CASCADE`, `device_name`,
`platform` (CHECK `android|ios`), `os_version`, `app_version`, `enrollment_mode`,
`public_key` (TEXT, nullable, unused so far), `protection_state` (CHECK five states, default
`UNVERIFIED`), `policy_version` (default `0`), `last_heartbeat_at`, `last_sequence` (default
`0`), `revoked_at`, `created_at`, `updated_at`. Index `ix_devices_user_id`.

`device_keys`: `key_id` UUID PK, `device_id` FK→`devices` `ON DELETE CASCADE`, `algorithm`
(default `ES256-DER`), `public_key` TEXT **UNIQUE**, `created_at`, `not_before`, `not_after`,
`revoked_at`. Index `ix_device_keys_device_id`.

`refresh_tokens.device_id` FK→`devices` `ON DELETE SET NULL` exists and is currently always
`NULL` (M3 does not bind sessions to devices).

### 1.3 Gaps that matter for M4

1. **Nothing writes `devices` or `device_keys` yet.** Both tables exist and are empty by
   construction; there is no service, repository, schema, or route.
2. **`devices.public_key` duplicates `device_keys.public_key`.** The specification has a
   single column (§11.2); M2 kept it for layout fidelity and made `device_keys`
   authoritative. M4 must decide, explicitly, whether to mirror or leave it `NULL` (Q-17).
   Mirroring by default would create two writable truths and a drift test nobody asked for.
3. **`device_keys.algorithm` has no database constraint.** It is a free `VARCHAR(16)` with a
   server default. M4 can only enforce the allowed set in the service layer unless a CHECK is
   approved (Q-16). An unconstrained algorithm string is exactly how an `RSA`/`Ed25519` key
   slips in later "because the column allowed it".
4. **No enrollment state column exists.** Enrollment status must be *derived*
   (`revoked_at IS NULL` ⇒ active), not stored — see §6.2. `enrollment_mode` is a mode
   (`consumer`/`managed`), not a state; conflating the two is a common modelling error.
5. **No device limit is expressible.** Nothing in the schema or configuration bounds how many
   devices one account may enrol (§7, Q-14).
6. **Documentation/model mismatch found while reading:** `docs/architecture.md` §5 lists
   `devices.last_seen_at`; the model and migration have `last_heartbeat_at`. The plan
   proceeds on the model, and proposes the doc correction for a later authorized change.
7. **M3 sessions are not device-bound**, so "revoke the device and its sessions" can only
   revoke tokens whose `device_id` is set — currently none. Stated as a limitation, not
   quietly implemented by changing the login contract.

### 1.4 Evidence for this assessment

```text
Shipped route surface (OpenAPI):  /api/v1/auth/{login,logout,refresh,register}, /healthz
  → no device route exists; M4 is genuinely greenfield above the schema
uv run alembic check            → "No new upgrade operations detected."   (exit 0)
uv run pytest                   → 86 passed                              (exit 0)
```

Both tables were confirmed present in `d9bf0c2d5a26_initial_schema.py`, including
`uq_device_keys_public_key` and the two `ON DELETE` behaviours above.

---

## 2. Original specification references

### 2.1 What the PDF actually establishes

| Requirement | Evidence | Confidence |
|---|---|---|
| Device paths exist: `/devices`, `/devices/{device_id}`, `/devices/register` | §10.2 route block recovered in Phase 1 (correction X4) | **SPEC** for the paths |
| `POST /devices/register` specifically | The only method↔path pairing that is unambiguous in the extracted block | **SPEC** |
| Methods present in the block: `POST`, `GET`, `GET`, `DELETE` | Merged code block; four methods, four path tokens | **SPEC for the methods, not their pairing** |
| `devices` columns | §11.2, recovered: `id, user_id, platform, app_version, os_version, device_name, enrollment_mode, public_key, protection_state, policy_version, last_heartbeat_at, revoked_at, created_at, updated_at` | **SPEC** (names), table layout scrambled |
| Device credential is device-bound; private key never leaves the device | §12.2/§12.3 prose ("device-bound credentials", "signed heartbeats") | **SPEC** (meaning), §12.2 text not fully read by a human |
| "Avoid unnecessary hardware identifiers" | §10.2 device paragraph | **SPEC** — and directly constrains §7 |
| Algorithm and signature encoding | **Not fixed by the PDF** | ADR-0004, REQUIRES VALIDATION |
| Attestation / hardware-backed key proof | **Zero matches** for `attest`, `hardware`, `keystore`, `enclave`, `nonce` in 21,911 extracted segments | **Not specified** |
| Device limit per account | **Zero matches** for `device limit`, `maximum`, `at most`, `per user`, `per account` in the same corpus | **Not specified** |

### 2.2 What remains UNRECOVERED and therefore cannot be treated as a contract

1. **Method↔path pairing for §10.2.** We know four methods and four paths; we do not know
   which is which. `POST /devices/register` is adopted because it is unambiguous.
2. **The device list route's status.** `GET /devices` is the natural reading and is what
   `docs/api-contracts.md` marks PROPOSED, but the pairing is not proven.
3. **The revoke route's exact shape.** `DELETE /devices/{device_id}` is the natural reading.
   A dedicated `/devices/{id}/revoke` path does not appear in the text.
4. **Whether the specification distinguishes "delete" from "revoke".** The `devices` table has
   `revoked_at` and no deletion semantics, which is why §6.3 chooses soft revocation. This is
   an inference from the schema, and is labelled as one.
5. **§12.1–§12.4 requirement text.** Headings recovered (Authentication Security, Data
   Protection, Authorization, API Security); the requirement sentences under them have not
   been read by a human.

### 2.3 Positional evidence from the extraction (new in this plan)

Re-reading the positioned segments rather than the flattened text adds one fact and one
non-fact:

| Segment on page 18 | Vertical position |
|---|---|
| `/devices`, `/devices/{device_id}` | y = 28.8 |
| `/devices/register` | y = 36.0 (its own row) |
| `/devices/{device_id}` (second occurrence) | y = 50.4 |
| `POST`, `DELETE` | recovered, but with no usable coordinates |

This is **consistent with** — and only with — the following reading: `register` occupies a row
of its own (a `POST`), while the two `{device_id}` rows are the detail and revoke calls
(`GET`, `DELETE`). It is **not proof**: the method tokens lost their positions, so which of the
two `{device_id}` rows is `GET` and which is `DELETE` remains unknown, and `GET /devices`
(list) still has no confirmed method.

The reading above is therefore recorded as PROPOSED, with `POST /devices/register` remaining
the only SPEC-anchored pairing.

**Consequence for M4:** implement `/devices/register` as the SPEC-anchored route, and treat
`GET /devices`, `GET /devices/{device_id}`, `DELETE /devices/{device_id}` as PROPOSED. A
correction later must be a route-table edit, which is why no service may depend on a route
string (M3 already honors this: services take `client_ip`, not paths).

---

## 3. Proposed API contracts

All routes sit under the SPEC prefix `/api/v1` and require
`Authorization: Bearer <access token>`. Error bodies use the M3 envelope
`{"error": {"code", "message"}}`; no error reveals another account's data.

### 3.1 Enrol a device — **SPEC path**, method confirmed

```
POST /api/v1/devices/register
```

```json
{
  "device_name": "Pixel 8",
  "platform": "android",
  "os_version": "15",
  "app_version": "1.0.0",
  "enrollment_mode": "consumer",
  "algorithm": "ES256-DER",
  "public_key": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE..."
}
```

| Field | Rules |
|---|---|
| `device_name` | 1–100 chars after strip; control characters rejected; user-visible, not an identifier |
| `platform` | Exactly `android` or `ios` (matches the DB CHECK) |
| `os_version`, `app_version` | 1–50 chars, informational only |
| `enrollment_mode` | Optional; `consumer` \| `managed`. **PROPOSED**, Q-16. No DB constraint proposed |
| `algorithm` | Must be `ES256-DER`. `ES256` (JOSE raw `r‖s`) is **rejected** — see §6.4 |
| `public_key` | Base64 of an SPKI **DER** P-256 public key; ≤ 2 KB decoded; canonicalised on ingest (§6.4) |

Response `201 Created` (new) or `200 OK` (identical retry, same key, same account):

```json
{
  "device_id": "0f0c…",
  "key_id": "8a3d…",
  "algorithm": "ES256-DER",
  "status": "active",
  "protection_state": "UNVERIFIED",
  "enrolled_at": "2026-11-07T12:00:00Z"
}
```

**No tokens are returned.** Enrollment does not mint or rotate credentials; the caller already
holds a valid access token. Returning a new session here would silently widen M3's contract.

### 3.2 List the caller's devices — **PROPOSED**

```
GET /api/v1/devices
→ 200 {"devices": [{"device_id", "device_name", "platform", "status", "protection_state",
                    "enrolled_at", "last_heartbeat_at", "revoked_at"}]}
```

Only `user_id == caller`. No public keys in the list (nothing needs them client-side, and
minimising response surface is free). Pagination is deferred: the collection is bounded by the
enrolment limit (§3.5).

### 3.3 Device detail — **PROPOSED**

```
GET /api/v1/devices/{device_id}
→ 200 {…same fields, plus "key_id", "algorithm", "policy_version"}
→ 404 device_not_found   (unknown id AND another account's id — identical response)
```

### 3.4 Revoke a device — **PROPOSED**

```
DELETE /api/v1/devices/{device_id}
→ 204 (idempotent: revoking an already-revoked device is still 204)
→ 404 device_not_found
```

Soft revocation only: rows are retained (§6.3). The response is 204 with no body so a caller
cannot distinguish "just revoked" from "was already revoked".

### 3.5 Status codes and error codes

| Code | HTTP | When | Message (client-visible, deliberately generic) |
|---|---|---|---|
| `invalid_public_key` | 422 | Undecodable, wrong curve, private key submitted, wrong length | "The device key is not acceptable." |
| `unsupported_algorithm` | 422 | Anything except `ES256-DER` | "The device key algorithm is not supported." |
| `key_already_registered` | 409 | Key bound to another account, or to a revoked device | "This device key cannot be registered." |
| `device_limit_reached` | 409 | Only if Q-14 approves a cap | "This account cannot add another device." |
| `device_not_found` | 404 | Unknown id, foreign id, or malformed id | "Device not found." |
| `rate_limited` | 429 | Enrollment limiter | Reuses M3's `Retry-After` behaviour |
| `invalid_token` | 401 | Missing/expired/forged access token | Reuses M3's dependency unchanged |

**Why 409 for `key_already_registered` and not 403:** the caller must know the key was
refused, but must not learn *whose* it is. The message is identical for "another account" and
"a revoked device of yours", so it does not disclose state either.

### 3.6 Authorization rules

1. `user_id` comes **only** from the access token's `sub` (M3 `get_current_user`). A `user_id`
   in the body is rejected by `extra="forbid"`, not ignored.
2. Every device route resolves ownership in SQL: `WHERE devices.id = :id AND devices.user_id = :caller`.
3. Foreign device ⇒ **404**, never 403 — 403 confirms existence (consistent with the plan's
   §6 authorization decision and M3's no-enumeration stance).
4. Enrollment is the only M4 route that creates rows; it cannot create a row owned by anyone
   but the caller.

### 3.7 Proposed configuration additions (not implemented)

```text
MAX_DEVICES_PER_ACCOUNT=10            # REQUIRES APPROVAL (Q-14); abuse control, not a product limit
DEVICE_ENROLL_LIMIT_PER_ACCOUNT=10    # per window, reuses AUTH_RATE_LIMIT_WINDOW_SECONDS
DEVICE_KEY_MAX_BYTES=2048             # hard bound on submitted key material
```

---

## 4. Database changes

### 4.1 Required: **none**

Every column M4 needs already exists, and the constraint that makes enrollment correct —
`UNIQUE (device_keys.public_key)` — is already in `d9bf0c2d5a26_initial_schema.py`. No
migration is proposed, and none was created.

This is a deliberate conclusion, not an oversight: the M2 schema was built with rotation in
mind, so a key table with `key_id`, `not_before`, `not_after`, `revoked_at` already supports
the whole M4 lifecycle without ALTERs.

### 4.2 Optional changes, each requiring separate approval

| # | Change | Why it might be wanted | Why it is not proposed now |
|---|---|---|---|
| D1 | `CHECK (algorithm IN ('ES256-DER'))` on `device_keys` | Defence in depth against a future service bug writing `RSA` | Adds a migration for a one-value set that ADR-0004 may reopen after hardware validation; service-level validation suffices for M4 (Q-16) |
| D2 | `devices.enrollment_nonce` / `enrolled_at` | Server-side idempotency for retries | The unique public key already provides a natural idempotency anchor (§5.4) |
| D3 | `devices.status` column | Explicit lifecycle | Derivable from `revoked_at`; a second truth invites drift (§6.2) |
| D4 | `device_keys.replaced_by` | Rotation audit chain | Rotation is deferred (§6.5); the column would be unused |
| D5 | Backfill `devices.public_key` from the active key | Specification-shaped single column | Duplicate truth (Q-17); M2 already documents `device_keys` as authoritative |

**Rule for implementation:** if the approved design later needs D1–D5, it arrives as its own
migration with a stated reason — never folded silently into M4.

### 4.3 What M4 must not do to the database

- No deletion of device rows on revocation (destroys the history M6/M7 need).
- No `ON DELETE CASCADE` change: device deletion cascades keys already; revocation does not
  delete.
- No new enum types (the M2 convention is `VARCHAR` + `CHECK`).

---

## 5. Enrollment sequence

### 5.1 Happy path

```
Client (device)                              Backend
     │ keypair generated in Keystore/Keychain
     │ private key non-exportable, never sent
     │
     │ POST /devices/register + Bearer <access>  ─────────────►
     │   {device_name, platform, os_version, app_version,
     │    enrollment_mode, algorithm, public_key(SPKI DER)}
     │                                           1. authenticate (M3 dependency) → user_id
     │                                           2. rate-limit: enrol:account:<sha256(user_id)>
     │                                           3. validate + canonicalise key (§6.4)
     │                                           4. BEGIN
     │                                           5. INSERT devices(user_id, …, UNVERIFIED)
     │                                           6. INSERT device_keys(device_id, key, ES256-DER)
     │                                           7. flush → unique violation? resolve (§5.4)
     │                                           8. COMMIT
     │ ◄────────────────────────────────────────  201 {device_id, key_id, status, …}
     │ persist device_id + key_id locally
```

### 5.2 Client obligations (referenced by the contract, not implemented here)

1. Generate the keypair **before** the request and persist `device_id`/`key_id` on success.
2. Never send, log, or back up the private key.
3. Treat `device_id`/`key_id` as identity: losing them without the key means re-enrolment.

### 5.3 Transaction boundary and ordering

- Steps 5–6 are **one transaction**: a device without a key is unusable and must never be
  observable.
- The device row is inserted first because the key needs `device_id`; the FK is satisfied
  within the same transaction.
- The response is only produced after `COMMIT`, so a client never receives ids that the
  database rolled back.
- Rate limiting is checked **before** any write, and after authentication, so unauthenticated
  traffic cannot consume an account's enrolment budget.

### 5.4 Duplicate and concurrent enrollment

The key is the **identity anchor and the idempotency anchor**. Resolution after a unique
violation on `device_keys.public_key`:

| Situation | Detected by | Response |
|---|---|---|
| Retry of the same request (same key, same account, device active) | violation → look up key → `user_id` matches, `revoked_at IS NULL` | **200** with the existing `device_id`/`key_id` |
| Same key, another account | violation → key's `user_id` differs | **409** `key_already_registered` |
| Same key, previously revoked | violation → key's device is revoked | **409** `key_already_registered` (no resurrection) |
| Same account, different key, same `device_name` | no violation | **201** — a second device; names are labels, not identifiers |
| Two concurrent identical requests | one commits, the other hits the unique index | one **201**, one **200**, same `device_id` |
| Two concurrent requests, same key, different accounts | unique index serialises them | one **201**, one **409** |

Implementation shape: a `SAVEPOINT` around the inserts (the M3 `UserRepository.create`
pattern) so the violation does not poison the outer transaction, then a scoped lookup. The
lookup must be `WHERE token-ish key = :key AND user_id = :caller` combined with a second
`WHERE public_key = :key` to distinguish "mine" from "someone else's" — the second query
returns only a boolean to the caller.

### 5.5 Failure and edge cases

| Case | Behaviour |
|---|---|
| Access token expires mid-flow | 401; client refreshes and retries; retry is safe (200 path) |
| Key generated but enrollment never completes | Orphan keystore key on the device; harmless, and re-enrolment with a fresh key is allowed |
| Client retries with a *new* key | Two devices exist. Residual risk stated in §7 (A6); the contract tells clients to persist first |
| Response lost after `COMMIT` | Retry returns 200 with the same ids — this is why idempotency matters |
| `disabled` account | **REQUIRES APPROVAL** (Q-22): proposal is 401-equivalent refusal, reusing M3's generic login failure stance |
| Account deleted mid-flow | `ON DELETE CASCADE` removes devices/keys |

---

## 6. Key lifecycle

### 6.1 States

```
   generated (client, in keystore)
        │ register (authenticated owner)
        ▼
     active ──────────────► revoked        (owner revokes device; key is burned)
        │
        └── (rotation, deferred to M6) ──► superseded
```

### 6.2 Enrollment state is derived, never stored

| Derived status | Condition |
|---|---|
| `active` | `devices.revoked_at IS NULL` |
| `revoked` | `devices.revoked_at IS NOT NULL` |

Rationale: the specification's `devices` table has `revoked_at` and no status column. Adding
`status` would create a second truth that can disagree with the timestamp — the class of bug
that makes a revoked device look active. `enrollment_mode` is a *mode*, not a state, and is
never used for lifecycle decisions.

### 6.3 Revocation semantics

On `DELETE /devices/{device_id}` (owner only, in **one transaction**):

1. `devices.revoked_at = now()`.
2. `device_keys.revoked_at = now()` for keys of that device with `revoked_at IS NULL`.
3. `refresh_tokens.revoked_at = now()` where `device_id = :device` and not already revoked
   (currently a no-op because M3 does not bind sessions — see §10.3).
4. **No** protection-state rewrite and **no** alert generated.

Effects on later milestones (contract, not implementation):

- **M5:** a revoked device gets no policy. Response: 404, not a stale policy.
- **M6:** the verifier rejects any key with `revoked_at IS NOT NULL`, so heartbeats from a
  revoked device are refused before state evaluation; the replay gate is not even consulted.
- **M7:** events from a revoked device are refused.
- **M9:** no notifications are queued *because of* the revocation itself.
- **Read paths:** a revoked device must never be presented as `PROTECTED`, whatever its last
  stored `protection_state` says. The API returns `status: "revoked"`; UI copy must not claim
  protection.

**Why soft revocation:** deletion would destroy the evidence that a device existed, break
`protection_events` idempotency history (`ON DELETE CASCADE` would take events with it), and
make "when was it removed?" unanswerable. The specification's `revoked_at` column supports
this reading; the alternative is recorded as an inference (Q-18).

### 6.4 Key validation and canonicalisation (M4's core security code)

Accepted: **one** algorithm, `ES256-DER` — ECDSA over NIST P-256 (secp256r1), SPKI DER,
base64 (standard alphabet, no whitespace).

Validation order, all server-side, all before any write:

1. Length bound (`≤ DEVICE_KEY_MAX_BYTES` decoded) — prevents parser abuse.
2. Reject anything containing `PRIVATE KEY`/`BEGIN` markers outright: a client must never send
   private material, and if one does, it is refused without being echoed or logged.
3. Base64 decode strictly (padding tolerated, URL-safe alphabet rejected).
4. `load_der_public_key` — rejects malformed DER.
5. Type check: must be `EllipticCurvePublicKey`; RSA, Ed25519, Ed448, DSA, X25519 are refused
   with `unsupported_algorithm`, not a 500.
6. Curve check: `key.curve.name == "secp256r1"`. A P-384 or secp256k1 key is refused.
7. **Canonicalise:** re-serialise the parsed key to SPKI DER and base64 that. Storing the
   caller's bytes verbatim would let two encodings of the *same* key evade
   `uq_device_keys_public_key` — which is the one constraint preventing key substitution.

**Explicit non-goal:** M4 does not verify any *signature*. It parses and stores a public key.
Signature verification over the `guardrail-signature-v1` byte string is M6, behind a
`DeviceSignatureVerifier` abstraction (ADR-0004), so the scheme can change in one module.

### 6.5 Rotation: designed now, implemented later

A rotation endpoint (`POST /devices/{device_id}/keys`, PROPOSED) is **not** part of M4, for a
security reason rather than a scheduling one: safe rotation must prove possession of the
*current* private key (a signature over the new key, or over a server nonce). Without that
proof, a stolen access token alone could rebind a device to an attacker-controlled key and
receive the owner's policy and alerts while the real device keeps working. Proof-of-possession
is exactly the M6 verifier.

M4 therefore ships: one active key per device, set at enrollment. The schema already permits
many keys per device, so rotation needs no migration — only the verifier.

### 6.6 Revoked keys are burned

A revoked key never returns to `active`. Re-enrolling the same physical device after revocation
requires a **new** keypair (new row, new `device_id`). This is intentional: if revocation was
triggered because a key leaked, accepting it again would undo the containment.

---

## 7. Security threat analysis

Scope: the enrollment surface M4 creates. M3's known residuals (15-minute access-token
validity, no access-token revocation list, rate limiting failing open during a Redis outage)
are inherited and not re-litigated here.

| # | Threat | Vector | Mitigation in M4 | Residual | Test |
|---|---|---|---|---|---|
| A1 | Cross-account device access | Caller passes another account's `device_id` | Ownership resolved in SQL from the token; foreign id ⇒ 404 | None known | `test_cross_account_device_is_404` |
| A2 | Public-key substitution | Attacker registers victim's key, or rebinds a device to their key | Global `UNIQUE(public_key)`; canonicalisation closes encoding bypass; 409 without disclosure | Attacker can register *their own* device on their own account — expected | `test_key_cannot_be_registered_twice`, `test_encoding_variant_of_same_key_is_rejected` |
| A3 | Unauthorized key replacement | Stolen access token overwrites the device key | No update/replace path exists in M4; rotation requires proof-of-possession (deferred to M6) | A stolen token can still enrol a *new* device (A5) | `test_no_key_replacement_route` |
| A4 | Replay / duplicate enrollment | Retry after a lost response | Key-as-idempotency-anchor ⇒ 200 with identical ids | None for identical retries | `test_identical_retry_is_idempotent` |
| A5 | Stolen access token enrols an attacker device | Token theft (M3 residual) | Enrollment rate limit; device list is visible to the owner; revocation is immediate | A stolen token can enrol until it expires (≤15 min) or is revoked by logout | `test_enrollment_requires_valid_token` |
| A6 | Orphan duplicate after client-side key regeneration | Client retries with a fresh key | Contract requires persisting ids before retry; list + revoke lets the owner clean up | Two device rows; no data exposure | documented, not asserted |
| A7 | Revoked device resurrection | Re-enrolling a burned key | Unique key + revoked-device check ⇒ 409 | A new keypair creates a new device — correct behaviour | `test_revoked_key_cannot_reregister` |
| A8 | Timestamp/expiry confusion on state | Client caches a 201 across token expiry | Enrollment requires a live token on every attempt | — | `test_expired_token_cannot_enroll` |
| A9 | Key material leaked into logs or errors | Debug logging of request bodies; validation error echoing input | Central redaction (M3) extended conceptually to `public_key`; validation handler already returns field names only | `public_key` is public by design; the *private* key must never arrive, and is rejected without echo | `test_private_key_in_request_is_refused_without_echo` |
| A10 | Parser abuse / DoS | 10 MB key blob, nested DER, fuzz | Size bound before parsing; `cryptography` rejects malformed DER; 422 | CPU bounded per request; also rate limited | `test_oversized_key_is_rejected` |
| A11 | Algorithm confusion | Client sends RSA/Ed25519/P-384, or JOSE `ES256` raw signature format | Allowlist `ES256-DER`; curve check; explicit rejection of raw-format expectations | — | `test_wrong_curve_rejected`, `test_rsa_key_rejected` |
| A12 | TOCTOU on duplicate key | Two requests pass a pre-check, then both insert | No pre-check: rely on the unique index inside a savepoint | — | `test_concurrent_same_key_one_wins` |
| A13 | Device identity used as authorization | Client sends `device_id` and expects it to grant access | `device_id` is never an authorization input in M4; ownership always comes from the token (ADR-0004/§12.3: "device identity alone never authorizes") | — | `test_device_id_alone_grants_nothing` |
| A14 | Hardware-backed claim that is not true | UI or docs imply attestation | M4 stores no attestation and makes no claim; `algorithm` only | Product may later demand attestation (Q-15) | `test_response_makes_no_hardware_claim` |
| A15 | Unbounded device growth | Compromised token enrols thousands | Configurable cap (Q-14) + rate limit | Cap value is a product decision | `test_device_limit_when_enabled` |

### 7.1 Ordering that matters

Validation → authorization → write, in that order, so an unauthenticated or invalid request
never reaches the database, and a rate-limited request never consumes an insert.

### 7.2 What M4 explicitly does not defend against

- A device whose keystore is compromised (out of scope per `threat-model.md` §5).
- An attacker who has fully taken over an account (they can enrol; that is account takeover).
- Forged heartbeats — M4 has no verifier yet, so until M6 lands, nothing consumes these keys.

---

## 8. Test plan

Real PostgreSQL for everything transactional; real Redis for the limiter; no live third-party
services. Tests are written before implementation (RED → GREEN), as in M3.

### 8.1 Unit — key handling (`tests/unit/test_device_keys.py`)

| Test | Asserts |
|---|---|
| `test_valid_p256_spki_is_accepted` | A software-generated P-256 SPKI round-trips |
| `test_canonicalisation_is_stable` | Same key, two encodings → identical stored base64 |
| `test_rsa_key_rejected` | 422 `unsupported_algorithm` |
| `test_ed25519_key_rejected` | Refused (not assumed available — ADR-0004) |
| `test_p384_key_rejected` | Curve allowlist, not "any EC" |
| `test_malformed_base64_rejected` | 422, no exception leak |
| `test_private_key_material_rejected` | PEM private key refused and **not** echoed |
| `test_oversized_key_rejected` | Bound enforced before parse |
| `test_jose_raw_signature_algorithm_rejected` | `ES256` ≠ `ES256-DER` |

### 8.2 Integration — enrollment (`tests/integration/test_devices.py`)

| Test | Asserts |
|---|---|
| `test_enrollment_creates_device_and_key` | 201; one `devices` row (`UNVERIFIED`), one `device_keys` row; `devices.public_key` NULL per Q-17 |
| `test_enrollment_returns_server_assigned_ids` | `device_id`/`key_id` are UUIDs, stable on retry |
| `test_identical_retry_is_idempotent` | Second request → 200, same ids, still one row |
| `test_same_account_two_keys_two_devices` | 201 twice; names are labels |
| `test_key_already_registered_other_account` | 409, generic message, no disclosure |
| `test_list_returns_only_own_devices` | Two accounts, one device each |
| `test_device_detail_scoped_to_owner` | Own → 200; other → 404 |
| `test_revoke_sets_timestamps_atomically` | `devices.revoked_at` and key `revoked_at` in one commit |
| `test_revoke_is_idempotent` | 204 twice |
| `test_revoked_device_still_listed_as_revoked` | Soft revocation, `status: "revoked"` |
| `test_revocation_does_not_change_protection_state` | Stored state untouched; API reports revoked |

### 8.3 Security (`tests/security/test_device_ownership.py`)

| Test | Asserts |
|---|---|
| `test_enrollment_requires_access_token` | 401 without header |
| `test_expired_token_cannot_enroll` | 401 |
| `test_body_user_id_is_rejected` | `extra="forbid"` ⇒ 422, cannot self-assign ownership |
| `test_cross_account_device_is_404` | Read and revoke, both 404 (never 403) |
| `test_device_id_alone_grants_nothing` | `device_id` in the body/query changes nothing |
| `test_revoked_key_cannot_reregister` | 409 for the same account |
| `test_key_cannot_be_registered_twice` | Across accounts |
| `test_encoding_variant_of_same_key_is_rejected` | Canonicalisation + unique index |
| `test_private_key_in_request_is_refused_without_echo` | No key material in the response or logs |
| `test_concurrent_same_key_one_wins` | `asyncio.gather`: 201+200 (same account) / 201+409 (different accounts) |
| `test_enrollment_rate_limited` | 429 + `Retry-After` (skips loudly if Redis is absent) |
| `test_response_makes_no_hardware_claim` | No `hardware_backed`/`attested` fields |

### 8.4 Contract (`tests/contract/test_device_contract.py`)

- Response keys and types are exactly the documented set; unknown request fields rejected.
- `409` bodies use the same envelope as M3 (`error.code`, `error.message`).
- `DELETE` returns 204 with an empty body.
- Error codes are stable strings, not sentences.

### 8.5 Regression guard

- `test_only_m3_routes_exist` in `tests/test_health.py` must be **updated, not deleted**: it
  should permit `/api/v1/devices/*` and still forbid `/api/v1/protection`,
  `/api/v1/accountability`, `/api/v1/notifications`. This is the one existing test that M4 is
  allowed to change, and the change is disclosed in the report.

### 8.6 Deliberately not tested on this machine

Anything requiring a keystore (see §9). Simulating a "hardware-backed" flag in a test would be
testing the mock, not the platform.

---

## 9. Physical-device validation requirements

### 9.1 Verifiable on this development machine (macOS, Python 3.12, Postgres 16, Redis)

| Capability | Method |
|---|---|
| SPKI DER parse/serialise, curve and type checks | `cryptography` with software-generated P-256 keys |
| Signature **format** expectations (DER vs JOSE raw) | Generate both in Python; assert only DER is accepted |
| Canonicalisation and unique-key enforcement | Two encodings of one key against real Postgres |
| Duplicate/concurrent enrollment, revocation, ownership matrix | Real Postgres + `asyncio.gather`, as in M3 |
| Rate limiting | Real Redis, as in M3 |
| Cross-verification harness | Python-signed vectors that a device would later be asked to reproduce |

### 9.2 Requires physical Android and/or iOS hardware — **REQUIRES VALIDATION**

| # | Question | Why it cannot be assumed |
|---|---|---|
| H1 | Does Android Keystore generate EC P-256 keys on the minimum supported API level? | `KeyPairGenerator("EC")` + `secp256r1` availability varies by API level and OEM |
| H2 | Is the key actually hardware-backed, and does the app get a truthful signal? | TEE/StrongBox presence is device-dependent; `KeyInfo.isInsideSecureHardware` is deprecated/changed across versions |
| H3 | Does `Signature("SHA256withECDSA")` emit **DER**? | It should; a JOSE-style contract would require conversion. Must be observed, not assumed |
| H4 | Does Apple Keychain/Secure Enclave create P-256 keys, and which devices lack SEP? | Simulator has no SEP; fallback behaviour must be demonstrated |
| H5 | Does `SecKeyCreateSignature(.ecdsaSignatureMessageX962SHA256)` output match Python `cryptography` verification? | Cross-platform interop is exactly what ADR-0004 defers |
| H6 | What happens to keys after biometric enrolment changes? | Auth-bound keys can be invalidated; M4's contract assumes non-exportable, not auth-bound |
| H7 | Does the platform report a reliable "non-exportable" guarantee? | Marketing claims are not evidence |
| H8 | Attestation (Play Integrity, App Attest/DeviceCheck) — is it available at all? | Not in the specification; zero PDF matches (Q-15) |

### 9.3 What this means for M4 acceptance

M4 can be **fully verified as a backend contract** on this machine: keys it accepts are
genuinely valid P-256 SPKI keys, and its rejection rules are enforced. What it cannot verify is
that a real device produces keys and signatures in exactly this form. Consequently:

- The signature/encoding contract stays **REQUIRES VALIDATION** (ADR-0004) after M4.
- No user-facing or investor-facing statement may claim "hardware-backed" enforcement.
- M6 (heartbeat verification) must not be declared correct on this machine alone.

### 9.4 Vectors to freeze when hardware is available

Fixed, checked-in vectors (not secrets): the `guardrail-signature-v1` byte string, the DER
signature, the SPKI public key, and the expected verification result — one per platform, one
per OS version band. Until those exist, the format is a proposal, not a standard.

---

## 10. Dependencies and milestone boundaries

### 10.1 Dependencies

| Dependency | Status |
|---|---|
| `cryptography` | **Already approved and installed** (M1); used for ASN.1/SPKI parsing only |
| `sqlalchemy[asyncio]`, `psycopg`, `redis` | Already approved and installed |
| Attestation SDK/library | **None proposed** — nothing in the specification asks for it (Q-15) |
| New dependencies for M4 | **None** |

If implementation reveals a genuine need (for example a canonicalisation helper), it arrives as
a separate approval request, not a silent `uv add`.

### 10.2 Boundaries

| Milestone | Relationship to M4 |
|---|---|
| M3 | **Hard dependency.** M4 uses `get_current_user`, the error envelope, the limiter, and the service/repository pattern unchanged |
| M4 | Devices + keys + ownership + revocation. No cryptographic verification |
| M5 | Needs M4's `device_id` to scope policy; must refuse revoked devices |
| M6 | Needs M4's `key_id` and stored SPKI; adds the verifier, the nonce/skew rules, and rotation with proof-of-possession |
| M7 | Needs M4's ownership checks and device scoping |
| M9 | Needs M4's revocation to stop delivery |
| M10 | Should audit enrollment and revocation; M4 logs them only |

### 10.3 Contract gaps M4 leaves open deliberately

1. **Sessions are not device-bound.** M3 issues refresh tokens with `device_id = NULL`, so
   revocation cannot yet kill a specific device's session. Binding requires a login-contract
   change (client sends `device_id`) — a decision for M6/M9, not a silent M4 change.
2. **Access tokens are not revoked on device revocation**; they expire in ≤15 minutes (M3
   residual). Revocation is effective for *future* authenticated device requests only once
   those routes exist.
3. **`devices.public_key` stays NULL** unless Q-17 decides otherwise.

---

## 11. Unresolved questions requiring approval

| ID | Question | Recommendation | Blocks |
|---|---|---|---|
| Q-13 | §10.2 method↔path pairing is UNRECOVERED. Is `POST /devices/register` + `GET /devices` + `GET|DELETE /devices/{id}` the approved surface? | Approve the PROPOSED set; it matches every recovered token | Route freeze, M4 acceptance |
| Q-14 | Device limit per account: **not specified anywhere in the PDF**. Enforce a cap? | Enforce a configurable abuse cap (default 10), documented as abuse control, not a product rule | Config, `device_limit_reached`, A15 |
| Q-15 | Attestation / hardware-backed validation: **not specified**, zero PDF matches. Implement any? | Do not implement in M4; make no claim; revisit as a product decision | §9.2 H8, marketing copy |
| Q-16 | Should `device_keys.algorithm` get a DB CHECK (D1), or stay service-validated | Service-validated now; add CHECK only if ADR-0004 freezes the algorithm | Migration D1 |
| Q-17 | `devices.public_key`: mirror the active key, or leave NULL? | Leave NULL; `device_keys` stays authoritative (avoids two truths) | Enrollment write, M4 tests |
| Q-18 | Is soft revocation the right reading of `revoked_at` (vs deleting the device)? | Yes — preserves history and event idempotency; requires approval because the PDF is silent | §6.3 |
| Q-19 | Does revocation notify accountability contacts, or stay silent? | Stay silent in M4; notification policy is M8/M9 and "punishing the owner" is a product risk | M4 scope, M8/M9 |
| Q-20 | Is device listing/revocation part of M4, or does it belong with M5? | Part of M4: without revoke, A5/A7 have no containment | M4 scope |
| Q-21 | Is the public key acceptable as the enrollment idempotency anchor (no nonce column)? | Yes; it removes a migration and matches client reality | D2, §5.4 |
| Q-22 | May a `disabled` account enrol a device? | No; refuse with the same opacity as login. M4 should not create rows for suspended accounts | §5.5 |
| Q-23 | Minimum Android/iOS versions (Q-7) and managed mode (Q-8) — needed for `enrollment_mode`? | Not needed for M4's schema; needed before the client work and H1 | H1, `enrollment_mode` |

### 11.1 Proposed decisions this document asks approval for

1. The route surface in §3 (Q-13), with `/devices/register` SPEC-anchored and the rest PROPOSED.
2. Key-as-identity-anchor and key-as-idempotency-anchor, with canonicalisation (§5.4, §6.4).
3. Soft revocation with derived status and no state rewrite (§6.2–§6.3).
4. No schema change for M4 (§4.1), with D1–D5 explicitly deferred.
5. Rotation deferred to M6 because it requires proof-of-possession (§6.5).
6. No attestation and no hardware-backed claim (§9, A14).
7. The device cap (Q-14) and disabled-account refusal (Q-22).

---

## 12. Verification performed for this plan

```text
Read:     AGENTS.md; docs/{decisions,architecture,security,threat-model,api-contracts,
          engineering-spec,phase-1-plan,android-enrollment,ios-enrollment}.md
Read:     app/models/devices.py; migrations/versions/d9bf0c2d5a26_initial_schema.py
Read:     app/dependencies.py; shipped OpenAPI surface
Re-read:  PDF extraction (§10.2 block, §11.2 columns; keyword sweep for attestation/limits)
Commands: uv run alembic check → exit 0 ("No new upgrade operations detected.")
          uv run pytest        → exit 0 (86 passed)   [baseline intact, nothing changed by this plan]
Output:   this file only. No code, migration, dependency, or existing-file change.
```

**Not verified, by design:** no hardware behaviour (all of §9.2); no §10.2 method pairing; no
§12.1–§12.4 requirement text read by a human; no product decision on Q-13…Q-23.

**Stop point:** this document ends M4 planning. Implementation waits for approval, and no M5
work has begun.
