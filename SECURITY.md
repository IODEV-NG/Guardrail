# Security Policy

Guardrail handles account credentials, device identity, protection status, and trusted-contact relationships. We take reports about security and privacy vulnerabilities seriously.

## Supported versions

Guardrail is currently a development-preview project. There is no production release or supported production version at this time. Security fixes will be assessed against the current default branch.

## Reporting a vulnerability

**Please do not disclose suspected vulnerabilities in a public issue, discussion, pull request, or social post.**

Use GitHub's **Report a vulnerability** feature on this repository to submit a private vulnerability report. If that feature is unavailable, contact the repository owner through the contact options on the GitHub profile and ask for a private security-reporting channel. Do not include exploit details in a public message.

Please include, where possible:

- A concise description and affected component or commit.
- Preconditions and impact.
- Reproduction steps or a minimal proof of concept.
- Any suggested mitigation.
- Whether the issue may expose personal data, credentials, device keys, or trusted-contact information.

Please allow maintainers reasonable time to investigate and coordinate a fix before public disclosure. We will acknowledge reports when practicable, assess severity, and coordinate disclosure with the reporter.

## Scope and safety

Do not access, modify, or delete data belonging to other people. Do not test against systems you do not own or have explicit permission to assess. Avoid actions that could interrupt services or expose real users.

## Security design commitments

The project is designed not to collect browsing history, inspect page content, intercept TLS, monitor conversations, install covertly, or use Accessibility services for surveillance. A missing heartbeat is not proof of tampering. Reports that challenge these boundaries are welcome.
