package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.worker.AlertConfig
import com.example.antigravitylimits.data.worker.AlertEvaluator
import com.example.antigravitylimits.data.worker.AlertState
import com.example.antigravitylimits.data.worker.AlertType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEvaluatorTest {

    @Test
    fun `when global notifications or permission disabled then no alerts fire`() {
        val configDisabled = AlertConfig(globalNotificationsEnabled = false)
        val decision1 = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = 1000L,
            weeklyPercent = 5,
            weeklyResetEpochMs = 2000L,
            config = configDisabled
        )
        assertEquals(0, decision1.alerts.size)
        assertEquals(AlertType.NONE, decision1.type)

        val configNoPerm = AlertConfig(hasPermission = false)
        val decision2 = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = 1000L,
            weeklyPercent = 5,
            weeklyResetEpochMs = 2000L,
            config = configNoPerm
        )
        assertEquals(0, decision2.alerts.size)
        assertEquals(AlertType.NONE, decision2.type)
    }

    @Test
    fun `simultaneous 5H low weekly low and reset approaching fire together on poll 1 and latch`() {
        val now = 1_000_000L
        val resetApproachingEpoch = now + 4 * 3600_000L // 4 hours to reset

        val config = AlertConfig(
            globalNotificationsEnabled = true,
            hasPermission = true,
            notif5hLowEnabled = true,
            threshold5h = 20,
            notifWeeklyLowEnabled = true,
            thresholdWeekly = 15,
            notifWeeklyResetApproachingEnabled = true
        )

        // Poll 1: All three conditions met simultaneously
        val decision1 = AlertEvaluator.evaluate(
            fiveHourPercent = 10,
            fiveHourResetEpochMs = now + 3600_000L,
            weeklyPercent = 12,
            weeklyResetEpochMs = resetApproachingEpoch,
            sourceStatus = SourceStatus.LIVE,
            currentTimeMs = now,
            currentState = AlertState(),
            config = config
        )

        // All 3 alerts emitted
        assertEquals(3, decision1.alerts.size)
        val alertTypes = decision1.alerts.map { it.type }.toSet()
        assertTrue(alertTypes.contains(AlertType.FIVE_HOUR_LOW))
        assertTrue(alertTypes.contains(AlertType.WEEKLY_LOW))
        assertTrue(alertTypes.contains(AlertType.WEEKLY_RESET_APPROACHING))

        assertTrue(decision1.nextState.is5hLowLatched)
        assertTrue(decision1.nextState.isWeeklyLowLatched)
        assertTrue(decision1.nextState.isWeeklyResetApproachingLatched)

        // Poll 2: Same conditions -> 0 duplicate alerts, zero state oscillation
        val decision2 = AlertEvaluator.evaluate(
            fiveHourPercent = 10,
            fiveHourResetEpochMs = now + 3600_000L,
            weeklyPercent = 12,
            weeklyResetEpochMs = resetApproachingEpoch,
            sourceStatus = SourceStatus.LIVE,
            currentTimeMs = now + 60_000L,
            currentState = decision1.nextState,
            config = config
        )
        assertEquals(0, decision2.alerts.size)
        assertEquals(AlertType.NONE, decision2.type)
        assertTrue(decision2.nextState.is5hLowLatched)
        assertTrue(decision2.nextState.isWeeklyLowLatched)
        assertTrue(decision2.nextState.isWeeklyResetApproachingLatched)

        // Poll 3: Even lower quota -> still latched, no repeats
        val decision3 = AlertEvaluator.evaluate(
            fiveHourPercent = 8,
            fiveHourResetEpochMs = now + 3600_000L,
            weeklyPercent = 10,
            weeklyResetEpochMs = resetApproachingEpoch,
            sourceStatus = SourceStatus.LIVE,
            currentTimeMs = now + 120_000L,
            currentState = decision2.nextState,
            config = config
        )
        assertEquals(0, decision3.alerts.size)
    }

    @Test
    fun `disabled alerts never fire while enabled alerts fire independently`() {
        val now = 1_000_000L
        val resetApproachingEpoch = now + 4 * 3600_000L

        val config = AlertConfig(
            globalNotificationsEnabled = true,
            hasPermission = true,
            notif5hLowEnabled = false, // 5H low DISABLED
            threshold5h = 20,
            notifWeeklyLowEnabled = true, // Weekly low ENABLED
            thresholdWeekly = 15,
            notifWeeklyResetApproachingEnabled = false // Approaching DISABLED
        )

        val decision = AlertEvaluator.evaluate(
            fiveHourPercent = 10,
            fiveHourResetEpochMs = now + 3600_000L,
            weeklyPercent = 12,
            weeklyResetEpochMs = resetApproachingEpoch,
            sourceStatus = SourceStatus.LIVE,
            currentTimeMs = now,
            currentState = AlertState(),
            config = config
        )

        assertEquals(1, decision.alerts.size)
        assertEquals(AlertType.WEEKLY_LOW, decision.alerts[0].type)
        assertTrue(decision.nextState.isWeeklyLowLatched)
        assertTrue(decision.nextState.is5hLowLatched)
    }

    @Test
    fun `quota recovery resets latch and subsequent depletion triggers alert again`() {
        val now = 1_000_000L
        val config = AlertConfig(threshold5h = 15)

        // Initial trigger
        val poll1 = AlertEvaluator.evaluate(
            fiveHourPercent = 10,
            fiveHourResetEpochMs = now + 3600_000L,
            weeklyPercent = 80,
            weeklyResetEpochMs = now + 86400_000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = AlertState(),
            config = config
        )
        assertEquals(1, poll1.alerts.size)
        assertEquals(AlertType.FIVE_HOUR_LOW, poll1.alerts[0].type)
        assertTrue(poll1.nextState.is5hLowLatched)

        // 5H Refill occurs: quota rises to 90%
        val poll2 = AlertEvaluator.evaluate(
            fiveHourPercent = 90,
            fiveHourResetEpochMs = now + 7200_000L,
            weeklyPercent = 80,
            weeklyResetEpochMs = now + 86400_000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = poll1.nextState,
            config = config
        )
        assertEquals(0, poll2.alerts.size)
        assertFalse(poll2.nextState.is5hLowLatched)

        // Quota depletes again: drops to 12%
        val poll3 = AlertEvaluator.evaluate(
            fiveHourPercent = 12,
            fiveHourResetEpochMs = now + 7200_000L,
            weeklyPercent = 80,
            weeklyResetEpochMs = now + 86400_000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = poll2.nextState,
            config = config
        )
        assertEquals(1, poll3.alerts.size)
        assertEquals(AlertType.FIVE_HOUR_LOW, poll3.alerts[0].type)
        assertTrue(poll3.nextState.is5hLowLatched)
    }

    @Test
    fun `quota alerts are strictly suppressed when telemetry is STALE, ERROR, or UNAVAILABLE`() {
        val now = 1_000_000L
        val config = AlertConfig(
            threshold5h = 25,
            thresholdWeekly = 25,
            notif5hLowEnabled = true,
            notifWeeklyLowEnabled = true,
            notifDataStaleEnabled = false,
            notifCollectorOfflineEnabled = false
        )

        // 1. SourceStatus.STALE -> Quota alerts suppressed
        val staleDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = now + 1000L,
            weeklyPercent = 5,
            weeklyResetEpochMs = now + 2000L,
            sourceStatus = SourceStatus.STALE,
            currentState = AlertState(),
            config = config
        )
        assertEquals(0, staleDecision.alerts.size)

        // 2. SourceStatus.ERROR -> Quota alerts suppressed
        val errorDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = now + 1000L,
            weeklyPercent = 5,
            weeklyResetEpochMs = now + 2000L,
            sourceStatus = SourceStatus.ERROR,
            syncError = "Connection refused",
            currentState = AlertState(),
            config = config
        )
        assertEquals(0, errorDecision.alerts.size)

        // 3. SourceStatus.UNAVAILABLE -> Quota alerts suppressed
        val unavailDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = now + 1000L,
            weeklyPercent = 5,
            weeklyResetEpochMs = now + 2000L,
            sourceStatus = SourceStatus.UNAVAILABLE,
            currentState = AlertState(),
            config = config
        )
        assertEquals(0, unavailDecision.alerts.size)
    }

    @Test
    fun `offline and restored lifecycle transitions fire exactly once`() {
        val config = AlertConfig(
            notifCollectorOfflineEnabled = true,
            notifSyncRestoredEnabled = true
        )

        // Poll 1: Collector goes offline
        val poll1 = AlertEvaluator.evaluate(
            fiveHourPercent = null,
            fiveHourResetEpochMs = null,
            weeklyPercent = null,
            weeklyResetEpochMs = null,
            sourceStatus = SourceStatus.ERROR,
            syncError = "HTTP 502 Bad Gateway",
            currentState = AlertState(),
            config = config
        )
        assertEquals(1, poll1.alerts.size)
        assertEquals(AlertType.COLLECTOR_OFFLINE, poll1.alerts[0].type)
        assertTrue(poll1.nextState.isOfflineLatched)

        // Poll 2: Still offline -> No repeat alert
        val poll2 = AlertEvaluator.evaluate(
            fiveHourPercent = null,
            fiveHourResetEpochMs = null,
            weeklyPercent = null,
            weeklyResetEpochMs = null,
            sourceStatus = SourceStatus.ERROR,
            syncError = "HTTP 502 Bad Gateway",
            currentState = poll1.nextState,
            config = config
        )
        assertEquals(0, poll2.alerts.size)
        assertTrue(poll2.nextState.isOfflineLatched)

        // Poll 3: Back online -> Sync Restored alert fires
        val poll3 = AlertEvaluator.evaluate(
            fiveHourPercent = 95,
            fiveHourResetEpochMs = 2_000_000L,
            weeklyPercent = 95,
            weeklyResetEpochMs = 3_000_000L,
            sourceStatus = SourceStatus.LIVE,
            syncError = null,
            currentState = poll2.nextState,
            config = config
        )
        assertEquals(1, poll3.alerts.size)
        assertEquals(AlertType.SYNC_RESTORED, poll3.alerts[0].type)
        assertFalse(poll3.nextState.isOfflineLatched)

        // Poll 4: Continues online -> No repeat alert
        val poll4 = AlertEvaluator.evaluate(
            fiveHourPercent = 95,
            fiveHourResetEpochMs = 2_000_000L,
            weeklyPercent = 95,
            weeklyResetEpochMs = 3_000_000L,
            sourceStatus = SourceStatus.LIVE,
            syncError = null,
            currentState = poll3.nextState,
            config = config
        )
        assertEquals(0, poll4.alerts.size)
        assertFalse(poll4.nextState.isOfflineLatched)
    }

    @Test
    fun `weekly reset completed fires once when epoch advances at 100 percent`() {
        val config = AlertConfig(notifWeeklyResetCompletedEnabled = true)

        // Initial cycle observation: epoch = 1000L
        val poll1 = AlertEvaluator.evaluate(
            fiveHourPercent = 90,
            fiveHourResetEpochMs = 500L,
            weeklyPercent = 90,
            weeklyResetEpochMs = 1000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = AlertState(),
            config = config
        )
        assertEquals(0, poll1.alerts.size)
        assertEquals(1000L, poll1.nextState.lastWeeklyResetEpochMs)

        // Quota resets: weekly = 100%, epoch advances to 2000L
        val poll2 = AlertEvaluator.evaluate(
            fiveHourPercent = 100,
            fiveHourResetEpochMs = 600L,
            weeklyPercent = 100,
            weeklyResetEpochMs = 2000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = poll1.nextState,
            config = config
        )
        assertEquals(1, poll2.alerts.size)
        assertEquals(AlertType.WEEKLY_RESET_COMPLETED, poll2.alerts[0].type)
        assertEquals(2000L, poll2.nextState.lastWeeklyResetEpochMs)

        // Next poll in same new cycle: still 100%, epoch 2000L -> No repeat alert
        val poll3 = AlertEvaluator.evaluate(
            fiveHourPercent = 100,
            fiveHourResetEpochMs = 600L,
            weeklyPercent = 100,
            weeklyResetEpochMs = 2000L,
            sourceStatus = SourceStatus.LIVE,
            currentState = poll2.nextState,
            config = config
        )
        assertEquals(0, poll3.alerts.size)
    }
}
