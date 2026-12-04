package com.guardrail.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.guardrail.core.data.SessionStorageException
import com.guardrail.core.data.SessionStore
import com.guardrail.core.data.StoredSession
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the refresh token and locally known account email in one AES-256-GCM
 * ciphertext. The key is generated in Android Keystore with
 * `setUserAuthenticationRequired(false)` so session renewal can happen without a
 * biometric prompt; the private key material is never exportable.
 *
 * A read failure (key invalidated, key missing, corrupt ciphertext) is surfaced,
 * never converted into an empty session. The repository then clears local
 * credential material and requires sign-in instead of silently enrolling a new
 * session.
 *
 * Android backup and device transfer are disabled at the application level, and
 * the extraction rules exclude all SharedPreferences. This class intentionally
 * uses a single atomic preference write rather than a multi-entry DataStore.
 */
class AndroidKeystoreSessionStore(
    context: Context,
) : SessionStore {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    override fun readSession(): StoredSession? {
        val encoded = preferences.getString(KEY_CIPHERTEXT, null) ?: return null
        return try {
            val sealed = Base64.decode(encoded, Base64.NO_WRAP)
            if (sealed.size <= IV_BYTES || sealed.size > MAX_CIPHERTEXT_BYTES) {
                throw SessionStorageException("Stored session has an invalid size.")
            }
            val iv = sealed.copyOfRange(0, IV_BYTES)
            val ciphertext = sealed.copyOfRange(IV_BYTES, sealed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                existingKey() ?: throw SessionStorageException("Session key is unavailable."),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(AAD)
            decodePayload(cipher.doFinal(ciphertext))
        } catch (exception: SessionStorageException) {
            throw exception
        } catch (exception: Exception) {
            throw SessionStorageException("Stored session could not be decrypted.", exception)
        }
    }

    override fun saveSession(session: StoredSession) {
        if (session.email.isBlank() || session.refreshToken.isBlank()) {
            throw SessionStorageException("Refusing to store an incomplete session.")
        }
        val payload = encodePayload(session)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, orCreateKey())
            cipher.updateAAD(AAD)
            val ciphertext = cipher.doFinal(payload)
            val sealed = ByteBuffer.allocate(cipher.iv.size + ciphertext.size)
                .put(cipher.iv)
                .put(ciphertext)
                .array()
            val encoded = Base64.encodeToString(sealed, Base64.NO_WRAP)
            if (!preferences.edit().putString(KEY_CIPHERTEXT, encoded).commit()) {
                throw SessionStorageException("Session could not be written atomically.")
            }
        } catch (exception: SessionStorageException) {
            throw exception
        } catch (exception: Exception) {
            throw SessionStorageException("Session could not be encrypted.", exception)
        } finally {
            payload.fill(0)
        }
    }

    override fun clearSession() {
        val removed = preferences.edit().remove(KEY_CIPHERTEXT).commit()
        // Remove the wrapping key as well: this invalidates any ciphertext copied
        // before logout and makes a later save generate a fresh key.
        try {
            keyStore().deleteEntry(KEY_ALIAS)
        } catch (exception: Exception) {
            // The ciphertext is already gone. A leftover key cannot decrypt the
            // removed blob and is harmless; failing the clear would be worse.
        }
        if (!removed) {
            throw SessionStorageException("Session ciphertext could not be removed.")
        }
    }

    private fun encodePayload(session: StoredSession): ByteArray {
        val email = session.email.toByteArray(Charsets.UTF_8)
        val refresh = session.refreshToken.toByteArray(Charsets.UTF_8)
        if (email.size > MAX_FIELD_BYTES || refresh.size > MAX_FIELD_BYTES) {
            throw SessionStorageException("Session fields are too large.")
        }
        return ByteBuffer.allocate(1 + 4 + email.size + 4 + refresh.size)
            .put(PAYLOAD_VERSION)
            .putInt(email.size)
            .put(email)
            .putInt(refresh.size)
            .put(refresh)
            .array()
            .also {
                email.fill(0)
                refresh.fill(0)
            }
    }

    private fun decodePayload(payload: ByteArray): StoredSession {
        try {
            val buffer = ByteBuffer.wrap(payload)
            if (buffer.get() != PAYLOAD_VERSION) {
                throw SessionStorageException("Unsupported session payload version.")
            }
            val emailBytes = ByteArray(buffer.int.also { requireFieldSize(it) })
            buffer.get(emailBytes)
            val refreshBytes = ByteArray(buffer.int.also { requireFieldSize(it) })
            buffer.get(refreshBytes)
            if (buffer.hasRemaining()) {
                throw SessionStorageException("Session payload has trailing data.")
            }
            return StoredSession(
                email = emailBytes.toString(Charsets.UTF_8),
                refreshToken = refreshBytes.toString(Charsets.UTF_8),
            ).also {
                emailBytes.fill(0)
                refreshBytes.fill(0)
            }
        } catch (exception: SessionStorageException) {
            throw exception
        } catch (exception: BufferUnderflowException) {
            throw SessionStorageException("Session payload is truncated.", exception)
        } catch (exception: Exception) {
            throw SessionStorageException("Session payload is invalid.", exception)
        } finally {
            payload.fill(0)
        }
    }

    private fun requireFieldSize(size: Int) {
        if (size <= 0 || size > MAX_FIELD_BYTES) {
            throw SessionStorageException("Session field has an invalid size.")
        }
    }

    private fun orCreateKey(): SecretKey {
        existingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    private fun existingKey(): SecretKey? {
        val key = keyStore().getKey(KEY_ALIAS, null)
        return key as? SecretKey
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
        load(null)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "guardrail.session.refresh.v1"
        const val PREFERENCES_NAME = "guardrail.session"
        const val KEY_CIPHERTEXT = "session.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val IV_BYTES = 12
        const val MAX_CIPHERTEXT_BYTES = 16 * 1024
        const val MAX_FIELD_BYTES = 4096
        const val PAYLOAD_VERSION = 1.toByte()
        val AAD = "guardrail-session-v1".toByteArray(Charsets.UTF_8)
    }
}
