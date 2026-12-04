# M5 — Signature and Distribution Design

**Status:** PROPOSED — DESIGN ONLY; NOT IMPLEMENTED  
**Date:** 2026-11-17  
**Scope:** Offline signing, Android verification, key rotation/revocation, download, atomic activation, offline fallback, and the backend contract gap.

---

## 1. Trust model

The trust anchor is a small set of **policy-signing public keys embedded in the Android app**. The private keys are never in the app, the backend runtime, or the normal distribution CDN.

```text
Offline signing environment / HSM
  private key(s)  ──signs──►  .grdpol manifest
                                      │
                                      ▼
                          immutable HTTPS artifact
                                      │
Android ── download ──► verify signature → verify digest/shards → validate → activate
                                      │
                                      └── no valid artifact → pass-through / DEGRADED
```

TLS protects transport and privacy, but it is **not** the integrity control. A compromised CDN, DNS hijack, or misconfigured proxy must still fail signature verification.

The policy signing key is separate from the M3 device identity key. A device key proves possession to the backend; a policy key authorizes a filtering policy. They must never share an alias, file, or lifecycle.

---

## 2. Algorithm and canonical bytes

- Algorithm: **ECDSA P-256 with SHA-256**, signature in DER, using JCA `SHA256withECDSA`.
- This is supported on Android API 26 and matches the project's existing P-256/ES256-DER experience. It is not JOSE ES256 (which uses raw `r‖s`).
- Public keys are stored as SPKI DER, base64 encoded, in a compiled app resource. The key id is a stable opaque identifier such as `guardrail-policy-2026-01`.
- The signed bytes are:

```text
"GRDPOL1-MANIFEST\0" || canonical_manifest_without_signature
```

where `canonical_manifest_without_signature` is UTF-8 canonical JSON with keys sorted and no insignificant whitespace, and the `signature` field is omitted entirely.

- The signature is stored as the base64 of the DER signature in the manifest's `signature` field.
- The manifest includes `key_id` and `signature_algorithm`; an unknown key id or algorithm is rejected. There is no algorithm negotiation from the artifact.
- The payload digest (SHA-256 over the ZIP bytes) and every shard digest are inside the signed manifest.
- Verification order: parse bounds → decode base64 → verify signature → parse signed fields → verify payload digest → verify shard hashes → validate domains → check version/expiry → build index. **No policy data is used before the corresponding verification step succeeds.**

A signature proves the artifact came from the holder of the private key. It does not prove the list is accurate, complete, or legally distributable; those remain source/provenance controls.

---

## 3. Android keyring

```json
{
  "schema_version": 1,
  "keys": [
    {
      "key_id": "guardrail-policy-2026-01",
      "algorithm": "ECDSA_P256_SHA256_DER",
      "public_key_spki_der_base64": "...",
      "not_before": "2026-01-01T00:00:00Z",
      "not_after": "2027-01-01T00:00:00Z",
      "status": "active"
    },
    {
      "key_id": "guardrail-policy-2027-01",
      "algorithm": "ECDSA_P256_SHA256_DER",
      "public_key_spki_der_base64": "...",
      "not_before": "2026-10-01T00:00:00Z",
      "not_after": "2028-01-01T00:00:00Z",
      "status": "next"
    }
  ]
}
```

- The keyring is compiled into the app and is not downloadable.
- `not_before`/`not_after` are checked against the device clock with the same 24-hour skew tolerance as the artifact. A key outside its validity window is rejected even if the artifact signature is cryptographically valid.
- A new signing key is added to the keyring in an app release **before** it is used. Both old and new keys overlap for at least one release cycle.
- Old keys remain trusted for verification of already-distributed artifacts until their `not_after`; no artifact is re-signed solely because a key is retired.

### 3.1 Rotation

1. Generate the new key in the HSM/offline signing environment.
2. Add its public key and validity window to the app keyring as `next`; ship an app release.
3. After adoption, switch signing to the new key with a higher policy version.
4. Keep the old public key for the documented overlap, then remove it only when no supported app version needs to verify old artifacts.
5. Never reuse a `key_id`.
6. Record the rotation in the release notes and provenance metadata.

### 3.2 Revocation

