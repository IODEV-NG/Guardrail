package com.guardrail.android

import com.guardrail.core.data.ApiResult
import com.guardrail.core.data.AuthFailure
import com.guardrail.core.data.AuthFailureKind
import com.guardrail.core.data.AuthResult
import com.guardrail.core.data.AuthSessionManager
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.LogoutResult
import com.guardrail.core.data.SessionEndReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthViewModelTest {

    private class FakeSessions : AuthSessionManager {
        val mutableState = MutableStateFlow<AuthSessionState>(AuthSessionState.SignedOut)
        override val state: StateFlow<AuthSessionState> = mutableState

        var loginResult: AuthResult = AuthResult.Success
        var registerResult: AuthResult = AuthResult.Success
        var logoutResult = LogoutResult(
            localCleared = true,
            serverRevoked = true,
            hadSession = true,
        )
        var restoreCount = 0

        override suspend fun restore(): AuthResult {
            restoreCount++
            return AuthResult.Success
        }

        override suspend fun register(email: String, password: String): AuthResult =
            registerResult

        override suspend fun login(email: String, password: String): AuthResult {
            if (loginResult is AuthResult.Success) {
                mutableState.value = AuthSessionState.SignedIn(email.lowercase())
            }
            return loginResult
        }

        override suspend fun logout(): LogoutResult {
            mutableState.value = AuthSessionState.SignedOut
            return logoutResult
        }

        override suspend fun acknowledgeSessionEnd() {
            if (mutableState.value is AuthSessionState.Interrupted) {
                mutableState.value = AuthSessionState.SignedOut
            }
        }

        override suspend fun <T> authorized(
            request: suspend (accessToken: String) -> ApiResult<T>,
        ): ApiResult<T> = error("not used")
    }

    private fun viewModel(sessions: FakeSessions) =
        AuthViewModel(sessions, Dispatchers.Unconfined)

    @Test
    fun restoreRunsOnCreation() {
        val sessions = FakeSessions()
        viewModel(sessions)
        assertEquals(1, sessions.restoreCount)
    }

    @Test
    fun invalidCredentialsUseTheApprovedGenericMessage() {
        val sessions = FakeSessions()
        sessions.loginResult = AuthResult.Failure(AuthFailure(AuthFailureKind.INVALID_CREDENTIALS))
        val model = viewModel(sessions)

        model.signIn("user@example.test", "wrong")

        assertEquals(
            AuthFormState.Failed("Invalid email or password."),
            model.ui.value.login,
        )
    }

    @Test
    fun rateLimitMessageUsesServerRetryAfter() {
        val sessions = FakeSessions()
        sessions.loginResult = AuthResult.Failure(
            AuthFailure(AuthFailureKind.RATE_LIMITED, retryAfterSeconds = 300),
        )
        val model = viewModel(sessions)

        model.signIn("user@example.test", "password")

        assertEquals(
            AuthFormState.Failed("Too many attempts. Try again in 5 minutes."),
            model.ui.value.login,
        )
    }

    @Test
    fun registrationSuccessIsNeutralAndCarriesTheEmail() {
        val sessions = FakeSessions()
        val model = viewModel(sessions)

        model.register(" User@Example.Test ", "password")

        assertEquals(
            AuthFormState.Registered("user@example.test"),
            model.ui.value.registration,
        )
        assertEquals(
            AuthSessionState.SignedOut,
            model.ui.value.session,
        )
    }

    @Test
    fun offlineLogoutSaysTheServerSessionMayRemainValid() {
        val sessions = FakeSessions()
        val model = viewModel(sessions)
        sessions.logoutResult = LogoutResult(
            localCleared = true,
            serverRevoked = false,
            hadSession = true,
        )

        model.logout()

        assertEquals(AuthSessionState.SignedOut, model.ui.value.session)
        val notice = model.ui.value.signedOutNotice.orEmpty()
        assertTrue(notice.contains("server session may remain valid"))
    }

    @Test
    fun confirmedLogoutSaysTheServerSessionWasRevoked() {
        val sessions = FakeSessions()
        val model = viewModel(sessions)

        model.logout()

        val notice = model.ui.value.signedOutNotice.orEmpty()
        assertTrue(notice.contains("was revoked"))
    }

    @Test
    fun sessionReuseInterruptionMovesToSignInWithoutNewCredentials() {
        val sessions = FakeSessions()
        sessions.mutableState.value =
            AuthSessionState.Interrupted(SessionEndReason.REUSE_DETECTED)
        val model = viewModel(sessions)

        model.continueToSignIn()

        assertEquals(AuthSessionState.SignedOut, model.ui.value.session)
        assertTrue(model.ui.value.startAtSignIn)
    }
}
