# Guardrail — Open Questions and Implementation Dependencies

**Status:** Decisions needed before frontend implementation. None of these items authorizes a
backend change in this phase.

## 1. Blocking product/API decisions

| ID | Priority | Question | Why it blocks | Current design handling |
|---|---|---|---|---|
| Q-01 | P0 | How should the invitation page identify the inviter? The email contains `inviter_email`, but the link carries only `contact_id` and `token`, and there is no GET lookup endpoint. | A generic “someone invited you” page is less trustworthy and may reduce acceptance. Adding inviter data to the URL leaks PII and is not acceptable. | Generic cautious copy: “A Guardrail user listed this email… Only continue if you recognise this invitation.” |
| Q-02 | P0 | Where will the consent and unsubscribe pages be hosted, and how does the backend emit links to them? M7 emits `{API_BASE_URL}/accountability/accept?...` and `{API_BASE_URL}/accountability/unsubscribe?...`; FastAPI serves only POST JSON under `/api/v1`, no GET HTML. | Email links cannot open a usable page in production without a committed reverse-proxy route. `docs/architecture.md` lists Caddy/Nginx as unconfigured; `infrastructure/` is absent. CORS is unconfigured. | **Release blocker.** Intended design is same-origin: proxy `/accountability/*` to the web app and `/api/v1/*` to FastAPI at `API_BASE_URL`. Do not claim this is deployed or tested. |
| Q-03 | P0 | Should `List-Unsubscribe-Post` one-click be supported? The adapter emits a `List-Unsubscribe` URL but no one-click POST contract. | Mail clients may POST to a URL that expects a JSON body and show a broken unsubscribe. | `UNS-01` is a confirmation page only. No claim of mail-client one-click support. |
| Q-04 | P1 | What are the password policy and recovery path? No reset/change endpoint exists. | Auth screens cannot offer “Forgot password?” and account management is incomplete. | Omit reset/change; no invented strength meter or recovery flow. |
| Q-05 | P1 | Is account deletion required for MVP, and what is the retention/anonymisation policy? | Settings cannot truthfully promise deletion. Privacy copy depends on it. | Omit destructive account action; flag unavailable until decided. |
| Q-06 | P1 | What legal privacy policy, terms, support URL, and data-retention copy are approved? | `SET-02`, Welcome footer, and error/help links cannot ship with draft legal text. | Mark privacy copy as draft; no fake URLs or support address. |
| Q-07 | P1 | What is the official minimum Android version, and which battery-optimisation guidance is approved? | Onboarding reliability copy and “keep running” guidance depend on it. | Design avoids version-specific claims; no extra permission prompts. |
| Q-08 | P1 | Will managed/Device Owner mode be exposed in this release? | The API currently accepts only `consumer` enrollment. | No managed-mode screens or claims. |
| Q-09 | P1 | Is push/SMS in scope for this frontend phase? | Notification settings currently support email only; adding push UI would invent an endpoint. | Email-only preferences and delivery status. |
| Q-10 | P1 | Should the app show a “current device” identity source? There is no device binding on the account session. | “This phone” labeling may need a locally persisted device ID; removal does not end the session. | Store the enrolled `device_id` locally and label “This phone”; never infer from session. |
| Q-11 | P2 | What is the support/escalation path for a disabled account or repeated setup failure? | `AUTH-04` and setup errors have no support link. | Generic copy; no invented contact channel. |
| Q-12 | P2 | Should event history be added before frontend implementation? | “Protection activity” is limited to email delivery, not device events. | ACT-01 is explicitly alert activity only; ACT-02 explains classes. |

## 1.1 Verified M7 decisions

These are no longer open; they are recorded from the implementation and tests.

| ID | Verified behavior |
|---|---|
| R-01 | Unsubscribe marks the contact `revoked`, stamps `revoked_at`, clears invitation and unsubscribe token material, and deletes queued notifications. It retains the contact record, PII, and stored consent map. It is not a contact deletion and not merely a consent toggle. |
| R-02 | Consent and owner permissions use `offline`, `tampered`, `filtering`, `disabled`, `recovery`. Delivery uses `filtering_unavailable` for the filtering class and translates it to `filtering`. `invitation` is delivery-only. |
| R-03 | A revoked contact cannot be invited again until the owner removes the contact. There is no resend, restore, or reactivation endpoint. |
| R-04 | `sent` means the SMTP relay accepted the message. It does not mean delivered or read. `handed_off` is an in-flight state. |

