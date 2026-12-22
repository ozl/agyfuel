package com.example.antigravitylimits.data.worker

import com.example.antigravitylimits.data.model.AgentSession
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.model.safeState

data class AgentNotificationEvent(
    val session: AgentSession,
    val kind: Kind,
    val signature: String
) {
    /**
     * DECISION     — session.needsDecision transitioned false→true.
     * SESSION_IDLE — session moved from running/waiting to idle. Idle alone is NOT
     *                evidence of success; it is reported neutrally.
     * TASK_FAILED  — provider explicitly reported `failed`.
     * TASK_STOPPED — provider reported `stopped`. No cancellation is implied unless the
     *                provider supplies explicit evidence (not part of the current schema).
     * Unknown/unsupported states never produce events.
     */
    enum class Kind { DECISION, SESSION_IDLE, TASK_FAILED, TASK_STOPPED }
}

object AgentStatusNotificationPolicy {
    fun events(previous: AgentStatusSnapshot, current: AgentStatusSnapshot): List<AgentNotificationEvent> {
        if (!current.available) return emptyList()
        val before = previous.sessions.associateBy { it.id }
        return current.sessions.mapNotNull { session ->
            val old = before[session.id]
            val oldState = old?.safeState()
            val newState = session.safeState()
            // A new task in the same session is identified by a changed updatedAt.
            val sameTask = old != null && old.updatedAt == session.updatedAt
            val kind = when {
                newState == "unknown" -> null
                session.needsDecision && (old?.needsDecision != true || !sameTask) ->
                    AgentNotificationEvent.Kind.DECISION
                newState == "failed" && (oldState != "failed" || !sameTask) ->
                    AgentNotificationEvent.Kind.TASK_FAILED
                newState == "stopped" && (oldState != "stopped" || !sameTask) ->
                    AgentNotificationEvent.Kind.TASK_STOPPED
                newState == "idle" && oldState in setOf("running", "waiting") ->
                    AgentNotificationEvent.Kind.SESSION_IDLE
                else -> null
            } ?: return@mapNotNull null
            AgentNotificationEvent(session, kind, "${session.id}|${kind.name}|${session.updatedAt}")
        }
    }
}

/** Pure delivery decision so every call site applies identical toggle/quiet-hours rules. */
data class AgentNotificationSettings(
    val hapticsEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinute: Int = 22 * 60,
    val quietEndMinute: Int = 7 * 60,
    val needsInput: Boolean = true,
    val sessionIdle: Boolean = false,
    val taskFailed: Boolean = true,
    val taskStopped: Boolean = false,
    val urgentBypassQuietHours: Boolean = false
)

object AgentNotificationGate {
    fun isQuiet(minuteOfDay: Int, start: Int, end: Int): Boolean =
        if (start == end) false
        else if (start < end) minuteOfDay in start until end
        else minuteOfDay >= start || minuteOfDay < end

    fun shouldDeliver(kind: AgentNotificationEvent.Kind, s: AgentNotificationSettings, minuteOfDay: Int): Boolean {
        val enabled = when (kind) {
            AgentNotificationEvent.Kind.DECISION -> s.needsInput
            AgentNotificationEvent.Kind.SESSION_IDLE -> s.sessionIdle
            AgentNotificationEvent.Kind.TASK_FAILED -> s.taskFailed
            AgentNotificationEvent.Kind.TASK_STOPPED -> s.taskStopped
        }
        if (!enabled) return false
        if (!s.quietHoursEnabled || !isQuiet(minuteOfDay, s.quietStartMinute, s.quietEndMinute)) return true
        // Only explicit failures may bypass, and only when the operator opted in.
        return kind == AgentNotificationEvent.Kind.TASK_FAILED && s.urgentBypassQuietHours
    }
}
