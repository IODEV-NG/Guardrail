# Guardrail — Threat Model

**Status:** Phase 0 initial model. Reviewed against the specification's security and privacy
requirements; not yet reviewed with an external security practitioner.

## 1. Assets

| Asset | Why it matters |
|---|---|
| Account credentials and tokens | Account takeover exposes device control and contact list |
| Device private keys | Forged heartbeats would let a device fake protection |
| Protection state integrity | The product's entire value is a truthful answer to "is this protected?" |
| Accountability contact list | Personal relationships; disclosure is harmful |
| Protection events and alerts | Reveal household rules and struggles; sensitive by nature |
| Policy and blocklists | Tampering disables enforcement |
| Audit trail | Needed to reconstruct what happened without accusing anyone wrongly |
| Backend availability | Loss degrades monitoring (not enforcement) |

**Explicitly not an asset, because it is never collected:** browsing history, page content,
messages, screenshots, keystrokes.

## 2. Actors

| Actor | Intent |
|---|---|
| Device holder (account owner) | Wants protection; may also want to disable it |
| Accountability contact | Wants trustworthy alerts, minimal exposure |
| Household member without account access | May be the person the protection is for; may resist it |
| Opportunistic attacker | Credential stuffing, token theft, scraping |
| Motivated device user | Attempts to uninstall, disable, or bypass enforcement |
| Malicious insider / operator | Self-hosted deployments put the operator in a powerful position |
| Network attacker | Interception, replay, downgrade |

## 3. Trust boundaries

1. **Device ↔ backend (internet).** Untrusted network, authenticated and signed requests.
   Everything the device reports is a claim, not a fact.
2. **Device app ↔ operating system.** The app cannot trust that its own components are
   running; verification is required before claiming protection.
3. **Backend ↔ notification providers (FCM/APNs/email).** Third parties see metadata and
   message content; minimize both.
4. **Contact ↔ backend.** Contacts are lightly authenticated (invitation token). They must
   see the minimum necessary.
5. **Operator ↔ data.** Self-hosting means the operator can read the database; this is
   disclosed, not hidden.

## 4. Threats and mitigations

| # | Threat | Impact | Mitigation | Residual risk |
|---|---|---|---|---|
| T1 | Forged heartbeat claims `PROTECTED` | False assurance | Device key signature, sequence + timestamp replay rejection, server-side state machine that never upgrades an unverified claim | Compromised device keystore still lies; treated as out of scope for a personal-security product |
| T2 | Replayed heartbeat or event | Skewed history, suppressed alerts | Monotonic sequence, skew window, idempotency keys | Clock manipulation by a rooted device |
| T3 | Token theft | Account takeover | Short access TTL, rotating refresh with reuse detection, revocation on logout/device removal | Malware on the device |
| T4 | Credential stuffing | Account takeover | Argon2id, rate limits, generic errors, no enumeration | Weak user passwords |
| T5 | User disables protection and hides it | False sense of safety | State reported honestly as `DISABLED`; contacts alerted only under explicit, configured policy; no accusation language | Honest reporting is the limit; covert counter-measures are prohibited |
| T6 | Uninstall or force-stop | Monitoring lost | `APP_REMOVED_OR_UNREACHABLE` after threshold; notification phrased as unknown cause | Cannot distinguish malice from breakage — and must not try |
| T7 | Policy tampering on device | Enforcement bypass | Signed policy artefact, version check, `POLICY_TAMPERED` only with local evidence | Rooted device |
| T8 | Contact list disclosure | Social harm | Access control, minimal fields, no browsing data, revocation | Email provider metadata |
| T9 | Invitation token interception | Unauthorized contact access | Single-use, expiring, hashed at rest, revocable, rate limited | Email account compromise |
| T10 | Notification spam / alert fatigue | Contacts ignore real alerts | Outbox dedup keys, per-window suppression, bounded retries | Provider duplication |
| T11 | Contact uses access to surveil the holder | Coercive monitoring | Scope limited to protection state and protection events; no content, no history; revocation by either party | Interpersonal dynamics are outside technical control |
| T12 | Coerced or covert installation | Abuse of the product | Enrollment requires informed consent on the device; documentation states this; no hidden install path | Cannot be enforced technically on a device the operator fully controls |
| T13 | Backend compromise | Mass data exposure | Minimize stored data, encrypted backups, least privilege, audit | Self-hosted operator has legitimate access |
| T14 | Downgrade / interception in transit | Credential and state exposure | HTTPS only, HSTS, certificate validation, no plaintext fallback | Compromised device trust store |
| T15 | Blocklist supply-chain poisoning or license violation | Wrong blocking, legal exposure | License/provenance review, signed artefacts, review before inclusion | Upstream list quality |
| T16 | iOS capability overpromise | Users believe they are protected when they are not | Feasibility gates documented; states reported honestly; no marketing claim of parity | Platform restrictions are real and unavoidable |

## 5. Abuse cases the design must resist

- Using Guardrail as a covert surveillance tool against an adult without consent.
- A contact demanding broader visibility than protection state.
- An operator reading household data for reasons unrelated to support.
- A device claiming `PROTECTED` because the app merely launched.

Each maps to a rule: consent at enrollment, minimal contact scope, disclosed operator
access, and device-side verification before any protected claim.

## 6. Out of scope

- Nation-state adversaries and physical device seizure.
- Jailbroken/rooted devices defeating local enforcement (detectable, not preventable).
- Content classification accuracy for the later on-device model.
- Legal compliance per jurisdiction — requires counsel, not engineering judgement.

## 7. Review triggers

Re-review this model when any of these happen: a new data field is stored; a new platform
capability is used; contact visibility expands; a third-party service is added; the
signature scheme changes; the product gains a managed/enterprise mode.
