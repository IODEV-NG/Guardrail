# M4 — VPN and DNS Protection Foundation

**Status:** IMPLEMENTED — AUTOMATED API 26/35 SUITES PASS; PLATFORM LIFECYCLE COVERAGE PARTIAL  
**Date:** 2026-11-17  
**Scope:** Android DNS-only VPN, UDP/TCP forwarding, local protection evidence, lifecycle, and truthful pass-through reporting. No blocklist, policy sync, heartbeat, push, iOS, backend, deployment, or commit.

---

## 1. Reconciliation with M0.2/M0.3

M0.2/M0.3 are disposable Java evidence harnesses under `docs/frontend-implementation/m0.2-spike/`. They are not part of the Gradle application and cannot be copied wholesale. The following verified behavior is preserved:

- Synthetic IPv4 TUN address `10.111.222.1/32` and routed/attached DNS address `10.111.222.2/32`.
- Synthetic IPv6 TUN address `fd00:1111:2222::1/128` and routed/attached DNS address `fd00:1111:2222::2/128`.
- DNS address is routed to the TUN but **not assigned to it** (M0.2-ADR-17).
- No `0.0.0.0/0` or `::/0` route.
- UDP and TCP DNS on port 53, IPv4 and IPv6 client packets.
- Per-flow TCP reassembly of the two-byte DNS length prefix and complete DNS message.
- `VpnService.protect()` before every upstream UDP/TCP socket.
- Immediate `startForeground()` before `establish()`.
- Fresh process state starts `UNVERIFIED`; persisted/backend state is never authority.
- Fail-closed handling of revocation, TUN closure, and upstream failure.

M0 behavior intentionally not preserved:

| M0 behavior | M4 decision | Reason |
|---|---|---|
| `PolicyVerifier` accepts `M02_POLICY=DNS_ONLY_V0` as a verified policy | Removed. No approved policy artifact exists. | A test marker is not a filtering policy; M4 must not claim protection from it. |
| State machine can return `PROTECTED` with the fixture policy | Never returns `PROTECTED` in pass-through mode. A healthy tunnel reports `DEGRADED` with a no-policy reason. | Healthy DNS forwarding is not filtering. |
| `tunAvailable()` returns true if `tun0` is up **or** any VPN transport exists | Replaced with ownership-bound descriptor/reader/watchdog checks. | Interface-only or any-VPN checks can report a healthy tunnel that this service does not own. |
| TCP flow does not bound pending stream bytes or flow count | Bounded per-flow buffer, bounded flow map, bounded worker queue. | Avoid unbounded memory/connection growth. |
| Logs can include packet metadata and TCP first bytes | No query names, payload bytes, or per-domain events are logged. | Privacy requirement. |
| Upstream falls through to public resolvers after emulator DNS | Uses current network DNS, then a bounded fallback; no query logging. | Keep forwarding available while avoiding an invented policy. |
| M0 harness file/evidence store is authority-adjacent | Removed from production; state is in-memory only and process-start resets. | Stale state must never be presented as current. |

### Contract conflict

`docs/frontend-implementation/android-milestones.md` M4 says to return NXDOMAIN for a test blocked domain. The current M4 instruction says: if no approved blocklist artifact exists, do not invent one or claim meaningful content filtering. The user instruction has priority. M4 implements **pass-through only** and explicitly records that no domain is blocked. No synthetic NXDOMAIN path is shipped.

### Architecture fit

The app does not have the milestone's `service/vpn/` or `feature/protection/` modules. M4 adds a focused Android library, `service/vpn`, and wires it into the existing `app`, `core/model`, `feature/home`, `feature/onboarding`, and `feature/settings` structure. It does not create an unused Room/DataStore stack or a second protection UI.

---

## 2. Proposed architecture

```text
MainActivity
  └─ VpnViewModel ── start/stop/check intents ──► GuardrailVpnService
                                                    ├─ TUN ownership + reader
                                                    ├─ DnsPacketCodec (JVM-pure)
                                                    ├─ IpPacketCodec (JVM-pure)
                                                    ├─ DnsProxy + bounded executor
                                                    ├─ DnsUpstream (protected UDP/TCP)
                                                    ├─ VpnHealthMonitor
                                                    └─ LocalProtectionMonitor (process state)
                                                              │
GuardrailViewModel ── combines app data + monitor status ◄────┘
  └─ ProtectionSnapshot with local evidence/reason
```

### Protection semantics

