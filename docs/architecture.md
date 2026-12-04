# Guardrail — Architecture

**Status:** Initial design, Phase 0. No component described here is implemented.
**Source of truth:** `Guardrail — Core Product & Engineering Specification.pdf` (v1.0 Draft)
and `AGENTS.md`. Where this document and the specification disagree, the specification
wins and the discrepancy is recorded in [`decisions.md`](decisions.md).

Items marked **INFERRED** were reconstructed from a text extraction that lost table
layout; they must be confirmed against the PDF before they become contracts.
Items marked **REQUIRES VALIDATION** are design proposals whose platform assumptions have
not been tested on a device.

---

## 1. System context

Guardrail has three deployables and one shared policy artefact:

| Component | Responsibility |
|---|---|
| Android app (Kotlin, Jetpack Compose) | Enrollment, UI, local DNS filtering via `VpnService`, protection state monitoring, heartbeat, event reporting, notification handling |
| iOS app (Swift, SwiftUI) | Enrollment, UI, Screen Time / Network Extension enforcement where platform capability allows, heartbeat, event reporting |
| Backend (Python, FastAPI) | Identity, device registry, policy distribution, heartbeat and event ingestion, accountability contacts, notification dispatch, audit |
| Filtering policy + blocklists | Versioned, signed data consumed by devices; language-neutral semantics |

**Central boundary:** the **device owns enforcement**; the **backend owns identity, policy
distribution, accountability, monitoring, notifications, and audit**. Backend availability
never gates a DNS decision. A device with the latest policy continues enforcing with no
network at all.

## 2. Component view

```
ANDROID (Kotlin)                              BACKEND (self-hosted)
┌──────────────────────────────┐             ┌────────────────────────────────────┐
│ Compose UI                   │             │ FastAPI  /api/v1                   │
│  onboarding, status,         │   HTTPS     │  auth · devices · protection       │
│  contacts, settings          │ ──────────► │  accountability · events           │
│                              │             │  notifications                     │
│ VpnService                   │             │                                    │
│  ├ VpnInterfaceManager       │             │ SQLAlchemy 2 + Alembic             │
│  ├ PacketRouter              │             │        │                           │
│  ├ DNSRequestParser          │             │        ▼                           │
│  ├ DomainPolicyEngine ◄──────┼── policy    │   PostgreSQL        Redis          │
│  ├ DNSResolver (upstream)    │   cache     │                                    │
│  ├ PolicyRepository ─────────┼─────────────┤ ARQ worker                         │
│  ├ ProtectionStateMonitor    │             │  ├ heartbeat evaluation            │
│  └ HeartbeatReporter         │             │  ├ event processing + dedup        │
└──────────────────────────────┘             │  ├ notification outbox → push/email │
                                             │  └ cleanup / maintenance           │
IOS (Swift) — Phase 5, feasibility-gated     │ Audit log                          │
Screen Time · ManagedSettings ·              └────────────────────────────────────┘
NetworkExtension DNS proxy · MDM
```

### 2.1 Backend layering

Transport → service → repository → model. Business rules live in services, not in route
handlers; routes validate input, authenticate, authorize, and map errors. Workers reuse the
same service layer as the API rather than duplicating business logic.

### 2.2 Device-side layering (Android)

`VpnService` captures DNS traffic only — no TLS interception, no payload inspection, no
browsing history. The DNS path is local and synchronous with respect to the policy cache:
`DNSRequestParser` → `DomainPolicyEngine` → allow (resolve upstream) or block (synthetic
response). Policy refresh happens off the packet path.

## 3. Technology stack

