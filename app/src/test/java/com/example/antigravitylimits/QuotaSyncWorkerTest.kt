package com.example.antigravitylimits

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.ExistingPeriodicWorkPolicy
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.CategoryQuota
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaWindow
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.worker.AlertEvaluator
import com.example.antigravitylimits.data.worker.AlertType
import com.example.antigravitylimits.data.worker.QuotaSyncWorker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import android.content.ContextWrapper
import org.junit.rules.TemporaryFolder
import java.io.File

class QuotaSyncWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    private data class NotificationRecord(val title: String, val content: String, val id: Int)

    @Test
    fun testSchedulingPolicy_reenqueuesLegacyWorkOnceThenKeepsCurrentSchedule() {
        assertEquals(15L, QuotaSyncWorker.PERIODIC_INTERVAL_MINUTES)
        assertEquals(
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            QuotaSyncWorker.periodicWorkPolicy(
                QuotaSyncWorker.PERIODIC_SCHEDULE_VERSION - 1
            )
        )
        assertEquals(
            ExistingPeriodicWorkPolicy.KEEP,
            QuotaSyncWorker.periodicWorkPolicy(
                QuotaSyncWorker.PERIODIC_SCHEDULE_VERSION
            )
        )
    }

    private fun buildState(
        status: SourceStatus,
        syncError: String? = null,
        observedAt: Long = System.currentTimeMillis()
    ): AntigravityLimitsState {
        val fiveHour = QuotaWindow(name = "5-Hour Session", remainingPercent = 85, resetTimestampEpochMs = observedAt + 3600_000L)
        val weekly = QuotaWindow(name = "Weekly Quota", remainingPercent = 75, resetTimestampEpochMs = observedAt + 86400_000L)
        val category = CategoryQuota(
            category = QuotaCategory.GEMINI,
            title = "Gemini",
            weekly = weekly,
            fiveHour = fiveHour
        )
        return AntigravityLimitsState(
            tierName = "Pro",
            categories = listOf(category),
            sourceStatus = status,
            syncError = syncError,
            observedAtEpochMs = observedAt
        )
    }

    @Test
    fun testQuotaSyncWorker_failureAndRecoveryLifecycle_evaluatesFallbackStateAndSendsExpectedNotifications() = runBlocking {
        val prefsFile = File(tempFolder.root, "test_worker.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(prefsFile)
        val preferences = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )

        // Enable all notifications in preferences
        preferences.setNotificationsEnabled(true)
        preferences.setNotifCollectorOfflineEnabled(true)
        preferences.setNotifSyncRestoredEnabled(true)

        val notifications = mutableListOf<NotificationRecord>()
        val onNotification: (String, String, Int) -> Unit = { title, content, id ->
            notifications.add(NotificationRecord(title, content, id))
        }

        val now = System.currentTimeMillis()

        // --- STEP 1: First sync failure ---
        val failureState1 = buildState(
            status = SourceStatus.ERROR,
            syncError = "Connection refused to collector bridge",
            observedAt = now
        )
        // Repository writes fallback state to DataStore and returns Result.failure
        val result1 = QuotaSyncWorker.performSync(
            refreshAction = {
                preferences.saveState(failureState1)
                kotlin.Result.failure(Exception("Connection refused"))
            },
            preferences = preferences,
            hasPermission = true,
            onNotification = onNotification
        )

        // Assert Step 1 outcome
        assertEquals("Failed sync must return retry", ListenableWorker.Result.retry(), result1)
        assertEquals("First failure must emit exactly 1 notification", 1, notifications.size)
        assertEquals("Notification ID must be COLLECTOR_OFFLINE", AlertType.COLLECTOR_OFFLINE.notificationId, notifications[0].id)
        assertTrue("Notification title must indicate offline", notifications[0].title.contains("Collector Offline", ignoreCase = true))

        // --- STEP 2: Repeated sync failure ---
        val failureState2 = buildState(
            status = SourceStatus.ERROR,
            syncError = "Connection refused to collector bridge",
            observedAt = now + 60_000
        )
        val result2 = QuotaSyncWorker.performSync(
            refreshAction = {
                preferences.saveState(failureState2)
                kotlin.Result.failure(Exception("Connection refused (repeated)"))
            },
            preferences = preferences,
            hasPermission = true,
            onNotification = onNotification
        )

        // Assert Step 2 outcome
        assertEquals("Repeated failure must return retry", ListenableWorker.Result.retry(), result2)
        assertEquals("Repeated failure must NOT send duplicate notification", 1, notifications.size)

        // --- STEP 3: First sync recovery (Success) ---
        val successState1 = buildState(
            status = SourceStatus.LIVE,
            syncError = null,
            observedAt = now + 120_000
        )
        val result3 = QuotaSyncWorker.performSync(
            refreshAction = {
                preferences.saveState(successState1)
                kotlin.Result.success(successState1)
            },
            preferences = preferences,
            hasPermission = true,
            onNotification = onNotification
        )

        // Assert Step 3 outcome
        assertEquals("Successful sync must return success", ListenableWorker.Result.success(), result3)
        assertEquals("First recovery must emit restored notification (total 2)", 2, notifications.size)
        assertEquals("Second notification ID must be SYNC_RESTORED", AlertType.SYNC_RESTORED.notificationId, notifications[1].id)
        assertTrue("Notification title must indicate restored", notifications[1].title.contains("Restored", ignoreCase = true))

        // --- STEP 4: Subsequent sync success ---
        val successState2 = buildState(
            status = SourceStatus.LIVE,
            syncError = null,
            observedAt = now + 180_000
        )
        val result4 = QuotaSyncWorker.performSync(
            refreshAction = {
                preferences.saveState(successState2)
                kotlin.Result.success(successState2)
            },
            preferences = preferences,
            hasPermission = true,
            onNotification = onNotification
        )

        // Assert Step 4 outcome
        assertEquals("Subsequent success must return success", ListenableWorker.Result.success(), result4)
        assertEquals("Subsequent success must NOT repeat restored notification (total remains 2)", 2, notifications.size)
    }
}
