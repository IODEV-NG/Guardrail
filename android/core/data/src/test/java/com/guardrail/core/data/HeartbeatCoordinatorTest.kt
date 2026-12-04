package com.guardrail.core.data

import com.guardrail.core.model.HeartbeatReportingState
import com.guardrail.core.model.ProtectionState
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class HeartbeatCoordinatorTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(15)

    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val keyId = "22222222-2222-4222-8222-222222222222"
    private val degraded = HeartbeatSignal(
        localState = ProtectionState.DEGRADED,
        serviceActive = true,
        tunnelOwned = true,
        networkAvailable = true,
    )

    @Test
    fun `coordinator restores persisted check-in off the calling thread`() {
        val read = CountDownLatch(1)
        val identityStore = TestIdentityStore(
            StoredDeviceIdentity(
                deviceId = deviceId,
                keyId = keyId,
                enrolledAt = "2026-01-01T00:00:00Z",
                ownerHash = "owner",
                status = StoredDeviceStatus.ACTIVE,
            ),
            onRead = { read.countDown() },
        )
        val fixture = Fixture(identityStore = identityStore)
        val caller = Thread.currentThread().name

        assertTrue(read.await(2, TimeUnit.SECONDS))
        assertTrue(identityStore.readThreads.isNotEmpty())
        assertTrue(
            "Restore ran on the caller thread: ${identityStore.readThreads}",
            identityStore.readThreads.none { it == caller },
        )
        assertEquals(0, fixture.api.calls.size)
    }

    @Test
    fun `heartbeat fails closed when the sequence was never initialized`() = runBlocking {
        val fixture = Fixture(sequenceInitialized = false)

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.terminal)
        assertEquals(HeartbeatReportingState.RECOVERY_REQUIRED, fixture.coordinator.checkIn.value.reporting)
        assertEquals(0, fixture.api.calls.size)
    }

    @Test
    fun `valid heartbeat uses the authenticated contract and records the server fact`() =
        runBlocking {
            val fixture = Fixture()

            val result = fixture.coordinator.sendNow(degraded)

            assertTrue(result.accepted)
            val call = fixture.api.calls.single()
            assertEquals("access-token", call.token)
            assertEquals(1L, call.heartbeat.payload.sequence)
            assertEquals(HeartbeatProtectionClaim.DEGRADED, call.heartbeat.payload.protectionState)
            assertEquals(HeartbeatVpnState.CONNECTED, call.heartbeat.payload.vpnState)
            assertEquals(HeartbeatNetworkState.ONLINE, call.heartbeat.payload.networkState)
            assertEquals(0, call.heartbeat.payload.policyVersion)
            assertEquals(HeartbeatReportingState.CURRENT, fixture.coordinator.checkIn.value.reporting)
            assertEquals(1L, fixture.coordinator.checkIn.value.acceptedSequence)
            assertEquals(
                ProtectionState.DEGRADED,
                fixture.coordinator.checkIn.value.serverState,
            )
        }

    @Test
    fun `server acknowledgement never changes the local claim or upgrades state`() = runBlocking {
        val fixture = Fixture(serverState = ProtectionState.PROTECTED)
        var localState = ProtectionState.DEGRADED

        fixture.coordinator.sendNow(degraded)

        assertEquals(HeartbeatProtectionClaim.DEGRADED, fixture.api.calls.single().heartbeat.payload.protectionState)
        assertEquals(ProtectionState.PROTECTED, fixture.coordinator.checkIn.value.serverState)
        assertEquals(ProtectionState.DEGRADED, localState)
    }

    @Test
    fun `uncertain timeout retries identical sequence timestamp and signature bytes`() = runBlocking {
        val fixture = Fixture()
        var calls = 0
        fixture.api.handler = { _, heartbeat ->
            calls += 1
            if (calls == 1) {
                ApiResult.Failure(0, "network", "network_error")
            } else {
                success(heartbeat)
            }
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.accepted)
        assertEquals(2, fixture.api.calls.size)
        val first = fixture.api.calls[0].heartbeat
        val second = fixture.api.calls[1].heartbeat
        assertEquals(first.payload.sequence, second.payload.sequence)
        assertEquals(first.payload.timestamp, second.payload.timestamp)
        assertEquals(first.signature, second.signature)
    }

    @Test
    fun `a second timeout keeps the sequence reserved and a new send uses the next one`() =
        runBlocking {
            val fixture = Fixture()
            fixture.api.handler = { _, _ ->
                ApiResult.Failure(0, "network", "network_error")
            }

            val failed = fixture.coordinator.sendNow(degraded)
            assertFalse(failed.accepted)
            assertEquals(HeartbeatReportingState.RETRY_SCHEDULED, fixture.coordinator.checkIn.value.reporting)
            assertEquals(2, fixture.api.calls.size)
            assertEquals(
                fixture.api.calls[0].heartbeat.signature,
                fixture.api.calls[1].heartbeat.signature,
            )

            fixture.api.handler = { _, heartbeat -> success(heartbeat) }
            assertTrue(fixture.coordinator.sendNow(degraded).accepted)
            assertEquals(2L, fixture.api.calls.last().heartbeat.payload.sequence)
        }

    @Test
    fun `503 is temporary and retries the same frozen request`() = runBlocking {
        val fixture = Fixture()
        var calls = 0
        fixture.api.handler = { _, heartbeat ->
            calls += 1
            if (calls == 1) {
                ApiResult.Failure(503, "unavailable", "service_unavailable")
            } else {
                success(heartbeat)
            }
        }

        assertTrue(fixture.coordinator.sendNow(degraded).accepted)
        assertEquals(2, fixture.api.calls.size)
        assertEquals(
            fixture.api.calls[0].heartbeat.signature,
            fixture.api.calls[1].heartbeat.signature,
        )
    }

    @Test
    fun `429 is not retried immediately and preserves retry after`() = runBlocking {
        val fixture = Fixture()
        fixture.api.handler = { _, _ ->
            ApiResult.Failure(429, "limited", "rate_limited", retryAfterSeconds = 60)
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertFalse(result.accepted)
        assertEquals(1, fixture.api.calls.size)
        assertEquals(60L, result.retryAfterSeconds)
        assertEquals(60_000L, result.retryDelayMillis)
        assertEquals(HeartbeatReportingState.RETRY_SCHEDULED, fixture.coordinator.checkIn.value.reporting)
    }

    @Test
    fun `401 refreshes once and replays the exact signed heartbeat`() = runBlocking {
        val fixture = Fixture()
        fixture.sessions.refreshOn401 = true
        fixture.api.handler = { token, heartbeat ->
            if (token == "access-token") {
                ApiResult.Failure(401, "expired", "invalid_token")
            } else {
                success(heartbeat)
            }
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.accepted)
        assertEquals(1, fixture.sessions.refreshCount.get())
        assertEquals(listOf("access-token", "refreshed-token"), fixture.api.calls.map { it.token })
        assertEquals(
            fixture.api.calls[0].heartbeat.signature,
            fixture.api.calls[1].heartbeat.signature,
        )
        assertEquals(1L, fixture.api.calls[1].heartbeat.payload.sequence)
    }

    @Test
    fun `missing session stops without sending and does not reset the sequence`() = runBlocking {
        val fixture = Fixture()
        fixture.sessions.failure = ApiResult.Failure(401, "auth", "invalid_token")

        val result = fixture.coordinator.sendNow(degraded)

        assertFalse(result.accepted)
        assertEquals(0, fixture.api.calls.size)
        assertEquals(HeartbeatReportingState.SESSION_REQUIRED, fixture.coordinator.checkIn.value.reporting)

        fixture.sessions.failure = null
        fixture.api.handler = { _, heartbeat -> success(heartbeat) }
        assertTrue(fixture.coordinator.sendNow(degraded).accepted)
        assertEquals(2L, fixture.api.calls.single().heartbeat.payload.sequence)
    }

    @Test
    fun `sequence replay is terminal and requires explicit recovery`() = runBlocking {
        val fixture = Fixture()
        fixture.api.handler = { _, _ ->
            ApiResult.Failure(409, "replay", "sequence_replayed")
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.terminal)
        assertEquals(1, fixture.api.calls.size)
        assertEquals(HeartbeatReportingState.RECOVERY_REQUIRED, fixture.coordinator.checkIn.value.reporting)
    }

    @Test
    fun `one sequence conflict retries with a new sequence and no loop`() = runBlocking {
        val fixture = Fixture()
        fixture.api.handler = { _, heartbeat ->
            if (heartbeat.payload.sequence == 1L) {
                ApiResult.Failure(409, "conflict", "sequence_conflict")
            } else {
                success(heartbeat)
            }
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.accepted)
        assertEquals(listOf(1L, 2L), fixture.api.calls.map { it.heartbeat.payload.sequence })
    }

    @Test
    fun `server revocation marks the identity revoked and stops`() = runBlocking {
        val fixture = Fixture()
        fixture.api.handler = { _, _ ->
            ApiResult.Failure(404, "revoked", "device_revoked")
        }

        val result = fixture.coordinator.sendNow(degraded)

        assertTrue(result.terminal)
        assertEquals(deviceId, fixture.recovery.revokedDeviceId)
        assertEquals(HeartbeatReportingState.DEVICE_REVOKED, fixture.coordinator.checkIn.value.reporting)
    }

    @Test
    fun `server invalid signature and local Keystore failure both require recovery`() = runBlocking {
        val server = Fixture()
        server.api.handler = { _, _ ->
            ApiResult.Failure(401, "bad signature", "invalid_signature")
        }

        assertTrue(server.coordinator.sendNow(degraded).terminal)
        assertEquals(1, server.recovery.keyInvalidations)

        val local = Fixture()
        local.key.failure = DeviceKeyException(DeviceKeyFailure.INVALIDATED)
        assertTrue(local.coordinator.sendNow(degraded).terminal)
        assertEquals(1, local.recovery.keyInvalidations)
        assertEquals(0, local.api.calls.size)
        assertEquals(HeartbeatReportingState.KEY_INVALIDATED, local.coordinator.checkIn.value.reporting)
    }

    @Test
    fun `concurrent sends are serialised and allocate different sequences`() = runBlocking {
        val fixture = Fixture()
        val gate = CompletableDeferred<Unit>()
        fixture.api.gate = gate

        val first = async { fixture.coordinator.sendNow(degraded) }
        while (fixture.api.calls.isEmpty()) yield()
        val second = async { fixture.coordinator.sendNow(degraded) }
        delay(100)
        assertFalse(second.isCompleted)
        gate.complete(Unit)
        val results = listOf(first, second).awaitAll()

        assertTrue(results.all { it.accepted })
        assertEquals(listOf(1L, 2L), fixture.api.calls.map { it.heartbeat.payload.sequence }.sorted())
    }

    @Test
    fun `the in-service loop sends once immediately and once on a debounced transition`() =
        runBlocking {
            val fixture = Fixture()
            fixture.coordinator.start { degraded }
            while (fixture.api.calls.isEmpty()) yield()

            fixture.coordinator.requestImmediate()
            while (fixture.api.calls.size < 2) yield()

            assertEquals(listOf(1L, 2L), fixture.api.calls.map { it.heartbeat.payload.sequence })
            fixture.coordinator.stop(sendFinalDisabled = false)
        }

    @Test
    fun `offline skips without reserving and recovery sends one fresh heartbeat`() = runBlocking {
        val fixture = Fixture()
        val offline = degraded.copy(networkAvailable = false)

        assertTrue(fixture.coordinator.sendNow(offline).skipped)
        assertEquals(0, fixture.api.calls.size)

        fixture.api.handler = { _, heartbeat -> success(heartbeat) }
        assertTrue(fixture.coordinator.sendNow(degraded).accepted)
        assertEquals(1L, fixture.api.calls.single().heartbeat.payload.sequence)
    }

    @Test
    fun `final disabled is best effort and stop never waits for the network`() = runBlocking {
        val fixture = Fixture()
        val gate = CompletableDeferred<Unit>()
        fixture.api.gate = gate
        val finalReport = async {
            fixture.coordinator.sendFinalDisabledReport { degraded }
        }
        while (fixture.api.calls.isEmpty()) yield()

        fixture.coordinator.stop(sendFinalDisabled = true)
        assertEquals(
            HeartbeatProtectionClaim.DISABLED,
            fixture.api.calls.single().heartbeat.payload.protectionState,
        )
        gate.complete(Unit)
        finalReport.await()
    }

    @Test
    fun `stop returns without waiting for an unavailable network`() = runBlocking {
        val fixture = Fixture()
        val gate = CompletableDeferred<Unit>()
        fixture.api.gate = gate
        fixture.coordinator.start { degraded }

        val started = System.nanoTime()
        fixture.coordinator.stop(sendFinalDisabled = true)
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000

        assertTrue("stop blocked for $elapsedMillis ms", elapsedMillis < 500)
        gate.complete(Unit)
        Unit
    }

    @Test
    fun `an in-flight heartbeat does not prevent local shutdown`() = runBlocking {
        val fixture = Fixture()
        val gate = CompletableDeferred<Unit>()
        fixture.api.gate = gate
        val inFlight = async { fixture.coordinator.sendNow(degraded) }
        while (fixture.api.calls.isEmpty()) yield()

        val started = System.nanoTime()
        fixture.coordinator.stop(sendFinalDisabled = false)
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000

        assertTrue("stop blocked for $elapsedMillis ms", elapsedMillis < 500)
        assertEquals(1, fixture.api.calls.size)
        gate.complete(Unit)
        assertTrue(inFlight.await().accepted)
    }

    private fun success(heartbeat: SignedHeartbeat): ApiResult<HeartbeatResponse> =
        ApiResult.Success(
            HeartbeatResponse(
                deviceId = heartbeat.payload.deviceId,
                protectionState = ProtectionState.DEGRADED,
                policyVersion = 0,
                sequence = heartbeat.payload.sequence,
                lastHeartbeatAt = "2026-01-01T12:00:01Z",
                duplicate = false,
            ),
        )

    private inner class Fixture(
        serverState: ProtectionState = ProtectionState.DEGRADED,
        identityStore: TestIdentityStore = TestIdentityStore(
            StoredDeviceIdentity(
                deviceId = deviceId,
                keyId = keyId,
                enrolledAt = "2026-01-01T00:00:00Z",
                ownerHash = "owner",
                status = StoredDeviceStatus.ACTIVE,
            ),
        ),
        sequenceInitialized: Boolean = true,
    ) {
        val persistence = TestHeartbeatPersistence()
        val sequences = PersistentHeartbeatSequenceStore(persistence).apply {
            if (sequenceInitialized) initialize(deviceId)
        }
        val key = SoftwareHeartbeatKeyStore()
        val recovery = FakeRecovery()
        val sessions = FakeHeartbeatSessions()
        val api = FakeProtectionApi().apply {
            handler = { _, heartbeat ->
                ApiResult.Success(
                    HeartbeatResponse(
                        deviceId = heartbeat.payload.deviceId,
                        protectionState = serverState,
                        policyVersion = 0,
                        sequence = heartbeat.payload.sequence,
                        lastHeartbeatAt = "2026-01-01T12:00:01Z",
                        duplicate = false,
                    ),
                )
            }
        }
        val coordinator = HeartbeatCoordinator(
            api = api,
            sessions = sessions,
            identityStore = identityStore,
            keyStore = key,
            sequenceStore = sequences,
            recovery = recovery,
            clock = TestClock(Instant.parse("2026-01-01T12:00:00Z")),
            timing = HeartbeatTiming(
                cadenceMillis = 300_000,
                jitterMillis = 0,
                uncertainRetryDelayMillis = 0,
                conflictRecoveryDelayMillis = 0,
                debounceMillis = 0,
                finalDisabledTimeoutMillis = 5_000,
            ),
        )
    }
}

