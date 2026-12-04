# Runbooks

**Status:** Phase 0. Index only — **no runbook is written yet, deliberately.**

Runbooks describe how to operate software that exists. Writing procedures before the backend
exists would produce confident-looking instructions nobody has executed, which this project
treats as a defect. Each entry below is written and exercised when its component is
implemented, starting in Phase 1.

## Planned runbooks

| Runbook | Covers | Written in |
|---|---|---|
| `local-development.md` | Bringing up the local stack, running migrations, running tests, resetting a scratch database | Phase 1 |
| `deployment.md` | First deploy, DNS/TLS with Caddy, environment preparation, smoke checks | Phase 1 |
| `backup-restore.md` | Encrypted backup schedule and a **tested** restore drill | Phase 1 |
| `incident-response.md` | Suspected credential compromise, key rotation, notification of affected users | Phase 1 |
| `monitoring-alerts.md` | What is alerted on, thresholds, and who responds | Phase 1 |
| `device-support.md` | Diagnosing "protection not working" reports without requesting browsing data | Phase 2 |
| `release-and-rollback.md` | Versioning, migration safety, rollback path | Phase 2 |

## Rules for these documents

- Every command in a runbook must have been executed successfully on the stated environment.
  Untested commands are marked **NOT VERIFIED**.
- Restore procedures are only valid after a real restore has been performed and timed.
- Runbooks never instruct anyone to read a user's browsing data or to bypass the consent
  requirements in [`../security.md`](../security.md).
