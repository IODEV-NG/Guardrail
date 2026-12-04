# Guardrail — Web Token Pages

**Status:** NOT IMPLEMENTED. The pages, proxy routes, and headers do not exist. PLAN-05 / Q-02 remains a release blocker.

These pages are a separate workstream from Android. They exist because invitation and unsubscribe emails contain bearer tokens, while the implemented API only accepts POST JSON and serves no GET HTML.

---

## 1. Decision

**PROPOSED:** Serve two static, same-origin pages from the reverse proxy at `API_BASE_URL`:

- `GET /accountability/accept`
- `GET /accountability/unsubscribe`

The pages use semantic HTML, a small self-hosted CSS file, and a synchronous self-hosted JavaScript file. They do not use a SPA framework, third-party scripts, remote fonts, analytics, or a CMS.

Why static pages:

- The interaction is two forms, not an application.
- A smaller surface is easier to secure and test.
- No new runtime or dependency is introduced solely for token rendering.
- The backend remains the sole owner of token verification and mutation.
- No token needs to enter a client framework's router, state store, or devtools.

This is still a code workstream: the pages are application code even though they are static. They are not implemented by this plan.

---

## 2. Required hosting and routing

Target: one production origin, for example `https://guardrail.example`, with:

```text
https://guardrail.example/api/v1/*                 -> FastAPI
https://guardrail.example/accountability/accept    -> accept.html
https://guardrail.example/accountability/unsubscribe -> unsubscribe.html
https://guardrail.example/assets/token-pages/*     -> static CSS/JS
```

Proposed Caddy shape (not a committed configuration):

```caddyfile
example.com {
    handle /api/v1/* {
        reverse_proxy api:8000
    }
    handle /accountability/accept {
        rewrite * /token-pages/accept.html
        file_server
    }
    handle /accountability/unsubscribe {
        rewrite * /token-pages/unsubscribe.html
        file_server
    }
    handle /token-pages/* {
        file_server
    }
}
```

Requirements:

- The route must be exact-path, not a catch-all that swallows `/api/v1/*`.
- `/api/v1/*` must not be rewritten to an HTML page.
- The pages must be served over HTTPS.
- No separate cross-origin browser origin is needed; do not rely on CORS. The backend currently has no CORS middleware.
- The proxy must not add a trailing slash or redirect that drops/changes the query before the page script captures it.
- Static assets must be versioned or cache-busted; the HTML must be `no-store`.

### 2.1 Blocker

No `infrastructure/` directory, Caddy configuration, hostname, TLS certificate, or proxy owner exists in this checkout. **PLAN-05 / Q-02** must assign:

- production hostname and TLS ownership;
- proxy configuration owner;
- static asset deployment path;
- log retention/redaction owner;
- security-header review owner;
- rollback procedure.

---

## 3. URL structures

Invitation:

```text
https://<API_BASE_URL_HOST>/accountability/accept?contact_id=<uuid>&token=<opaque>
```

Unsubscribe:

```text
https://<API_BASE_URL_HOST>/accountability/unsubscribe?token=<opaque>
```

The backend builds these from `API_BASE_URL`. The token is 32 random bytes, URL-safe base64; the invitation is single-use and expires after 72 hours by default. The unsubscribe token is reusable until withdrawal/revocation/expiry (90-day default) but becomes invalid after use.

Do not shorten links with a third party. Do not wrap the link in an analytics redirect. Do not put the token in a fragment, path segment, or referrer-visible subresource.

---

## 4. Confirmation-first flow

### 4.1 Accept page

1. GET renders an explanation and a form. It performs **no** API call.
2. Page script captures `contact_id` and `token` from the query, validates only their presence/shape locally, stores them in a JavaScript closure, and calls `history.replaceState` to remove the token from the address bar.
3. The page shows the five consent classes with defaults:
   - offline: checked by default;
   - tampered: checked by default;
   - filtering: unchecked by default;
   - disabled: unchecked by default;
   - recovery: unchecked by default.
