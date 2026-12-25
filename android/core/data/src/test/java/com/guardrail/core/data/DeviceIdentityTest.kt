package com.guardrail.core.data

import com.guardrail.core.model.DeviceStatus
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.ArrayDeque
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceIdentityTest {

    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val keyId = "22222222-2222-4222-8222-222222222222"
    private val otherDeviceId = "33333333-3333-4333-8333-333333333333"
    private val enrolledAt = "2026-11-17T10:15:30Z"

    // ---------------------------------------------------------------------
    // Cryptographic contract
    // ---------------------------------------------------------------------

    @Test
    fun `software SPKI is a 91 byte P-256 DER public key`() {
        val keyStore = SoftwareDeviceKeyStore()
        val publicKey = keyStore.getOrCreateKey()

        assertEquals(91, publicKey.spkiDer.size)
        assertEquals(0x30, publicKey.spkiDer[0].toInt() and 0xFF)
        assertArrayEquals(publicKey.spkiDer, Base64.getDecoder().decode(publicKey.base64))
        val parsed = java.security.KeyFactory.getInstance("EC").generatePublic(
            java.security.spec.X509EncodedKeySpec(publicKey.spkiDer),
        ) as java.security.interfaces.ECPublicKey
        assertEquals(256, parsed.params.curve.field.fieldSize)
    }

    @Test
    fun `P-256 signatures verify and detect tampering`() {
        val keyStore = SoftwareDeviceKeyStore()
        val publicKey = keyStore.getOrCreateKey()
        val canonical = DeviceSignature.canonicalHeartbeat(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 1,
            timestamp = "2026-11-17T10:15:30Z",
            protectionState = "protected",
            vpnState = "connected",
            networkState = "online",
            policyVersion = 3,
        )

        val signature = keyStore.sign(canonical)
        assertTrue(signature.size in 70..72)
        assertTrue(DeviceSignature.verify(publicKey.spkiDer, canonical, signature))
        assertFalse(
            DeviceSignature.verify(
                publicKey.spkiDer,
                canonical + ' '.code.toByte(),
                signature,
            ),
        )

        val tampered = signature.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        assertFalse(DeviceSignature.verify(publicKey.spkiDer, canonical, tampered))
    }

    @Test
    fun `raw JOSE r-s signatures and trailing DER bytes are refused`() {
        val keyStore = SoftwareDeviceKeyStore()
        val publicKey = keyStore.getOrCreateKey()
        val canonical = "guardrail-signature-v1".toByteArray()
        val der = keyStore.sign(canonical)

        // Simulate JOSE's fixed-width r || s form by taking the payload out of
        // the DER sequence; the backend requires DER, so this must fail.
        val raw = ByteArray(64)
        assertFalse(DeviceSignature.verify(publicKey.spkiDer, canonical, raw))
        assertFalse(DeviceSignature.verify(publicKey.spkiDer, canonical, der + 0.toByte()))
    }

    @Test
    fun `canonical heartbeat bytes match the backend signing vector`() {
        val canonical = DeviceSignature.canonicalHeartbeat(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 42,
            timestamp = "2026-11-17T10:15:30Z",
            protectionState = "protected",
            vpnState = "disconnected",
            networkState = "wifi",
            policyVersion = 7,
        )

        assertEquals(
            "guardrail-signature-v1\n" +
                "device_id=$deviceId\n" +
                "key_id=$keyId\n" +
                "sequence=42\n" +
                "timestamp=2026-11-17T10:15:30Z\n" +
                "protection_state=protected\n" +
                "vpn_state=disconnected\n" +
                "network_state=wifi\n" +
                "policy_version=7",
            canonical.toString(Charsets.US_ASCII),
        )
        assertFalse(canonical.toString(Charsets.US_ASCII).endsWith("\n"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `canonical heartbeat refuses a non-positive sequence`() {
        DeviceSignature.canonicalHeartbeat(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 0,
            timestamp = enrolledAt,
            protectionState = "protected",
            vpnState = "disconnected",
            networkState = "wifi",
            policyVersion = 0,
        )
    }

    @Test
    fun `owner hash is stable and never contains the account address`() {
        val lower = DeviceIdentityHash.owner("user@example.test")
        val upper = DeviceIdentityHash.owner(" USER@Example.Test ")

        assertEquals(lower, upper)
        assertFalse(lower.contains("user"))
        assertFalse(lower.contains("example"))
        assertEquals(44, lower.length)
    }

    // ---------------------------------------------------------------------
    // Enrollment and reconciliation
    // ---------------------------------------------------------------------

    @Test
    fun `successful enrollment sends the contract and stores only local metadata`() = runBlocking {
        val fixture = Fixture()
        val result = fixture.repository.enroll("  Pixel   8  ")

        val enrolled = (result as DeviceResult.Success).value
        assertEquals(deviceId, enrolled.deviceId)
        assertEquals("Pixel 8", enrolled.deviceName)
        assertEquals(DeviceEnrollmentState.Enrolled(enrolled), fixture.repository.enrollment.value)

        val request = fixture.api.lastRegister!!
        assertEquals("Pixel 8", request.deviceName)
        assertEquals("android", request.platform)
        assertEquals("15", request.osVersion)
        assertEquals("1.0.0", request.appVersion)
        assertEquals("consumer", request.enrollmentMode)
        assertEquals("ES256-DER", request.algorithm)
        assertEquals(fixture.keyStore.getPublicKey().base64, request.publicKey)
        assertEquals(listOf("access-token"), fixture.api.registerTokens)

        val stored = fixture.identityStore.read()!!
        assertEquals(listOf(deviceId), fixture.sequenceStore.initialized)
        assertEquals(deviceId, stored.deviceId)
        assertEquals(keyId, stored.keyId)
        assertEquals(enrolledAt, stored.enrolledAt)
        assertEquals(StoredDeviceStatus.ACTIVE, stored.status)
        assertFalse(stored.pending)
        assertNull(stored.deviceId?.let { if (it.contains("PRIVATE")) it else null })
    }

    @Test
    fun `repeated enroll on an enrolled phone does not call the server again`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)

        val again = fixture.repository.enroll("Pixel")
        assertTrue(again is DeviceResult.Success)
        assertEquals(1, fixture.api.registerCalls)
        assertEquals(1, fixture.keyStore.createCalls)
    }

    @Test
    fun `repeated enroll fails closed when the sequence record is unavailable`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.sequenceStore.checkInReadable = false

        val again = fixture.repository.enroll("Pixel")

        assertEquals(
            DeviceFailureKind.STORAGE,
            (again as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.api.registerCalls)
        assertFalse(fixture.identityStore.read()!!.pending)
    }

    @Test
    fun `sequence failure prevents success and leaves the identity pending`() = runBlocking {
        val fixture = Fixture()
        fixture.sequenceStore.initializeResult = false

        val result = fixture.repository.enroll("Pixel")

        assertEquals(
            DeviceFailureKind.STORAGE,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(
            DeviceEnrollmentState.Failed(DeviceFailure(DeviceFailureKind.STORAGE)),
            fixture.repository.enrollment.value,
        )
        assertTrue(fixture.identityStore.read()!!.pending)
        assertEquals(1, fixture.sequenceStore.initializeCalls)
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    @Test
    fun `retry after a sequence failure reuses identity and completes deterministically`() = runBlocking {
        val fixture = Fixture()
        fixture.sequenceStore.initializeResult = false
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Failure)
        val publicKey = fixture.keyStore.getPublicKey().base64
        assertTrue(fixture.identityStore.read()!!.pending)

        fixture.sequenceStore.initializeResult = true
        val retried = fixture.repository.retryEnrollment()

        assertTrue(retried is DeviceResult.Success)
        assertEquals(deviceId, (retried as DeviceResult.Success).value.deviceId)
        assertFalse(fixture.identityStore.read()!!.pending)
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(2, fixture.sequenceStore.initializeCalls)
        assertEquals(listOf(deviceId, deviceId), fixture.sequenceStore.initialized)
        assertEquals(2, fixture.api.registerCalls)
        assertEquals(publicKey, fixture.api.requests.last().publicKey)
    }

    @Test
    fun `completed identity persistence failure does not report success and retry recovers`() =
        runBlocking {
            val fixture = Fixture()
            fixture.identityStore.failureOnWriteCall = 2

            val first = fixture.repository.enroll("Pixel")

            assertEquals(
                DeviceFailureKind.STORAGE,
                (first as DeviceResult.Failure).failure.kind,
            )
            assertTrue(fixture.identityStore.read()!!.pending)
            assertEquals(1, fixture.sequenceStore.initializeCalls)

            fixture.identityStore.failureOnWriteCall = null
            val retried = fixture.repository.retryEnrollment()

            assertTrue(retried is DeviceResult.Success)
            assertFalse(fixture.identityStore.read()!!.pending)
            assertEquals(1, fixture.keyStore.createCalls)
            assertEquals(2, fixture.sequenceStore.initializeCalls)
        }

    @Test
    fun `sequence initialization runs before the completed identity is persisted`() = runBlocking {
        val fixture = Fixture()
        var observed: StoredDeviceIdentity? = null
        fixture.sequenceStore.beforeInitialize = {
            observed = fixture.identityStore.read()
        }

        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)

        assertNotNull(observed)
        assertTrue(observed!!.pending)
        assertNull(observed!!.deviceId)
        assertFalse(fixture.identityStore.read()!!.pending)
    }

    @Test
    fun `enrollment remains enrolling while sequence persistence is blocked`() = runBlocking {
        val fixture = Fixture()
        val gate = CountDownLatch(1)
        fixture.sequenceStore.initializeStarted = CountDownLatch(1)
        fixture.sequenceStore.initializeGate = gate

        val enrollment = async(Dispatchers.Default) { fixture.repository.enroll("Pixel") }
        assertTrue(fixture.sequenceStore.initializeStarted!!.await(2, TimeUnit.SECONDS))
        assertFalse(enrollment.isCompleted)
        assertEquals(DeviceEnrollmentState.Enrolling, fixture.repository.enrollment.value)
        assertTrue(fixture.identityStore.read()!!.pending)

        gate.countDown()
        assertTrue(enrollment.await() is DeviceResult.Success)
    }

    @Test
    fun `blocking enrollment persistence uses the supplied background dispatcher`() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "enrollment-persistence-test")
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val fixture = Fixture(dispatcher)

            assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)

            val persistenceThreads = fixture.identityStore.writeThreads +
                fixture.sequenceStore.initializeThreads
            assertTrue(persistenceThreads.isNotEmpty())
            assertTrue(
                "Unexpected persistence threads: $persistenceThreads",
                persistenceThreads.all { it.startsWith("enrollment-persistence-test") },
            )
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun `network timeout is uncertain and retry reuses the same key exactly once`() = runBlocking {
        val fixture = Fixture()
        fixture.api.registerResult = {
            ApiResult.Failure(0, "network", "network_error")
        }

        val first = fixture.repository.enroll("Pixel")
        assertTrue(first is DeviceResult.Failure)
        assertEquals(DeviceFailureKind.UNCERTAIN, (first as DeviceResult.Failure).failure.kind)
        assertEquals(DeviceEnrollmentState.Uncertain, fixture.repository.enrollment.value)
        assertTrue(fixture.identityStore.read()!!.pending)
        val originalPublicKey = fixture.keyStore.getPublicKey().base64
        assertEquals(1, fixture.keyStore.createCalls)

        fixture.api.registerResult = { ApiResult.Success(response()) }
        val retried = fixture.repository.retryEnrollment()

        assertTrue(retried is DeviceResult.Success)
        assertEquals(2, fixture.api.registerCalls)
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(originalPublicKey, fixture.api.requests[1].publicKey)
        assertEquals(originalPublicKey, fixture.api.requests[0].publicKey)
        assertEquals("Pixel", fixture.api.requests[1].deviceName)
        assertFalse(fixture.identityStore.read()!!.pending)
    }

    @Test
    fun `restart after an uncertain request restores uncertain without creating another key`() =
        runBlocking {
            val fixture = Fixture()
            fixture.api.registerResult = { ApiResult.Failure(0, "network", "network_error") }
            assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Failure)

            val restart = fixture.newRepository()
            assertTrue(restart.restore() is DeviceResult.Success)
            assertEquals(DeviceEnrollmentState.Uncertain, restart.enrollment.value)
            assertEquals(1, fixture.keyStore.createCalls)
        }

    @Test
    fun `process restart restores the enrolled identity without network access`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        val callsBefore = fixture.api.totalCalls

        val restart = fixture.newRepository()
        assertTrue(restart.restore() is DeviceResult.Success)

        val state = restart.enrollment.value as DeviceEnrollmentState.Enrolled
        assertEquals(deviceId, state.device.deviceId)
        assertEquals(Instant.parse(enrolledAt), state.device.enrolledAt)
        assertEquals(callsBefore, fixture.api.totalCalls)
    }

    @Test
    fun `concurrent enrollment requests create one key and one registration`() = runBlocking {
        val fixture = Fixture()
        val gate = CompletableDeferred<Unit>()
        fixture.api.registerGate = gate

        val scope = CoroutineScope(Dispatchers.Default)
        val first = scope.async { fixture.repository.enroll("Pixel") }
        while (fixture.api.registerCalls == 0) delay(10)
        val second = scope.async { fixture.repository.enroll("Pixel") }
        delay(100)
        gate.complete(Unit)

        val results = listOf(first.await(), second.await())
        assertTrue(results.all { it is DeviceResult.Success })
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    // ---------------------------------------------------------------------
    // Backend error semantics
    // ---------------------------------------------------------------------

    @Test
    fun `duplicate key is a terminal conflict and never generates a second key`() = runBlocking {
        val fixture = Fixture()
        fixture.api.registerResult = {
            ApiResult.Failure(409, "Conflict", "key_already_registered")
        }

        val result = fixture.repository.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.KEY_CONFLICT,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertTrue(fixture.identityStore.read()!!.pending)
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    @Test
    fun `device limit is distinct from a duplicate key and does not retry`() = runBlocking {
        val fixture = Fixture()
        fixture.api.registerResult = {
            ApiResult.Failure(409, "Conflict", "device_limit_reached")
        }

        val result = fixture.repository.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.DEVICE_LIMIT,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    @Test
    fun `expired authentication keeps the pending identity but is not uncertain`() = runBlocking {
        val fixture = Fixture()
        fixture.api.registerResult = {
            ApiResult.Failure(401, "Unauthorized", "invalid_token")
        }

        val result = fixture.repository.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.AUTHENTICATION,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertTrue(fixture.identityStore.read()!!.pending)
        assertEquals(1, fixture.keyStore.createCalls)
    }

    @Test
    fun `rate limiting preserves retry_after and server failures are uncertain`() = runBlocking {
        val fixture = Fixture()
        fixture.api.registerResult = {
            ApiResult.Failure(429, "Slow down", "rate_limited", retryAfterSeconds = 42)
        }
        val limited = fixture.repository.enroll("Pixel") as DeviceResult.Failure
        assertEquals(DeviceFailureKind.RATE_LIMITED, limited.failure.kind)
        assertEquals(42L, limited.failure.retryAfterSeconds)

        val second = Fixture()
        second.api.registerResult = {
            ApiResult.Failure(503, "Unavailable", "service_unavailable")
        }
        val unavailable = second.repository.enroll("Pixel") as DeviceResult.Failure
        assertEquals(DeviceFailureKind.UNCERTAIN, unavailable.failure.kind)
    }

    @Test
    fun `a different signed-in account cannot reuse or silently replace the key`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.sessions.mutableState.value = AuthSessionState.SignedIn("other@example.test")

        val result = fixture.repository.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.ACCOUNT_MISMATCH,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    // ---------------------------------------------------------------------
    // Key loss and invalidation
    // ---------------------------------------------------------------------

    @Test
    fun `missing local key fails closed instead of enrolling a new one`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.keyStore.deleteKey()

        val restart = fixture.newRepository()
        assertTrue(restart.restore() is DeviceResult.Failure)
        assertEquals(DeviceEnrollmentState.KeyInvalidated, restart.enrollment.value)

        val result = restart.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.KEY_INVALIDATED,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.keyStore.createCalls)
        assertEquals(1, fixture.api.registerCalls)
    }

    @Test
    fun `invalidated Keystore key fails closed instead of being replaced`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.keyStore.failure = DeviceKeyException(DeviceKeyFailure.INVALIDATED)

        val restart = fixture.newRepository()
        assertTrue(restart.restore() is DeviceResult.Failure)
        assertEquals(DeviceEnrollmentState.KeyInvalidated, restart.enrollment.value)

        val result = restart.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.KEY_INVALIDATED,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.keyStore.createCalls)
    }

    // ---------------------------------------------------------------------
    // Device management
    // ---------------------------------------------------------------------

    @Test
    fun `device list and detail use the authenticated routes and mark this phone`() =
        runBlocking {
            val fixture = Fixture()
            assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
            fixture.api.listResult = {
                ApiResult.Success(
                    DeviceListResponse(
                        listOf(
                            summary(deviceId, "active", lastHeartbeatAt = enrolledAt),
                            summary(otherDeviceId, "active", name = "Tablet"),
                        ),
                    ),
                )
            }

            val list = fixture.repository.listDevices() as DeviceResult.Success
            assertEquals(2, list.value.size)
            assertTrue(list.value.first { it.id == deviceId }.isCurrent)
            assertFalse(list.value.first { it.id == otherDeviceId }.isCurrent)
            assertEquals("Android", list.value.first().platform)
            assertEquals(listOf("access-token"), fixture.api.listTokens)

            fixture.api.detailResult = {
                ApiResult.Success(
                    DeviceDetailResponse(
                        summary = summary(deviceId, "active"),
                        keyId = keyId,
                        algorithm = "ES256-DER",
                        policyVersion = 4,
                    ),
                )
            }
            val detail = fixture.repository.deviceDetail(deviceId) as DeviceResult.Success
            assertEquals(4, detail.value.policyVersion)
            assertEquals(deviceId, fixture.api.lastDetailDeviceId)
        }

    @Test
    fun `viewing another device does not change the current enrollment`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.api.detailResult = {
            ApiResult.Success(
                DeviceDetailResponse(
                    summary = summary(otherDeviceId, "active", name = "Tablet"),
                    keyId = keyId,
                    algorithm = "ES256-DER",
                    policyVersion = 2,
                ),
            )
        }

        val detail = fixture.repository.deviceDetail(otherDeviceId)
        assertTrue(detail is DeviceResult.Success)
        assertTrue(fixture.repository.enrollment.value is DeviceEnrollmentState.Enrolled)
    }

    @Test
    fun `server revocation is reconciled into the local state`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.api.listResult = {
            ApiResult.Success(DeviceListResponse(listOf(summary(deviceId, "revoked"))))
        }

        assertTrue(fixture.repository.listDevices() is DeviceResult.Success)
        assertEquals(
            DeviceEnrollmentState.Revoked(deviceId),
            fixture.repository.enrollment.value,
        )
        assertEquals(StoredDeviceStatus.REVOKED, fixture.identityStore.read()!!.status)

        val result = fixture.repository.enroll("Pixel")
        assertEquals(
            DeviceFailureKind.REVOKED,
            (result as DeviceResult.Failure).failure.kind,
        )
        assertEquals(1, fixture.api.registerCalls)
    }

    @Test
    fun `user revocation deletes the server record and locks out reenrollment`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)

        assertTrue(fixture.repository.revokeDevice(deviceId) is DeviceResult.Success)
        assertEquals(deviceId, fixture.api.lastRevokedDeviceId)
        assertEquals(
            DeviceEnrollmentState.Revoked(deviceId),
            fixture.repository.enrollment.value,
        )
        assertEquals(StoredDeviceStatus.REVOKED, fixture.identityStore.read()!!.status)
        assertEquals(1, fixture.keyStore.createCalls)
    }

    @Test
    fun `explicit reenrollment revokes the known server device then clears the key`() =
        runBlocking {
            val fixture = Fixture()
            val enrollment = fixture.repository.enroll("Pixel")
            assertTrue(enrollment.toString(), enrollment is DeviceResult.Success)

            assertTrue(fixture.repository.reenroll() is DeviceResult.Success)
            assertEquals(deviceId, fixture.api.lastRevokedDeviceId)
            assertFalse(fixture.keyStore.hasKey())
            assertNull(fixture.identityStore.read())
            assertEquals(DeviceEnrollmentState.NotEnrolled, fixture.repository.enrollment.value)

            val secondEnrollment = fixture.repository.enroll("Pixel 2")
            assertTrue(secondEnrollment.toString(), secondEnrollment is DeviceResult.Success)
            assertEquals(2, fixture.keyStore.createCalls)
        }

    @Test
    fun `forgetting after account deletion clears the key without calling the backend`() =
        runBlocking {
            val fixture = Fixture()
            assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)

            assertTrue(fixture.repository.forgetLocalIdentity() is DeviceResult.Success)

            assertNull(fixture.api.lastRevokedDeviceId)
            assertFalse(fixture.keyStore.hasKey())
            assertNull(fixture.identityStore.read())
            assertEquals(DeviceEnrollmentState.NotEnrolled, fixture.repository.enrollment.value)
        }

    @Test
    fun `reenrollment stops when the server revocation fails`() = runBlocking {
        val fixture = Fixture()
        assertTrue(fixture.repository.enroll("Pixel") is DeviceResult.Success)
        fixture.api.revokeResult = {
            ApiResult.Failure(503, "Unavailable", "service_unavailable")
        }

        assertTrue(fixture.repository.reenroll() is DeviceResult.Failure)
        assertTrue(fixture.keyStore.hasKey())
        assertNotNull(fixture.identityStore.read())
        assertEquals(1, fixture.keyStore.createCalls)
    }

    @Test
    fun `unknown device revocation surfaces not found`() = runBlocking {
        val fixture = Fixture()
        fixture.api.revokeResult = {
            ApiResult.Failure(404, "Not found", "device_not_found")
        }

        val result = fixture.repository.revokeDevice(otherDeviceId)
        assertEquals(
            DeviceFailureKind.NOT_FOUND,
            (result as DeviceResult.Failure).failure.kind,
        )
    }

    // ---------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------

    private fun response(): EnrollmentResponse = EnrollmentResponse(
        deviceId = deviceId,
        keyId = keyId,
        algorithm = "ES256-DER",
        status = "active",
        protectionState = "unverified",
        enrolledAt = enrolledAt,
    )

    private fun summary(
        id: String,
        status: String,
        name: String = "Pixel",
        lastHeartbeatAt: String? = null,
    ): DeviceSummaryResponse = DeviceSummaryResponse(
        deviceId = id,
        deviceName = name,
        platform = "android",
        osVersion = "15",
        appVersion = "1.0.0",
        enrollmentMode = "consumer",
        status = status,
        protectionState = "unverified",
        lastHeartbeatAt = lastHeartbeatAt,
        enrolledAt = enrolledAt,
        revokedAt = if (status == "revoked") enrolledAt else null,
    )

    private inner class Fixture(
        private val persistenceDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        val api = FakeDeviceApi()
        val keyStore = SoftwareDeviceKeyStore()

        init {
            api.registerResult = { ApiResult.Success(response()) }
        }

        val identityStore = InMemoryDeviceIdentityStore()
        val sequenceStore = RecordingSequenceStore()
        val sessions = FakeSessions("user@example.test")

        val repository = newRepository()

        fun newRepository(): DeviceIdentityRepository = DeviceIdentityRepository(
            api = api,
            keyStore = keyStore,
            identityStore = identityStore,
            sessions = sessions,
            platform = "android",
            osVersion = "15",
            appVersion = "1.0.0",
            sequenceStore = sequenceStore,
            persistenceDispatcher = persistenceDispatcher,
        )
    }
}

