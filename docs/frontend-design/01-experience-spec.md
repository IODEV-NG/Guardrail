# Guardrail — Frontend Experience Specification

**Status:** Design review draft, Phase 1. No implementation.
**Companion files:** `02-design-system.md`, `03-api-screen-map.md`,
`04-accessibility-responsive.md`, `05-open-questions.md`, `design-review.html`.

---

## 1. Experience rules

These rules are testable requirements for every screen.

1. **State before reassurance.** The current protection state and the time of its last
   evidence appear before any supportive copy.
2. **Five states, never a boolean.** `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, and
   `OFFLINE_OR_UNREACHABLE` always have distinct labels, icons, explanations, and actions.
3. **Evidence is bounded.** “Protected” means the device verified its filtering components
   at the last check. It never means “safe from everything.”
4. **Missing data is not an accusation.** No screen turns a late heartbeat, an offline
   device, or a revoked token into tampering, relapse, or blame.
5. **No surveillance content.** No domains, URLs, page titles, search terms, app names,
   screenshots, message content, or “what was blocked” history. The only event detail
   available is an alert class and its delivery state.
6. **No dark patterns.** No pre-checked marketing consent, no disguised destructive action,
   no countdown pressure, no guilt copy, no repeated nagging.
7. **Consent is two-sided.** A contact receives an alert class only when both the contact
   consent and the owner permission are on. The UI must not imply otherwise.
8. **Pause is not protection off.** Account pause stops future alert handoffs; it does not
   change device protection and cannot recall a sent message.
9. **Permissions are explained first.** The system VPN dialog is preceded by a plain-language
   rationale. No Accessibility, device-admin, or covert permission is requested.
10. **Destructive actions are explicit.** Suspending a contact, removing a contact, removing a
    device, pausing alerts, and unsubscribing state what is lost, what is not, and whether it
    can be undone.
11. **Tokens stay out of view.** Invitation and unsubscribe tokens are read from the URL,
    never rendered, never logged, and are removed from the address bar after capture.
12. **Unavailable features are absent, not faked.** No disabled “coming soon” controls for
    endpoints that do not exist.

---

## 2. Screen inventory

| ID | Surface | Purpose | Auth |
|---|---|---|---|
| AUTH-01 | Welcome | Establish brand, promise, and entry points | None |
| AUTH-02 | Create account | Register with email and password | None |
| AUTH-03 | Sign in | Authenticate and restore session | None |
| AUTH-04 | Session interrupted | Recover from expired/reused session or disabled account | None |
| ONB-01 | What Guardrail does | Informed consent before device setup | Bearer |
| ONB-02 | Name this device | Name the device and confirm platform metadata | Bearer |
| ONB-03 | Enable protection | Explain the VPN permission before the OS dialog | Bearer |
| ONB-04 | Setting up | Register key/device, fetch policy, verify state | Bearer |
| ONB-05 | Setup result | Show first verified state and next action | Bearer |
| ONB-06 | Invite someone | Explain trusted contacts and offer first invite | Bearer |
| HOME-01 | Dashboard | Immediate state, evidence, layers, contacts, recent alerts | Bearer |
| HOME-02 | Protection details | Explain state, timestamps, policy, and limits | Bearer |
| HOME-03 | Device selector | Switch the device shown on Home | Bearer |
| HOME-04 | State guide | Define all five states without alarming language | Bearer |
| CONT-01 | Trusted contacts | Manage accepted, pending, and ended contacts | Bearer |
| CONT-02 | Invite contact | Send an invitation by name and email | Bearer |
| CONT-03 | Contact detail | See status, consent, owner permissions, recent alerts | Bearer |
| CONT-04 | Contact action dialogs | Suspend or permanently remove a contact | Bearer |
| INV-01 | Invitation review | Contact reviews consent classes before accepting | Contact token |
| INV-02 | Invitation accepted | Confirm acceptance and explain withdrawal | None |
| INV-03 | Invitation problem | Generic invalid/expired/used/error state | Contact token |
| ACT-01 | Alert activity | Show recent alert delivery attempts | Bearer |
| ACT-02 | Alert types | Explain triggers, meaning, and limits | Bearer |
| NOTIF-01 | Alert preferences | Pause alerts and set owner permissions per contact | Bearer |
| NOTIF-02 | Pause confirmation | Confirm account-wide pause with consequences | Bearer |
| DEV-01 | Devices | List active and removed devices | Bearer |
| DEV-02 | Device detail | Show identity, versions, verified state, removal | Bearer |
| DEV-03 | Add a device | Explain setup on another phone; no invented pairing | Bearer |
| DEV-04 | Remove confirmation | Confirm device revocation | Bearer |
| SET-01 | Settings | Account, protection, privacy, and sign-out hub | Bearer |
| SET-02 | Privacy & data | Plain-language collection and control summary | None |
| SET-03 | Account | Locally known account identity and session action | Bearer |
| SET-04 | Sign out confirmation | Confirm local and server session handling | Bearer |
| UNS-01 | Unsubscribe review | Contact confirms withdrawal of all consent | Unsubscribe token |
| UNS-02 | Unsubscribed | Confirm withdrawal and next step | None |
| UNS-03 | Unsubscribe problem | Generic invalid/expired/used/error state | Unsubscribe token |

**Not designed as working screens:** password reset, email verification, invitation
resend, contact account/preferences portal, push/SMS settings, event timeline, account
deletion, password change, and device rename. The API does not implement them.

---

## 3. User journeys

### J1 — First run to first protected state

`AUTH-01 → AUTH-02 → AUTH-03 → ONB-01 → ONB-02 → ONB-03 → ONB-04 → ONB-05 → ONB-06 → HOME-01`

- Account creation returns the same `202` whether the email is new or existing. The app
  moves to sign-in; it never says “check your inbox,” because no verification email exists.
- Device setup registers only after the user has seen the explanation and granted the
  Android VPN consent. Abandoning setup before consent creates no server device.
- `ONB-04` ends only when a signed heartbeat yields a server-evaluated state. A failed
  heartbeat never displays “Protected.”
- `ONB-06` is skippable. Skipping does not reduce protection; it only means no one is
  notified about future state changes.

### J2 — Returning user

`AUTH-03 → (refresh stored session) → HOME-01`

- If the access token is still valid, launch goes directly to `HOME-01` with a cached
  last-known state while `GET /protection/status` refreshes.
- If refresh succeeds, the user continues without a flash of the sign-in screen.
- If refresh returns `401 token_reuse_detected`, the app clears all local tokens and shows
  `AUTH-04`. This is a security event, not a normal expiry.
- If there are no active devices, launch goes to `ONB-01`.

### J3 — Understanding a non-protected state

`HOME-01 → HOME-02 → HOME-04 → recovery action → HOME-01`

- The hero explains the state in one sentence and gives one primary action.
- `HOME-04` defines all five states so the user can distinguish “off” from “not reporting.”
- “Check again” re-fetches status. It never fabricates a state change.
- For `DISABLED`, the action opens the app’s protection-enable flow and the system VPN
  prompt if needed. For `OFFLINE_OR_UNREACHABLE`, the action re-checks and offers device
  troubleshooting; it never suggests the user “tampered” with anything.

### J4 — Invite and accept a trusted contact

Owner: `CONT-01 → CONT-02 → invitation sent → CONT-01/03`.
Contact: email link → `INV-01 → INV-02`.

- The owner sees only `pending`, the masked confirmation of the address, and the expiry.
- The raw invitation token is never returned to the app. The invitation email is sent by
  the worker; the success sheet says “Invitation email requested,” not “delivered.”
- The contact page has no owner/account data endpoint. It uses cautious generic copy and
  asks the person to continue only if they recognise the invitation.
- Acceptance is POST-only after a review screen, so link scanners cannot consent.
- The contact does not create a Guardrail account and cannot sign in later.

### J5 — Change alert permissions or pause alerts

`SET-01 → NOTIF-01 → (pause confirmation) → NOTIF-01 → HOME-01`

- Each permission has two independent gates: the contact’s consent and the owner’s
  permission. The UI shows both states and computes the effective result.
- Pausing is account-wide for future handoffs. `NOTIF-02` states that protection continues
  and already-sent mail cannot be recalled.
- Saving is explicit. Leaving with unsaved changes prompts “Discard changes?”

### J6 — Understand alert activity

`HOME-01 or tab → ACT-01 → ACT-02`

- Activity is a record of alert *delivery attempts*, not a device event timeline. The API
  has no event history read endpoint.
- Each row shows class, contact, status, time, and attempts. It never shows raw SMTP errors,
  recipient addresses beyond the owner’s own contact record, or any browsing detail.
- `sent` means the email relay accepted the message. It does not mean delivered or read.

### J7 — Remove a device

`DEV-01 → DEV-02 → DEV-04 → DEV-01/HOME-01`

- Removal is a server-side revocation. It stops reports and policy delivery, but does not
  remotely disable filtering already running on the handset, and it sends no contact alert.
- If the removed device is the current phone, the account session remains valid; the app
  explains this and offers “Set up this phone again” or “Sign out.”

### J8 — Withdraw consent from an email

Email unsubscribe link → `UNS-01 → UNS-02`.

- The page confirms the consequence before POSTing. It never unsubscribes on GET.
- After `204`, the contact is marked `revoked`, both token forms are cleared, and queued
  notifications are deleted. The contact record and stored consent map are retained for the
  owner, not deleted. The owner must remove the contact before inviting the same email again.
- Invalid, expired, used, and unknown tokens share one generic result. No account or contact
  identity is disclosed.

---

## 4. Information architecture and navigation

```text
Launch
├── Stored valid session ───────────────► Main shell
├── Stored refresh session ── refresh ──► Main shell / AUTH-04
└── No session ─────────────────────────► AUTH-01
                                           ├── AUTH-02 Create account → AUTH-03
                                           └── AUTH-03 Sign in
                                                ├── no active device → ONB-01…ONB-06
                                                └── active device(s) → HOME-01

