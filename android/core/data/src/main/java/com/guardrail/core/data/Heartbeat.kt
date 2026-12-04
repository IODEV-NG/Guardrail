package com.guardrail.core.data

import com.guardrail.core.model.ProtectionState
import java.time.Instant
import java.util.Base64
import java.util.UUID

enum class HeartbeatProtectionClaim(val wireToken: String) {
    PROTECTED("protected"),
    DEGRADED("degraded"),
    UNVERIFIED("unverified"),
    DISABLED("disabled"),
}

enum class HeartbeatVpnState(val wireToken: String) {
    CONNECTED("connected"),
    DISCONNECTED("disconnected"),
    UNKNOWN("unknown"),
}

enum class HeartbeatNetworkState(val wireToken: String) {
    ONLINE("online"),
    OFFLINE("offline"),
}

/**
 * The exact nine-field signed heartbeat. UUIDs are canonicalised and the
 * timestamp must already be the wire form; nothing is rewritten at send time.
 */
data class HeartbeatPayload(
    val deviceId: String,
    val keyId: String,
    val sequence: Long,
    val timestamp: String,
    val protectionState: HeartbeatProtectionClaim,
    val vpnState: HeartbeatVpnState,
    val networkState: HeartbeatNetworkState,
    val policyVersion: Int,
) {
    init {
        require(canonicalUuid(deviceId) == deviceId) { "device_id must be canonical" }
        require(canonicalUuid(keyId) == keyId) { "key_id must be canonical" }
        require(sequence in 1..Long.MAX_VALUE) { "sequence must be positive" }
        require(policyVersion in 0..Int.MAX_VALUE) { "policy_version is out of range" }
        require(isCanonicalTimestamp(timestamp)) { "timestamp must be canonical UTC seconds" }
        require(protectionState != HeartbeatProtectionClaim.PROTECTED || policyVersion > 0) {
            "phase-one heartbeat cannot claim protected without an applied policy"
        }
    }

    val canonicalBytes: ByteArray
        get() = DeviceSignature.canonicalHeartbeat(
            deviceId = deviceId,
            keyId = keyId,
            sequence = sequence,
            timestamp = timestamp,
            protectionState = protectionState.wireToken,
            vpnState = vpnState.wireToken,
            networkState = networkState.wireToken,
            policyVersion = policyVersion,
        )

    companion object {
        fun create(
            deviceId: String,
            keyId: String,
            sequence: Long,
            timestamp: String,
            protectionState: HeartbeatProtectionClaim,
            vpnState: HeartbeatVpnState,
            networkState: HeartbeatNetworkState,
            policyVersion: Int,
        ): HeartbeatPayload = HeartbeatPayload(
            deviceId = canonicalUuid(deviceId) ?: throw IllegalArgumentException("invalid device_id"),
            keyId = canonicalUuid(keyId) ?: throw IllegalArgumentException("invalid key_id"),
            sequence = sequence,
            timestamp = timestamp,
            protectionState = protectionState,
            vpnState = vpnState,
            networkState = networkState,
            policyVersion = policyVersion,
        )

        fun canonicalUuid(value: String): String? = try {
            UUID.fromString(value).toString()
        } catch (exception: IllegalArgumentException) {
            null
        }

        fun isCanonicalTimestamp(value: String): Boolean {
            if (!TIMESTAMP.matches(value)) return false
            return try {
                Instant.parse(value).toString() == value
            } catch (exception: Exception) {
                false
            }
        }

        private val TIMESTAMP = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z""")
    }
}

data class SignedHeartbeat(
    val payload: HeartbeatPayload,
    val signature: String,
)

class HeartbeatSigningException(
    val failure: DeviceKeyFailure,
    cause: Throwable? = null,
) : Exception("heartbeat signing failed", cause)

class HeartbeatSigner(
    private val keyStore: DeviceKeyStore,
) {
    fun sign(payload: HeartbeatPayload): SignedHeartbeat {
        val signature = try {
            keyStore.sign(payload.canonicalBytes)
        } catch (exception: DeviceKeyException) {
            throw HeartbeatSigningException(exception.failure, exception)
        } catch (exception: Exception) {
            throw HeartbeatSigningException(DeviceKeyFailure.UNAVAILABLE, exception)
        }
        if (signature.size !in 8..MAX_SIGNATURE_BYTES) {
            throw HeartbeatSigningException(DeviceKeyFailure.INVALIDATED)
        }
        return SignedHeartbeat(
            payload = payload,
            signature = Base64.getEncoder().encodeToString(signature),
        )
    }

    private companion object {
        const val MAX_SIGNATURE_BYTES = 128
    }
}

/**
 * Local evidence supplied by the VPN service. It contains no server facts and
 * no policy claim beyond the phase-one version (which is always zero here).
 */
data class HeartbeatSignal(
    val localState: ProtectionState,
    val serviceActive: Boolean,
    val tunnelOwned: Boolean,
    val networkAvailable: Boolean,
    val policyVersion: Int = 0,
)

data class HeartbeatClaims(
    val protectionState: HeartbeatProtectionClaim,
    val vpnState: HeartbeatVpnState,
    val networkState: HeartbeatNetworkState,
    val policyVersion: Int,
)

/**
 * The only local-state to wire-state mapper. It cannot emit PROTECTED in this
 * phase, never sends OFFLINE_OR_UNREACHABLE, and always acknowledges policy 0.
 */
object HeartbeatClaimMapper {
    fun map(signal: HeartbeatSignal): HeartbeatClaims? {
        if (!signal.networkAvailable) return null
        if (signal.localState == ProtectionState.OFFLINE_OR_UNREACHABLE) return null

        val protection = when (signal.localState) {
            ProtectionState.PROTECTED -> HeartbeatProtectionClaim.UNVERIFIED
            ProtectionState.DEGRADED -> HeartbeatProtectionClaim.DEGRADED
            ProtectionState.UNVERIFIED -> HeartbeatProtectionClaim.UNVERIFIED
            ProtectionState.DISABLED -> HeartbeatProtectionClaim.DISABLED
            ProtectionState.OFFLINE_OR_UNREACHABLE -> return null
        }
        val vpn = when {
            protection == HeartbeatProtectionClaim.DISABLED ->
                HeartbeatVpnState.DISCONNECTED
            signal.tunnelOwned -> HeartbeatVpnState.CONNECTED
            else -> HeartbeatVpnState.UNKNOWN
        }
        return HeartbeatClaims(
            protectionState = protection,
            vpnState = vpn,
            networkState = HeartbeatNetworkState.ONLINE,
            policyVersion = 0,
        )
    }
}
