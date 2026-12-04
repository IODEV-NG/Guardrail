# Guardrail — Mobile Design System

**Status:** Design review draft. Tokens are derived from `Guardrail-Brand-Kit/` v1.0 and must
not replace it. No production component library exists yet.

## 1. Design direction: Steady clarity

Guardrail should feel like a steady presence, not a security alarm. The interface uses the
brand’s Ice, Midnight, and Guardrail Blue foundation, soft geometry, and a single restrained
gradient accent. Status is the only place where semantic colour becomes prominent.

Principles applied visually:

- **Calm first.** Large quiet surfaces, one decision per viewport, no red unless something is
  destructive or a request failed.
- **One strong anchor.** The status hero is the visual centre of Home; everything else is
  secondary.
- **Evidence is visible.** Timestamps, state names, and policy versions are treated as
  first-class content, not buried in diagnostics.
- **Soft, not childish.** 20–28 dp card radii, 2 px rounded icons, no cartoon mascots.
- **No fear effects.** No pulsing red, shaking, urgent countdowns, or threat imagery.
- **The guardrail line.** A thin cyan→blue→violet line may mark progress, the top of the
  status hero, or the active onboarding step. It is decorative and never the only state cue.

## 2. Colour tokens

### 2.1 Brand foundation

| Token | Value | Use |
|---|---|---|
| `brand/blue-500` | `#0080FB` | Logo, large graphics, gradient midpoint. Not body text on white. |
| `brand/blue-600` | `#0066D6` | Primary buttons, links, active navigation, focus. |
| `brand/blue-700` | `#0050AD` | Pressed primary, high-emphasis text on tint. |
| `brand/blue-100` | `#D6E8FF` | Selected chips, subtle highlights. |
| `brand/blue-50` | `#EBF4FF` | Info tint, selected rows. |
| `midnight/600` | `#0A1F5C` | Headlines, dark hero base. |
| `midnight/700` | `#071E4A` | Deep backgrounds. |
| `ink/900` | `#0B1430` | Primary text on light surfaces. |
| `slate/600` | `#3F5073` | Secondary body. |
| `slate/500` | `#5E7094` | Tertiary labels, captions. |
| `border/200` | `#D3E5FB` | Card borders, dividers on Ice. |
| `divider/100` | `#E8EFFB` | Internal separators. |
| `surface/ice` | `#F4F8FF` | App background. |
| `surface/white` | `#FFFFFF` | Cards, sheets. |
| `accent/cyan` | `#00F2FC` | Gradient start, focus ring on dark, small highlights. |
| `accent/ultraviolet` | `#4915F8` | Gradient end, restrained offline accent. |

### 2.2 Semantic colours

| Token | Value | Use |
|---|---|---|
| `success/500` | `#12A150` | Protected icon/fill. |
| `success/700` | `#0B7A3B` | Success text on tint. |
| `success/50` | `#E6F6EC` | Success tint. |
| `warning/500` | `#F5A300` | Degraded icon/fill. |
| `warning/700` | `#8A5A00` | Warning text on tint. |
| `warning/50` | `#FFF4DB` | Warning tint. |
| `error/500` | `#E5484D` | Destructive fill, error icon. |
| `error/700` | `#B42328` | Error text on tint. |
| `error/50` | `#FDECEC` | Error tint. |
| `info/500` | `#0080FB` | Unverified/informational. |
| `info/700` | `#0050AD` | Info text. |
| `info/50` | `#EBF4FF` | Info tint. |
| `off/500` | `#5E7094` | Disabled/off icon. |
| `off/700` | `#3F5073` | Disabled/off text. |
| `off/50` | `#E8EFFB` | Disabled/off tint. |
| `offline/500` | `#4915F8` | Offline icon accent. |
| `offline/50` | `#E7E0FF` | Offline tint. |
| `offline/700` | `#3A2A8F` | Offline text on tint. |

### 2.3 Protection state mapping

| State | Background | Icon/accent | Text | Border |
|---|---|---|---|---|
| `PROTECTED` | `success/50` | `success/700` | `success/700` | 1 px `success/500` at 20% |
| `DEGRADED` | `warning/50` | `warning/700` | `warning/700` | 1 px `warning/500` at 20% |
| `UNVERIFIED` | `info/50` | `info/700` | `info/700` | 1 px dashed `info/500` at 35% |
| `DISABLED` | `off/50` | `off/700` | `off/700` | 1 px `off/500` at 20% |
| `OFFLINE_OR_UNREACHABLE` | `offline/50` | `offline/700` | `offline/700` | 1 px `offline/500` at 20% |

