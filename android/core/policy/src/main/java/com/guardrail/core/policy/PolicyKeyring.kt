package com.guardrail.core.policy

import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The public keyring the app ships (PO-03). It is parsed once, strictly, and
 * holds public keys only. Production swaps this file for the production
 * keyring; the verifier code does not change.
 */
class PolicyKeyring private constructor(private val keys: Map<String, Entry>) {
    data class Entry(
        val keyId: String,
        val publicKey: PublicKey,
        val notBefore: Long,
        val notAfter: Long,
        val status: String,
    )

    fun entry(keyId: String): Entry? = keys[keyId]

    val keyIds: Set<String> get() = keys.keys

    companion object {
        const val MAX_KEYRING_BYTES = 16 * 1024
        private val ENTRY_KEYS = setOf(
            "key_id",
            "algorithm",
            "public_key_spki_der_base64",
            "not_before",
            "not_after",
            "status",
        )

        fun parse(bytes: ByteArray): PolicyKeyring {
            ensure(bytes.size <= MAX_KEYRING_BYTES, "keyring_size")
            val document = try {
                StrictJson.parse(bytes)
            } catch (_: JsonRejected) {
                throw PolicyRejected("keyring_json")
            }
            val root = document.obj("keyring_shape").exactKeys(setOf("schema_version", "keys"), "keyring_shape")
            ensure((root["schema_version"] as? Json.Num)?.value == 1L, "keyring_version")
            val list = root.arr("keys", "keyring_size")
            ensure(list.size in 1..8, "keyring_size")
            val result = LinkedHashMap<String, Entry>()
            val encodedKeys = HashSet<String>()
            var current = 0
            var next = 0
            for (item in list) {
                val entry = item.obj("keyring_shape").exactKeys(ENTRY_KEYS, "keyring_shape")
                val keyId = entry.str("key_id", "keyring_key_id", 64)
                ensure(PolicyFormat.isKeyId(keyId), "keyring_key_id")
                ensure(keyId !in result, "keyring_duplicate_id")
                ensure(entry.str("algorithm", "keyring_algorithm") == PolicyFormat.SIGNATURE_ALGORITHM, "keyring_algorithm")
                val status = entry.str("status", "keyring_status")
                ensure(status == "current" || status == "next", "keyring_status")
                if (status == "current") current++ else next++
                val encoded = entry.str("public_key_spki_der_base64", "keyring_key", 512)
                val spki = decodeBase64Strict(encoded) ?: throw PolicyRejected("keyring_key")
                val publicKey = p256PublicKey(spki) ?: throw PolicyRejected("keyring_key")
                ensure(encodedKeys.add(encoded), "keyring_duplicate_key")
                val notBefore = PolicyFormat.parseTimestamp(entry.str("not_before", "keyring_window", 20))
                    ?: throw PolicyRejected("keyring_window")
                val notAfter = PolicyFormat.parseTimestamp(entry.str("not_after", "keyring_window", 20))
                    ?: throw PolicyRejected("keyring_window")
                ensure(notBefore < notAfter, "keyring_window")
                result[keyId] = Entry(keyId, publicKey, notBefore, notAfter, status)
            }
            ensure(current == 1 && next <= 1, "keyring_status")
            return PolicyKeyring(result)
        }

        /** Standard, padded base64 that re-encodes to the same text. */
        internal fun decodeBase64Strict(text: String): ByteArray? {
            val decoded = try {
                Base64.getDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return if (Base64.getEncoder().encodeToString(decoded) == text) decoded else null
        }

        private val P256: ECParameterSpec by lazy {
            AlgorithmParameters.getInstance("EC").run {
                init(ECGenParameterSpec("secp256r1"))
                getParameterSpec(ECParameterSpec::class.java)
            }
        }

        private fun p256PublicKey(spki: ByteArray): PublicKey? = try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki))
            val params = (key as? ECPublicKey)?.params
            if (params != null && params.curve == P256.curve && params.generator == P256.generator &&
                params.order == P256.order && params.cofactor == P256.cofactor
            ) {
                key
            } else {
                null
            }
        } catch (_: GeneralSecurityException) {
            null
        }

        internal fun verify(publicKey: PublicKey, signature: ByteArray, message: ByteArray): Boolean = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(message)
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}
