# Guardrail — Final Frontend Design Review

**Date:** 14 November 2026  
**Status:** Final design/documentation revision complete; awaiting approval. No frontend implementation has begun.  
**Scope:** Design and documentation only, including verification against the implemented M1–M7 backend.

---

## 1. Outcome

The six required revision areas have been addressed:

1. The welcome, onboarding, Home, protection-detail, privacy, and platform copy now describe supported DNS-based blocking rather than claiming to filter all explicit content in every app.
2. The `OFFLINE_OR_UNREACHABLE` dashboard now separates the last applied policy from current enforcement. Policy version and last check-in are visible, rows are labelled as configuration, and “Current enforcement not verified” is explicit.
3. Unsubscribe is documented and rendered as a relationship revocation with retained contact details, not as deletion or a mere consent toggle.
4. The consent/permission vocabulary and the delivery-class vocabulary are separated, with the `filtering_unavailable` → `filtering` translation and the delivery-only `invitation` class documented.
5. Same-origin token-page hosting is recorded as the intended architecture. The required proxy routes do not exist in the repository, so hosting remains a release blocker rather than a claimed deployment.
6. Accessibility and responsive requirements now have explicit acceptance criteria. Only a static contrast calculation was performed; no browser, assistive-technology, or hardware validation is claimed.

The static board and all companion documents reflect these revisions. No unsupported product capability was added.

---

## 2. Files changed

All changes are within `docs/frontend-design/`.

| File | Change |
|---|---|
| `README.md` | Marked the package as the final revision; added the final-review deliverable and backend-verification note; updated review gates. |
| `01-experience-spec.md` | Bounded protection copy; revised offline Home and device-state semantics; corrected unsubscribe and invitation-restoration copy; clarified Activity and class mapping; added privacy scope. |
| `02-design-system.md` | Corrected state glyph contrast tokens; added offline-policy copy and policy-row semantics; added delivery vocabulary and token-page hosting note. |
| `03-api-screen-map.md` | Corrected unsubscribe semantics; added the exact consent/delivery class mapping; documented token URL construction and hosting requirements; added handoff discrepancies. |
| `04-accessibility-responsive.md` | Added measured state contrast, explicit 320 dp/200%/sheet/focus/safe-area acceptance criteria, keyboard requirements, and a statement that no tests were performed. |
| `05-open-questions.md` | Added verified M7 decisions; expanded Q-02 into a release blocker with evidence; corrected re-invite and invitation restrictions. |
| `design-review.html` | Updated welcome/onboarding/Home/privacy copy; rebuilt the offline policy block; removed invitation rows from Activity; corrected unsubscribe, invitation, and token-hosting copy; updated review notes. |
| `FINAL-REVIEW.md` | This report. |

No other file was intentionally modified.

---

## 3. Design corrections

### 3.1 Protection promise

The broad claim “Guardrail filters adult content on this phone” was removed from the design package.

The revised promise is bounded:

> Guardrail helps block known adult websites and supported DNS-based destinations on this phone. It can’t filter every app, network, downloaded file, or image inside an app.

The same limitation now appears in:

- Welcome and onboarding.
- Home’s last-applied-policy section.
- Protection details’ “what this does not cover” block.
- Privacy & data’s filtering-scope statement.
- Design-system disclosure requirements.
- Accessibility/content criteria.

“Adult content blocked” was replaced with “Known adult domains” and “Configured.” The interface no longer turns a policy flag into a claim that content inside an app was blocked.

### 3.2 Offline dashboard and device surfaces

The offline Home frame now shows:

- Heading: **Last applied policy**.
- Policy version: **v7**, in the hero and section.
- Last check: **12 min ago · 10:42 UTC**.
- Rows: **Known adult domains** and **Safe search**, each marked **Configured** in neutral grey.
- A persistent callout: **Current enforcement not verified.** The policy is configuration from the last report, not proof filtering is running. A missed check-in is not proof of tampering.

No row is green, says “On,” or implies current enforcement. The same distinction is specified for:

- `HOME-02`: “Last applied policy” / “Current enforcement not verified.”
- `HOME-03`: `GET /devices` has no policy version; list state is last reported.
- `DEV-01`: list states are last reported, not live.
- `DEV-02`: policy is last applied configuration; live state is a separate status read.

### 3.3 Unsubscribe semantics

Verified M7 behavior is now reflected consistently:

- Unsubscribe **revokes the contact relationship**.
- It sets `verification_status = revoked` and stamps `revoked_at`.
- It clears invitation and unsubscribe token material.
- It deletes queued `pending` / `retrying` notifications.
- It retains the contact record, contact PII, and the stored consent map.
- It does not recall a message already `handed_off` or `sent`.
- The owner must remove the revoked contact before inviting the same email again.
- There is no resend, restore, or reactivation endpoint.

