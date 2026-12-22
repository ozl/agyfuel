package com.example.antigravitylimits.data.storage

import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaUtils
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LimitsPreferencesRestoreTest {

    @Test
    fun parseSavedState_normalizesLegacyClaudeGptTitleWithoutAlteringQuotasOrTimestamps() {
        val observedAt = 1796900000000L
        val resetAt = 1797200000000L
        val legacyState = QuotaUtils.createInitialState().let { base ->
            base.copy(
                observedAtEpochMs = observedAt,
                categories = base.categories.map { cat ->
                    if (cat.category == QuotaCategory.CLAUDE_GPT) {
                        cat.copy(
                            title = "Claude and GPT models",
                            weekly = cat.weekly.copy(remainingPercent = 64, resetTimestampEpochMs = resetAt),
                            fiveHour = cat.fiveHour.copy(remainingPercent = 82, resetTimestampEpochMs = resetAt)
                        )
                    } else {
                        cat
                    }
                }
            )
        }
        val serializedLegacy = Json.encodeToString(legacyState)

        val restored = LimitsPreferences.parseSavedState(serializedLegacy)
        val claudeCat = restored.categories.first { it.category == QuotaCategory.CLAUDE_GPT }

        assertEquals(QuotaCategory.CLAUDE_GPT, claudeCat.category)
        assertEquals("Claude models", claudeCat.title)
        assertFalse(claudeCat.title.contains("GPT", ignoreCase = true))
        assertEquals(64, claudeCat.weekly.remainingPercent)
        assertEquals(82, claudeCat.fiveHour.remainingPercent)
        assertEquals(resetAt, claudeCat.weekly.resetTimestampEpochMs)
        assertEquals(resetAt, claudeCat.fiveHour.resetTimestampEpochMs)
        assertEquals(observedAt, restored.observedAtEpochMs)
    }
}
