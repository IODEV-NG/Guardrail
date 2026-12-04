package com.guardrail.core.data

import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

enum class DeviceKeyFailure {
    MISSING,
    INVALIDATED,
    UNAVAILABLE,
}

class DeviceKeyException(
    val failure: DeviceKeyFailure,
    cause: Throwable? = null,
) : Exception(failure.name, cause)

class DeviceIdentityStorageException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

data class DevicePublicKey(
    val spkiDer: ByteArray,
    val base64: String,
)

/**
 * The private key exists only inside this store. Callers receive public bytes or
 * signatures, never private material.
 */
interface DeviceKeyStore {
    fun hasKey(): Boolean
    fun getPublicKey(): DevicePublicKey
    fun getOrCreateKey(): DevicePublicKey
    fun sign(canonical: ByteArray): ByteArray
    fun deleteKey()
}

enum class StoredDeviceStatus {
    ACTIVE,
    REVOKED,
}

/**
 * Local metadata only. The key pair itself stays in Android Keystore; the public
 * key is never stored here and the private key has no export path.
 */
data class StoredDeviceIdentity(
    val deviceId: String? = null,
    val keyId: String? = null,
    val enrolledAt: String? = null,
    val ownerHash: String,
    val status: StoredDeviceStatus? = null,
    val pending: Boolean = false,
    val pendingName: String? = null,
)

interface DeviceIdentityStore {
    fun read(): StoredDeviceIdentity?
    fun write(identity: StoredDeviceIdentity)
    fun clear()
}

object DeviceIdentityHash {
    fun owner(email: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(email.trim().lowercase().toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }
}

/**
 * The backend's ES256-DER contract is ECDSA P-256 with SHA-256 and a standard
 * base64 DER signature. It is not JOSE's raw `r || s` form.
 */
object DeviceSignature {
    const val CANONICAL_PREFIX = "guardrail-signature-v1"
    const val ALGORITHM = "ES256-DER"

    fun canonicalHeartbeat(
        deviceId: String,
        keyId: String,
        sequence: Long,
        timestamp: String,
        protectionState: String,
        vpnState: String,
        networkState: String,
        policyVersion: Int,
    ): ByteArray {
        if (sequence <= 0) throw IllegalArgumentException("sequence must be positive")
        if (policyVersion < 0) throw IllegalArgumentException("policy_version must not be negative")
        requireAscii(deviceId, keyId, timestamp, protectionState, vpnState, networkState)
        val payload = buildString {
            append(CANONICAL_PREFIX).append('\n')
            append("device_id=").append(deviceId).append('\n')
            append("key_id=").append(keyId).append('\n')
            append("sequence=").append(sequence).append('\n')
            append("timestamp=").append(timestamp).append('\n')
            append("protection_state=").append(protectionState).append('\n')
            append("vpn_state=").append(vpnState).append('\n')
            append("network_state=").append(networkState).append('\n')
            append("policy_version=").append(policyVersion)
        }
        return payload.toByteArray(Charsets.US_ASCII)
    }

    fun verify(spkiDer: ByteArray, canonical: ByteArray, signature: ByteArray): Boolean {
        return try {
            if (signature.size !in 70..72 || !isStrictDerSequence(signature)) return false
            val publicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(spkiDer)) as? ECPublicKey
                ?: return false
            if (publicKey.params.curve.field.fieldSize != 256) return false
            if (publicKey.params.order.bitLength() != 256) return false
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(canonical)
                verify(signature)
            }
        } catch (exception: Exception) {
            false
        }
    }

    /**
     * Reject non-DER or trailing data before the platform verifier sees it.
     * High-S signatures are accepted because the backend deliberately accepts
     * legitimate platform output without low-S normalisation.
     */
    private fun isStrictDerSequence(signature: ByteArray): Boolean {
        if (signature.size < 8 || signature[0] != 0x30.toByte()) return false
        if (signature[1].toInt() and 0xFF != signature.size - 2) return false
        if (signature[2] != 0x02.toByte()) return false
        val rLength = signature[3].toInt() and 0xFF
        if (rLength == 0 || 5 + rLength >= signature.size) return false
        if (signature[4 + rLength] != 0x02.toByte()) return false
        val sLength = signature[5 + rLength].toInt() and 0xFF
        return sLength != 0 && 6 + rLength + sLength == signature.size
    }

    private fun requireAscii(vararg values: String) {
        for (value in values) {
            if (value.any { it.code > 0x7F }) {
                throw IllegalArgumentException("canonical values must be ASCII")
            }
        }
    }
}
