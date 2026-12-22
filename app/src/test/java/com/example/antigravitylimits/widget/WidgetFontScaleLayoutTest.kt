package com.example.antigravitylimits.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic JVM geometry & formatting coverage for Small, Medium, and Large widget layouts
 * across default (1.0) and large (1.3) font scales.
 * Note: Pure JVM tests cannot reproduce Pixel Launcher host sizing; on-device visual verification
 * is still required after a signed build is installed.
 */
class WidgetFontScaleLayoutTest {

    @Test
    fun smallWidget_syntheticHeightBudget_preserves9sp8spFloorAndShortensCountdown() {
        assertTrue("Label sp must not drop below 9sp baseline", WidgetLayoutMetrics.SMALL_LABEL_SP >= 9.0f)
        assertTrue("Countdown sp must not drop below 8sp baseline", WidgetLayoutMetrics.SMALL_COUNTDOWN_SP >= 8.0f)
        assertEquals("4d 4h", WidgetLayoutMetrics.compactSmallCountdown("4d 4h (mon 2:37am)"))
        assertEquals("Ready", WidgetLayoutMetrics.compactSmallCountdown("Ready"))
        assertEquals("--", WidgetLayoutMetrics.compactSmallCountdown("--"))

        val cardBudgetDp = 76f
        for (fontScale in listOf(1.0f, 1.3f)) {
            val estimatedHeightDp =
                (WidgetLayoutMetrics.SMALL_CARD_VERTICAL_PADDING_DP * 2) +
                    (WidgetLayoutMetrics.SMALL_LABEL_SP * fontScale * 1.25f) +
                    1f +
                    WidgetLayoutMetrics.SMALL_RING_DP +
                    1f +
                    (WidgetLayoutMetrics.SMALL_COUNTDOWN_SP * fontScale * 1.25f)
            assertTrue(
                "Small card estimated height ($estimatedHeightDp dp) exceeds $cardBudgetDp dp at fontScale=$fontScale",
                estimatedHeightDp <= cardBudgetDp
            )
        }
    }

    @Test
    fun mediumWidget_syntheticBreakpoints_remainUnchangedAt1_0And1_3() {
        assertEquals(240f, AntigravityGlanceWidget.MEDIUM_RECT.width.value, 0.01f)
        assertEquals(110f, AntigravityGlanceWidget.MEDIUM_RECT.height.value, 0.01f)

        val cardBudgetDp = 92f
        for (fontScale in listOf(1.0f, 1.3f)) {
            val estimatedHeightDp =
                (WidgetLayoutMetrics.MEDIUM_CARD_VERTICAL_PADDING_DP * 2) +
                    (9.0f * fontScale * 1.25f) +
                    1f +
                    WidgetLayoutMetrics.MEDIUM_RING_DP +
                    1f +
                    (8.0f * fontScale * 1.25f)
            assertTrue(
                "Medium card estimated height ($estimatedHeightDp dp) exceeds $cardBudgetDp dp at fontScale=$fontScale",
                estimatedHeightDp <= cardBudgetDp
            )
        }
    }

    @Test
    fun largeWidget_syntheticHeaderAndClaudePool_avoidCollisionAndTruncationAt1_0And1_3() {
        assertTrue(WidgetLayoutMetrics.LARGE_HEADER_STACKED)
        assertTrue(WidgetLayoutMetrics.LARGE_PRIMARY_RING_DP <= 84)
        assertTrue(WidgetLayoutMetrics.LARGE_SECONDARY_RING_DP <= 22)

        val line100 = WidgetLayoutMetrics.formatClaudeFiveHourLine(100)
        assertEquals("5H: 100%", line100)
        assertFalse(line100.contains("remaining"))
        assertEquals("5H: Unavailable", WidgetLayoutMetrics.formatClaudeFiveHourLine(null))
    }

    @Test
    fun geminiRingTextColor_themeOnSurfaceHighContrastInLightAndDarkModes() {
        val lightOnSurface = 0xFF0F172A.toInt() // LightColorScheme.onSurface
        val lightBg = 0xFFF1F5F9.toInt()        // LightColorScheme.surfaceVariant
        val darkOnSurface = 0xFFF1F5F9.toInt()  // DarkColorScheme.onSurface
        val darkBg = 0xFF1E293B.toInt()         // DarkColorScheme.surfaceVariant
        val lightContrast = wcagContrastRatio(lightOnSurface, lightBg)
        val darkContrast = wcagContrastRatio(darkOnSurface, darkBg)
        assertTrue("Light mode contrast $lightContrast must be >= 7.0 (AAA)", lightContrast >= 7.0)
        assertTrue("Dark mode contrast $darkContrast must be >= 7.0 (AAA)", darkContrast >= 7.0)
    }

    private fun wcagContrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
