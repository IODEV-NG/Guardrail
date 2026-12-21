# Contributing to Guardrail

Thanks for your interest in Guardrail. Contributions are welcome when they improve correctness, privacy, security, accessibility, reliability, or the quality of the project documentation.

## Current project status

Guardrail is a development preview. The Android app currently provides a DNS-only pass-through VPN; content filtering is **not implemented**. Do not describe the current build as actively blocking adult content or as production-ready. Read the [project README](README.md), [launch status](docs/launch/README.md), and [engineering guidance](AGENTS.md) before proposing work.

The first-party project code is licensed under the Apache License, Version 2.0. By intentionally submitting a contribution for inclusion, you agree that it is submitted under Apache 2.0 unless you clearly state otherwise or a separate written agreement applies. See [LICENSE](LICENSE).

## Before starting

1. Check existing issues and pull requests to avoid duplicate work.
2. For substantial changes, open an issue or discussion first and agree on the scope.
3. Read the relevant architecture, security, threat-model, and launch documents.
4. Never add a blocklist, dataset, icon, font, library, or other third-party asset without recording its source and licence.
5. Never include secrets, credentials, private keys, real user data, or production tokens.

## Development expectations

- Keep changes focused and explain the problem they solve.
- Preserve the project's privacy and consent boundaries.
- Do not add browsing-history collection, TLS interception, covert installation, or Accessibility-based surveillance.
- Do not claim a device is `PROTECTED` without device-side evidence.
- Keep the five protection states distinct: `PROTECTED`, `DEGRADED`, `UNVERIFIED`, `DISABLED`, and `OFFLINE_OR_UNREACHABLE`.
- Add or update tests for behavior changes, especially authentication, authorization, device identity, signatures, replay protection, policy handling, and state transitions.
- Update documentation when behavior, API contracts, configuration, or security assumptions change.

## Verification

Run the checks relevant to the files you changed and include the exact commands and results in your pull request. Do not report checks as passing unless you ran them.

Backend checks are defined in `backend/pyproject.toml`; use the repository's documented environment and locked dependency workflow. Android checks should use the project's Gradle wrapper and the appropriate unit or instrumentation test tasks. If a check cannot be run, say why.

## Pull requests

A good pull request includes:

- A concise problem statement and proposed change.
- Scope and user-visible impact.
- Security, privacy, and migration implications.
- Tests and verification evidence.
- Documentation updates, or an explanation of why none are needed.
- Screenshots or logs only when safe and relevant; redact identifiers and secrets.

Maintainers may request changes, additional evidence, or a smaller scope. Please be respectful in review and discussion.

## Brand and naming

The Apache licence does not grant permission to use Guardrail or IODEV names, logos, or other brand identifiers as if an independent product were official. See [TRADEMARKS.md](TRADEMARKS.md).

## Questions

Use GitHub Issues for reproducible bugs and feature proposals. For security-sensitive reports, follow [SECURITY.md](SECURITY.md) instead of opening a public issue.
