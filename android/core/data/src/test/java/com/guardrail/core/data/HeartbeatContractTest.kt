package com.guardrail.core.data

import com.guardrail.core.model.ProtectionState
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatContractTest {

    private val deviceId = "6f1c1f2e-5f4a-4c1e-9d3a-0f4b7c2a9e11"
    private val keyId = "0b9d2c77-3f0e-4a51-8c2d-6a1f5e9b7c34"

    @Test
    fun `golden vector matches the backend canonical bytes exactly`() {
        val payload = HeartbeatPayload.create(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 4211,
            timestamp = "2026-01-01T12:00:00Z",
            protectionState = HeartbeatProtectionClaim.PROTECTED,
            vpnState = HeartbeatVpnState.CONNECTED,
            networkState = HeartbeatNetworkState.ONLINE,
            policyVersion = 7,
        )
        val expected = (
            "guardrail-signature-v1\n" +
                "device_id=$deviceId\n" +
                "key_id=$keyId\n" +
                "sequence=4211\n" +
                "timestamp=2026-01-01T12:00:00Z\n" +
                "protection_state=protected\n" +
                "vpn_state=connected\n" +
                "network_state=online\n" +
                "policy_version=7"
            ).toByteArray(Charsets.US_ASCII)

        assertEquals(expected.toString(Charsets.US_ASCII), payload.canonicalBytes.toString(Charsets.US_ASCII))
        assertFalse(payload.canonicalBytes.toString(Charsets.US_ASCII).endsWith("\n"))
    }

    @Test
    fun `UUIDs are normalised before signing`() {
        val payload = HeartbeatPayload.create(
            deviceId = deviceId.uppercase(),
            keyId = keyId.uppercase(),
            sequence = 1,
            timestamp = "2026-01-01T12:00:00Z",
            protectionState = HeartbeatProtectionClaim.DEGRADED,
            vpnState = HeartbeatVpnState.CONNECTED,
            networkState = HeartbeatNetworkState.ONLINE,
            policyVersion = 0,
        )

        assertEquals(deviceId, payload.deviceId)
        assertEquals(keyId, payload.keyId)
        assertTrue(payload.canonicalBytes.toString(Charsets.US_ASCII).contains("device_id=$deviceId\n"))
    }

    @Test
    fun `timestamp sequence and policy values are strict`() {
        val valid = { timestamp: String, sequence: Long, policy: Int ->
            HeartbeatPayload.create(
                deviceId = deviceId,
                keyId = keyId,
                sequence = sequence,
                timestamp = timestamp,
                protectionState = HeartbeatProtectionClaim.DEGRADED,
                vpnState = HeartbeatVpnState.CONNECTED,
                networkState = HeartbeatNetworkState.ONLINE,
                policyVersion = policy,
            )
        }

        assertRejected { valid("2026-01-01T12:00:00+00:00", 1, 0) }
        assertRejected { valid("2026-01-01T12:00:00.000Z", 1, 0) }
        assertRejected { valid("2026-01-01T12:00:00z", 1, 0) }
        assertRejected { valid("2026-01-01T12:00:00Z", 0, 0) }
        assertRejected { valid("2026-01-01T12:00:00Z", -1, 0) }
        assertRejected { valid("2026-01-01T12:00:00Z", 1, -1) }
    }

    @Test
    fun `phase one cannot claim protected at policy zero`() {
        assertRejected {
            HeartbeatPayload.create(
                deviceId = deviceId,
                keyId = keyId,
                sequence = 1,
                timestamp = "2026-01-01T12:00:00Z",
                protectionState = HeartbeatProtectionClaim.PROTECTED,
                vpnState = HeartbeatVpnState.CONNECTED,
                networkState = HeartbeatNetworkState.ONLINE,
                policyVersion = 0,
            )
        }
    }

    @Test
    fun `signing emits standard base64 DER that verifies`() {
        val keyStore = SoftwareHeartbeatKeyStore()
        val payload = HeartbeatPayload.create(
            deviceId = deviceId,
            keyId = keyId,
            sequence = 1,
            timestamp = "2026-01-01T12:00:00Z",
            protectionState = HeartbeatProtectionClaim.DEGRADED,
            vpnState = HeartbeatVpnState.CONNECTED,
            networkState = HeartbeatNetworkState.ONLINE,
            policyVersion = 0,
        )
        val signed = HeartbeatSigner(keyStore).sign(payload)
        val der = Base64.getDecoder().decode(signed.signature)

        assertTrue(der.size in 70..72)
        assertTrue(DeviceSignature.verify(keyStore.public.spkiDer, payload.canonicalBytes, der))
        assertFalse(
            DeviceSignature.verify(
                keyStore.public.spkiDer,
                payload.canonicalBytes + ' '.code.toByte(),
                der,
            ),
        )
    }

    @Test
    fun `claim mapping preserves local state and never sends offline`() {
        val passThrough = HeartbeatClaimMapper.map(
            HeartbeatSignal(
                localState = ProtectionState.DEGRADED,
                serviceActive = true,
                tunnelOwned = true,
                networkAvailable = true,
            ),
        )
        assertEquals(HeartbeatProtectionClaim.DEGRADED, passThrough?.protectionState)
        assertEquals(HeartbeatVpnState.CONNECTED, passThrough?.vpnState)
        assertEquals(0, passThrough?.policyVersion)

        val protectedWithoutPolicy = HeartbeatClaimMapper.map(
            HeartbeatSignal(
                localState = ProtectionState.PROTECTED,
                serviceActive = true,
                tunnelOwned = true,
                networkAvailable = true,
            ),
        )
        assertEquals(HeartbeatProtectionClaim.UNVERIFIED, protectedWithoutPolicy?.protectionState)

        assertNull(
            HeartbeatClaimMapper.map(
                HeartbeatSignal(
                    localState = ProtectionState.OFFLINE_OR_UNREACHABLE,
                    serviceActive = true,
                    tunnelOwned = true,
                    networkAvailable = true,
                ),
            ),
        )
        assertNull(
            HeartbeatClaimMapper.map(
                HeartbeatSignal(
                    localState = ProtectionState.DEGRADED,
                    serviceActive = true,
                    tunnelOwned = true,
                    networkAvailable = false,
                ),
            ),
        )
    }

    @Test
    fun `cadence and retry remain within the approved bounds`() {
        val timing = HeartbeatTiming()
        repeat(100) {
            val delay = timing.cadenceDelay(kotlin.random.Random(it))
            assertTrue(delay in 300_000L..330_000L)
        }
        assertEquals(30_000L, timing.retryDelay(0, null))
        assertEquals(60_000L, timing.retryDelay(1, null))
        assertEquals(240_000L, timing.retryDelay(99, null))
        assertEquals(60_000L, timing.retryDelay(0, 60))
        assertTrue(timing.retryDelay(0, 99_999) <= 3_600_000L)
    }

    private fun assertRejected(block: () -> Unit) {
        var rejected = false
        try {
            block()
        } catch (exception: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("expected rejection", rejected)
    }
}

internal class SoftwareHeartbeatKeyStore : DeviceKeyStore {
    private val pair: KeyPair
    val public: DevicePublicKey
    var failure: DeviceKeyException? = null

    init {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        pair = generator.generateKeyPair()
        val der = pair.public.encoded
        public = DevicePublicKey(der, Base64.getEncoder().encodeToString(der))
    }

    override fun hasKey(): Boolean = true
    override fun getPublicKey(): DevicePublicKey = public
    override fun getOrCreateKey(): DevicePublicKey = public

    override fun sign(canonical: ByteArray): ByteArray {
        failure?.let { throw it }
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(canonical)
            sign()
        }
    }

    override fun deleteKey() = Unit
}

internal class TestClock(private val now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}
