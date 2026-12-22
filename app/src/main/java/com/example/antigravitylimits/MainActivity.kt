package com.example.antigravitylimits

import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.example.antigravitylimits.data.repository.QuotaRepository
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.worker.QuotaSyncWorker
import com.example.antigravitylimits.theme.AntigravityLimitsTheme
import com.example.antigravitylimits.ui.dashboard.DashboardScreen
import com.example.antigravitylimits.ui.onboarding.OnboardingScreen
import com.example.antigravitylimits.ui.agent.AgentSessionScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var repository: QuotaRepository
    private lateinit var preferences: LimitsPreferences
    private val currentScreen = mutableStateOf<String?>(null)
    private val currentSessionId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        preferences = LimitsPreferences(applicationContext)
        repository = QuotaRepository(applicationContext, preferences)

        CoroutineScope(Dispatchers.IO).launch {
            QuotaSyncWorker.schedule(applicationContext)
        }

        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4301)
        }

        setContent {
            val themeMode by preferences.themeModeFlow.collectAsState(
                initial = com.example.antigravitylimits.data.model.ThemeMode.AUTOMATIC
            )
            val isOnboardingCompleted by preferences.isOnboardingCompletedFlow.collectAsState(
                initial = true
            )
            val isPaired by preferences.isPairedFlow.collectAsState(
                initial = false
            )

            AntigravityLimitsTheme(themeMode = themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val showOnboarding = (!isOnboardingCompleted && !isPaired && currentScreen.value == null) || currentScreen.value == "onboarding"

                    if (showOnboarding) {
                        OnboardingScreen(
                            repository = repository,
                            preferences = preferences,
                            onComplete = {
                                currentScreen.value = null
                            }
                        )
                    } else if (currentScreen.value == "agent_session") {
                        AgentSessionScreen(
                            preferences = preferences,
                            sessionId = currentSessionId.value,
                            onBack = { currentScreen.value = null }
                        )
                    } else {
                        DashboardScreen(
                            repository = repository,
                            preferences = preferences,
                            initialScreen = currentScreen.value,
                            onClearInitialScreen = { currentScreen.value = null },
                            onOpenOnboarding = { currentScreen.value = "onboarding" }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    companion object {
        fun resolveScreenFromIntent(
            screenExtra: String?,
            openSettings: Boolean = false,
            openSyncDetails: Boolean = false,
            openManual: Boolean = false,
            openExport: Boolean = false
        ): String? {
            return screenExtra?.takeUnless { it == "chat" }
                ?: if (openSettings) "settings"
                else if (openSyncDetails) "sync_details"
                else if (openManual) "manual"
                else if (openExport) "export"
                else null
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val screen = resolveScreenFromIntent(
            screenExtra = intent.getStringExtra("screen"),
            openSettings = intent.getBooleanExtra("open_settings", false),
            openSyncDetails = intent.getBooleanExtra("open_sync_details", false),
            openManual = intent.getBooleanExtra("open_manual", false),
            openExport = intent.getBooleanExtra("open_export", false)
        )
        currentScreen.value = screen
        if (screen == "agent_session") currentSessionId.value = intent.getStringExtra("session_id")
    }
}
