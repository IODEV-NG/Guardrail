package com.guardrail.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.guardrail.core.data.AccountDeletionCleanup
import com.guardrail.core.data.AuthFailure
import com.guardrail.core.data.AuthFailureKind
import com.guardrail.core.data.AuthResult
import com.guardrail.core.data.AuthSessionManager
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.LogoutResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AuthFormState {
    data object Idle : AuthFormState
    data object Submitting : AuthFormState
    data class Failed(val message: String) : AuthFormState
    data class Registered(val email: String) : AuthFormState
}

/**
 * [codeSentTo] is null on the email step and holds the address once a code was
 * requested. [completedEmail] is set once the new password was saved, so the UI
 * can open sign-in with the address filled in.
 */
data class PasswordResetUiState(
    val codeSentTo: String? = null,
    val submitting: Boolean = false,
    val error: String? = null,
    val completedEmail: String? = null,
)

data class AccountDeletionUiState(
    val submitting: Boolean = false,
    val error: String? = null,
)

data class AuthUiState(
    val session: AuthSessionState = AuthSessionState.Restoring,
    val registration: AuthFormState = AuthFormState.Idle,
    val login: AuthFormState = AuthFormState.Idle,
    val logoutInProgress: Boolean = false,
    val signedOutNotice: String? = null,
    val startAtSignIn: Boolean = false,
    val passwordReset: PasswordResetUiState = PasswordResetUiState(),
    val accountDeletion: AccountDeletionUiState = AccountDeletionUiState(),
)

/**
 * Presentation coordinator for auth. It injects its dispatcher so unit tests can
 * drive the ViewModel without the Android main looper or a test-only dependency.
 * User-visible strings are mapped here from stable failure kinds; raw server
 * messages and response bodies are never rendered.
 */
