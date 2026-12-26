package com.guardrail.android

/** Auth side of the UI boundary; kept separate from preview-content actions. */
interface AuthActions {
    fun register(email: String, password: String) = Unit
    fun signIn(email: String, password: String) = Unit
    fun logout() = Unit
    fun restore() = Unit
    fun consumeRegistration() = Unit
    fun clearLoginError() = Unit
    fun clearSignedOutNotice() = Unit
    fun continueToSignIn() = Unit
    fun returnToWelcome() = Unit
    fun requestPasswordReset(email: String) = Unit
    fun confirmPasswordReset(code: String, newPassword: String) = Unit
    fun restartPasswordReset() = Unit
    fun consumePasswordResetCompleted() = Unit
    fun deleteAccount(password: String) = Unit
    fun clearAccountDeletionError() = Unit
}

object NoOpAuthActions : AuthActions
