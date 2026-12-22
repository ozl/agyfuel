package com.example.antigravitylimits.ui.dashboard

import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardUnconfiguredStateTest {
    @Test
    fun unconfiguredDashboardDoesNotExposeInitialSamplePercentages() {
        val initialState = QuotaUtils.createInitialState()
        val samplePercentages = initialState.categories.flatMap { category ->
            listOf(category.fiveHour.remainingPercent, category.weekly.remainingPercent)
        }.filterNotNull().toSet()

        assertEquals(setOf(78, 81, 100), samplePercentages)
        val displayState = dashboardStateForDisplay(
            state = initialState,
            bridgeUrl = "",
            simulationMode = false
        )
        assertTrue(displayState.categories.isEmpty())
        assertEquals(SourceStatus.UNAVAILABLE, displayState.sourceStatus)
        assertEquals(0L, displayState.observedAtEpochMs)
    }

    @Test
    fun configuredAndExplicitSimulationDashboardsKeepTheirQuotaCategories() {
        val initialState = QuotaUtils.createInitialState()

        assertEquals(
            initialState,
            dashboardStateForDisplay(
                state = initialState,
                bridgeUrl = "https://collector.example/quota",
                simulationMode = false
            )
        )
        assertEquals(
            initialState,
            dashboardStateForDisplay(
                state = initialState,
                bridgeUrl = "",
                simulationMode = true
            )
        )
    }
}
