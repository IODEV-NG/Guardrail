# Guardrail — M0 Architecture Decisions

**Status:** Recommendations for approval. These are not production implementations.
**Scope:** Android first; iOS remains separate and feasibility-gated.
**Canonical blockers:** PLAN-01 through PLAN-09, with the aliases in `open-questions.md`.

---

## Decision summary

| ID | Decision | Status | Evidence / condition |
|---|---|---|---|
| M0-ADR-01 | Minimum Android API 26, with API 29/31/33/35+ in the test matrix | **PROPOSED** | Mature `VpnService`, notification channels, WorkManager, and EC Keystore; no API 26 runtime was available in this environment. Requires PLAN-04 approval. |
| M0-ADR-02 | Foreground `VpnService`; split-tunnel DNS only; `onRevoke()` means `DISABLED`; restart state is `UNVERIFIED` | **PROPOSED / REQUIRES DEVICE VALIDATION** | Architecture and existing enrollment documents; emulator services did not remain usable in the first runtime attempt. |
| M0-ADR-03 | Five-minute in-service heartbeat loop plus 15-minute WorkManager fallback; never queue old heartbeats | **PROPOSED / REQUIRES DEVICE VALIDATION** | Backend thresholds 300/600/900 seconds; Android background execution is not exact. |
| M0-ADR-04 | Keystore invalidation is a re-enrollment condition, never silent key replacement | **PROPOSED** | Backend requires a registered `device_id`/`key_id` and rejects a key conflict; no attestation claim. |
| M0-ADR-05 | Policy and blocklist are separate: policy is metadata; the blocklist is a signed, versioned artifact | **BLOCKED by PLAN-02** | No blocklist endpoint or artifact exists; do not fake enforcement. |
| M0-ADR-06 | Keystore-encrypted refresh token; Room for display caches; no DNS/query history | **PROPOSED** | Security baseline and backend token contract. |
| M0-ADR-07 | Local sign-out always clears local state; server revocation is confirmed only by a successful logout response | **RECOMMENDED** | Offline logout cannot prove family revocation. Copy must say so. |
| M0-ADR-08 | Support API 26+ if approved, but release only after physical testing across Pixel, Samsung, and one aggressive-battery OEM | **PROPOSED / BLOCKED** | No physical device was available; emulator results cannot establish OEM behavior. |
| M0-ADR-09 | Do not claim iOS parity; keep iOS gated on entitlements, Xcode, hardware, and PLAN-08 | **ACCEPTED constraint** | Existing iOS enrollment and roadmap documents. |

---

## M0-ADR-01 — Minimum Android API

**Recommendation:** Set `minSdk 26` (Android 8.0) if product approves it. Target the current Play-required API at implementation time. Compile against the current installed SDK.

**Why 26:**

- `VpnService` and the consent model are mature.
- Notification channels are mandatory from API 26, matching the foreground notification requirement.
- WorkManager and EC Keystore are available.
- It avoids spending compatibility work on obsolete platform releases while still covering a broad device population.

**What the evidence does and does not show:**

- The disposable APK was compiled with `minSdkVersion 26`, `targetSdkVersion 35`, and `compileSdkVersion 36`; `aapt2 dump badging` confirmed those values.
- The only usable emulator image in this environment was API 37 (Android 17, x86_64). No API 26 emulator image or physical API 26 device was available.
- Therefore **API 26 runtime behavior is NOT VERIFIED**. The minimum is a product decision, not a demonstrated compatibility claim.

**Condition:** Approve PLAN-04 before M1/M4. If product requires API 23–25, re-run the Keystore, `VpnService`, notification, and background-execution spikes before committing the architecture.

---

## M0-ADR-02 — VPN service lifecycle and recovery

**Recommendation:**

1. Explain the DNS-only boundary before calling `VpnService.prepare()`.
2. Request consent only after an explicit user action. A denied consent is `DISABLED`, not an error to retry in a loop.
3. Run the VPN as a foreground service with a persistent, non-sensitive notification.
4. Capture only DNS traffic through a synthetic resolver address and host route; never install a default route or forward arbitrary traffic into a userspace stack.
5. Protect every upstream socket with `VpnService.protect()` before sending.
6. `onRevoke()` and an OS/user VPN disable transition to `DISABLED`; do not accuse the user of tampering.
7. After reboot, force-stop, process death, or a service restart, start in `UNVERIFIED` until the interface, route, resolver self-check, and applied policy are all verified.
8. Do not use a hidden persistent process, exact alarms, or a wake-lock loop to defeat OS lifecycle policy.
9. WorkManager may request recovery, but it must not fabricate a connected VPN or start an interface without the existing consent.

