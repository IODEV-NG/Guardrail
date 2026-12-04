package com.guardrail.core.model

sealed interface SessionState {
    data object SignedOut : SessionState
    data class SignedIn(
        val email: String,
        val onboardingComplete: Boolean,
    ) : SessionState
}
