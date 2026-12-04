# Guardrail — Accessibility and Responsive Behavior

**Status:** Design requirements for review. Verification on hardware and with assistive
technology is still required; nothing here is claimed as tested.

## 1. Standard and obligations

- Target **WCAG 2.1 AA** for the two web token pages.
- Follow Android accessibility guidance and iOS accessibility equivalents for native screens.
- Meet platform minimum touch targets (48×48 dp Android, 44×44 pt iOS), even when the visual
  icon is smaller.
- Support portrait and landscape, 200% font scaling, screen readers, switch access, and
  reduced motion.
- Accessibility is a release gate, not a post-launch enhancement.

## 2. Colour and contrast

- Body text: ≥4.5:1. Large text (≥18 pt regular or ≥14 pt bold): ≥3:1.
- Non-text controls, icons conveying state, and focus indicators: ≥3:1.
- Brand rules:
  - White on Blue 600 `#0066D6` = 5.42:1; approved for buttons and small text.
  - White on Blue 500 `#0080FB` = 3.83:1; large graphics/buttons only, not body copy.
  - Blue 600 on white = 5.42:1; approved for links.
  - Midnight on Cyan = 11.08:1; approved.
- State text and glyph pairs were calculated with the WCAG relative-luminance formula:

| State | Text token on tint | Measured contrast | State glyph |
|---|---|---|---|
| Protected | `#0B7A3B` on `#E6F6EC` | 4.86:1 | `success/700` |
| Partly protected | `#8A5A00` on `#FFF4DB` | 5.42:1 | `warning/700` |
| Checking protection | `#0050AD` on `#EBF4FF` | 6.88:1 | `info/700` |
| Protection off | `#3F5073` on `#E8EFFB` | 6.97:1 | `off/700` |
| Not reporting | `#3A2A8F` on `#E7E0FF` | 8.65:1 | `offline/700` |

- `warning/500` on `warning/50` is only 1.90:1 and must not carry a 24 px state glyph.
  State glyphs use the 700 token. Decorative fills may use 500 only when measured at ≥3:1.
- These are calculated values, not a browser or device test. Recheck in the implementation
  with the actual composited colours.
- Colour never carries meaning alone. Each state has icon + visible label + accessible text.

## 3. Screen reader semantics

### 3.1 Status hero

Announce as one grouped element, then expose the action separately:

> “Protection status: Not reporting. No recent check-in. The phone may be off or offline. This
> does not confirm protection was removed. Last check 12 minutes ago. Button: Check again.”

Requirements:
- Accessibility label includes the user-facing label, exact API state in a details-only
  context if needed, meaning, last check, and that it is not live when cached.
- Do not announce decorative gradient, icon tile, or shield.
- The exact state token (`OFFLINE_OR_UNREACHABLE`) is available in details but is not read as
  the primary label.

### 3.2 Lists

- Contact row: “Alex Morgan, accepted trusted contact, email alex@example.test, 3 alert types
  active. Button.”
- Pending: include expiry as relative + exact in the detail.
- Delivery row: “Protection turned off alert, sent to email service, 2 hours ago, attempt 1.
  Button.”
- Device row: “Pixel 9, this phone, protected, last reported 2 minutes ago. Button.”
- Do not read repeated decorative icons or status dot names.

### 3.3 Forms

- Label is programmatically associated with the field; placeholder is not a label.
- Helper text and error text are referenced by `aria-describedby` / platform equivalent.
- Errors announce through a live region and move focus to the summary, then the field.
- Required fields are identified in text, not only by an asterisk.
- Password visibility toggle has a state-aware label: “Show password” / “Hide password.”
- Switch rows expose label, current state, and helper. Effective permission is not announced
  as the switch state; the switch is the owner permission only.

### 3.4 Timestamps

Every relative time has an exact accessible value in the same element or detail sheet:
“Last check 2 minutes ago, 14 November 2026 at 10:42 UTC.” Do not announce only “2m.”

## 4. Focus and navigation

- Move focus to the new screen’s H1 on navigation; announce the screen title.
- Sheets trap focus while open and restore it to the invoking element on close.
- The first destructive action is never auto-focused.
- Logical reading order follows visual hierarchy: app bar → banner → state → evidence →
  actions → secondary sections.
- Bottom navigation identifies the selected tab and exposes a “tab” role/semantics.
- Back closes the topmost sheet/dialog before changing screens.
- Skip-link equivalent is not required in the native app; the web token pages provide a
  “Skip to invitation details” link.

