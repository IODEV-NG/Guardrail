# M4 — DNS Security and Privacy Review

**Status:** REVIEWED; NO CRITICAL OR HIGH FINDINGS IN THE IMPLEMENTED DNS-ONLY PATH  
**Date:** 2026-11-17  
**Scope:** `service:vpn`, protection state, app wiring, manifest, DNS/TCP handling. No policy, backend, or deployment.

---

## 1. Review result

M4 is a **pass-through DNS forwarder**, not a content filter. It must not be described as blocking, filtering, or enforcing a policy. The implementation preserves the M0 privacy boundary: it forwards DNS wire messages and does not inspect, store, or log destinations, page content, or browsing history.

No critical or high-severity issue was found in the reviewed path. The residual risks below are inherent to DNS forwarding, the trusted-resolver choice, or explicitly deferred lifecycle validation; they are not hidden.

---

## 2. Controls verified in code

| Control | Implementation |
|---|---|
| No default route | Only `/32` and `/128` routes for the synthetic DNS addresses; no `0.0.0.0/0` or `::/0`. |
| DNS address not assigned | TUN interface gets `.1`; DNS server/route uses `.2`; the address is not added to the interface. |
| Upstream sockets protected | Every UDP and TCP upstream socket calls `VpnService.protect()` before connect/send; failure aborts the send. |
| No re-entry into TUN | Protected sockets leave through the underlying network, not the owned tunnel. |
| Strict parser | Standard query, one question, IN class, A/AAAA only; length bounds; compressed question names, responses, non-zero opcodes, multiple questions, and truncated packets are rejected/dropped. |
| Response matching | 12-byte header, matching ID, QR set, standard opcode, at least one question; mismatches are discarded and reported as unhealthy. |
| TCP framing | Two-byte length prefix, per-flow reassembly, minimum 12/length bound, maximum 4096-byte DNS message, 8192-byte pending buffer. |
| Bounded resources | 2 core/4 max DNS workers, 64-task queue, 64 TCP flows, 2s UDP/TCP timeout, 4096-byte message cap. |
| Fail closed | Parser/upstream failure degrades; TUN descriptor loss/reader death/revocation stops the service and clears ownership. |
| No interface-only check | Watchdog uses the owned `ParcelFileDescriptor`, reader liveness, and last successful health check. |
| Foreground service | `startForeground()` before `establish()`; notification channel is `IMPORTANCE_LOW`, private, no badge. |
| No covert activation | Service is not exported, requires `BIND_VPN_SERVICE`, and starts only from the app/UI after system consent. No boot receiver. |
| No surveillance | No Accessibility Service, notification listener, TLS interception, packet payload inspection, or app/URL collection. |
| No history/persistence | Protection state and DNS state are in memory; no query names, domains, or timestamps are persisted. |
| No sensitive logging | No qname, payload, domain, or per-query success/failure logging. Service logs only generic event names on failure (`foreground_start_failed`, `tunnel_establish_failed`, `tunnel_read_stopped`) without packet data. |
| Secrets | None added. No API key, token, or certificate is embedded in the VPN module. |
| Notification privacy | Generic title/text only; private visibility; immutable `PendingIntent`; no domain or account data. |

---

## 3. Findings and dispositions

### F1 — Plaintext DNS upstream (accepted, by design)

Queries are forwarded over UDP/TCP port 53 to the current network resolver or, if needed, a bounded public fallback. They are not encrypted by Guardrail. This matches ordinary system DNS behavior but is visible to the network and resolver.

**Disposition:** Accepted for M4. Do not claim encrypted DNS, DoH, DoT, or resolver anonymity. If encrypted upstream is required, it needs an explicit design and trust decision; implementing DoH would also bypass the pass-through test model.

### F2 — Public fallback resolvers (accepted with disclosure)

`configuredResolvers()` prefers the physical network's DNS servers, then appends `1.1.1.1` and `8.8.8.8` as bounded fallbacks. This keeps forwarding available when the local resolver fails, but it means a query may reach a third-party resolver.

