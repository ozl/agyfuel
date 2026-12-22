package com.example.antigravitylimits

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.example.antigravitylimits.data.security.SecureBridgeStorage
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import android.content.ContextWrapper
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException

class PairingSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    class FakeSecureStorage(
        private val shouldThrowOnDecrypt: Boolean = false,
        private val decryptTransform: (String, String) -> String = { cipher, _ -> cipher.removePrefix("ENC:") }
    ) : SecureBridgeStorage {
        override fun encrypt(plainText: String): Pair<String, String> {
            return Pair("ENC:$plainText", "IV_TEST_123")
        }

        override fun decrypt(cipherBase64: String, ivBase64: String): String {
            if (shouldThrowOnDecrypt) {
                throw GeneralSecurityException("Keystore key permanently invalidated or corrupted")
            }
            return decryptTransform(cipherBase64, ivBase64)
        }
    }

    @Test
    fun testPairingState_validToken_reportsPairedTrue() = runBlocking {
        val prefsFile = File(tempFolder.root, "valid_pairing.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val secureStorage = FakeSecureStorage()

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = secureStorage,
            customDataStore = dataStore
        )

        // Initial state is unpaired
        assertFalse(prefs.isPairedFlow.first())
        assertEquals("", prefs.bridgeAuthTokenFlow.first())

        // Save token
        prefs.saveBridgeAuthToken("test-bridge-token-xyz")

        // Assert paired state is true and token decrypts properly
        assertTrue(prefs.isPairedFlow.first())
        assertEquals("test-bridge-token-xyz", prefs.bridgeAuthTokenFlow.first())
    }

    @Test
    fun testPairingState_corruptCipher_reportsPairedFalse() = runBlocking {
        val prefsFile = File(tempFolder.root, "corrupt_cipher.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val secureStorage = FakeSecureStorage(decryptTransform = { _, _ -> throw IllegalArgumentException("Bad base64 padding") })

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = secureStorage,
            customDataStore = dataStore
        )

        // Write corrupt cipher and valid IV directly to DataStore
        dataStore.edit {
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_CIPHER] = "%%%CORRUPT_BASE64%%%"
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_IV] = "IV_VALID"
        }

        // Must fail closed: isPaired is false, token is empty
        assertFalse("Corrupt cipher must report isPaired = false", prefs.isPairedFlow.first())
        assertEquals("", prefs.bridgeAuthTokenFlow.first())
    }

    @Test
    fun testPairingState_missingIv_reportsPairedFalse() = runBlocking {
        val prefsFile = File(tempFolder.root, "missing_iv.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val secureStorage = FakeSecureStorage()

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = secureStorage,
            customDataStore = dataStore
        )

        // Write cipher but no IV
        dataStore.edit {
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_CIPHER] = "ENC:some-token"
            it.remove(LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_IV)
        }

        assertFalse("Missing IV must report isPaired = false", prefs.isPairedFlow.first())
        assertEquals("", prefs.bridgeAuthTokenFlow.first())
    }

    @Test
    fun testPairingState_missingCipher_reportsPairedFalse() = runBlocking {
        val prefsFile = File(tempFolder.root, "missing_cipher.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val secureStorage = FakeSecureStorage()

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = secureStorage,
            customDataStore = dataStore
        )

        // Write IV but no cipher
        dataStore.edit {
            it.remove(LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_CIPHER)
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_IV] = "IV_VALID"
        }

        assertFalse("Missing cipher must report isPaired = false", prefs.isPairedFlow.first())
        assertEquals("", prefs.bridgeAuthTokenFlow.first())
    }

    @Test
    fun testPairingState_keystoreFailure_reportsPairedFalse() = runBlocking {
        val prefsFile = File(tempFolder.root, "keystore_failure.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val failingSecureStorage = FakeSecureStorage(shouldThrowOnDecrypt = true)

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = failingSecureStorage,
            customDataStore = dataStore
        )

        dataStore.edit {
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_CIPHER] = "ENC:valid-token"
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_IV] = "IV_VALID"
        }

        assertFalse("Keystore decryption exception must report isPaired = false", prefs.isPairedFlow.first())
        assertEquals("", prefs.bridgeAuthTokenFlow.first())
    }

    @Test
    fun testPairingState_emptyDecryptedToken_reportsPairedFalse() = runBlocking {
        val prefsFile = File(tempFolder.root, "empty_decrypted.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val emptySecureStorage = FakeSecureStorage(decryptTransform = { _, _ -> "   " })

        val prefs = LimitsPreferences(
            context = dummyContext,
            customSecureStorage = emptySecureStorage,
            customDataStore = dataStore
        )

        dataStore.edit {
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_CIPHER] = "ENC:blank-token"
            it[LimitsPreferences.KEY_BRIDGE_AUTH_TOKEN_IV] = "IV_VALID"
        }

        assertFalse("Blank decrypted token must report isPaired = false", prefs.isPairedFlow.first())
    }
}
