# M5 — Policy Architecture

**Status:** PROPOSED — DESIGN ONLY; NOT IMPLEMENTED  
**Date:** 2026-11-17  
**Scope:** Versioned, signed DNS filtering policy artifact; category separation; normalization; matching; activation and rollback. No production filtering, endpoint, schema, or dependency change.

---

## 1. Design goals and fixed constraints

1. Filtering remains **local**. The backend distributes policy; it is never in the DNS hot path.
2. No DNS query history, qname logging, page content, or per-domain telemetry is persisted or transmitted.
3. The current M4 pass-through path must remain the fallback when no verified policy is active.
4. A healthy tunnel without an active, verified, sufficiently fresh policy is **not** `PROTECTED`.
5. Categories with different coverage or licensing terms are separate shards with separate provenance. They are not silently merged into one unattributed list.
6. Android API 26 must remain supported. The format must be parseable with the platform and existing JSON/zip capabilities, without a new runtime dependency.
7. Rollback is prevented by a monotonic version, not by trusting a server timestamp.
8. An artifact is verified **before** any byte can become active.

---

## 2. Artifact format

### 2.1 Container

A `.grdpol` file is a bounded binary container:

```text
offset  size     field
0       8        magic "GRDPOL1\0"
8       4        manifest length, unsigned big-endian, max 256 KiB
12      N        canonical manifest JSON (UTF-8)
12+N    M        payload: ZIP containing rule shards (max 64 MiB)
```

- The manifest is canonical JSON: UTF-8, object keys sorted, separators `,`/`:`, no insignificant whitespace.
- The payload ZIP contains only the exact shard paths named in the manifest. Paths are validated against a strict allowlist; no absolute paths, `..`, symlinks, or extra entries.
- The container parser rejects trailing bytes, duplicate ZIP entries, unknown entries, oversized compressed or uncompressed data, encrypted ZIP entries, and a manifest/payload length mismatch.
- `artifact_digest = SHA-256(payload bytes)`. It identifies the data actually loaded, independent of ZIP metadata.
- The signature covers the **manifest with the `signature` field omitted**; it does not cover ZIP container metadata. The payload digest inside the signed manifest binds the rules.

### 2.2 Manifest example

```json
{
  "schema_version": 1,
  "policy_version": 42,
  "channel": "stable",
  "created_at": "2026-11-17T08:00:00Z",
  "expires_at": "2026-11-24T08:00:00Z",
  "key_id": "guardrail-policy-2026-01",
  "signature_algorithm": "ECDSA_P256_SHA256_DER",
  "artifact": {
    "media_type": "application/vnd.guardrail.dns-policy+zip",
    "sha256": "hex-64",
    "size": 6123456
  },
  "provenance": [
    {
      "source_id": "bon-appetit-porn-domains",
      "source_url": "https://github.com/Bon-Appetit/porn-domains",
      "source_revision": "commit-or-generated-file-digest",
      "retrieved_at": "2026-11-17T07:30:00Z",
      "license": "CC-BY-SA-4.0",
      "attribution": "Bon-Appetit/porn-domains, CC BY-SA 4.0",
      "transformation": "lowercase, IDNA A-label, suffix-normalized, deduplicated",
      "allowlist_applied": true
    }
  ],
  "categories": [
    {
      "id": "adult_content",
      "enabled": true,
      "rule_count": 420000,
      "allow_count": 15000,
      "shard": "adult.block",
      "allow_shard": "adult.allow",
      "sha256": "hex-64",
      "allow_sha256": "hex-64"
    }
  ],
  "signature": "base64-encoded DER signature"
}
```

The example is illustrative; counts are not a commitment to a source.

### 2.3 Shard format

Each shard is UTF-8, newline-separated, sorted, unique, and contains no comments:

```text
example.com
=only.example.net
```

- No leading/trailing whitespace; blank lines are forbidden.
- One rule per line.
- A plain name is a **suffix rule** (the name and every subdomain).
- `=` prefix is an **exact rule** (that hostname only).
- `*.name` is not accepted in the artifact. The producer must normalize it to a suffix rule; the presence of `*.` is an invalid artifact, not a special runtime wildcard.
- Allow shards use the same syntax. Allow rules take precedence over block rules.

The manifest lists each shard's SHA-256; the client verifies both the payload digest and each shard digest. A category marked `enabled: true` must have a non-empty block shard (unless the policy is explicitly a zero-rule monitoring policy; see §6.4).

---

## 3. Domain normalization

The producer and the client apply the same rules. A mismatch is a policy validation failure.