@HiltViewModel
class AuthViewModel @Inject constructor(
    private val repository: AuthSessionManager,
    dispatcher: CoroutineDispatcher,
    private val deletionCleanup: AccountDeletionCleanup = AccountDeletionCleanup {},
) : ViewModel(), AuthActions {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val mutableUi = MutableStateFlow(AuthUiState())
    val ui: StateFlow<AuthUiState> = mutableUi.asStateFlow()

    init {
        scope.launch {
            repository.state.collect { session ->
                mutableUi.update { it.copy(session = session) }
                if (session is AuthSessionState.SignedIn) {
                    mutableUi.update {
                        it.copy(
                            login = AuthFormState.Idle,
                            registration = AuthFormState.Idle,
                            signedOutNotice = null,
                            startAtSignIn = false,
                        )
                    }
                }
            }
        }
        restore()
    }

    override fun restore() {
        scope.launch {
            repository.restore()
        }
    }

    override fun register(email: String, password: String) {
        if (mutableUi.value.registration == AuthFormState.Submitting) return
        scope.launch {
            mutableUi.update { it.copy(registration = AuthFormState.Submitting) }
            val result = safely { repository.register(email, password) }
            mutableUi.update {
                it.copy(
                    registration = when (result) {
                        is AuthResult.Success -> AuthFormState.Registered(email.trim().lowercase())
                        is AuthResult.Failure -> AuthFormState.Failed(result.failure.userMessage())
                    },
                )
            }
        }
    }

    override fun signIn(email: String, password: String) {
        if (mutableUi.value.login == AuthFormState.Submitting) return
        scope.launch {
            mutableUi.update { it.copy(login = AuthFormState.Submitting) }
            val result = safely { repository.login(email, password) }
            if (result is AuthResult.Failure) {
                mutableUi.update {
                    it.copy(login = AuthFormState.Failed(result.failure.userMessage()))
                }
            }
        }
    }

    override fun logout() {
        if (mutableUi.value.logoutInProgress) return
        scope.launch {
            mutableUi.update { it.copy(logoutInProgress = true) }
            val result = repository.logout()
            mutableUi.update {
                it.copy(
                    logoutInProgress = false,
                    signedOutNotice = result.notice(),
                    login = AuthFormState.Idle,
                    registration = AuthFormState.Idle,
                    startAtSignIn = false,
                )
            }
        }
    }

    override fun consumeRegistration() {
        mutableUi.update { it.copy(registration = AuthFormState.Idle) }
    }

    override fun clearLoginError() {
        if (mutableUi.value.login is AuthFormState.Failed) {
            mutableUi.update { it.copy(login = AuthFormState.Idle) }
        }
    }

    override fun clearSignedOutNotice() {
        mutableUi.update { it.copy(signedOutNotice = null) }
    }

    override fun continueToSignIn() {
        scope.launch {
            repository.acknowledgeSessionEnd()
            mutableUi.update { it.copy(startAtSignIn = true) }
        }
    }

    override fun returnToWelcome() {
        scope.launch {
            repository.acknowledgeSessionEnd()
            mutableUi.update { it.copy(startAtSignIn = false) }
        }
    }

    override fun requestPasswordReset(email: String) {
        if (mutableUi.value.passwordReset.submitting) return
        val normalised = email.trim().lowercase()
        scope.launch {
            mutableUi.update {
                it.copy(passwordReset = it.passwordReset.copy(submitting = true, error = null))
            }
            val result = safely { repository.requestPasswordReset(normalised) }
            mutableUi.update {
                it.copy(
                    passwordReset = when (result) {
                        is AuthResult.Success -> PasswordResetUiState(codeSentTo = normalised)
                        is AuthResult.Failure -> it.passwordReset.copy(
                            submitting = false,
                            error = result.failure.userMessage(),
                        )
                    },
                )
            }
        }
    }

    override fun confirmPasswordReset(code: String, newPassword: String) {
        val current = mutableUi.value.passwordReset
        val email = current.codeSentTo ?: return
        if (current.submitting) return
        scope.launch {
            mutableUi.update {
                it.copy(passwordReset = it.passwordReset.copy(submitting = true, error = null))
            }
            val result = safely { repository.confirmPasswordReset(email, code, newPassword) }
            mutableUi.update {
                it.copy(
                    passwordReset = when (result) {
                        is AuthResult.Success -> PasswordResetUiState(completedEmail = email)
                        is AuthResult.Failure -> it.passwordReset.copy(
                            submitting = false,
                            error = result.failure.userMessage(),
                        )
                    },
                )
            }
        }
    }

    override fun restartPasswordReset() {
        mutableUi.update { it.copy(passwordReset = PasswordResetUiState()) }
    }

    override fun consumePasswordResetCompleted() {
        mutableUi.update { it.copy(passwordReset = PasswordResetUiState()) }
    }

    override fun deleteAccount(password: String) {
        if (mutableUi.value.accountDeletion.submitting) return
        scope.launch {
            mutableUi.update {
                it.copy(accountDeletion = AccountDeletionUiState(submitting = true))
            }
            when (val result = safely { repository.deleteAccount(password) }) {
                is AuthResult.Success -> {
                    // The server copy of this phone is gone with the account.
                    runCatching { deletionCleanup.afterAccountDeleted() }
                    mutableUi.update {
                        it.copy(
                            accountDeletion = AccountDeletionUiState(),
                            signedOutNotice = "Your Guardrail account was deleted.",
                            startAtSignIn = false,
                        )
                    }
                }
                is AuthResult.Failure -> mutableUi.update {
                    it.copy(
                        accountDeletion = AccountDeletionUiState(
                            error = result.failure.userMessage(),
                        ),
                    )
                }
            }
        }
    }

    override fun clearAccountDeletionError() {
        mutableUi.update { it.copy(accountDeletion = AccountDeletionUiState()) }
    }

    override fun onCleared() {
        scope.cancel()
        super.onCleared()
    }

    private suspend fun safely(block: suspend () -> AuthResult): AuthResult =
        try {
            block()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            AuthResult.Failure(AuthFailure(AuthFailureKind.SERVER))
        }

    private fun LogoutResult.notice(): String = when {
        !localCleared -> "Guardrail couldn’t clear this session. Restart Guardrail to continue."
        serverRevoked -> "Signed out on this device. The server session was revoked."
        hadSession -> "Signed out on this device. The server could not be contacted, so the server session may remain valid until it expires or is revoked."
        else -> "Signed out on this device."
    }

    private fun AuthFailure.userMessage(): String = when (kind) {
        AuthFailureKind.INVALID_CREDENTIALS -> "Invalid email or password."
        AuthFailureKind.VALIDATION -> "Check your email and password, then try again."
        AuthFailureKind.RATE_LIMITED -> {
            val minutes = retryAfterSeconds?.let { (it + 59) / 60 }
            if (minutes != null && minutes > 0) {
                "Too many attempts. Try again in $minutes ${if (minutes == 1L) "minute" else "minutes"}."
            } else {
                "Too many attempts. Try again later."
            }
        }
        AuthFailureKind.SERVICE_UNAVAILABLE ->
            "Guardrail is temporarily unavailable. Try again shortly."
        AuthFailureKind.NETWORK ->
            "Couldn’t reach Guardrail. Check your connection and try again."
        AuthFailureKind.SESSION_REUSE ->
            "This session ended because its credentials were used somewhere else. Sign in again."
        AuthFailureKind.SESSION_INVALID ->
            "Your session expired or was revoked. Sign in again."
        AuthFailureKind.ACCOUNT_DISABLED ->
            "This account can’t be used right now."
        AuthFailureKind.STORAGE ->
            "Guardrail couldn’t store the session securely on this phone."
        AuthFailureKind.CONFIGURATION ->
            "This build is not configured with a working backend."
        AuthFailureKind.INVALID_RESET_CODE ->
            "That code is wrong or has expired. Use the newest email, or send a new code."
        AuthFailureKind.WRONG_PASSWORD -> "That password isn’t correct."
        AuthFailureKind.INVALID_RESPONSE, AuthFailureKind.SERVER, AuthFailureKind.SUPERSEDED ->
            "Guardrail couldn’t complete that request. Try again."
    }
}