`UNS-01`, `UNS-02`, `INV-02`, the destructive-action table, and the API map now say this. The success page no longer claims deletion, a generic “owner updated” event, or direct re-invitation.

### 3.4 Notification class terminology

The design now distinguishes:

| Purpose | Values |
|---|---|
| Contact consent / owner permission | `offline`, `tampered`, `filtering`, `disabled`, `recovery` |
| Delivery `class` | `offline`, `disabled`, `tampered`, `filtering_unavailable`, `recovery`, `invitation` |

Key rules:

- `filtering_unavailable` is a delivery class; it maps to the `filtering` consent and permission key.
- Preferences requests use only the five consent/permission keys.
- `invitation` is delivery-only. It has no consent key and no `List-Unsubscribe` header.
- Activity remains protection-alert delivery only. The API can return invitations; the UI filters them out and does not present them as alerts.
- `sent` means the SMTP relay accepted the message, not delivered or read.
- `handed_off` is an in-flight state, not a completed send.

### 3.5 Token pages

The intended same-origin URLs are documented:

- `{API_BASE_URL}/accountability/accept?contact_id=<uuid>&token=<opaque>`
- `{API_BASE_URL}/accountability/unsubscribe?token=<opaque>`

The pages are confirmation-first. Opening a link performs a GET and changes nothing. Acceptance and unsubscribe happen only through the POST routes. Tokens are captured into memory, removed with `history.replaceState`, and never rendered.

The required route, headers, and log-redaction rules are in `03-api-screen-map.md` §3.7 and `04-accessibility-responsive.md` §10. Hosting remains unconfirmed because no proxy configuration exists.

### 3.6 Accessibility

The specification now has explicit acceptance criteria for:

- 320 dp width.
- 200% font scaling.
- Scrollable sheet/dialog bodies with reachable sticky actions.
- TalkBack/VoiceOver labels and announcements.
- Keyboard-only operation and visible focus on the web token pages.
- Non-colour state distinctions.
- Contrast for all five protection states.
- 48 dp Android / 44 pt iOS touch targets.
- Reduced-motion behavior.
- Exact accessible timestamps.
- Safe-area and bottom-navigation behavior.
- No stale-policy claim of current enforcement.

Measured state text contrasts:

| State | Pair | Contrast |
|---|---|---|
| Protected | `#0B7A3B` on `#E6F6EC` | 4.86:1 |
| Partly protected | `#8A5A00` on `#FFF4DB` | 5.42:1 |
| Checking protection | `#0050AD` on `#EBF4FF` | 6.88:1 |
| Protection off | `#3F5073` on `#E8EFFB` | 6.97:1 |
| Not reporting | `#3A2A8F` on `#E7E0FF` | 8.65:1 |

`warning/500` on `warning/50` is only 1.90:1 and is no longer used for the 24 px state glyph. State glyphs use the 700 token.

**No accessibility test was performed.** No TalkBack, VoiceOver, Switch Access, keyboard, browser, 320 dp device, 200% font, or hardware test was run.

---

## 4. Backend files and tests inspected

### 4.1 Application and schema sources

- `backend/app/api/v1/accountability.py`
- `backend/app/api/v1/notifications.py`
- `backend/app/services/contact_service.py`
- `backend/app/services/notification_planner.py`
- `backend/app/services/notification_delivery.py`
- `backend/app/services/email_templates.py`
- `backend/app/services/email_adapter.py`
- `backend/app/schemas/contacts.py`
- `backend/app/models/accountability.py`
- `backend/app/models/constants.py`
- `backend/app/repositories/contacts.py`
- `backend/app/repositories/notifications.py`
- `backend/app/config.py`
- `backend/app/main.py`

### 4.2 Migrations inspected

- `backend/migrations/versions/e1f4d5a6b7c8_m7_contact_preferences.py`
- `backend/migrations/versions/c5d8b9e0f1a2_m7_contact_token_material.py`
- `backend/migrations/versions/f2a5e6b7c8d9_m7_account_pause.py`
- `backend/migrations/versions/b7c1a2d3e4f5_m7_outbox_integrity.py`
- `backend/migrations/versions/c8d2b3e4f5a6_m7_handoff_boundary.py`

These establish the per-owner normalized email uniqueness, stored consent/permission maps, account pause, token material, and the `handed_off` delivery state.

### 4.3 Tests inspected

- `backend/tests/integration/test_m7_contacts.py`
- `backend/tests/security/test_contact_tokens.py`
- `backend/tests/integration/test_m7_delivery.py`
- `backend/tests/integration/test_m7_outbox.py`
- `backend/tests/integration/test_m7_state_alerts.py`

