package com.guardrail.core.data

import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AuthFailureKind {
    INVALID_CREDENTIALS,
    VALIDATION,
    RATE_LIMITED,
    SERVICE_UNAVAILABLE,
    NETWORK,
    SESSION_INVALID,
    SESSION_REUSE,
    ACCOUNT_DISABLED,
    STORAGE,
    INVALID_RESPONSE,
    CONFIGURATION,
    SERVER,
    SUPERSEDED,

    /** Password reset: the code is wrong, used, expired, or locked. */
    INVALID_RESET_CODE,

    /** Account deletion: the re-entered password did not match. */
    WRONG_PASSWORD,
}

data class AuthFailure(
    val kind: AuthFailureKind,
    val retryAfterSeconds: Long? = null,
)

sealed interface AuthResult {
    data object Success : AuthResult
    data class Failure(val failure: AuthFailure) : AuthResult
}

enum class SessionEndReason {
    EXPIRED_OR_REVOKED,
    REUSE_DETECTED,
    ACCOUNT_DISABLED,
    STORAGE_INVALIDATED,
}

sealed interface AuthSessionState {
    data object Restoring : AuthSessionState
    data object SignedOut : AuthSessionState
    data class SignedIn(val email: String) : AuthSessionState

    data class Interrupted(val reason: SessionEndReason) : AuthSessionState

    /** A transient failure kept the refresh token; no password should be required. */
    data class RestoreUnavailable(
        val email: String?,
        val failure: AuthFailure,
    ) : AuthSessionState

    /**
     * Local credentials could not be cleared. Continuing would risk showing a
     * signed-out UI while ciphertext remains on disk, so the app must stop.
     */
    data object Blocked : AuthSessionState
}

data class LogoutResult(
    val localCleared: Boolean,
    val serverRevoked: Boolean,
    val hadSession: Boolean,
)

interface AuthSessionManager {
    val state: StateFlow<AuthSessionState>

    suspend fun restore(): AuthResult

    suspend fun register(email: String, password: String): AuthResult

    suspend fun login(email: String, password: String): AuthResult

    suspend fun logout(): LogoutResult

    /** Moves a terminal interruption to SignedOut without creating credentials. */
    suspend fun acknowledgeSessionEnd()

    /**
     * Asks the backend to email a reset code. Success says only that the request
     * was accepted: the backend never reveals whether the address has an account.
     */
    suspend fun requestPasswordReset(email: String): AuthResult =
        AuthResult.Failure(AuthFailure(AuthFailureKind.CONFIGURATION))

    /**
     * Sets a new password with the emailed code. It never signs in: the backend
     * ends every session, so the person signs in with the new password next.
     */
    suspend fun confirmPasswordReset(email: String, code: String, newPassword: String): AuthResult =
        AuthResult.Failure(AuthFailure(AuthFailureKind.CONFIGURATION))

    /**
     * Deletes the signed-in account after re-checking [password]. On success the
     * local session is cleared and the state becomes [AuthSessionState.SignedOut].
     */
    suspend fun deleteAccount(password: String): AuthResult =
        AuthResult.Failure(AuthFailure(AuthFailureKind.CONFIGURATION))

    /**
     * Runs one authorized request. A 401 triggers at most one shared refresh and
     * one replay. The caller never supplies or persists the access token.
     */
    suspend fun <T> authorized(request: suspend (accessToken: String) -> ApiResult<T>): ApiResult<T>
}

/**
 * Owns the only access token in the process and the refresh-session state machine.
 *
 * Rotation is not idempotent. A successful refresh response is written to the
 * store before the new token becomes current. A failure leaves the old token in
 * place, even though the server may already have consumed it; the next restore
 * then fails closed rather than inventing a session.
 *
 * `credentialEpoch` prevents a slow refresh from overwriting a newer login or
 * resurrecting credentials after logout.
 */