State glyphs use the 700 token on the 50 tint. `warning/500` on `warning/50` is only
1.90:1, so it cannot carry a 24 px state icon. Decorative fills may use 500 only when a
measured 3:1 non-text contrast is confirmed.

The Home hero is a Midnight gradient card. These tints are used for the icon container,
status chip, and supporting surfaces, not as a full-page alert colour.

### 2.4 Gradient

- Brand gradient: 135°, `#00F2FC → #0080FB → #4915F8`.
- Hero background: 160°, `#0A1F5C → #071E4A`, with a low-opacity cyan radial highlight.
- Never place body copy directly on the full saturation brand gradient. Use white or
  Midnight-on-Cyan with verified contrast.

## 3. Typography

Brand families: **Poppins** for display/headings and **Inter** for body/interface. Use bundled
or platform-hosted fonts where possible; no third-party runtime dependency on the token pages.

| Style | Family / weight | Mobile size / line | Use |
|---|---|---|---|
| Display | Poppins Bold 700 | 40 / 44 | Welcome only |
| H1 | Poppins Bold 700 | 30 / 36 | Screen titles, state label |
| H2 | Poppins SemiBold 600 | 24 / 30 | Section titles |
| H3 | Poppins SemiBold 600 | 20 / 26 | Cards, sheet titles |
| Body L | Inter Regular 400 | 17 / 26 | Introductory copy |
| Body | Inter Regular 400 | 16 / 24 | Default |
| Body Strong | Inter SemiBold 600 | 16 / 24 | Emphasis, values |
| Small | Inter Medium 500 | 14 / 20 | Metadata, helper text |
| Caption | Inter Medium 500 | 12 / 16 | Footnotes, legal |
| Button | Poppins SemiBold 600 | 15 / 20 | All button labels |
| Eyebrow | Poppins SemiBold 600 | 11 / 16, +18% tracking, uppercase | Section labels |

Rules: sentence case for headings; no all-caps body; line length 45–70 characters on web and
full width minus 40 dp on mobile; never below 12 sp; support 200% font scaling without
clipping. Use tabular numerals only for timestamps if the platform supports them.

## 4. Spacing, shape, elevation

- **Spacing:** 4 pt base — 4, 8, 12, 16, 20, 24, 32, 40, 48.
- **Screen margins:** 20 dp mobile; 16 dp for dense lists; 24 dp on tablets.
- **Card padding:** 20 dp; compact rows 16 dp.
- **Radii:** 8 (small chips), 12 (buttons/inputs), 20 (cards), 28 (sheets/hero), full (pills).
- **Elevation:** navy-tinted, never pure black.
  - `sm`: `0 2 8 rgba(10,31,92,.06)`
  - `md`: `0 6 18 rgba(10,31,92,.10)`
  - `lg`: `0 16 32 rgba(10,31,92,.16)`
- **Borders:** 1 px `#D3E5FB` on light cards; avoid border + heavy shadow together.
- **Touch targets:** minimum 48×48 dp Android, 44×44 pt iOS; visual icon may be 24.
- **Bottom navigation:** 72 dp + safe-area inset; 4 items; label always visible.
- **Sheets:** 28 dp top radius; drag handle 36×4 dp; max height 92%; scroll inside.

## 5. Iconography and illustration

- 2 px stroke, rounded caps and joins, 24 px grid; filled state icons may use the shield motif.
- State icons:
  - Protected: shield-check.
  - Partly protected: half-filled shield.
  - Checking: dotted shield with a question mark, not a warning triangle.
  - Off: shield with a slash, neutral.
  - Not reporting: shield with a slashed cloud.
- Platform icons: Android robot silhouette and Apple mark supplied by platform assets; use
  monochrome, not brand-coloured.
- Illustrations: geometric shield/road lines, low detail, never depict people’s faces, bodies,
  or explicit content. No lock imagery that implies surveillance.
- Empty-state illustrations use Ice/Blue line art at ≤160 dp.

## 6. Motion