- A compromised private key is revoked by shipping an app update that removes it from the keyring and sets the replacement key. This is deliberately **not** remotely revocable: a remote revocation channel would become a second trust root and could itself be abused.
- If an app cannot be updated immediately, the backend must stop distributing artifacts signed by the compromised key and publish a new version signed by the replacement. Devices that still trust the old key will accept a maliciously signed artifact only if an attacker also controls distribution; signature verification alone cannot distinguish a legitimate update from a compromised signer. This is the residual risk of any embedded public key.
- Emergency response: publish a new policy version under the replacement key, rotate the CDN credential, preserve audit logs, and notify operators. Do not attempt to “blacklist” a key through an unauthenticated remote file.
- The private key must live in an HSM or an offline encrypted signing host, not in CI variables or the backend application. Access requires two-person approval and produces an audit record.

---

## 4. Distribution architecture

### 4.1 Desired flow

```text
authenticated policy read (existing session)
  → flags + policy_version + artifact descriptor
  → if version > active and descriptor is valid:
        download immutable artifact from HTTPS
        verify, stage, atomically activate
  → if descriptor absent/invalid or download fails:
        keep active policy; do not claim a new one
```

The artifact contains no account identity and can be cached publicly. The policy **decision** remains per-device; the **domain data** is shared. The backend must not personalize the same domain bytes per device if caching and licence attribution are to remain manageable.

### 4.2 Immutable URL and caching

- URL shape: `https://<artifact-host>/policies/<policy_version>/<digest-prefix>.grdpol`.
- `Cache-Control: public, max-age=31536000, immutable`; the URL contains the version/hash.
- `ETag` is the artifact digest; a conditional request may return `304`.
- No cookies, bearer token, account id, or device id in the artifact request or CDN logs.
- HTTPS with certificate validation; cleartext is refused. Redirects are limited to the configured host or rejected; no `http://` redirect.
- Download max 64 MiB; connect timeout 10 s, read timeout 60 s; bounded retry with backoff. A retry never reuses a partially verified file as active.

### 4.3 Atomic download and activation

```text
1. Check free space (at least 2× max artifact + safety margin).
2. Download to staging.<random>.part with a hard byte cap.
3. Hash while streaming; abort on cap/timeout/short read.
4. Parse container and manifest with bounded lengths.
5. Verify signature, key validity, payload and shard digests.
6. Validate schema, policy version, category consistency, expiry.
7. Build the immutable in-memory index and validate counts.
8. fsync staging, rename to active.grdpol, fsync directory.
9. Publish the new immutable index snapshot to DNS workers.
10. Persist state.json (version, digest, verified_at).
11. Delete stale staging/previous files by exact name.
```

If any step fails: delete staging, keep active, publish no new snapshot. If the active file fails re-verification at process start, do not load it; pass through and report policy invalid.

### 4.4 Update scheduling

- Check on app start and when the app returns to foreground, with a minimum interval (for example 6 hours) and jitter.
- No exact background cadence is promised. Android background restrictions mean a device may stay on an older, still-fresh policy.
- A failed update is not a protection failure while the active artifact remains fresh.
- The client never blocks DNS on a policy download; it serves from the active immutable snapshot.
- The first install has no policy until a verified artifact is activated. It passes through and reports no policy.

### 4.5 Offline behavior

- Last known-good artifact remains enforceable without network.
- If it is still within `expires_at`, the device may remain `PROTECTED` while offline.
- If it has expired, continue applying it in fail-closed mode but report `DEGRADED / POLICY_EXPIRED`.
- If no verified artifact exists, pass through and report `DEGRADED / POLICY_UNAVAILABLE` or `POLICY_INVALID`.
- Offline state never fabricates a policy, a signature, or a successful update.

---

## 5. Current backend contract: gap and proposal

### 5.1 Why it cannot support this today

`GET /api/v1/protection/policy` returns only category flags, version, and `updated_at`; its schema forbids extra fields and rejects domain lists. There is no artifact URL, digest, signature, key id, expiry, or provenance. Therefore:

- Android cannot discover an artifact from the current response.
- A client that downloaded a guessed URL would be trusting an undocumented contract.
- Adding domain bytes to `policy_json` would violate the 64 KiB bound and `Q-28` and would mix licensing metadata into the policy row.

### 5.2 Future proposal (no implementation in this milestone)

Add a descriptor to the authenticated policy response, or a separate read-only route:

