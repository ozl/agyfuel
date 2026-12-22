package com.example.antigravitylimits

import com.example.antigravitylimits.widget.ColumnLayoutCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColumnRendererTest {

    @Test
    fun testPercentageClamping() {
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(null), 0.001f)
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(-25), 0.001f)
        assertEquals(0.0f, ColumnLayoutCalculator.clampPercent(0), 0.001f)
        assertEquals(0.5f, ColumnLayoutCalculator.clampPercent(50), 0.001f)
        assertEquals(1.0f, ColumnLayoutCalculator.clampPercent(100), 0.001f)
        assertEquals(1.0f, ColumnLayoutCalculator.clampPercent(150), 0.001f)
    }

    @Test
    fun testSharedBaselineAndUpwardGrowth() {
        val heightPx = 80
        val baselineY = ColumnLayoutCalculator.calculateBaselineY(heightPx)
        val topY = ColumnLayoutCalculator.calculateTopY()
        val fullHeight = ColumnLayoutCalculator.calculateFullHeight(heightPx)

        assertEquals(78.0f, baselineY, 0.001f)
        assertEquals(2.0f, topY, 0.001f)
        assertEquals(76.0f, fullHeight, 0.001f)

        // Upward growth: 0% filledTop is at baseline (no height)
        val top0 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 0)
        assertEquals(78.0f, top0, 0.001f)

        // 50% filledTop is halfway up
        val top50 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 50)
        assertEquals(40.0f, top50, 0.001f)

        // 100% filledTop reaches topY (2.0)
        val top100 = ColumnLayoutCalculator.calculateFilledTopY(heightPx, 100)
        assertEquals(2.0f, top100, 0.001f)

        // Monotonic upward progression
        assertTrue(top0 > top50)
        assertTrue(top50 > top100)
    }

    @Test
    fun testColumnSpacingAndTrackBounds() {
        val widthPx = 280
        val heightPx = 80
        val columnCount = 7
        val spacing = 5.0f
        val colWidth = ColumnLayoutCalculator.calculateColumnWidth(widthPx, columnCount, spacing)

        // 7 columns with 6 gaps of 5px = 30px spacing. Available = 250px / 7 = 35.714px
        assertEquals(35.714f, colWidth, 0.01f)

        for (i in 0 until columnCount) {
            val bounds = ColumnLayoutCalculator.calculateTrackBounds(i, widthPx, heightPx, columnCount, spacing)
            assertEquals(2.0f, bounds.top, 0.001f)
            assertEquals(78.0f, bounds.bottom, 0.001f)
            assertEquals(colWidth, bounds.right - bounds.left, 0.01f)
            if (i > 0) {
                val prevBounds = ColumnLayoutCalculator.calculateTrackBounds(i - 1, widthPx, heightPx, columnCount, spacing)
                assertEquals(spacing, bounds.left - prevBounds.right, 0.01f)
            }
        }
    }

    @Test
    fun testColorSeparation() {
        // Dark theme: 5H is Green (0xFF00FF66), Weekly is Cyan (0xFF00E5FF)
        val (greenDark, greenTrackDark) = ColumnLayoutCalculator.getColumnColors(isDark = true, isWeekly = false)
        val (cyanDark, cyanTrackDark) = ColumnLayoutCalculator.getColumnColors(isDark = true, isWeekly = true)

        assertEquals(0xFF00FF66.toInt(), greenDark)
        assertEquals(0x3300FF66.toInt(), greenTrackDark)
        assertEquals(0xFF00E5FF.toInt(), cyanDark)
        assertEquals(0x3300E5FF.toInt(), cyanTrackDark)
        assertTrue(greenDark != cyanDark)
        assertTrue(greenTrackDark != cyanTrackDark)

        // Light theme: 5H is Emerald Green (0xFF059669), Weekly is Sky Cyan (0xFF0284C7)
        val (greenLight, greenTrackLight) = ColumnLayoutCalculator.getColumnColors(isDark = false, isWeekly = false)
        val (cyanLight, cyanTrackLight) = ColumnLayoutCalculator.getColumnColors(isDark = false, isWeekly = true)

        assertEquals(0xFF059669.toInt(), greenLight)
        assertEquals(0x26059669.toInt(), greenTrackLight)
        assertEquals(0xFF0284C7.toInt(), cyanLight)
        assertEquals(0x260284C7.toInt(), cyanTrackLight)
        assertTrue(greenLight != cyanLight)
    }
}
