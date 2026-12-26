package com.guardrail.core.data

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class AuthSessionRepositoryTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    @Test
    fun `login stores only the refresh session and keeps the access token in memory`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = repository(api, store)

        val result = repository.login(" User@Example.Test ", "password")

        assertEquals(AuthResult.Success, result)
        assertEquals("user@example.test", (repository.state.value as AuthSessionState.SignedIn).email)
        assertEquals(
            StoredSession("user@example.test", "refresh-login"),
            store.readSession(),
        )
        api.protectedResult = ApiResult.Success("ok")
        val protected = repository.authorized { token ->
            assertEquals("access-login", token)
            api.protectedResult
        }
        assertEquals(ApiResult.Success("ok"), protected)
    }

    @Test
    fun `invalid login stays signed out and persists nothing`() = runBlocking {
        val api = FakeAuthApi().apply {
            loginResult = ApiResult.Failure(401, "bad", "authentication_failed")
        }
        val store = InMemorySessionStore()
        val repository = repository(api, store)

        val result = repository.login("user@example.test", "wrong")

        assertTrue(result is AuthResult.Failure)
        assertEquals(AuthFailureKind.INVALID_CREDENTIALS, (result as AuthResult.Failure).failure.kind)
        assertEquals(AuthSessionState.SignedOut, repository.state.value)
        assertNull(store.readSession())
    }

    @Test
    fun `restore rotates and persists a valid refresh session`() = runBlocking {
        val api = FakeAuthApi()
        api.refreshHandler = { token ->
            assertEquals("refresh-old", token)
            api.rotateWith("access-new", "refresh-new")
        }
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-old"))
        val repository = repository(api, store)

        val result = repository.restore()

        assertEquals(AuthResult.Success, result)
        assertEquals(AuthSessionState.SignedIn("user@example.test"), repository.state.value)
        assertEquals(StoredSession("user@example.test", "refresh-new"), store.readSession())
        assertEquals(1, api.refreshCount.get())
    }

    @Test
    fun `restore keeps credentials on 503 and exposes a retryable state`() = runBlocking {
        val api = FakeAuthApi().apply {
            refreshResult = ApiResult.Failure(503, "unavailable", "service_unavailable")
        }
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-old"))
        val repository = repository(api, store)

        val result = repository.restore()

        assertTrue(result is AuthResult.Failure)
        assertEquals(
            AuthFailureKind.SERVICE_UNAVAILABLE,
            (result as AuthResult.Failure).failure.kind,
        )
        assertTrue(repository.state.value is AuthSessionState.RestoreUnavailable)
        assertEquals(StoredSession("user@example.test", "refresh-old"), store.readSession())
    }

    @Test
    fun `restore clears an invalid refresh session`() = runBlocking {
        val api = FakeAuthApi().apply {
            refreshResult = ApiResult.Failure(401, "invalid", "invalid_token")
        }
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-dead"))
        val repository = repository(api, store)

        repository.restore()

        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.EXPIRED_OR_REVOKED),
            repository.state.value,
        )
        assertNull(store.readSession())
    }

    @Test
    fun `reuse detection clears the family and explains session end`() = runBlocking {
        val api = FakeAuthApi().apply {
            refreshResult = ApiResult.Failure(401, "reuse", "token_reuse_detected")
        }
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-reused"))
        val repository = repository(api, store)

        repository.restore()

        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.REUSE_DETECTED),
            repository.state.value,
        )
        assertNull(store.readSession())
    }

    @Test
    fun `failed rotation does not replace the stored refresh token`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-old"))
        val repository = repository(api, store)

        api.refreshResult = ApiResult.Failure(503, "unavailable", "service_unavailable")
        repository.restore()

        assertEquals(StoredSession("user@example.test", "refresh-old"), store.readSession())
    }

    @Test
    fun `expired access token refreshes before the request`() = runBlocking {
        val clock = MutableClock(Instant.parse("2026-11-16T12:00:00Z"))
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = AuthSessionRepository(api, store, clock)
        repository.login("user@example.test", "password")

        clock.advanceSeconds(901)
        api.protectedResult = ApiResult.Success("ok")
        val result = repository.authorized { token ->
            assertEquals("access-refreshed", token)
            api.protectedResult
        }

        assertEquals(ApiResult.Success("ok"), result)
        assertEquals(1, api.refreshCount.get())
        assertEquals(StoredSession("user@example.test", "refresh-refreshed"), store.readSession())
    }

    @Test
    fun `concurrent 401 responses share exactly one refresh and replay once`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = AuthSessionRepository(api, store, MutableClock(Instant.parse("2026-11-16T12:00:00Z")))
        repository.login("user@example.test", "password")

        api.refreshGate = CompletableDeferred()
        val first = async {
            repository.authorized { token ->
                if (token == "access-login") {
                    ApiResult.Failure(401, "expired", "invalid_token")
                } else {
                    ApiResult.Success(token)
                }
            }
        }
        val second = async {
            repository.authorized { token ->
                if (token == "access-login") {
                    ApiResult.Failure(401, "expired", "invalid_token")
                } else {
                    ApiResult.Success(token)
                }
            }
        }
        while (api.refreshCount.get() == 0) {
            kotlinx.coroutines.yield()
        }
        api.refreshGate?.complete(Unit)
        val results = listOf(first, second).awaitAll()

        assertEquals(listOf(ApiResult.Success("access-refreshed"), ApiResult.Success("access-refreshed")), results)
        assertEquals(1, api.refreshCount.get())
    }

    @Test
    fun `a stale refresh cannot overwrite a newer login`() = runBlocking {
        val clock = MutableClock(Instant.parse("2026-11-16T12:00:00Z"))
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = AuthSessionRepository(api, store, clock)
        repository.login("old@example.test", "password")
        clock.advanceSeconds(901)

        api.refreshStarted = CompletableDeferred()
        api.refreshGate = CompletableDeferred()
        val staleRequest = async {
            repository.authorized { ApiResult.Success("protected") }
        }
        api.refreshStarted?.await()

        repository.login("new@example.test", "password")
        api.refreshGate?.complete(Unit)
        staleRequest.await()

        assertEquals(StoredSession("new@example.test", "refresh-login"), store.readSession())
        assertEquals(AuthSessionState.SignedIn("new@example.test"), repository.state.value)
    }

    @Test
    fun `account disabled clears local credentials and blocks retry`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = repository(api, store)
        repository.login("user@example.test", "password")

        val result = repository.authorized {
            ApiResult.Failure(403, "disabled", "account_disabled")
        }

        assertEquals(403, (result as ApiResult.Failure).code)
        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.ACCOUNT_DISABLED),
            repository.state.value,
        )
        assertNull(store.readSession())
    }

    @Test
    fun `key invalidation is not treated as a new session`() = runBlocking {
        val store = FailingSessionStore(readFailure = true)
        val repository = repository(FakeAuthApi(), store)

        val result = repository.restore()

        assertTrue(result is AuthResult.Failure)
        assertEquals(AuthFailureKind.STORAGE, (result as AuthResult.Failure).failure.kind)
        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.STORAGE_INVALIDATED),
            repository.state.value,
        )
        assertEquals(1, store.clearCount)
    }

    @Test
    fun `a persistence failure after login never reports SignedIn`() = runBlocking {
        val store = FailingSessionStore(saveFailure = true)
        val repository = repository(FakeAuthApi(), store)

        val result = repository.login("user@example.test", "password")

        assertTrue(result is AuthResult.Failure)
        assertEquals(AuthFailureKind.STORAGE, (result as AuthResult.Failure).failure.kind)
        assertFalse(repository.state.value is AuthSessionState.SignedIn)
    }

    @Test
    fun `process death before refresh persistence fails closed on the old token`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-old"))
        api.refreshHandler = { api.rotateWith("access-new", "refresh-new") }
        val failingStore = FailingSessionStore(saveFailure = true).apply {
            session = StoredSession("user@example.test", "refresh-old")
        }
        val crashedProcess = repository(api, failingStore)
        crashedProcess.restore()
        assertNull(failingStore.session)

        // The new process only has the old token. Because it was rotated, the
        // server reports reuse; the client must clear rather than start over.
        api.refreshHandler = null
        api.refreshResult = ApiResult.Failure(401, "reuse", "token_reuse_detected")
        val secondProcess = repository(api, store)
        secondProcess.restore()

        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.REUSE_DETECTED),
            secondProcess.state.value,
        )
        assertNull(store.readSession())
    }

    @Test
    fun `process death after persistence restores the rotated token`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore(StoredSession("user@example.test", "refresh-new"))
        val repository = repository(api, store)

        repository.restore()

        assertEquals(AuthSessionState.SignedIn("user@example.test"), repository.state.value)
        assertEquals(1, api.refreshCount.get())
    }

    @Test
    fun `logout with 204 clears local state and confirms server revocation`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = repository(api, store)
        repository.login("user@example.test", "password")

        val result = repository.logout()

        assertTrue(result.localCleared)
        assertTrue(result.serverRevoked)
        assertEquals(1, api.logoutCount.get())
        assertEquals(AuthSessionState.SignedOut, repository.state.value)
        assertNull(store.readSession())
    }

    @Test
    fun `offline logout still clears locally and does not claim server revocation`() = runBlocking {
        val api = FakeAuthApi().apply {
            logoutResult = ApiResult.Failure(0, "network", "network_error")
        }
        val store = InMemorySessionStore()
        val repository = repository(api, store)
        repository.login("user@example.test", "password")

        val result = repository.logout()

        assertTrue(result.localCleared)
        assertFalse(result.serverRevoked)
        assertEquals(AuthSessionState.SignedOut, repository.state.value)
        assertNull(store.readSession())
    }

    @Test
    fun `registration does not create a session`() = runBlocking {
        val store = InMemorySessionStore()
        val repository = repository(FakeAuthApi(), store)

        val result = repository.register("user@example.test", "password")

        assertEquals(AuthResult.Success, result)
        assertEquals(AuthSessionState.Restoring, repository.state.value)
        assertNull(store.readSession())
    }

    @Test
    fun `account deletion clears the stored session and signs out`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = repository(api, store)
        repository.login("user@example.test", "password")

        val result = repository.deleteAccount("password")

        assertEquals(AuthResult.Success, result)
        assertEquals(AuthSessionState.SignedOut, repository.state.value)
        assertNull(store.readSession())
        assertEquals(listOf("access-login" to "password"), api.deleteCalls)
    }

    @Test
    fun `wrong password on deletion keeps the session`() = runBlocking {
        val api = FakeAuthApi().apply {
            deleteResult = ApiResult.Failure(403, "The request was not accepted.", "password_incorrect")
        }
        val store = InMemorySessionStore()
        val repository = repository(api, store)
        repository.login("user@example.test", "password")

        val result = repository.deleteAccount("wrong")

        assertEquals(AuthFailureKind.WRONG_PASSWORD, (result as AuthResult.Failure).failure.kind)
        assertEquals(AuthSessionState.SignedIn("user@example.test"), repository.state.value)
        assertTrue(store.readSession() != null)
        assertEquals(0, api.refreshCount.get())
    }

    @Test
    fun `deletion needs a signed-in session`() = runBlocking {
        val api = FakeAuthApi()
        val repository = repository(api, InMemorySessionStore())

        val result = repository.deleteAccount("password")

        assertEquals(AuthFailureKind.SESSION_INVALID, (result as AuthResult.Failure).failure.kind)
        assertTrue(api.deleteCalls.isEmpty())
    }

    @Test
    fun `password reset normalises the email and maps a bad code`() = runBlocking {
        val api = FakeAuthApi().apply {
            confirmResult = ApiResult.Failure(400, "The request was not accepted.", "invalid_reset_code")
        }
        val repository = repository(api, InMemorySessionStore())

        assertEquals(AuthResult.Success, repository.requestPasswordReset(" User@Example.Test "))
        val result = repository.confirmPasswordReset(" User@Example.Test ", "12345678", "new-password-1")

        assertEquals(listOf("user@example.test"), api.resetRequests)
        assertEquals("user@example.test", api.confirmRequests.single().email)
        assertEquals(AuthFailureKind.INVALID_RESET_CODE, (result as AuthResult.Failure).failure.kind)
    }

    @Test
    fun `successful password reset never signs in`() = runBlocking {
        val api = FakeAuthApi()
        val store = InMemorySessionStore()
        val repository = repository(api, store)

        val result = repository.confirmPasswordReset("user@example.test", "12345678", "new-password-1")

        assertEquals(AuthResult.Success, result)
        assertNull(store.readSession())
        assertFalse(repository.state.value is AuthSessionState.SignedIn)
    }

    private fun repository(api: AuthApi, store: SessionStore) =
        AuthSessionRepository(api, store, MutableClock(Instant.parse("2026-11-16T12:00:00Z")))

    private class FakeAuthApi : AuthApi {
        val refreshCount = AtomicInteger()
        val logoutCount = AtomicInteger()

        var loginResult: ApiResult<TokenPairResponse> = ApiResult.Success(
            TokenPairResponse("access-login", "bearer", 900, "refresh-login"),
        )
        var refreshResult: ApiResult<TokenPairResponse> =
            ApiResult.Success(TokenPairResponse("access-refreshed", "bearer", 900, "refresh-refreshed"))
        var refreshHandler: (suspend (String) -> ApiResult<TokenPairResponse>)? = null
        var logoutResult: ApiResult<Unit> = ApiResult.Success(Unit)
        var protectedResult: ApiResult<String> = ApiResult.Success("ok")
        var refreshGate: CompletableDeferred<Unit>? = null
        var refreshStarted: CompletableDeferred<Unit>? = null

        override suspend fun register(request: RegisterRequest): ApiResult<RegisterResponse> =
            ApiResult.Success(RegisterResponse("accepted"))

        override suspend fun login(request: LoginRequest): ApiResult<TokenPairResponse> =
            loginResult

        override suspend fun refresh(refreshToken: String): ApiResult<TokenPairResponse> {
            refreshCount.incrementAndGet()
            refreshStarted?.complete(Unit)
            refreshGate?.await()
            return refreshHandler?.invoke(refreshToken) ?: refreshResult
        }

        override suspend fun logout(refreshToken: String): ApiResult<Unit> {
            logoutCount.incrementAndGet()
            return logoutResult
        }

        val resetRequests = mutableListOf<String>()
        val confirmRequests = mutableListOf<PasswordResetConfirmRequest>()
        var confirmResult: ApiResult<Unit> = ApiResult.Success(Unit)
        val deleteCalls = mutableListOf<Pair<String, String>>()
        var deleteResult: ApiResult<Unit> = ApiResult.Success(Unit)

        override suspend fun requestPasswordReset(email: String): ApiResult<Unit> {
            resetRequests += email
            return ApiResult.Success(Unit)
        }

        override suspend fun confirmPasswordReset(request: PasswordResetConfirmRequest): ApiResult<Unit> {
            confirmRequests += request
            return confirmResult
        }

        override suspend fun deleteAccount(accessToken: String, password: String): ApiResult<Unit> {
            deleteCalls += accessToken to password
            return deleteResult
        }

        fun rotateWith(access: String, refresh: String): ApiResult<TokenPairResponse> =
            ApiResult.Success(TokenPairResponse(access, "bearer", 900, refresh))
    }

    private class FailingSessionStore(
        private val readFailure: Boolean = false,
        private val saveFailure: Boolean = false,
    ) : SessionStore {
        var session: StoredSession? = StoredSession("user@example.test", "refresh-old")
        var clearCount = 0

        override fun readSession(): StoredSession? {
            if (readFailure) throw SessionStorageException("invalidated")
            return session
        }

        override fun saveSession(session: StoredSession) {
            if (saveFailure) throw SessionStorageException("write failed")
            this.session = session
        }

        override fun clearSession() {
            clearCount++
            session = null
        }
    }

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = current

        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }
    }
}