| Input | Result |
|---|---|
| Uppercase | Lowercase using ASCII rules |
| Trailing dot (`example.com.`) | Remove exactly one trailing dot |
| Leading/trailing spaces | Reject (producer trims before signing, client rejects whitespace) |
| Unicode / IDN | Convert with IDNA/UTS #46 to ASCII A-labels; store only A-labels |
| `*`, `?`, `/`, `:`, `@`, whitespace | Reject |
| IP literal (IPv4/IPv6) | Reject |
| Single-label name (`localhost`, `com`) | Reject as a policy rule |
| Empty label, leading/trailing hyphen | Reject |
| Label > 63 bytes or name > 253 bytes | Reject |
| Duplicate | Deduplicate, keep one |
| Already normalized | Accept |

DNS wire queries are expected to contain A-labels. A raw non-ASCII label is not treated as a Unicode name at lookup time: it is rejected by the query parser and does not match a policy rule. This avoids ambiguous Unicode normalization inside the DNS path.

The producer must reject the **entire artifact** if an entry is malformed. It must not silently drop malformed entries and still sign a list whose manifest count/hash no longer match. A separate transform log may record counts, never domains.

---

## 4. Matching semantics

### 4.1 Deterministic suffix matching

For a normalized query name `a.b.example.com`, the matcher walks suffixes:

```text
a.b.example.com
b.example.com
example.com
com
```

A suffix rule on `example.com` matches the first three. The single-label `com` suffix is not eligible because policy rules cannot be single-label.

An exact rule `=example.com` matches only `example.com`.

### 4.2 Precedence

1. Exact allow rule for the full query.
2. Suffix allow rule for the closest matching suffix.
3. Exact block rule for the full query.
4. Suffix block rule for the closest matching suffix.
5. No match → forward.

This makes an allow override a broader block, which is the safest way to fix a false positive. An allow rule does not create a positive claim about the domain; it only suppresses blocking.

### 4.3 Category behavior

- Each enabled category is evaluated independently.
- Any category block match blocks, unless an allow rule wins.
- Disabled categories are not loaded into the active index and are not reported as enforced.
- The UI can say which category caused a block only if it has the category bit; it must not reveal a source URL or a per-domain history.
- `adult_content`, `adult_ads`, `malware_phishing` remain distinct. If a source cannot be separated reliably, the producer must not put it in a category with a different licence.

### 4.4 Empty and partial policies

| Case | Validity | Enforcement |
|---|---|---|
| Artifact with no categories, no rules | Valid only as an explicit “no filtering” policy | Pass-through; never `PROTECTED`; state `DEGRADED` |
| Category enabled, block shard empty | Invalid artifact | Reject whole artifact |
| Category enabled, only allowlist entries | Invalid artifact | Reject |
| Category disabled | Valid | Category not enforced |
| Some categories valid, one shard hash mismatch | Invalid artifact | Reject whole artifact; keep previous LKG |
| Manifest says `adult_content=block` but no adult shard | Invalid policy for that flag | Reject or refuse activation; do not claim the category is enforced |

A policy that claims a category is enabled but has no matching rules is a false protection claim. It must not activate.

### 4.5 Policy/backend flag consistency

The backend's current flags are `adult_content`, `adult_ads`, `known_proxies`, `safe_search`, and `youtube_restricted_mode`. M5 can enforce only the domain categories it actually has shards for.

- If the backend says a category is enabled and the artifact has no verified shard for it, activation is refused.
- `safe_search` and `youtube_restricted_mode` have no defined DNS mechanism. They must not be described as enforced by a domain blocklist; they remain a separate capability decision.
- `known_proxies` is a category only if a source and matching rule exist; it is not assumed.

---

## 5. Versioning, expiry, and rollback

### 5.1 Version rules

- `policy_version` is a positive 64-bit integer, monotonic per channel.
- The client stores `highest_accepted_version` and the accepted artifact digest.
- Accept if `policy_version > highest_accepted_version`.
- Accept an equal version only if the digest is identical (idempotent reinstall).
- Reject a lower version; report `POLICY_ROLLBACK_REJECTED`.
- A legitimate rollback is published by the backend as a **new higher version** carrying old content. This matches the existing backend rule (Q-31) and keeps rollback protection.
- `created_at` is informational. It never orders policies, because clocks can be wrong and an attacker can alter a timestamp inside a signed manifest only by re-signing.
- The client records `last_verified_at` using both wall clock and elapsed realtime. Wall-clock changes do not make a successfully verified artifact invalid retroactively.

