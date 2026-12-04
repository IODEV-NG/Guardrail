# Guardrail — Android Enrollment

**Status:** Phase 0 design. **Not implemented.** Android tooling (JDK/Gradle) is not
installed; installing it requires separate authorization. Items marked **REQUIRES
VALIDATION** depend on OS behaviour that has not been tested on a device.

## 1. Goals

Enrollment must produce a device that can enforce filtering locally, report honestly, and be
recoverable — without covert installation and without surveillance capability.

## 2. Prerequisites

| Requirement | Notes |
|---|---|
| Android version | Minimum supported version is a **product decision** (open question) — it determines which `VpnService` and device-management behaviours are available |
| Google Play services | Not required for this phase; no push transport exists (PLAN-09) |
| Account | Created or signed in on the device before device registration |
| Network | Needed for enrollment and policy fetch; not needed afterwards for enforcement |
| Informed consent | The holder must see what is enabled, what is reported, and what contacts can see |

## 3. Enrollment flow

1. **Account** — register or sign in; tokens stored in encrypted storage.
2. **Explain** — a single screen stating: what is filtered, what is reported (states and
   events, never browsing), who can see it, and how to turn it off.
3. **Device key** — generate a keypair in Android Keystore; private key non-exportable.
   Algorithm **REQUIRES VALIDATION** (ECDSA P-256 candidate; see ADR-0004).
4. **Register device** — `POST /api/v1/devices/register` with platform, app version, public key, device name.
5. **VPN consent** — the OS `VpnService` consent dialog is presented by the system. The app
   must not attempt to bypass it; if consent is denied, state is `DISABLED`, not `PROTECTED`.
6. **Policy fetch** — retrieve and persist the current policy locally; enforcement must work
   with no further network access.
7. **Verification** — confirm the VPN interface is established and the DNS path is handling
   queries before reporting `PROTECTED`.
8. **Contacts** — invite accountability contacts (hashed, single-use, expiring tokens).
9. **Notifications** — request only the local notification permission needed for the
   foreground VPN notification. There is no push-token registration and no FCM/APNs
   transport; push remains unresolved (PLAN-09).
10. **Baseline heartbeat** — send a signed heartbeat and show the first verified state.

## 4. Enforcement design (Android)

- `VpnService` captures **DNS traffic only**; no TLS interception, no payload inspection.
- Path: normalize → allowlist → blocklist → category → resolve upstream or answer blocked.
- Policy and lists are cached locally and versioned; refresh happens off the packet path.
- State machine reported to the backend uses the five states in
  [`architecture.md`](architecture.md) §6. `PROTECTED` requires device-side verification.
- WorkManager schedules heartbeat and policy refresh; a missed heartbeat yields
  `OFFLINE_OR_UNREACHABLE`, never a tampering claim.

## 5. Managed mode (optional, later milestone)

| Mode | What it enables | Cost |
|---|---|---|
| Device Admin | Limited legacy capabilities; easy to remove | Weak protection |
| **Device Owner** (provisioned, typically factory reset) | Stronger control, prevents casual removal | Requires a wiped device and QR/NFC provisioning |
| Android Enterprise / managed configuration | Organization-managed deployment | Administrative overhead; not the consumer path |

Rules:

- Managed mode is opt-in and disclosed. It must never be entered silently.
- "Fail-closed" and "removal prevented" claims are only made when the OS actually enforces
  them; otherwise the app reports `DEGRADED` or `UNVERIFIED`.
- Unenrollment is possible for the legitimate owner; the design must not create a device
  nobody can recover.

**REQUIRES VALIDATION:** Device Owner provisioning flow, QR payload format, and behaviour
on the target Android versions.

## 6. Failure and edge cases

| Case | Correct behaviour |
|---|---|
| VPN consent denied | `DISABLED`, explain what is not protected |
| Filtering service killed by OS | `FILTERING_UNAVAILABLE` event; recovery attempted; state reflects reality |
| Device rebooted | `DEVICE_REBOOTED`; state is `UNVERIFIED` until enforcement is re-verified |
| Airplane mode / no network | Enforcement continues; monitoring pauses; `OFFLINE_OR_UNREACHABLE` on the backend |
| App force-stopped | `APP_REMOVED_OR_UNREACHABLE` after threshold; cause stated as unknown |
| App uninstalled | Same as above; do not claim deliberate removal |
| Battery optimisation on aggressive OEM builds | Documented limitation; guidance to exempt the app; do not promise reliability the OS does not provide |
| Clock changed | Replay protection may reject reports; state must degrade visibly, not silently |

## 7. What enrollment must never do

- Install or enable anything covertly.
- Request Accessibility service access for monitoring.
- Capture screenshots, keys, messages, or browsing history.
- Report `PROTECTED` from an unverified claim.
- Blame the user in notification language.

## 8. Open questions

1. Minimum Android version.
2. Whether managed mode ships in the MVP or a later milestone.
3. Battery-optimisation guidance copy and whether to detect aggressive OEM behaviour.
4. Key algorithm finalization and attestation use (Play Integrity or hardware attestation)
   — currently unaddressed by the specification.
