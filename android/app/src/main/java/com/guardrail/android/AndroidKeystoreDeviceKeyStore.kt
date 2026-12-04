package com.guardrail.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import com.guardrail.core.data.DeviceKeyException
import com.guardrail.core.data.DeviceKeyFailure
import com.guardrail.core.data.DeviceKeyStore
import com.guardrail.core.data.DevicePublicKey
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * Non-exportable P-256 identity in Android Keystore.
 *
 * The private key has no export path. Only the SPKI DER public key and DER ECDSA
 * signatures leave this class. A missing or invalidated key is surfaced; this
 * class never silently generates a replacement identity.
 */
class AndroidKeystoreDeviceKeyStore : DeviceKeyStore {

    override fun hasKey(): Boolean = try {
        keyStore().containsAlias(KEY_ALIAS)
    } catch (exception: Exception) {
        throw DeviceKeyException(DeviceKeyFailure.UNAVAILABLE, exception)
    }

    override fun getPublicKey(): DevicePublicKey = try {
        val entry = privateKeyEntry() ?: throw DeviceKeyException(DeviceKeyFailure.MISSING)
        publicKey(entry)
    } catch (exception: DeviceKeyException) {
        throw exception
    } catch (exception: KeyPermanentlyInvalidatedException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: UnrecoverableKeyException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: GeneralSecurityException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: Exception) {
        throw DeviceKeyException(DeviceKeyFailure.UNAVAILABLE, exception)
    }

    override fun getOrCreateKey(): DevicePublicKey = try {
        val store = keyStore()
        if (!store.containsAlias(KEY_ALIAS)) {
            generateKey()
        }
        val entry = privateKeyEntry() ?: throw DeviceKeyException(DeviceKeyFailure.MISSING)
        publicKey(entry)
    } catch (exception: DeviceKeyException) {
        throw exception
    } catch (exception: KeyPermanentlyInvalidatedException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: UnrecoverableKeyException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: GeneralSecurityException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: Exception) {
        throw DeviceKeyException(DeviceKeyFailure.UNAVAILABLE, exception)
    }

    override fun sign(canonical: ByteArray): ByteArray = try {
        val entry = privateKeyEntry() ?: throw DeviceKeyException(DeviceKeyFailure.MISSING)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(entry.privateKey)
        signer.update(canonical)
        signer.sign()
    } catch (exception: DeviceKeyException) {
        throw exception
    } catch (exception: KeyPermanentlyInvalidatedException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: UnrecoverableKeyException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: GeneralSecurityException) {
        throw DeviceKeyException(DeviceKeyFailure.INVALIDATED, exception)
    } catch (exception: Exception) {
        throw DeviceKeyException(DeviceKeyFailure.UNAVAILABLE, exception)
    }

    override fun deleteKey() {
        try {
            val store = keyStore()
            if (store.containsAlias(KEY_ALIAS)) {
                store.deleteEntry(KEY_ALIAS)
            }
        } catch (exception: Exception) {
            throw DeviceKeyException(DeviceKeyFailure.UNAVAILABLE, exception)
        }
    }

    private fun generateKey() {
        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE,
        )
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        generator.generateKeyPair()
    }

    private fun privateKeyEntry(): KeyStore.PrivateKeyEntry? {
        val store = keyStore()
        if (!store.containsAlias(KEY_ALIAS)) return null
        return store.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
    }

    private fun publicKey(entry: KeyStore.PrivateKeyEntry): DevicePublicKey {
        val publicKey = entry.certificate.publicKey
        if (publicKey !is ECPublicKey) {
            throw DeviceKeyException(DeviceKeyFailure.INVALIDATED)
        }
        if (publicKey.params.curve.field.fieldSize != 256 ||
            publicKey.params.order.bitLength() != 256
        ) {
            throw DeviceKeyException(DeviceKeyFailure.INVALIDATED)
        }
        val spki = publicKey.encoded ?: throw DeviceKeyException(DeviceKeyFailure.INVALIDATED)
        if (spki.size != P256_SPKI_BYTES) {
            throw DeviceKeyException(DeviceKeyFailure.INVALIDATED)
        }
        return DevicePublicKey(
            spkiDer = spki,
            base64 = Base64.encodeToString(spki, Base64.NO_WRAP),
        )
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
        load(null)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "guardrail.device.identity.v1"
        const val P256_SPKI_BYTES = 91
    }
}