### 5.2 Freshness and expiry

Proposal:

- Signed `expires_at` is required.
- Maximum signed lifetime is **14 days**; proposals beyond that are rejected.
- `PROTECTED` requires `now <= expires_at` and a successful verification in this process.
- Allow a **24-hour clock-skew tolerance** in the client's comparison; an artifact whose `created_at` is more than 24 hours in the future is rejected.
- After expiry, the last known-good policy may remain applied in fail-closed mode, but the device is `DEGRADED / POLICY_EXPIRED`, never `PROTECTED`.
- With no network and a still-fresh verified artifact, the device remains `PROTECTED`; an update failure alone does not degrade a fresh active policy.

This differs from the backend's current “no expiry” policy. It is a deliberate M5 requirement and must be reconciled in the future backend contract; the existing backend does not supply `expires_at`.

### 5.3 Last known good

- `active` holds the last fully verified artifact.
- `staging` holds a download being verified; it is deleted on failure.
- `previous` is optional crash-recovery storage; it is not an automatic rollback mechanism.
- On process start, the client re-verifies `active` (manifest signature, payload digest, shard hashes, schema, expiry) before loading it.
- If `active` fails re-verification and no other verified copy exists, the engine falls back to pass-through and reports `DEGRADED / POLICY_INVALID`.
- Never use a partially written `staging` file as active.

### 5.4 Atomic activation

```text
download to staging
  → enforce size/time bounds
  → parse container with bounds
  → verify signature and key id
  → verify payload digest, size, shard list and hashes
  → validate schema, version, expiry, category counts
  → build and validate in-memory index
  → fsync staging (where supported)
  → atomic rename staging → active
  → fsync parent directory
  → publish immutable in-memory snapshot
  → update highest accepted version/digest
```

The in-memory snapshot is published only after the file rename. DNS workers either see the old immutable snapshot or the new one; there is no partially populated trie.

---

## 6. Storage model

No database or new dependency is required.

```text
noBackupFilesDir/policy/
  active.grdpol
  state.json          # version, digest, key_id, verified_at, expires_at
  staging.grdpol      # temporary, removed on failure
```

- `noBackupFilesDir` prevents cloud backup or device-transfer of policy data.
- `state.json` is not authoritative by itself; it must match the active artifact and is re-verified at process start.
- The index is rebuilt in memory on process start; no binary cache is required for the first implementation. If startup measurement requires it, a versioned index cache may be added later, still inside `noBackupFilesDir`.
- Store no query names, matched domains, block counts per domain, or timestamps per query.
- Keep at most the active artifact plus staging/previous. Prune by exact known filenames, never by glob over user data.

---

## 7. Relationship to the current backend contract

The current `GET /api/v1/protection/policy` response is insufficient:

| Needed by M5 | Present today |
|---|---|
| Artifact URL or bytes | No |
| Artifact SHA-256 and size | No |
| Signature, key id, algorithm | No |
| Expiry | No |
| Per-category shard metadata | No |
| Source provenance/licence | No |
| Domain rules | No (custom lists must be empty) |
| Policy version | Yes |
| Category flags | Yes |
| ETag/304 | Yes |

The endpoint therefore **cannot support this architecture without a future contract change**. No endpoint, schema, or migration is implemented in this assessment.

### Future proposal (not implemented)

Add an **artifact descriptor** to the policy response (or a separate read route):

```json
{
  "policy_version": 42,
  "artifact": {
    "url": "https://cdn.example/policies/42.grdpol",
    "sha256": "hex-64",
    "size": 6123456,
    "key_id": "guardrail-policy-2026-01",
    "expires_at": "2026-11-24T08:00:00Z"
  }
}
```

The descriptor is a hint, not trust: the client verifies the downloaded artifact's signature and digest. The artifact can be served from an immutable, cacheable URL; it carries no account identity and must not be personalized. Per-device flags still come from the authenticated policy response. If per-device custom lists are ever approved, they require a separate artifact and a privacy decision.

The alternative—embedding domain bytes in `policy_json`—is rejected: it inflates the authenticated response, defeats HTTP caching, mixes licensing metadata into the policy row, and makes the 64 KiB schema bound unusable.

---

## 8. Non-goals

- No content inspection, TLS interception, Accessibility Service, notification listener, or per-domain history.
- No default route or full-tunnel enforcement.
- No DoH/DoT interception; those bypass a DNS-only tunnel.
- No claim that a domain list blocks all explicit content, all trackers, or all malware.
- No endpoint, migration, dependency, or production code in this phase.
