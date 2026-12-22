package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.OpenAiApiUsage
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.widget.ColumnLayoutCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexAndGptVisualPercentageTest {

    @Test
    fun testCodexPlanPercentageStates() {
        // 0% remaining
        val plan0 = CodexPlanLimits(remainingPercent = 0, sourceStatus = SourceStatus.LIVE)
        assertTrue(plan0.isAvailable)
        assertEquals(0, plan0.remainingPercent)
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(plan0.remainingPercent), 0.001f)

        // Partial 45% remaining
        val plan45 = CodexPlanLimits(remainingPercent = 45, sourceStatus = SourceStatus.LIVE)
        assertTrue(plan45.isAvailable)
        assertEquals(45, plan45.remainingPercent)
        assertEquals(0.45f, ColumnLayoutCalculator.clampPercent(plan45.remainingPercent), 0.001f)

        // 100% remaining
        val plan100 = CodexPlanLimits(remainingPercent = 100, sourceStatus = SourceStatus.LIVE)
        assertTrue(plan100.isAvailable)
        assertEquals(100, plan100.remainingPercent)
        assertEquals(1.0f, ColumnLayoutCalculator.clampPercent(plan100.remainingPercent), 0.001f)

        // Unavailable state (null percent)
        val planNull = CodexPlanLimits(remainingPercent = null, sourceStatus = SourceStatus.UNAVAILABLE)
        assertFalse(planNull.isAvailable)
        assertNull(planNull.remainingPercent)

        // Error state (treated as unavailable for graphing)
        val planError = CodexPlanLimits(remainingPercent = 50, sourceStatus = SourceStatus.ERROR)
        assertFalse(planError.isAvailable)
    }

    @Test
    fun testOpenAiBudgetPercentageCalculation() {
        // Budget configured:  spend on  budget = 25% used
        val usage25 = OpenAiApiUsage(spendUsd = 25.0, budgetLimitUsd = 100.0, sourceStatus = SourceStatus.LIVE)
        assertTrue(usage25.isConfigured)
        val pct25 = ((usage25.spendUsd ?: 0.0) / usage25.budgetLimitUsd!! * 100).toInt().coerceIn(0, 100)
        assertEquals(25, pct25)

        // 0% spend:  on  budget = 0% used
        val usage0 = OpenAiApiUsage(spendUsd = 0.0, budgetLimitUsd = 50.0, sourceStatus = SourceStatus.LIVE)
        assertTrue(usage0.isConfigured)
        val pct0 = ((usage0.spendUsd ?: 0.0) / usage0.budgetLimitUsd!! * 100).toInt().coerceIn(0, 100)
        assertEquals(0, pct0)

        // 100% spend:  on  budget = 100% used
        val usage100 = OpenAiApiUsage(spendUsd = 50.0, budgetLimitUsd = 50.0, sourceStatus = SourceStatus.LIVE)
        assertTrue(usage100.isConfigured)
        val pct100 = ((usage100.spendUsd ?: 0.0) / usage100.budgetLimitUsd!! * 100).toInt().coerceIn(0, 100)
        assertEquals(100, pct100)

        // Over-budget spend:  on  budget = clamped to 100%
        val usageOver = OpenAiApiUsage(spendUsd = 75.0, budgetLimitUsd = 50.0, sourceStatus = SourceStatus.LIVE)
        val pctOver = ((usageOver.spendUsd ?: 0.0) / usageOver.budgetLimitUsd!! * 100).toInt().coerceIn(0, 100)
        assertEquals(100, pctOver)

        // No budget configured: budgetLimitUsd is null -> no graph percentage
        val usageNoBudget = OpenAiApiUsage(spendUsd = 12.50, budgetLimitUsd = null, sourceStatus = SourceStatus.LIVE)
        assertTrue(usageNoBudget.isConfigured)
        val hasBudget = usageNoBudget.budgetLimitUsd != null && usageNoBudget.budgetLimitUsd!! > 0
        assertFalse(hasBudget)

        // Unconfigured API: spendUsd is null
        val usageUnconfigured = OpenAiApiUsage(spendUsd = null, budgetLimitUsd = 100.0, sourceStatus = SourceStatus.UNAVAILABLE)
        assertFalse(usageUnconfigured.isConfigured)
    }

    @Test
    fun testClaudeGptPoolPercentageStates() {
        // 0% remaining
        val pct0 = 0
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(pct0), 0.001f)

        // Partial 67% remaining
        val pct67 = 67
        assertEquals(0.67f, ColumnLayoutCalculator.clampPercent(pct67), 0.001f)

        // 100% remaining
        val pct100 = 100
        assertEquals(1.0f, ColumnLayoutCalculator.clampPercent(pct100), 0.001f)

        // Null remaining
        val pctNull: Int? = null
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(pctNull), 0.001f)
    }

    @Test
    fun testVerticalColumnBoundsForCodexAndClaude() {
        val widthPx = 140
        val heightPx = 90
        val columnCount = 5
        val spacing = 5.0f

        val colWidth = ColumnLayoutCalculator.calculateColumnWidth(widthPx, columnCount, spacing)
        // 5 columns, 4 gaps of 5px = 20px. Available 120px / 5 = 24px
        assertEquals(24.0f, colWidth, 0.01f)

        // Column tracks bounds check
        for (i in 0 until columnCount) {
            val bounds = ColumnLayoutCalculator.calculateTrackBounds(i, widthPx, heightPx, columnCount, spacing)
            assertEquals(2.0f, bounds.top, 0.001f)
            assertEquals(88.0f, bounds.bottom, 0.001f)
            assertEquals(colWidth, bounds.right - bounds.left, 0.01f)
        }

        // Fill height check: 0% -> bottom, 50% -> halfway, 100% -> top
        val bottomY = ColumnLayoutCalculator.calculateBaselineY(heightPx)
        val top0 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 0)
        val top50 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 50)
        val top100 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 100)

        assertEquals(bottomY, top0, 0.001f)
        assertEquals(45.0f, top50, 0.001f)
        assertEquals(2.0f, top100, 0.001f)
    }
}