| Situation | State | Truthful UI reason |
|---|---|---|
| Process started, no fresh tunnel | `UNVERIFIED` | Checking protection / process start |
| VPN permission denied | `DISABLED` | Permission not granted |
| User stops protection | `DISABLED` | Turned off by user |
| OS revokes VPN | `DISABLED` | VPN permission revoked |
| TUN/reader lost while service expected | `UNVERIFIED` | Tunnel lost; fail closed |
| No usable network | `OFFLINE_OR_UNREACHABLE` | Network unavailable |
| Fresh TUN + DNS forwarding healthy, no approved policy | `DEGRADED` | DNS-only pass-through; no filtering policy installed |
| Upstream DNS timeout/failure | `DEGRADED` | DNS forwarding unavailable |
| Fresh TUN + healthy DNS + verified approved policy + healthy forwarding | `PROTECTED` | Not reachable in M4; reserved for M5 |

There is no method that turns a backend acknowledgement, foreground-service start, or persisted value into `PROTECTED`.

### DNS engine

- Strict header/question validation for standard queries.
- A and AAAA only; IN class.
- Max DNS message 4096 bytes; max TCP frame 4096; max TCP pending buffer 8192.
- Malformed, non-query, non-A/AAAA, compressed-question, or unsupported packets are dropped safely.
- Rule interface defaults to `Forward`; no block rule exists.
- UDP upstream timeout 2 s; TCP connect 2 s / read 3 s.
- One bounded executor (4 workers, 64 queued tasks) and at most 64 TCP flows.
- Responses must match query ID and QR bit; malformed upstream responses are discarded.
- No qname, payload, or history logging.

### Service lifecycle

- Foreground notification immediately, before `establish()`.
- Service is not exported and requires `BIND_VPN_SERVICE`.
- Start only after explicit system consent; denial is reported as `DISABLED`.
- Stop action closes TUN, upstream flows, reader, watchdog, network callback, and notification.
- `onRevoke()` fails closed and stops.
- `START_STICKY` for system restart; no boot receiver and no promised auto-start after reboot.
- Network callback rechecks DNS after Wi-Fi/mobile changes; loss reports `OFFLINE_OR_UNREACHABLE`.
- Ownership-bound watchdog uses the service's own `ParcelFileDescriptor`, reader liveness, and last-success timestamp; no interface-name-only or any-VPN check.
- `onDestroy` is idempotent with stop/revoke cleanup.

### Explicit exclusions

No blocklist, policy sync, NXDOMAIN test policy, safe search, YouTube restriction, TLS interception, Accessibility, notification listener, DoH/DoT interception, heartbeat, push, contacts, backend change, deployment, commit, or M5 work.

---

---

## 3. Implementation result

M4 is implemented as a real DNS-only `VpnService` in a new `service:vpn` Android library, wired into the existing app, home, onboarding, settings, and model modules. It is not a mock policy path and not a default-route VPN.

### Exact files

**New module and service**

