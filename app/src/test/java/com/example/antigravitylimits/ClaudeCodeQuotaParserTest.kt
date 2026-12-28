package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.BridgeQuotaParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeCodeQuotaParserTest {

    @Test
    fun parseClaudeCodeLimits_livePayloadPopulatesWindowsAndWidgetSummary() {
        val payload = """
            {
              "schema_version": 1,
              "observed_at_epoch_ms": 1766650000000,
              "source_status": "LIVE",
              "source": "claude_oauth",
              "plan": "Max",
              "five_hour": {
                "available": true,
                "remaining_percentage": 82,
                "reset_at_epoch_ms": 1766664000000,
                "source_status": "LIVE"
              },
              "weekly": {
                "available": true,
                "remaining_percentage": 64,
                "reset_at_epoch_ms": 1767100000000,
                "source_status": "LIVE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseClaudeCodeLimits(payload)

        assertTrue(parsed.hasAnyWindow)
        assertEquals(SourceStatus.LIVE, parsed.sourceStatus)
        assertEquals("Claude Code · Max", parsed.widgetTitle())
        assertEquals(listOf("5H 82%", "Wk 64%"), parsed.widgetRows())
        assertEquals(64, parsed.primaryChartPercent())
    }

    @Test
    fun parseClaudeCodeLimits_unavailablePayloadFailsClosed() {
        val payload = """
            {
              "schema_version": 1,
              "observed_at_epoch_ms": 1766650000000,
              "source_status": "UNAVAILABLE",
              "source": "None",
              "plan": null,
              "five_hour": { "available": false, "remaining_percentage": null },
              "weekly": { "available": false, "remaining_percentage": null }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseClaudeCodeLimits(payload)

        assertFalse(parsed.hasAnyWindow)
        assertEquals(SourceStatus.UNAVAILABLE, parsed.sourceStatus)
        assertNull(parsed.primaryChartPercent())
    }
}
