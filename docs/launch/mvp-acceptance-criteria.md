# Guardrail — Android MVP Acceptance Criteria

**Status:** **PROPOSED ACCEPTANCE SET — NOT EXECUTED; CURRENT MVP GATES FAIL/UNVERIFIED**
**Date:** 2026-11-23
**Related:** [MVP scope](android-mvp-scope.md) · [Approval matrix](approval-decision-matrix.md) · [Roadmap](public-launch-roadmap.md)

---

## 1. Acceptance rule

A criterion passes only with evidence against the final build and dataset:

- exact command or test ID;
- build/artifact hash;
- API level, device/OEM, and app version;
- observed result and exit status;
- database/state evidence where applicable;
- date and operator.

A design document, code inspection, or an emulator-only happy path does not satisfy a physical-device or production gate. A failed criterion is reported as failed; it is not waived by another passing criterion.

### Current status vocabulary

| Status | Meaning |
|---|---|
| `PASS` | Executed against the final candidate with evidence |
| `FAIL` | Executed and did not meet the criterion |
| `BLOCKED` | Cannot execute because an approval, source, key, host, or environment is missing |
| `NOT IMPLEMENTED` | Required behavior does not exist |
| `NOT VERIFIED` | Exists but has not been executed against the final candidate |

**Current summary:** no filtering criterion can pass because no approved source, signed artifact, parser, installer, matcher, or policy-backed `PROTECTED` state exists. Foundation criteria are partially verified on emulators only.

---

## 2. Content filtering

| ID | Criterion | Pass threshold | Current status |
|---|---|---|---|
| **CF-01** | Approved sources only | Every enabled category has a written approval naming the source, exact generated-file SHA-256, size, licence, transformation, attribution, and per-upstream BOM. Zero unapproved sources in the artifact. | `BLOCKED` — 0 sources approved |
| **CF-02** | Signed-artifact authenticity | 100% of valid fixtures accepted; 100% of unknown key IDs, wrong curves, malformed DER, modified manifests, and expired key windows rejected. No test key can be mistaken for production. | `NOT IMPLEMENTED` |
| **CF-03** | Artifact integrity | Every accepted artifact’s SHA-256 and byte size match the descriptor and signed manifest; any mismatch, truncation, trailing byte, or wrong content length rejects the whole artifact. | `NOT IMPLEMENTED` |
| **CF-04** | Correct domain normalization | All RV-01..RV-18 and IDN/malformed-label vectors pass; uppercase input matches lowercase rules; invalid rules reject the whole artifact; no Unicode conversion occurs in the DNS hot path. | `NOT IMPLEMENTED` |
| **CF-05** | Exact and suffix matching | Exact `=domain` matches only the domain; suffix `domain` matches only label-boundary descendants; `ample.com` does not match `example.com`; exact outranks suffix at the same domain. | `NOT IMPLEMENTED` |
| **CF-06** | Category-specific behavior | Categories evaluate independently and OR; an allow in one category never suppresses a block in another; a contradiction is rejected by the producer and fails closed to block if encountered. | `NOT IMPLEMENTED` |
| **CF-07** | DNS UDP and TCP | Blocked A/AAAA queries receive a valid synthetic NXDOMAIN over IPv4 and IPv6 UDP and TCP; ID and question are preserved; TCP length framing and split/coalesced frames work; blocked names generate zero upstream queries. | `NOT IMPLEMENTED` — M4 forwards only |
| **CF-08** | IPv4 and IPv6 | Both address families pass the same block/forward vectors; IPv6-only and NAT64 environments are tested; no family is silently treated as unprotected. | `NOT IMPLEMENTED` — forwarding evidence only |
| **CF-09** | Policy installation and rollback | A valid artifact installs to an inactive slot and atomically activates; a crash at every defined commit point leaves the previous verified slot active; a higher-version rollback installs; a lower version is rejected. | `NOT IMPLEMENTED` |
| **CF-10** | Expiry and offline behavior | Fresh policy is `PROTECTED` only with all evidence; expired LKG is `DEGRADED / POLICY_EXPIRED`; known blocks still work offline; unknown names fail at the network layer; no expired artifact is newly installed or described as fresh. | `NOT IMPLEMENTED` |
| **CF-11** | Malformed/corrupt artifact handling | All PA-01..PA-40 vectors reject safely; at least 10,000 randomized/mutated inputs produce no crash, OOM, path write, partial activation, or secret/rule dump; corrupt storage falls back to a verified slot or `DEGRADED`. | `NOT IMPLEMENTED` |
| **CF-12** | No query surveillance | No test domain, QNAME, URL, page title, or query history appears in logcat, app storage, crash output, notifications, backend logs, or analytics. Scan includes the exact test-domain corpus. | `NOT IMPLEMENTED` |