Main shell (bottom navigation)
├── Home
│   ├── HOME-02 Protection details
│   ├── HOME-03 Device selector
│   ├── HOME-04 State guide
│   └── Contextual recovery actions
├── Activity
│   ├── ACT-01 Alert activity
│   └── ACT-02 Alert types
├── Contacts
│   ├── CONT-01 Trusted contacts
│   ├── CONT-02 Invite contact
│   ├── CONT-03 Contact detail
│   ├── CONT-04 Suspend / remove dialogs
│   └── NOTIF-01 Alert permissions (deep link)
└── Settings
    ├── SET-01 Settings
    ├── SET-02 Privacy & data
    ├── SET-03 Account → SET-04 Sign out
    ├── NOTIF-01 Alert preferences
    ├── DEV-01 Devices → DEV-02 → DEV-04
    └── DEV-03 Add a device

Outside the authenticated shell
├── INV-01 Invitation review → INV-02 / INV-03
└── UNS-01 Unsubscribe review → UNS-02 / UNS-03
```

- Bottom navigation is persistent on the four main roots. It is hidden during onboarding,
  full-screen sheets, and the two token pages.
- A modal sheet never contains another modal sheet. Pause confirmation is a dialog over
  `NOTIF-01`; device removal is a dialog over `DEV-02`.
- Back from a root tab returns to the previously used root tab, not to a tab history stack.
- The Home device selector is the only device switcher. Contacts, Activity, and Settings are
  account-scoped, not device-scoped.
- `SET-02` privacy content is available without authentication from the welcome screen and
  from Settings.
- Android system back closes sheets/dialogs first, then returns to the parent screen. Web
  token pages use browser back normally and never trap the user.

---

## 5. Screen specifications

State tables use **Loading**, **Empty**, **Success**, and **Error** for every network-backed
surface. “Static” means there is no request to load.

### AUTH-01 — Welcome

**Purpose:** Introduce Guardrail honestly and route to account creation or sign-in.

**Layout and hierarchy**
1. Ice background with a restrained cyan-to-blue radial glow; icon at top, not a full logo
   lockup on small screens.
2. Eyebrow “GUARDRAIL”.
3. H1 “Protection without judgment.”
4. Body: “Guardrail helps block known adult websites and supported DNS-based destinations
   on this phone. It can’t filter every app, network, downloaded file, or image inside an
   app. It can also let someone you trust know when protection needs attention.”
5. Three compact value rows: “Works on this device,” “No browsing history,” “You stay in
   control.”
6. Bottom action stack: primary “Create account,” secondary “Sign in.”
7. Text link “Privacy at Guardrail.”

**Components:** brand icon, display heading, body, value rows, primary/secondary buttons,
text link, safe-area footer.

**Actions**
- Primary: `AUTH-02`.
- Secondary: `AUTH-03`.
- Privacy: `SET-02` in a read-only web/app webview; no auth.

**States**
| State | Behavior |
|---|---|
| Loading | Only while checking secure storage for an existing session; show brand mark on Ice, no spinner before 300 ms. |
| Empty | Not applicable; the welcome content is static. |
| Success | Routes by session: valid access → Home; valid refresh → silent refresh; no session → this screen. |
| Error | A corrupted secure store is cleared silently and this screen appears; no scary copy. |

**API:** None on the screen. Session bootstrap may call `POST /auth/refresh` using a stored
refresh token.
**Navigation:** Entry point. No back destination.

---

### AUTH-02 — Create account

**Purpose:** Register an email/password account without disclosing whether an email exists.

**Layout and hierarchy**
1. Back arrow and “Create account.”
2. Short intro: “One account keeps your devices and trusted contacts together.”
3. Email field; password field with show/hide; helper “Use a password you don’t reuse.”
4. No marketing checkbox. No fake terms checkbox; legal acceptance is an open decision.
5. Primary “Create account”; secondary “I already have an account.”
6. Inline privacy note: “We use your email for sign-in and account notices. It is not shown
   to your trusted contacts unless you invite them.”

**Components:** app bar, form field, password field, inline validation, primary button,
text button, privacy note, keyboard-avoiding scroll container.

**Actions**
- Submit: `POST /auth/register`.
- Success: navigate to `AUTH-03` with the email prefilled and a neutral banner.
- Secondary: `AUTH-03`.

**States**
| State | Behavior |
|---|---|
| Loading | Button shows “Creating account…” and is disabled; fields remain readable. |
| Empty | Blank form; no validation messages until first submit or blur. |
| Success | `202` always: go to Sign in. Banner: “Account request received. Sign in to continue.” Never “email sent,” “email available,” or “already registered.” |
| Error `422` | Map `fields` to inline messages: “Enter a valid email,” “Enter your password.” Move focus to first error; announce a summary. |
| Error `429` | Banner: “Too many attempts. Try again in a few minutes.” Respect `Retry-After`. |
| Error `503`/network | Preserve input; banner “Guardrail can’t be reached right now. Your information is still here.” Retry button. |
| Offline | Disable submit and show persistent “You’re offline” inline status; keep the form filled. |

**API:** `POST /auth/register` with `{email, password}`; success `202 {status:"accepted"}`.
**Navigation:** Back to `AUTH-01`; success to `AUTH-03`.

---

### AUTH-03 — Sign in

**Purpose:** Authenticate and hand off to onboarding or the main shell.

**Layout and hierarchy**
1. Back arrow; icon; H1 “Welcome back.”
2. Email and password fields.
3. Primary “Sign in.”
4. Text button “Create an account.”
5. No “Forgot password?” because no reset endpoint exists.
6. Small security note: “Guardrail will ask you to sign in again if a session is reused.”

**Components:** form, password reveal, inline errors, primary button, text button, banner.

**Actions**
- Submit `POST /auth/login`.
- Store access and refresh tokens in platform secure storage; never in plain preferences.
- Route: `GET /devices`; if no active devices → `ONB-01`; otherwise `HOME-01`.

**States**
| State | Behavior |
|---|---|
| Loading | Button “Signing in…” with progress; disable duplicate submit. |
| Empty | Blank fields; submit disabled until both non-empty. |
| Success | Replace auth stack with onboarding or Home. Fade, 180 ms; respect reduced motion. |
| Error `401 authentication_failed` | Generic inline banner above the form: “Email or password isn’t correct.” Do not identify which. |
| Error `403 account_disabled` | `AUTH-04` variant: “This account is unavailable.” No support URL is invented. |
| Error `429` | “Too many attempts. Try again in a few minutes.” Preserve email, clear password. |
| Error `503`/network | Preserve email, clear password only if the user chooses; retry. |
| Offline | Disable submit; “Connect to the internet to sign in.” |

**API:** `POST /auth/login`; response token pair with `expires_in` 900.
**Navigation:** Back to `AUTH-01`; create-account link to `AUTH-02`.

---

### AUTH-04 — Session interrupted

**Purpose:** Explain a security-driven sign-out without alarming the user or exposing detail.

**Layout and hierarchy**
- Centered icon (lock/key), H1 “Please sign in again,” body explaining that the session
  expired or was replaced for security.
- One primary action “Sign in again”; no dismiss for `token_reuse_detected`.
- Variant for disabled account: “This account is unavailable,” only a “Back to welcome”
  action; no retry loop.

**Components:** full-screen message, icon, primary button, optional secondary.

**Actions**
- Clear all access/refresh tokens, cached contact PII, and cached status on this flow.
- Sign in again → `AUTH-03`.
- Disabled → `AUTH-01`.

**States**
| State | Behavior |
|---|---|
| Loading | Not applicable; this is a terminal local state. |
| Empty | Not applicable. |
| Success | Not applicable. The screen exists only after a failed refresh/session check. |
| Error | If clearing secure storage fails, block the app with “Restart Guardrail to continue”; never continue with a possibly compromised session. |

**API:** Triggered by `POST /auth/refresh` returning `401 token_reuse_detected` or
`401 invalid_token`; disabled-account variant from a `403 account_disabled` response.
**Navigation:** Replaces the authenticated stack. No back to protected content.

---

### ONB-01 — What Guardrail does

**Purpose:** Obtain informed consent before any device setup work.

**Layout and hierarchy**
1. Progress “Step 1 of 4.”
2. H1 “Let’s set up Guardrail on this phone.” Subcopy: “Guardrail helps block known adult
   websites and supported DNS-based destinations on this phone. It cannot filter every app,
   network, downloaded file, or image inside an app.”
3. Four short sections with icons: “What it filters,” “What it reports,” “What it never
   sees,” “Who can be notified.”
4. Disclosure callout: “A trusted contact can receive an alert when protection is off,
   degraded, unreachable, or when an integrity check fails — only if you both allow it.”
5. Primary “Continue”; secondary “Sign out.”

**Components:** progress, section rows, disclosure callout, primary/secondary buttons.

**Actions**
- Primary `ONB-02`.
- Sign out calls `POST /auth/logout` then clears local state → `AUTH-01`.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Static. |
| Success | First-run only; returning users with an active device skip this stack. |
| Error | None on this screen. Sign-out network failure still clears local state and exits. |

**API:** Optional `POST /auth/logout` on sign-out.
**Navigation:** Back exits to `AUTH-01` with confirmation if setup has not started.

---

### ONB-02 — Name this device

**Purpose:** Give the device a recognizable name and confirm what will be registered.

**Layout and hierarchy**
1. Progress “Step 2 of 4.”
2. H1 “Name this phone.”
3. Text field prefilled with the OS device name when available; helper “This is how the phone
   appears in Devices.”
4. Read-only summary: Android, OS version, app version. No public key or key id.
5. Primary “Continue”; secondary “Back.”

**Components:** progress, text field, read-only metadata rows, primary/secondary buttons.

**Actions**
- Validate trimmed, non-blank, ≤100 characters, matching the API rule.
- Continue generates the device key locally and opens `ONB-03`; registration is deferred
  until after VPN consent.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | If the OS name is unavailable, field is blank with placeholder “My phone.” |
| Success | Valid name retained in memory and encrypted local setup state. |
| Error | Inline “Give this device a name.” Field error, focus moves to it. |

**API:** None yet. The later registration payload uses `device_name`, `platform`,
`os_version`, `app_version`, `enrollment_mode:"consumer"`, `algorithm:"ES256-DER"`,
`public_key`.
**Navigation:** Back to `ONB-01`; continue to `ONB-03`.

---

### ONB-03 — Enable protection

**Purpose:** Explain the local DNS-only VPN and why Android needs consent before showing the
system dialog.

**Layout and hierarchy**
1. Progress “Step 3 of 4.”
2. H1 “Android will ask to allow a VPN connection.”
3. Three plain points:
   - “Guardrail uses it only to filter DNS on this phone.”
   - “It does not route your browsing through Guardrail servers.”
   - “You can turn it off at any time in Android settings.”
4. Small diagram: Phone → local Guardrail filter → internet.
5. Primary “Continue to Android”; secondary “Not now.”
6. Footnote: “If you decline, protection stays off. Guardrail will not pretend it is on.”

**Components:** progress, explanation rows, simple three-node diagram, permission callout,
primary/secondary buttons.

**Actions**
- Primary opens the OS `VpnService` consent dialog. No custom dialog calls itself a system
  permission.
- On allow → `ONB-04`.
- On deny or “Not now” → `ONB-05` with **Protection off** and an explanation. The app offers
  “Try again” and “Finish setup”; it does not loop the system prompt.
- Register the device only after consent is granted.

**States**
| State | Behavior |
|---|---|
| Loading | System dialog pending; app dims its content and shows no fake progress. |
| Empty | Static. |
| Success | Consent granted; proceed to registration. |
| Error | Consent denied is a legitimate outcome, not an error toast. `ONB-05` explains it neutrally. |

**API:** None before consent.
**Navigation:** Back to `ONB-02`; denied to `ONB-05`; granted to `ONB-04`.

---

### ONB-04 — Setting up

**Purpose:** Show honest progress through key creation, registration, policy retrieval, and
first verified heartbeat.

**Layout and hierarchy**
1. Centered shield with a quiet progress ring; no percentage.
2. H1 “Setting up protection.”
3. Vertical four-step list:
   - “Creating a private key on this phone” — local, non-exportable.
   - “Registering this phone” — `POST /devices/register`.
   - “Getting protection settings” — `GET /protection/policy`.
   - “Checking protection” — signed heartbeat and `GET /protection/status`.
4. Each row has pending, active, done, or failed icon and one-line detail.
5. Failure state replaces the ring with a calm alert and retry options.

**Components:** progress ring, stepper, status icons, retry button, “Sign out” text action.

**Actions**
- Automatic on entry; no duplicate calls on recomposition.
- Retry resumes at the failed step. A `200` from device registration is treated as an
  idempotent retry, not an error.
- Sign out is available after failure and clears local setup state.

**States**
| State | Behavior |
|---|---|
| Loading | Stepper with active step, skeleton for explanatory text only; no fabricated success. |
| Empty | Not applicable. |
| Success | All four done → fetch status once → `ONB-05`. |
| `409 device_limit_reached` | Stop; “This account already has the maximum number of active devices.” Link to `DEV-01`; no retry loop. |
| `409 key_already_registered` | “This phone’s key can’t be registered. Try again from setup.” Clear and regenerate a new key only after explicit action. |
| `422` invalid key | Generic “This phone couldn’t be registered.” Retry; log no key material. |
| `429` | Respect `Retry-After`; keep steps completed. |
| `404 policy_not_found` | Device is registered but has no policy: “Protection settings aren’t available yet.” Retry and offer “Finish later.” |
| Network/`503` | “Guardrail can’t be reached. Your protection is not confirmed yet.” Retry; never show Protected. |
| Offline | Stop at the failed network step, show last completed step; offer retry when online. |

**API:** `POST /devices/register`; `GET /protection/policy?device_id=…`;
`POST /protection/heartbeat`; `GET /protection/status?device_id=…`; `GET /devices` on resume.
**Navigation:** Success to `ONB-05`; failure stays; sign out to `AUTH-01`.

---

### ONB-05 — Setup result

**Purpose:** Report the first server-evaluated state truthfully and give one next action.

**Layout and hierarchy**
1. State hero using the shared status component.
2. H1 is the state label: “Protected,” “Partly protected,” “Checking protection,” “Protection
   off,” or “Not reporting.”
3. One-sentence explanation and last-check time.
4. “What this means” link to `HOME-04` state detail.
5. Primary action depends on state; secondary “Continue to Guardrail” where appropriate.
6. Small line: “You can change or remove this device later in Settings.”

**Components:** status hero, explanation, timestamp, primary/secondary actions, info link.

**Actions**
- `PROTECTED`: primary “Continue” → `ONB-06`.
- `DEGRADED`/`UNVERIFIED`: primary “Review protection” → `HOME-02`; secondary “Continue.”
- `DISABLED`: primary “Try protection again”; secondary “Continue without protection.”
- `OFFLINE_OR_UNREACHABLE`: primary “Check again”; secondary “Continue.”
- Never force contacts setup while protection is not verified.

**States**
| State | Behavior |
|---|---|
| Loading | Status hero skeleton; no state color until data arrives. |
| Empty | No status response → error state, not an empty state. |
| Success | Show exact server state, `last_heartbeat_at`, `policy_version`, and evaluated time. |
| Error | “We couldn’t confirm this phone’s protection.” Retry; retain setup steps and do not claim success. |

**API:** `GET /protection/status?device_id=…`; policy data may be shown in details.
**Navigation:** Continue to `ONB-06`; review to `HOME-02`; back is disabled to prevent
re-submitting setup.

---

### ONB-06 — Invite someone you trust

**Purpose:** Explain accountability and offer an optional first invitation.

**Layout and hierarchy**
1. Illustration of two connected shields, understated.
2. H1 “Protection is stronger with someone in the loop.”
3. “A trusted contact can get an email when protection needs attention. They never see your
   browsing history, and they cannot control your phone.”
4. Two-sided consent note: “They choose what they receive. You choose what you’re willing to
   share. An alert is sent only when you both agree.”
5. Primary “Invite a trusted contact” → `CONT-02` in onboarding mode.
6. Secondary “Not now” → `HOME-01`.

**Components:** illustration, explanation, consent note, buttons.

**Actions**
- Invite opens the same form as `CONT-02`; on success return to Home with a “pending” card.
- Skip completes onboarding.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | No contacts yet by definition on first run. |
| Success | Home shows the new pending contact only after the invite request succeeds. |
| Error | Invite errors handled in `CONT-02`; dismissing returns here. |

**API:** `POST /accountability/contacts` via `CONT-02`.
**Navigation:** Invite → `CONT-02`; skip → `HOME-01`. Onboarding stack is removed.

### HOME-01 — Dashboard

**Purpose:** Answer “is this phone protected right now, and what does that mean?” before
anything else.

**Layout and hierarchy**
1. Top bar: Guardrail icon + wordmark left; device selector chip (name + chevron) right.
2. Optional account-pause banner: “Alerts are paused. Protection is not affected.” Link to
   `NOTIF-01`.
3. State hero: icon, plain label, one-sentence meaning, relative last check, and one primary
   action. The hero uses the shared five-state treatment.
4. “Last applied policy”: compact configuration rows from `GET /protection/policy` —
   known adult domains, adult ads, safe search, restricted YouTube, known proxies. Show the
   applied policy version and the first three rows with “See all.” Rows describe configuration,
   never current enforcement. For `OFFLINE_OR_UNREACHABLE`, the heading is “Last applied
   policy,” the last reported version and check-in are visible, and the section carries
   “Current enforcement not verified.”
5. Trusted contacts summary: accepted count, pending count, and a compact avatar row; CTA
   changes between “Invite someone” and “Manage.”
6. “Recent alert activity”: up to three delivery rows with class, contact initial, status,
   and time. Footer “View activity.” If empty: “No alert emails have been requested.”
7. Bottom navigation: Home, Activity, Contacts, Settings.

**Components:** app bar, device chip, inline banner, status hero, policy row, avatar stack,
list section header, delivery row, bottom navigation, skeleton, empty state.

**Actions**
- Device chip → `HOME-03`.
- Hero primary: `PROTECTED` “View details” → `HOME-02`; `DEGRADED`/`UNVERIFIED` “Review
  protection” → `HOME-02`; `DISABLED` “Turn on protection” → local protection flow and
  system consent; `OFFLINE_OR_UNREACHABLE` “Check again” → refetch status.
- Policy rows → `HOME-02`.
- Contacts CTA → `CONT-01` or `CONT-02`.
- Activity footer → `ACT-01`.
- Pull to refresh re-fetches devices, live status for the selected device, policy, contacts,
  preferences, and delivery status.

**States**
| State | Behavior |
|---|---|
| Loading | Full skeleton that preserves the hero footprint. No green/amber colour or state label until the status response arrives. |
| Empty | No active devices → “No device is being monitored” with “Set up this phone” → `ONB-01`. No contacts → contact card invites; protection card remains primary. No alerts → calm empty row, not an error. |
| Success | Render the exact server state and the last evidence timestamp. Protection copy never says “you are safe,” only what was verified. |
| Offline policy | The policy section is titled “Last applied policy.” Each row is configuration from the last reported policy, shown with the policy version and last check-in. No row is green or says “On.” A persistent “Current enforcement not verified” note appears above the rows. |
| Error, no cache | Full-width retry state: “We can’t check this phone right now.” Secondary “View last known status” only if a cached state exists. |
| Error, cached | Keep the cached hero but add a warning banner: “This is the last status received, not a live check.” Show cached-at time; disable actions that imply a live result. |
| Offline | Same cached treatment plus “You’re offline.” Local protection may continue; do not imply the server state is current. |
| Paused account | Banner only; never alter the protection state. |
| `403 account_disabled` | Replace shell content with `AUTH-04` disabled-account variant. |

**API:** `GET /devices`; `GET /protection/status?device_id=…`; `GET /protection/policy?device_id=…`;
`GET /accountability/contacts`; `GET /notifications/preferences`;
`GET /notifications/delivery-status`.
**Navigation:** Root tab. Modal sheets preserve Home beneath them.

---

### HOME-02 — Protection details

**Purpose:** Make the current state, its evidence, and its limits inspectable without
technical jargon.

**Layout and hierarchy**
1. Full-height bottom sheet with drag handle; title “Protection status.”
2. State block: icon, plain label, exact server state in small text, one-sentence definition.
3. Evidence block: last check, heartbeat age, evaluated at, last applied policy version,
   latest policy version. Use relative time plus an accessible exact timestamp. When status is
   `OFFLINE_OR_UNREACHABLE`, label the version “Last applied policy,” show the last check-in,
   and state “Current enforcement not verified.”
4. State-specific explanation and action checklist (see state matrix below).
5. “What this check covers” — local DNS filtering of supported destinations, policy version,
   VPN connection status. It does not cover page content, images, or video inside apps.
6. “What it does not cover” — every app, network, downloaded file, or explicit image or video
   inside an app. Account security is separate. “Protected” is not an absolute guarantee.
7. Primary recovery/refresh action; secondary “How states work” → `HOME-04`.

**Components:** sheet, status hero, metadata grid, disclosure list, primary/secondary buttons.

**Actions**
- “Check again” refetches status and shows a subtle refreshed timestamp on success.
- For `DISABLED`: “Turn on protection” runs the local enable flow and system dialog.
- For `UNVERIFIED`: “Check again” only; do not expose an unverified “fix” that pretends to
  verify components.
- For `OFFLINE_OR_UNREACHABLE`: “Check again”; a secondary “Device may be off or offline”
  explainer; no tamper language.
- For `DEGRADED`: show the specific known cause only when the API/policy indicates one.
  Otherwise say “Some components have not confirmed they are active.”

**States**
| State | Behavior |
|---|---|
| Loading | Metadata skeleton; state block remains neutral until loaded. |
| Empty | Not applicable: a device always has a state. Missing device → close sheet and refresh Home. |
| Success | All timestamps and versions come from the response; no inferred values. |
| Error | Inline “Couldn’t refresh status” banner; preserve the last verified values beneath it with their timestamp. |
| Offline | Show cached evidence with a clear “not live” label; disable “Check again” until online. |

**API:** `GET /protection/status?device_id=…`; `GET /protection/policy?device_id=…`.
**Navigation:** Sheet over Home; back/close returns to Home without tab change.

---

### HOME-03 — Device selector

**Purpose:** Switch which device the Home status refers to without implying account-wide state.

**Layout and hierarchy**
1. Bottom sheet title “Choose a device.”
2. Active devices, each row: platform icon, name, last reported state label, last heartbeat.
3. Current device checked; no device is preselected if none active.
4. Footer link “Manage devices” → `DEV-01`.

**Components:** sheet, selectable list row, platform icon, state dot + label, checkmark.

**Actions**
- Select a device; close sheet; Home refetches that device’s live status.
- The row state from `GET /devices` is labelled “Last reported” because only the selected
  device gets a live `/protection/status` read. `GET /devices` exposes no policy version, so
  the selector must not show one or imply that a stale state proves current enforcement.

**States**
| State | Behavior |
|---|---|
| Loading | Three skeleton rows. |
| Empty | “No active devices” + “Set up this phone” → `ONB-01`. |
| Success | Current selection checked; switching updates Home atomically after the new status arrives. |
| Error | “Couldn’t load devices” with retry; keep the current device selected. |

**API:** `GET /devices`; `GET /protection/status` after selection.
**Navigation:** Sheet over Home; “Manage devices” pushes `DEV-01` after closing.

---

### HOME-04 — How protection states work

**Purpose:** Teach the five states so users do not read “off,” “not reporting,” and “not yet
verified” as the same thing.

**Layout and hierarchy**
1. Sheet or full screen titled “What the states mean.”
2. Five rows in this order: Protected, Partly protected, Checking protection, Protection off,
   Not reporting. Each has icon, label, one-sentence definition, and “usual next step.”
3. A callout for the offline state: “No recent check-in is not proof that protection was
   removed.”
4. “Missing alerts do not prove tampering” note, linked to `ACT-02`.
5. Close action.

**Components:** state rows, callout, disclosure text.

**Actions:** informational only; optional links to `HOME-02`, `ACT-02`.

**States**
| State | Behavior |
|---|---|
| Loading | Static; no API call. |
| Empty | Not applicable. |
| Success | Always available, including offline. |
| Error | Not applicable. |

**API:** None.
**Navigation:** Sheet over Home or Settings; close returns to origin.

#### Five-state UI matrix

| Server state | Label | Icon | Accent | Primary action | Copy rule |
|---|---|---|---|---|---|
| `PROTECTED` | Protected | Shield with check | Success green | View details | “Local filtering components were verified at the last check.” |
| `DEGRADED` | Partly protected | Half-filled shield | Warning amber | Review protection | “Some protection is active, but not every check passed.” |
| `UNVERIFIED` | Checking protection | Dotted shield with question | Info blue | Check again | “Guardrail hasn’t confirmed the filtering components yet.” |
| `DISABLED` | Protection off | Shield with slash | Neutral slate | Turn on protection | “Filtering is currently off on this phone.” |
| `OFFLINE_OR_UNREACHABLE` | Not reporting | Shield with cloud slash | Ultraviolet tint | Check again | “No recent check-in. The phone may be off or offline; this does not confirm removal.” |

All five states include the same accessible description pattern: state label, meaning, last
check, and action. Error red is not used for `DISABLED`.

### CONT-01 — Trusted contacts

**Purpose:** Show who can receive alerts, who is still deciding, and who has ended access.

**Layout and hierarchy**
1. App bar “Trusted contacts”; subtitle “People who can be told when protection needs
   attention.”
2. Count “2 of 5” and primary “Invite.” At the limit, button becomes “Contact limit reached”
   and opens an explanatory sheet, not a dead disabled control.
3. Local segmented filter: Active, Invitations, Ended. Counts come from the loaded set; no
   server filtering exists.
4. Accepted row: avatar initials, name, email, status chip, “N alert types active,” consent
   date. Pending row: name, email, “Invitation sent,” expiry countdown. Revoked row: name,
   “Access ended,” date.
5. Empty state explains the optional nature of contacts.
6. Each row opens `CONT-03`; swipe actions are not used.

**Components:** app bar, count, primary button, segmented control, contact row, avatar,
status chip, empty state, skeleton.

**Actions**
- Invite → `CONT-02`.
- Row → `CONT-03`.
- Refresh via pull-to-refresh.
- No resend action: no endpoint exists. Pending detail offers remove/re-invite guidance.

**States**
| State | Behavior |
|---|---|
| Loading | Skeleton rows; header stays stable. |
| Empty | “No trusted contacts yet.” Body explains optionality and two-sided consent; CTA “Invite someone.” |
| Success | Group and sort: accepted first, pending by expiry, revoked last by revocation date. Contact emails are owner-only data and never appear on shareable screens. |
| Error, contacts | Full retry state; no stale PII shown after a failed refresh unless previously loaded in this session. |
| Error, preferences | Contact list still renders with “Consent details unavailable” inline banner; effective alert counts show “—” rather than guessing. |
| Offline | Show cached contacts only if the local cache is encrypted; otherwise a retry state. Never store contact PII in plain preferences. |

**API:** `GET /accountability/contacts`; `GET /notifications/preferences` (joined by
`contact_id` for consents and permissions).
**Navigation:** Contacts tab root; invite pushes `CONT-02`; row pushes `CONT-03`.

---

### CONT-02 — Invite a trusted contact

**Purpose:** Collect a name and email and request one invitation email.

**Layout and hierarchy**
1. App bar “Invite a contact.”
2. Intro: “They’ll get an email from Guardrail with a link to review and accept. You’ll see
   when they accept.”
3. Name field; email field.
4. “What they can receive” preview of the five classes, with note “They choose their own
   consent. You’ll choose what you share after they accept. Both must be on.”
5. Privacy note: “Invitation links are single-use and expire. Guardrail never shows you the
   link or token.”
6. Primary “Send invitation”; secondary “Cancel.”

**Components:** form fields, alert-class preview, consent callout, privacy note, buttons.

**Actions**
- Submit `POST /accountability/contacts` with `{contact_name, contact_email}`.
- Success opens a confirmation sheet: “Invitation requested,” expiry, “We’ll mark it pending
  until they respond.” Primary “Done” → `CONT-01` (or `ONB-06`/Home in onboarding).
- No “resend.” The success sheet says if it does not arrive, remove and invite again later.

**States**
| State | Behavior |
|---|---|
| Loading | Button “Sending invitation…” disabled; preserve fields. |
| Empty | Blank form; no alert-preview data required. |
| Success `201` | Show `expires_at`; label the row pending. Do not claim the email was delivered. |
| Error `409 contact_exists` | Inline email error: “This email is already invited or already a contact.” Link to existing row if it can be identified from the loaded list; otherwise return to list. |
| Error `409 contact_limit_reached` | “You’ve reached the trusted-contact limit.” Explain removal, not upgrade. |
| Error `429` | “Too many invitations right now.” Respect `Retry-After`; preserve input. |
| Error `422` | Field-level messages from `error.fields`; focus first invalid field. |
| Network/`503` | Preserve input; retry. No optimistic pending row. |

**API:** `POST /accountability/contacts`; success `201 {contact_id, status:"pending",
expires_at}`. Raw token is never in the response.
**Navigation:** Back cancels; success returns to `CONT-01` or onboarding origin.

---

### CONT-03 — Contact detail

**Purpose:** Explain one relationship: status, two-sided consent, effective alerts, and
available actions.

**Layout and hierarchy**
1. Header with avatar, name, email, status chip, and “Invited … / Accepted …” timestamp.
2. Status explanation:
   - Pending: “Waiting for them to review the invitation. Expires …” No consents shown as
     active; defaults are not consent until acceptance.
   - Accepted: “They agreed on …” date.
   - Revoked: “This contact no longer receives alerts. Access ended …”
3. “What you both allow” matrix, accepted only: five classes with contact consent and owner
   permission. Effective state is “On” only when both are true; otherwise “Off — they opted
   out” or “Off — you haven’t allowed it.”
4. “Recent alert emails” filtered client-side from the latest delivery-status response by
   `contact_id`; up to five rows, link to `ACT-01`.
5. Actions:
   - Accepted: primary “Edit alert permissions” → `NOTIF-01`; secondary “Suspend contact” →
     `CONT-04`; destructive text “Remove permanently” → `CONT-04`.
   - Pending: primary “Remove invitation” → `CONT-04`; no resend.
   - Revoked: primary “Remove permanently” → `CONT-04`.

**Components:** profile header, status chip, metadata, permission matrix, delivery rows,
action stack, dialogs.

**States**
| State | Behavior |
|---|---|
| Loading | Profile and matrix skeleton. |
| Empty | Contact no longer exists (`404 contact_not_found`): “This contact was removed,” return to list. |
| Success | Show consent and permission independently; never collapse them into one switch. |
| Error | Retry banner; actions that require fresh state are disabled. |
| Delivery error | Permission section still works; alert history shows “Couldn’t load recent alerts.” |

**API:** `GET /accountability/contacts`; `GET /notifications/preferences`;
`GET /notifications/delivery-status`; `POST /accountability/contacts/{contact_id}/revoke`;
`DELETE /accountability/contacts/{contact_id}`.
**Navigation:** Back to `CONT-01`; edit permissions to `NOTIF-01`; dialogs over this screen.

---

### CONT-04 — Suspend and remove dialogs

**Purpose:** Make the two different endings explicit and prevent accidental permanent loss.

**Suspend dialog**
- Title: “Stop alerts for [Name]?”
- Body: “They will stop receiving new alert emails and their link will stop working. Their
  history stays visible. This can’t be undone; to restore access, remove them and invite
  them again.”
- Actions: “Cancel”; destructive “Suspend contact.”
- API: `POST /accountability/contacts/{contact_id}/revoke`, `204`.

**Remove dialog**
- Title: “Remove [Name] permanently?”
- Body: “This deletes their contact details, consent, and queued invitations or alerts. This
  can’t be undone.”
- Confirmation requires the destructive button, not typing the name.
- API: `DELETE /accountability/contacts/{contact_id}`, `204`.

**States**
| State | Behavior |
|---|---|
| Loading | Button becomes “Suspending…” / “Removing…”, dialog cannot be dismissed by tapping outside. |
| Empty | If already removed/revoked, close with a neutral toast: “That contact was already updated.” |
| Success | Close dialog, refresh list, show toast. Suspend keeps row under Ended; remove deletes it. |
| Error | Keep dialog open with “That didn’t work. Try again.” Do not optimistically remove PII. |

**Navigation:** Both are modal dialogs over `CONT-03` or `CONT-01`.

---

### INV-01 — Invitation review (web)

**Purpose:** Let a contact review and consent before any POST changes state.

**Layout and hierarchy**
1. Minimal web shell: Guardrail horizontal logo, no app navigation, no third-party assets.
2. H1 “You’ve been invited to be a trusted contact.”
3. Cautious context: “A Guardrail user listed this email as someone they trust. Only continue
   if you recognise this invitation.” The API provides no owner detail to this page; do not
   invent a name.
4. Explanation of the role: receive email notices; never see browsing history; cannot control
   the phone; can withdraw at any time.
5. Consent fieldset with five labelled checkboxes/switches:
   - “When their phone stops checking in” — default on.
   - “When their phone reports a protection integrity problem” — default on.
   - “When filtering becomes unavailable” — default off.
   - “When protection is turned off” — default off.
   - “When protection is back on” — default off.
6. Two-sided consent note: “The account owner also chooses which notices to share. You’ll
   only receive a notice when you both allow it.”
7. Primary “Accept invitation”; secondary “Decline invitation.”
8. Privacy footer: “Guardrail does not collect your browsing history.”

**Components:** web header, intro, consent cards, checkbox group, primary/secondary buttons,
inline error summary, loading state.

**Security behavior**
- Read `contact_id` and `token` from the query string, validate presence, then remove them
  from the address bar with `history.replaceState` after storing them only in page memory.
- `Referrer-Policy: no-referrer`; no analytics, fonts, images, or scripts from third parties.
- Never render the token. Never accept on page load or GET.
- Acceptance sends the full five-key `consents` map. Decline sends `{token}`.

**States**
| State | Behavior |
|---|---|
| Loading | Button “Accepting…” / “Declining…”; disable both to prevent double submit. |
| Empty | Missing/malformed `contact_id` or token → `INV-03` immediately; no form. |
| Success | Accepted → `INV-02`; declined → generic “Invitation declined” confirmation. |
| Error `400 invalid_token` | `INV-03` generic invalid state. Same for expired, used, unknown, revoked. |
| Error `429` | Keep selections, show “Too many attempts. Try again in a few minutes.” |
| Network/`503` | Keep selections; “We couldn’t reach Guardrail. Nothing has been accepted yet.” Retry. |

**API:** `POST /accountability/contacts/{contact_id}/accept` with `{token, consents}`;
`POST /accountability/contacts/{contact_id}/decline` with `{token}`.
**Navigation:** No app back stack. Browser back is allowed; no auth redirect.

---

### INV-02 — Invitation accepted (web)

**Purpose:** Confirm the relationship and explain how to withdraw without implying an account.

**Layout and hierarchy**
1. Success icon in brand green; H1 “You’re a trusted contact.”
2. Summary: “You chose to receive: …” only the classes enabled. If none: “You chose not to
   receive any alert emails. You can still withdraw at any time.”
3. “What happens now”: owner must also allow a class; alerts arrive by email; no browsing
   history is included.
4. “You can withdraw at any time using the unsubscribe link in a Guardrail email.” Withdrawal
   revokes the relationship; the owner must remove the contact and send a new invitation to
   restore it. No contact account exists.
5. “Close this page.”

**Components:** success mark, summary list, explanation, close button.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Zero selected classes has an explicit zero-consent message, not an error. |
| Success | Rendered only after a `200 {status:"accepted"}`; never on GET. |
| Error | The POST error is handled in `INV-01`; this page is not shown. |

**API:** None after acceptance.
**Navigation:** Terminal page; browser back may return to the now-used invitation, which will
fail safely at `INV-03`.

---

### INV-03 — Invitation problem (web)

**Purpose:** Give one non-enumerating recovery path for an unusable invitation.

**Layout and hierarchy**
1. Neutral icon, H1 “This invitation link isn’t available.”
2. Generic body: “It may have expired, already been used, or been cancelled. For your
   privacy, we can’t say which.”
3. “Ask the person who invited you to remove the old invitation and send a new one.”
   (Reflects the absence of resend.)
4. “Close this page.”
5. Network variant keeps the retry action and says nothing was changed.

**Components:** message, explanation, close/retry.

**States**
| State | Behavior |
|---|---|
| Loading | Not applicable after a terminal response. |
| Empty | Missing query parameters show this screen directly. |
| Success | Not applicable. |
| Error | Network failure gets “Try again” rather than the invalid-link message, because validity is unknown. |
| `429` | “Too many attempts” with retry timing; not the invalid state. |

**API:** Any accepted/declined token failure already resolved by the POST.
**Navigation:** Terminal; no account or app route.

### ACT-01 — Alert activity

**Purpose:** Show recent alert-email delivery attempts without pretending to be a device
event timeline.

**Layout and hierarchy**
1. App bar “Activity” with info button → `ACT-02`.
2. Scope note: “This shows alert emails Guardrail tried to send. It does not show browsing
   history or every protection check.”
3. Date-grouped list (client-side grouping) of up to the 100 rows returned, excluding
   `invitation` delivery rows. Each row: class label, contact initials/name, status chip,
   relative time, attempts if retrying.
4. Status legend: Queued (`pending`), Trying again (`retrying`), Handed to email service
   (`handed_off`), Email service accepted (`sent`), Couldn’t send (`dead`).
5. Footer note if any `sent`: “Sent means the email service accepted the message. It doesn’t
   confirm it was read.”
6. Empty state: “No alert emails yet.” Body: “That’s normal. Guardrail only sends when an
   allowed alert condition occurs.”

**Components:** app bar, scope note, date group header, delivery row, status chip, empty state,
skeleton, pull-to-refresh, info sheet.

**Actions**
- Tap a row opens a detail sheet with class explanation, contact, status meaning, attempts,
  created time, and a generic “What this doesn’t mean” note. Raw `last_error_code` is hidden.
- No delete, resend, retry, or export action exists.

**States**
| State | Behavior |
|---|---|
| Loading | Skeleton grouped list. |
| Empty | Calm empty state; no red icon or “all clear” overclaim. |
| Success | Render rows in reverse chronological order; no total count claim because the API caps at 100. |
| Partial error (contacts) | Delivery rows still render with “Former contact” when the contact list cannot resolve a name. |
| Error | “Couldn’t load alert activity.” Retry. Do not fabricate rows from cached events. |
| Offline | Do not show stale PII by default; show retry and “You’re offline.” |

**API:** `GET /notifications/delivery-status`; `GET /accountability/contacts` for name mapping.
The API can also return `invitation` delivery rows; Activity filters them out because an
invitation is not a protection alert.
**Navigation:** Activity tab root; row sheet over it; info to `ACT-02`.

---

### ACT-02 — Alert types and limits

**Purpose:** Explain what can trigger an alert, what a contact sees, and what Guardrail does
not know.

**Layout and hierarchy**
1. Title “How alerts work.”
2. Intro: “Alerts are email notices about protection state. They are not a feed of what you
   browse.”
3. Five class cards with plain labels:
   - **Phone not reporting** — no recent signed heartbeat; cause unknown. Not tampering.
   - **Protection turned off** — device reported `disable`/`disabled` state.
   - **Protection integrity problem** — device-reported integrity failure with evidence.
   - **Filtering unavailable** — device reported filtering is not fully active. This delivery
   class maps to the contact/owner `filtering` consent key; no UI request sends
   `filtering_unavailable` as a consent key.
   - **Protection restored** — device reported protection again after a gap.
4. “Two keys” diagram: contact consent + owner permission = eligible alert.
5. Limits: deduplication groups repeated alerts; daily email caps apply; delivery status is
   not a read receipt.
6. Privacy note: no domains, URLs, page titles, app names, or browsing history.

**Components:** explainer cards, two-key diagram, callout, disclosure.

**Actions:** information only; close returns to origin.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Not applicable. |
| Success | Always available offline. |
| Error | Not applicable. |

**API:** None.
**Navigation:** Sheet/full screen from Activity, Home details, or contact permissions.

---

### NOTIF-01 — Alert preferences

**Purpose:** Let the owner pause account alerts and decide which classes they are willing to
share with each accepted contact.

**Layout and hierarchy**
1. App bar “Alert preferences.”
2. Account pause card: switch, “Pause all alert emails.” Helper: “Stops new alert emails for
   every contact. Protection continues on your devices. Already-sent emails can’t be
   recalled.” Turning on opens `NOTIF-02`; turning off is immediate after save.
3. Section “Per-contact permissions,” one expandable card per accepted contact. Each card:
   name, effective summary (“3 of 5 active”), five switches with contact-consent helper text.
4. Switch row anatomy: class name; “They allow / They opted out”; owner switch; effective
   badge “On” only when both are true. The five permission keys are `offline`, `tampered`,
   `filtering`, `disabled`, and `recovery`; the visible label “Filtering unavailable” maps to
   `filtering`.
5. Pending and revoked contacts are not listed as editable; link to `CONT-01`.
6. Sticky save bar appears only when dirty: “Save changes.” Secondary “Discard.”

**Components:** switch, permission card, accordion, effective badge, sticky save bar, inline
warning, empty state.

**Actions**
- `GET /notifications/preferences` on entry.
- `PUT /notifications/preferences` with `paused` and only changed contact permission objects.
- Discard restores server values; back with dirty state asks for confirmation.
- Empty contacts → CTA “Invite a trusted contact.”

**States**
| State | Behavior |
|---|---|
| Loading | Skeleton cards; switches disabled until real values load. |
| Empty | No accepted contacts: pause card still works; section empty state with invite CTA. |
| Success | Server response replaces local state; toast “Preferences saved.” |
| Error `404 contact_not_found` | Remove that card after refresh; “That contact changed. Review your preferences.” |
| Error `422` | Inline error; keep edits; refresh contact list. |
| Error `429` | Preserve edits; show retry timing. |
| Network/`503` | Sticky bar shows “Not saved”; edits remain in memory; retry. |
| Contact consent false | Switch is still editable, but helper says “They haven’t opted in, so this won’t send yet.” Effective badge stays Off. |
| Paused | Global banner on Home; per-contact settings remain editable. |

**API:** `GET /notifications/preferences`; `PUT /notifications/preferences`.
**Navigation:** Settings/Contacts → this screen; pause confirmation dialog; back to origin.

---

### NOTIF-02 — Pause confirmation

**Purpose:** Make account-wide pause an informed choice, not an accidental toggle.

**Layout and hierarchy**
1. Dialog or small sheet: “Pause alert emails?”
2. Three consequences: “No new alert emails will be handed to the email service.”
   “Protection keeps running on your devices.” “Messages already sent can’t be recalled.”
3. Primary destructive-style “Pause alerts”; secondary “Cancel.”
4. Unpausing does not require confirmation; it saves immediately.

**Components:** dialog, consequence list, primary/secondary buttons.

**States**
| State | Behavior |
|---|---|
| Loading | “Pausing…” disables dismissal. |
| Empty | Not applicable. |
| Success | Close; switch on; toast “Alerts paused.” |
| Error | Keep dialog open; “Couldn’t pause alerts. Nothing changed.” |

**API:** `PUT /notifications/preferences` with `{paused:true}`.
**Navigation:** Dialog over `NOTIF-01`.

---

### DEV-01 — Devices

**Purpose:** Manage which phones are registered and show their last known state honestly.

**Layout and hierarchy**
1. App bar “Devices”; count “2 of 10 active.”
2. Primary “Add a device” (opens `DEV-03`), hidden or explained at the cap.
3. Active devices list: platform icon, name, “This phone” label when local, last reported
   state, last heartbeat. Rows open `DEV-02`.
4. “Removed devices” collapsed section; rows remain visible but muted, with removal date.
5. Empty state: “No devices registered” + setup CTA.

**Components:** app bar, count, device row, platform icon, state chip, disclosure section,
empty state, skeleton.

**Actions**
- Row → `DEV-02`.
- Add → `DEV-03`.
- Pull-to-refresh.
- No rename, no transfer, no restore action.

**States**
| State | Behavior |
|---|---|
| Loading | Skeleton rows. |
| Empty | No devices at all: CTA “Set up this phone” → onboarding. |
| Success | Show all returned devices; list state is labelled “Last reported,” not live. It does not prove current enforcement, and `GET /devices` exposes no policy version. |
| Error | Retry; do not show stale device names from another account or after sign-out. |
| Offline | Cached device names may display only from encrypted storage; state timestamp labelled stale. |

**API:** `GET /devices`; `DELETE /devices/{device_id}` from detail.
**Navigation:** Settings → Devices; row → detail; add → info sheet.

---

### DEV-02 — Device detail

**Purpose:** Explain one device’s identity, software, last evidence, and removal consequence.

**Layout and hierarchy**
1. Header: device icon, name, platform, status (`active`/`revoked`).
2. State hero using live `GET /protection/status`; on revoked devices, no live status — show
   “Removed” and the removal date instead.
3. Metadata: OS version, app version, enrollment mode, enrolled date, platform, last
   applied policy version, latest policy version, last heartbeat. For
   `OFFLINE_OR_UNREACHABLE`, label the policy version “Last applied policy” and state that
   current enforcement is not verified.
4. “This phone” callout if local.
5. “What removal does” disclosure: revokes monitoring key; stops reports and policy delivery;
   does **not** remotely turn off filtering; sends no contact alert; account session remains.
6. Primary/destructive “Remove device” → `DEV-04`; no rename.

**Components:** profile header, status hero, metadata list, disclosure, destructive button.

**States**
| State | Behavior |
|---|---|
| Loading | Header from list; detail skeleton. |
| Empty | `404 device_not_found`: “This device was removed,” return to list. |
| Success | Live state for active devices; revoked state is terminal and not fetched via status. |
| Error status | Keep metadata; inline “Couldn’t refresh protection state” with retry. |
| Error detail | Full retry state. |

**API:** `GET /devices/{device_id}`; `GET /protection/status?device_id=…`.
**Navigation:** Back to `DEV-01`; removal dialog; after removal replace with list.

---

### DEV-03 — Add a device

**Purpose:** Explain cross-device setup without inventing pairing, QR, or invite endpoints.

**Layout and hierarchy**
1. Sheet title “Add another device.”
2. Steps: “On the other phone, install Guardrail.” “Sign in with this account.” “Choose
   Set up this phone and follow the protection steps.”
3. Note: “The device limit is 10 active devices. Adding a new phone does not move protection
   from an old one.”
4. Primary “Got it”; secondary “Manage devices.”

**Components:** sheet, numbered steps, limit note, buttons.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Not applicable. |
| Success | Informational only. |
| Error | Not applicable. |

**API:** None.
**Navigation:** Sheet over `DEV-01`; closes back.

---

### DEV-04 — Remove device confirmation

**Purpose:** Confirm revocation with accurate scope.

**Layout and hierarchy**
1. Title “Remove [device name]?”
2. Consequences: “Guardrail stops accepting reports from this device.” “Its policy and alert
   delivery stop.” “This does not remotely turn off filtering on the phone.” “No alert is sent
   to trusted contacts.” If current device: “You’ll stay signed in on this account.”
3. Primary destructive “Remove device”; secondary “Cancel.”

**Components:** dialog, consequence list, buttons.

**States**
| State | Behavior |
|---|---|
| Loading | “Removing…” disables dismissal. |
| Empty | Already revoked → close and toast “Device already removed.” |
| Success | Close; refresh list; toast. If it was the last active device, Home shows no-device state. |
| Error | Keep dialog; “Couldn’t remove this device. Nothing changed.” |

**API:** `DELETE /devices/{device_id}`, `204`.
**Navigation:** Dialog over `DEV-02`; on success pop to `DEV-01`.

### SET-01 — Settings

**Purpose:** Provide one plain-language hub for account, protection controls, and privacy.

**Layout and hierarchy**
1. App bar “Settings.”
2. Account summary card: email known locally from the last successful authentication;
   “Signed in on this phone.” No server profile endpoint exists, so no avatar, display name,
   or verified-email badge is shown.
3. Group “Protection”: Devices (count), Trusted contacts (count), Alert preferences (paused
   badge).
4. Group “Privacy”: “Privacy & data” → `SET-02`; short line “No browsing history. No page
   content.”
5. Group “Account”: “Your account” → `SET-03`; “Sign out” → `SET-04`.
6. Footer: app version, build, “Guardrail” wordmark.

**Components:** section header, settings row with icon and value, account card, badges.

**Actions**
- Rows navigate as labelled. No inactive or “coming soon” rows.
- Pull-to-refresh updates contacts/devices counts and paused state where those requests are
  already available.

**States**
| State | Behavior |
|---|---|
| Loading | Static shell with counts as “—”; rows remain usable. |
| Empty | Counts zero display “None yet”; no broken layout. |
| Success | Counts and paused badge reflect latest successful responses. |
| Error | Counts show “Unavailable” and row navigation still works; retry on destination. |
| Offline | Settings remains navigable; account email comes from encrypted local storage. |

**API:** No dedicated settings endpoint. Aggregates `GET /devices`,
`GET /accountability/contacts`, and `GET /notifications/preferences` where already loaded.
**Navigation:** Settings tab root; pushes each subsection.

---

### SET-02 — Privacy & data

**Purpose:** Explain what Guardrail collects, what it never collects, who sees it, and what
controls exist — without legal overclaiming.

**Layout and hierarchy**
1. H1 “Privacy & data.” Draft-status label in the design specification only; production copy
   requires legal approval.
2. “What Guardrail receives”: device state, signed heartbeat time, policy version, protection
   event class/evidence codes, account email, trusted-contact details, notification delivery
   status.
3. “What Guardrail never collects”: browsing history, domains, URLs, page titles, search
   terms, screenshots, keystrokes, messages, precise location, or content of apps.
4. “Who can see what”: owner sees devices, contacts, alert delivery; accepted contacts receive
   only permitted alert classes; contacts never get browsing data.
5. “Your controls”: pause alerts, remove contacts, remove devices, sign out. Each is a link.
6. “Filtering scope”: Guardrail filters supported DNS destinations only. It does not inspect
   page content, images, or video inside apps, or content in downloaded files.
7. “Retention”: state that retention specifics are not finalized in this design and must match
   the approved privacy policy before release.
8. Link to the full privacy policy text supplied by product/legal; do not invent a URL.

**Components:** section cards, disclosure list, control links, legal-review callout.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Not applicable. |
| Success | Accessible pre-auth from Welcome and authenticated from Settings. |
| Error | Static content remains available offline. |

**API:** None.
**Navigation:** Back to Welcome or Settings.

---

### SET-03 — Your account

**Purpose:** Show the identity available to the client and the only supported account action.

**Layout and hierarchy**
1. H1 “Your account.”
2. Email address from the last successful login/registration; label “Email used to sign in.”
3. “Session”: “Signed in on this phone.” No device/session list endpoint exists.
4. “Sign out” row → `SET-04`.
5. Muted availability note, only if product approves exposing it: “Changing your password or
   deleting your account isn’t available in this release.” Otherwise omit and track the gap.
6. No edit icon, no fake profile form.

**Components:** identity card, session row, sign-out row, availability note.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | No locally stored email (e.g. app data restored): show “Email unavailable on this device” and sign-out; no request to invent an endpoint. |
| Success | Identity displays only when it came from the authenticated flow. |
| Error | None on read. |

**API:** `POST /auth/logout` only through `SET-04`.
**Navigation:** Back to Settings.

---

### SET-04 — Sign out confirmation

**Purpose:** Sign out locally and revoke the refresh-token family when reachable.

**Layout and hierarchy**
1. Title “Sign out of Guardrail?”
2. Body: “You’ll need your email and password to sign in again. Protection on this phone is
   not changed by signing out.”
3. Primary “Sign out”; secondary “Cancel.”

**Components:** dialog, buttons.

**Actions**
- Call `POST /auth/logout` with the refresh token.
- On `204` or unknown token: clear secure tokens, cached contact PII, cached status, and
  navigation state; route `AUTH-01`.
- On network failure: clear local state anyway, then inform: “Signed out on this phone. We
  couldn’t reach Guardrail to end the session.” Do not retain the refresh token.

**States**
| State | Behavior |
|---|---|
| Loading | “Signing out…” disables dismissal. |
| Empty | Not applicable. |
| Success | Terminal local sign-out to Welcome. |
| Error | Local sign-out still succeeds; server-revocation warning shown once on Welcome. |

**API:** `POST /auth/logout` with `{refresh_token}`.
**Navigation:** Dialog over `SET-03`; replaces stack with `AUTH-01`.

---

### UNS-01 — Unsubscribe review (web)

**Purpose:** Let a contact confirm revocation of the trusted-contact relationship before the
POST.

**Layout and hierarchy**
1. Minimal web shell with Guardrail horizontal logo.
2. H1 “Stop receiving Guardrail alerts?”
3. Body: “This withdraws all your consent and revokes this trusted-contact relationship. It
   stops future alert emails and deletes alerts still queued. The account owner will see that
   access ended.”
4. “This can’t be undone. To receive alerts again, the owner must remove this contact and send
   a new invitation. They can’t resend this one.”
5. Primary destructive “Unsubscribe”; secondary “Keep receiving alerts” (browser back/close).
6. Privacy note: no account needed; no browsing data involved.

**Components:** web header, consequence card, destructive button, secondary button.

**Security behavior:** token read from query, never rendered; removed from address bar;
`Referrer-Policy: no-referrer`; no third-party requests; no action on GET.

**States**
| State | Behavior |
|---|---|
| Loading | “Unsubscribing…” disables both actions. |
| Empty | Missing token → `UNS-03` immediately. |
| Success | `204` → `UNS-02`. |
| Error `400 invalid_token` | `UNS-03` generic; same for expired/used/revoked/unknown. |
| Error `429` | “Too many attempts. Try again in a few minutes.” Keep button available after
  retry window. |
| Network/`503` | “Nothing has changed. Try again.” |

**API:** `POST /accountability/unsubscribe` with `{token}`; `204`.
**Navigation:** Terminal web flow; no app route.

---

### UNS-02 — Unsubscribed (web)

**Purpose:** Confirm revocation without implying deletion, an account, or an unsupported
settings portal.

**Layout and hierarchy**
1. Calm neutral success mark; H1 “You’ve been unsubscribed.”
2. “Guardrail will not send further alert emails to this address for this trusted-contact
   relationship. Alerts still queued were deleted.”
3. “The account owner will see that access ended. Your contact details remain on their account
   until they remove them. To receive alerts again, they must remove this contact and send a
   new invitation; this link cannot be reused.”
4. “Close this page.”

**Components:** confirmation, explanation, close.

**States**
| State | Behavior |
|---|---|
| Loading | Static. |
| Empty | Not applicable. |
| Success | Rendered only after `204`. |
| Error | POST errors handled in `UNS-01`. |

**API:** None.
**Navigation:** Terminal.

---

### UNS-03 — Unsubscribe problem (web)

**Purpose:** Avoid token enumeration and provide a safe exit.

**Layout and hierarchy**
1. H1 “This unsubscribe link isn’t available.”
2. “It may have expired, already been used, or been cancelled. For your privacy, we can’t say
   which.”
3. “If you keep receiving emails, contact the person who invited you.” No support address is
   invented.
4. “Close this page”; network variant offers “Try again.”

**Components:** message, close/retry.

**States**
| State | Behavior |
|---|---|
| Loading | Not applicable after terminal response. |
| Empty | Missing token shows this screen. |
| Success | Not applicable. |
| Error | Network failure is distinguished with retry; invalid token is generic. |
| `429` | Retry-timing state, not invalid-link state. |

**API:** Resolved from the `POST /accountability/unsubscribe` result.
**Navigation:** Terminal.

---

## 6. Global interaction behavior

### 6.1 Launch and session

- Never render protected content before secure-storage and token checks complete.
- Access tokens are short-lived; refresh silently before expiry. A failed refresh due to
  network does not sign the user out; a `401` does.
- `token_reuse_detected` always clears the local session and shows `AUTH-04`.
- Deep links to the token pages do not require or accept an account bearer token.

### 6.2 Loading

- Skeletons match final layout and never use a state colour.
- Show a skeleton only after 150 ms; shorter requests reveal content directly to avoid flicker.
- Buttons enter a busy state, keep their width, and prevent double submission.
- No full-screen spinner for a single-card refresh; use the card’s own progress.

### 6.3 Empty, offline, and errors

- Empty states are neutral, explanatory, and action-oriented where an action exists.
- Network errors preserve user input and distinguish “nothing changed” from “unknown.”
- `503` copy: “Guardrail is temporarily unavailable. Try again.” Never tell the user to
  re-enroll.
- `429` always uses the `Retry-After` value when present and avoids a countdown that pressures.
- Raw error codes, stack traces, SMTP errors, and internal identifiers never appear.
- Cached status is always labelled with its age; it is never presented as live.

### 6.4 Destructive and consequential actions

| Action | Confirmation | Undo |
|---|---|---|
| Pause alerts | Yes, explicit consequences | Toggle back on |
| Suspend contact | Yes | None; remove + re-invite |
| Remove contact | Yes, permanent PII deletion | None |
| Remove device | Yes, explains remote limits | None; re-enroll |
| Unsubscribe | Yes, contact-side | None; owner removes the contact, then sends a new invitation |
| Sign out | Yes | Sign in again |

### 6.5 Focus and announcements

- After navigation, focus moves to the screen heading.
- After form errors, focus moves to an error summary and then the first invalid field.
- Toasts are polite live-region announcements; critical errors use assertive announcement
  only when the user’s action did not complete.
- Pull-to-refresh announces “Status updated” or “Couldn’t update.”

### 6.6 Copy rules

Use: “Protection is off,” “Not reporting,” “No recent check-in,” “Some checks didn’t pass,”
“You can change this any time.”

Avoid: “You failed,” “You turned it off again,” “We caught you,” “Tampering detected” without
device evidence, “You’re safe,” “100% protected,” “We see everything,” “Last chance.”

Every protection explanation includes the same boundary in accessible detail: Guardrail
filters supported DNS destinations only. It cannot inspect page content, images, or video
inside apps, and cannot guarantee every app, network, or downloaded file.