**Disposition:** Accepted for the development preview and disclosed here. A production policy must decide whether fallback is allowed, which resolvers are approved, and whether fallback should be disabled on networks with a mandated resolver. The fallback list is bounded and contains no user-specific data.

### F3 — DNS response semantic validation is limited (low, residual)

Responses are matched by transaction ID, QR, opcode, and question count. The question name/type bytes are not re-compared, and DNSSEC is not validated. A malicious or compromised upstream could return a well-formed but incorrect answer.

**Disposition:** Low for a forwarding proxy that does not cache; source-address filtering from the connected socket and random client IDs reduce off-path injection. DNSSEC validation is out of scope. Document that Guardrail does not authenticate DNS answers beyond the upstream trust relationship.

### F4 — Fixed health probe domain (low, privacy-adjacent)

The watchdog sends an A query for `example.com` to the synthetic DNS address every 60 seconds. This is a fixed, non-user domain, but it is network-visible and is not derived from user activity.

**Disposition:** Accepted. It carries no user data, is not logged, and is necessary to distinguish a live tunnel from a closed one. A future build may replace it with a randomized reserved name or a local liveness mechanism.

### F5 — TCP state machine is intentionally minimal (low, availability)

The TCP proxy implements SYN/SYN-ACK, sequence checks, FIN/RST, and bounded reassembly, but not a full TCP stack (windowing, retransmission timers, checksum validation, out-of-order reassembly). A hostile or unusual client can cause a reset or a dropped flow; it cannot exhaust the bounded flow map.

**Disposition:** Low. DNS-over-TCP clients are expected to use simple request/response flows. Oversized or malformed frames are rejected with RST; flow count and buffers are capped.

### F6 — No rate limiting per client (low, availability)

The worker queue is bounded (64) and the flow map is capped (64), so overload is rejected rather than unbounded. There is no per-app or per-source rate limit.

**Disposition:** Low for a local device service. The kernel/TUN reader and bounded executor absorb load; a full queue reports unhealthy rather than growing memory. Add per-source limits only if measurements show abuse.

### F7 — DoH/DoT and app-level bypass (product limitation, not a defect)

Apps that use DNS-over-HTTPS/TLS or direct IP connections bypass this DNS-only tunnel entirely. M4 makes no filtering claim and cannot inspect encrypted DNS or arbitrary traffic.

**Disposition:** Documented. This is a fundamental limitation of DNS-only enforcement; M5 policy work must account for it and must not claim universal coverage.

### F8 — Platform revocation and process death not exercised (verification gap)

`onRevoke()`, `onDestroy()`, descriptor loss, and state reset are implemented and unit-tested, but a real Settings revocation and live force-stop were not automated in M4 (see `M4-platform-integration-results.md`).

**Disposition:** Verification gap, not a code finding. The fail-closed logic is present; it needs platform evidence before release.

---

## 4. Privacy claims that remain prohibited

Do not claim, in UI, documentation, or release notes, that M4:

- blocks ads, adult content, proxies, or any domain;
- filters page content or inspects TLS;
- encrypts DNS;
- prevents all DNS leaks (DoH/DoT and direct-IP traffic bypass it);
- monitors browsing history, keystrokes, notifications, or other apps;
- provides protection after the user revokes consent or after the service is stopped;
- guarantees a `PROTECTED` state — a healthy pass-through tunnel is `DEGRADED` because no approved policy exists.

---

## 5. Conclusion

The DNS-only path is **security-reviewed and suitable for a clearly labelled development preview**. Its privacy boundary is narrow and truthful: it owns a DNS-only TUN, forwards A/AAAA over protected sockets, keeps no history, and never upgrades pass-through to `PROTECTED`. Residual risk is dominated by plaintext upstream DNS, third-party fallback, and the limited platform lifecycle evidence, all recorded above.