---

## 3. Protection state

| ID | Criterion | Pass threshold | Current status |
|---|---|---|---|
| **PS-01** | `PROTECTED` only with complete evidence | State requires live service, foreground notification, owned TUN, live DNS reader, healthy upstream path, active immutable policy snapshot, valid signature/payload, fresh signed expiry, trusted-enough time, satisfied category coverage, and a live re-evaluation. Any missing item produces a non-protected state. | `NOT IMPLEMENTED` — no policy path |
| **PS-02** | `DEGRADED` for partial protection | Expired/time-untrusted/invalid/update-failed policy with known rules, upstream failure, or incomplete category coverage produces `DEGRADED` with the correct primary reason; known rules remain enforced where safe. | `PARTIAL` — pass-through reason only |
| **PS-03** | `UNVERIFIED` when evidence is missing | Tunnel ownership, health, or policy confirmation cannot be established → `UNVERIFIED`; no green/protected visual or copy. | `PARTIAL` — local model exists, full policy cases absent |
| **PS-04** | `DISABLED` on user/OS action | User stop, VPN revocation, permission denial, or startup failure → `DISABLED` with neutral copy; no tamper or shame language. | `VERIFIED` in M4/M6 foundation; final copy needs APV-16 |
| **PS-05** | `OFFLINE_OR_UNREACHABLE` is server-derived | Server reports it only from absent/stale recent evidence; it is never a local enforcement state and never proves tampering. | `VERIFIED` in backend tests; end-to-end launch copy unverified |
| **PS-06** | No heartbeat acknowledgement upgrades state | A `200` heartbeat, duplicate acknowledgement, policy version, download, or signature alone produces zero state upgrade. Test with tunnel/policy evidence removed. | `VERIFIED` in heartbeat design/tests; policy-backed variant not implemented |
| **PS-07** | State precedence and copy | ST-01..ST-24 pass; service/network evidence outranks policy detail; each state has text + icon, accessible announcement, and no color-only signal; prohibited claims absent. | `NOT VERIFIED` — no policy-backed states |

### `PROTECTED` acceptance formula

```text
serviceRunning
AND foreground
AND tunnelOwnedByThisInstance
AND dnsReaderHealthy
AND upstreamPathHealthy
AND policySnapshotActive
AND policySignatureValid
AND policyPayloadValid
AND policyFresh
AND policyTimeTrustedOrBoundedFirstUse
AND categoryCoverageSatisfied
AND processLive
```

A backend heartbeat acknowledgement is **not** in this formula. A successful policy download is **not** in this formula. A VPN connection alone is **not** in this formula.

---

## 4. Accountability

These criteria apply to the accountability scope only after `M7-AUTH-01` and the required event/storage/retention decisions are recorded. Until then they are `BLOCKED`, not passed.

