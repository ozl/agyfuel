package com.example.antigravitylimits

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.example.antigravitylimits.data.model.ThemeMode
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.storage.SettingsPayload
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SettingsPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    private fun createTestDataStore(file: File): DataStore<Preferences> {
        return TestPreferencesDataStore.create(file)
    }

    @Test
    fun testSettingsPersistence_writesAtomically_recreatesPreferences_andReadsBackAllValues() = runBlocking {
        val prefsFile = File(tempFolder.root, "test_settings.preferences_pb")
        val dataStore = createTestDataStore(prefsFile)

        val initialPrefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )

        val payload = SettingsPayload(
            simulationMode = true,
            bridgeUrl = "https://internal.test-cluster.example/quota",
            themeMode = ThemeMode.DARK,
            notificationsEnabled = true,
            notif5hLowEnabled = false,
            threshold5h = 35,
            notifWeeklyLowEnabled = true,
            thresholdWeekly = 22,
            notifWeeklyResetApproachingEnabled = false,
            notifWeeklyResetCompletedEnabled = true,
            notifDataStaleEnabled = false,
            staleThresholdMinutes = 45,
            notifCollectorOfflineEnabled = true,
            notifSyncRestoredEnabled = true
        )

        // Save atomically in one transaction
        initialPrefs.saveAllSettings(payload)

        // Recreate LimitsPreferences with a fresh instance from the same DataStore
        val freshPrefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )

        // Verify every field is persisted and restored accurately
        assertTrue(freshPrefs.simulationEnabledFlow.first())
        assertEquals("https://internal.test-cluster.example/quota", freshPrefs.bridgeUrlFlow.first())
        assertEquals(ThemeMode.DARK, freshPrefs.themeModeFlow.first())
        assertTrue(freshPrefs.notificationsEnabledFlow.first())
        assertFalse(freshPrefs.notif5hLowEnabledFlow.first())
        assertEquals(35, freshPrefs.threshold5hFlow.first())
        assertTrue(freshPrefs.notifWeeklyLowEnabledFlow.first())
        assertEquals(22, freshPrefs.thresholdWeeklyFlow.first())
        assertFalse(freshPrefs.notifWeeklyResetApproachingEnabledFlow.first())
        assertTrue(freshPrefs.notifWeeklyResetCompletedEnabledFlow.first())
        assertFalse(freshPrefs.notifDataStaleEnabledFlow.first())
        assertEquals(45, freshPrefs.staleThresholdMinutesFlow.first())
        assertTrue(freshPrefs.notifCollectorOfflineEnabledFlow.first())
        assertTrue(freshPrefs.notifSyncRestoredEnabledFlow.first())

        // Also test agent notification toggles persistence
        freshPrefs.setAgentNotificationToggles(
            needsInput = false,
            taskCompleted = true,
            taskFailed = false,
            taskCancelled = true,
            urgentBypassQuietHours = true
        )

        val verifyPrefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )
        assertFalse(verifyPrefs.notifAgentNeedsInputEnabledFlow.first())
        assertTrue(verifyPrefs.notifTaskCompletedEnabledFlow.first())
        assertFalse(verifyPrefs.notifTaskFailedEnabledFlow.first())
        assertTrue(verifyPrefs.notifTaskCancelledEnabledFlow.first())
        assertTrue(verifyPrefs.notifUrgentBypassQuietHoursFlow.first())
    }

    @Test
    fun testSettingsPersistence_failurePathPropagatesException_leavingCallerToHandleError() = runBlocking {
        val failingDataStore = object : DataStore<Preferences> {
            override val data = kotlinx.coroutines.flow.flow<Preferences> { emit(androidx.datastore.preferences.core.emptyPreferences()) }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                throw IOException("Simulated disk I/O failure during save")
            }
        }

        val prefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = failingDataStore
        )

        val payload = SettingsPayload(
            simulationMode = false,
            bridgeUrl = "https://bridge.example/quota",
            themeMode = ThemeMode.LIGHT,
            notificationsEnabled = false,
            notif5hLowEnabled = true,
            threshold5h = 15,
            notifWeeklyLowEnabled = true,
            thresholdWeekly = 15,
            notifWeeklyResetApproachingEnabled = true,
            notifWeeklyResetCompletedEnabled = true,
            notifDataStaleEnabled = true,
            notifCollectorOfflineEnabled = true,
            notifSyncRestoredEnabled = true
        )

        try {
            prefs.saveAllSettings(payload)
            fail("Expected IOException to be thrown when DataStore save fails")
        } catch (e: IOException) {
            assertEquals("Simulated disk I/O failure during save", e.message)
        }
    }
}