4. The contact can change the checkboxes and presses **Accept invitation**.
5. The page POSTs to `/api/v1/accountability/contacts/{contact_id}/accept` with `{token, consents}`.
6. On success, replace the form with a success state. On failure, show a generic message and keep the token in memory only for a bounded retry; do not put it back in the URL.

A separate **Decline invitation** button POSTs `{token}` to `/decline`; it must require its own explicit confirmation because it is a terminal relationship action.

### 4.2 Unsubscribe page

1. GET renders an explanation and a form. It performs **no** API call.
2. Script captures the token, removes it from the URL, and holds it in memory.
3. The page explains:
   - this withdraws all consent and revokes the trusted-contact relationship;
   - queued notifications are removed;
   - the contact record and PII are retained by the owner;
   - an email already handed to the relay may still arrive;
   - the owner must remove the contact before inviting the same address again.
4. The contact presses **Withdraw consent**.
5. The page POSTs `{"token":"..."}` to `/api/v1/accountability/unsubscribe`.
6. `204` shows success; `400 invalid_token` shows the same generic invalid/expired/used message.

### 4.3 GET safety

- GET never accepts, declines, unsubscribes, or revokes.
- No auto-submit on load.
- No `<img>` or other subresource that triggers an API mutation.
- Mail scanners and link previews may GET safely.
- HEAD requests return headers with no body and do not mutate.

This matters because scanners prefetch links and because the backend's own contract is POST-only.

---

## 5. Token capture and removal

Use one synchronous, self-hosted script loaded in `<head>`; do not use inline script if CSP forbids it. The script must run before any third-party or external resource (there are none).

```text
read URLSearchParams
  -> accept: require contact_id + token
  -> unsubscribe: require token
  -> keep values in closure variables
  -> history.replaceState(null, "", cleanPath)
       accept: /accountability/accept?contact_id=<id>   (token removed)
       unsubscribe: /accountability/unsubscribe
  -> bind form handlers
```

Rules:

- Do not store the token in `localStorage`, `sessionStorage`, cookies, IndexedDB, or the DOM.
- Do not include it in a hidden input.
- Do not log it, put it in error messages, or send it to any endpoint other than the documented POST.
- After `history.replaceState`, the browser's current URL and subsequent Referer are clean.
- A reload after capture loses the in-memory token; show “Reopen the link from your email” rather than trying to recover it from storage.
- `contact_id` may remain in the accept URL because it is not a bearer secret; still avoid logging it with the token.
- If the token is absent/malformed, render the generic invalid state without a POST.

---

## 6. Security headers

Serve these on both HTML pages and assets, adjusted only where noted:

```text
Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests
Referrer-Policy: no-referrer
Cache-Control: no-store
Pragma: no-cache
X-Content-Type-Options: nosniff
X-Frame-Options: DENY
Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=(), usb=()
Cross-Origin-Opener-Policy: same-origin
Cross-Origin-Resource-Policy: same-origin
Strict-Transport-Security: max-age=31536000; includeSubDomains
```

Notes:

- `default-src 'none'` requires every used asset to be explicitly allowed. Do not add a CDN exception.
- `form-action 'self'` is appropriate because POSTs go to the same origin's `/api/v1/*`.
- No `unsafe-inline` and no `unsafe-eval`.
- HSTS only after HTTPS is correctly deployed; do not preload without an operational decision.
- `X-Frame-Options` is retained for older browsers even though CSP `frame-ancestors` is primary.
- Do not add `Access-Control-Allow-Origin: *`.
- Do not add a service worker; it would expand the token-handling surface.

---

## 7. Logging and redaction

Token-bearing queries must not appear in:

- Caddy access logs;
- application access logs;
- reverse-proxy error logs;
- browser console;
- analytics (none should exist);
- crash reports (none on web);
- support tooling.

Implementation requirements:

- Disable access logging for `/accountability/accept` and `/accountability/unsubscribe`, or use a log format that records only the path and explicitly omits the query.
- Never log the `Referer` for these routes.
- Do not log request bodies; the API already does not log auth/token bodies.
- Ensure error pages do not echo the URL.
- Confirm upstream FastAPI access logs do not include the query; the GET is served by the proxy, not FastAPI.
- Add a test that greps captured proxy logs for the fixture token and fails if found.

