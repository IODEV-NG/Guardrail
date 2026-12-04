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
}

object NoOpAuthActions : AuthActions
