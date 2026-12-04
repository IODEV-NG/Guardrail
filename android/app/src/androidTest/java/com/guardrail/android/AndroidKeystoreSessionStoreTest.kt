package com.guardrail.android

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.guardrail.core.data.SessionStorageException
import com.guardrail.core.data.StoredSession
import java.io.File
import java.security.KeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreSessionStoreTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var store: AndroidKeystoreSessionStore

    @Before
    fun clearBeforeTest() {
        store = AndroidKeystoreSessionStore(context)
        store.clearSession()
    }

    @Test
    fun roundTripsBothFieldsThroughEncryptedStorage() {
        val session = StoredSession(
            email = "keystore-${System.nanoTime()}@example.test",
            refreshToken = "refresh-token-${System.nanoTime()}",
        )

        store.saveSession(session)

        assertEquals(session, store.readSession())
    }

    @Test
    fun plaintextFieldsNeverAppearInSharedPreferences() {
        val email = "plaintext-${System.nanoTime()}@example.test"
        val token = "secret-refresh-${System.nanoTime()}"
        store.saveSession(StoredSession(email, token))

        val preferenceDirectory = File(
            context.applicationContext.applicationInfo.dataDir,
            "shared_prefs",
        )
        val contents = preferenceDirectory.listFiles()
            ?.joinToString("\n") { it.readText() }
            .orEmpty()

        assertFalse(contents.contains(email))
        assertFalse(contents.contains(token))
    }

    @Test
    fun clearRemovesCiphertextAndWrappingKey() {
        store.saveSession(StoredSession("clear@example.test", "clear-refresh"))

        store.clearSession()

        assertNull(store.readSession())
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStore.containsAlias("guardrail.session.refresh.v1"))
    }

    @Test
    fun missingKeyInvalidatesTheSavedSessionWithoutReturningEmpty() {
        store.saveSession(StoredSession("invalid@example.test", "invalid-refresh"))
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .deleteEntry("guardrail.session.refresh.v1")

        val failedClosed = try {
            store.readSession()
            false
        } catch (exception: SessionStorageException) {
            true
        }
        assertTrue(failedClosed)
    }

    @Test
    fun applicationDoesNotAllowBackup() {
        val flags = context.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
