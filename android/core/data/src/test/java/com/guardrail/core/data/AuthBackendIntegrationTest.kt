package com.guardrail.core.data

import java.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Opt-in contract test against a real local backend. It is skipped unless
 * GUARDRAIL_TEST_API_URL is set, so normal unit runs never use a live server.
 *
 * Expected values come from the backend auth integration/security suites:
 * register is 202, login failures are generic 401s, refresh rotates, and reusing
 * a rotated token returns `token_reuse_detected` and revokes the family.
 */
class AuthBackendIntegrationTest {

    private val baseUrl: String? = System.getenv("GUARDRAIL_TEST_API_URL")

    @Before
    fun requireBackend() {
        assumeTrue(
            "Set GUARDRAIL_TEST_API_URL to run backend integration tests.",
            !baseUrl.isNullOrBlank(),
        )
    }

    private fun api() = HttpAuthApi(baseUrl!!, allowCleartext = true)

    private fun email() = "m2-${System.nanoTime()}@example.test"

    private val password = "integration-pass-123"

    @Test
    fun registerLoginRotateReuseAndLogoutMatchTheBackendContract() = runBlocking {
        val api = api()
        val email = email()

        val registered = api.register(RegisterRequest(email, password))
        assertTrue(registered is ApiResult.Success)
        assertEquals("accepted", (registered as ApiResult.Success).value.status)

        val wrongPassword = api.login(LoginRequest(email, "not-the-password"))
        assertEquals(401, (wrongPassword as ApiResult.Failure).code)
        assertEquals("authentication_failed", wrongPassword.errorCode)

        val login = api.login(LoginRequest(email.uppercase(), password))
        val first = (login as ApiResult.Success).value
        assertEquals("bearer", first.tokenType)
        assertEquals(900L, first.expiresIn)

        val rotated = api.refresh(first.refreshToken)
        val second = (rotated as ApiResult.Success).value
        assertNotEquals(first.refreshToken, second.refreshToken)
        assertNotEquals(first.accessToken, second.accessToken)

        val reuse = api.refresh(first.refreshToken)
        assertEquals(401, (reuse as ApiResult.Failure).code)
        assertEquals("token_reuse_detected", reuse.errorCode)

        val familyRevoked = api.refresh(second.refreshToken)
        assertEquals(401, (familyRevoked as ApiResult.Failure).code)
    }

    @Test
    fun repositoryRestoresARealSessionAndConfirmsServerLogout() = runBlocking {
        val email = email()
        val store = InMemorySessionStore()
        val repository = AuthSessionRepository(api(), store, Clock.systemUTC())

        assertTrue(repository.register(email, password) is AuthResult.Success)
        assertNull(store.readSession())

        assertTrue(repository.login(email, password) is AuthResult.Success)
        val firstStored = store.readSession()!!
        assertTrue(repository.state.value is AuthSessionState.SignedIn)

        val restored = AuthSessionRepository(api(), store, Clock.systemUTC())
        assertTrue(restored.restore() is AuthResult.Success)
        assertEquals(AuthSessionState.SignedIn(email), restored.state.value)
        val rotatedStored = store.readSession()!!
        assertNotEquals(firstStored.refreshToken, rotatedStored.refreshToken)

        val logout = restored.logout()
        assertTrue(logout.localCleared)
        assertTrue(logout.serverRevoked)
        assertTrue(logout.hadSession)
        assertEquals(AuthSessionState.SignedOut, restored.state.value)
        assertNull(store.readSession())
    }

    @Test
    fun reuseRevokesTheFamilyAndFailsClosed() = runBlocking {
        val email = email()
        val store = InMemorySessionStore()
        val firstProcess = AuthSessionRepository(api(), store, Clock.systemUTC())

        assertTrue(firstProcess.register(email, password) is AuthResult.Success)
        assertTrue(firstProcess.login(email, password) is AuthResult.Success)
        val oldRefresh = store.readSession()!!.refreshToken

        assertTrue(firstProcess.restore() is AuthResult.Success)
        val newRefresh = store.readSession()!!.refreshToken
        assertNotEquals(oldRefresh, newRefresh)

        val replay = AuthSessionRepository(api(), InMemorySessionStore(StoredSession(email, oldRefresh)), Clock.systemUTC())
        replay.restore()
        assertEquals(
            AuthSessionState.Interrupted(SessionEndReason.REUSE_DETECTED),
            replay.state.value,
        )
    }
}