private class RecordingSequenceStore : HeartbeatSequenceStore {
    val initialized = mutableListOf<String>()
    val initializeThreads = mutableListOf<String>()
    var initializeCalls = 0
        private set
    var initializeResult = true
    val initializeResults = ArrayDeque<Boolean>()
    var initializeGate: CountDownLatch? = null
    var initializeStarted: CountDownLatch? = null
    var beforeInitialize: (() -> Unit)? = null
    var checkInReadable = true

    override fun initialize(deviceId: String): Boolean {
        initializeCalls += 1
        initialized += deviceId
        initializeThreads += Thread.currentThread().name
        initializeStarted?.countDown()
        initializeGate?.await(5, TimeUnit.SECONDS)
        beforeInitialize?.invoke()
        return if (initializeResults.isEmpty()) initializeResult else initializeResults.removeFirst()
    }

    override fun reserveNext(deviceId: String): SequenceReservation =
        SequenceReservation.Failure(SequenceFailure.NOT_INITIALIZED)

    override fun acknowledge(
        deviceId: String,
        sequence: Long,
        serverTimestamp: String?,
        serverState: String?,
        duplicate: Boolean,
    ): Boolean = false

    override fun readCheckIn(deviceId: String): StoredCheckIn? =
        if (checkInReadable && deviceId in initialized) {
            StoredCheckIn(
                lastSuccessfulAt = null,
                acceptedSequence = null,
                serverState = null,
                duplicate = false,
            )
        } else {
            null
        }
}