**Why:** The backend accepts a declared state only after a signature; it cannot verify local enforcement. A service that reports `PROTECTED` merely because `startService()` returned would create false assurance.

**Evidence:** Static architecture review and backend state semantics. Runtime VPN establishment, route behavior, IPv4/IPv6, UDP/TCP DNS, `protect()`, and revocation remain **NOT VERIFIED** until a device/emulator run succeeds.

---

## M0-ADR-03 — Heartbeat scheduling and offline behavior

**Recommendation:**

- While the VPN service is alive, use a coroutine loop with a five-minute target interval (300 seconds). The loop must tolerate delays and must not spin to catch up.
- Use WorkManager as a 15-minute-minimum periodic fallback and one-off recovery after boot/network changes. Do not claim exact five-minute execution.
- Persist the next sequence before sending. A crash may skip a sequence; it must never reuse one.
- Evaluate local state immediately before signing. Send only `protected`, `degraded`, `unverified`, or `disabled`.
- Do not queue heartbeats across a long offline period. On reconnect, send one fresh heartbeat with a new sequence and fresh timestamp.
- A 409 `sequence_conflict` or `sequence_replayed` is a recovery condition, not a retry loop. A 409 `timestamp_out_of_window` refreshes the clock offset and may retry once with a new sequence.
- A 503 preserves the session and policy; retry with bounded backoff.
- Keep the last successful heartbeat time and display “current enforcement not verified” when appropriate.

**Offline event consequence:** Events are timestamp-bound to ±120 seconds. A queued event older than that cannot be accepted as a new event. Treat the local event queue as a bounded diagnostic record; do not promise that every offline event becomes server history. If a durable server-side event is required, the backend contract needs a separate approved change.

**Evidence:** Backend thresholds and tests are verified; Android cadence is **REQUIRES DEVICE VALIDATION** and cannot be promised by WorkManager.

---

## M0-ADR-04 — Keystore invalidation recovery

**Recommendation:**

- Generate an EC P-256 key in Android Keystore with `SHA256withECDSA`, non-exportable private material, and no user-authentication requirement for background signing.
- Export the public key as SPKI DER, base64-encode it, and register that exact canonical form.
- Detect `KeyPermanentlyInvalidatedException`, `UnrecoverableKeyException`, `KeyStoreException`, and signing failures.
- On invalidation, mark the local device identity unusable and require re-enrollment. Do not generate a new key and silently attach it to the old `device_id`.
- Do not delete the server device record locally. Show the user what happened and require a new enrollment decision.
- Never claim StrongBox or hardware-backed storage unless `KeyInfo.isInsideSecureHardware()` (or the platform-equivalent evidence) is true and the product has approved the claim.

**Why:** The backend binds the canonical public key to a device and returns `409 key_already_registered` on conflicts. Silent replacement would create a false identity or a dead enrollment loop.

**Evidence:** The backend key contract is verified. Android Keystore creation, SPKI export, DER signing, and invalidation behavior are **NOT VERIFIED** in this environment.

---

## M0-ADR-05 — Policy and blocklist artifact architecture

**Recommendation:**

- Keep the policy document as metadata and capability flags. Apply it atomically: validate → build immutable snapshot → swap → persist applied version → acknowledge.
- Keep the blocklist as a separate signed, versioned artifact with license, provenance, content hash, signature, update URL, and rollback version.
- Verify the artifact signature and hash before parsing or applying it. A failed verification keeps the last valid artifact and produces `DEGRADED`/`UNVERIFIED`, not a permissive state.
- Do not accept a domain list from `custom_allowlist` or `custom_blocklist`; the backend requires both to be empty.
- Do not acknowledge `safe_search` or `youtube_restricted_mode` until a supported capability contract exists.
- Until PLAN-02 and PLAN-03 close, the app may demonstrate the DNS engine with test vectors but must not claim real adult-content or safe-search enforcement.

**Why:** The current policy response has no domain data, signature, artifact URL, or capability field. A DNS filter cannot invent a list or claim a capability the backend cannot express.

**Status:** **BLOCKED** for real filtering. The policy transport and atomic-apply design can be built and tested independently.

---

## M0-ADR-06 — Secure local persistence

**Recommendation:**

