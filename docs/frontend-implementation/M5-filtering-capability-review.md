# M5 — Filtering Capability and Protection-State Review

**Status:** PROPOSED — CAPABILITY REVIEW; M4 PASS-THROUGH REMAINS UNCHANGED  
**Date:** 2026-11-17

---

## 1. What M5 can and cannot claim

M5 adds a **local, signed, domain-level DNS filter**. It can block a queried hostname when the verified active policy contains that name or a matching parent suffix. It cannot inspect page content, URLs, images, video, encrypted DNS, or traffic to an IP address.

Correct claim:

> “A verified filtering policy is active and Guardrail is applying its domain rules to DNS queries made through the Guardrail DNS tunnel.”

Incorrect claims:

- “All explicit content is blocked.”
- “All ads and trackers are blocked.”
- “All malware is blocked.”
- “Every app is covered.”
- “DNS is encrypted.”
- “Protection is active” when no verified policy is installed.
- “Tamper-proof” or “uninstall-proof.”

A DNS block is a best-effort signal. Shared domains, CDNs, CNAMEs, direct-IP connections and alternate resolvers can bypass it.

---

## 2. Integration with M4

M4 already provides the correct insertion point:

```text
TUN reader
  → IpPacketCodec.parse
  → DnsProxy.submit / DnsPacketCodec.parseQuery
  → DnsRule.shouldForward(question)
  → DnsUpstream (protected UDP/TCP)
  → response written back to TUN
```

M5 replaces the always-true `PassThroughDnsRule` with a policy-backed rule **only when a verified artifact is active**. The rest of the M4 path remains:

- IPv4 and IPv6 TUN addresses and routes unchanged.
- DNS address routed but not assigned.
- No default route.
- Protected upstream sockets.
- Bounded worker pool, flow map, and message sizes.
- No qname/payload logging.
- M4 pass-through remains the safe fallback when policy is absent, invalid, or loading.

### 2.1 Rule interface

The active policy is an immutable snapshot:

```kotlin
interface DomainPolicy {
    fun decision(question: DnsPacketCodec.Question): PolicyDecision
}

sealed interface PolicyDecision {
    data object Forward : PolicyDecision
    data class Block(val category: CategoryId) : PolicyDecision
}
```

`DnsProxy` calls `decision()` on the parsed question. The snapshot is swapped atomically after activation; no worker sees a half-built index. The DNS hot path performs no file I/O, network I/O, database access, or logging.

### 2.2 Blocked response

For a blocked A or AAAA query, the proxy synthesizes a DNS response locally:

- Same transaction ID and question section as the query.
- QR = 1, OPCODE = 0, RD copied, RA = 1.
- RCODE = **NXDOMAIN** (3).
- QDCOUNT = 1; ANCOUNT/NSCOUNT/ARCOUNT = 0.
- No upstream request is made for a blocked name.
- UDP: send the response to the client source address/port.
- TCP: send the same DNS message with the two-byte length prefix, preserving the M4 TCP flow sequence behavior.
- Malformed/truncated/unsupported queries are dropped or handled exactly as M4; they do not become policy evidence.
- NXDOMAIN is intentional: it is a normal negative DNS answer and does not imply the domain does not exist in reality. Product copy may say “blocked by policy,” not “this site does not exist.”

An allow rule suppresses blocking and forwards normally. A policy error never produces an allow-by-accident path.

### 2.3 CNAME and answer-chain limitation

M5's first implementation may match only the **queried name**, as M4's parser does. If an allowed domain returns a CNAME to a blocked domain in the upstream answer, the connection may still proceed. This is a known bypass. A later bounded response parser could inspect CNAME targets, but that requires new parsing and tests and is **not part of the first activation design**. Do not claim CNAME-cloaking coverage until it exists.

---

## 3. Deterministic matching and bounded resources

