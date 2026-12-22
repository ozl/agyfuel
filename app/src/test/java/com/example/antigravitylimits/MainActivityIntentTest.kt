package com.example.antigravitylimits

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainActivityIntentTest {
    @Test
    fun legacyWidgetChatIntentFallsBackToDashboard() {
        val screen = MainActivity.resolveScreenFromIntent(screenExtra = "chat")
        org.junit.Assert.assertNull(screen)
    }

    @Test
    fun parseScreenFromWidgetSettingsIntent() {
        val screen = MainActivity.resolveScreenFromIntent(screenExtra = "settings", openSettings = true)
        assertEquals("settings", screen)
    }

    @Test
    fun parseScreenFromLegacyBooleanFlags() {
        assertEquals("settings", MainActivity.resolveScreenFromIntent(screenExtra = null, openSettings = true))
        assertEquals("sync_details", MainActivity.resolveScreenFromIntent(screenExtra = null, openSyncDetails = true))
        assertEquals("manual", MainActivity.resolveScreenFromIntent(screenExtra = null, openManual = true))
        assertEquals("export", MainActivity.resolveScreenFromIntent(screenExtra = null, openExport = true))
    }

    @Test
    fun defaultIntentHasNoScreen() {
        assertNull(MainActivity.resolveScreenFromIntent(screenExtra = null))
    }
}
