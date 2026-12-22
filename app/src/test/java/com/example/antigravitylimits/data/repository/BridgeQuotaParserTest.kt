package com.example.antigravitylimits.data.repository

import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.QuotaCategory
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeQuotaParserTest {
    @Test
    fun `depleted weekly quota stays separate from changing five hour quota`() {
        for (remaining in listOf(0, 17, 59, 100)) {
            val payload = sampleJson.replace("\"remaining_percentage\": 70", "\"remaining_percentage\": 0")
                .replace("\"remaining_percentage\": 75", "\"remaining_percentage\": $remaining")
            val state = BridgeQuotaParser.parse(payload)
            val pool = state.categories.first { it.category.name == "CLAUDE_GPT" }
            assertTrue(pool.weekly.isAvailable)
            assertEquals(0, pool.weekly.remainingPercent)
            assertEquals(remaining, pool.fiveHour.remainingPercent)
            assertEquals(80, state.categories.first { it.category.name == "GEMINI" }.weekly.remainingPercent)
        }
    }

    private val sampleJson = """
    {
        "schema_version": 1,
        "observed_at_epoch_ms": ${System.currentTimeMillis()},
        "source_status": "LIVE",
        "source": "bridge",
        "tier_name": "Free",
        "active_model": "gpt-oss-120b",
        "gemini": {
            "weekly": { "available": true, "remaining_percentage": 80 },
            "five_hour": { "available": true, "remaining_percentage": 85 }
        },
        "claude_gpt": {
            "weekly": { "available": true, "remaining_percentage": 70 },
            "five_hour": { "available": true, "remaining_percentage": 75 }
        }
    }
    """

    @Test
    fun `parse bridge JSON with GPT active model`() {
        val state: AntigravityLimitsState = BridgeQuotaParser.parse(sampleJson)
        assertEquals("gpt-oss-120b", state.activeModelId)
        val claudeQuota = state.categories.find { it.category.name == "CLAUDE_GPT" }!!
        val gptModel = claudeQuota.models.find { it.id == "gpt-oss-120b" }!!
        assertEquals(true, gptModel.isSelected)
    }

    @Test
    fun `parse bridge JSON with listed active model matches inventory and renders active`() {
        val json38 = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Google AI Ultra",
            "active_model": "gemini-3.8-flash-high",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 60 },
                "five_hour": { "available": true, "remaining_percentage": 90 }
            },
            "claude_gpt": {
                "weekly": { "available": false, "remaining_percentage": null },
                "five_hour": { "available": false, "remaining_percentage": null }
            }
        }
        """
        val state = BridgeQuotaParser.parse(json38)
        assertEquals("gemini-3.8-flash-high", state.activeModelId)
        
        // Canonical inventory contains 14 known models; 3.8-flash-high is now listed
        val allModels = state.categories.flatMap { it.models }
        assertEquals(14, allModels.size)
        assertTrue(allModels.any { it.id == "gemini-3.8-flash-high" })

        // Partition logic with listed activeModelId: active is from inventory, 13 remain standby
        val (activeModel, standby) = com.example.antigravitylimits.ui.components.ModelSelectorLogic.partitionModels(allModels, state.activeModelId)
        org.junit.Assert.assertNotNull(activeModel)
        assertEquals("gemini-3.8-flash-high", activeModel!!.id)
        assertEquals("Gemini 3.8 Flash — High (Reference Catalog)", activeModel.displayName)
        assertEquals(13, standby.size)
        assertFalse(standby.any { it.id == "gemini-3.8-flash-high" })

        // Claude/GPT bucket available=false is respected truthfully
        val claudeCat = state.categories.find { it.category.name == "CLAUDE_GPT" }!!
        org.junit.Assert.assertFalse(claudeCat.weekly.isAvailable)
        org.junit.Assert.assertNull(claudeCat.weekly.remainingPercent)
        org.junit.Assert.assertFalse(claudeCat.fiveHour.isAvailable)
        org.junit.Assert.assertNull(claudeCat.fiveHour.remainingPercent)
    }

    @Test
    fun `parse bridge JSON with unlisted active model uses synthetic fallback`() {
        val jsonUnlisted = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Google AI Ultra",
            "active_model": "gemini-4.0-flash-low",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 75 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "claude_gpt": {
                "weekly": { "available": false, "remaining_percentage": null },
                "five_hour": { "available": false, "remaining_percentage": null }
            }
        }
        """
        val state = BridgeQuotaParser.parse(jsonUnlisted)
        assertEquals("gemini-4.0-flash-low", state.activeModelId)

        val allModels = state.categories.flatMap { it.models }
        assertEquals(14, allModels.size)
        assertFalse(allModels.any { it.id == "gemini-4.0-flash-low" })

        // Partition logic: unlisted ID → synthetic unavailable fallback, all 14 in standby
        val (activeModel, standby) = com.example.antigravitylimits.ui.components.ModelSelectorLogic.partitionModels(allModels, state.activeModelId)
        org.junit.Assert.assertNotNull(activeModel)
        assertEquals("gemini-4.0-flash-low", activeModel!!.id)
        org.junit.Assert.assertFalse(activeModel.isAvailable)
        assertEquals(14, standby.size)
    }

    @Test
    fun `parse legacy schema v1 claude_gpt section uses Claude models label`() {
        val legacyJson = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Google AI Ultra",
            "active_model": "claude-opus-4-6",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 80 },
                "five_hour": { "available": true, "remaining_percentage": 85 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 60 },
                "five_hour": { "available": true, "remaining_percentage": 70 }
            }
        }
        """
        val state = BridgeQuotaParser.parse(legacyJson)
        val claudeCategory = state.categories.first { it.category == com.example.antigravitylimits.data.model.QuotaCategory.CLAUDE_GPT }
        assertEquals(com.example.antigravitylimits.data.model.QuotaCategory.CLAUDE_GPT, claudeCategory.category)
        assertEquals("Claude models", claudeCategory.title)
        assertFalse(claudeCategory.title.contains("GPT", ignoreCase = true))
        assertEquals(60, claudeCategory.weekly.remainingPercent)
        assertEquals(70, claudeCategory.fiveHour.remainingPercent)
    }

    @Test
    fun `parse bridge JSON with dynamic available_models including Claude Opus and Sonnet 5_5`() {
        val jsonDynamic = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Google AI Ultra",
            "active_model": "claude-opus-5.5-thinking",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 90 },
                "five_hour": { "available": true, "remaining_percentage": 95 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 40 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "available_models": [
                {
                    "id": "gemini-3.7-flash-high",
                    "displayName": "Gemini 3.7 Flash — High",
                    "speedBadge": "High",
                    "tierBadge": "Fast",
                    "category": "GEMINI"
                },
                {
                    "id": "claude-sonnet-5.5",
                    "displayName": "Claude Sonnet 5.5 — Thinking",
                    "speedBadge": "Thinking",
                    "tierBadge": "Pro",
                    "category": "CLAUDE_GPT",
                    "isThinking": true
                },
                {
                    "id": "claude-opus-5.5-thinking",
                    "displayName": "Claude Opus 5.5 — Thinking",
                    "speedBadge": "Thinking",
                    "tierBadge": "Pro",
                    "category": "CLAUDE_GPT",
                    "isThinking": true
                }
            ]
        }
        """
        val state = BridgeQuotaParser.parse(jsonDynamic)
        assertEquals("claude-opus-5.5-thinking", state.activeModelId)

        val geminiCategory = state.categories.first { it.category.name == "GEMINI" }
        assertEquals(1, geminiCategory.models.size)
        assertEquals("gemini-3.7-flash-high", geminiCategory.models[0].id)
        assertFalse(geminiCategory.models[0].isSelected)

        val claudeCategory = state.categories.first { it.category.name == "CLAUDE_GPT" }
        assertEquals(2, claudeCategory.models.size)

        val sonnet = claudeCategory.models.first { it.id == "claude-sonnet-5.5" }
        assertEquals("Claude Sonnet 5.5 — Thinking", sonnet.displayName)
        assertTrue(sonnet.isThinking)
        assertFalse(sonnet.isSelected)

        val opus = claudeCategory.models.first { it.id == "claude-opus-5.5-thinking" }
        assertEquals("Claude Opus 5.5 — Thinking", opus.displayName)
        assertTrue(opus.isThinking)
        assertTrue(opus.isSelected)

        // Partition check
        val allModels = state.categories.flatMap { it.models }
        val (activeModel, standby) = com.example.antigravitylimits.ui.components.ModelSelectorLogic.partitionModels(allModels, state.activeModelId)
        org.junit.Assert.assertNotNull(activeModel)
        assertEquals("claude-opus-5.5-thinking", activeModel!!.id)
        assertTrue(activeModel.isAvailable)
        assertEquals(2, standby.size)
    }

    @Test
    fun `parse bridge JSON with dynamic models string array and missing metadata formats properly`() {
        val jsonDynamicStrings = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "claude-sonnet-5.5",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 100 },
                "five_hour": { "available": true, "remaining_percentage": 100 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 80 },
                "five_hour": { "available": true, "remaining_percentage": 85 }
            },
            "available_models": [
                "gemini-3.9-flash-preview",
                "claude-sonnet-5.5",
                "custom-reasoning-model"
            ]
        }
        """
        val state = BridgeQuotaParser.parse(jsonDynamicStrings)
        assertEquals("claude-sonnet-5.5", state.activeModelId)

        val geminiCategory = state.categories.first { it.category.name == "GEMINI" }
        assertEquals(1, geminiCategory.models.size)
        assertEquals("gemini-3.9-flash-preview", geminiCategory.models[0].id)
        assertEquals("Gemini 3.9 Flash Preview", geminiCategory.models[0].displayName)

        val claudeCategory = state.categories.first { it.category.name == "CLAUDE_GPT" }
        assertEquals(2, claudeCategory.models.size)
        val sonnet = claudeCategory.models.first { it.id == "claude-sonnet-5.5" }
        assertEquals("Claude Sonnet 5.5", sonnet.displayName)
        assertFalse(sonnet.isThinking)
        assertTrue(sonnet.isSelected)
        assertEquals(QuotaCategory.CLAUDE_GPT, sonnet.category)

        val custom = claudeCategory.models.first { it.id == "custom-reasoning-model" }
        assertEquals("Custom Reasoning Model", custom.displayName)
        assertEquals(QuotaCategory.CUSTOM, custom.category)
        assertFalse(custom.isThinking)
    }

    @Test
    fun `parse bridge JSON with duplicate and malformed models in available_models deduplicates cleanly`() {
        val jsonDuplicates = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "claude-opus-5.5",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 50 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 50 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "available_models": [
                { "id": "claude-opus-5.5", "displayName": "Claude Opus 5.5", "isAvailable": true },
                { "id": "claude-opus-5.5", "displayName": "Claude Opus 5.5 Duplicate", "isAvailable": true },
                { "id": "gemini-3.7-flash-high" },
                { "invalid_key": 123 },
                "gemini-3.7-flash-high",
                ""
            ]
        }
        """
        val state = BridgeQuotaParser.parse(jsonDuplicates)
        val geminiList = state.categories.first { it.category.name == "GEMINI" }.models
        val claudeList = state.categories.first { it.category.name == "CLAUDE_GPT" }.models

        // Deduplication: exactly 1 gemini model and 1 claude model
        assertEquals(1, geminiList.size)
        assertEquals("gemini-3.7-flash-high", geminiList[0].id)
        assertEquals(1, claudeList.size)
        assertEquals("claude-opus-5.5", claudeList[0].id)
        assertEquals("Claude Opus 5.5", claudeList[0].displayName)
    }

    @Test
    fun `empty available_models produces empty category model lists and does not invent canonical entries`() {
        val jsonEmpty = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "unlisted-test-model",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 50 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 50 },
                "five_hour": { "available": true, "remaining_percentage": 50 }
            },
            "available_models": []
        }
        """
        val state = BridgeQuotaParser.parse(jsonEmpty)
        val allModels = state.categories.flatMap { it.models }
        assertEquals(0, allModels.size)

        // ModelSelectorLogic gracefully handles empty models inventory with unlisted active model
        val (activeModel, standby) = com.example.antigravitylimits.ui.components.ModelSelectorLogic.partitionModels(allModels, state.activeModelId)
        org.junit.Assert.assertNotNull(activeModel)
        assertEquals("unlisted-test-model", activeModel!!.id)
        assertFalse(activeModel.isAvailable)
        assertEquals(0, standby.size)
    }

    @Test
    fun `absent available_models retains static reference catalog with explicit reference label`() {
        val jsonAbsent = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "gemini-3.7-flash-medium",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 60 },
                "five_hour": { "available": true, "remaining_percentage": 70 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 50 },
                "five_hour": { "available": true, "remaining_percentage": 55 }
            }
        }
        """
        val state = BridgeQuotaParser.parse(jsonAbsent)
        val allModels = state.categories.flatMap { it.models }
        assertEquals(14, allModels.size)

        // All static fallback models must be explicitly labeled as reference catalog
        assertTrue(allModels.all { it.displayName.contains("(Reference Catalog)") })
    }

    @Test
    fun `unfamiliar provider models map to QuotaCategory CUSTOM and do not fabricate thinking or pro badges`() {
        val jsonUnfamiliar = """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": ${System.currentTimeMillis()},
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "mistral-large-2411",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": 80 },
                "five_hour": { "available": true, "remaining_percentage": 80 }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 80 },
                "five_hour": { "available": true, "remaining_percentage": 80 }
            },
            "available_models": [
                {
                    "id": "mistral-large-2411",
                    "displayName": "Mistral Large 2411"
                },
                {
                    "id": "deepseek-r1",
                    "displayName": "DeepSeek R1"
                },
                {
                    "id": "deepseek-r1-thinking",
                    "displayName": "DeepSeek R1 (Thinking)"
                }
            ]
        }
        """
        val state = BridgeQuotaParser.parse(jsonUnfamiliar)
        val claudeCat = state.categories.first { it.category == QuotaCategory.CLAUDE_GPT }
        assertEquals(3, claudeCat.models.size)

        val mistral = claudeCat.models.first { it.id == "mistral-large-2411" }
        assertEquals(QuotaCategory.CUSTOM, mistral.category)
        assertEquals("", mistral.speedBadge)
        assertEquals("", mistral.tierBadge)
        assertFalse(mistral.isThinking)
        assertTrue(mistral.isSelected)

        val deepseek = claudeCat.models.first { it.id == "deepseek-r1" }
        assertEquals(QuotaCategory.CUSTOM, deepseek.category)
        assertEquals("", deepseek.speedBadge)
        assertEquals("", deepseek.tierBadge)
        assertFalse(deepseek.isThinking)
        assertFalse(deepseek.isSelected)

        val deepseekThinking = claudeCat.models.first { it.id == "deepseek-r1-thinking" }
        assertEquals(QuotaCategory.CUSTOM, deepseekThinking.category)
        assertTrue(deepseekThinking.isThinking)

        // Selector partitioning
        val allModels = state.categories.flatMap { it.models }
        val (activeModel, standby) = com.example.antigravitylimits.ui.components.ModelSelectorLogic.partitionModels(allModels, state.activeModelId)
        org.junit.Assert.assertNotNull(activeModel)
        assertEquals("mistral-large-2411", activeModel!!.id)
        assertEquals(QuotaCategory.CUSTOM, activeModel.category)
        assertEquals(2, standby.size)
    }
}