- `android/settings.gradle.kts` — includes `:service:vpn`.
- `android/service/vpn/build.gradle.kts` — Android library, Hilt, tests.
- `android/service/vpn/src/main/AndroidManifest.xml` — non-exported `GuardrailVpnService`, `BIND_VPN_SERVICE`, `specialUse` FGS, `vpn` subtype, Internet/network-state/FGS/notification permissions.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/GuardrailVpnService.kt` — TUN ownership, foreground promotion, reader, TCP virtual flow, watchdog, network callback, health, cleanup, revocation.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/DnsPacket.kt` — strict standard A/AAAA DNS parsing, response matching, query builder, redacted `toString`.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/IpPacket.kt` — IPv4/IPv6 UDP parsing/writing and minimal TCP SYN/SYN-ACK/FIN/RST/PSH writing.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/DnsUpstream.kt` — protected UDP/TCP exchanges, timeouts, bounded message size.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/DnsProxy.kt` — bounded executor, pass-through rule, response validation, health reporting.
- `android/service/vpn/src/main/java/com/guardrail/service/vpn/ProtectionState.kt` — local monitor/evaluator and process-start reset.
- `android/service/vpn/src/main/res/drawable/ic_stat_guardrail.xml` — monochrome status icon.
- `android/service/vpn/src/main/res/values/strings.xml` — channel and notification copy.

**Tests**

- `android/service/vpn/src/test/java/com/guardrail/service/vpn/DnsPacketTest.kt`
- `android/service/vpn/src/test/java/com/guardrail/service/vpn/IpPacketTest.kt`
- `android/service/vpn/src/test/java/com/guardrail/service/vpn/DnsUpstreamTest.kt`
- `android/service/vpn/src/test/java/com/guardrail/service/vpn/DnsProxyTest.kt`
- `android/service/vpn/src/test/java/com/guardrail/service/vpn/ProtectionStateTest.kt`
- `android/app/src/androidTest/java/com/guardrail/android/VpnServiceIntegrationTest.kt`
- `android/app/src/androidTest/java/com/guardrail/android/DnsEngineDeviceTest.kt`
- `android/app/src/androidTest/java/com/guardrail/android/GuardrailAppTest.kt` — updated truthful copy assertions.

**App and UI wiring**

- `android/core/model/src/main/java/com/guardrail/core/model/Protection.kt` — local-only `ProtectionReason`/`localReason`; no server contract change.
- `android/app/src/main/java/com/guardrail/android/VpnActions.kt`
- `android/app/src/main/java/com/guardrail/android/VpnViewModel.kt`
- `android/app/src/main/java/com/guardrail/android/MainActivity.kt` — VPN consent launcher and notification permission launcher.
- `android/app/src/main/java/com/guardrail/android/GuardrailViewModel.kt` — combines repository data with the live local monitor.
- `android/app/src/main/java/com/guardrail/android/GuardrailApp.kt` — banner and production-gate copy now M4-accurate.
- `android/app/build.gradle.kts` — app depends on `:service:vpn`.
- `android/feature/home/src/main/java/com/guardrail/feature/home/HomeScreens.kt` — DNS-only banner, reason-specific details, stop action, no-policy card.
- `android/feature/onboarding/src/main/java/com/guardrail/feature/onboarding/OnboardingScreens.kt` — real consent route, pass-through explanation.
- `android/feature/onboarding/build.gradle.kts` — depends on `:service:vpn`.
- `android/feature/settings/src/main/java/com/guardrail/feature/settings/SettingsScreens.kt` — footer no longer claims an M1-only foundation.

### Actual behavior

- Starting protection calls `VpnService.prepare()` through the existing UI; denial stays non-protected and is reported as `DISABLED / PERMISSION_DENIED`.
- The service promotes itself to the foreground before `establish()`.
- TUN uses IPv4 `10.111.222.1/32` + DNS `.2/32` and IPv6 `fd00:1111:2222::1/128` + DNS `::2/128`; no default route; DNS `.2` is routed but not assigned to the interface.
- Valid A/AAAA UDP queries are forwarded through protected upstream sockets. TCP DNS uses a two-byte length prefix with bounded per-flow reassembly.
- A healthy tunnel without an approved policy reports `DEGRADED / PASS_THROUGH_NO_POLICY`, never `PROTECTED`. No code path can turn a server acknowledgement, service start, or persisted value into `PROTECTED`.
- Upstream failure reports `DEGRADED`; physical-network loss reports `OFFLINE_OR_UNREACHABLE`; revocation, TUN/reader loss, and permission/start failure fail closed.
- The process starts `UNVERIFIED`; nothing is persisted.
- `DEGRADED` remains the expected healthy state in M4 because PLAN-02 has no approved blocklist.

### Defect found and fixed during device verification

The TCP path initially failed because an unbound Java `Socket` has no file descriptor, so `VpnService.protect(Socket)` returned `false`. `DnsUpstream` now binds the socket to the wildcard address for its family before protection. TCP DNS then passed through the TUN on API 26 and API 35. The failure path still aborts the query rather than sending unprotected.

### Verification

- `./gradlew test` — 163 tests, 5 opt-in skips, 0 failures; `service:vpn` 28/28.
- API 35 instrumentation — **28/28 pass**, including IPv4 UDP, IPv6 UDP, TCP through the real TUN, and stop/close.
- API 26 instrumentation — **28/28 pass**.
- `./gradlew :app:lintDevelopmentDebug` — 0 errors, 33 existing warnings.
- Final APK: `android/app/build/outputs/apk/development/debug/app-development-debug.apk`, 10,872,895 bytes, SHA-256 `785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc`.

Exact commands, test names, platform gaps, and per-requirement status are in `M4-test-report.md` and `M4-platform-integration-results.md`. Security/privacy analysis is in `M4-dns-security-review.md`.

### Limitations

- No approved blocklist/policy exists, so M4 cannot claim filtering or `PROTECTED`.
- Platform revocation, live force-stop/process death, reboot, permission withdrawal, Wi-Fi/mobile handover, FGS interruption/Doze, and API 27–34 were not exercised end to end.
- Physical-device/OEM DNS, private-DNS, and background-policy behavior is unverified.
- DoH/DoT and direct-IP traffic bypass a DNS-only tunnel; no universal-coverage claim is made.
- The TCP proxy is minimal and does not implement a full TCP stack, congestion control, or window management.

---

*No commit, staging, push, deployment, backend change, or M5 work was performed.*