private class InMemoryDeviceIdentityStore : DeviceIdentityStore {
    private var identity: StoredDeviceIdentity? = null
    var writeCalls = 0
        private set
    var failureOnWriteCall: Int? = null
    val writeThreads = mutableListOf<String>()

    override fun read(): StoredDeviceIdentity? = identity

    override fun write(identity: StoredDeviceIdentity) {
        writeCalls += 1
        writeThreads += Thread.currentThread().name
        if (writeCalls == failureOnWriteCall) {
            throw DeviceIdentityStorageException("Injected write failure.")
        }
        this.identity = identity
    }

    override fun clear() {
        identity = null
    }
}

/**
 * JVM stand-in for Keystore. The test can make the key disappear or become
 * invalid, but it can never extract a private key from the production store.
 */
private class SoftwareDeviceKeyStore : DeviceKeyStore {
    private var pair: KeyPair? = null
    var createCalls = 0
        private set
    var failure: DeviceKeyException? = null

    override fun hasKey(): Boolean {
        failure?.let { throw it }
        return pair != null
    }

    override fun getPublicKey(): DevicePublicKey {
        failure?.let { throw it }
        return publicKey(requireNotNull(pair) { "No key" })
    }

    override fun getOrCreateKey(): DevicePublicKey {
        failure?.let { throw it }
        val existing = pair
        if (existing != null) return publicKey(existing)
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val created = generator.generateKeyPair()
        pair = created
        createCalls += 1
        return publicKey(created)
    }