| Pattern | Duration | Easing |
|---|---|---|
| Screen push/pop | 220 ms | standard ease-out |
| Sheet enter | 260 ms | decelerate |
| Status change cross-fade | 180 ms | ease-in-out |
| Button press | 90 ms | linear scale 0.98 |
| Save/toast | 160 ms | ease-out |

- Respect “Remove animations” / Reduce Motion; replace movement with a 120 ms opacity change.
- No looping animation on a protection state. No red pulse. A progress ring may rotate slowly
  only during an active setup step.
- Haptics: light confirmation on successful save; no error buzz for `DISABLED`.

## 7. Component inventory

Every component below needs default, pressed, focused, disabled, loading, and error variants
where applicable. All labels are the accessible name unless an explicit `contentDescription`
is specified.

### 7.1 Navigation and structure

| Component | Spec | Variants |
|---|---|---|
| `AppBar` | 56 dp; 20 dp side inset; optional back, title, one action | root, pushed, transparent over hero |
| `BottomNav` | 4 items, 72 dp, icon 24 + 11 sp label | default, selected, badge, hidden on keyboard |
| `DeviceChip` | pill, 36 dp high, device icon + name + chevron | single device, multiple, loading, no device |
| `SectionHeader` | H3 + optional trailing text action | default, with count |
| `SettingsRow` | 56–64 dp; icon, label, value, chevron | default, destructive, disabled, loading value |
| `SegmentedFilter` | 36 dp; 3 options with counts | selected, unselected, overflow at 320 dp |
| `Sheet` | 28 dp radius, drag handle, scroll body, sticky footer | half, full, dismissible, blocking |
| `Dialog` | max 340 dp wide, title, body, actions stacked on narrow | confirm, destructive, blocking |

### 7.2 Status and evidence

| Component | Spec | Variants |
|---|---|---|
| `StatusHero` | Midnight gradient; icon tile 56; label H1; body; timestamp; action | five states; live, cached, loading |
| `StatusChip` | 28 dp pill; icon 14 + label 12; tinted | five states; compact, with exact state |
| `StateGuideRow` | icon, label, definition, next step | five states |
| `EvidenceGrid` | 2-column label/value; timestamps wrap | default, loading, unavailable |
| `PolicyRow` | icon, plain label, configuration status (“Configured”/“Unavailable”); version in helper | configured, verified, unavailable, loading; never “On” from policy alone when the state is offline |
| `ScopeDisclosure` | bordered Ice card with “covers / does not cover” | default, compact |
| `Timestamp` | relative + accessible exact value | live, stale, unknown |

### 7.3 Actions and feedback

| Component | Spec | Variants |
|---|---|---|
| `Button/Primary` | 52 dp, radius 12, Blue 600, white Poppins 15 | default, pressed, loading, disabled |
| `Button/Secondary` | 52 dp, white/Ice, Midnight border | default, pressed, disabled |
| `Button/Destructive` | 52 dp, Error 700, white | default, pressed, loading, disabled |
| `Button/Text` | 48 dp target, Blue 600 label | default, destructive, disabled |
| `IconButton` | 48 dp target; 24 icon; tooltip/content description required | default, selected |
| `InlineBanner` | full-width, icon + text + optional action | info, warning, error, success, offline |
| `Toast` | bottom above nav; 4 s; polite live region | success, neutral, error |
| `EmptyState` | line illustration ≤160, H3, body, optional CTA | no data, no results, offline |
| `ErrorState` | icon, H3, body, retry | request failed, not found, blocked |
| `Skeleton` | Ice/Blue 100 shimmer disabled under Reduce Motion | line, card, hero, list |

### 7.4 Forms

| Component | Spec | Variants |
|---|---|---|
| `TextField` | 52 dp; label above; helper/error below; 12 radius | default, focused, filled, error, disabled |
| `PasswordField` | TextField + show/hide 48 dp action | hidden, visible, error |
| `CheckboxRow` | 24 box + 44 label area; whole row tappable | checked, unchecked, disabled, error |
| `SwitchRow` | 52 dp min; label, helper, switch; effective-state text | on, off, disabled, pending |
| `PermissionRow` | class label, contact consent text, owner switch, effective badge | both on, contact off, owner off, not accepted |
| `FormErrorSummary` | top of form; links to fields; announced | one, multiple |
| `StickySaveBar` | 64 dp + safe area; save/discard; dirty count | hidden, dirty, saving, error |