| Layer | Choice | Notes |
|---|---|---|
| Backend | Python, FastAPI, SQLAlchemy 2, Alembic, Pydantic | Per specification |
| Database | PostgreSQL | Schema in §5 |
| Cache / queue backing store | Redis | Rate limits, ephemeral state, ARQ queue |
| Worker | **ARQ** | Approved by Phase 0 kickoff. **Correction (X1):** the specification names no worker framework, so this is a free choice, not a deviation — see `decisions.md` ADR-0002 |
| Auth | JWT access tokens + rotating refresh tokens; Argon2id password hashing | §12 of the specification |
| Notifications | Email for accountability contacts | No FCM/APNs transport exists; push is unresolved (PLAN-09). Email provider **undecided** |
| Android | Kotlin, Jetpack Compose, `VpnService`, native packet handling, Room, Android Keystore, WorkManager, OkHttp, kotlinx.serialization | Per specification |
| iOS | Swift, SwiftUI, Screen Time (`FamilyControls`/`ManagedSettings`), `NetworkExtension`, Keychain, `BGTaskScheduler` | Feasibility-gated — see `ios-enrollment.md` |
| Reverse proxy / TLS | Caddy or Nginx | Not configured in Phase 0; no hostname committed |
| Packaging | Docker Compose for self-hosting | No deployment performed |

## 4. Repository structure (planned)

Per specification §5, with the additions noted in `decisions.md`:

```
backend/
  app/
    main.py  config.py  database.py  dependencies.py
    middleware/
    api/v1/{auth,devices,protection,contacts,events,notifications}/
    models/  schemas/  services/  repositories/
    workers/  security/
    tests/
  migrations/            Alembic
  pyproject.toml  Dockerfile
android/   app  vpn-engine  filtering  device-management  data  domain  ui  tests
ios/       Guardrail  Protection  NetworkExtension  ScreenTime  Tests
filtering/ blocklists  allowlists  categories  policy-schema  scripts
infrastructure/ docker-compose.yml  caddy/  monitoring/  backup/  deployment/
docs/      (this documentation set)
```

## 5. Data model

**Correction (X3):** §11 (11.1–11.6) defines **six** tables. Phase 0's claim of seven,
including `audit_logs`, was wrong. Three tables below are additions required by the approved
Phase 1 scope or by stated non-functional requirements, and are labelled as such.

**Specified tables**

| Table | Purpose |
|---|---|
| `users` | Account identity, credential hash, status |
| `devices` | Device registry: platform, public key, enrollment state, protection state, policy version, last heartbeat |
| `protection_policies` | Versioned policy documents, per device or per user scope (**scope REQUIRES confirmation**) |
| `protection_events` | Protection state transitions and failures, deduplicated |
| `accountability_contacts` | Trusted contacts, invitation state, notification preferences |
| `notification_outbox` | Durable outbound notification queue with retry state |

**Additions required by stated requirements**

| Table | Why |
|---|---|
| `refresh_tokens` | Rotating refresh tokens must be stored hashed with family/reuse detection (§12.2) |
| `devices.last_sequence`, `devices.last_seen_at` | Replay rejection and staleness evaluation for heartbeats (§12.2, NFR offline/unreachable semantics) |
| `notification_outbox.dedup_key` (unique) | One alert per device/event/window; prevents contact spam when protection flaps |
| `accountability_contacts.invite_token_hash`, `invite_expires_at` | Hashed, single-use, expiring invitations (kickoff decision 6) |
| `audit_logs` | Security-relevant actions (approved Phase 1 scope). **Not specified** — §11 defines no audit table. Never contains secrets or browsing data |
| `device_keys` | Key rotation and revocation, impossible with a single `devices.public_key` column (ADR-0004) |

Full DDL is **not** written in Phase 0. Column-level detail from the specification's schema
section was lost in extraction and is **INFERRED**; the migration in Phase 1 must be
reviewed against the PDF first.

## 6. Protection state semantics

These five states are distinct and must never be collapsed into a boolean.

| State | Meaning | How it is established |
|---|---|---|
| `PROTECTED` | Enforcement is active and the device can verify it: VPN/filter running, policy current, all configured layers applied | Device-side verification, reported in a signed heartbeat |
| `DEGRADED` | Enforcement is partially active: some layer unavailable (e.g. safe search or platform restrictions off), or policy is older than the configured tolerance | Device-side verification of a partial condition |
| `UNVERIFIED` | The app believes protection should be on but the device has not confirmed the enforcing components (e.g. immediately after boot, or a state restored from storage) | Claim pending verification; shown as unknown, never as on |
| `DISABLED` | Protection was turned off by the user or the operating system, intentionally | Device report or explicit policy state |
| `OFFLINE_OR_UNREACHABLE` | No recent heartbeat. Cause unknown. | Backend staleness threshold; no device evidence |

