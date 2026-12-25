# Password reset and account deletion (go-live milestone 1)

Two account actions the app had no way to offer: getting back in after a
forgotten password, and deleting the account. Both are backend routes plus
Android screens. Decisions are recorded in ADR-0017 and ADR-0018
(`docs/decisions.md`).

## Password reset

1. Sign-in screen → **Forgot password?** opens **Reset password** with the email
   already filled in.
2. **Send code** calls `POST /api/v1/auth/password-reset/request`. The app always
   says "if this address has a Guardrail account, a code is on its way", because
   the backend never reveals which addresses are registered.
3. The email holds an 8-digit code, valid for 30 minutes, no link. The person
   types the code and a new password, and **Set new password** calls
   `POST /api/v1/auth/password-reset/confirm`.
4. On success every session of the account ends, and the app opens sign-in with
   the email filled in and the notice "Password changed".

**Send a new code** replaces the old code. Five wrong codes lock it; the person
then sends a new one.

## Account deletion

Settings → Your account → **Delete account…** asks for the password in a dialog
and calls `POST /api/v1/auth/account/delete`.

* Wrong password: the dialog shows "That password isn't correct" and nothing changes.
* Success: the account, its devices and history, its protection settings and its
  trusted contacts are deleted at once. Contacts who had accepted get one email
  saying the account was deleted. The app clears its session, forgets this
  phone's device key, and returns to the welcome screen with "Your Guardrail
  account was deleted."
* Protection on the phone keeps running until it is turned off or the app is
  removed. Nothing reports from it any more.

## Where the code lives

| Piece | Where |
|---|---|
| Routes, rules, limits | `backend/app/api/v1/auth.py`, `backend/app/services/auth_service.py` |
| Code storage (HMAC only) | `backend/app/models/identity.py` (`PasswordResetCode`), migration `a1b2c3d4e5f6` |
| Reset email and deletion notice | `notification_planner.py`, `notification_delivery.py`, `email_templates.py` |
| App calls | `:core:data` `HttpAuthApi`, `AuthSessionRepository`, `DeviceIdentityRepository.forgetLocalIdentity` |
| App screens | `:feature:auth` `ForgotPasswordScreen`, `:feature:settings` `AccountScreen`, wired in `GuardrailApp.kt` and `AuthViewModel.kt` |

## Tests

* Backend: `tests/integration/test_password_reset.py` (11) and
  `tests/integration/test_account_deletion.py` (5), with the rest of the suite.
* Android `:core:data`: 9 new JVM tests in `HttpAuthApiTest`,
  `AuthSessionRepositoryTest` and `DeviceIdentityTest`.
* **Not compiled here:** the Compose screens, `AuthViewModel`, `AppModule` and
  `GuardrailApp.kt` changes, because no Android SDK was available. Build the
  app once and walk both flows on a phone before release.

## Before production

* The reset email needs a working SMTP relay (`SMTP_HOST` and friends) and the
  notification worker running, the same as invitations.
* The 30-minute wording on the reset screen matches the default
  `PASSWORD_RESET_CODE_TTL_MINUTES`; change both together.