### 7.5 Contacts, activity, devices

| Component | Spec | Variants |
|---|---|---|
| `ContactRow` | 72 dp; avatar 40; name, email/status; chip; chevron | accepted, pending, revoked, loading |
| `ContactAvatar` | initials on Blue 50; deterministic colour from ID | small 28, medium 40, stack |
| `ConsentMatrix` | five rows; “They allow” + “You allow” + effective | accepted, pending, revoked |
| `DeliveryRow` | class icon, contact, status, time; 64 dp | pending, retrying, handed_off, sent, dead |
| `DeliveryStatusChip` | 24 dp pill; labels Queued, Trying again, Handed to email service, Email service accepted, Couldn’t send | five statuses |
| `DeviceRow` | platform icon, name, state + last check | active, current, revoked, loading |
| `PermissionCallout` | illustrated two-key explanation | default |
| `TokenPageShell` | web: 480 px max, logo, card, footer; same-origin route required | invite, unsubscribe, error; hosting route is a release blocker |

## 8. Content design

### 8.1 Voice

Calm, direct, respectful, transparent. Short sentences. Name the state, then the evidence,
then the choice. Never use shame, urgency, surveillance language, or promises of absolute
safety.

### 8.2 Standard copy blocks

| Context | Approved copy |
|---|---|
| Protected | “Protected” / “Local filtering components were verified at the last check. This covers supported DNS destinations, not every app, network, file, or in-app image.” |
| Degraded | “Partly protected” / “Some protection is active, but not every check passed.” |
| Unverified | “Checking protection” / “Guardrail hasn’t confirmed the filtering components yet.” |
| Disabled | “Protection off” / “Filtering is currently off on this phone.” |
| Offline | “Not reporting” / “No recent check-in. The phone may be off or offline; this does not confirm protection was removed.” |
| Offline policy | “Last applied policy” / “Configuration from the last report. Current enforcement is not verified.” |
| Pause | “Pause all alert emails” / “Protection continues. Already-sent emails can’t be recalled.” |
| Delivery | “Sent to email service” / “This doesn’t confirm it was delivered or read.” |
| Privacy | “Guardrail never collects browsing history, page content, messages, or keystrokes.” |

### 8.3 Disclosure requirements

- The state detail must contain the scope limitation (“cannot guarantee every app, network,
  downloaded file, or image or video inside an app”).
- The invite page must say the contact cannot control the phone and can withdraw.
- The pause confirmation must say protection is unaffected.
- Device removal must say it does not remotely turn off filtering.
- `sent` must not be described as delivered or read.
- Policy rows must not imply current enforcement when the device is `OFFLINE_OR_UNREACHABLE`.

### 8.4 Delivery vocabulary

| API delivery `class` | Consent / permission key | User-facing label |
|---|---|---|
| `offline` | `offline` | Phone not reporting |
| `tampered` | `tampered` | Protection integrity problem |
| `filtering_unavailable` | `filtering` | Filtering unavailable |
| `disabled` | `disabled` | Protection turned off |
| `recovery` | `recovery` | Protection restored |
| `invitation` | none | Invitation (delivery only, never an alert) |

Preferences requests use only the five consent/permission keys. `filtering_unavailable` and
`invitation` must never be sent as preference keys.

## 9. Android-first adaptation notes

- Compose Material 3 structure may be used for behaviour, but colour, type, shape, and copy
  come from this system.
- Use edge-to-edge with safe-area insets; bottom navigation sits above gesture navigation.
- System permission dialogs remain system-styled and are never imitated.
- iOS adaptation uses SwiftUI navigation/sheets and 44 pt touch targets. It must not inherit
  Android-specific claims: background heartbeat cadence and VPN behaviour are platform
  dependent. `ios-enrollment.md` governs capability copy.

## 10. Design-system acceptance checks

1. Every protection state is distinguishable without colour.
2. Text/background pairs meet WCAG 2.1 AA; Blue 500 is not used for small text on white.
3. All interactive targets meet 48 dp Android / 44 pt iOS.
4. No screen uses error red for a user-chosen `DISABLED` state.
5. All timestamps have an accessible exact value, not only “2m ago.”
6. No component displays a raw token, public key, key ID, SMTP error, or internal code.
7. All destructive dialogs name the object and the irreversibility.