class AuthSessionRepository(
    private val api: AuthApi,
    private val store: SessionStore,
    private val clock: Clock,
) : AuthSessionManager {

    private val mutableState = MutableStateFlow<AuthSessionState>(AuthSessionState.Restoring)
    override val state: StateFlow<AuthSessionState> = mutableState.asStateFlow()

    private val refreshMutex = Mutex()
    private val credentialMutex = Mutex()
    private val restoreMutex = Mutex()

    private var accessToken: String? = null
    private var accessExpiresAt: Instant = Instant.EPOCH
    private var credentialEpoch: Long = 0

    override suspend fun restore(): AuthResult = restoreMutex.withLock {
        mutableState.value = AuthSessionState.Restoring
        val stored = try {
            store.readSession()
        } catch (exception: SessionStorageException) {
            return@withLock handleStorageReadFailure()
        }

        if (stored == null) {
            clearMemory()
            mutableState.value = AuthSessionState.SignedOut
            return@withLock AuthResult.Success
        }

        when (val refreshed = refreshLocked(expectedToken = stored.refreshToken)) {
            is RefreshOutcome.Success -> {
                mutableState.value = AuthSessionState.SignedIn(stored.email)
                AuthResult.Success
            }
            is RefreshOutcome.Invalid -> {
                val cleared = clearCredentials()
                mutableState.value = if (cleared) {
                    AuthSessionState.Interrupted(refreshed.reason)
                } else {
                    AuthSessionState.Blocked
                }
                AuthResult.Failure(
                    AuthFailure(
                        if (refreshed.reason == SessionEndReason.REUSE_DETECTED) {
                            AuthFailureKind.SESSION_REUSE
                        } else {
                            AuthFailureKind.SESSION_INVALID
                        },
                    ),
                )
            }
            is RefreshOutcome.Transient -> {
                val failure = refreshed.failure.toAuthFailure()
                mutableState.value = AuthSessionState.RestoreUnavailable(stored.email, failure)
                AuthResult.Failure(failure)
            }
            RefreshOutcome.Superseded -> AuthResult.Success
            is RefreshOutcome.StorageFailure -> {
                mutableState.value = if (clearCredentials()) {
                    AuthSessionState.Interrupted(SessionEndReason.STORAGE_INVALIDATED)
                } else {
                    AuthSessionState.Blocked
                }
                AuthResult.Failure(AuthFailure(AuthFailureKind.STORAGE))
            }
        }
    }

    override suspend fun register(email: String, password: String): AuthResult {
        return when (val result = api.register(RegisterRequest(email.trim(), password))) {
            is ApiResult.Success -> AuthResult.Success
            is ApiResult.Failure -> AuthResult.Failure(result.toAuthFailure())
        }
    }

    override suspend fun login(email: String, password: String): AuthResult {
        val normalisedEmail = email.trim().lowercase()
        return when (val result = api.login(LoginRequest(normalisedEmail, password))) {
            is ApiResult.Failure -> {
                if (mutableState.value == AuthSessionState.Restoring) {
                    mutableState.value = AuthSessionState.SignedOut
                }
                AuthResult.Failure(result.toAuthFailure())
            }
            is ApiResult.Success -> credentialMutex.withLock {
                credentialEpoch += 1
                val session = StoredSession(normalisedEmail, result.value.refreshToken)
                try {
                    store.saveSession(session)
                } catch (exception: SessionStorageException) {
                    clearMemory()
                    val cleared = clearCredentials()
                    mutableState.value = if (cleared) {
                        AuthSessionState.Interrupted(SessionEndReason.STORAGE_INVALIDATED)
                    } else {
                        AuthSessionState.Blocked
                    }
                    return@withLock AuthResult.Failure(AuthFailure(AuthFailureKind.STORAGE))
                }
                accessToken = result.value.accessToken
                accessExpiresAt = expiryFor(result.value.expiresIn)
                mutableState.value = AuthSessionState.SignedIn(normalisedEmail)
                AuthResult.Success
            }
        }
    }

    override suspend fun logout(): LogoutResult {
        val stored: StoredSession?
        val cleared: Boolean

        credentialMutex.withLock {
            credentialEpoch += 1
            clearMemory()
            stored = try {
                store.readSession()
            } catch (exception: SessionStorageException) {
                null
            }
            cleared = try {
                store.clearSession()
                true
            } catch (exception: SessionStorageException) {
                false
            }
            mutableState.value = if (cleared) AuthSessionState.SignedOut else AuthSessionState.Blocked
        }

        if (!cleared) {
            // Best effort: revoke server-side even though the local clear failed.
            if (stored != null) runCatching { api.logout(stored.refreshToken) }
            return LogoutResult(localCleared = false, serverRevoked = false, hadSession = stored != null)
        }

        if (stored == null) {
            return LogoutResult(localCleared = true, serverRevoked = false, hadSession = false)
        }

        val serverRevoked = api.logout(stored.refreshToken) is ApiResult.Success
        return LogoutResult(
            localCleared = true,
            serverRevoked = serverRevoked,
            hadSession = true,
        )
    }

    override suspend fun requestPasswordReset(email: String): AuthResult =
        when (val result = api.requestPasswordReset(email.trim().lowercase())) {
            is ApiResult.Success -> AuthResult.Success
            is ApiResult.Failure -> AuthResult.Failure(result.toAuthFailure())
        }

    override suspend fun confirmPasswordReset(
        email: String,
        code: String,
        newPassword: String,
    ): AuthResult {
        val request = PasswordResetConfirmRequest(
            email = email.trim().lowercase(),
            code = code.trim(),
            newPassword = newPassword,
        )
        return when (val result = api.confirmPasswordReset(request)) {
            is ApiResult.Success -> {
                // Every server session of the account is now revoked. If this
                // phone held one, drop it rather than wait for a refresh to fail.
                if (mutableState.value is AuthSessionState.SignedIn) {
                    terminate(SessionEndReason.EXPIRED_OR_REVOKED)
                }
                AuthResult.Success
            }
            is ApiResult.Failure -> AuthResult.Failure(result.toAuthFailure())
        }
    }

    override suspend fun deleteAccount(password: String): AuthResult {
        if (mutableState.value !is AuthSessionState.SignedIn) {
            return AuthResult.Failure(AuthFailure(AuthFailureKind.SESSION_INVALID))
        }
        val result = authorized { token -> api.deleteAccount(token, password) }
        if (result is ApiResult.Failure) {
            // A 401 here means the session itself is gone (refresh already
            // failed), not a wrong password, which the backend answers with 403.
            val failure = if (result.code == 401) {
                AuthFailure(AuthFailureKind.SESSION_INVALID)
            } else {
                result.toAuthFailure()
            }
            return AuthResult.Failure(failure)
        }

        credentialMutex.withLock {
            credentialEpoch += 1
            clearMemory()
            val cleared = clearCredentials()
            mutableState.value = if (cleared) AuthSessionState.SignedOut else AuthSessionState.Blocked
        }
        return AuthResult.Success
    }

    override suspend fun acknowledgeSessionEnd() {
        credentialMutex.withLock {
            if (mutableState.value is AuthSessionState.Interrupted) {
                mutableState.value = AuthSessionState.SignedOut
            }
        }
    }

    override suspend fun <T> authorized(
        request: suspend (accessToken: String) -> ApiResult<T>,
    ): ApiResult<T> {
        val token = when (val ensured = ensureAccessToken()) {
            is AccessOutcome.Success -> ensured.token
            is AccessOutcome.Failure -> return ensured.failure
        }

        val first = request(token)
        if (first is ApiResult.Failure && first.errorCode == "account_disabled") {
            terminateAccountDisabled()
            return first
        }
        if (first !is ApiResult.Failure || first.code != 401) return first

        val refreshed = when (val ensured = refreshAccessToken(staleToken = token, force = true)) {
            is AccessOutcome.Success -> ensured.token
            is AccessOutcome.Failure -> return ensured.failure
        }
        val second = request(refreshed)
        if (second is ApiResult.Failure && second.errorCode == "account_disabled") {
            terminateAccountDisabled()
        }
        return second
    }

    private suspend fun ensureAccessToken(): AccessOutcome {
        val current = accessToken
        if (current != null && isFresh()) return AccessOutcome.Success(current)
        return refreshAccessToken(staleToken = current, force = false)
    }

    private suspend fun refreshAccessToken(
        staleToken: String?,
        force: Boolean,
    ): AccessOutcome =
        refreshMutex.withLock {
            val current = accessToken
            if (current != null && current != staleToken && isFresh()) {
                return@withLock AccessOutcome.Success(current)
            }
            if (!force && current != null && isFresh()) {
                return@withLock AccessOutcome.Success(current)
            }

            val stored = try {
                store.readSession()
            } catch (exception: SessionStorageException) {
                return@withLock AccessOutcome.Failure(storageOutcome())
            } ?: run {
                terminate(SessionEndReason.EXPIRED_OR_REVOKED)
                return@withLock AccessOutcome.Failure(
                    ApiResult.Failure(
                        code = 401,
                        message = "Authentication required.",
                        errorCode = "invalid_token",
                    ),
                )
            }

            when (val outcome = refreshLocked(stored.refreshToken)) {
                is RefreshOutcome.Success -> AccessOutcome.Success(outcome.accessToken)
                is RefreshOutcome.Invalid -> {
                    val cleared = clearCredentials()
                    mutableState.value = if (cleared) {
                        AuthSessionState.Interrupted(outcome.reason)
                    } else {
                        AuthSessionState.Blocked
                    }
                    AccessOutcome.Failure(
                        ApiResult.Failure(
                            code = 401,
                            message = "Authentication required.",
                            errorCode = outcome.errorCode,
                        ),
                    )
                }
                is RefreshOutcome.Transient -> AccessOutcome.Failure(
                    ApiResult.Failure(
                        code = outcome.httpCode,
                        message = "Session refresh was not completed.",
                        errorCode = outcome.failure.errorCode ?: "refresh_failed",
                    ),
                )
                RefreshOutcome.Superseded -> AccessOutcome.Failure(
                    ApiResult.Failure(
                        code = 401,
                        message = "Authentication changed. Retry the request.",
                        errorCode = "superseded",
                    ),
                )
                is RefreshOutcome.StorageFailure -> AccessOutcome.Failure(storageOutcome())
            }
        }

    private suspend fun refreshLocked(expectedToken: String): RefreshOutcome {
        val startEpoch = credentialMutex.withLock { credentialEpoch }
        return when (val result = api.refresh(expectedToken)) {
            is ApiResult.Success -> {
                credentialMutex.withLock {
                    if (credentialEpoch != startEpoch) {
                        return@withLock RefreshOutcome.Superseded
                    }
                    val persisted = try {
                        store.readSession()
                    } catch (exception: SessionStorageException) {
                        null
                    }
                    if (persisted?.refreshToken != expectedToken) {
                        return@withLock RefreshOutcome.Superseded
                    }
                    try {
                        store.saveSession(StoredSession(persisted.email, result.value.refreshToken))
                    } catch (exception: SessionStorageException) {
                        clearMemory()
                        return@withLock RefreshOutcome.StorageFailure
                    }
                    accessToken = result.value.accessToken
                    accessExpiresAt = expiryFor(result.value.expiresIn)
                    RefreshOutcome.Success(result.value.accessToken)
                }
            }
            is ApiResult.Failure -> {
                when {
                    result.code == 401 && result.errorCode == "token_reuse_detected" ->
                        RefreshOutcome.Invalid(SessionEndReason.REUSE_DETECTED, "token_reuse_detected")
                    result.code == 401 ->
                        RefreshOutcome.Invalid(SessionEndReason.EXPIRED_OR_REVOKED, "invalid_token")
                    result.code == 0 && result.errorCode == "invalid_response" ->
                        RefreshOutcome.Transient(result)
                    result.code == 0 ->
                        RefreshOutcome.Transient(result)
                    result.code >= 500 ->
                        RefreshOutcome.Transient(result)
                    else -> RefreshOutcome.Transient(result)
                }
            }
        }
    }

    private suspend fun terminateAccountDisabled() {
        credentialMutex.withLock {
            credentialEpoch += 1
            clearMemory()
            val cleared = try {
                store.clearSession()
                true
            } catch (exception: SessionStorageException) {
                false
            }
            mutableState.value = if (cleared) {
                AuthSessionState.Interrupted(SessionEndReason.ACCOUNT_DISABLED)
            } else {
                AuthSessionState.Blocked
            }
        }
    }

    private suspend fun terminate(reason: SessionEndReason) {
        credentialMutex.withLock {
            credentialEpoch += 1
            clearMemory()
            val cleared = try {
                store.clearSession()
                true
            } catch (exception: SessionStorageException) {
                false
            }
            mutableState.value = if (cleared) {
                AuthSessionState.Interrupted(reason)
            } else {
                AuthSessionState.Blocked
            }
        }
    }

    private suspend fun handleStorageReadFailure(): AuthResult {
        credentialMutex.withLock {
            credentialEpoch += 1
            clearMemory()
        }
        val cleared = clearCredentials()
        mutableState.value = if (cleared) {
            AuthSessionState.Interrupted(SessionEndReason.STORAGE_INVALIDATED)
        } else {
            AuthSessionState.Blocked
        }
        return AuthResult.Failure(AuthFailure(AuthFailureKind.STORAGE))
    }

    private suspend fun clearCredentials(): Boolean =
        try {
            store.clearSession()
            true
        } catch (exception: SessionStorageException) {
            false
        }

    private fun clearMemory() {
        accessToken = null
        accessExpiresAt = Instant.EPOCH
    }

    private fun isFresh(): Boolean =
        accessToken != null && accessExpiresAt.isAfter(clock.instant().plusSeconds(ACCESS_SKEW_SECONDS))

    private fun expiryFor(expiresInSeconds: Long): Instant {
        val usableSeconds = (expiresInSeconds - ACCESS_SKEW_SECONDS).coerceAtLeast(1)
        return clock.instant().plusSeconds(usableSeconds)
    }

    private fun storageOutcome(): ApiResult.Failure = ApiResult.Failure(
        code = 0,
        message = "The session could not be read securely.",
        errorCode = "session_storage_failed",
    )

    private fun ApiResult.Failure.toAuthFailure(): AuthFailure {
        val kind = when {
            code == 400 && errorCode == "invalid_reset_code" -> AuthFailureKind.INVALID_RESET_CODE
            code == 403 && errorCode == "password_incorrect" -> AuthFailureKind.WRONG_PASSWORD
            code == 401 && errorCode == "token_reuse_detected" -> AuthFailureKind.SESSION_REUSE
            code == 401 -> AuthFailureKind.INVALID_CREDENTIALS
            code == 403 && errorCode == "account_disabled" -> AuthFailureKind.ACCOUNT_DISABLED
            code == 422 -> AuthFailureKind.VALIDATION
            code == 429 -> AuthFailureKind.RATE_LIMITED
            code == 503 -> AuthFailureKind.SERVICE_UNAVAILABLE
            code == 0 && errorCode == "network_error" -> AuthFailureKind.NETWORK
            code == 0 && errorCode == "invalid_response" -> AuthFailureKind.INVALID_RESPONSE
            code == 0 && (
                errorCode == "backend_not_configured" || errorCode == "insecure_transport"
                ) -> AuthFailureKind.CONFIGURATION
            code >= 500 -> AuthFailureKind.SERVICE_UNAVAILABLE
            else -> AuthFailureKind.SERVER
        }
        return AuthFailure(kind, retryAfterSeconds)
    }

    private sealed interface RefreshOutcome {
        data class Success(val accessToken: String) : RefreshOutcome
        data class Invalid(val reason: SessionEndReason, val errorCode: String) : RefreshOutcome
        data class Transient(val failure: ApiResult.Failure) : RefreshOutcome {
            val httpCode: Int get() = failure.code
        }
        data object Superseded : RefreshOutcome
        data object StorageFailure : RefreshOutcome
    }

    private sealed interface AccessOutcome {
        data class Success(val token: String) : AccessOutcome
        data class Failure(val failure: ApiResult.Failure) : AccessOutcome
    }

    private companion object {
        const val ACCESS_SKEW_SECONDS = 30L
    }
}