| Data | Storage | Rule |
|---|---|---|
| Access token | Process memory only | Never persisted, logged, or placed in navigation state. |
| Refresh token | Keystore-encrypted DataStore | AES-GCM key in Keystore; store ciphertext, IV, version. Clear on sign-out/reuse/expiry. |
| Device private key | Android Keystore | Non-exportable; no backup. |
| Device ID/key ID/enrollment metadata | DataStore | Not displayed in UI or logs. |
| Policy snapshot/ETag | Room or atomic file | Last valid snapshot survives offline restart; no DNS query history. |
| Sequence/server-clock offset | DataStore | Persist next sequence before send; clock offset is advisory. |
| Device/contact display caches | Room | Minimum fields; no browsing data. |
| Event queue | Room, bounded | No domains, URLs, page titles, or free text; drop/expire with an explicit policy. |

Disable Android backup and device-transfer extraction for session/contact data. Do not store raw invitation/unsubscribe tokens on the device; Android does not handle those pages.

---

## M0-ADR-07 — Sign-out during network failure

This is a required distinction, not copy polish.

**Local sign-out:**

- Always available.
- Clears access token, encrypted refresh token, session metadata, and in-memory secrets.
- Stops server-dependent work.
- Does not stop an active local filtering policy merely because the account session ended.
- Routes to the signed-out state.

**Confirmed server-side revocation:**

- Occurs only when `POST /api/v1/auth/logout` returns `204`.
- Revokes the presented refresh-token family on the server.
- Cannot be confirmed offline.

**If logout cannot reach the server:**

- Complete the local sign-out.
- Tell the user: “Signed out on this device. The server could not be contacted, so the server session may remain valid until it expires or is revoked.”
- Do not claim “signed out everywhere.”
- Do not retain the raw refresh token solely to retry revocation later; that would keep a credential the user asked to remove. A future design could use an online “revoke all sessions” action while authenticated, but no such endpoint exists.
- Access tokens already issued remain valid until expiry; there is no access-token revocation list. Do not imply immediate server-side invalidation.

**Evidence:** `POST /auth/logout` returns 204 for unknown tokens and revokes the family for known tokens. The client cannot turn a network failure into a server confirmation.

---

## M0-ADR-08 — Android release support matrix

**Recommendation, subject to PLAN-04 and PLAN-01:**

| Dimension | Minimum evidence |
|---|---|
| API levels | API 26 (if approved), 29, 31, 33, and current target/stable. API 26 must be tested on a real or reliable emulator image, not inferred from compilation. |
| OEMs | Pixel, Samsung, and one aggressive background-management OEM. |
| Form factor | Phone; 320 dp width; large-font layout. |
| Network | Wi-Fi, mobile, airplane, IPv6-only, captive portal, high latency. |
| Power | Normal, battery saver, Doze, low battery. |
| Lifecycle | Fresh install, upgrade, reboot, force-stop, VPN revoke, uninstall/reinstall. |
| Accessibility | TalkBack, Switch Access, 200% font, reduced motion, dark theme. |
| Distribution | Play signing/distribution owner, staged rollout, rollback build, privacy/data-safety review. |

The current environment has no physical device and only an API 37 emulator image. It cannot satisfy this matrix. Emulator results do not establish OEM behavior or hardware-backed key support.

---

## M0-ADR-09 — iOS boundary

No iOS parity is recommended or supportable.

- FamilyControls, ManagedSettings, Network Extension, and background execution are entitlement- and platform-gated.
- `BGTaskScheduler` cannot promise a five-minute heartbeat; global 600/900-second thresholds may mark iOS offline frequently (PLAN-08).
- No APNs transport exists (PLAN-09).
- iOS work remains a separate feasibility track with its own evidence gates; do not reuse Android enforcement or lifecycle claims.

---

## Conditions attached to these decisions

1. PLAN-01 must be closed before screen-level UI implementation; the design package is absent.
2. PLAN-02 and PLAN-03 must close before any real filtering, safe-search, or YouTube claim.
3. PLAN-04 must approve API 26 and the background-execution policy.
4. PLAN-05 / Q-02 must assign token-page hosting and log-redaction ownership.
5. PLAN-08 must decide iOS thresholds; it does not block Android.
6. PLAN-09 confirms email-only notifications; no push UI.
7. Android Keystore, VPN, lifecycle, WorkManager, accessibility, and physical-device behavior remain unverified until executed and recorded.