If the chosen proxy cannot redact reliably, route these pages through a dedicated proxy/logging configuration rather than accepting query leakage.

---

## 8. Error handling

One generic page state for:

- malformed/missing token;
- unknown token;
- expired invitation;
- already accepted/declined;
- revoked contact;
- expired/used unsubscribe token;
- contact not found.

User-facing copy: “This link is not valid or has expired. Ask the account holder for a new invitation if you still want to be a trusted contact.” Do not distinguish used vs unknown vs revoked.

Other errors:

| Status | Behavior |
|---|---|
| `429` | “Too many attempts. Wait a few minutes and reopen the link.” Honor `Retry-After`. |
| `5xx` | “We could not complete this right now. Try again later.” No token in message. |
| Network failure | Keep token in memory for one retry; offer a clean retry button. |
| Validation 422 | Generic failure; do not print field names that could reveal internals. |

Success states must not overclaim:

- Accept: “You are now a trusted contact with the permissions you selected.” The worker may still fail to deliver future email; do not promise delivery.
- Unsubscribe: “Your consent has been withdrawn and this contact relationship is revoked.” Do not say the contact was deleted.

---

## 9. Accessibility

- Semantic landmarks, one `h1`, labeled form controls, `fieldset`/`legend` for consent classes.
- Visible labels, not placeholder-only.
- Error summary at the top with links to fields; focus moves to it.
- 48 px minimum targets; 320 px viewport; 200% zoom without horizontal scrolling.
- Keyboard-only operation; visible focus; Enter/Space activate controls.
- Screen-reader announcements for submitting, success, and generic failure.
- Reduced-motion support; no decorative animation required.
- Do not rely on colour for error/success.
- No external font; use a self-hosted or system stack. The review board's Google Fonts are review-only.
- No-JS behavior: show a clear message that JavaScript is required for secure confirmation and instruct the user to reopen the link in a supported browser; do not submit the token via a GET fallback.

---

## 10. Mail scanner and link-prefetch safety

- GET is side-effect-free.
- No auto-POST, no meta refresh, no image beacon.
- The token is removed from the visible URL before the user interacts.
- `Referrer-Policy: no-referrer` prevents leakage to any future link.
- No third-party assets means no third-party Referer or script access.
- A scanner consuming the token by GET does not consume its server-side single-use state; only the POST does.
- Do not implement one-click unsubscribe via `List-Unsubscribe-Post`: the backend expects JSON `{token}` and does not support the mailbox-provider POST shape. The adapter emits `List-Unsubscribe` URL only.
- If a provider prefetches and follows the link, it sees only the confirmation page.

---

## 11. Browser test matrix

Required before release:

| Area | Checks |
|---|---|
| Chromium | Latest stable; keyboard; CSP; 320 px; 200% zoom |
| Firefox | Latest stable; CSP; Referrer-Policy; form behavior |
| Safari/WebKit | Latest supported macOS/iOS; 200% text; focus; no external requests |
| Accessibility | Screen reader + keyboard-only accept/decline/unsubscribe |
| Security | No token in URL after load; no token in Referer; no token in console/network logs; CSP blocks injected script |
| Failure | Invalid, expired, used, revoked, 429, 5xx, offline |
| Scanner | GET/HEAD prefetch does not mutate; no auto-submit |

No browser or assistive-technology test has been performed in this planning task.

---

## 12. Workstream and ownership

This workstream can proceed in parallel with Android M1–M3, but it is blocked on PLAN-05 / Q-02. Suggested sequence:

1. Approve hosting owner, hostname, TLS, proxy config, and log policy.
2. Implement static pages and assets in a new `web/token-pages/` area (not created by this plan).
3. Add proxy routes and headers; verify no API route conflict.
4. Add security/log-redaction tests.
5. Add browser/accessibility tests.
6. Test with backend staging and fake SMTP only.
7. Release only after PLAN-05 / Q-02 and PLAN-07 / Q-03 decisions are recorded.

No route, page, proxy configuration, or email was created or sent.
