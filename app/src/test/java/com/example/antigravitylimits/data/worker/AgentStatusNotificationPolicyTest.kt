package com.example.antigravitylimits.data.worker

import com.example.antigravitylimits.data.model.AgentSession
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStatusNotificationPolicyTest {
    private fun session(
        id: String = "session-1",
        state: String,
        needsDecision: Boolean = false,
        updatedAt: String = "2026-09-28T20:00:00Z"
    ) = AgentSession(
        id = id,
        providerId = "codex",
        displayName = "Codex",
        transport = "native",
        state = state,
        needsDecision = needsDecision,
        updatedAt = updatedAt
    )

    @Test
    fun emitsDecisionOnlyOnTransition() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "waiting")))
        val next = first.copy(sessions = listOf(session(state = "waiting", needsDecision = true)))
        assertEquals(AgentNotificationEvent.Kind.DECISION, AgentStatusNotificationPolicy.events(first, next).single().kind)
        // Second identical state must NOT re-fire
        assertTrue(AgentStatusNotificationPolicy.events(next, next).isEmpty())
    }

    @Test
    fun emitsTaskFailedWhenRunningSessionFails() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "running")))
        val next = first.copy(sessions = listOf(session(state = "failed")))
        assertEquals(AgentNotificationEvent.Kind.TASK_FAILED, AgentStatusNotificationPolicy.events(first, next).single().kind)
    }

    @Test
    fun emitsTaskStoppedWhenRunningSessionStops() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "running")))
        val next = first.copy(sessions = listOf(session(state = "stopped")))
        assertEquals(AgentNotificationEvent.Kind.TASK_STOPPED, AgentStatusNotificationPolicy.events(first, next).single().kind)
    }

    @Test
    fun taskStoppedDoesNotFireAgainIfAlreadyStopped() {
        val snap = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "stopped")))
        assertTrue(AgentStatusNotificationPolicy.events(snap, snap).isEmpty())
    }

    @Test
    fun emitsSessionIdleWhenRunningSessionBecomesIdle() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "running")))
        val next = first.copy(sessions = listOf(session(state = "idle")))
        assertEquals(AgentNotificationEvent.Kind.SESSION_IDLE, AgentStatusNotificationPolicy.events(first, next).single().kind)
    }

    @Test
    fun emitsSessionIdleWhenWaitingSessionBecomesIdle() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "waiting")))
        val next = first.copy(sessions = listOf(session(state = "idle")))
        assertEquals(AgentNotificationEvent.Kind.SESSION_IDLE, AgentStatusNotificationPolicy.events(first, next).single().kind)
    }

    @Test
    fun doesNotEmitWhenAlreadyIdle() {
        val snap = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "idle")))
        assertTrue(AgentStatusNotificationPolicy.events(snap, snap).isEmpty())
    }

    @Test
    fun suppressesUnknownStateTransitions() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "running")))
        val next = first.copy(sessions = listOf(session(state = "unexpected_future_state")))
        assertTrue(AgentStatusNotificationPolicy.events(first, next).isEmpty())
    }

    @Test
    fun newSameSessionTaskEmitsWhenUpdatedAtChanges() {
        val first = AgentStatusSnapshot(
            available = true,
            sessions = listOf(session(state = "failed", updatedAt = "2026-09-28T20:00:00Z"))
        )
        // Same session, same state, but new task indicated by changed updatedAt
        val next = AgentStatusSnapshot(
            available = true,
            sessions = listOf(session(state = "failed", updatedAt = "2026-09-28T20:05:00Z"))
        )
        val events = AgentStatusNotificationPolicy.events(first, next)
        assertEquals(1, events.size)
        assertEquals(AgentNotificationEvent.Kind.TASK_FAILED, events.single().kind)
    }

    @Test
    fun unavailableSnapshotsNeverNotify() {
        val next = AgentStatusSnapshot(available = false, sessions = listOf(session(state = "failed")))
        assertTrue(AgentStatusNotificationPolicy.events(AgentStatusSnapshot(), next).isEmpty())
    }

    @Test
    fun taskFailedDoesNotFireAgainIfAlreadyFailedWithSameTimestamp() {
        val snap = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "failed")))
        assertTrue(AgentStatusNotificationPolicy.events(snap, snap).isEmpty())
    }

    @Test
    fun signatureIncludesKindName() {
        val first = AgentStatusSnapshot(available = true, sessions = listOf(session(state = "running")))
        val next = first.copy(sessions = listOf(session(state = "failed")))
        val event = AgentStatusNotificationPolicy.events(first, next).single()
        assertTrue(event.signature.contains("TASK_FAILED"))
    }

    @Test
    fun gateRespectsQuietHoursAndUrgentBypass() {
        val baseSettings = AgentNotificationSettings(
            quietHoursEnabled = true,
            quietStartMinute = 22 * 60, // 22:00
            quietEndMinute = 7 * 60,    // 07:00
            needsInput = true,
            sessionIdle = true,
            taskFailed = true,
            taskStopped = true,
            urgentBypassQuietHours = false
        )

        val midnight = 23 * 60 // 23:00 (inside quiet hours)
        val noon = 12 * 60     // 12:00 (outside quiet hours)

        // Inside quiet hours, standard alerts blocked
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.DECISION, baseSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.TASK_FAILED, baseSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.SESSION_IDLE, baseSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.TASK_STOPPED, baseSettings, midnight))

        // Outside quiet hours, alerts delivered
        assertTrue(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.DECISION, baseSettings, noon))
        assertTrue(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.TASK_FAILED, baseSettings, noon))

        // When urgent bypass enabled, ONLY TASK_FAILED bypasses quiet hours
        val urgentSettings = baseSettings.copy(urgentBypassQuietHours = true)
        assertTrue(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.TASK_FAILED, urgentSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.DECISION, urgentSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.SESSION_IDLE, urgentSettings, midnight))
        assertFalse(AgentNotificationGate.shouldDeliver(AgentNotificationEvent.Kind.TASK_STOPPED, urgentSettings, midnight))
    }
}