| ID | Criterion | Pass threshold | Current status |
|---|---|---|---|
| **AC-01** | Explicit contact consent | No alert is eligible before the contact accepts and grants the specific class. Invitation acceptance is POST-only and token-authenticated; the token is never displayed or logged. | `BLOCKED` — M7 unauthorized; web pages absent |
| **AC-02** | Permission enforcement | Owner cannot alter contact consent; effective permission requires both owner and contact consent; disabled classes default off; a contact cannot read device/browsing data. | `BLOCKED` |
| **AC-03** | Durable event delivery | If event reporting is enabled, every accepted event survives process death and backend outage, retries idempotently, and never duplicates; same ID + same digest is duplicate, same ID + different digest conflicts. If event reporting is excluded, this criterion is `N/A`, not “passed.” | `NOT IMPLEMENTED` on Android |
| **AC-04** | Honest email status | `sent` means the SMTP relay accepted the message; no UI says delivered, read, opened, or received. Unknown status renders safely, not as success. | `BLOCKED` — code-present, unauthorized |
| **AC-05** | Consent withdrawal and unsubscribe | Withdrawal is immediate for future handoffs; queued notifications are suppressed; no new email is enqueued after withdrawal; a token is single-use and not exposed in logs. | `BLOCKED` |
| **AC-06** | Account pause | Pause suppresses future handoffs at the final gate and does not claim to recall an in-flight email. | `BLOCKED` |

---

## 5. Reliability and release

| ID | Criterion | Pass threshold | Current status |
|---|---|---|---|
| **RL-01** | Physical Android acceptance | At least two physical devices from different OEMs, covering one API 26–28 device and one API 33–35 device; install, consent, start/stop, filtering, heartbeat, and revocation pass. | `NOT VERIFIED` — no physical device evidence |
| **RL-02** | VPN lifecycle | Start, stop, force-stop, process death, permission denial, OS revocation, and service restart produce the correct `DISABLED`/`UNVERIFIED` state and never a stale `PROTECTED`. | `PARTIAL` — emulator evidence; physical not verified |
| **RL-03** | Reboot | After reboot, the app either restores a verified path or reports `DISABLED`/`UNVERIFIED`; no persisted pre-reboot `PROTECTED` is displayed. Auto-start is not promised unless separately implemented and tested. | `NOT VERIFIED` |
| **RL-04** | Network handover | Wi-Fi ↔ mobile, IPv6-only, airplane mode, and upstream failure produce correct degradation/recovery without a false protected claim. | `NOT VERIFIED` on physical devices |
| **RL-05** | Doze/background | Five-minute cadence is best effort; Doze-delayed reports never fabricate freshness; server shows `OFFLINE_OR_UNREACHABLE` appropriately; local known blocks still work. | `NOT VERIFIED` |
| **RL-06** | Backend outage/recovery | Local enforcement and LKG survive a backend outage; recovery sends a fresh heartbeat, not a stale state; no `PROTECTED` claim depends on backend availability. | `VERIFIED` for heartbeat-only; policy path `NOT IMPLEMENTED` |
| **RL-07** | Safe policy rollback | Bad artifact is replaced by a higher-version signed rollback; active slot remains usable; failed install never activates partial data; category disable is visible as `DEGRADED`/`UNVERIFIED`. | `NOT IMPLEMENTED` |
| **RL-08** | Performance/privacy budget | Measured on target devices: no unacceptable DNS latency/battery regression; memory/index within limits; no query logging; results recorded rather than asserted. | `NOT VERIFIED` |
| **RL-09** | Store/privacy readiness | Data-safety declaration, privacy policy, VPN disclosure, content rating, account deletion, and support contacts are complete and consistent with tested behavior. | `BLOCKED` — account deletion and web pages absent |

---

## 6. Release gate

The Android MVP may be called launch-ready only when:

1. Every content-filtering criterion is `PASS`, not `BLOCKED` or `NOT VERIFIED`.
2. Every protection-state criterion is `PASS` on the final candidate.
3. Accountability criteria are `PASS` if accountability is in the launch scope; otherwise the feature is explicitly absent, not implied.
4. Every reliability criterion is `PASS` on the required physical matrix.
5. Store/privacy/legal gates are closed.
6. No prohibited claim exists in UI, store listing, website, support, or release notes.
7. The final APK hash, policy digest, key ID, test database, device matrix, and evidence links are recorded.

**Current result: NOT LAUNCH-READY.** Filtering is not implemented; no APV is approved; physical-device and production evidence are absent.
