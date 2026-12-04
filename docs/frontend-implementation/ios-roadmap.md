# Guardrail — iOS Roadmap

**Status:** FEASIBILITY-GATED. Not scheduled, not implemented, and not promised at Android parity.

iOS is a separate platform capability, not a port with a different UI toolkit. Apple entitlements, background execution, and enforcement mechanisms differ enough that every claim below is UNVERIFIED until demonstrated on a provisioned device.

---

## 1. Gates that must clear first

| Gate | Why it blocks | Current state |
|---|---|---|
| Apple Developer Program team and signing | Builds, entitlements, TestFlight | Not established |
| `FamilyControls` / Screen Time entitlement | App/category shielding and restrictions | Not requested |
| Network Extension entitlement (`NEDNSProxyProvider`) | DNS proxy comparable to Android | Not requested |
| Full Xcode toolchain | Cannot build/test with Command Line Tools alone | Missing in this environment |
| Physical supported iPhones | Entitlement/background behavior cannot be assumed | Not available |
| Supervised devices + MDM, if managed lockdown is promised | Removal resistance/configuration | Not established |
| App Store privacy/review ownership | Submission disclosures | Unassigned |

If a feature depends on a gate that is not cleared, its status is **UNVERIFIED**, not “in progress.”

---

## 2. Proposed platform choices

| Area | Proposed | Notes |
|---|---|---|
| Language/UI | Swift + SwiftUI | Matches the existing architecture; native platform behavior. |
| Minimum iOS | Product decision at implementation time | Do not hardcode a version in planning. |
| Secure storage | Keychain; Secure Enclave when available | P-256 only for SEP. |
| Signing | ECDSA P-256, DER (`ES256-DER`) | Must match backend canonical bytes. |
| Networking | URLSession, async/await, strict DTOs | No third-party networking SDK. |
| Background | `BGTaskScheduler` | Opportunistic; not a fixed five-minute cadence. |
| App/category restriction | `FamilyControls` + `ManagedSettings` | Entitlement-dependent. |
| DNS | `NEDNSProxyProvider` | Entitlement-dependent; behavior differs from Android. |
| Local cache | File/SQLite with protection classes | No browsing history. |
| Push | None planned | Backend has no APNs transport. |

No dependency is added by this roadmap.

---

## 3. Capability matrix

| Capability | Mechanism | Confidence | Product language |
|---|---|---|---|
| Shield apps/categories | Screen Time / ManagedSettings | Likely, subject to entitlement | “Can restrict supported apps/categories on iOS.” |
| Block explicit websites by domain | ManagedSettings web content settings | Likely, subject to entitlement | “Can apply supported website restrictions.” |
| DNS filtering comparable to Android | NEDNSProxyProvider | Entitlement-dependent; not parity | “May filter DNS on supported configurations.” |
| Verify whether shielding is applied | Query platform state | Likely; exact semantics REQUIRES VALIDATION | “Protection status is based on what iOS confirms.” |
| Prevent removal | Supervision + MDM only | Managed deployments only | “Consumer iOS cannot prevent removal.” |
| Five-minute heartbeat | BGTaskScheduler | Not guaranteed | “Reports are best effort; a missing report is not tampering.” |
| Background always-on enforcement | OS-owned | Not controllable by app | “iOS decides when background work runs.” |

These are expectations. Do not put them in user-facing copy before validation.

---

## 4. iOS enrollment flow (proposed)

1. Sign in; store refresh token in Keychain with appropriate accessibility class.
2. Explain exactly what iOS can and cannot enforce; no Android parity copy.
3. Generate P-256 key in Keychain/Secure Enclave where available; export SPKI DER public key.
4. `POST /devices/register` with `platform="ios"`, current OS/app version, consumer mode.
5. Request Screen Time authorization via FamilyControls; denial is `DISABLED`, stated plainly.
6. Apply supported settings and query platform state before claiming `PROTECTED`.
7. If DNS entitlement is approved, configure the DNS proxy; otherwise do not imply DNS filtering.
8. Send a signed heartbeat on a best-effort schedule.
9. Offer contacts/preferences only through the same owner API; no contact account.

Enrollment must be visible and consented on the device. No MDM/covert installation path is assumed.

---

## 5. iOS milestones

### iOS-0 — Feasibility and entitlement spike