## 5. Touch, gesture, and motor access

- All controls have a visible label and a 48 dp / 44 pt target.
- No action is gesture-only. Swipe actions are intentionally not used for contact management.
- Pull-to-refresh has a visible refresh affordance in the app bar or an explicit “Check again”
  action.
- Dialogs have a visible Cancel; Android back and iOS swipe-down behaviour match.
- Time-dependent actions are not required. No countdown to act.
- Form fields support autofill/password managers and do not block paste.

## 6. Text scaling and content

- Support 200% font scaling without horizontal scrolling or clipped critical text.
- Status hero grows vertically; actions wrap to a stack at large text.
- Bottom navigation labels may wrap to two lines at 200%; icons remain aligned.
- Tables become stacked label/value pairs at large text and narrow width.
- Avoid fixed-height text containers; use min-height.
- Long device names truncate with ellipsis in rows and show full value in detail. Contact names
  wrap to two lines; email truncates in the middle.
- Truncation must not hide the only occurrence of a critical value; detail screens always
  expose it fully.

## 7. Motion and vestibular safety

- Respect Android “Remove animations” and iOS “Reduce Motion.”
- Replace slide/push transitions with 120 ms cross-fade when reduced.
- No parallax, bouncing, shaking, or looping attention animation.
- Progress rings may rotate only while work is active; stop on error or completion.
- Toast/snackbar movement is minimal and does not block reading.

## 8. Haptics and sound

- Haptics are optional and never the sole feedback.
- Light success haptic on save is allowed; no error vibration for `DISABLED`, offline, or
  missing heartbeat.
- No sound effects in the MVP.
- System notification/permission feedback remains platform-controlled.

## 9. Responsive layout

### 9.1 Breakpoints

| Width | Layout |
|---|---|
| 320–359 dp | Compact: 16 dp margins; hero actions stack; metadata one column; bottom nav labels 10 sp minimum, allow 2 lines. |
| 360–599 dp | Standard phone: 20 dp margins; two-column metadata where values are short. |
| 600–839 dp | Large phone/small tablet: 24 dp margins; 2-column card grid where it does not split a decision; nav rail may replace bottom nav. |
| ≥840 dp | Tablet/foldable: centered 720 dp content column or 2-pane list/detail; sheets become side panels where platform-appropriate. |

- Design reference frames are 390×844 and 412×915. The compact 320 dp layout is a required
  test, not an afterthought.
- Landscape: allow vertical scrolling; never lock orientation. Status hero remains first.
- Foldables: avoid placing a single decision across the hinge; use the platform posture API
  when implementation begins.
- Keyboard: forms scroll above the keyboard; sticky save bar moves with the inset.

### 9.2 Component reflow

| Component | Narrow / large text behavior |
|---|---|
| Status hero | Label and action stack; timestamp wraps below. |
| Policy rows | Value moves below label when width <340 dp. |
| Contact row | Email hidden in compact width if name/status already identify the row; full email in detail. |
| Permission row | Contact-consent helper wraps beneath the label; switch stays on trailing edge. |
| Device selector | Full-width sheet on phones; popover on tablets. |
| Segmented filter | Horizontally scrollable with visible edge fade, or switch to dropdown at 320 dp if labels clip. |
| Evidence grid | One column below 360 dp. |
| Dialog | Full-width bottom sheet on compact phones; centered dialog on tablets. |

### 9.3 Android specifics

- Edge-to-edge; account for status bar, gesture navigation, and display cutouts.
- Predictive back preview should not reveal protected content behind a blocking dialog.
- System font scale is honored; do not use `dp` for text.
- TalkBack, Switch Access, and keyboard navigation are release checks.
- Do not request Accessibility Service, device-admin, or notification-listener access.

### 9.4 iOS adaptation

- Use SwiftUI dynamic type, VoiceOver, and 44 pt targets.
- Sheets replace Android bottom sheets; back is navigation-bar leading or swipe-back.
- Background heartbeat cadence and DNS enforcement must use capability-specific copy from
  `ios-enrollment.md`; never copy Android’s “always works offline” promise verbatim.
- Do not display VPN-specific instructions on iOS. Display the actual iOS capability state or
  a documented “not available on this device” state.

### 9.5 Explicit acceptance criteria

These are requirements, not results. None has been verified in this revision.

