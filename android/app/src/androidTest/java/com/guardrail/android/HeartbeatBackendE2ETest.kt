package com.guardrail.android

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.guardrail.core.data.ApiResult
import com.guardrail.core.data.AuthResult
import com.guardrail.core.data.AuthSessionRepository
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.DeviceIdentityRepository
import com.guardrail.core.data.DeviceRegisterRequest
import com.guardrail.core.data.DeviceResult
import com.guardrail.core.data.DeviceSignature
import com.guardrail.core.data.HeartbeatNetworkState
import com.guardrail.core.data.HeartbeatPayload
import com.guardrail.core.data.HeartbeatProtectionClaim
import com.guardrail.core.data.HeartbeatSignal
import com.guardrail.core.data.HeartbeatSigner
import com.guardrail.core.data.HeartbeatVpnState
import com.guardrail.core.data.HttpAuthApi
import com.guardrail.core.data.HttpDeviceApi
import com.guardrail.core.data.HttpProtectionApi
import com.guardrail.core.data.LoginRequest
import com.guardrail.core.data.RegisterRequest
import com.guardrail.core.data.SequenceReservation
import com.guardrail.core.data.SignedHeartbeat
import com.guardrail.core.data.StoredDeviceStatus
import com.guardrail.core.model.DeviceStatus
import com.guardrail.core.model.HeartbeatReportingState
import com.guardrail.core.model.ProtectionState
import java.security.KeyStore
import java.security.PrivateKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith

/**
 * Phase 2.6 acceptance: real Android Keystore + production repositories against
 * the local FastAPI backend at 10.0.2.2:8000.
 *
 * This is test-only. It does not add a production code path, a queue, a schema,
 * or a protection-state upgrade. The backend must be running against a disposable
 * test database and must use a short access-token TTL for the expiry test.
 */