- Normalize the query using the same rules as the artifact (lowercase ASCII, trailing-dot removal, A-label only).
- Walk suffixes from the full name to the shortest eligible multi-label suffix.
- Check allow exact/suffix before block exact/suffix.
- Use an immutable sorted index or trie built before activation. No iteration over the full list per query.
- Reject a query with an invalid/unsupported name without blocking or crashing.
- Bound: max 253-byte name, max 127 labels, max 1,000,000 rules, max 64 MiB artifact, max 256 KiB manifest.
- DNS workers do not allocate unbounded arrays from query length.
- The active index is read-only; replacement swaps a reference after activation.
- If the index cannot be built within the memory bound, reject the artifact and keep the previous one.

No query name, matched rule, category match, or source is persisted. A transient in-memory counter for health may count blocked responses, but it must not retain domain identifiers.

---

## 4. Protection-state semantics

### 4.1 Preserve the five states

Do **not** add a sixth public protection state. Keep:

`PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, `OFFLINE_OR_UNREACHABLE`.

Add local `ProtectionReason` values for policy detail; these are not server fields and do not change the wire vocabulary:

- `POLICY_UNAVAILABLE`
- `POLICY_INVALID`
- `POLICY_EXPIRED`
- `POLICY_UPDATE_FAILED`
- `POLICY_ROLLBACK_REJECTED`

Existing `HEALTHY_POLICY`, `PASS_THROUGH_NO_POLICY`, `TUNNEL_LOST`, `UPSTREAM_FAILURE`, `NETWORK_UNAVAILABLE`, and permission/revocation reasons remain.

### 4.2 State matrix

| Situation | Public state | Local reason | Enforcement |
|---|---|---|---|
| Process started, no verified policy | `DEGRADED` | `PASS_THROUGH_NO_POLICY` | Pass-through |
| Backend says block, no artifact installed | `DEGRADED` | `POLICY_UNAVAILABLE` | Pass-through; do not claim category |
| Artifact downloaded and verified | `PROTECTED` **only if** tunnel owned, FGS active, DNS forwarding healthy, category rules non-empty, not expired | `HEALTHY_POLICY` | Filtering |
| Verified artifact fresher than expiry, offline | `PROTECTED` if tunnel/DNS healthy; otherwise the tunnel/network state wins | `HEALTHY_POLICY` | Filtering from LKG |
| Artifact expired, LKG retained | `DEGRADED` | `POLICY_EXPIRED` | Continue LKG in fail-closed mode |
| Invalid signature/corrupt artifact, valid fresh LKG exists | `PROTECTED` | `POLICY_UPDATE_FAILED` or `POLICY_INVALID` as a warning reason | Continue LKG |
| Invalid/corrupt artifact, no usable LKG | `DEGRADED` | `POLICY_INVALID` | Pass-through |
| Download/network failure, fresh LKG exists | `PROTECTED` | `POLICY_UPDATE_FAILED` | Continue LKG |
| Download/network failure, no LKG | `DEGRADED` | `POLICY_UNAVAILABLE` | Pass-through |
| Update in progress, active policy exists | unchanged `PROTECTED`/`DEGRADED` | existing reason | Continue old snapshot |
| Rollback (lower version) rejected, LKG exists | `PROTECTED` if fresh and healthy | `POLICY_ROLLBACK_REJECTED` as warning | Continue LKG |
| Rollback rejected, no LKG | `DEGRADED` | `POLICY_ROLLBACK_REJECTED` | Pass-through |
| Invalid active artifact at process start | `DEGRADED` | `POLICY_INVALID` | Pass-through |
| TUN/reader lost | `UNVERIFIED` | `TUNNEL_LOST` | None; fail closed |
| User stops | `DISABLED` | `USER_STOPPED` | None |
| Permission denied/start failure | `DISABLED` | `PERMISSION_DENIED` / `SERVICE_START_FAILED` | None |
| VPN revoked | `DISABLED` | `VPN_REVOKED` | None |
| Physical network lost while tunnel exists | `OFFLINE_OR_UNREACHABLE` | `NETWORK_UNAVAILABLE` | No upstream resolution |
| Upstream DNS failure | `DEGRADED` | `UPSTREAM_FAILURE` | No usable forwarding |

### 4.3 Rules that must not be violated

1. `PROTECTED` requires **all** of: fresh owned TUN, active foreground service, healthy local DNS forwarding, a verified non-expired artifact, and at least one enabled category with a non-empty shard.
2. A backend `200`, a policy version, a signature alone, or a downloaded file alone never upgrades state.
3. `POLICY_EXPIRED` is never `PROTECTED`, even if the expired list is still applied.
4. An update failure must not erase an active policy or claim that protection was lost when it was not.
5. A corrupt/invalid policy must never fall back to an **empty allow-all** while still displaying `PROTECTED`.
6. No state may claim that a category is enforced if its shard is absent/disabled.
7. The UI must distinguish “no policy,” “policy invalid,” “policy expired,” “last known good still active,” and “new policy active.”

### 4.4 Suggested user copy

| State/reason | Copy |
|---|---|
| `DEGRADED / PASS_THROUGH_NO_POLICY` | “DNS protection is on, but no filtering policy is installed. Traffic is not being filtered.” |
| `DEGRADED / POLICY_UNAVAILABLE` | “A filtering policy is required, but none is available. DNS is passing through.” |
| `DEGRADED / POLICY_INVALID` | “The filtering policy could not be verified. DNS is passing through.” |
| `DEGRADED / POLICY_EXPIRED` | “The last verified policy has expired. It is still being applied, but protection is degraded.” |
| `PROTECTED / HEALTHY_POLICY` | “A verified policy is active. Guardrail is filtering matching DNS names.” |
| `PROTECTED / POLICY_UPDATE_FAILED` | “The current policy remains active. A newer policy could not be installed.” |
| `PROTECTED / POLICY_ROLLBACK_REJECTED` | “The current policy remains active. An older policy was rejected.” |

No copy may say “all explicit content,” “complete,” or “tamper-proof.”

---

## 5. Bypass limitations (must remain documented)

| Bypass | Effect |
|---|---|
| DNS-over-HTTPS (DoH) | The app resolves via HTTPS to a resolver; Guardrail never sees the name. |
| DNS-over-TLS (DoT) | Same; encrypted DNS bypasses the tunnel's DNS path. |
| Direct IP connections | No DNS query; IP traffic is not blocked because there is no default route/content inspection. |
| Apps with custom networking stacks | May use their own resolver, cache, or hard-coded IPs. |
| Explicit images on a permitted domain | Domain-level filtering cannot distinguish a page or image path. |
| Shared domains/CDNs | Blocking the domain can break unrelated services; allowing it permits all content. |
| CNAME cloaking | A permitted name can resolve through a blocked target; first implementation does not inspect answer chains. |
| VPN/proxy apps | Another VPN can replace the Guardrail tunnel; root/OS modifications can bypass local checks. |
| Private DNS / alternate network | The OS may use a private DNS provider outside the Guardrail tunnel. |
| Cached DNS | A previously cached answer can outlive activation; TTL behavior is outside policy control. |

TLS interception, Accessibility surveillance, notification listening, and full packet inspection are **not** proposed as remedies.

---

## 6. Performance and storage assessment

### 6.1 Observed source sizes

Fetched metadata on 2026-11-17 (not bundled):

| Candidate | Rules | Raw text size |
|---|---:|---:|
| Bon-Appetit adult block | 432,591 | 6,917,928 B |
| Bon-Appetit adult allow | 15,109 | 198,742 B |
| 1Hosts Lite domains | 202,970 | 4,933,386 B |
| Hagezi TIF mini | 182,763 | 3,289,477 B |
| Hagezi NSFW | 84,526 | 1,373,333 B |

### 6.2 Estimated combined artifact

Using adult + 1Hosts Lite + TIF mini (about **818k block rules** plus allowlist):

- Raw normalized text: **~15.1 MB** (before deduplication; cross-list duplicates will reduce it).
- ZIP/Deflate payload: **~4–7 MB**, depending on duplication and compression level.
- Container overhead: < 1 MB (manifest, hashes, signature).
- Peak download + staging + active: **< 40 MB**; recommend a 64 MiB artifact cap and a 2× free-space preflight.
- Update bandwidth: one full artifact per version, not per query. A daily update is ~150–210 MB/month; weekly is ~25–30 MB/month. Only download when the policy version changes.
- No delta format initially. A full immutable artifact is simpler to verify and roll back; deltas add failure modes and are not justified before measurement.

### 6.3 Index and lookup

Proposed no-new-dependency index:

- A compact sorted table of normalized domains (`ByteArray` + 32-bit offsets), or an equivalent read-only suffix index.
- Approximately **15–25 MB** for 818k rules, including label/allocate overhead; allow for a 1M-rule cap and 32 MB index budget.
- Lookup: check at most the number of labels in the query (≤127; practical ≤10), each with a bounded binary search over the table. Expected well under 1 ms per query on modern hardware; this is an estimate, not a measurement.
- Index build/verification: estimated 0.5–2 s on API 35 and 1–4 s on API 26 for ~15 MB of domains; no benchmark was run.
- Build off the DNS hot path. Until the new immutable snapshot is ready, the old snapshot (or pass-through) serves.
- ECDSA P-256 verification is expected in milliseconds; it is not a query-time cost.

### 6.4 Storage

```text
active artifact:      ≤ 64 MiB
staging artifact:     ≤ 64 MiB while updating
state.json:           < 4 KiB
previous artifact:    optional, ≤ 64 MiB
```

Total bounded storage should be limited to **~150 MiB** worst case, with cleanup of old exact filenames. No per-query storage.

### 6.5 API 26

- `java.util.zip`, JCA `SHA256withECDSA`, `MessageDigest`, and file rename/fsync are available on API 26.
- No AndroidX or third-party indexing dependency is required for the first implementation.
- The existing M4 DNS/TCP path already passes API 26; the parser must avoid newer APIs and test low-memory behavior.

---

## 7. Security and failure analysis (local engine)

| Threat | Control | Safe behavior |
|---|---|---|
| Malformed query | M4 strict parser; bounds; no policy lookup on invalid | Drop, no crash |
| Huge query/name | 253-byte/127-label bounds; reject | Drop |
| Policy with invalid domain | Producer/client reject whole artifact | Keep LKG |
| False positive | Signed allowlist; category disable; support path | Fail open for that name only by explicit allow, never silently |
| Corrupted index | Build/validate before swap; checksummed artifact | Keep old snapshot |
| Concurrent query/update | Immutable snapshot; atomic reference swap | No partial results |
| Memory exhaustion | 1M-rule/32 MB index cap; preflight; free-space check | Refuse activation; keep LKG |
| Blocked response spoofing | Synthesize locally from original query; correct ID/question | No upstream answer |
| DNS cache persistence | NXDOMAIN TTL=0? | Set TTL 0 for synthetic answers to avoid long stale negative caching |
| Direct IP/DoH | Documented bypass | No false completeness claim |
| Root/OS compromise | Out of scope | No tamper-proof claim |

For synthetic NXDOMAIN, set the authority/answer TTL fields to 0 where present (there are no answers) and do not fabricate an SOA. The response is a policy signal, not authoritative DNS data.

False-positive handling must not create an automatic remote allowlist that an attacker can poison. A local user allowlist may be a later product feature; it requires storage and privacy review. M5 first implementation should rely on category disable and a signed source allowlist.

---

## 8. Acceptance implications

The M5 implementation is not ready to ship merely because a list downloads. It must demonstrate:

- no policy path still reports M4 `DEGRADED`, not `PROTECTED`;
- a valid signed artifact activates atomically and only then reports `PROTECTED`;
- expired/invalid/rollback artifacts never activate;
- blocked A/AAAA UDP and TCP responses are correct and do not contact upstream;
- allow rules override block rules deterministically;
- malformed queries and artifacts fail safely;
- no domain history or logging;
- API 26 and 35 evidence;
- explicit bypass documentation in UI/help.

The detailed task sequence is in `M5-implementation-plan.md`.
