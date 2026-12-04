# M7 contact-token operations

## Design

- Invitation and unsubscribe tokens are 32 random bytes (`secrets.token_urlsafe(32)`).
- Only SHA-256 hashes verify them. API responses never contain raw tokens.
- Invitation raw tokens are stored temporarily as AES-256-GCM envelopes on
  `notification_outbox.token_ciphertext`, bound to `invitation:<contact_id>`.
- Accepted contacts hold one reusable unsubscribe token: hash and expiry for
  verification, plus an AES-256-GCM envelope bound to `unsubscribe:<contact_id>`
  for the delivery worker. It is rotated when expired or missing.
- Envelopes use a dedicated key, never `JWT_SECRET`. Key ids are a truncated
  SHA-256 of the key and are not secret.
- Invitation material is cleared on acceptance, decline, revocation, removal,
  suppression, delivery completion, or expiry. Unsubscribe material is cleared
  on withdrawal, revocation, removal, or expiry.
- Account pause does not destroy a contact's unsubscribe link; it only prevents
  new handoffs.

## Key generation

```bash
openssl rand -base64 32
```

Set `CONTACT_TOKEN_ENCRYPTION_KEY`. It must decode to exactly 32 bytes. Startup
fails closed if the key is missing, malformed, or the wrong length. Do not derive
it from `JWT_SECRET` and do not reuse it for signing or SMTP credentials.

## Rotation

1. Generate a new 32-byte key.
2. Set `CONTACT_TOKEN_ENCRYPTION_PREVIOUS_KEYS` to the old key (comma-separate
   multiple old keys if needed).
3. Set `CONTACT_TOKEN_ENCRYPTION_KEY` to the new key and deploy.
4. New envelopes use the new key; both keys decrypt during the window.
5. Wait longer than the longest invitation or unsubscribe lifetime plus the
   maximum delivery retry/handoff window.
6. Remove the old key from `CONTACT_TOKEN_ENCRYPTION_PREVIOUS_KEYS`.

An unknown key id, wrong key, or tampered envelope never sends a link. The worker
leaves the queued invitation retryable with `token_key_unavailable`; it does not
dead-letter or rewrite the encrypted material. The circuit breaker may skip
batches while the key is unavailable.

## Failure behavior

- Missing/malformed encryption key: process refuses to start.
- Wrong/unknown key at delivery: invitation remains retrying, no SMTP call.
- Missing legacy ciphertext: invitation is suppressed as
  `invitation_token_missing`; the raw token cannot be reconstructed.
- Expired invitation: suppressed and its ciphertext cleared.
- Expired unsubscribe token: rejected; the next alert rotates to a new token.
- Used/revoked token: hash mismatch; generic `invalid_token`.

## Backups and logs

Backups may contain hashes and encrypted envelopes. They do not contain raw
tokens unless the contact token key is also stored alongside the backup, which is
prohibited. Keep the key in the secret manager, separate from database backups.
Application logs contain only class, contact digest, attempt, and error code.
Never log URLs, bodies, recipients, raw tokens, or encryption keys.

## Pre-deployment data note

M7 has not been deployed. Pending invitations created by the earlier deterministic
scheme have no encrypted copy and cannot be sent by the new worker. Remove and
re-invite those contacts. There is no production backfill path.
