# M4 — Platform Integration Results

**Status:** AUTOMATED API 26/35 INTEGRATION PASS; PLATFORM LIFECYCLE AND PHYSICAL-DEVICE COVERAGE PARTIAL  
**Date:** 2026-11-17

---

## 1. Environment

| Item | Value |
|---|---|
| Host | macOS, Android Studio JBR |
| Emulator A | `emulator-5554`, Android 15 / API 35 |
| Emulator B | `emulator-5556`, Android 8.0 / API 26 |
| App | `com.guardrail.android.dev.debug`, `0.1.0-dev` |
| Artifact | `app-development-debug.apk`, 10,872,895 bytes |
| SHA-256 | `785ef78415402b1c206d7b2193bb937ef13baf017a01843e040917baff9a7bbc` |

VPN consent was pre-granted for automation:

```bash
adb shell appops set com.guardrail.android.dev.debug ACTIVATE_VPN allow
```

On API 35, `POST_NOTIFICATIONS` was also granted so the foreground notification could be posted. This is test setup, not application behavior: the app still calls `VpnService.prepare()` and still requests the runtime notification permission for a real user.

---

## 2. What was exercised on the platform

The M4 instrumentation starts the real service through the app's production intents, not a test-only VPN implementation.

### Foreground service

- `startForeground()` is called before `establish()`.
- `VpnServiceIntegrationTest` asserts that the app's own `GuardrailVpnService` is present in `ActivityManager.getRunningServices()` with `foreground=true`.
- The test previously queried `NotificationManager.activeNotifications`; that API returned an empty list for the instrumentation caller even while the service was demonstrably foreground. The assertion was changed to the ownership-bound foreground-service check, which avoids claiming a notification observation that the test process cannot make.
- Logcat showed the platform accepting the FGS start (`Background started FGS: Allowed`, `uidState: TOP`).

### TUN and DNS

The tunnel uses:

```text
IPv4  interface 10.111.222.1/32, DNS/route 10.111.222.2/32
IPv6  interface fd00:1111:2222::1/128, DNS/route fd00:1111:2222::2/128
```

No default route is added. The DNS address is routed to the TUN but is not assigned to the interface.

| Path | API 35 | API 26 |
|---|---|---|
| IPv4 UDP query to `10.111.222.2` | PASS | PASS |
| IPv6 UDP query to `fd00:1111:2222::2` | PASS | PASS |
| TCP query to `10.111.222.2` with 2-byte length framing | PASS | PASS |
| Stop closes tunnel and subsequent DNS fails | PASS | PASS |
| Controlled UDP upstream | PASS | PASS |
| Controlled TCP upstream | PASS | PASS |
| IPv6 loopback upstream where supported | PASS | PASS |

### TCP protection

The device test caught a real defect: an unbound `Socket` has no descriptor, so `protect(Socket)` returned `false`. `DnsUpstream` now binds the socket to the wildcard address (`::` or `0.0.0.0`) before calling `protect()`. TCP DNS passes on both API levels; a failed `protect()` still aborts the send.

### Suite result

| API | Command | Result |
|---|---|---|
| 35 | `am instrument -w com.guardrail.android.dev.debug.test/androidx.test.runner.AndroidJUnitRunner` | **OK (28 tests)**, 100.73 s |
| 26 | same with `emulator-5556` | **OK (28 tests)**, 138.44 s |

No M4 test is skipped. The final APK hash above is the installed build used for both runs.

---

## 3. Behavior not verified on platform

These are limitations, not passes:

1. **Platform revocation.** `onRevoke()` is implemented and state logic is unit-tested, but M4 did not drive a real Settings "Forget VPN"/revocation and inspect the resulting UI.
2. **Force-stop / process death during a live tunnel.** Process-start reset is unit-tested; a live force-stop/relaunch sequence was not automated.
3. **Reboot.** No boot receiver exists, so the service should not auto-start; post-reboot `UNVERIFIED` UI was not exercised.
4. **Permission withdrawal.** Consent denial and callbacks are unit-tested, but a real permission revoke was not exercised.
5. **Wi-Fi/mobile transition.** The network callback is implemented; actual handover behavior was not measured.
6. **FGS interruption / Doze.** No `ForegroundServiceDidNotStartInTime` or Doze test was run.
7. **Physical devices and OEMs.** All runtime evidence is from two emulators. Samsung/Xiaomi/Huawei background restrictions, private DNS behavior, and OEM resolvers are unknown.
8. **API 27–34.** Not run; only the declared minimum (26) and target (35) were exercised.
9. **IPv4-only and IPv6-capable network matrices.** Emulator networking was dual-stack; a genuinely IPv4-only path and a NAT64 path were not isolated.
10. **High concurrency / flow exhaustion.** Bounded queues and flow limits exist, but no stress test drove them to their limits.

These gaps are recorded in `open-questions.md` and are the reason M4 is not a release claim.
