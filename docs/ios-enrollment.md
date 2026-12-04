# Guardrail — iOS Enrollment (Feasibility-Gated)

**Status:** Phase 0 design. **Not implemented, and not schedulable yet.**

> **This platform is feasibility-gated, not merely later in the roadmap.** Apple's Screen
> Time and Network Extension capabilities require entitlements that must be requested and
> approved, and full Xcode is not installed in this environment (only Command Line Tools).
> The specification explicitly forbids assuming entitlement approval or claiming that
> unsupported platform features work. Nothing in this document may be presented to users,
> investors, or partners as a committed capability before it is demonstrated on a
> provisioned device.

## 1. Feasibility gates

| Gate | Why it blocks | State |
|---|---|---|
| Apple Developer Program membership and team | Signing, entitlements, distribution | Not established |
| `FamilyControls` / Screen Time entitlement approval | Required for app shielding and usage restrictions | Not requested |
| Network Extension entitlement (DNS proxy) approval | Required to filter DNS the way Android does | Not requested |
| Supervised device + MDM for lockdown-grade enforcement | Needed for removal resistance and configuration push | Not established |
| Full Xcode toolchain on a build host | Cannot build or test without it | **Missing in this environment** |
| Physical test devices on supported iOS versions | Entitlement behaviour cannot be assumed from documentation | Not available |

Until every gate that a feature depends on is cleared, that feature's status is
**UNVERIFIED**, not "in progress".

## 2. What is plausibly achievable (all UNVERIFIED)

| Capability | Mechanism | Confidence |
|---|---|---|
| App and category shielding | Screen Time `ManagedSettings` / `FamilyControls` | Likely, subject to entitlement |
| Explicit website blocking by domain | `ManagedSettings` web content settings | Likely, subject to entitlement |
| DNS filtering comparable to Android | `NEDNSProxyProvider` in a Network Extension | Requires entitlement; behaviour differs from Android |
| Reporting whether shielding is applied | App queries its own `ManagedSettings` state | Likely; exact semantics **REQUIRES VALIDATION** |
| Removal resistance | Supervision + MDM | Only for managed deployments |
| Background heartbeats | `BGTaskScheduler` | Opportunistic scheduling; **cannot be promised** at fixed intervals |

## 3. Honest differences from Android

These are architectural facts, not implementation gaps to paper over:

- iOS does not offer an equivalent of `Device Owner` for consumer devices.
- Background execution is not guaranteed; heartbeat cadence will be worse, and an absent
  heartbeat must map to `OFFLINE_OR_UNREACHABLE`, never to a tampering accusation.
- Some filtering is enforced by the OS rather than by app code, so "is it actually enforcing?"
  is answered by querying platform state, not by the app's own belief.
- Uninstall of a supervised/MDM-managed app behaves differently from the consumer case.

## 4. Proposed iOS enrollment flow (design only)

1. Account sign-in; tokens in Keychain.
2. Explanation screen listing exactly which protections iOS can and cannot provide.
3. Device keypair in Keychain (Secure Enclave where available); algorithm **REQUIRES
   VALIDATION** (ECDSA P-256 candidate).
4. `POST /api/v1/devices/register` registration.
5. Screen Time authorization via `FamilyControls`; denial results in `DISABLED`, stated plainly.
6. Apply settings; verify by querying platform state before claiming `PROTECTED`.
7. Contact invitations. No APNs transport exists; push remains unresolved (PLAN-09).
8. Signed heartbeat on a best-effort schedule.

## 5. Product positioning consequence

The specification places Android first for exactly this reason. iOS should be described to
users as offering **partial protection with platform-dependent guarantees**, and any UI that
implies parity with Android is a defect. Capability text must be derived from what the app
can verify at runtime, not from a static marketing string.

## 6. Open questions

1. Will FamilyControls and Network Extension entitlements be requested at all, and by whom?
2. Is supervised/MDM deployment in scope for any customer segment?
3. What is the minimum supported iOS version?
4. If DNS-proxy entitlement is refused, is `ManagedSettings`-only shielding an acceptable
   product, or is iOS dropped?
5. Who owns the App Store privacy disclosures and the review that precedes submission?