Relevant assertions include:

- Withdrawal returns `204`, sets `verification_status = revoked`, and leaves no pending/retrying outbox rows.
- Unsubscribe tokens are random, hashed, single-use, and expire.
- Acceptance stores defaults and per-class consent.
- Owner permission updates do not alter contact consent.
- `filtering_unavailable` alerts are gated by the `filtering` consent and permission.
- Invitation and alert logs do not contain recipients or tokens.
- `sent` is the worker settlement status after provider handoff; no delivery/read receipt exists.

### 4.4 Unsubscribe behavior verified

`ContactService.withdraw()`:

1. Rate-limits by token hash.
2. Finds the contact by `unsubscribe_token_hash`.
3. Requires `verification_status == accepted`.
4. Rejects a missing or expired token with generic `400 invalid_token`.
5. Sets `verification_status = revoked` and `revoked_at = now()`.
6. Clears invitation hash/expiry, unsubscribe hash/expiry, and encrypted unsubscribe material.
7. Clears outbox token material and deletes `pending` / `retrying` outbox rows.
8. Commits without deleting the contact row or overwriting the stored consent map.
9. Returns `204`.

The contact therefore disappears from the eligible set, but remains visible to the owner as revoked until the owner removes it. Re-inviting the same normalized email is blocked by the per-owner unique key and `find_normalized()` check until the contact is deleted.

### 4.5 Invitation, decline, suspend, and delete

- **Accept:** requires a pending, unexpired, unused token; stores defaults plus submitted consent; sets `accepted`; clears the invitation token; creates the unsubscribe token.
- **Decline:** requires a pending token; sets `revoked`; clears token material and queued notifications.
- **Owner suspend:** sets `revoked`; clears tokens and queued notifications. There is no restore endpoint.
- **Owner delete:** hard-deletes the contact; outbox rows cascade. This is distinct from unsubscribe and suspend.
- **Invitation resend:** does not exist. A revoked contact must be removed before a new invitation can be created.

### 4.6 Notification eligibility and delivery

- Consent/permission defaults: `offline=true`, `tampered=true`, `filtering=false`, `disabled=false`, `recovery=false`.
- At invitation, both contact consents and owner permissions are seeded from that default map; the owner can later change only `owner_permissions`.
- Eligibility requires accepted/not-revoked status, email channel, contact consent, owner permission, an active unpaused account, device not revoked, and other server-side dedup/quota/state checks.
- `filtering_unavailable` uses the `filtering` key through `consent_key()`.
- Invitations use the `invitation` delivery class, are gated by pending/expiry/account/quota, and carry no unsubscribe URL.
- `sent` means the SMTP relay accepted the message. `delivered_at` is not a read receipt and remains unset.

### 4.7 Token generation and URL construction

- Invitation and unsubscribe tokens are 32 random bytes, stored as SHA-256 hashes; raw values are not returned by the API.
- The worker builds links directly from `API_BASE_URL` without an `/api/v1` prefix.
- Invitation token TTL defaults to 72 hours. Unsubscribe material defaults to 90 days and is rotated when missing or expired.
- The backend serves no GET HTML for either path.

---

## 5. Handoff discrepancies

`docs/frontend-api-handoff.md` was inspected and compared with the implementation.

| Handoff statement | Verified implementation | Resolution |
|---|---|---|
| Unsubscribe “withdraws all consent” | It also revokes the relationship, clears token material, deletes queued notifications, and retains the contact record and PII. | Updated `01`, `03`, `05`, and the board. The handoff’s phrasing is incomplete, not the implementation. |
| Delivery class list mixes consent and delivery terms | Consent/permission uses `filtering`; delivery uses `filtering_unavailable`. | Added a translation table and explicit UI labels. No backend enum was renamed. |
| `invitation` appears as a delivery class | `invitation` is delivery-only, with no consent key and no unsubscribe header. | Activity filters it out and documents it as an invitation, not an alert. |
| Same-origin pages must be supplied by a frontend/reverse proxy | No proxy route, Caddyfile, or `infrastructure/` directory exists; CORS is unconfigured. | Recorded as the intended architecture and a Q-02 release blocker. Not claimed as implemented. |

No other material discrepancy was found. The handoff remains a useful summary but is not sufficient by itself for the unsubscribe and class distinctions.

---

## 6. Token-page hosting decision and evidence

### 6.1 Evidence