private class TestHeartbeatPersistence : HeartbeatSequencePersistence {
    private var record: PersistedHeartbeatSequence? = null

    override fun read(): PersistedHeartbeatSequence? = record
    override fun write(record: PersistedHeartbeatSequence): Boolean {
        this.record = record
        return true
    }
    override fun clear(): Boolean {
        record = null
        return true
    }
}

private class TestIdentityStore(
    private var identity: StoredDeviceIdentity?,
    private val onRead: (() -> Unit)? = null,
) : DeviceIdentityStore {
    val readThreads = mutableListOf<String>()

    override fun read(): StoredDeviceIdentity? {
        readThreads += Thread.currentThread().name
        onRead?.invoke()
        return identity
    }

    override fun write(identity: StoredDeviceIdentity) {
        this.identity = identity
    }

    override fun clear() {
        identity = null
    }
}

private class FakeRecovery : HeartbeatIdentityRecovery {
    var revokedDeviceId: String? = null
    var keyInvalidations = 0

    override suspend fun markServerRevoked(deviceId: String) {
        revokedDeviceId = deviceId
    }

    override suspend fun markKeyInvalidated() {
        keyInvalidations += 1
    }
}

private data class HeartbeatCall(
    val token: String,
    val heartbeat: SignedHeartbeat,
)