```json
{
  "policy_version": 42,
  "artifact": {
    "url": "https://cdn.example/policies/42/abcd1234.grdpol",
    "sha256": "hex-64",
    "size": 6123456,
    "key_id": "guardrail-policy-2026-01",
    "expires_at": "2026-11-24T08:00:00Z"
  }
}
```

- The descriptor is a **hint**; the artifact's own signature and digest are authoritative.
- The descriptor version must equal the policy row's `policy_version`; a mismatch is rejected.
- The endpoint remains authenticated and per-device. The artifact URL is public and cacheable.
- A 304 on the policy response means the descriptor is unchanged; the client may still have no artifact (for example after data clear) and must be able to fetch by version on a later 200.
- If the backend has no artifact for a device, it must return no descriptor—not a fake/default policy. M4 pass-through remains.
- The policy read must never include a domain-list body. Future per-device custom lists require a separate approved design.

No endpoint, database column, migration, or OpenAPI change is made now. The proposal is recorded for a later milestone and requires security, privacy, and licence review.

---

## 6. Threat analysis and safe recovery

| Threat | Control | Failure behavior |
|---|---|---|
| Compromised download server | End-to-end ECDSA signature over manifest; shard digests | Reject; keep LKG |
| Malicious update | Only trusted key signatures accepted; strict schema and normalization | Reject; keep LKG; report policy invalid/update failed |
| Signing-key compromise | HSM/offline key, rotation, app keyring, monitoring | App update needed for revocation; new version under replacement key; residual window documented |
| Replay/rollback | Monotonic `policy_version`, stored highest accepted, equal-version/digest rule | Reject lower or conflicting equal version |
| Corrupted download | Streaming digest, shard hashes, ZIP bounds | Discard staging; keep LKG |
| Interrupted update | Temp file + atomic rename; active never partially written | Old snapshot remains active |
| Storage exhaustion | Preflight free-space check, 64 MiB cap, exact-name cleanup | Abort update; keep active; report update failure (not protection loss if fresh) |
| Incorrect system time | 24 h skew, timestamp bounds, version not clock ordering; expiry is fail-closed | Reject absurd/future artifact; expired LKG becomes DEGRADED |
| Expired policy | `expires_at` required; max lifetime 14 days | Continue LKG in DEGRADED; never `PROTECTED` |
| Malformed domain entries | Producer and client reject whole artifact; bounds and ASCII/IDNA rules | Reject; keep LKG |
| False-positive block | Signed allowlist; user report path; no automatic remote allowlist | User can disable category or use approved support flow |
| Policy downgrade | Version monotonicity; server rollback as new version | Reject; report rollback attempt |
| Zip bomb / parser abuse | Manifest 256 KiB, payload 64 MiB, entry count/name allowlist, ratio cap | Reject before decompression/indexing |
| CDN logs/account leakage | Artifact has no identity; authenticated policy read is separate | No account id in artifact request |
| Key-id confusion | Exact keyring lookup; no embedded public key from artifact | Reject unknown key |
| Old app with retired key | Key validity overlap and minimum supported version | Reject artifact; app must update; pass-through if no policy |

### 6.1 What signature verification does not solve

- A compromised signer can sign a malicious but well-formed policy. HSM access control, two-person signing, review of diffs, and a publish audit log are required.
- A valid signature does not make the list accurate or legally redistributable.
- A user with a modified OS, root, or a malicious app that controls the VPN can bypass local enforcement. Guardrail does not claim tamper-proof client integrity.
- A rollback of the Android app itself could restore an old keyring. OS app-signing/update controls are outside M5.

---

## 7. Verification tests required before implementation

No tests have been run for this design. The future implementation must cover, at minimum:

1. Valid P-256 signature accepted; modified manifest rejected.
2. Modified payload, shard, digest, or size rejected.
3. Unknown/expired `key_id` rejected; rotated key accepted after keyring update.
4. Truncated container, oversized manifest/payload, zip bomb, path traversal entry rejected.
5. Lower version rejected; equal version with different digest rejected; equal version identical digest idempotent.
6. Expired artifact rejected for activation; valid LKG remains active and state is `DEGRADED`.
7. Interrupted download leaves active unchanged.
8. Storage-full and write-failure paths leave active unchanged.
9. Clock ahead/behind bound behavior.
10. Process restart re-verifies active; corrupted active falls back to pass-through.
11. No qname or domain is logged during verification or matching.
12. API 26/35 JCA signature compatibility.

These are future tests, not M5 results.