**Rules**

1. `PROTECTED` requires device-side verification. The backend may not infer it from a
   heartbeat that merely says the app is installed.
2. Missing telemetry yields `OFFLINE_OR_UNREACHABLE` — never `POLICY_TAMPERED`, never a
   tamper accusation, never a "protection removed" notification to contacts.
3. `POLICY_TAMPERED` is emitted only from device-detected evidence (e.g. policy hash
   mismatch or a failed local integrity check), not synthesized by the backend.
4. Fail-closed may only be claimed when the operating system confirms lockdown; otherwise
   the state is `DEGRADED` or `UNVERIFIED`.
5. Transitions are recorded as events; the newest verified observation wins, and stale
   observations are not replayed over newer ones.

## 7. Filtering architecture

Four enforcement layers, evaluated locally:

1. **Domain filtering** — block categories, curated lists, known adult domains and proxies.
2. **Safe search and restricted modes** — search-engine and YouTube restrictions.
3. **Platform restrictions** — OS-level controls and device-management policy where available.
4. **On-device classification** (later milestone) — no traffic inspection, no history.

Request pipeline: **normalize** → **allowlist** (explicit, approved exceptions) → **blocklist**
→ **category** → **resolve or block**.

**Policy document (language-neutral).** Field names below are transcribed from the
specification §6.4 and must be confirmed:

```json
{
  "policy_version": 1,
  "adult_content": "block",
  "adult_ads": "block",
  "safe_search": true,
  "youtube_restricted_mode": true,
  "known_proxies": true,
  "custom_allowlist": [],
  "custom_blocklist": [],
  "fail_mode": "fail_closed_when_enforced",
  "updated_at": "2026-11-04T00:00:00Z"
}
```

**Correction (X6):** category fields recover as `"block"` strings, not booleans, and the
document carries `updated_at`. The value list is column-scrambled in extraction — confirm the
per-field types against the PDF before the schema becomes a release gate.

**Single source of truth for semantics.** Enforcement is native on each platform, so the
decision function is specified once and implemented three times:

- `filtering/policy-schema/` — JSON Schema plus language-neutral conformance vectors
  (given a normalized domain and a policy, the expected decision).
- Kotlin (device), Swift (device), and a Python reference implementation (tests, ingestion
  validation, CI).

Any engine that disagrees with the vectors is wrong. This avoids porting a Python snippet
onto a phone while keeping one authoritative definition of correct behaviour.

**Blocklists.** No list is vendored or redistributed without recorded license, provenance,
redistribution rights, and review. Ingestion produces a normalized, versioned, signed
artefact that devices can verify.

## 8. Deployment topology (planned, not performed)

Docker Compose services: `api`, `worker`, `scheduler`, `postgres`, `redis`, `caddy`,
`monitoring`. Requirements carried from the specification: automated migrations, health
checks, structured logs, encrypted daily backups with a tested restore path, automatic TLS,
and alerting when the backend itself fails.

No hostname, provider, or region is committed. Development values are placeholders in
`.env.example`.

## 9. Non-goals

- TLS interception, certificate pinning bypass, or traffic decryption.
- Browsing-history collection, screenshot capture, keystroke logging, or conversation
  monitoring at any layer, including logs and metrics.
- Accessibility-service surveillance.
- Covert installation or enrollment without explicit, informed consent of the device holder.
- A central VPN that routes all user traffic through Guardrail infrastructure.
- Server-side AI inference in the MVP.

## 10. Open architectural questions

Tracked as decisions in [`decisions.md`](decisions.md): worker queue choice versus the
specification, device signing algorithm, policy scope (per device vs per user), invitation
delivery channel, notification provider selection, and the exact API route table.
