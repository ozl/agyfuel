package com.example.antigravitylimits.data.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.antigravitylimits.MainActivity
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.repository.QuotaRepository
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class QuotaSyncWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val PERIODIC_WORK_NAME = "antigravity_quota_periodic_sync"
        const val ONE_TIME_WORK_NAME = "antigravity_quota_immediate_sync"
        const val CHANNEL_ID = "antigravity_quota_alerts"
        const val TEST_NOTIFICATION_ID = 3001
        const val PERIODIC_INTERVAL_MINUTES = 15L
        const val PERIODIC_SCHEDULE_VERSION = 1
        private const val SCHEDULER_PREFERENCES = "quota_sync_scheduler"
        private const val KEY_PERIODIC_SCHEDULE_VERSION = "periodic_schedule_version"

        internal fun periodicWorkPolicy(
            installedScheduleVersion: Int
        ): ExistingPeriodicWorkPolicy =
            if (installedScheduleVersion < PERIODIC_SCHEDULE_VERSION) {
                ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }

        fun schedule(context: Context) {
            val schedulerPreferences = context.getSharedPreferences(
                SCHEDULER_PREFERENCES,
                Context.MODE_PRIVATE
            )
            val installedScheduleVersion = schedulerPreferences.getInt(
                KEY_PERIODIC_SCHEDULE_VERSION,
                0
            )
            val schedulingPolicy = periodicWorkPolicy(installedScheduleVersion)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<QuotaSyncWorker>(
                PERIODIC_INTERVAL_MINUTES,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                schedulingPolicy,
                request
            )

            if (installedScheduleVersion < PERIODIC_SCHEDULE_VERSION) {
                schedulerPreferences.edit()
                    .putInt(
                        KEY_PERIODIC_SCHEDULE_VERSION,
                        PERIODIC_SCHEDULE_VERSION
                    )
                    .apply()
            }
        }

        fun enqueueImmediateSync(context: Context) {
            val request = OneTimeWorkRequestBuilder<QuotaSyncWorker>()
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun sendTestNotification(context: Context) {
            createNotificationChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                TEST_NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Antigravity Alert: Test Notification")
                .setContentText("Notifications and alert channels are configured and working properly.")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(TEST_NOTIFICATION_ID, notification)
        }

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Antigravity Quota Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts for low quotas, stale telemetry, and reset events"
                    enableVibration(true)
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(channel)
            }
        }

        suspend fun performSync(
            refreshAction: suspend () -> kotlin.Result<AntigravityLimitsState>,
            preferences: LimitsPreferences,
            hasPermission: Boolean,
            onNotification: (title: String, content: String, notificationId: Int) -> Unit
        ): Result {
            return try {
                val refreshResult = refreshAction()
                val state = preferences.stateFlow.first()
                checkAndSendTransitionAlerts(state, preferences, hasPermission, onNotification)
                if (refreshResult.isSuccess) {
                    Result.success()
                } else {
                    Result.retry()
                }
            } catch (e: Exception) {
                try {
                    val state = preferences.stateFlow.first()
                    checkAndSendTransitionAlerts(state, preferences, hasPermission, onNotification)
                } catch (_: Exception) { }
                Result.retry()
            }
        }

        suspend fun checkAndSendTransitionAlerts(
            state: AntigravityLimitsState,
            preferences: LimitsPreferences,
            hasPermission: Boolean,
            onNotification: (title: String, content: String, notificationId: Int) -> Unit
        ) {
            val globalEnabled = preferences.notificationsEnabledFlow.first()

            val config = AlertConfig(
                globalNotificationsEnabled = globalEnabled,
                hasPermission = hasPermission,
                notif5hLowEnabled = preferences.notif5hLowEnabledFlow.first(),
                threshold5h = preferences.threshold5hFlow.first(),
                notifWeeklyLowEnabled = preferences.notifWeeklyLowEnabledFlow.first(),
                thresholdWeekly = preferences.thresholdWeeklyFlow.first(),
                notifWeeklyResetApproachingEnabled = preferences.notifWeeklyResetApproachingEnabledFlow.first(),
                notifWeeklyResetCompletedEnabled = preferences.notifWeeklyResetCompletedEnabledFlow.first(),
                notifDataStaleEnabled = preferences.notifDataStaleEnabledFlow.first(),
                staleThresholdMinutes = preferences.staleThresholdMinutesFlow.first(),
                notifCollectorOfflineEnabled = preferences.notifCollectorOfflineEnabledFlow.first(),
                notifSyncRestoredEnabled = preferences.notifSyncRestoredEnabledFlow.first()
            )

            val currentAlertState = preferences.alertStateFlow.first()

            val gemini = state.geminiQuota
            val gemini5hPercent = gemini?.fiveHour?.remainingPercent
            val gemini5hEpoch = gemini?.fiveHour?.resetTimestampEpochMs
            val geminiWeeklyPercent = gemini?.weekly?.remainingPercent
            val geminiWeeklyEpoch = gemini?.weekly?.resetTimestampEpochMs

            val decision = AlertEvaluator.evaluate(
                fiveHourPercent = gemini5hPercent,
                fiveHourResetEpochMs = gemini5hEpoch,
                weeklyPercent = geminiWeeklyPercent,
                weeklyResetEpochMs = geminiWeeklyEpoch,
                sourceStatus = state.sourceStatus,
                observedAtEpochMs = state.observedAtEpochMs,
                syncError = state.syncError,
                currentState = currentAlertState,
                config = config
            )

            if (decision.alerts.isNotEmpty()) {
                decision.alerts.forEach { alert ->
                    onNotification(alert.title, alert.message, alert.type.notificationId)
                }
            }

            preferences.saveAlertState(decision.nextState)
        }
    }

    override suspend fun doWork(): Result {
        val repository = QuotaRepository(context)
        val preferences = LimitsPreferences(context)

        return performSync(
            refreshAction = {
                val quotaResult = repository.refreshLimits()
                runCatching { repository.refreshCodexLimits() }
                runCatching { repository.refreshClaudeCodeLimits() }
                quotaResult
            },
            preferences = preferences,
            hasPermission = checkNotificationPermission(),
            onNotification = { title, content, id ->
                createNotificationChannel(context)
                sendNotification(title, content, id)
            }
        )
    }

    private fun checkNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun sendNotification(title: String, content: String, notificationId: Int) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification)
    }
}
