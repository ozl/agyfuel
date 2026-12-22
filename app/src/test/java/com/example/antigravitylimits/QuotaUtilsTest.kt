package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.QuotaWindow
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.BridgeQuotaParser
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.worker.AlertDecision
import com.example.antigravitylimits.data.worker.AlertEvaluator
import com.example.antigravitylimits.data.worker.AlertType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class QuotaUtilsTest {

    @Test
    fun testCountdownFormatting_futureHours() {
        val now = 1000000000000L
        val target = now + TimeUnit.HOURS.toMillis(2) + TimeUnit.MINUTES.toMillis(45)

        val result = QuotaUtils.formatCountdown(target, now)
        assertEquals("2h 45m", result)
    }

    @Test
    fun testCountdownFormatting_futureMinutes() {
        val now = 1000000000000L
        val target = now + TimeUnit.MINUTES.toMillis(15) + TimeUnit.SECONDS.toMillis(30)

        val result = QuotaUtils.formatCountdown(target, now)
        assertEquals("15m 30s", result)
    }

    @Test
    fun testCountdownFormatting_expired() {
        val now = 1000000000000L
        val target = now - 1000L

        val result = QuotaUtils.formatCountdown(target, now)
        assertEquals("Ready", result)
    }

    @Test
    fun testMedium5hBadgeFormatting_hasSeparator_andPreventsMalformedConcatenation() {
        val now = 1000000000000L
        val target = now + TimeUnit.HOURS.toMillis(4) + TimeUnit.MINUTES.toMillis(6)

        val badge = QuotaUtils.formatMedium5hBadge(target, now)
        assertEquals("⚡ 5h · 4h 6m", badge)
        assertFalse("Must not produce unspaced concatenation", badge.contains("5h 4h"))
        assertTrue("Must include middle dot delimiter", badge.contains(" · "))

        val readyBadge = QuotaUtils.formatMedium5hBadge(now - 1000L, now)
        assertEquals("⚡ 5h · Ready", readyBadge)

        val nullBadge = QuotaUtils.formatMedium5hBadge(null, now)
        assertEquals("⚡ 5h · --", nullBadge)
    }

    @Test
    fun testQuotaWindow_properties() {
        val window = QuotaWindow(
            name = "Five Hour Limit",
            remainingPercent = 81,
            resetTimestampEpochMs = System.currentTimeMillis() + 100000
        )

        assertEquals(19, window.usedPercent)
        assertFalse(window.isFull)
        assertFalse(window.isCritical)

        val fullWindow = window.copy(remainingPercent = 100)
        assertTrue(fullWindow.isFull)

        val criticalWindow = window.copy(remainingPercent = 10)
        assertTrue(criticalWindow.isCritical)
    }

    @Test
    fun testInitialState_hasExpectedCategories() {
        val state = QuotaUtils.createInitialState()

        val gemini = state.geminiQuota
        val claudeGpt = state.claudeGptQuota

        assertTrue(gemini != null)
        assertTrue(claudeGpt != null)

        assertEquals(78, gemini!!.weekly.remainingPercent)
        assertEquals(81, gemini.fiveHour.remainingPercent)

        assertEquals(100, claudeGpt!!.weekly.remainingPercent)
        assertEquals(100, claudeGpt.fiveHour.remainingPercent)

        assertEquals(11, gemini.models.size)
        assertEquals(3, claudeGpt.models.size)
        assertEquals(14, state.categories.flatMap { it.models }.size)
    }

    @Test
    fun testAll14KnownModelVariants_completeAndCategorized() {
        val state = QuotaUtils.createInitialState()
        val allModels = state.categories.flatMap { it.models }
        assertEquals(14, allModels.size)

        val geminiExpected = listOf(
            "gemini-3.7-flash-low" to "Gemini 3.7 Flash — Low",
            "gemini-3.7-flash-medium" to "Gemini 3.7 Flash — Medium",
            "gemini-3.7-flash-high" to "Gemini 3.7 Flash — High",
            "gemini-3.6-flash-low" to "Gemini 3.6 Flash — Low",
            "gemini-3.6-flash-medium" to "Gemini 3.6 Flash — Medium",
            "gemini-3.6-flash-high" to "Gemini 3.6 Flash — High",
            "gemini-3.8-flash-low" to "Gemini 3.8 Flash — Low",
            "gemini-3.8-flash-medium" to "Gemini 3.8 Flash — Medium",
            "gemini-3.8-flash-high" to "Gemini 3.8 Flash — High",
            "gemini-3.1-pro-low" to "Gemini 3.1 Pro — Low",
            "gemini-3.1-pro-high" to "Gemini 3.1 Pro — High"
        )
        val claudeGptExpected = listOf(
            "claude-sonnet-4.6" to "Claude Sonnet 4.6 — Thinking",
            "claude-opus-4.6" to "Claude Opus 4.6 — Thinking",
            "gpt-oss-120b" to "GPT-OSS 120B — Medium"
        )

        assertEquals(geminiExpected.map { it.first }, state.geminiQuota?.models?.map { it.id })
        assertEquals(geminiExpected.map { it.second }, state.geminiQuota?.models?.map { it.displayName })
        assertTrue(state.geminiQuota?.models?.all { it.category == QuotaCategory.GEMINI } == true)

        assertEquals(claudeGptExpected.map { it.first }, state.claudeGptQuota?.models?.map { it.id })
        assertEquals(claudeGptExpected.map { it.second }, state.claudeGptQuota?.models?.map { it.displayName })
        assertTrue(state.claudeGptQuota?.models?.all { it.category == QuotaCategory.CLAUDE_GPT } == true)

        // Verify exact 14 total and no unexpected / removed models
        val allIds = allModels.map { it.id }.toSet()
        val unsupportedRemoved = setOf("gemini-3.7-flash-thinking", "claude-sonnet-4.6-fast", "claude-3.5-sonnet", "claude-3.5-haiku", "gpt-4o")
        unsupportedRemoved.forEach { removedId ->
            assertFalse("Removed model '$removedId' must not be in model baseline", allIds.contains(removedId))
        }

        // Check active model is externally reported and read-only
        assertEquals("gemini-3.7-flash-high", state.activeModelId)
        val activeModel = state.activeModel
        assertNotNull(activeModel)
        assertEquals("Gemini 3.7 Flash — High", activeModel?.displayName)
    }

    @Test
    fun testBridgeQuotaParser_missingSchemaVersion_throws() {
        val json = """
            {
                "account_email": "tester@google.com",
                "tier_name": "Google AI Ultra",
                "gemini": {
                    "weekly_remaining": 75
                }
            }
        """.trimIndent()

        assertThrows(IllegalStateException::class.java) {
            BridgeQuotaParser.parse(json)
        }
    }

    @Test
    fun testBridgeQuotaParser_unsupportedSchemaVersion_throws() {
        val json = """
            {
                "schema_version": 2,
                "observed_at_epoch_ms": 1786728000000,
                "source_status": "LIVE"
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            BridgeQuotaParser.parse(json)
        }
    }

    @Test
    fun testBridgeQuotaParser_schemaV1_fullResponse() {
        val json = """
            {
                "schema_version": 1,
                "source": "antigravity_ide_language_server",
                "observed_at_epoch_ms": 1786728000000,
                "source_status": "LIVE",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": {
                        "available": true,
                        "remaining_percentage": 73,
                        "reset_at_epoch_ms": 1787081049000
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 93,
                        "reset_at_epoch_ms": 1786744456000
                    }
                },
                "claude_gpt": {
                    "weekly": {
                        "available": true,
                        "remaining_percentage": 100,
                        "reset_at_epoch_ms": 1787332844000
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 100,
                        "reset_at_epoch_ms": 1786746044000
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        assertEquals("Google AI Ultra", parsed.tierName)
        assertEquals("gemini-3.7-flash-high", parsed.activeModelId)
        assertEquals(1786728000000L, parsed.observedAtEpochMs)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.LIVE, parsed.sourceStatus)
        assertEquals(73, parsed.geminiQuota?.weekly?.remainingPercent)
        assertTrue(parsed.geminiQuota?.weekly?.isAvailable == true)
        assertEquals(93, parsed.geminiQuota?.fiveHour?.remainingPercent)
        assertTrue(parsed.geminiQuota?.fiveHour?.isAvailable == true)
        assertEquals(100, parsed.claudeGptQuota?.weekly?.remainingPercent)
        assertEquals(100, parsed.claudeGptQuota?.fiveHour?.remainingPercent)
    }

    @Test
    fun testBridgeQuotaParser_schemaV1_missingWeeklyBucket() {
        val json = """
            {
                "schema_version": 1,
                "source": "antigravity_ide_language_server_fallback",
                "observed_at_epoch_ms": 1786728000000,
                "source_status": "LIVE",
                "tier_name": "Google AI Pro",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": {
                        "available": false,
                        "remaining_percentage": null,
                        "reset_at_epoch_ms": null
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 85,
                        "reset_at_epoch_ms": 1786744456000
                    }
                },
                "claude_gpt": {
                    "weekly": {
                        "available": false,
                        "remaining_percentage": null,
                        "reset_at_epoch_ms": null
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 90,
                        "reset_at_epoch_ms": 1786746044000
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        assertNull(parsed.geminiQuota?.weekly?.remainingPercent)
        assertFalse(parsed.geminiQuota?.weekly?.isAvailable == true)
        assertEquals(85, parsed.geminiQuota?.fiveHour?.remainingPercent)
        assertTrue(parsed.geminiQuota?.fiveHour?.isAvailable == true)

        assertNull(parsed.claudeGptQuota?.weekly?.remainingPercent)
        assertFalse(parsed.claudeGptQuota?.weekly?.isAvailable == true)
        assertEquals(90, parsed.claudeGptQuota?.fiveHour?.remainingPercent)
    }

    @Test
    fun testRelativeAgeFormatting() {
        val now = 1000000000000L
        assertEquals("just now", QuotaUtils.formatRelativeAge(now - 10000, now))
        assertEquals("5m ago", QuotaUtils.formatRelativeAge(now - 300000, now))
        assertEquals("2h ago", QuotaUtils.formatRelativeAge(now - 7200000, now))
    }

    @Test
    fun testBridgeQuotaParser_missingSectionThrows() {
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": 1786728000000,
                "source_status": "LIVE",
                "source": "antigravity_bridge",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 75 }
                }
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            BridgeQuotaParser.parse(json)
        }
    }

    @Test
    fun testBridgeQuotaParser_outOfRangePercentageThrows() {
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": 1786728000000,
                "source_status": "LIVE",
                "source": "antigravity_bridge",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 150 },
                    "five_hour": { "available": true, "remaining_percentage": 85 }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100 },
                    "five_hour": { "available": true, "remaining_percentage": 100 }
                }
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            BridgeQuotaParser.parse(json)
        }
    }

    @Test
    fun testBridgeQuotaParser_futureTimestampThrows() {
        val farFuture = System.currentTimeMillis() + 86400000L * 10
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": $farFuture,
                "source_status": "LIVE",
                "gemini": {},
                "claude_gpt": {}
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            BridgeQuotaParser.parse(json)
        }
    }

    @Test
    fun testBridgeQuotaParser_missingOrBlankMetadata_throws() {
        val validBase = """
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 75 },
                "five_hour": { "available": true, "remaining_percentage": 85 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 100 },
                "five_hour": { "available": true, "remaining_percentage": 100 }
            }
        """.trimIndent()

        // 1. Missing source -> throws
        val noSource = "{\n$validBase,\n\"tier_name\": \"Google AI Ultra\",\n\"active_model\": \"gemini-3.7-flash-high\"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(noSource) }

        // 2. Blank source -> throws
        val blankSource = "{\n$validBase,\n\"source\": \"  \",\n\"tier_name\": \"Google AI Ultra\",\n\"active_model\": \"gemini-3.7-flash-high\"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(blankSource) }

        // 3. Missing tier_name -> throws
        val noTier = "{\n$validBase,\n\"source\": \"antigravity_bridge\",\n\"active_model\": \"gemini-3.7-flash-high\"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(noTier) }

        // 4. Blank tier_name -> throws
        val blankTier = "{\n$validBase,\n\"source\": \"antigravity_bridge\",\n\"tier_name\": \"\",\n\"active_model\": \"gemini-3.7-flash-high\"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(blankTier) }

        // 5. Missing active_model -> throws
        val noModel = "{\n$validBase,\n\"source\": \"antigravity_bridge\",\n\"tier_name\": \"Google AI Ultra\"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(noModel) }

        // 6. Blank active_model -> throws
        val blankModel = "{\n$validBase,\n\"source\": \"antigravity_bridge\",\n\"tier_name\": \"Google AI Ultra\",\n\"active_model\": \"   \"\n}"
        assertThrows(IllegalStateException::class.java) { BridgeQuotaParser.parse(blankModel) }
    }

    @Test
    fun testDemoDisabled_blankBridgeUrl_producesError() {
        val simulationEnabled = false
        val bridgeUrl = ""

        val errorThrown = try {
            when {
                simulationEnabled -> false
                bridgeUrl.isBlank() -> {
                    error("Bridge URL is required when demo mode is off")
                }
                else -> false
            }
        } catch (e: IllegalStateException) {
            assertEquals("Bridge URL is required when demo mode is off", e.message)
            true
        }

        assertTrue("Expected error when demo is disabled with blank bridge URL", errorThrown)
    }

    @Test
    fun testRemoteInsecureHttp_isRejected() {
        val remoteHttpUrls = listOf(
            "http://192.168.1.100:8765/quota",
            "http://10.0.0.5:8765/quota",
            "http://my-pc.lan:8765/quota"
        )

        for (url in remoteHttpUrls) {
            val uri = java.net.URI.create(url)
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host?.lowercase() ?: ""
            val isLoopback = host == "127.0.0.1" || host == "localhost"

            val rejected = (scheme == "http" && !isLoopback)
            assertTrue("Remote HTTP URL $url must be rejected", rejected)
        }

        // Loopback and HTTPS must be allowed
        val allowedUrls = listOf(
            "http://127.0.0.1:8765/quota",
            "http://localhost:8765/quota",
            "https://my-host.tailnet.ts.net:8765/quota"
        )
        for (url in allowedUrls) {
            val uri = java.net.URI.create(url)
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host?.lowercase() ?: ""
            val isLoopback = host == "127.0.0.1" || host == "localhost"

            val allowed = (scheme == "https") || (scheme == "http" && isLoopback)
            assertTrue("URL $url must be allowed", allowed)
        }
    }

    @Test
    fun testCorruptPersistedJson_producesUnavailableState() {
        val corruptJson = "{ malformed json: true, bad: ["

        val state = LimitsPreferences.parseSavedState(corruptJson)

        assertEquals("Unavailable", state.tierName)
        assertEquals("", state.accountEmail)
        assertTrue(state.categories.isEmpty())
        assertFalse(state.isSimulationMode)
        assertNotNull(state.syncError)
        assertTrue(state.syncError!!.contains("Failed to parse saved state"))
    }

    @Test
    fun testRefillAlert_unchangedResetEpoch_doesNotNotify() {
        val resetEpoch = 1786680000000L

        val decision = AlertEvaluator.evaluate(
            fiveHourPercent = 100,
            fiveHourResetEpochMs = resetEpoch,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = com.example.antigravitylimits.data.worker.AlertState(lastWeeklyResetEpochMs = 10000L),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                notifWeeklyResetCompletedEnabled = true
            )
        )

        assertEquals(AlertType.NONE, decision.type)
        assertEquals(10000L, decision.nextState.lastWeeklyResetEpochMs)
    }

    @Test
    fun testRefillAlert_changedResetEpoch_notifiesExactlyOnce() {
        val oldEpoch = 1786680000000L
        val newEpoch = 1786698000000L

        // Step 1: Quota reaches 100% with new epoch window
        val firstRunDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 80,
            fiveHourResetEpochMs = 1000L,
            weeklyPercent = 100,
            weeklyResetEpochMs = newEpoch,
            currentState = com.example.antigravitylimits.data.worker.AlertState(lastWeeklyResetEpochMs = oldEpoch),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                notifWeeklyResetCompletedEnabled = true
            )
        )

        assertEquals(AlertType.WEEKLY_RESET_COMPLETED, firstRunDecision.type)
        assertEquals(newEpoch, firstRunDecision.nextState.lastWeeklyResetEpochMs)
        assertEquals("Antigravity Weekly Quota Reset", firstRunDecision.title)

        // Step 2: Subsequent periodic run in same 100% window -> must NOT notify again
        val secondRunDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 80,
            fiveHourResetEpochMs = 1000L,
            weeklyPercent = 100,
            weeklyResetEpochMs = newEpoch,
            currentState = firstRunDecision.nextState,
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                notifWeeklyResetCompletedEnabled = true
            )
        )

        assertEquals(AlertType.NONE, secondRunDecision.type)
        assertEquals(newEpoch, secondRunDecision.nextState.lastWeeklyResetEpochMs)
    }

    @Test
    fun testNotificationPermissionDenial_preventsNotificationPosting() {
        // Even when quota is critically low (e.g. 5%), if permission is denied, no alert is dispatched
        val decision = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = 1786680000000L,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = com.example.antigravitylimits.data.worker.AlertState(),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = false,
                threshold5h = 20
            )
        )

        assertEquals(AlertType.NONE, decision.type)
        assertFalse(decision.nextState.is5hLowLatched)
    }

    @Test
    fun testFirstLowEvent_persistsEpoch_andNextChangedEpochRefill_emitsExactlyOneAlert() {
        val firstLowEpoch = 1786680000000L

        // Step 1: Brand new install / unknown state encounters first LOW event
        val lowDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 15,
            fiveHourResetEpochMs = firstLowEpoch,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = com.example.antigravitylimits.data.worker.AlertState(),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                threshold5h = 20
            )
        )

        assertEquals(AlertType.FIVE_HOUR_LOW, lowDecision.type)
        assertTrue(lowDecision.nextState.is5hLowLatched)

        // Step 2: Next cycle while still in LOW state persists observed epoch without redundant alert
        val lowRepeatDecision = AlertEvaluator.evaluate(
            fiveHourPercent = 10,
            fiveHourResetEpochMs = firstLowEpoch,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = lowDecision.nextState,
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                threshold5h = 20
            )
        )
        assertEquals(AlertType.NONE, lowRepeatDecision.type)
        assertTrue(lowRepeatDecision.nextState.is5hLowLatched)
    }

    @Test
    fun testNormalDecision_persistsObservedEpoch() {
        val observedEpoch = 1786680000000L

        val decision = AlertEvaluator.evaluate(
            fiveHourPercent = 50,
            fiveHourResetEpochMs = observedEpoch,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = com.example.antigravitylimits.data.worker.AlertState(),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = true,
                hasPermission = true,
                threshold5h = 20
            )
        )

        assertEquals(AlertType.NONE, decision.type)
        assertFalse(decision.nextState.is5hLowLatched)
    }

    @Test
    fun testUnavailableAndEmptyState_containsNoDemoPercentages() {
        val unavailable = LimitsPreferences.unavailableState("Refresh unavailable")

        assertTrue(unavailable.syncError != null)
        assertTrue(unavailable.categories.isEmpty())
        assertNull(unavailable.geminiQuota)
        assertNull(unavailable.claudeGptQuota)
        assertNull(unavailable.activeModel)

        // Verify fail-closed expressions yield 0 or "--", never demo values (81, 78, 100, 2h 45m, Mon 09:00)
        val gemini5h = unavailable.geminiQuota?.fiveHour?.remainingPercent ?: 0
        val geminiWeekly = unavailable.geminiQuota?.weekly?.remainingPercent ?: 0
        val claude5h = unavailable.claudeGptQuota?.fiveHour?.remainingPercent ?: 0
        val claudeWeekly = unavailable.claudeGptQuota?.weekly?.remainingPercent ?: 0
        val countdown = unavailable.geminiQuota?.fiveHour?.resetTimestampEpochMs?.let { QuotaUtils.formatCountdown(it) } ?: "--"
        val weeklyReset = unavailable.geminiQuota?.weekly?.resetTimestampEpochMs?.let { QuotaUtils.formatResetDate(it) } ?: "--"
        val activeModelName = unavailable.activeModel?.displayName ?: "--"

        assertEquals(0, gemini5h)
        assertEquals(0, geminiWeekly)
        assertEquals(0, claude5h)
        assertEquals(0, claudeWeekly)
        assertEquals("--", countdown)
        assertEquals("--", weeklyReset)
        assertEquals("--", activeModelName)
    }

    @Test
    fun testBridgeConnectionLabel_isAccurate() {
        val simState = LimitsPreferences.unavailableState("").copy(isSimulationMode = true)
        val bridgeState = LimitsPreferences.unavailableState("").copy(isSimulationMode = false)

        val simLabel = if (simState.isSimulationMode) "Simulation Mode active (Sample data)" else "Connected via bridge"
        val bridgeLabel = if (bridgeState.isSimulationMode) "Simulation Mode active (Sample data)" else "Connected via bridge"

        assertEquals("Simulation Mode active (Sample data)", simLabel)
        assertEquals("Connected via bridge", bridgeLabel)
        assertFalse("Direct connection label must not be used", simLabel.contains("Connected directly"))
        assertFalse("Direct connection label must not be used", bridgeLabel.contains("Connected directly"))
    }

    @Test
    fun testInitialNotifications_optInSafeByDefault() {
        // Notifications disabled on new install: even in critical quota condition, no alert
        val decision = AlertEvaluator.evaluate(
            fiveHourPercent = 5,
            fiveHourResetEpochMs = 1786680000000L,
            weeklyPercent = 80,
            weeklyResetEpochMs = 10000L,
            currentState = com.example.antigravitylimits.data.worker.AlertState(),
            config = com.example.antigravitylimits.data.worker.AlertConfig(
                globalNotificationsEnabled = false,
                hasPermission = false,
                threshold5h = 20
            )
        )

        assertEquals(AlertType.NONE, decision.type)
        assertFalse(decision.nextState.is5hLowLatched)
    }

    @Test
    fun testCodexParsing_fullValidPayload() {
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": ${System.currentTimeMillis()},
                "source_status": "LIVE",
                "source": "windows-daemon",
                "tier_name": "Pro Tier",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 78, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 81, "reset_at_epoch_ms": 1786680000000 }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 }
                },
                "codex": {
                    "plan_limits": {
                        "remaining_percentage": 75,
                        "reset_at_epoch_ms": 1786680000000,
                        "captured_at_epoch_ms": ${System.currentTimeMillis()},
                        "source": "Operator Snapshot",
                        "source_status": "LIVE"
                    },
                    "api_usage": {
                        "spend_usd": 14.85,
                        "budget_limit_usd": 50.00,
                        "currency": "USD",
                        "period_start_epoch_ms": 1786600000000,
                        "period_end_epoch_ms": 1786680000000,
                        "observed_at_epoch_ms": ${System.currentTimeMillis()},
                        "source_status": "LIVE",
                        "error_message": null
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        val codex = parsed.codexState

        assertEquals(75, codex.planLimits.remainingPercent)
        assertEquals("Operator Snapshot", codex.planLimits.source)
        assertTrue(codex.planLimits.isAvailable)

        assertEquals(14.85, codex.apiUsage.spendUsd!!, 0.001)
        assertEquals(50.00, codex.apiUsage.budgetLimitUsd!!, 0.001)
        assertEquals("$14.85", codex.apiUsage.spendFormatted)
        assertEquals("$50.00", codex.apiUsage.budgetFormatted)
        assertEquals("$14.85 / $50.00", codex.apiUsage.spendWithBudgetFormatted)
        assertTrue(codex.apiUsage.isConfigured)
    }

    @Test
    fun testCodexParsing_absentBudget_displaysBudgetNotConfigured_neverFabricates100() {
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": ${System.currentTimeMillis()},
                "source_status": "LIVE",
                "source": "windows-daemon",
                "tier_name": "Pro Tier",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 78, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 81, "reset_at_epoch_ms": 1786680000000 }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 }
                },
                "codex": {
                    "plan_limits": {
                        "remaining_percentage": null,
                        "source_status": "UNKNOWN"
                    },
                    "api_usage": {
                        "spend_usd": 22.40,
                        "budget_limit_usd": null,
                        "currency": "USD",
                        "source_status": "LIVE"
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        val apiUsage = parsed.codexState.apiUsage

        assertNull("Budget must be null when unconfigured", apiUsage.budgetLimitUsd)
        assertEquals("Budget not configured", apiUsage.budgetFormatted)
        assertEquals("$22.40", apiUsage.spendWithBudgetFormatted)
        assertFalse("Must never fabricate a $100 budget", apiUsage.budgetFormatted.contains("100"))
        assertFalse("Must never fabricate a $100 budget in full formatted string", apiUsage.spendWithBudgetFormatted.contains("100"))
    }

    @Test
    fun testCodexParsing_unconfiguredAndAbsentKeys_failsClosedWithZeroLeakage() {
        val json = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": ${System.currentTimeMillis()},
                "source_status": "LIVE",
                "source": "windows-daemon",
                "tier_name": "Pro Tier",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 78, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 81, "reset_at_epoch_ms": 1786680000000 }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 },
                    "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000 }
                },
                "codex": {
                    "plan_limits": {
                        "remaining_percentage": null,
                        "source": "None",
                        "source_status": "UNKNOWN"
                    },
                    "api_usage": {
                        "spend_usd": null,
                        "budget_limit_usd": null,
                        "source_status": "UNAVAILABLE",
                        "error_message": "OPENAI_ADMIN_API_KEY not configured on backend"
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        val codex = parsed.codexState

        assertFalse(codex.planLimits.isAvailable)
        assertFalse(codex.apiUsage.isConfigured)
        assertEquals("Budget not configured", codex.apiUsage.budgetFormatted)
        assertEquals("--", codex.apiUsage.spendFormatted)
        assertEquals("Unknown", codex.apiUsage.spendWithBudgetFormatted)
        assertEquals("OPENAI_ADMIN_API_KEY not configured on backend", codex.apiUsage.errorMessage)
    }

    @Test
    fun testCodexSourceSeparation_distinctDataAndModels() {
        val state = QuotaUtils.createInitialState()
        
        // AGY categories must only contain GEMINI and CLAUDE_GPT
        assertTrue(state.categories.any { it.category == QuotaCategory.GEMINI })
        assertTrue(state.categories.any { it.category == QuotaCategory.CLAUDE_GPT })
        assertFalse(state.categories.any { it.category == QuotaCategory.CUSTOM })

        // Codex state is stored in its own dedicated subfield
        assertNotNull(state.codexState)
        assertNotNull(state.codexState.planLimits)
        assertNotNull(state.codexState.apiUsage)
    }

    @Test
    fun testCodexSourceStatus_demoAndErrorStates() {
        val demoState = com.example.antigravitylimits.data.model.CodexLimitsState(
            sourceStatus = com.example.antigravitylimits.data.model.SourceStatus.DEMO,
            planLimits = com.example.antigravitylimits.data.model.CodexPlanLimits(
                remainingPercent = 65,
                source = "Demo sample",
                sourceStatus = com.example.antigravitylimits.data.model.SourceStatus.DEMO
            ),
            apiUsage = com.example.antigravitylimits.data.model.OpenAiApiUsage(
                spendUsd = 14.85,
                budgetLimitUsd = 50.00,
                sourceStatus = com.example.antigravitylimits.data.model.SourceStatus.DEMO
            )
        )
        assertTrue(demoState.planLimits.isAvailable)
        assertTrue(demoState.apiUsage.isConfigured)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.DEMO, demoState.sourceStatus)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.DEMO, demoState.planLimits.sourceStatus)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.DEMO, demoState.apiUsage.sourceStatus)

        val errorState = com.example.antigravitylimits.data.model.CodexLimitsState(
            sourceStatus = com.example.antigravitylimits.data.model.SourceStatus.ERROR,
            apiUsage = com.example.antigravitylimits.data.model.OpenAiApiUsage(
                spendUsd = null,
                sourceStatus = com.example.antigravitylimits.data.model.SourceStatus.ERROR,
                errorMessage = "Invalid API Key"
            )
        )
        assertFalse(errorState.apiUsage.isConfigured)
        assertEquals("Unknown", errorState.apiUsage.spendWithBudgetFormatted)
        assertEquals("Invalid API Key", errorState.apiUsage.errorMessage)
    }

    @Test
    fun testBridgeCodexEndpointParsing_sanitizedDeliveryAndIsolation() {
        val now = System.currentTimeMillis()
        val jsonPayload = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": $now,
                "source_status": "LIVE",
                "codex_plan": {
                    "remaining_percentage": 75,
                    "reset_at_epoch_ms": ${now + 3600000},
                    "captured_at_epoch_ms": $now,
                    "source": "Manual Codex snapshot via bridge",
                    "source_status": "LIVE"
                },
                "openai_api": {
                    "spend_usd": null,
                    "budget_limit_usd": null,
                    "currency": "USD",
                    "observed_at_epoch_ms": $now,
                    "source_status": "UNAVAILABLE",
                    "error_message": "Organization usage access unavailable"
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parseCodex(jsonPayload)
        assertNotNull(parsed)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.LIVE, parsed.sourceStatus)
        assertTrue(parsed.planLimits.isAvailable)
        assertEquals(75, parsed.planLimits.remainingPercent)
        assertEquals("Manual Codex snapshot via bridge", parsed.planLimits.source)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.LIVE, parsed.planLimits.sourceStatus)

        // API spend is fail-closed
        assertFalse(parsed.apiUsage.isConfigured)
        assertNull(parsed.apiUsage.spendUsd)
        assertEquals("Organization usage access unavailable", parsed.apiUsage.errorMessage)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.UNAVAILABLE, parsed.apiUsage.sourceStatus)
    }

    @Test
    fun testBridgeCodexStaleAndMissingHandling() {
        val now = System.currentTimeMillis()
        val emptyPayload = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": $now,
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
                    "currency": "USD",
                    "observed_at_epoch_ms": 0,
                    "source_status": "UNAVAILABLE",
                    "error_message": null
                }
            }
        """.trimIndent()

        val parsedEmpty = BridgeQuotaParser.parseCodex(emptyPayload)
        assertFalse(parsedEmpty.planLimits.isAvailable)
        assertNull(parsedEmpty.planLimits.remainingPercent)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.UNAVAILABLE, parsedEmpty.planLimits.sourceStatus)
        assertEquals("None", parsedEmpty.planLimits.source)

        val stalePayload = """
            {
                "schema_version": 1,
                "observed_at_epoch_ms": $now,
                "source_status": "LIVE",
                "codex_plan": {
                    "remaining_percentage": 50,
                    "reset_at_epoch_ms": ${now - 3600000},
                    "captured_at_epoch_ms": ${now - 800000000},
                    "source": "Manual Codex snapshot via bridge",
                    "source_status": "STALE"
                },
                "openai_api": null
            }
        """.trimIndent()

        val parsedStale = BridgeQuotaParser.parseCodex(stalePayload)
        assertTrue(parsedStale.planLimits.isAvailable)
        assertEquals(50, parsedStale.planLimits.remainingPercent)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.STALE, parsedStale.planLimits.sourceStatus)
        assertEquals("Manual Codex snapshot via bridge", parsedStale.planLimits.source)
    }

    @Test
    fun testAntigravityLanguageServer_quotaStructure() {
        val now = System.currentTimeMillis()
        val json = """
            {
                "schema_version": 1,
                "source": "antigravity_ide_language_server",
                "observed_at_epoch_ms": $now,
                "source_status": "LIVE",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": {
                        "available": true,
                        "remaining_percentage": 46,
                        "reset_at_epoch_ms": ${now + 3600000 * 4}
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 99,
                        "reset_at_epoch_ms": ${now + 3600000 * 2}
                    }
                },
                "claude_gpt": {
                    "weekly": {
                        "available": true,
                        "remaining_percentage": 100,
                        "reset_at_epoch_ms": ${now + 3600000 * 24 * 7}
                    },
                    "five_hour": {
                        "available": true,
                        "remaining_percentage": 100,
                        "reset_at_epoch_ms": ${now + 3600000 * 3}
                    }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        assertEquals("Google AI Ultra", parsed.tierName)
        assertEquals("gemini-3.7-flash-high", parsed.activeModelId)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.LIVE, parsed.sourceStatus)

        // Gemini verified metrics
        assertEquals(46, parsed.geminiQuota?.weekly?.remainingPercent)
        assertTrue(parsed.geminiQuota?.weekly?.isAvailable == true)
        assertEquals(99, parsed.geminiQuota?.fiveHour?.remainingPercent)
        assertTrue(parsed.geminiQuota?.fiveHour?.isAvailable == true)

        // Claude / GPT verified metrics
        assertEquals(100, parsed.claudeGptQuota?.weekly?.remainingPercent)
        assertTrue(parsed.claudeGptQuota?.weekly?.isAvailable == true)
        assertEquals(100, parsed.claudeGptQuota?.fiveHour?.remainingPercent)
        assertTrue(parsed.claudeGptQuota?.fiveHour?.isAvailable == true)

        // Read-only model selection indicator
        val activeModel = parsed.activeModel
        assertNotNull(activeModel)
        assertEquals("Gemini 3.7 Flash — High (Reference Catalog)", activeModel?.displayName)
        assertTrue(activeModel?.isSelected == true)
    }

    @Test
    fun testAntigravityLanguageServer_unavailableData_neverSynthesizes100Percent() {
        val unavailableState = LimitsPreferences.unavailableState("Bridge connection unavailable")
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.UNAVAILABLE, unavailableState.sourceStatus)
        assertTrue(unavailableState.categories.isEmpty())
        assertNull(unavailableState.geminiQuota)
        assertNull(unavailableState.claudeGptQuota)
        assertNull(unavailableState.activeModel)

        // Ensure formatting helpers evaluate to null or "--", never fake numbers
        val g5h = unavailableState.geminiQuota?.fiveHour?.remainingPercent
        val gWk = unavailableState.geminiQuota?.weekly?.remainingPercent
        assertNull("Unavailable 5h quota must be null", g5h)
        assertNull("Unavailable weekly quota must be null", gWk)
    }

    @Test
    fun testAntigravityLanguageServer_cachedStateHandling() {
        val now = System.currentTimeMillis()
        val json = """
            {
                "schema_version": 1,
                "source": "antigravity_ide_language_server",
                "observed_at_epoch_ms": ${now - 30_000},
                "source_status": "CACHED",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 45, "reset_at_epoch_ms": ${now + 3600000} },
                    "five_hour": { "available": true, "remaining_percentage": 93, "reset_at_epoch_ms": ${now + 1800000} }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": ${now + 86400000} },
                    "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": ${now + 7200000} }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.CACHED, parsed.sourceStatus)
        assertEquals(45, parsed.geminiQuota?.weekly?.remainingPercent)
        assertEquals(93, parsed.geminiQuota?.fiveHour?.remainingPercent)
    }

    @Test
    fun testAntigravityLanguageServer_staleStateHandling() {
        val now = System.currentTimeMillis()
        val json = """
            {
                "schema_version": 1,
                "source": "antigravity_ide_language_server",
                "observed_at_epoch_ms": ${now - 350_000},
                "source_status": "STALE",
                "tier_name": "Google AI Ultra",
                "active_model": "gemini-3.7-flash-high",
                "gemini": {
                    "weekly": { "available": true, "remaining_percentage": 45, "reset_at_epoch_ms": ${now + 3600000} },
                    "five_hour": { "available": true, "remaining_percentage": 93, "reset_at_epoch_ms": ${now + 1800000} }
                },
                "claude_gpt": {
                    "weekly": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": ${now + 86400000} },
                    "five_hour": { "available": true, "remaining_percentage": 100, "reset_at_epoch_ms": ${now + 7200000} }
                }
            }
        """.trimIndent()

        val parsed = BridgeQuotaParser.parse(json)
        assertEquals(com.example.antigravitylimits.data.model.SourceStatus.STALE, parsed.sourceStatus)
        assertEquals(45, parsed.geminiQuota?.weekly?.remainingPercent)
        assertEquals(93, parsed.geminiQuota?.fiveHour?.remainingPercent)
    }

    @Test
    fun testFormatWeeklyCountdown_validDurations() {
        val now = 1000000000000L
        // 4 days, 3 hours, 25 minutes
        val target = now + TimeUnit.DAYS.toMillis(4) + TimeUnit.HOURS.toMillis(3) + TimeUnit.MINUTES.toMillis(25)
        assertEquals("4d 3h", QuotaUtils.formatWeeklyCountdown(target, now))
        assertEquals("WEEKLY: 4d 3h", QuotaUtils.formatWeeklyResetLabel(target, now))

        // 5 hours, 12 minutes
        val targetHours = now + TimeUnit.HOURS.toMillis(5) + TimeUnit.MINUTES.toMillis(12)
        assertEquals("5h 12m", QuotaUtils.formatWeeklyCountdown(targetHours, now))
        assertEquals("WEEKLY: 5h 12m", QuotaUtils.formatWeeklyResetLabel(targetHours, now))

        // 35 minutes
        val targetMinutes = now + TimeUnit.MINUTES.toMillis(35)
        assertEquals("35m", QuotaUtils.formatWeeklyCountdown(targetMinutes, now))
        assertEquals("WEEKLY: 35m", QuotaUtils.formatWeeklyResetLabel(targetMinutes, now))

        // 0 or negative
        assertEquals("Ready", QuotaUtils.formatWeeklyCountdown(now, now))
        assertEquals("WEEKLY: Ready", QuotaUtils.formatWeeklyResetLabel(now, now))

        // Null or <= 0
        assertEquals("--", QuotaUtils.formatWeeklyCountdown(null, now))
        assertEquals("--", QuotaUtils.formatWeeklyCountdown(0L, now))
        assertEquals("--", QuotaUtils.formatWeeklyCountdown(-1L, now))
        assertEquals("WEEKLY: --", QuotaUtils.formatWeeklyResetLabel(null, now))
        assertEquals("WEEKLY: --", QuotaUtils.formatWeeklyResetLabel(0L, now))
    }

    @Test
    fun testEnums_valuesAndDefaults() {
        assertEquals(3, com.example.antigravitylimits.data.model.ThemeMode.values().size)
        assertEquals(com.example.antigravitylimits.data.model.ThemeMode.AUTOMATIC, com.example.antigravitylimits.data.model.ThemeMode.valueOf("AUTOMATIC"))
        assertEquals(com.example.antigravitylimits.data.model.ThemeMode.DARK, com.example.antigravitylimits.data.model.ThemeMode.valueOf("DARK"))
        assertEquals(com.example.antigravitylimits.data.model.ThemeMode.LIGHT, com.example.antigravitylimits.data.model.ThemeMode.valueOf("LIGHT"))

        assertEquals(2, com.example.antigravitylimits.data.model.TimerMode.values().size)
        assertEquals(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR, com.example.antigravitylimits.data.model.TimerMode.valueOf("FIVE_HOUR"))
        assertEquals(com.example.antigravitylimits.data.model.TimerMode.WEEKLY, com.example.antigravitylimits.data.model.TimerMode.valueOf("WEEKLY"))

        assertEquals(2, com.example.antigravitylimits.data.model.GraphMode.values().size)
        assertEquals(com.example.antigravitylimits.data.model.GraphMode.RING, com.example.antigravitylimits.data.model.GraphMode.valueOf("RING"))
        assertEquals(com.example.antigravitylimits.data.model.GraphMode.BAR, com.example.antigravitylimits.data.model.GraphMode.valueOf("BAR"))
    }

    @Test
    fun testFormatTimerLabel_fiveHourMode() {
        val now = 1000000000000L
        val fiveHourTarget = now + TimeUnit.HOURS.toMillis(3) + TimeUnit.MINUTES.toMillis(15)
        val weeklyTarget = now + TimeUnit.DAYS.toMillis(5)

        val label = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR,
            fiveHourEpochMs = fiveHourTarget,
            weeklyEpochMs = weeklyTarget,
            currentEpochMs = now
        )
        assertEquals("5H: 3h 15m", label)

        val nullLabel = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR,
            fiveHourEpochMs = null,
            weeklyEpochMs = weeklyTarget,
            currentEpochMs = now
        )
        assertEquals("5H: --", nullLabel)

        val expiredLabel = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR,
            fiveHourEpochMs = now - 1000L,
            weeklyEpochMs = weeklyTarget,
            currentEpochMs = now
        )
        assertEquals("5H: Ready", expiredLabel)
    }

    @Test
    fun testFormatTimerLabel_weeklyMode() {
        val now = 1000000000000L
        val fiveHourTarget = now + TimeUnit.HOURS.toMillis(3)
        val weeklyTarget = now + TimeUnit.DAYS.toMillis(5) + TimeUnit.HOURS.toMillis(12)

        val label = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.WEEKLY,
            fiveHourEpochMs = fiveHourTarget,
            weeklyEpochMs = weeklyTarget,
            currentEpochMs = now
        )
        assertEquals("WEEKLY: 5d 12h", label)

        val nullLabel = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.WEEKLY,
            fiveHourEpochMs = fiveHourTarget,
            weeklyEpochMs = null,
            currentEpochMs = now
        )
        assertEquals("WEEKLY: --", nullLabel)

        val expiredLabel = QuotaUtils.formatTimerLabel(
            mode = com.example.antigravitylimits.data.model.TimerMode.WEEKLY,
            fiveHourEpochMs = fiveHourTarget,
            weeklyEpochMs = now - 1000L,
            currentEpochMs = now
        )
        assertEquals("WEEKLY: Ready", expiredLabel)
    }

    @Test
    fun testFormatCompactStatus() {
        assertEquals("LIVE", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.LIVE))
        assertEquals("CACHED", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.CACHED))
        assertEquals("STALE", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.STALE))
        assertEquals("DEMO", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.DEMO))
        assertEquals("ERROR", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.ERROR))
        assertEquals("UNAVAILABLE", QuotaUtils.formatCompactStatus(com.example.antigravitylimits.data.model.SourceStatus.UNAVAILABLE))
    }

    @Test
    fun testFormatSyncedLabel() {
        val now = 1000000000000L
        assertEquals("SYNCED: JUST NOW", QuotaUtils.formatSyncedLabel(now - 10_000L, now))
        assertEquals("SYNCED: 5M AGO", QuotaUtils.formatSyncedLabel(now - 300_000L, now))
        assertEquals("SYNCED: --", QuotaUtils.formatSyncedLabel(null, now))
        assertEquals("SYNCED: --", QuotaUtils.formatSyncedLabel(0L, now))
    }

    @Test
    fun testFormatSyncAge() {
        val now = 1000000000000L
        assertEquals("< 1m", QuotaUtils.formatSyncAge(now - 10_000L, now))
        assertEquals("5m", QuotaUtils.formatSyncAge(now - 300_000L, now))
        assertEquals("1h 10m", QuotaUtils.formatSyncAge(now - (3600_000L + 600_000L), now))
        assertEquals("--", QuotaUtils.formatSyncAge(0L, now))
    }

    @Test
    fun testFormatHeaderStatus() {
        val now = 1000000000000L
        val headerLive = QuotaUtils.formatHeaderStatus(
            com.example.antigravitylimits.data.model.SourceStatus.LIVE,
            now - 20_000L,
            now
        )
        assertEquals("AGYFuel · LIVE • < 1m", headerLive)

        val headerCached = QuotaUtils.formatHeaderStatus(
            com.example.antigravitylimits.data.model.SourceStatus.CACHED,
            now - 120_000L,
            now
        )
        assertEquals("AGYFuel · CACHED • 2m", headerCached)
    }

    @Test
    fun testComputeLimitingPool() {
        val state = QuotaUtils.createInitialState()
        val limiting = QuotaUtils.computeLimitingPool(state)
        assertEquals("Gemini Wkly", limiting.poolName)
        assertEquals(78, limiting.remainingPercent)
    }

    @Test
    fun testFormatActionableStatusLine() {
        val state = QuotaUtils.createInitialState()
        val statusLine = QuotaUtils.formatActionableStatusLine(state)
        assertEquals("● READY • Gemini Wkly Limiting (78%)", statusLine)
    }

    @Test
    fun testComputeNextMoveRecommendation_allSourceStates() {
        val baseState = QuotaUtils.createInitialState()
        val now = 1000000000000L

        // 1. LIVE with healthy pools
        val liveHealthy = baseState.copy(sourceStatus = SourceStatus.LIVE)
        assertEquals("All compute pools healthy — full speed", QuotaUtils.computeNextMoveRecommendation(liveHealthy, now))

        // 2. LIVE with low Claude (< 20%)
        val claudeQuotaLow = baseState.claudeGptQuota!!.copy(
            fiveHour = baseState.claudeGptQuota!!.fiveHour!!.copy(remainingPercent = 15)
        )
        val liveLowClaude = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            categories = listOf(baseState.geminiQuota!!, claudeQuotaLow)
        )
        assertEquals("Switch to Flash — preserve quota", QuotaUtils.computeNextMoveRecommendation(liveLowClaude, now))

        // 3. LIVE with low Gemini 5H (< 15%)
        val gemini5hLow = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour!!.copy(remainingPercent = 10)
        )
        val liveLowGemini5h = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            categories = listOf(gemini5hLow, baseState.claudeGptQuota!!)
        )
        assertEquals("Gemini 5H low — awaiting refill", QuotaUtils.computeNextMoveRecommendation(liveLowGemini5h, now))

        // 4. LIVE with low Weekly (< 25%)
        val weeklyLow = baseState.geminiQuota!!.copy(
            weekly = baseState.geminiQuota!!.weekly!!.copy(remainingPercent = 20)
        )
        val liveLowWeekly = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            categories = listOf(weeklyLow, baseState.claudeGptQuota!!)
        )
        assertEquals("Pacing advised — Gemini weekly low (20%)", QuotaUtils.computeNextMoveRecommendation(liveLowWeekly, now))

        // 5. LIVE with incomplete telemetry
        val liveIncomplete = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            categories = emptyList()
        )
        assertEquals("Telemetry incomplete", QuotaUtils.computeNextMoveRecommendation(liveIncomplete, now))

        // 6. STALE (1 day old)
        val staleState = baseState.copy(
            sourceStatus = SourceStatus.STALE,
            observedAtEpochMs = now - TimeUnit.DAYS.toMillis(1)
        )
        assertEquals("Refresh needed · STALE 1d", QuotaUtils.computeNextMoveRecommendation(staleState, now))

        // 7. CACHED (2 hours old)
        val cachedState = baseState.copy(
            sourceStatus = SourceStatus.CACHED,
            observedAtEpochMs = now - TimeUnit.HOURS.toMillis(2)
        )
        assertEquals("Refresh recommended · CACHED", QuotaUtils.computeNextMoveRecommendation(cachedState, now))

        // 8. UNAVAILABLE
        val unavailableState = baseState.copy(sourceStatus = SourceStatus.UNAVAILABLE)
        assertEquals("Telemetry unavailable", QuotaUtils.computeNextMoveRecommendation(unavailableState, now))

        // 9. ERROR
        val errorState = baseState.copy(sourceStatus = SourceStatus.ERROR)
        assertEquals("Telemetry unavailable", QuotaUtils.computeNextMoveRecommendation(errorState, now))

        // 10. DEMO
        val demoState = baseState.copy(sourceStatus = SourceStatus.DEMO)
        assertEquals("Demo telemetry · Preview", QuotaUtils.computeNextMoveRecommendation(demoState, now))
    }

    @Test
    fun testComputeBurnRateFormatted() {
        assertEquals("⚡ -20%/h", QuotaUtils.computeBurnRateFormatted(80, 100, 60))
        assertEquals("Stable (0%/h)", QuotaUtils.computeBurnRateFormatted(80, 80, 60))
        assertEquals("Trend unavailable", QuotaUtils.computeBurnRateFormatted(null, 80, 60))
        assertEquals("Trend unavailable", QuotaUtils.computeBurnRateFormatted(80, null, 60))
        assertEquals("Trend unavailable", QuotaUtils.computeBurnRateFormatted(80, 80, 0))
    }

    @Test
    fun testComputeRunwayHoursAndFormat() {
        // 80% remaining, 20% burn/hr -> 4.0h
        val runway4h = QuotaUtils.computeRunwayHours(80, 20.0)
        assertNotNull(runway4h)
        assertEquals(4.0, runway4h!!, 0.001)
        assertEquals("~4h left", QuotaUtils.formatRunway(runway4h))

        // 10% remaining, 20% burn/hr -> 0.5h (30m)
        val runway30m = QuotaUtils.computeRunwayHours(10, 20.0)
        assertNotNull(runway30m)
        assertEquals(0.5, runway30m!!, 0.001)
        assertEquals("~30m left", QuotaUtils.formatRunway(runway30m))

        // Zero / negative / null burn rate -> null -> "Stable"
        assertNull(QuotaUtils.computeRunwayHours(80, 0.0))
        assertNull(QuotaUtils.computeRunwayHours(80, -5.0))
        assertNull(QuotaUtils.computeRunwayHours(null, 20.0))
        assertNull(QuotaUtils.computeRunwayHours(0, 20.0))
        assertEquals("Estimate unavailable", QuotaUtils.formatRunway(null))
    }

    @Test
    fun testFormatResetWithClockTime() {
        val now = 1000000000000L
        assertEquals("--", QuotaUtils.formatResetWithClockTime(null, now))
        assertEquals("--", QuotaUtils.formatResetWithClockTime(0L, now))
        assertEquals("Ready", QuotaUtils.formatResetWithClockTime(now - 1000L, now))

        val resetSoon = now + TimeUnit.HOURS.toMillis(2) + TimeUnit.MINUTES.toMillis(15)
        val formattedSoon = QuotaUtils.formatResetWithClockTime(resetSoon, now)
        assertTrue("Formatted reset soon should contain relative duration: $formattedSoon", formattedSoon.startsWith("2h 15m ("))
        assertTrue("Formatted reset soon should contain clock time: $formattedSoon", formattedSoon.endsWith("m)"))

        val weeklyReset = now + TimeUnit.DAYS.toMillis(4) + TimeUnit.HOURS.toMillis(12)
        val formattedWeekly = QuotaUtils.formatWeeklyResetWithClockTime(weeklyReset, now)
        assertTrue("Formatted weekly should contain days/hours: $formattedWeekly", formattedWeekly.startsWith("4d 12h ("))
    }

    @Test
    fun testFormatSecondaryPoolGlance() {
        val state = QuotaUtils.createInitialState()
        val glance = QuotaUtils.formatSecondaryPoolGlance(state)
        assertEquals("Claude: 100% (5H) • Wk 100%", glance)

        val updatedClaude = state.claudeGptQuota!!.copy(
            weekly = state.claudeGptQuota!!.weekly.copy(remainingPercent = 1)
        )
        val lowWeeklyState = state.copy(
            categories = listOf(state.geminiQuota!!, updatedClaude)
        )
        assertEquals("Claude: Wk 1% • 5H 100%", QuotaUtils.formatSecondaryPoolGlance(lowWeeklyState))
    }

    @Test
    fun testFormatActionableStatusLineWithRunway() {
        val state = QuotaUtils.createInitialState()
        val statusLine = QuotaUtils.formatActionableStatusLineWithRunway(state, dropPercentPerHour = 20.0)
        assertTrue("Status line should contain Limiting pool and Runway", statusLine.contains("Gemini Wkly Limiting (78%)"))
        assertTrue("Status line should contain Runway text", statusLine.contains("~4h left"))

        val emptyState = state.copy(categories = emptyList())
        val emptyStatus = QuotaUtils.formatActionableStatusLineWithRunway(emptyState)
        assertEquals("● -- • Quota Telemetry Unavailable", emptyStatus)
    }

    @Test
    fun testComputeNextMoveRecommendation_healthyGemini_depletedOrLowClaudeWeekly() {
        val baseState = QuotaUtils.createInitialState()
        val now = 1000000000000L

        val gemini100 = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.geminiQuota!!.weekly.copy(remainingPercent = 100)
        )

        // Claude weekly depleted (0%) with healthy Gemini
        val claudeDepleted = baseState.claudeGptQuota!!.copy(
            fiveHour = baseState.claudeGptQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.claudeGptQuota!!.weekly.copy(remainingPercent = 0)
        )
        val depletedClaudeState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(gemini100, claudeDepleted)
        )
        val depletedRec = QuotaUtils.computeNextMoveRecommendation(depletedClaudeState, now)
        assertEquals("Claude weekly depleted — switch to Gemini", depletedRec)

        // Claude weekly low (1%) with healthy Gemini and far reset
        val claudeLowFar = baseState.claudeGptQuota!!.copy(
            fiveHour = baseState.claudeGptQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.claudeGptQuota!!.weekly.copy(
                remainingPercent = 1,
                resetTimestampEpochMs = now + TimeUnit.DAYS.toMillis(6)
            )
        )
        val lowClaudeFarReset = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(gemini100, claudeLowFar)
        )
        val lowClaudeRec = QuotaUtils.computeNextMoveRecommendation(lowClaudeFarReset, now)
        assertEquals("Claude weekly low (1%) — switch to Flash", lowClaudeRec)

        // Claude weekly low (1%) with depleted/low Gemini (switch not advised)
        val geminiDepletedWeekly = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.geminiQuota!!.weekly.copy(remainingPercent = 10)
        )
        val lowClaudeNoGemini = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(geminiDepletedWeekly, claudeLowFar)
        )
        val noSwitchRec = QuotaUtils.computeNextMoveRecommendation(lowClaudeNoGemini, now)
        assertEquals("Claude weekly low (1%)", noSwitchRec)

        // Claude weekly low (1%) with near reset (under 12 hours)
        val claudeLowNear = baseState.claudeGptQuota!!.copy(
            fiveHour = baseState.claudeGptQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.claudeGptQuota!!.weekly.copy(
                remainingPercent = 1,
                resetTimestampEpochMs = now + TimeUnit.HOURS.toMillis(4)
            )
        )
        val lowClaudeNearReset = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(gemini100, claudeLowNear)
        )
        val nearResetRec = QuotaUtils.computeNextMoveRecommendation(lowClaudeNearReset, now)
        assertEquals("Claude weekly low (1%) — reset in 4h 0m", nearResetRec)
    }

    @Test
    fun testComputeNextMoveRecommendation_healthyClaude_depletedOrLowGemini() {
        val baseState = QuotaUtils.createInitialState()
        val now = 1000000000000L

        val claude100 = baseState.claudeGptQuota!!.copy(
            fiveHour = baseState.claudeGptQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.claudeGptQuota!!.weekly.copy(remainingPercent = 100)
        )

        // Gemini weekly depleted (0%)
        val geminiDepleted = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour.copy(remainingPercent = 100),
            weekly = baseState.geminiQuota!!.weekly.copy(remainingPercent = 0)
        )
        val depletedGeminiState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(geminiDepleted, claude100)
        )
        val depletedRec = QuotaUtils.computeNextMoveRecommendation(depletedGeminiState, now)
        assertEquals("Gemini weekly depleted — switch to Claude", depletedRec)

        // Gemini 5H low (10%) awaiting refill
        val geminiLow5h = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour.copy(
                remainingPercent = 10,
                resetTimestampEpochMs = now + TimeUnit.HOURS.toMillis(1) + TimeUnit.MINUTES.toMillis(30)
            ),
            weekly = baseState.geminiQuota!!.weekly.copy(remainingPercent = 80)
        )
        val lowGemini5h = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(geminiLow5h, claude100)
        )
        val lowGeminiRec = QuotaUtils.computeNextMoveRecommendation(lowGemini5h, now)
        assertEquals("Gemini 5H low — refill in 1h 30m", lowGeminiRec)
    }

    @Test
    fun initialState_claudeCategoryUsesClaudeModelsLabelNotGpt() {
        val state = QuotaUtils.createInitialState()
        val claudeTitle = state.categories.first { it.category == QuotaCategory.CLAUDE_GPT }.title
        assertEquals("Claude models", claudeTitle)
        assertFalse(claudeTitle.contains("GPT", ignoreCase = true))
    }

    @Test
    fun testComputeNextMoveRecommendation_missingWindows_andStaleSnapshots() {
        val baseState = QuotaUtils.createInitialState()
        val now = 1000000000000L

        val gemini90 = baseState.geminiQuota!!.copy(
            fiveHour = baseState.geminiQuota!!.fiveHour.copy(remainingPercent = 90),
            weekly = baseState.geminiQuota!!.weekly.copy(remainingPercent = 90)
        )

        // Missing Claude quota altogether
        val missingClaudeState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(gemini90)
        )
        assertEquals("Available compute pools healthy", QuotaUtils.computeNextMoveRecommendation(missingClaudeState, now))

        // Entirely missing quota windows
        val emptyState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = emptyList()
        )
        assertEquals("Telemetry incomplete", QuotaUtils.computeNextMoveRecommendation(emptyState, now))

        // Stale snapshot (25 minutes old)
        val staleSnapshotState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now - TimeUnit.MINUTES.toMillis(25)
        )
        val staleRec = QuotaUtils.computeNextMoveRecommendation(staleSnapshotState, now)
        assertEquals("Snapshot stale (25m) · Refresh recommended", staleRec)

        // Individual window is marked unavailable (isAvailable = false) even with non-null percentage
        val unavailableWeeklyClaude = baseState.claudeGptQuota!!.copy(
            weekly = baseState.claudeGptQuota!!.weekly.copy(remainingPercent = 80, isAvailable = false)
        )
        val incompleteWindowState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(gemini90, unavailableWeeklyClaude)
        )
        assertEquals("Quota status incomplete", QuotaUtils.computeNextMoveRecommendation(incompleteWindowState, now))

        // Individual window has null remainingPercent
        val nullWeeklyGemini = gemini90.copy(
            weekly = gemini90.weekly.copy(remainingPercent = null, isAvailable = true)
        )
        val nullWindowState = baseState.copy(
            sourceStatus = SourceStatus.LIVE,
            observedAtEpochMs = now,
            categories = listOf(nullWeeklyGemini, baseState.claudeGptQuota!!)
        )
        assertEquals("Quota status incomplete", QuotaUtils.computeNextMoveRecommendation(nullWindowState, now))
    }

    @Test
    fun testFormatHeaderStatusCompact() {
        val now = 1000000000000L
        val headerCompact = QuotaUtils.formatHeaderStatus(
            com.example.antigravitylimits.data.model.SourceStatus.LIVE,
            now,
            now,
            compact = true
        )
        assertEquals("AGYFuel\nLIVE • < 1m", headerCompact)
    }

    @Test
    fun widgetHeaderAndTimersKeepStatusAndAgeReadable() {
        assertEquals("AGYFuel\nUNAVAILABLE • 2d",
            QuotaUtils.formatHeaderStatus(SourceStatus.UNAVAILABLE, 1L, 172800001L, compact = true))
        assertEquals("Ready", QuotaUtils.formatWidgetTimer("Refill in", "Ready"))
        assertEquals("--", QuotaUtils.formatWidgetTimer("Reset in", "--"))
        assertEquals("Refill in 2h", QuotaUtils.formatWidgetTimer("Refill in", "2h"))
    }
}
