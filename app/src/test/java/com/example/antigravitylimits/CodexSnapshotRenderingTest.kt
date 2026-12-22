package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.model.WorkCodexWindow
import com.example.antigravitylimits.data.repository.BridgeQuotaParser
import com.example.antigravitylimits.data.repository.QuotaRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexSnapshotRenderingTest {

    @Test
    fun noSnapshotOrNullPercentRendersUnavailableNeverZero() {
        val json = """
            {
              "observed_at_epoch_ms": 1796600000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": null,
                "reset_at_epoch_ms": null,
                "captured_at_epoch_ms": null,
                "source": "None",
                "source_status": "UNKNOWN"
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(json)
        assertEquals(SourceStatus.UNAVAILABLE, parsed.planLimits.sourceStatus)
        assertNull(parsed.planLimits.remainingPercent)
        assertFalse(parsed.planLimits.isAvailable)
        assertEquals("Unavailable", parsed.planLimits.widgetPrimaryText())
        assertNotEquals("0% rem", parsed.planLimits.widgetPrimaryText())
        assertEquals("UNAVAILABLE", parsed.planLimits.dashboardStatusBadge())
        assertEquals("Reset --", parsed.planLimits.widgetSubtitle("--", "< 1m"))
    }

    @Test
    fun validRecordedSnapshotShowsPercentResetAndManualSourceLabel() {
        val resetMs = 1796610000000L
        val capturedMs = 1796600000000L
        val json = """
            {
              "observed_at_epoch_ms": $capturedMs,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 64,
                "reset_at_epoch_ms": $resetMs,
                "captured_at_epoch_ms": $capturedMs,
                "source": "Operator CLI",
                "source_status": "LIVE"
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(json)
        val plan = parsed.planLimits
        assertTrue(plan.isAvailable)
        assertEquals(64, plan.remainingPercent)
        assertEquals(resetMs, plan.resetTimestampEpochMs)
        assertEquals(capturedMs, plan.capturedAtEpochMs)
        assertEquals("MANUAL SNAPSHOT", plan.dashboardStatusBadge())
        assertEquals("64% rem", plan.widgetPrimaryText())
        assertTrue(plan.widgetSubtitle("2h", "1m").contains("Manual"))
    }

    @Test
    fun exhaustedZeroPercentIsDistinctFromUnavailable() {
        val json = """
            {
              "observed_at_epoch_ms": 1796600000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 0,
                "reset_at_epoch_ms": 1796610000000,
                "captured_at_epoch_ms": 1796600000000,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "LIVE"
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(json)
        val plan = parsed.planLimits
        assertTrue(plan.isAvailable)
        assertEquals(0, plan.remainingPercent)
        assertEquals("0% rem", plan.widgetPrimaryText())
        assertEquals("MANUAL SNAPSHOT", plan.dashboardStatusBadge())
    }

    @Test
    fun expiredSnapshotRendersVisiblyStaleNotLive() {
        val json = """
            {
              "observed_at_epoch_ms": 1796600000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 35,
                "reset_at_epoch_ms": 1796590000000,
                "captured_at_epoch_ms": 1796580000000,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "STALE"
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(json)
        val plan = parsed.planLimits
        assertEquals(SourceStatus.STALE, plan.sourceStatus)
        assertEquals("STALE SNAPSHOT", plan.dashboardStatusBadge())
        assertEquals("35% rem · Stale", plan.widgetPrimaryText())
        assertTrue(plan.widgetSubtitle("--", "2h").startsWith("Stale ·"))
    }

    @Test
    fun codexFieldsRemainSeparateFromAntigravityQuotaAndOpenAiSpend() {
        val codexJson = """
            {
              "observed_at_epoch_ms": 1796600000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 72,
                "reset_at_epoch_ms": 1796610000000,
                "captured_at_epoch_ms": 1796600000000,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "LIVE"
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()
        val parsedCodex = BridgeQuotaParser.parseCodex(codexJson)
        assertEquals(72, parsedCodex.planLimits.remainingPercent)
        assertFalse(parsedCodex.apiUsage.isConfigured)
        assertNull(parsedCodex.apiUsage.spendUsd)

        val nowMs = System.currentTimeMillis() - 10_000L
        val quotaJson = """
            {
              "schema_version": 1,
              "source": "Synthetic Bridge",
              "tier_name": "Antigravity",
              "active_model": "Gemini 3 Pro",
              "observed_at_epoch_ms": $nowMs,
              "source_status": "LIVE",
              "gemini": {
                "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": ${nowMs + 18_000_000L} },
                "weekly": { "available": true, "remaining_percentage": 77, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              },
              "claude_gpt": {
                "five_hour": { "available": false, "remaining_percentage": null, "reset_at_epoch_ms": null },
                "weekly": { "available": true, "remaining_percentage": 0, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              }
            }
        """.trimIndent()
        val parsedQuota = BridgeQuotaParser.parse(quotaJson)
        assertEquals(100, parsedQuota.geminiQuota?.fiveHour?.remainingPercent)
        assertEquals(77, parsedQuota.geminiQuota?.weekly?.remainingPercent)
        assertFalse(parsedQuota.codexState.planLimits.isAvailable)
        assertNull(parsedQuota.codexState.planLimits.remainingPercent)
        assertFalse(parsedQuota.codexState.apiUsage.isConfigured)
    }

    @Test
    fun mergeManualCodexSnapshotsPreservesLocalManualWhenBridgeUnavailable() {
        val nowMs = 1796600000000L
        val bridgeUnavailable = CodexLimitsState(
            planLimits = CodexPlanLimits(remainingPercent = null, source = "None", sourceStatus = SourceStatus.UNAVAILABLE),
            sourceStatus = SourceStatus.LIVE
        )

        // 1. Valid local manual snapshot preserved as LIVE
        val manualLive = CodexPlanLimits(
            remainingPercent = 64,
            resetTimestampEpochMs = nowMs + 7_200_000L,
            capturedAtEpochMs = nowMs - 60_000L,
            source = "Manual Snapshot",
            sourceStatus = SourceStatus.LIVE
        )
        val mergedLive = QuotaRepository.mergeManualCodexSnapshots(bridgeUnavailable, manualLive, null, nowMs)
        assertEquals(64, mergedLive.planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, mergedLive.planLimits.sourceStatus)

        // 2. Exhausted 0% manual snapshot preserved distinct from unavailable
        val manualZero = manualLive.copy(remainingPercent = 0)
        val mergedZero = QuotaRepository.mergeManualCodexSnapshots(bridgeUnavailable, manualZero, null, nowMs)
        assertEquals(0, mergedZero.planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, mergedZero.planLimits.sourceStatus)

        // 3. Past-reset manual snapshot marked STALE
        val manualExpired = manualLive.copy(resetTimestampEpochMs = nowMs - 1_000L)
        val mergedStale = QuotaRepository.mergeManualCodexSnapshots(bridgeUnavailable, manualExpired, null, nowMs)
        assertEquals(64, mergedStale.planLimits.remainingPercent)
        assertEquals(SourceStatus.STALE, mergedStale.planLimits.sourceStatus)

        // 4. No manual snapshot stays UNAVAILABLE (never 0%)
        val mergedNone = QuotaRepository.mergeManualCodexSnapshots(bridgeUnavailable, null, null, nowMs)
        assertNull(mergedNone.planLimits.remainingPercent)
        assertEquals(SourceStatus.UNAVAILABLE, mergedNone.planLimits.sourceStatus)

        // 5. Bridge LIVE snapshot wins over local manual snapshot
        val bridgeLive = CodexLimitsState(
            planLimits = CodexPlanLimits(
                remainingPercent = 88,
                resetTimestampEpochMs = nowMs + 7_200_000L,
                capturedAtEpochMs = nowMs,
                source = "Manual Codex snapshot via bridge",
                sourceStatus = SourceStatus.LIVE
            ),
            sourceStatus = SourceStatus.LIVE
        )
        val mergedBridgeWins = QuotaRepository.mergeManualCodexSnapshots(bridgeLive, manualLive, null, nowMs)
        assertEquals(88, mergedBridgeWins.planLimits.remainingPercent)
        assertEquals("Manual Codex snapshot via bridge", mergedBridgeWins.planLimits.source)
    }

    @Test
    fun workCodexV2ParsingFreshStaleNullZeroAndLegacyCompatibility() {
        val v2Json = """
            {
              "observed_at_epoch_ms": 1800000000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 21,
                "reset_at_epoch_ms": null,
                "captured_at_epoch_ms": 1800000000000,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "LIVE"
              },
              "work_codex_snapshot": {
                "schema_version": 2,
                "captured_at_epoch_ms": 1800000000000,
                "plan": "Plus",
                "work_codex": {
                  "five_hour": { "remaining_percentage": 97, "reset_at_epoch_ms": null, "source_status": "LIVE" },
                  "weekly": { "remaining_percentage": 21, "reset_at_epoch_ms": 1800400000000, "source_status": "STALE" }
                },
                "dot_daily": { "remaining_percentage": 0, "reset_at_epoch_ms": null, "source_status": "LIVE" }
              },
              "openai_api": {
                "spend_usd": null,
                "budget_limit_usd": null,
                "source_status": "UNAVAILABLE"
              }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(v2Json)
        val wc = parsed.workCodex
        assertTrue(wc.hasAnyWindow)
        assertEquals("Plus", wc.plan)
        assertEquals(97, wc.fiveHour.remainingPercent)
        assertEquals("97%", wc.fiveHour.formattedValue())
        assertEquals(21, wc.weekly.remainingPercent)
        assertEquals(SourceStatus.STALE, wc.weekly.sourceStatus)
        assertEquals("21% · Stale", wc.weekly.formattedValue())
        assertEquals(0, wc.dotDaily.remainingPercent)
        assertEquals("0%", wc.dotDaily.formattedValue())
        assertEquals("5H 97% · Wk 21% Stale", wc.compactSummaryText())
        assertEquals("5H 97% · Wk 21% Stale", wc.expandedSummaryText())

        val unavailable = WorkCodexWindow()
        assertEquals("5H Unavailable", unavailable.compactToken("5H"))
        assertEquals("Dot 0%", wc.dotDaily.compactToken("Dot"))
        val withUnavailableFiveHour = wc.copy(fiveHour = unavailable)
        assertEquals("5H Unavailable · Wk 21% Stale", withUnavailableFiveHour.compactSummaryText())
        assertEquals("5H Unavailable · Wk 21% Stale", withUnavailableFiveHour.expandedSummaryText())
        assertEquals("0%", wc.dotDaily.formattedValue())
        val zeroWeekly = wc.copy(weekly = wc.weekly.copy(remainingPercent = 0, sourceStatus = SourceStatus.LIVE))
        assertEquals("5H 97% · Wk 0%", zeroWeekly.compactSummaryText())
        assertEquals("5H 97% · Wk 0%", zeroWeekly.expandedSummaryText())
        assertFalse(parsed.apiUsage.isConfigured)

        // Legacy payload without work_codex_snapshot still parses cleanly
        val legacyJson = """
            {
              "observed_at_epoch_ms": 1800000000000,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 55,
                "reset_at_epoch_ms": null,
                "captured_at_epoch_ms": 1800000000000,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "LIVE"
              },
              "openai_api": { "spend_usd": null, "budget_limit_usd": null, "source_status": "UNAVAILABLE" }
            }
        """.trimIndent()
        val parsedLegacy = BridgeQuotaParser.parseCodex(legacyJson)
        assertFalse(parsedLegacy.workCodex.hasAnyWindow)
        assertEquals(55, parsedLegacy.planLimits.remainingPercent)
    }

    @Test
    fun workCodexWidgetRowsCompactAndExpandedCoverFreshStaleUnavailableAndZero() {
        val snap = com.example.antigravitylimits.data.model.WorkCodexSnapshot(
            plan = "Plus",
            capturedAtEpochMs = 1800000000000L,
            fiveHour = com.example.antigravitylimits.data.model.WorkCodexWindow(99, null, SourceStatus.STALE),
            weekly = com.example.antigravitylimits.data.model.WorkCodexWindow(0, null, SourceStatus.LIVE),
            dotDaily = com.example.antigravitylimits.data.model.WorkCodexWindow(null, null, SourceStatus.UNAVAILABLE)
        )
        assertEquals("Work/Codex · Plus", snap.widgetTitle())
        assertEquals(listOf("5H 99% Stale", "Wk 0%"), snap.widgetRows(isCompact = true))
        assertEquals(listOf("5H 99% Stale", "Wk 0%"), snap.widgetRows(isCompact = false))
        assertEquals(0, snap.primaryChartPercent())
    }

    @Test
    fun widgetsOmitDotWhenNoValidCodexQuotaIsAvailable() {
        val dotOnly = com.example.antigravitylimits.data.model.WorkCodexSnapshot(
            plan = "Plus",
            capturedAtEpochMs = 1800000000000L,
            fiveHour = com.example.antigravitylimits.data.model.WorkCodexWindow(null, null, SourceStatus.UNAVAILABLE),
            weekly = com.example.antigravitylimits.data.model.WorkCodexWindow(null, null, SourceStatus.UNAVAILABLE),
            dotDaily = com.example.antigravitylimits.data.model.WorkCodexWindow(85, null, SourceStatus.LIVE)
        )
        assertFalse(dotOnly.hasAnyWindow)
        assertEquals("Unavailable", dotOnly.compactSummaryText())
        assertEquals("Unavailable", dotOnly.expandedSummaryText())
        assertTrue(dotOnly.widgetRows(isCompact = false).none { it.contains("Dot", ignoreCase = true) })
        assertEquals(null, dotOnly.primaryChartPercent())
    }
}