- Confirm Apple team, entitlements, Xcode, and a physical device.
- Build a minimal FamilyControls authorization and ManagedSettings application.
- Determine what state can be queried and what can be truthfully reported.
- Test Keychain/Secure Enclave P-256 key generation and DER signatures against backend vectors.
- Measure BGTaskScheduler cadence under normal/background/force-quit conditions.
- Record unsupported combinations and stop if the product claim cannot be made.

**Exit:** entitlement answers and hardware evidence; otherwise iOS stays gated.

### iOS-1 — Auth and enrollment

- SwiftUI auth, Keychain session storage, refresh rotation, generic errors.
- Device enrollment/signing self-test.
- No password reset/account deletion because no API exists.

### iOS-2 — Screen Time shielding

- Explain capability; request authorization.
- Apply supported web/category settings.
- Query platform state before any Protected claim.
- Denial → Disabled; partial → Degraded/Unverified.

### iOS-3 — DNS extension (only if entitlement approved)

- `NEDNSProxyProvider` or supported DNS mechanism.
- Local policy, no interception, no query history.
- Document differences from Android and DoH/DoT bypass.
- If entitlement denied, do not ship a fake DNS claim; consider ManagedSettings-only product or defer iOS.

### iOS-4 — Monitoring and status

- Best-effort BGTaskScheduler heartbeat; signed canonical bytes.
- Local cached status and honest offline display.
- Event queue with idempotent client IDs.
- **Blocked by PLAN-08:** server warn/alert thresholds are global (600/900 s); iOS background cadence may produce frequent `OFFLINE_OR_UNREACHABLE`. Decide platform thresholds or accept/display the limitation.

### iOS-5 — Contacts and activity

- Owner contacts/preferences through existing API.
- Delivery activity uses the same class/status semantics; `sent` is relay acceptance.
- No contact read surface or push.

### iOS-6 — Accessibility and release

- VoiceOver, Switch Control, Dynamic Type, 320 pt-class layouts, reduced motion.
- App Store privacy/data-safety, entitlement review, TestFlight.
- No Android parity claim; capability copy must be runtime-verified.

Complexity is high and externally gated. Do not attach dates before entitlements and hardware exist.

---

## 6. Backend compatibility

The backend already accepts `platform="ios"` and `ES256-DER`. Required validation:

- Keychain/Secure Enclave public key exported as SPKI DER and base64-encoded.
- Signature is DER-encoded ECDSA, not raw `r||s`.
- Canonical heartbeat/event bytes match Kotlin/Python vectors.
- Timestamp exact seconds UTC; sequence monotonic.
- Refresh token stored in Keychain, not UserDefaults.
- Device revocation does not remotely wipe or disable the phone.

iOS will use the same `/api/v1` endpoints. The web token pages are browser-based and shared, not an iOS deep link.

---

## 7. Explicit limitations and non-parity

- No consumer equivalent of Android Device Owner.
- No guaranteed five-minute background heartbeat.
- No guarantee that a DNS proxy can be enabled/retained; entitlement and user consent gate it.
- No guaranteed app/category coverage; Screen Time restrictions are platform-defined.
- No universal image/video filtering.
- No remote wipe or removal prevention on consumer devices.
- No FCM/APNs push transport in the backend.
- No Android-style always-on VPN claim.
- A missing heartbeat is not tampering and must not produce an accusation.

Any UI that implies Android parity before these are demonstrated is a defect.

---

## 8. Security/privacy requirements

- Keychain access class appropriate to background signing; no private key export.
- No analytics, ad IDs, or third-party tracking.
- No TLS interception; DNS extension must not log query names.
- No browsing history/content/URLs.
- No Accessibility/notification-listener surveillance.
- Token pages remain same-origin web; no custom URL scheme carrying tokens.
- Treat API responses as untrusted; validate enums/schema.
- Local enforcement must survive backend outage.
- Support/legal copy must reflect iOS limitations.

---

## 9. Testing and release gates

- Entitlement approval evidence.
- Physical-device tests for ManagedSettings, DNS proxy, and background tasks.
- Keychain/Secure Enclave signature vectors verified by backend.
- VoiceOver, Switch Control, Dynamic Type, 320 pt width, reduced motion.
- App Store privacy disclosure and review.
- TestFlight staged rollout.
- No parity marketing without demonstrated capability.
- If the DNS entitlement is refused, document the product decision: ManagedSettings-only or defer iOS.

No iOS build, entitlement request, device test, or App Store submission has occurred.