## 2. Design decisions to approve

| ID | Decision | Recommended option | Alternative |
|---|---|---|---|
| D-01 | State labels | Protected / Partly protected / Checking protection / Protection off / Not reporting | Technical state names as primary labels |
| D-02 | Disabled colour | Neutral slate, not error red | Amber/red “warning” treatment |
| D-03 | Navigation | Four tabs: Home, Activity, Contacts, Settings | Five tabs with Devices as a root |
| D-04 | Activity scope | Alert delivery + explainer only | Blocked/empty “event timeline” placeholder |
| D-05 | Account identity | Locally known email only | Add `/me` endpoint (requires API change; not proposed here) |
| D-06 | Invite context | Generic cautious copy until Q-01 resolved | Add inviter name/email to URL (rejected: PII leakage) |
| D-07 | Contact ending | “Suspend” + “Remove permanently” as separate actions | Single “remove” action |
| D-08 | Device removal copy | Explicitly states no remote disable and no contact alert | Softer “remove from account” wording |
| D-09 | Paused alerts | Account-wide, confirmed, protection unaffected | Per-contact pause only |
| D-10 | Token pages | Minimal, no third-party assets, POST-only confirmation | Embedded in authenticated app shell |

## 3. Implementation dependencies (not started)

### 3.1 Client platform

- Android toolchain, minimum SDK decision, Compose design-system implementation, and physical
  device testing are not available in this environment.
- Device key generation and ES256-DER signing remain **REQUIRES VALIDATION** per ADR-0004.
  The UI must not claim hardware-backed keys until verified.
- Secure storage for refresh tokens and any cached PII must be selected and threat-reviewed.
- Background heartbeat scheduling and VPN lifecycle need platform validation. The UI must
  display server-evaluated state, not assume the service is running.

### 3.2 Web token pages

- **RELEASE BLOCKER:** commit and test the same-origin proxy routes. `/accountability/accept`
  and `/accountability/unsubscribe` must serve the web pages; `/api/v1/*` must proxy to
  FastAPI. No Caddy/Nginx or other proxy configuration exists in this repository.
- Add `Referrer-Policy: no-referrer`, a self-only CSP, `X-Content-Type-Options: nosniff`,
  `Cache-Control: no-store`, and HSTS at the proxy.
- Redact query strings from proxy, application, CDN, analytics, and crash logs.
- Need legal review of consent wording and privacy copy.
- Need a decision on no-JavaScript behavior and mail-client prefetch. The page must never
  mutate on GET.

### 3.3 Backend/API (not changed here)

The following would require separate approval and are not part of this design phase:

- invitation context lookup for the consent page;
- event history read endpoint;
- invitation resend/re-invite;
- push/SMS registration;
- password reset/change and account deletion;
- `/me` profile;
- pagination/filtering;
- CORS policy, if token pages are cross-origin;
- one-click unsubscribe contract.

### 3.4 Content and brand

- Final legal/privacy copy.
- Support URL and escalation process.
- Approved platform capability copy for iOS.
- Final accessibility audit and contrast verification for new tints.
- Screenshot/visual QA on real devices; the HTML board is not a substitute.

## 4. Accepted design limitations

These are intentional for Phase 1 and must remain visible in review:

1. No event timeline. Activity means alert delivery.
2. No contact account or self-service preference centre.
3. No inviter identity on the consent page.
4. No resend; the owner must remove a revoked contact before inviting the same email again.
5. No push/SMS.
6. No password recovery or account deletion.
7. No device rename or pairing code.
8. No claim that removal remotely disables filtering.
9. No claim that “sent” means delivered or read.
10. No guarantee that protection is absolute.

## 5. Approval checklist

- [ ] Approve the five-state language and neutral disabled treatment.
- [ ] Approve the four-tab information architecture.
- [ ] Approve alert-activity scope and the explicit no-event-history limitation.
- [ ] Approve the consent and unsubscribe page model.
- [ ] Resolve Q-01 and Q-02 before implementation planning. Q-02 is the token-page hosting
  release blocker.
- [ ] Confirm the verified unsubscribe and notification-class language.
- [ ] Confirm legal/privacy copy owner and review date.
- [ ] Confirm the platform capability copy owner for iOS.
- [ ] Authorize a separate implementation phase only after this review.