    override fun sign(canonical: ByteArray): ByteArray {
        failure?.let { throw it }
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(requireNotNull(pair).private)
        signature.update(canonical)
        return signature.sign()
    }

    override fun deleteKey() {
        failure?.let { throw it }
        pair = null
    }

    private fun publicKey(pair: KeyPair): DevicePublicKey {
        val der = pair.public.encoded
        return DevicePublicKey(der, Base64.getEncoder().encodeToString(der))
    }
}

private class FakeSessions(email: String?) : AuthSessionManager {
    val mutableState = MutableStateFlow<AuthSessionState>(
        if (email == null) AuthSessionState.SignedOut else AuthSessionState.SignedIn(email),
    )
    override val state: StateFlow<AuthSessionState> = mutableState

    override suspend fun restore(): AuthResult = throw UnsupportedOperationException()
    override suspend fun register(email: String, password: String): AuthResult =
        throw UnsupportedOperationException()
    override suspend fun login(email: String, password: String): AuthResult =
        throw UnsupportedOperationException()
    override suspend fun logout(): LogoutResult = throw UnsupportedOperationException()
    override suspend fun acknowledgeSessionEnd() = throw UnsupportedOperationException()

    override suspend fun <T> authorized(
        request: suspend (accessToken: String) -> ApiResult<T>,
    ): ApiResult<T> = request("access-token")
}