@RunWith(AndroidJUnit4::class)
class HeartbeatBackendE2ETest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(180)

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val baseUrl = "http://10.0.2.2:8000"
    private val unavailableUrl = "http://10.0.2.2:8001"
    private val password = "integration-pass-123"

    private lateinit var clock: MutableClock
    private lateinit var sessionStore: AndroidKeystoreSessionStore
    private lateinit var keyStore: AndroidKeystoreDeviceKeyStore
    private lateinit var identityStore: SharedPreferencesDeviceIdentityStore
    private lateinit var authApi: HttpAuthApi
    private lateinit var sessions: AuthSessionRepository
    private lateinit var identity: DeviceIdentityRepository
    private lateinit var protectionApi: HttpProtectionApi
    private var coordinator: com.guardrail.core.data.HeartbeatCoordinator? = null
    private var email = ""

    @Before
    fun cleanLocalState() {
        sessionStore = AndroidKeystoreSessionStore(context)
        keyStore = AndroidKeystoreDeviceKeyStore()
        identityStore = SharedPreferencesDeviceIdentityStore(context)
        sessionStore.clearSession()
        identityStore.clear()
        if (keyStore.hasKey()) keyStore.deleteKey()

        clock = MutableClock(Instant.now())
        authApi = HttpAuthApi(baseUrl, allowCleartext = true)
        sessions = AuthSessionRepository(authApi, sessionStore, clock)
        identity = DeviceIdentityRepository(
            api = HttpDeviceApi(baseUrl, allowCleartext = true),
            keyStore = keyStore,
            identityStore = identityStore,
            sessions = sessions,
            platform = "android",
            osVersion = Build.VERSION.RELEASE,
            appVersion = BuildConfig.VERSION_NAME,
            sequenceStore = identityStore,
            persistenceDispatcher = Dispatchers.IO,
        )
        protectionApi = HttpProtectionApi(baseUrl, allowCleartext = true)
    }

    @After
    fun cleanUp() {
        coordinator?.stop(sendFinalDisabled = false)
        coordinator = null
        runCatching { runBlocking { sessions.logout() } }
        runCatching { sessionStore.clearSession() }
        runCatching { identityStore.clear() }
        runCatching { if (keyStore.hasKey()) keyStore.deleteKey() }
    }

    @Test
    fun authenticatesEnrollsAndRunsSignedHeartbeatScenarios() = runBlocking {
        email = "phase26-${System.nanoTime()}@example.test"
        assertTrue(sessions.register(email, password) is AuthResult.Success)
        assertTrue(sessions.login(email, password) is AuthResult.Success)
        assertEquals(AuthSessionState.SignedIn(email), sessions.state.value)

        val enrolled = identity.enroll("Phase 2.6 API ${Build.VERSION.SDK_INT} phone")
        assertTrue("Enrollment failed: $enrolled", enrolled is DeviceResult.Success)
        val device = (enrolled as DeviceResult.Success).value
        val storedIdentity = identityStore.read()
        assertNotNull(storedIdentity)
        assertTrue(storedIdentity!!.deviceId != null)
        assertTrue(storedIdentity.keyId != null)
        assertEquals(StoredDeviceStatus.ACTIVE, storedIdentity.status)

        val publicKey = keyStore.getPublicKey()
        assertEquals(91, publicKey.spkiDer.size)
        assertNull(privateKeyEncoding())

        val deviceId = device.deviceId
        val keyId = storedIdentity.keyId!!
        val signer = HeartbeatSigner(keyStore)
        val signal = HeartbeatSignal(
            localState = ProtectionState.UNVERIFIED,
            serviceActive = true,
            tunnelOwned = false,
            networkAvailable = true,
            policyVersion = 0,
        )
        coordinator = com.guardrail.core.data.HeartbeatCoordinator(
            api = protectionApi,
            sessions = sessions,
            identityStore = identityStore,
            keyStore = keyStore,
            sequenceStore = identityStore,
            recovery = identity,
            clock = clock,
            persistenceDispatcher = Dispatchers.IO,
        )

        val first = coordinator!!.sendNow(signal)
        assertTrue("First heartbeat failed: $first", first.accepted)
        val firstCheckIn = coordinator!!.checkIn.value
        assertEquals(HeartbeatReportingState.CURRENT, firstCheckIn.reporting)
        assertEquals(1L, firstCheckIn.acceptedSequence)
        assertEquals(ProtectionState.UNVERIFIED, firstCheckIn.serverState)
        assertTrue(firstCheckIn.acknowledgementStored)
        val firstPersisted = identityStore.readCheckIn(deviceId)
        assertNotNull(firstPersisted)
        assertEquals(1L, firstPersisted!!.acceptedSequence)
        assertEquals("UNVERIFIED", firstPersisted.serverState)

        val status = sessions.authorized { token -> protectionApi.status(token, deviceId) }
        assertTrue("Status failed: $status", status is ApiResult.Success)
        val statusValue = (status as ApiResult.Success).value
        assertEquals("UNVERIFIED", statusValue.protectionState)
        assertEquals(0, statusValue.policyVersion)

        // Higher sequence: reserve, sign with the Keystore key, send, acknowledge.
        val sequence2 = reserve(deviceId)
        assertEquals(2L, sequence2)
        val signed2 = sign(
            signer = signer,
            deviceId = deviceId,
            keyId = keyId,
            sequence = sequence2,
            timestamp = timestamp(),
        )
        val accepted2 = send(signed2)
        assertTrue("Second heartbeat failed: $accepted2", accepted2 is ApiResult.Success)
        assertFalse((accepted2 as ApiResult.Success).value.duplicate)
        acknowledge(deviceId, accepted2.value)

        // Identical retry: same signed object, exact same canonical bytes.
        val duplicate = send(signed2)
        assertTrue("Duplicate failed: $duplicate", duplicate is ApiResult.Success)
        assertTrue((duplicate as ApiResult.Success).value.duplicate)

        val sequence3 = reserve(deviceId)
        assertEquals(3L, sequence3)
        val timestamp3 = timestamp()
        val signed3 = sign(signer, deviceId, keyId, sequence3, timestamp3)
        val accepted3 = send(signed3)
        assertTrue("Third heartbeat failed: $accepted3", accepted3 is ApiResult.Success)
        assertFalse((accepted3 as ApiResult.Success).value.duplicate)
        acknowledge(deviceId, accepted3.value)

        // Same sequence, different signed payload: conflict, no state change.
        val conflict = send(
            signer.sign(
                payload(
                    deviceId = deviceId,
                    keyId = keyId,
                    sequence = sequence3,
                    timestamp = timestamp3,
                    protectionState = HeartbeatProtectionClaim.DEGRADED,
                ),
            ),
        )
        assertTrue("Conflict was accepted: $conflict", conflict is ApiResult.Failure)
        assertEquals(409, (conflict as ApiResult.Failure).code)
        assertEquals("sequence_conflict", conflict.errorCode)

        // Older already-used sequence: replay, no sequence reset.
        val replay = send(signed2)
        assertTrue("Replay was accepted: $replay", replay is ApiResult.Failure)
        assertEquals(409, (replay as ApiResult.Failure).code)
        assertEquals("sequence_replayed", replay.errorCode)

        val afterFailures = identityStore.readCheckIn(deviceId)
        assertNotNull(afterFailures)
        assertEquals(3L, afterFailures!!.acceptedSequence)
        assertEquals("UNVERIFIED", afterFailures.serverState)
        assertNotEquals(ProtectionState.PROTECTED, coordinator!!.checkIn.value.serverState)

        // A fresh store must read the persisted reservation, not restart at 1.
        val restartedStore = SharedPreferencesDeviceIdentityStore(context)
        assertEquals(SequenceReservation.Reserved(4), restartedStore.reserveNext(deviceId))

        // Unreachable backend: no local protection upgrade and no auth loss.
        val unavailableApi = HttpProtectionApi(
            unavailableUrl,
            allowCleartext = true,
            connectTimeoutMillis = 2_000,
            readTimeoutMillis = 2_000,
        )
        val outage = sessions.authorized { token -> unavailableApi.status(token, deviceId) }
        assertTrue("Outage unexpectedly succeeded: $outage", outage is ApiResult.Failure)
        assertEquals(0, (outage as ApiResult.Failure).code)
        assertEquals("network_error", outage.errorCode)
        assertEquals(AuthSessionState.SignedIn(email), sessions.state.value)
        assertNotEquals(ProtectionState.PROTECTED, coordinator!!.checkIn.value.serverState)

        // Recovery uses the same account and device; no sequence reset.
        val recovered = sessions.authorized { token -> protectionApi.status(token, deviceId) }
        assertTrue("Recovery failed: $recovered", recovered is ApiResult.Success)
        assertEquals("UNVERIFIED", (recovered as ApiResult.Success).value.protectionState)

        // Client-side access-token expiry: the next authorized call refreshes.
        val beforeRefresh = sessionStore.readSession()
        assertNotNull(beforeRefresh)
        clock.advanceSeconds(901)
        val afterExpiry = sessions.authorized { token -> protectionApi.status(token, deviceId) }
        assertTrue("Refresh after expiry failed: $afterExpiry", afterExpiry is ApiResult.Success)
        val afterRefresh = sessionStore.readSession()
        assertNotNull(afterRefresh)
        assertNotEquals(beforeRefresh!!.refreshToken, afterRefresh!!.refreshToken)
        assertEquals(AuthSessionState.SignedIn(email), sessions.state.value)

        // Revoke the device server-side and observe the local metadata.
        val revoked = identity.revokeDevice(deviceId)
        assertTrue("Device revocation failed: $revoked", revoked is DeviceResult.Success)
        assertEquals(StoredDeviceStatus.REVOKED, identityStore.read()!!.status)
        val listed = identity.listDevices()
        assertTrue("Device list failed: $listed", listed is DeviceResult.Success)
        assertEquals(
            DeviceStatus.REVOKED,
            (listed as DeviceResult.Success).value.first { it.id == deviceId }.status,
        )

        // Confirmed sign-out: local removal and server revocation both succeed.
        val sessionBeforeLogout = sessionStore.readSession()
        assertNotNull(sessionBeforeLogout)
        val confirmedLogout = sessions.logout()
        assertTrue(confirmedLogout.localCleared)
        assertTrue(confirmedLogout.serverRevoked)
        assertTrue(confirmedLogout.hadSession)
        assertEquals(AuthSessionState.SignedOut, sessions.state.value)
        assertNull(sessionStore.readSession())
        val revokedRefresh = authApi.refresh(sessionBeforeLogout!!.refreshToken)
        assertTrue(revokedRefresh is ApiResult.Failure)
        assertEquals(401, (revokedRefresh as ApiResult.Failure).code)

        // Local-only sign-out: storage is cleared while the unreachable server
        // cannot confirm revocation. This is deliberately not called confirmed.
        assertTrue(sessions.login(email, password) is AuthResult.Success)
        val localOnlySession = sessionStore.readSession()
        assertNotNull(localOnlySession)
        val offlineSessions = AuthSessionRepository(
            HttpAuthApi(unavailableUrl, allowCleartext = true),
            sessionStore,
            clock,
        )
        val localOnlyLogout = offlineSessions.logout()
        assertTrue(localOnlyLogout.localCleared)
        assertFalse(localOnlyLogout.serverRevoked)
        assertTrue(localOnlyLogout.hadSession)
        assertNull(sessionStore.readSession())
        assertTrue(authApi.logout(localOnlySession!!.refreshToken) is ApiResult.Success)
    }

    @Test
    fun expiredBearerIsRejectedAndRefreshRecovers() = runBlocking {
        email = "phase26-expiry-${System.nanoTime()}@example.test"
        assertTrue(authApi.register(RegisterRequest(email, password)) is ApiResult.Success)
        val login = authApi.login(LoginRequest(email, password))
        assertTrue("Login failed: $login", login is ApiResult.Success)
        val tokens = (login as ApiResult.Success).value

        val publicKey = keyStore.getOrCreateKey()
        val deviceApi = HttpDeviceApi(baseUrl, allowCleartext = true)
        val enrolled = deviceApi.register(
            accessToken = tokens.accessToken,
            request = DeviceRegisterRequest(
                deviceName = "Phase 2.6 expiry phone",
                platform = "android",
                osVersion = Build.VERSION.RELEASE,
                appVersion = BuildConfig.VERSION_NAME,
                enrollmentMode = "consumer",
                algorithm = DeviceSignature.ALGORITHM,
                publicKey = publicKey.base64,
            ),
        )
        assertTrue("Enrollment failed: $enrolled", enrolled is ApiResult.Success)
        val deviceId = (enrolled as ApiResult.Success).value.deviceId

        // Backend run uses ACCESS_TOKEN_TTL_SECONDS=60. Wait past it, then prove
        // the old bearer is rejected and a refresh token recovers access.
        Thread.sleep(65_000)
        val expired = protectionApi.status(tokens.accessToken, deviceId)
        assertTrue("Expired bearer was accepted: $expired", expired is ApiResult.Failure)
        assertEquals(401, (expired as ApiResult.Failure).code)
        assertEquals("invalid_token", expired.errorCode)

        val refreshed = authApi.refresh(tokens.refreshToken)
        assertTrue("Refresh failed: $refreshed", refreshed is ApiResult.Success)
        val newAccess = (refreshed as ApiResult.Success).value.accessToken
        assertNotEquals(tokens.accessToken, newAccess)
        val recovered = protectionApi.status(newAccess, deviceId)
        assertTrue("Refreshed bearer failed: $recovered", recovered is ApiResult.Success)
        assertTrue(authApi.logout((refreshed as ApiResult.Success).value.refreshToken) is ApiResult.Success)
    }

    private fun privateKeyEncoding(): ByteArray? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = store.getKey("guardrail.device.identity.v1", null) as PrivateKey
        return privateKey.encoded
    }

    private fun reserve(deviceId: String): Long {
        val reservation = identityStore.reserveNext(deviceId)
        assertTrue("Sequence reservation failed: $reservation", reservation is SequenceReservation.Reserved)
        return (reservation as SequenceReservation.Reserved).sequence
    }

    private fun acknowledge(
        deviceId: String,
        response: com.guardrail.core.data.HeartbeatResponse,
    ) {
        assertTrue(
            identityStore.acknowledge(
                deviceId = deviceId,
                sequence = response.sequence,
                serverTimestamp = response.lastHeartbeatAt,
                serverState = response.protectionState.name,
                duplicate = response.duplicate,
            ),
        )
    }

    private suspend fun send(signed: SignedHeartbeat): ApiResult<com.guardrail.core.data.HeartbeatResponse> =
        sessions.authorized { token -> protectionApi.heartbeat(token, signed) }

    private fun sign(
        signer: HeartbeatSigner,
        deviceId: String,
        keyId: String,
        sequence: Long,
        timestamp: String,
    ): SignedHeartbeat = signer.sign(
        payload(
            deviceId = deviceId,
            keyId = keyId,
            sequence = sequence,
            timestamp = timestamp,
            protectionState = HeartbeatProtectionClaim.UNVERIFIED,
        ),
    )

    private fun payload(
        deviceId: String,
        keyId: String,
        sequence: Long,
        timestamp: String,
        protectionState: HeartbeatProtectionClaim,
    ): HeartbeatPayload = HeartbeatPayload.create(
        deviceId = deviceId,
        keyId = keyId,
        sequence = sequence,
        timestamp = timestamp,
        protectionState = protectionState,
        vpnState = HeartbeatVpnState.UNKNOWN,
        networkState = HeartbeatNetworkState.ONLINE,
        policyVersion = 0,
    )

    private fun timestamp(): String = TIMESTAMP.format(clock.instant())

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current

        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }
    }

    private companion object {
        val TIMESTAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    }
}