- `notification_delivery.py` constructs links from `settings.api_base_url` at `/accountability/accept` and `/accountability/unsubscribe`.
- FastAPI registers only `/api/v1/accountability/*` POST routes and `/healthz`; there is no GET page route.
- `backend/app/main.py` configures no CORS middleware.
- `.env.example` leaves `CORS_ALLOWED_ORIGINS` empty and contains only development Caddy placeholders.
- `docs/architecture.md` lists Caddy/Nginx as “not configured in Phase 0; no hostname committed.”
- No `infrastructure/` directory or reverse-proxy configuration exists in the repository.
- `docs/m7-token-operations.md` requires that URLs and tokens never be logged.

### 6.2 Decision

The intended and only approved design is **same-origin hosting at `API_BASE_URL`**:

- `/accountability/*` → token-page web application.
- `/api/v1/*` → FastAPI.

This avoids CORS and keeps the token pages on the same origin as the POST endpoints.

### 6.3 Status

**Release blocker Q-02.** The route is not committed or tested. Email links emitted by M7 have no confirmed production destination until the proxy configuration exists.

Required before launch:

- Proxy routes for both token pages.
- `Referrer-Policy: no-referrer`.
- Self-only CSP, `frame-ancestors 'none'`, `base-uri 'none'`, `form-action 'self'`.
- `X-Content-Type-Options: nosniff`.
- `Cache-Control: no-store`.
- HSTS at the proxy.
- Query-string redaction in proxy, application, CDN, analytics, and crash logs.
- No third-party assets or scripts.

The pages remain confirmation-first and must never mutate on GET.

---

## 7. Verification performed

| Check | Result |
|---|---|
| HTML parse | No parse errors; no unclosed tags. |
| Duplicate HTML IDs | None. |
| Screen inventory vs. specification | 36 / 36; no missing or extra IDs. |
| Screen inventory vs. board | 36 / 36 unique screen IDs. |
| Phone frames | 37; Home has two state examples. |
| Local asset references | All resolve. |
| API path references in design docs | No unknown backend paths. |
| Document cross-links | No broken links. |
| Placeholder scan | No unresolved placeholders. |
| State contrast calculation | All five text pairs pass 4.5:1; warning 500 icon pair fails 3:1 and was replaced by warning 700. |
| Backend test execution | Not run in this revision; relevant tests were inspected. Backend was not modified. |
| Browser rendering | Not run. |
| TalkBack / VoiceOver / Switch Access | Not run. |
| 320 dp / 200% / hardware | Not run. |

The repository has no tracked commit baseline in this workspace; `git status` reports the tree as untracked. No backend, migration, test, configuration, brand-kit, PDF, or dependency file was written.

---

## 8. Remaining unresolved questions and release blockers

### P0

- **Q-01 — Inviter identity.** The link carries only `contact_id` and `token`; there is no lookup endpoint. The page uses cautious generic copy.
- **Q-02 — Token-page hosting.** Same-origin proxy routes are intended but not committed or tested. This is a release blocker.
- **Q-03 — One-click unsubscribe.** The adapter emits `List-Unsubscribe` but no `List-Unsubscribe-Post` contract. A mail client’s one-click POST will not match the JSON API.

### P1

- **Q-04 — Password policy/recovery.** No reset/change endpoint exists.
- **Q-05 — Account deletion/retention.** No account-deletion endpoint or approved retention schedule.
- **Q-06 — Legal copy and support.** Privacy policy, terms, support URL, and final retention copy need approval.
- **Q-07 — Android minimum version and battery guidance.**
- **Q-08 — Managed/Device Owner mode.** API accepts only `consumer` enrollment.
- **Q-09 — Push/SMS.** Email only; no push UI.
- **Q-10 — Current-device identity.** Needs locally persisted `device_id`; no session binding exists.
- **Q-11 — Support/escalation path** for disabled accounts and repeated setup failure.

### Validation still required

- Android `VpnService`/Keystore behavior and background scheduling.
- iOS capability parity and actual platform state.
- 320 dp, 200% font, sheet scrolling, safe areas, TalkBack, VoiceOver, Switch Access, keyboard, reduced motion.
- Contrast on the implemented composited colours, not only the static token calculation.
- Real reverse-proxy routing and header verification.

---

## 9. Confirmations

- No frontend application code, Android/IOS app, Compose, SwiftUI, React, or production component library was created.
- No backend application code, schema, migration, test, email template, or configuration was modified.
- No API behavior or contract was changed.
- No dependency was added or upgraded.
- No Guardrail brand-kit file or original engineering specification was modified.
- No commit, stage, push, or deployment was performed.
- No real email, SMTP provider, external notification provider, or production data was touched.
- No secret was opened, printed, or added. Only non-secret configuration examples and source code were inspected.
- The static HTML review board imports Google Fonts for review convenience only. This is not a production token-page asset and must not be copied into either token page.
- The design package remains stopped at design review; implementation requires separate approval.
