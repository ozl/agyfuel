package com.example.antigravitylimits

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.example.antigravitylimits.data.model.ModelInfo
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.ui.components.ModelSelectorLogic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelSelectorCardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    private fun createTestDataStore(file: File): DataStore<Preferences> {
        return TestPreferencesDataStore.create(file)
    }

    @Test
    fun testProduction14ModelInventory_andStandby13Invariant() {
        val initialState = QuotaUtils.createInitialState()
        val allModels = initialState.categories.flatMap { it.models }

        // 1. Invariant: Full production inventory contains exactly 14 models
        assertEquals(14, allModels.size)

        // 2. Invariant: No duplicate model IDs in inventory
        assertEquals(14, allModels.map { it.id }.distinct().size)

        // 3. Partition using production ModelSelectorLogic
        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(allModels, initialState.activeModelId)

        // 4. Invariant: Exactly 1 active model
        assertNotNull(activeModel)
        assertEquals("gemini-3.7-flash-high", activeModel!!.id)
        assertEquals("Gemini 3.7 Flash — High", activeModel.displayName)

        // 5. Invariant: Exactly 13 standby models when 1 is active
        assertEquals(13, standbyModels.size)

        // 6. Invariant: Active model is strictly excluded from standby models
        assertFalse(standbyModels.any { it.id == activeModel.id })

        // 7. Invariant: Combined active + standby preserves exact 14 models without loss or duplication
        val combined = listOf(activeModel) + standbyModels
        assertEquals(14, combined.size)
        assertEquals(allModels.map { it.id }.toSet(), combined.map { it.id }.toSet())
        assertEquals(allModels.filterNot { it.id == activeModel.id }.map { it.id }, standbyModels.map { it.id })
    }

    @Test
    fun testActiveModelIdentification_fallbackWhenActiveIdMissing() {
        val allModels = QuotaUtils.createInitialState().categories.flatMap { it.models }.map { it.copy(isSelected = false) }
        val activeId = "unknown-future-model"
        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(allModels, activeId)

        assertNotNull(activeModel)
        assertEquals("unknown-future-model", activeModel!!.id)
        assertFalse(activeModel.isAvailable)
        assertEquals(14, standbyModels.size)
        assertEquals(allModels.map { it.id }, standbyModels.map { it.id })
    }

    @Test
    fun testActiveModel_unlistedActiveIdWithStaleSelectedGemini() {
        // Concrete regression: activeModelId = gemini-4.0-flash-low (unlisted), initial state has gemini-3.7-flash-high isSelected = true
        val initialModels = QuotaUtils.createInitialState().categories.flatMap { it.models }
        assertTrue(initialModels.first { it.id == "gemini-3.7-flash-high" }.isSelected)

        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(initialModels, "gemini-4.0-flash-low")
        assertNotNull(activeModel)
        assertEquals("gemini-4.0-flash-low", activeModel!!.id)
        assertEquals("gemini-4.0-flash-low", activeModel.displayName)
        assertFalse(activeModel.isAvailable)

        // All 14 canonical models remain in standby; stale selected Gemini is strictly in standby
        assertEquals(14, standbyModels.size)
        assertTrue(standbyModels.any { it.id == "gemini-3.7-flash-high" })
        assertFalse(standbyModels.any { it.id == "gemini-4.0-flash-low" })
    }

    @Test
    fun testActiveModel_blankActiveIdFallsBackToIsSelected() {
        val initialModels = QuotaUtils.createInitialState().categories.flatMap { it.models }
        assertTrue(initialModels.first { it.id == "gemini-3.7-flash-high" }.isSelected)

        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(initialModels, "")
        assertNotNull(activeModel)
        assertEquals("gemini-3.7-flash-high", activeModel!!.id)
        assertEquals(13, standbyModels.size)
        assertFalse(standbyModels.any { it.id == "gemini-3.7-flash-high" })
    }

    @Test
    fun testActiveModel_prioritizesActiveModelIdOverStaleIsSelected() {
        // Production scenario: Initial state had gemini-3.7-flash-high marked isSelected=true.
        // Live state delivers activeModelId = "claude-sonnet-4.6" (or gpt-oss-120b).
        val initialModels = QuotaUtils.createInitialState().categories.flatMap { it.models }
        assertTrue(initialModels.first { it.id == "gemini-3.7-flash-high" }.isSelected)

        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(initialModels, "claude-sonnet-4.6")
        assertNotNull(activeModel)
        assertEquals("claude-sonnet-4.6", activeModel!!.id)
        assertEquals("Claude Sonnet 4.6 — Thinking", activeModel.displayName)
        assertTrue(standbyModels.any { it.id == "gemini-3.7-flash-high" })
        assertFalse(standbyModels.any { it.id == "claude-sonnet-4.6" })
        assertEquals(13, standbyModels.size)
    }

    @Test
    fun testActiveModel_listedGemini38FlashLow() {
        // User's actual scenario: active model is gemini-3.8-flash-low, now in inventory
        val initialModels = QuotaUtils.createInitialState().categories.flatMap { it.models }
        assertTrue(initialModels.any { it.id == "gemini-3.8-flash-low" })

        val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(initialModels, "gemini-3.8-flash-low")
        assertNotNull(activeModel)
        assertEquals("gemini-3.8-flash-low", activeModel!!.id)
        assertEquals("Gemini 3.8 Flash — Low", activeModel.displayName)
        assertEquals(13, standbyModels.size)
        assertFalse(standbyModels.any { it.id == "gemini-3.8-flash-low" })
        // Stale isSelected gemini-3.7-flash-high stays in standby
        assertTrue(standbyModels.any { it.id == "gemini-3.7-flash-high" })
    }

    @Test
    fun testUnavailableModelIdentification() {
        val sampleUnavailable = ModelInfo(
            id = "test-offline-model",
            displayName = "Offline Test Model",
            isAvailable = false
        )
        assertFalse(sampleUnavailable.isAvailable)
        val desc = ModelSelectorLogic.modelContentDescription(sampleUnavailable, isActive = false)
        assertEquals("Offline Test Model, Unavailable", desc)
    }

    @Test
    fun testStandbyModelsExpandedPersistence_persistsAndRestores() = runBlocking {
        val prefsFile = File(tempFolder.root, "test_standby_prefs.preferences_pb")
        val dataStore = createTestDataStore(prefsFile)

        val prefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )

        // Default should be collapsed (false)
        assertFalse(prefs.standbyModelsExpandedFlow.first())

        // Expand
        prefs.setStandbyModelsExpanded(true)
        assertTrue(prefs.standbyModelsExpandedFlow.first())

        // Recreate Preferences to prove disk persistence
        val freshPrefs = LimitsPreferences(
            context = dummyContext,
            customDataStore = dataStore
        )
        assertTrue(freshPrefs.standbyModelsExpandedFlow.first())

        // Collapse again
        freshPrefs.setStandbyModelsExpanded(false)
        assertFalse(freshPrefs.standbyModelsExpandedFlow.first())
    }

    @Test
    fun testProductionAccessibilitySemanticsStrings() {
        val activeModel = ModelInfo(
            id = "gemini-3.7-flash-high",
            displayName = "Gemini 3.7 Flash — High",
            isAvailable = true
        )
        val activeDesc = ModelSelectorLogic.modelContentDescription(activeModel, isActive = true)
        assertEquals("Gemini 3.7 Flash — High, Default model", activeDesc)

        val standbyModel = ModelInfo(
            id = "gemini-3.7-pro",
            displayName = "Gemini 3.7 Pro",
            isAvailable = true
        )
        val standbyDesc = ModelSelectorLogic.modelContentDescription(standbyModel, isActive = false)
        assertEquals("Gemini 3.7 Pro, Standby", standbyDesc)

        val unavailableModel = ModelInfo(
            id = "gpt-4o",
            displayName = "GPT-4o",
            isAvailable = false
        )
        val unavailDesc = ModelSelectorLogic.modelContentDescription(unavailableModel, isActive = false)
        assertEquals("GPT-4o, Unavailable", unavailDesc)

        val expandDesc = ModelSelectorLogic.standbyContentDescription(isExpanded = false, standbyCount = 13)
        val collapseDesc = ModelSelectorLogic.standbyContentDescription(isExpanded = true, standbyCount = 13)
        assertEquals("Expand standby models (13 models)", expandDesc)
        assertEquals("Collapse standby models (13 models)", collapseDesc)
    }
}
