# M4 — Test Report

**Status:** AUTOMATED SUITES PASS; PLATFORM LIFECYCLE COVERAGE PARTIAL  
**Date:** 2026-11-17  
**Scope:** DNS-only VPN, IPv4/IPv6 UDP/TCP forwarding, protection state, TUN lifecycle, API 26/35. No policy/blocklist, backend, or M5 work.

---

## 1. Exact artifact under test

| Field | Value |
|---|---|
| Variant | `developmentDebug` |
| APK | `android/app/build/outputs/apk/development/debug/app-development-debug.apk` |
| Test APK | `android/app/build/outputs/apk/androidTest/development/debug/app-development-debug-androidTest.apk` |
| Package | `com.guardrail.android.dev.debug` |
| Test package | `com.guardrail.android.dev.debug.test` |
| Version | `0.1.0-dev` (`versionCode=1`) |
| min / target SDK | 26 / 35 |
| Size | 10,872,895 bytes |
| SHA-256 | `785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc` |

The final APK was built, installed with `adb install -r`, and the full instrumentation suite was run against that installation on both emulators. An earlier installed base APK was pulled and its SHA-256 matched its build output exactly; the final build was installed through the same path before its suites ran.

---

## 2. JVM tests

Command:

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`; 163 tests, 5 skipped (opt-in local-backend integration tests), 0 failures, 0 errors.

`service:vpn` contributes **28/28 passing tests**:

| Class | Tests | Focus |
|---|---:|---|
| `DnsPacketTest` | 7 | A/AAAA parsing, malformed/truncated/response/opcode/compressed-question rejection, size bound, response ID matching, no domain in `toString` |
| `IpPacketTest` | 5 | IPv4 UDP parse/write + checksum, IPv6 UDP write, TCP SYN/SYN-ACK, fragment/truncation rejection |
| `DnsUpstreamTest` | 5 | controlled UDP forwarding with protected socket, refusal when protection fails, UDP timeout, TCP length framing, IPv6 loopback when available |
| `DnsProxyTest` | 3 | concurrent UDP forwarding, TCP payload preservation, malformed input does not degrade health |
| `ProtectionStateTest` | 8 | process-start `UNVERIFIED`, start/establish not protected, no-policy `DEGRADED`, upstream failure, network loss, revocation/user stop, permission/start failure, tunnel loss, policy-only `PROTECTED` gate |

The app's existing JVM/UI-adjacent suites remain green, including `ProtectionSnapshotTest` (7 tests), which verifies the local reason and that a server acknowledgement cannot upgrade a local no-policy state.

---

## 3. Instrumentation tests

Command template:

```bash
adb -s <serial> shell am instrument -w \
  com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner
```

| Device | API | Result | Time |
|---|---|---:|---:|
| `emulator-5554` | 35 | **OK (28 tests)** | 100.73 s |
| `emulator-5556` | 26 | **OK (28 tests)** | 138.44 s |

M4-specific device coverage:

| Test | Evidence |
|---|---|
| `VpnServiceIntegrationTest.foregroundDnsTunnelAnswersIpv4UdpIpv6UdpAndTcp` | Starts the real `VpnService`, confirms the service is running in the foreground, sends DNS through the TUN to `10.111.222.2` over IPv4 UDP and `fd00:1111:2222::2` over IPv6 UDP, and completes DNS over TCP to the IPv4 DNS address. Asserts returned A/AAAA payloads. |
| `VpnServiceIntegrationTest.stoppingProtectionClosesTheTunnel` | Stops protection and verifies the tunnel is closed and DNS no longer traverses it. |
| `DnsEngineDeviceTest.udpAndTcpUpstreamWorkOnDevice` | Device-side controlled upstream: UDP and TCP forwarding with length framing. |
| `DnsEngineDeviceTest.proxyForwardsTcpThroughBoundedWorkers` | TCP path through the bounded worker pool on a real runtime. |
| `DnsEngineDeviceTest.ipv6LoopbackDnsWorksWhenTheDeviceSupportsIt` | IPv6 upstream path where supported. |

All seven existing Keystore/session tests, three device-engine tests, eleven Compose navigation/render tests, and the two VPN tests pass in the same run. No test is skipped on either API level.

A focused rerun of `VpnServiceIntegrationTest` after the TCP fix passed in 22.68 s, then the full suites were rerun on the final APK.

---

## 4. TCP defect found by the device test

The first real TUN TCP attempt failed because a freshly constructed Java `Socket` has no file descriptor until it is bound or connected. `VpnService.protect(Socket)` therefore returned `false`, and `DnsUpstream` refused to send. Unit tests with a fake protector did not expose this.

Fix: bind the TCP socket to the wildcard address for its address family (`::` for IPv6, `0.0.0.0` for IPv4) before calling `protect()`. TCP then passed through the VpnService-owned tunnel on both API levels. The refusal path (`protect()` false → no send) remains tested.

---

## 5. Lint and build

| Check | Command | Result | Status |
|---|---|---|---|
| Lint | `./gradlew :app:lintDevelopmentDebug` | exit 0; 0 errors, 33 warnings | **VERIFIED** |
| App build | `./gradlew :app:assembleDevelopmentDebug` | `BUILD SUCCESSFUL` | **VERIFIED** |
| Test APK | `./gradlew :app:assembleDevelopmentDebugAndroidTest` | `BUILD SUCCESSFUL` | **VERIFIED** |

The 33 lint warnings are the project's existing pinned-dependency/version warnings, not M4 errors.

---

## 6. Coverage traceability and gaps

| Requirement | Evidence | Status |
|---|---|---|
| DNS header/question validation, A/AAAA | `DnsPacketTest` | VERIFIED (JVM) |
| IPv4 and IPv6 UDP through TUN | `VpnServiceIntegrationTest` | VERIFIED (API 26/35) |
| TCP framing and stream reassembly | `DnsProxyTest`, device engine test, TUN TCP test | VERIFIED |
| Malformed/timeout/upstream failure | `DnsPacketTest`, `DnsUpstreamTest`, `ProtectionStateTest` | VERIFIED |
| `protect()` upstream sockets | `DnsUpstreamTest` refusal + device tests | VERIFIED |
| TUN start/stop and foreground | `VpnServiceIntegrationTest` | VERIFIED |
| Process restart resets to `UNVERIFIED` | `ProtectionStateTest` | VERIFIED (unit behavior) |
| Revocation/TUN loss fail closed | `ProtectionStateTest` | VERIFIED (state logic; platform callback not exercised) |
| Permission denial | `ProtectionStateTest` | VERIFIED (state logic) |
| Cleanup/concurrency | device stop test, proxy tests | PARTIAL |
| API 26 and API 35 | full suites above | VERIFIED (emulators) |
| Physical device/OEM | none available | NOT VERIFIED |
| Platform revocation, force-stop, reboot, FGS interruption, Wi-Fi/mobile switch | not automated in M4 | NOT VERIFIED |
| Resource exhaustion / maximum flow stress | no stress test | NOT VERIFIED |

The unit tests prove the state machine and the device tests prove the actual TUN/DNS path. They do not substitute for revoking consent in system Settings, killing the process during a live tunnel, rebooting, or testing an OEM background policy.
