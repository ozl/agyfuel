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
import androidx.core.app.NotificationManagerCompat
import com.example.antigravitylimits.MainActivity
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import java.time.LocalTime

object AgentStatusNotifier {
    /** Silent channel: no vibration. Used when the haptics setting is off. */
    const val CHANNEL_SILENT = "agent_status"
    /** Haptic channel: vibration enabled. On API 26+ the channel, not the builder, controls vibration,
     *  and the user may still override either channel in Android system settings. */
    const val CHANNEL_HAPTIC = "agent_status_haptic"
    private val PATTERN = longArrayOf(0, 120, 60, 120)

    fun titleFor(kind: AgentNotificationEvent.Kind): String = when (kind) {
        AgentNotificationEvent.Kind.DECISION -> "Agent needs your decision"
        AgentNotificationEvent.Kind.SESSION_IDLE -> "Agent session is now idle"
        AgentNotificationEvent.Kind.TASK_FAILED -> "Agent task failed"
        AgentNotificationEvent.Kind.TASK_STOPPED -> "Agent task stopped"
    }

    fun channelFor(hapticsEnabled: Boolean) = if (hapticsEnabled) CHANNEL_HAPTIC else CHANNEL_SILENT

    /** Review-only deep link: carries the opaque session id and nothing that can trigger an action. */
    fun reviewIntent(context: Context, sessionId: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            putExtra("screen", "agent_session")
            putExtra("session_id", sessionId.take(128))
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

    suspend fun readSettings(p: LimitsPreferences) = AgentNotificationSettings(
        hapticsEnabled = p.hapticsEnabledFlow.first(),
        quietHoursEnabled = p.quietHoursEnabledFlow.first(),
        quietStartMinute = p.quietHoursStartMinuteFlow.first(),
        quietEndMinute = p.quietHoursEndMinuteFlow.first(),
        needsInput = p.notifAgentNeedsInputEnabledFlow.first(),
        sessionIdle = p.notifTaskCompletedEnabledFlow.first(),
        taskFailed = p.notifTaskFailedEnabledFlow.first(),
        taskStopped = p.notifTaskCancelledEnabledFlow.first(),
        urgentBypassQuietHours = p.notifUrgentBypassQuietHoursFlow.first()
    )

    /**
     * Single entry point used by every call site. Reads persisted settings at dispatch time
     * (never Compose initial defaults), dedups by signature, then delivers.
     * Returns the events actually delivered.
     */
    suspend fun dispatch(
        context: Context,
        preferences: LimitsPreferences,
        current: AgentStatusSnapshot,
        minuteOfDay: Int = LocalTime.now().let { it.hour * 60 + it.minute }
    ): List<AgentNotificationEvent> {
        val previous = preferences.agentStatusFlow.first()
        val settings = readSettings(preferences)
        val delivered = mutableListOf<AgentNotificationEvent>()
        for (event in AgentStatusNotificationPolicy.events(previous, current)) {
            if (preferences.hasAgentNotificationSignature(event.signature)) continue
            preferences.rememberAgentNotificationSignature(event.signature)
            if (!AgentNotificationGate.shouldDeliver(event.kind, settings, minuteOfDay)) continue
            if (post(context, event, settings.hapticsEnabled)) delivered += event
        }
        preferences.saveAgentStatus(current)
        return delivered
    }

    private fun post(context: Context, event: AgentNotificationEvent, haptics: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        ensureChannels(context)
        val session = event.session
        val pending = PendingIntent.getActivity(
            context, session.id.hashCode(), reviewIntent(context, session.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channelFor(haptics))
            .setSmallIcon(com.example.antigravitylimits.R.drawable.ic_launcher_foreground)
            .setContentTitle(titleFor(event.kind))
            .setContentText(session.displayName.take(80))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        // Pre-26 devices honour builder vibration; 26+ use the channel.
        if (haptics) builder.setVibrate(PATTERN) else builder.setVibrate(null).setSilent(false)
        NotificationManagerCompat.from(context).notify(session.id.hashCode(), builder.build())
        return true
    }

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(CHANNEL_SILENT, "Agent sessions", NotificationManager.IMPORTANCE_DEFAULT).apply {
            enableVibration(false); vibrationPattern = null
        })
        m.createNotificationChannel(NotificationChannel(CHANNEL_HAPTIC, "Agent sessions (haptic)", NotificationManager.IMPORTANCE_DEFAULT).apply {
            enableVibration(true); vibrationPattern = PATTERN
        })
    }
}