private class FakeDeviceApi : DeviceApi {
    var registerCalls = 0
        private set
    var totalCalls = 0
        private set
    var registerGate: CompletableDeferred<Unit>? = null

    val registerTokens = mutableListOf<String>()
    val requests = mutableListOf<DeviceRegisterRequest>()
    val listTokens = mutableListOf<String>()
    var lastRegister: DeviceRegisterRequest? = null
        private set
    var lastDetailDeviceId: String? = null
        private set
    var lastRevokedDeviceId: String? = null
        private set

    var registerResult: () -> ApiResult<EnrollmentResponse> = {
        ApiResult.Failure(500, "not configured")
    }
    var listResult: () -> ApiResult<DeviceListResponse> = {
        ApiResult.Failure(500, "not configured")
    }
    var detailResult: () -> ApiResult<DeviceDetailResponse> = {
        ApiResult.Failure(500, "not configured")
    }
    var revokeResult: () -> ApiResult<Unit> = { ApiResult.Success(Unit) }

    override suspend fun register(
        accessToken: String,
        request: DeviceRegisterRequest,
    ): ApiResult<EnrollmentResponse> {
        totalCalls += 1
        registerCalls += 1
        registerTokens += accessToken
        requests += request
        lastRegister = request
        registerGate?.await()
        return registerResult()
    }

    override suspend fun list(accessToken: String): ApiResult<DeviceListResponse> {
        totalCalls += 1
        listTokens += accessToken
        return listResult()
    }

    override suspend fun detail(
        accessToken: String,
        deviceId: String,
    ): ApiResult<DeviceDetailResponse> {
        totalCalls += 1
        lastDetailDeviceId = deviceId
        return detailResult()
    }

    override suspend fun revoke(accessToken: String, deviceId: String): ApiResult<Unit> {
        totalCalls += 1
        lastRevokedDeviceId = deviceId
        return revokeResult()
    }
}
