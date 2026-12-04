package com.guardrail.android

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.guardrail.core.data.DeviceKeyException
import com.guardrail.core.data.DeviceKeyFailure
import com.guardrail.core.data.DeviceSignature
import com.guardrail.core.data.SequenceFailure
import com.guardrail.core.data.SequenceReservation
import com.guardrail.core.data.StoredDeviceIdentity
import com.guardrail.core.data.StoredDeviceStatus
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreDeviceKeyStoreTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var store: AndroidKeystoreDeviceKeyStore

    @Before
    fun clean() {
        deleteAlias()
        store = AndroidKeystoreDeviceKeyStore()
    }

    @After
    fun tearDown() {
        deleteAlias()
    }

    @Test
    fun createsNonExportableP256KeyWith91ByteSpki() {
        val publicKey = store.getOrCreateKey()

        assertEquals(91, publicKey.spkiDer.size)
        assertEquals(0x30, publicKey.spkiDer[0].toInt() and 0xFF)
        assertArrayEquals(
            publicKey.spkiDer,
            android.util.Base64.decode(publicKey.base64, android.util.Base64.NO_WRAP),
        )

        val keyStore = keyStore()
        val privateKey = keyStore.getKey(ALIAS, null) as PrivateKey
        // Keystore private material has no export encoding.
        assertNull(privateKey.encoded)

        val parsed = java.security.KeyFactory.getInstance("EC").generatePublic(
            java.security.spec.X509EncodedKeySpec(publicKey.spkiDer),
        ) as java.security.interfaces.ECPublicKey
        assertEquals(256, parsed.params.curve.field.fieldSize)
        assertEquals(256, parsed.params.order.bitLength())
    }

    @Test
    fun signsTheCanonicalVectorWithBackendCompatibleDer() {
        val publicKey = store.getOrCreateKey()
        val canonical = DeviceSignature.canonicalHeartbeat(
            deviceId = "11111111-1111-4111-8111-111111111111",
            keyId = "22222222-2222-4222-8222-222222222222",
            sequence = 1,
            timestamp = "2026-11-17T10:15:30Z",
            protectionState = "protected",
            vpnState = "connected",
            networkState = "online",
            policyVersion = 2,
        )

        val signature = store.sign(canonical)

        assertTrue("DER signature was ${signature.size} bytes", signature.size in 70..72)
        assertTrue(DeviceSignature.verify(publicKey.spkiDer, canonical, signature))
        assertFalse(
            DeviceSignature.verify(
                publicKey.spkiDer,
                canonical + '\n'.code.toByte(),
                signature,
            ),
        )
    }

    @Test
    fun reusesTheSameKeyAcrossInstancesAndDeletesOnlyOnRequest() {
        val first = store.getOrCreateKey()
        val second = AndroidKeystoreDeviceKeyStore().getOrCreateKey()

        assertArrayEquals(first.spkiDer, second.spkiDer)

        store.deleteKey()
        assertFalse(store.hasKey())
        val third = store.getOrCreateKey()
        assertNotEquals(first.base64, third.base64)
    }

    @Test
    fun missingKeyIsReportedAndNeverGeneratedImplicitlyByRead() {
        assertFalse(store.hasKey())
        val failure = try {
            store.getPublicKey()
            null
        } catch (exception: DeviceKeyException) {
            exception.failure
        }

        assertEquals(DeviceKeyFailure.MISSING, failure)
        assertFalse(store.hasKey())
    }

    @Test
    fun wrongCurveAliasIsClassifiedInvalidatedAndNotReplaced() {
        val generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
        generator.initialize(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_SIGN or
                    android.security.keystore.KeyProperties.PURPOSE_VERIFY,
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp384r1"))
                .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                .build(),
        )
        generator.generateKeyPair()
        val before = (keyStore().getCertificate(ALIAS).publicKey as java.security.interfaces.ECPublicKey)

        val failure = try {
            store.getOrCreateKey()
            null
        } catch (exception: DeviceKeyException) {
            exception.failure
        }

        assertEquals(DeviceKeyFailure.INVALIDATED, failure)
        val after = keyStore().getCertificate(ALIAS).publicKey as java.security.interfaces.ECPublicKey
        assertEquals(384, after.params.curve.field.fieldSize)
        assertArrayEquals(before.encoded, after.encoded)
    }

    @Test
    fun metadataStorePersistsNoAccountAddressOrKeyMaterial() {
        val preferences = SharedPreferencesDeviceIdentityStore(context)
        preferences.clear()
        val email = "device-${System.nanoTime()}@example.test"
        val identity = StoredDeviceIdentity(
            deviceId = "11111111-1111-4111-8111-111111111111",
            keyId = "22222222-2222-4222-8222-222222222222",
            enrolledAt = "2026-11-17T10:15:30Z",
            ownerHash = com.guardrail.core.data.DeviceIdentityHash.owner(email),
            status = StoredDeviceStatus.ACTIVE,
            pending = false,
            pendingName = "Test phone",
        )
        preferences.write(identity)

        assertEquals(identity, SharedPreferencesDeviceIdentityStore(context).read())
        val xml = File(
            context.applicationContext.applicationInfo.dataDir,
            "shared_prefs/guardrail.device.identity.xml",
        ).readText()
        assertFalse(xml.contains(email))
        assertFalse(xml.contains("BEGIN"))
        preferences.clear()
        assertNull(SharedPreferencesDeviceIdentityStore(context).read())
    }

    @Test
    fun sequenceSurvivesStoreInstancesAndFailsClosedWhenCorrupt() {
        SharedPreferencesDeviceIdentityStore(context).clear()
        val first = SharedPreferencesDeviceIdentityStore(context)
        val deviceId = "11111111-1111-4111-8111-111111111111"
        assertTrue(first.initialize(deviceId))
        assertEquals(SequenceReservation.Reserved(1), first.reserveNext(deviceId))
        assertEquals(SequenceReservation.Reserved(2), first.reserveNext(deviceId))

        val restarted = SharedPreferencesDeviceIdentityStore(context)
        assertEquals(SequenceReservation.Reserved(3), restarted.reserveNext(deviceId))
        assertTrue(
            restarted.acknowledge(
                deviceId = deviceId,
                sequence = 2,
                serverTimestamp = "2026-01-01T12:00:01Z",
                serverState = "DEGRADED",
                duplicate = false,
            ),
        )
        val checkIn = SharedPreferencesDeviceIdentityStore(context).readCheckIn(deviceId)!!
        assertEquals(2L, checkIn.acceptedSequence)
        assertEquals("2026-01-01T12:00:01Z", checkIn.lastSuccessfulAt)

        context.getSharedPreferences("guardrail.device.identity", Context.MODE_PRIVATE)
            .edit()
            .putInt("heartbeat_sequence_format", 99)
            .commit()
        assertEquals(
            SequenceReservation.Failure(SequenceFailure.CORRUPT),
            SharedPreferencesDeviceIdentityStore(context).reserveNext(deviceId),
        )
        SharedPreferencesDeviceIdentityStore(context).clear()
    }

    @Test
    fun clearingIdentityAlsoClearsTheSequence() {
        val store = SharedPreferencesDeviceIdentityStore(context)
        store.clear()
        store.write(
            StoredDeviceIdentity(
                deviceId = "11111111-1111-4111-8111-111111111111",
                keyId = "22222222-2222-4222-8222-222222222222",
                enrolledAt = "2026-11-17T10:15:30Z",
                ownerHash = com.guardrail.core.data.DeviceIdentityHash.owner("person@example.test"),
                status = StoredDeviceStatus.ACTIVE,
            ),
        )
        assertTrue(store.initialize("11111111-1111-4111-8111-111111111111"))
        assertEquals(
            SequenceReservation.Reserved(1),
            store.reserveNext("11111111-1111-4111-8111-111111111111"),
        )

        store.clear()

        assertEquals(
            SequenceReservation.Failure(SequenceFailure.NOT_INITIALIZED),
            SharedPreferencesDeviceIdentityStore(context)
                .reserveNext("11111111-1111-4111-8111-111111111111"),
        )
    }

    @Test
    fun applicationDoesNotAllowBackup() {
        val flags = context.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun deleteAlias() {
        val keyStore = keyStore()
        if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
    }

    private companion object {
        const val ALIAS = "guardrail.device.identity.v1"
    }
}