| ID | Requirement |
|---|---|
| A11Y-01 | At 320 dp width, no horizontal scrolling; the status hero, policy rows, permission rows, and destructive dialogs reflow without clipping. |
| A11Y-02 | At 200% font scaling, all critical labels, values, errors, and actions remain readable; text containers grow and never clip. |
| A11Y-03 | Sheet and dialog bodies scroll independently; headers and sticky actions remain reachable; content is never trapped behind a fixed footer. |
| A11Y-04 | TalkBack/VoiceOver announce the state label, meaning, exact timestamp, and available action; decorative icons are not announced. |
| A11Y-05 | Web token pages support keyboard-only operation in logical tab order, with visible focus on every control. |
| A11Y-06 | Focus is never obscured by sticky UI; opening sheets moves focus in, closing restores it. |
| A11Y-07 | Every protection state is distinguishable without colour by label and icon. |
| A11Y-08 | All five state text pairs meet 4.5:1 and state glyphs meet 3:1 on their tint. |
| A11Y-09 | Interactive targets are at least 48×48 dp Android and 44×44 pt iOS. |
| A11Y-10 | Reduce Motion removes slides, parallax, and looping animation; state meaning remains available. |
| A11Y-11 | Every relative timestamp has an exact accessible value, including the UTC date and time. |
| A11Y-12 | Bottom navigation and sticky actions sit above the safe-area/gesture inset; content is not hidden by the status bar, cutout, or navigation bar. |
| A11Y-13 | Cached or offline data is announced once as not live; no row implies current enforcement from stale policy. |

## 10. Web token pages

The invitation and unsubscribe pages are the only browser surfaces in this phase.

- Max content width 480 px; 20 px side padding; single column.
- Minimum body 16 px; inputs 16 px to avoid iOS zoom; buttons 48 px high.
- Semantic landmarks: header, main, footer; one H1.
- Native `<fieldset>`/`<legend>` for consent classes; each checkbox has a visible label and
  helper.
- Error summary at the top with links to fields; inline errors below fields.
- `Referrer-Policy: no-referrer`; self-only CSP, `X-Content-Type-Options: nosniff`,
  `Cache-Control: no-store`; no third-party fonts, analytics, images, or scripts.
- Remove token from the visible URL after reading; do not place it in history state, logs,
  proxy access logs, analytics, crash reports, or error reporting.
- Support 200% browser zoom and 320 px width without horizontal scroll.
- Keyboard-only operation: skip link, visible focus, logical tab order, no keyboard trap,
  reachable accept/decline/unsubscribe controls, and Escape/back behavior that does not mutate.
- The page works without JavaScript for reading the explanation; POST actions require the
  application layer and must show a clear no-script message if unavailable.
- Do not autofocus the destructive unsubscribe button.
- Decline/close actions remain available throughout the form.

## 11. Error and status announcements

- `role="alert"` / assertive announcement only for errors caused by the user’s current action
  that block completion.
- `role="status"` / polite announcement for saved, refreshed, copied, or paused confirmations.
- Cached/offline status is announced once on entry, not repeatedly.
- Form error summary receives focus; individual errors remain linked.
- A screen reader must be able to distinguish “Sent to email service” from “Delivered” or
  “Read.” Use the full visible wording, not a checkmark alone.

## 12. Verification plan (required before release)

| Area | Method |
|---|---|
| Contrast | Automated token audit plus manual spot checks for every state chip and text pair. |
| TalkBack | Complete first-run, status recovery, contact invite, permission change, device removal. |
| VoiceOver | iOS adaptation of the same critical journeys. |
| Font scale | 200% on 320 dp and 390 dp; no clipping of state, action, or error. |
| Switch Access | Reach all controls in logical order; no gesture-only action. |
| Keyboard/web | Tab order, focus visibility, field errors, dialog focus trap on token pages. |
| Reduce Motion | No slides/loops; progress still understandable. |
| Offline | Cached state labelled; actions fail safely; no false “Protected.” |
| Screen reader copy | State semantics, exact timestamps, two-sided consent, destructive consequences. |

### 12.1 Tests actually performed for this revision

**None of the accessibility acceptance criteria were tested.** No TalkBack, VoiceOver,
Switch Access, browser, keyboard, screen-reader, Android hardware, iOS hardware, 320 dp
device, or 200% font-scale test was run. The only accessibility evidence produced was a
static WCAG contrast calculation for the five state text pairs.

All verification-plan rows and A11Y-01 through A11Y-13 remain **NOT VERIFIED**. No
accessibility claim may be made from this document alone.
