# Policy updater (go-live milestone 1, first item)

The phone now asks the backend for its policy on a schedule and installs the
signed artifact the response names. Before this, `PolicyRuntime.update()` was
never called, so only a policy already on disk could be enforced.

## Pieces

| Piece | Where | Job |
|---|---|---|
| `HttpProtectionApi.policy()` | `:core:data` | `GET /api/v1/protection/policy?device_id=…` with the bearer token and `If-None-Match`. Returns the raw body (parsed later by the strict `:core:policy` parser) and the `ETag`, or "not modified" on 304. Same transport rules as every other call: HTTPS only, no redirects, 64 KiB cap, only stable error codes kept. |
| `ApiPolicySource` | `:core:data` | Reads the enrolled device, calls the route through `AuthSessionManager.authorized` (one shared token refresh on 401) and classifies the answer as document, not modified, retry or stop. |
| `PolicyUpdater` | `:core:data` | Runs the schedule, parses the response with `PolicyDescriptors.parseResponse`, hands it to `PolicyRuntime.update()`, and decides when to ask next. |
| `GuardrailVpnService` | `:service:vpn` | Starts the updater once the tunnel is up, asks for a check when the network comes back, republishes protection evidence after an install, and stops the updater on teardown. |

`:core:data` now depends on `:core:policy` (pure JVM, no Android).

## Schedule (`PolicyUpdateTiming`)

| Situation | Next check |
|---|---|
| Fresh policy active, or 304 | 6 h + up to 30 min jitter |
| No policy yet, expired, or clock untrusted | 15 min |
| Network, 5xx, 429, artifact unavailable, rejected response or artifact | 1 min, 5 min, 15 min, then every 60 min |
| Server `Retry-After` | honoured, never shorter than our own step, capped at 6 h |
| Network comes back | asked again after a 2 s debounce, never within 30 s of the last check |
| Signed out (401 after refresh), 403, 404, revoked device, backend URL not set or not HTTPS | stop until the service starts again |
| No enrolled device yet | retry on the backoff, so enrolment finishing later is picked up |

## Fail-closed rules

* Nothing in the updater clears or weakens the active policy. Every failure
  keeps the last known good answering DNS. The runtime's own checks
  (signature, descriptor match, clock, downgrade, required categories) still
  decide what is installed.
* The `ETag` is kept in memory only after its response was fully applied
  (installed, unchanged, or downgrade ignored). A failed install always gets a
  full document next time, so a 304 can never hide a policy that did not
  install. A 304 to a request that sent no validator is treated as an error.
* Only fixed reason codes are logged (for example `policy_update:rejected:url_host`).
  No URL, domain or token.

## Still needed before production

* `PolicyHost.ARTIFACT_HOSTS` is empty and no keyring ships in the app. Until
  both are set, a response that names an artifact is rejected (`url_host`) and
  retried on the backoff; with no keyring the updater does not start at all.
* The heartbeat still reports `policy_version = 0`; reporting the installed
  version is a separate change because the backend compares it with the latest.
* No WorkManager job: checks run only while the VPN service runs (which is
  whenever protection is on).

## Tests

`PolicyUpdaterTest` (16) drives the real `PolicyRuntime` with the synthetic
signed corpus from `:core:policy` (test keys only). `PolicySourceTest` (9)
covers the HTTP route against a local server and the answer classification.
The `GuardrailVpnService` wiring was not compiled for this change (no Android
SDK was available); build the app once before merging a release.
