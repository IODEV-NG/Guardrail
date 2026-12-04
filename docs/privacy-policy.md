# Guardrail — Privacy Policy (Draft)

> **DRAFT — NOT PUBLISHED, NOT LEGAL ADVICE.**
> This is an engineering-authored description of intended data behaviour, written so the
> product does not drift from its privacy promises. It has **not** been reviewed by counsel,
> does not cover jurisdiction-specific obligations (GDPR, CCPA, COPPA, and others), and must
> not be shown to users. Publication requires legal review and a product decision.
> Open questions are listed in §9 and in [`decisions.md`](decisions.md).

## 1. Who this describes

Guardrail is software for reducing exposure to pornography, explicit media, adult websites,
and adult advertising on a mobile device, and for informing trusted contacts when that
protection becomes unavailable or degraded. It is intended to be self-hosted: the party
operating the backend may be the user, a household, or an organization, not necessarily the
software authors.

Because deployments are self-hosted, the operator of a given deployment is the party that
holds the data described below. This document describes what the software stores and what
it deliberately does not.

## 2. What Guardrail does not collect

This list is a product commitment, not a configuration option:

- No browsing history, visited URLs, page titles, or search queries.
- No traffic content, packet payloads, or TLS interception; no certificates are installed.
- No screenshots, keystroke logs, message contents, or conversation monitoring.
- No Accessibility-service data collection.
- No contacts, photos, files, or location history.
- No advertising identifiers, and no behavioural advertising or profiling.

## 3. What Guardrail does collect

| Data | Purpose | Notes |
|---|---|---|
| Account email and credential hash | Sign-in, account recovery | Password stored only as an Argon2id hash |
| Device record: platform, app version, device public key, enrollment time | Policy delivery, signed reports, revocation | Public key only; private key never leaves the device |
| Protection state and heartbeat metadata: protection state, VPN state, policy version, network type (e.g. Wi-Fi/mobile), timestamps, sequence number | Knowing whether protection is working and alerting contacts when it is not | Network type is a coarse category, not an SSID or IP-derived location |
| Protection events (e.g. protection disabled, VPN disconnected, filtering unavailable, device offline/unreachable) | Accountability reporting and history | Event type, time, and the state transition — no domains |
| Custom allow/block entries the user creates | Applying the user's own policy | User-authored, user-visible, deletable |
| Accountability contact details: email address, invitation and consent state | Sending invitations and alerts | Provided by the account holder |
| Notification delivery outcomes | Reliability of alerts | Provider response codes and timestamps |
| Audit records of security-relevant actions | Accountability and incident reconstruction | Actor, action, target, result, timestamp |

## 4. What accountability contacts can see

A contact who accepts an invitation sees only:

- whether protection is currently active, degraded, disabled, or unknown/unreachable;
- protection events and alerts within the scope the account holder configured;
- the device name the account holder chose.

Contacts never see browsing data, content, credentials, custom allow/block lists, or other
contacts. Either party can end the arrangement; revocation takes effect immediately.

## 5. Legal basis, consent, and the device holder

- Enrollment happens **on the device, with the holder informed**. Guardrail does not support
  covert installation.
- Where protection is set up by a parent or guardian for a minor's device, the operator is
  responsible for the consent and disclosure obligations that apply in their jurisdiction.
  The software reduces what is collected; it does not remove that responsibility.
- Uninstalling the app stops collection from that device. The operator may still hold
  historical records already stored.

## 6. Retention

| Data | Intended retention | Status |
|---|---|---|
| Protection events | Bounded window (to be decided) | **OPEN** |
| Heartbeat metadata | Short rolling window | **OPEN** |
| Audit records | Longer, security-driven window | **OPEN** |
| Account and device data | Until account deletion or device removal | Draft |
| Backups | Rolling, encrypted, expiring | **OPEN** |

No retention period may be invented in code before it is decided here.

## 7. Sharing

- Notification providers (push and email) receive the minimum needed to deliver a message:
  the destination address/token and the alert text.
- No data is sold, rented, or shared for advertising.
- No third-party analytics or tracking SDKs in the mobile apps.
- A self-hosted operator may be legally compelled to disclose data they hold; the software
  cannot prevent that, and users should know it.

## 8. Security

Credentials are hashed with Argon2id, tokens rotate, device reports are signed, transport is
HTTPS-only, and backups are encrypted. No system is perfectly secure; details and known gaps
are in [`security.md`](security.md).

## 9. Open questions requiring decision

1. Concrete retention windows for events, heartbeats, audit records, and backups.
2. Whether IP addresses are stored for rate limiting, and for how long.
3. Data export and deletion mechanics for self-hosted deployments.
4. Which email provider sends invitations and alerts, and what metadata it retains.
5. Age policy: minimum age, and guardian-operated device handling.
6. Whether a hosted option will exist at all; if so, this document needs a controller
   section.
7. Jurisdiction-specific notices and the review that produces them.
