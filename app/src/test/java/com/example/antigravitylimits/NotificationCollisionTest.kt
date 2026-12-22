package com.example.antigravitylimits

import com.example.antigravitylimits.data.worker.AlertType
import com.example.antigravitylimits.data.worker.QuotaSyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCollisionTest {

    @Test
    fun `every AlertType has a unique stable non-zero notificationId`() {
        val nonNoneAlerts = AlertType.values().filter { it != AlertType.NONE }
        val ids = nonNoneAlerts.map { it.notificationId }

        assertEquals("All AlertType notificationIds must be distinct", ids.distinct().size, ids.size)
        assertTrue("All non-NONE notificationIds must be > 0", ids.all { it > 0 })
    }

    @Test
    fun `test notification ID does not collide with any AlertType notification ID`() {
        val allIds = AlertType.values().map { it.notificationId }.toSet()
        assertFalse(
            "TEST_NOTIFICATION_ID (${QuotaSyncWorker.TEST_NOTIFICATION_ID}) must not collide with any AlertType ID",
            allIds.contains(QuotaSyncWorker.TEST_NOTIFICATION_ID)
        )
    }

    @Test
    fun `simultaneous alerts maintain independent notification IDs`() {
        val simultaneous = listOf(
            AlertType.FIVE_HOUR_LOW,
            AlertType.WEEKLY_LOW,
            AlertType.WEEKLY_RESET_APPROACHING
        )
        val ids = simultaneous.map { it.notificationId }
        assertEquals(3, ids.distinct().size)
    }
}
