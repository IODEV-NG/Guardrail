package com.guardrail.core.data

import com.guardrail.core.model.DeviceStatus
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Opt-in contract test against a real local backend. It creates throwaway
 * accounts and devices, and never runs unless GUARDRAIL_TEST_API_URL is set.
 */
class DeviceBackendIntegrationTest {

    private val baseUrl: String? = System.getenv("GUARDRAIL_TEST_API_URL")
    private val password = "integration-pass-123"

    @Before
    fun requireBackend() {
        assumeTrue(
            "Set GUARDRAIL_TEST_API_URL to run backend integration tests.",
            !baseUrl.isNullOrBlank(),
        )
    }

    @Test
    fun enrollListDetailRestartRevokeAndExplicitReenroll() = runBlocking {
        val email = "m3-${System.nanoTime()}@example.test"
        val auth = auth()
        assertTrue(auth.register(email, password) is AuthResult.Success)
        assertTrue(auth.login(email, password) is AuthResult.Success)

        val keyStore = JvmDeviceKeyStore()
        val identities = IntegrationIdentityStore()
        val repository = deviceRepository(auth, keyStore, identities)

        val enrolled = repository.enroll("M3 Integration Phone") as DeviceResult.Success
        assertEquals("M3 Integration Phone", enrolled.value.deviceName)
        assertEquals(1, keyStore.createCalls)
        assertTrue(identities.read()!!.deviceId != null)
        assertEquals(StoredDeviceStatus.ACTIVE, identities.read()!!.status)

        val list = repository.listDevices() as DeviceResult.Success
        val current = list.value.firstOrNull { it.id == enrolled.value.deviceId }
        assertNotNull("Enrolled device must appear in the account device list", current)
        assertEquals(DeviceStatus.ACTIVE, current!!.status)
        assertTrue(current.isCurrent)

        val detail = repository.deviceDetail(enrolled.value.deviceId) as DeviceResult.Success
        assertEquals(enrolled.value.deviceId, detail.value.id)
        assertTrue(detail.value.policyVersion != null)

        // Restart with the same metadata and key. Re-registering is a no-op.
        val restarted = deviceRepository(auth, keyStore, identities)
        assertTrue(restarted.restore() is DeviceResult.Success)
        val state = restarted.enrollment.value as DeviceEnrollmentState.Enrolled
        assertEquals(enrolled.value.deviceId, state.device.deviceId)
        assertTrue(restarted.enroll("M3 Integration Phone") is DeviceResult.Success)
        assertEquals(1, keyStore.createCalls)

        assertTrue(repository.revokeDevice(enrolled.value.deviceId) is DeviceResult.Success)
        assertEquals(
            DeviceEnrollmentState.Revoked(enrolled.value.deviceId),
            repository.enrollment.value,
        )
        val revokedList = repository.listDevices() as DeviceResult.Success
        assertEquals(
            DeviceStatus.REVOKED,
            revokedList.value.first { it.id == enrolled.value.deviceId }.status,
        )

        assertTrue(repository.reenroll() is DeviceResult.Success)
        assertFalse(keyStore.hasKey())
        assertNull(identities.read())
        assertEquals(DeviceEnrollmentState.NotEnrolled, repository.enrollment.value)
    }

    @Test
    fun theSameKeyCannotRegisterToASecondAccount() = runBlocking {
        val firstEmail = "m3-a-${System.nanoTime()}@example.test"
        val secondEmail = "m3-b-${System.nanoTime()}@example.test"
        val firstAuth = auth()
        val secondAuth = auth()
        assertTrue(firstAuth.register(firstEmail, password) is AuthResult.Success)
        assertTrue(secondAuth.register(secondEmail, password) is AuthResult.Success)
        assertTrue(firstAuth.login(firstEmail, password) is AuthResult.Success)
        assertTrue(secondAuth.login(secondEmail, password) is AuthResult.Success)

        val keyStore = JvmDeviceKeyStore()
        val first = deviceRepository(firstAuth, keyStore, IntegrationIdentityStore())
        assertTrue(first.enroll("First account phone") is DeviceResult.Success)

        val second = deviceRepository(secondAuth, keyStore, IntegrationIdentityStore())
        val result = second.enroll("Second account phone") as DeviceResult.Failure
        assertEquals(DeviceFailureKind.KEY_CONFLICT, result.failure.kind)
        assertEquals(1, keyStore.createCalls)
        assertNull(second.currentDeviceId)
    }

    private fun auth(): AuthSessionRepository = AuthSessionRepository(
        api = HttpAuthApi(baseUrl!!, allowCleartext = true),
        store = InMemorySessionStore(),
        clock = Clock.systemUTC(),
    )

    private fun deviceRepository(
        auth: AuthSessionManager,
        keyStore: DeviceKeyStore,
        identities: DeviceIdentityStore,
    ): DeviceIdentityRepository = DeviceIdentityRepository(
        api = HttpDeviceApi(baseUrl!!, allowCleartext = true),
        keyStore = keyStore,
        identityStore = identities,
        sessions = auth,
        platform = "android",
        osVersion = "integration",
        appVersion = "0.1.0",
    )
}

private class IntegrationIdentityStore : DeviceIdentityStore {
    private var identity: StoredDeviceIdentity? = null

    override fun read(): StoredDeviceIdentity? = identity
    override fun write(identity: StoredDeviceIdentity) {
        this.identity = identity
    }

    override fun clear() {
        identity = null
    }
}

private class JvmDeviceKeyStore : DeviceKeyStore {
    private var pair: KeyPair? = null
    var createCalls = 0
        private set

    override fun hasKey(): Boolean = pair != null

    override fun getPublicKey(): DevicePublicKey = publicKey(requireNotNull(pair))

    override fun getOrCreateKey(): DevicePublicKey {
        val existing = pair ?: generate().also {
            pair = it
            createCalls += 1
        }
        return publicKey(existing)
    }

    override fun sign(canonical: ByteArray): ByteArray {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(requireNotNull(pair).private)
        signature.update(canonical)
        return signature.sign()
    }

    override fun deleteKey() {
        pair = null
    }

    private fun generate(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        return generator.generateKeyPair()
    }

    private fun publicKey(pair: KeyPair): DevicePublicKey {
        val der = pair.public.encoded
        return DevicePublicKey(der, Base64.getEncoder().encodeToString(der))
    }
}