private class FakeProtectionApi : ProtectionApi {
    val calls = mutableListOf<HeartbeatCall>()
    var gate: CompletableDeferred<Unit>? = null
    var handler: suspend (String, SignedHeartbeat) -> ApiResult<HeartbeatResponse> = { _, _ ->
        ApiResult.Failure(500, "not configured")
    }

    override suspend fun heartbeat(
        accessToken: String,
        heartbeat: SignedHeartbeat,
    ): ApiResult<HeartbeatResponse> {
        calls += HeartbeatCall(accessToken, heartbeat)
        gate?.await()
        return handler(accessToken, heartbeat)
    }

    override suspend fun status(
        accessToken: String,
        deviceId: String,
    ): ApiResult<ProtectionStatusResponse> = ApiResult.Failure(500, "not configured")
}

private class FakeHeartbeatSessions : AuthSessionManager {
    override val state = kotlinx.coroutines.flow.MutableStateFlow<AuthSessionState>(
        AuthSessionState.SignedIn("person@example.test"),
    )
    var failure: ApiResult.Failure? = null
    var refreshOn401 = false
    val refreshCount = AtomicInteger()

    override suspend fun restore(): AuthResult = throw UnsupportedOperationException()
    override suspend fun register(email: String, password: String): AuthResult =
        throw UnsupportedOperationException()
    override suspend fun login(email: String, password: String): AuthResult =
        throw UnsupportedOperationException()
    override suspend fun logout(): LogoutResult = throw UnsupportedOperationException()
    override suspend fun acknowledgeSessionEnd() = throw UnsupportedOperationException()

    override suspend fun <T> authorized(
        request: suspend (accessToken: String) -> ApiResult<T>,
    ): ApiResult<T> {
        failure?.let { return it }
        val first = request("access-token")
        if (refreshOn401 && first is ApiResult.Failure && first.code == 401) {
            refreshCount.incrementAndGet()
            return request("refreshed-token")
        }
        return first
    }
}
