package com.example.antigravitylimits.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.model.ThemeMode
import com.example.antigravitylimits.data.security.EncryptedBridgeStorage
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class SettingsPayload(
    val simulationMode: Boolean,
    val bridgeUrl: String,
    val themeMode: ThemeMode,
    val notificationsEnabled: Boolean,
    val notif5hLowEnabled: Boolean,
    val threshold5h: Int,
    val notifWeeklyLowEnabled: Boolean,
    val thresholdWeekly: Int,
    val notifWeeklyResetApproachingEnabled: Boolean,
    val notifWeeklyResetCompletedEnabled: Boolean,
    val notifDataStaleEnabled: Boolean,
    val staleThresholdMinutes: Int = 30,
    val notifCollectorOfflineEnabled: Boolean,
    val notifSyncRestoredEnabled: Boolean
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "antigravity_limits_prefs")

class LimitsPreferences(
    private val context: Context,
    customSecureStorage: com.example.antigravitylimits.data.security.SecureBridgeStorage? = null,
    customDataStore: DataStore<Preferences>? = null
) : OnboardingPreferences {
    private val dataStore: DataStore<Preferences> = customDataStore ?: context.dataStore
    private val secureStorage: com.example.antigravitylimits.data.security.SecureBridgeStorage? by lazy {
        customSecureStorage ?: try { EncryptedBridgeStorage() } catch (_: Exception) { null }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    companion object {
        val KEY_LIMITS_STATE_JSON = stringPreferencesKey("limits_state_json")
        val KEY_AGENT_STATUS_JSON = stringPreferencesKey("agent_status_json")
        val KEY_AGENT_NOTIFICATION_SIGNATURES = stringSetPreferencesKey("agent_notification_signatures")
        val KEY_CODEX_STATE_JSON = stringPreferencesKey("codex_state_json")
        val KEY_MANUAL_CODEX_SNAPSHOT_JSON = stringPreferencesKey("manual_codex_snapshot_json")
        val KEY_MANUAL_OPENAI_SNAPSHOT_JSON = stringPreferencesKey("manual_openai_snapshot_json")
        val KEY_BRIDGE_URL = stringPreferencesKey("bridge_url")
        val KEY_BRIDGE_AUTH_TOKEN_CIPHER = stringPreferencesKey("bridge_auth_token_cipher")
        val KEY_BRIDGE_AUTH_TOKEN_IV = stringPreferencesKey("bridge_auth_token_iv")
        val KEY_SIMULATION_ENABLED = booleanPreferencesKey("simulation_enabled")
        val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val KEY_LOW_QUOTA_THRESHOLD = intPreferencesKey("low_quota_threshold")
        val KEY_5H_LOW_THRESHOLD = intPreferencesKey("low_quota_threshold_5h")
        val KEY_WEEKLY_LOW_THRESHOLD = intPreferencesKey("low_quota_threshold_weekly")
        val KEY_STALE_THRESHOLD_MINUTES = intPreferencesKey("stale_threshold_minutes")

        val KEY_NOTIF_5H_LOW_ENABLED = booleanPreferencesKey("notif_5h_low_enabled")
        val KEY_NOTIF_WEEKLY_LOW_ENABLED = booleanPreferencesKey("notif_weekly_low_enabled")
        val KEY_NOTIF_WEEKLY_RESET_APPROACHING_ENABLED = booleanPreferencesKey("notif_weekly_reset_approaching_enabled")
        val KEY_NOTIF_WEEKLY_RESET_COMPLETED_ENABLED = booleanPreferencesKey("notif_weekly_reset_completed_enabled")
        val KEY_NOTIF_DATA_STALE_ENABLED = booleanPreferencesKey("notif_data_stale_enabled")
        val KEY_NOTIF_COLLECTOR_OFFLINE_ENABLED = booleanPreferencesKey("notif_collector_offline_enabled")
        val KEY_NOTIF_SYNC_RESTORED_ENABLED = booleanPreferencesKey("notif_sync_restored_enabled")

        val KEY_LATCH_5H_LOW = booleanPreferencesKey("latch_5h_low")
        val KEY_LATCH_WEEKLY_LOW = booleanPreferencesKey("latch_weekly_low")
        val KEY_LATCH_WEEKLY_RESET_APPROACHING = booleanPreferencesKey("latch_weekly_reset_approaching")
        val KEY_LAST_WEEKLY_RESET_EPOCH = longPreferencesKey("last_weekly_reset_epoch")
        val KEY_LATCH_STALE = booleanPreferencesKey("latch_stale")
        val KEY_LATCH_OFFLINE = booleanPreferencesKey("latch_offline")

        val KEY_LAST_NOTIFIED_STATE = stringPreferencesKey("last_notified_state")
        val KEY_LAST_NOTIFIED_5H_EPOCH = longPreferencesKey("last_notified_5h_epoch")
        val KEY_LAST_NOTIFIED_WEEKLY_EPOCH = longPreferencesKey("last_notified_weekly_epoch")
        val KEY_LAST_NOTIFIED_STALE = booleanPreferencesKey("last_notified_stale")
        val KEY_LAST_NOTIFIED_OFFLINE = booleanPreferencesKey("last_notified_offline")

        val KEY_LAST_SYNC_ATTEMPT_EPOCH = longPreferencesKey("last_sync_attempt_epoch")
        val KEY_LAST_SYNC_SUCCESS_EPOCH = longPreferencesKey("last_sync_success_epoch")
        val KEY_LAST_SYNC_DURATION_MS = longPreferencesKey("last_sync_duration_ms")
        val KEY_LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")

        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_TIMER_MODE_GEMINI = stringPreferencesKey("timer_mode_gemini")
        val KEY_TIMER_MODE_CLAUDE = stringPreferencesKey("timer_mode_claude")
        val KEY_GRAPH_MODE_GEMINI = stringPreferencesKey("graph_mode_gemini")
        val KEY_GRAPH_MODE_CLAUDE = stringPreferencesKey("graph_mode_claude")
        val KEY_STANDBY_MODELS_EXPANDED = booleanPreferencesKey("standby_models_expanded")
        val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val KEY_QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val KEY_QUIET_HOURS_START_MINUTE = intPreferencesKey("quiet_hours_start_minute")
        val KEY_QUIET_HOURS_END_MINUTE = intPreferencesKey("quiet_hours_end_minute")
        val KEY_REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val KEY_HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val KEY_WIDGET_DENSITY = stringPreferencesKey("widget_density")
        // Agent notification event toggles (independent per-kind)
        val KEY_NOTIF_AGENT_NEEDS_INPUT_ENABLED = booleanPreferencesKey("notif_agent_needs_input_enabled")
        val KEY_NOTIF_TASK_COMPLETED_ENABLED = booleanPreferencesKey("notif_task_completed_enabled")
        val KEY_NOTIF_TASK_FAILED_ENABLED = booleanPreferencesKey("notif_task_failed_enabled")
        val KEY_NOTIF_TASK_CANCELLED_ENABLED = booleanPreferencesKey("notif_task_cancelled_enabled")
        val KEY_NOTIF_URGENT_BYPASS_QUIET_HOURS = booleanPreferencesKey("notif_urgent_bypass_quiet_hours")

        fun unavailableState(message: String) = AntigravityLimitsState(
            accountEmail = "",
            tierName = "Unavailable",
            categories = emptyList(),
            isSimulationMode = false,
            sourceStatus = SourceStatus.UNAVAILABLE,
            syncError = message,
        )

        fun unavailableCodexState(message: String) = com.example.antigravitylimits.data.model.CodexLimitsState(
            sourceStatus = SourceStatus.UNAVAILABLE,
            syncError = message
        )

        fun parseSavedState(rawJson: String?, json: Json = Json { ignoreUnknownKeys = true; isLenient = true }): AntigravityLimitsState {
            if (rawJson.isNullOrBlank()) {
                return QuotaUtils.createInitialState()
            }
            return try {
                val decoded = json.decodeFromString<AntigravityLimitsState>(rawJson)
                decoded.copy(
                    categories = decoded.categories.map { cat ->
                        if (cat.category == com.example.antigravitylimits.data.model.QuotaCategory.CLAUDE_GPT &&
                            cat.title.equals("Claude and GPT models", ignoreCase = true)
                        ) {
                            cat.copy(title = "Claude models")
                        } else {
                            cat
                        }
                    }
                )
            } catch (e: Exception) {
                unavailableState("Failed to parse saved state: ${e.message}")
            }
        }

        fun parseSavedCodexState(rawJson: String?, json: Json = Json { ignoreUnknownKeys = true; isLenient = true }): com.example.antigravitylimits.data.model.CodexLimitsState {
            if (rawJson.isNullOrBlank()) {
                return com.example.antigravitylimits.data.model.CodexLimitsState()
            }
            return try {
                json.decodeFromString<com.example.antigravitylimits.data.model.CodexLimitsState>(rawJson)
            } catch (e: Exception) {
                unavailableCodexState("Failed to parse saved codex state: ${e.message}")
            }
        }
    }

    override val stateFlow: Flow<AntigravityLimitsState> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val rawJson = prefs[KEY_LIMITS_STATE_JSON]
            parseSavedState(rawJson, json)
        }

    val codexStateFlow: Flow<com.example.antigravitylimits.data.model.CodexLimitsState> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val rawJson = prefs[KEY_CODEX_STATE_JSON]
            parseSavedCodexState(rawJson, json)
        }

    val agentStatusFlow: Flow<AgentStatusSnapshot> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_AGENT_STATUS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<AgentStatusSnapshot>(raw) }.getOrDefault(AgentStatusSnapshot())
            } ?: AgentStatusSnapshot()
        }

    val manualCodexSnapshotFlow: Flow<com.example.antigravitylimits.data.model.CodexPlanLimits?> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val rawJson = prefs[KEY_MANUAL_CODEX_SNAPSHOT_JSON]
            if (!rawJson.isNullOrBlank()) {
                try {
                    json.decodeFromString<com.example.antigravitylimits.data.model.CodexPlanLimits>(rawJson)
                } catch (_: Exception) { null }
            } else null
        }

    val manualOpenAiSnapshotFlow: Flow<com.example.antigravitylimits.data.model.OpenAiApiUsage?> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val rawJson = prefs[KEY_MANUAL_OPENAI_SNAPSHOT_JSON]
            if (!rawJson.isNullOrBlank()) {
                try {
                    json.decodeFromString<com.example.antigravitylimits.data.model.OpenAiApiUsage>(rawJson)
                } catch (_: Exception) { null }
            } else null
        }

    override val bridgeUrlFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_BRIDGE_URL] ?: ""
    }

    val bridgeAuthTokenFlow: Flow<String> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val cipher = prefs[KEY_BRIDGE_AUTH_TOKEN_CIPHER]
            val iv = prefs[KEY_BRIDGE_AUTH_TOKEN_IV]
            if (!cipher.isNullOrBlank() && !iv.isNullOrBlank() && secureStorage != null) {
                try {
                    secureStorage!!.decrypt(cipher, iv).orEmpty()
                } catch (_: Exception) {
                    ""
                }
            } else {
                ""
            }
        }

    override val isPairedFlow: Flow<Boolean> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val cipher = prefs[KEY_BRIDGE_AUTH_TOKEN_CIPHER]
            val iv = prefs[KEY_BRIDGE_AUTH_TOKEN_IV]
            if (cipher.isNullOrBlank() || iv.isNullOrBlank() || secureStorage == null) {
                false
            } else {
                try {
                    val decrypted = secureStorage!!.decrypt(cipher, iv)
                    !decrypted.isNullOrBlank()
                } catch (_: Exception) {
                    false
                }
            }
        }

    val simulationEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SIMULATION_ENABLED] ?: false
    }

    override val notificationsEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIFICATIONS_ENABLED] ?: false
    }

    val lowQuotaThresholdFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_LOW_QUOTA_THRESHOLD] ?: 15
    }

    val threshold5hFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_5H_LOW_THRESHOLD] ?: prefs[KEY_LOW_QUOTA_THRESHOLD] ?: 15
    }

    val thresholdWeeklyFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_WEEKLY_LOW_THRESHOLD] ?: 15
    }

    val staleThresholdMinutesFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_STALE_THRESHOLD_MINUTES] ?: 30
    }

    val notif5hLowEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_5H_LOW_ENABLED] ?: true
    }

    val notifWeeklyLowEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_WEEKLY_LOW_ENABLED] ?: true
    }

    val notifWeeklyResetApproachingEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_WEEKLY_RESET_APPROACHING_ENABLED] ?: true
    }

    val notifWeeklyResetCompletedEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_WEEKLY_RESET_COMPLETED_ENABLED] ?: true
    }

    val notifDataStaleEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_DATA_STALE_ENABLED] ?: true
    }

    val notifCollectorOfflineEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_COLLECTOR_OFFLINE_ENABLED] ?: true
    }

    val notifSyncRestoredEnabledFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_NOTIF_SYNC_RESTORED_ENABLED] ?: true
    }

    val hapticsEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_HAPTICS_ENABLED] ?: true }
    val quietHoursEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_QUIET_HOURS_ENABLED] ?: false }
    val quietHoursStartMinuteFlow: Flow<Int> = dataStore.data.map { it[KEY_QUIET_HOURS_START_MINUTE] ?: 22 * 60 }
    val quietHoursEndMinuteFlow: Flow<Int> = dataStore.data.map { it[KEY_QUIET_HOURS_END_MINUTE] ?: 7 * 60 }
    val reducedMotionFlow: Flow<Boolean> = dataStore.data.map { it[KEY_REDUCED_MOTION] ?: false }
    val highContrastFlow: Flow<Boolean> = dataStore.data.map { it[KEY_HIGH_CONTRAST] ?: false }
    val widgetDensityFlow: Flow<String> = dataStore.data.map { it[KEY_WIDGET_DENSITY] ?: "balanced" }
    // Agent notification event toggles — each kind independently suppressible
    val notifAgentNeedsInputEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_NOTIF_AGENT_NEEDS_INPUT_ENABLED] ?: true }
    val notifTaskCompletedEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_NOTIF_TASK_COMPLETED_ENABLED] ?: false }
    val notifTaskFailedEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_NOTIF_TASK_FAILED_ENABLED] ?: true }
    val notifTaskCancelledEnabledFlow: Flow<Boolean> = dataStore.data.map { it[KEY_NOTIF_TASK_CANCELLED_ENABLED] ?: false }
    val notifUrgentBypassQuietHoursFlow: Flow<Boolean> = dataStore.data.map { it[KEY_NOTIF_URGENT_BYPASS_QUIET_HOURS] ?: false }

    val lastNotifiedStateFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_NOTIFIED_STATE] ?: "UNKNOWN"
    }

    val lastNotified5hEpochFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_NOTIFIED_5H_EPOCH] ?: 0L
    }

    val lastNotifiedWeeklyEpochFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_NOTIFIED_WEEKLY_EPOCH] ?: 0L
    }

    val lastNotifiedStaleFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_NOTIFIED_STALE] ?: false
    }

    val alertStateFlow: Flow<com.example.antigravitylimits.data.worker.AlertState> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            com.example.antigravitylimits.data.worker.AlertState(
                is5hLowLatched = prefs[KEY_LATCH_5H_LOW] ?: false,
                isWeeklyLowLatched = prefs[KEY_LATCH_WEEKLY_LOW] ?: false,
                isWeeklyResetApproachingLatched = prefs[KEY_LATCH_WEEKLY_RESET_APPROACHING] ?: false,
                lastWeeklyResetEpochMs = prefs[KEY_LAST_WEEKLY_RESET_EPOCH] ?: 0L,
                isStaleLatched = prefs[KEY_LATCH_STALE] ?: false,
                isOfflineLatched = prefs[KEY_LATCH_OFFLINE] ?: false
            )
        }

    val lastNotifiedOfflineFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_NOTIFIED_OFFLINE] ?: false
    }

    val lastSyncAttemptEpochFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_SYNC_ATTEMPT_EPOCH] ?: 0L
    }

    val lastSyncSuccessEpochFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_SYNC_SUCCESS_EPOCH] ?: 0L
    }

    val lastSyncDurationMsFlow: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_SYNC_DURATION_MS] ?: 0L
    }

    val lastSyncErrorFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_LAST_SYNC_ERROR] ?: ""
    }

    val themeModeFlow: Flow<com.example.antigravitylimits.data.model.ThemeMode> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_THEME_MODE]?.let { runCatching { com.example.antigravitylimits.data.model.ThemeMode.valueOf(it) }.getOrNull() }
                ?: com.example.antigravitylimits.data.model.ThemeMode.AUTOMATIC
        }

    val timerModeGeminiFlow: Flow<com.example.antigravitylimits.data.model.TimerMode> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_TIMER_MODE_GEMINI]?.let { runCatching { com.example.antigravitylimits.data.model.TimerMode.valueOf(it) }.getOrNull() }
                ?: com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
        }

    val timerModeClaudeFlow: Flow<com.example.antigravitylimits.data.model.TimerMode> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_TIMER_MODE_CLAUDE]?.let { runCatching { com.example.antigravitylimits.data.model.TimerMode.valueOf(it) }.getOrNull() }
                ?: com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
        }

    val graphModeGeminiFlow: Flow<com.example.antigravitylimits.data.model.GraphMode> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_GRAPH_MODE_GEMINI]?.let { runCatching { com.example.antigravitylimits.data.model.GraphMode.valueOf(it) }.getOrNull() }
                ?: com.example.antigravitylimits.data.model.GraphMode.RING
        }

    val graphModeClaudeFlow: Flow<com.example.antigravitylimits.data.model.GraphMode> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_GRAPH_MODE_CLAUDE]?.let { runCatching { com.example.antigravitylimits.data.model.GraphMode.valueOf(it) }.getOrNull() }
                ?: com.example.antigravitylimits.data.model.GraphMode.RING
        }

    val standbyModelsExpandedFlow: Flow<Boolean> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_STANDBY_MODELS_EXPANDED] ?: false
        }

    val isOnboardingCompletedFlow: Flow<Boolean> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] ?: false
        }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun resetOnboarding() {
        dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = false
        }
    }

    suspend fun setThemeMode(mode: com.example.antigravitylimits.data.model.ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    suspend fun setTimerMode(group: String, mode: com.example.antigravitylimits.data.model.TimerMode) {
        dataStore.edit { prefs ->
            if (group.contains("claude", ignoreCase = true)) {
                prefs[KEY_TIMER_MODE_CLAUDE] = mode.name
            } else {
                prefs[KEY_TIMER_MODE_GEMINI] = mode.name
            }
        }
    }

    suspend fun toggleTimerMode(group: String = "gemini"): com.example.antigravitylimits.data.model.TimerMode {
        var newMode = com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
        dataStore.edit { prefs ->
            if (group.contains("claude", ignoreCase = true)) {
                val current = prefs[KEY_TIMER_MODE_CLAUDE]?.let {
                    runCatching { com.example.antigravitylimits.data.model.TimerMode.valueOf(it) }.getOrNull()
                } ?: com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                newMode = if (current == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) {
                    com.example.antigravitylimits.data.model.TimerMode.WEEKLY
                } else {
                    com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                }
                prefs[KEY_TIMER_MODE_CLAUDE] = newMode.name
            } else {
                val current = prefs[KEY_TIMER_MODE_GEMINI]?.let {
                    runCatching { com.example.antigravitylimits.data.model.TimerMode.valueOf(it) }.getOrNull()
                } ?: com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                newMode = if (current == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) {
                    com.example.antigravitylimits.data.model.TimerMode.WEEKLY
                } else {
                    com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                }
                prefs[KEY_TIMER_MODE_GEMINI] = newMode.name
            }
        }
        return newMode
    }

    suspend fun setGraphMode(group: String, mode: com.example.antigravitylimits.data.model.GraphMode) {
        dataStore.edit { prefs ->
            if (group.contains("claude", ignoreCase = true)) {
                prefs[KEY_GRAPH_MODE_CLAUDE] = mode.name
            } else {
                prefs[KEY_GRAPH_MODE_GEMINI] = mode.name
            }
        }
    }

    suspend fun toggleGraphMode(group: String = "gemini"): com.example.antigravitylimits.data.model.GraphMode {
        var newMode = com.example.antigravitylimits.data.model.GraphMode.RING
        dataStore.edit { prefs ->
            val current = prefs[KEY_GRAPH_MODE_GEMINI]?.let {
                runCatching { com.example.antigravitylimits.data.model.GraphMode.valueOf(it) }.getOrNull()
            } ?: com.example.antigravitylimits.data.model.GraphMode.RING
            newMode = if (current == com.example.antigravitylimits.data.model.GraphMode.RING) {
                com.example.antigravitylimits.data.model.GraphMode.BAR
            } else {
                com.example.antigravitylimits.data.model.GraphMode.RING
            }
            prefs[KEY_GRAPH_MODE_GEMINI] = newMode.name
            prefs[KEY_GRAPH_MODE_CLAUDE] = newMode.name
        }
        return newMode
    }

    suspend fun saveState(state: AntigravityLimitsState) {
        val rawJson = json.encodeToString(state)
        dataStore.edit { prefs ->
            prefs[KEY_LIMITS_STATE_JSON] = rawJson
        }
        if (state.codexState.sourceStatus != SourceStatus.UNAVAILABLE || state.codexState.planLimits.isAvailable || state.codexState.apiUsage.isConfigured) {
            saveCodexState(state.codexState)
        }
    }

    /**
     * Atomically compares existing stored state with candidate state and persists candidate
     * ONLY if candidate.observedAtEpochMs >= existing.observedAtEpochMs.
     * Returns true if candidate was committed, false if rejected due to newer existing data.
     */
    suspend fun saveStateIfNewer(candidate: AntigravityLimitsState): Boolean {
        var accepted = false
        val candidateJson = json.encodeToString(candidate)
        dataStore.edit { prefs ->
            val existingRaw = prefs[KEY_LIMITS_STATE_JSON]
            if (existingRaw.isNullOrBlank()) {
                prefs[KEY_LIMITS_STATE_JSON] = candidateJson
                accepted = true
            } else {
                val existing = parseSavedState(existingRaw, json)
                if (candidate.observedAtEpochMs > 0L && existing.observedAtEpochMs > candidate.observedAtEpochMs) {
                    // Existing state is strictly newer; reject candidate
                    accepted = false
                } else {
                    prefs[KEY_LIMITS_STATE_JSON] = candidateJson
                    accepted = true
                }
            }
        }
        if (accepted && (candidate.codexState.sourceStatus != SourceStatus.UNAVAILABLE || candidate.codexState.planLimits.isAvailable || candidate.codexState.apiUsage.isConfigured)) {
            saveCodexState(candidate.codexState)
        }
        return accepted
    }

    suspend fun saveCodexState(state: com.example.antigravitylimits.data.model.CodexLimitsState) {
        val rawJson = json.encodeToString(state)
        dataStore.edit { prefs ->
            prefs[KEY_CODEX_STATE_JSON] = rawJson
        }
    }

    suspend fun saveAgentStatus(snapshot: AgentStatusSnapshot) {
        dataStore.edit { prefs ->
            prefs[KEY_AGENT_STATUS_JSON] = json.encodeToString(snapshot)
        }
    }

    suspend fun hasAgentNotificationSignature(signature: String): Boolean =
        dataStore.data.map { it[KEY_AGENT_NOTIFICATION_SIGNATURES]?.contains(signature) == true }.first()

    suspend fun rememberAgentNotificationSignature(signature: String) {
        dataStore.edit { prefs ->
            val existing = prefs[KEY_AGENT_NOTIFICATION_SIGNATURES].orEmpty()
            prefs[KEY_AGENT_NOTIFICATION_SIGNATURES] = (existing + signature).toList().takeLast(100).toSet()
        }
    }

    suspend fun saveManualCodexSnapshot(snapshot: com.example.antigravitylimits.data.model.CodexPlanLimits) {
        val rawJson = json.encodeToString(snapshot)
        dataStore.edit { prefs ->
            prefs[KEY_MANUAL_CODEX_SNAPSHOT_JSON] = rawJson
        }
    }

    suspend fun clearManualCodexSnapshot() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_MANUAL_CODEX_SNAPSHOT_JSON)
        }
    }

    suspend fun saveManualOpenAiSnapshot(snapshot: com.example.antigravitylimits.data.model.OpenAiApiUsage) {
        val rawJson = json.encodeToString(snapshot)
        dataStore.edit { prefs ->
            prefs[KEY_MANUAL_OPENAI_SNAPSHOT_JSON] = rawJson
        }
    }

    suspend fun clearManualOpenAiSnapshot() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_MANUAL_OPENAI_SNAPSHOT_JSON)
        }
    }

    suspend fun saveBridgeUrl(url: String) {
        dataStore.edit { prefs ->
            prefs[KEY_BRIDGE_URL] = url
        }
    }

    suspend fun saveBridgeAuthToken(token: String) {
        if (token.isBlank() || secureStorage == null) {
            dataStore.edit { prefs ->
                prefs.remove(KEY_BRIDGE_AUTH_TOKEN_CIPHER)
                prefs.remove(KEY_BRIDGE_AUTH_TOKEN_IV)
            }
            return
        }

        val storage = secureStorage ?: return
        val (cipher, iv) = storage.encrypt(token)
        dataStore.edit { prefs ->
            prefs[KEY_BRIDGE_AUTH_TOKEN_CIPHER] = cipher
            prefs[KEY_BRIDGE_AUTH_TOKEN_IV] = iv
        }
    }

    suspend fun clearBridgeAuthToken() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_BRIDGE_AUTH_TOKEN_CIPHER)
            prefs.remove(KEY_BRIDGE_AUTH_TOKEN_IV)
        }
    }

    suspend fun setSimulationEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SIMULATION_ENABLED] = enabled
        }
    }

    override suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setLowQuotaThreshold(threshold: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_LOW_QUOTA_THRESHOLD] = threshold
            prefs[KEY_5H_LOW_THRESHOLD] = threshold
        }
    }

    suspend fun setThreshold5h(threshold: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_5H_LOW_THRESHOLD] = threshold
        }
    }

    suspend fun setThresholdWeekly(threshold: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_WEEKLY_LOW_THRESHOLD] = threshold
        }
    }

    suspend fun setStaleThresholdMinutes(minutes: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_STALE_THRESHOLD_MINUTES] = minutes
        }
    }

    suspend fun setNotif5hLowEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_5H_LOW_ENABLED] = enabled
        }
    }

    suspend fun setNotifWeeklyLowEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_WEEKLY_LOW_ENABLED] = enabled
        }
    }

    suspend fun setNotifWeeklyResetApproachingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_WEEKLY_RESET_APPROACHING_ENABLED] = enabled
        }
    }

    suspend fun setNotifWeeklyResetCompletedEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_WEEKLY_RESET_COMPLETED_ENABLED] = enabled
        }
    }

    suspend fun setNotifDataStaleEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_DATA_STALE_ENABLED] = enabled
        }
    }

    suspend fun setNotifCollectorOfflineEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_COLLECTOR_OFFLINE_ENABLED] = enabled
        }
    }

    suspend fun setNotifSyncRestoredEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_SYNC_RESTORED_ENABLED] = enabled
        }
    }

    suspend fun saveWidgetPresentationSettings(
        hapticsEnabled: Boolean,
        quietHoursEnabled: Boolean,
        quietHoursStartMinute: Int,
        quietHoursEndMinute: Int,
        reducedMotion: Boolean,
        highContrast: Boolean,
        widgetDensity: String
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_HAPTICS_ENABLED] = hapticsEnabled
            prefs[KEY_QUIET_HOURS_ENABLED] = quietHoursEnabled
            prefs[KEY_QUIET_HOURS_START_MINUTE] = quietHoursStartMinute.coerceIn(0, 1439)
            prefs[KEY_QUIET_HOURS_END_MINUTE] = quietHoursEndMinute.coerceIn(0, 1439)
            prefs[KEY_REDUCED_MOTION] = reducedMotion
            prefs[KEY_HIGH_CONTRAST] = highContrast
            prefs[KEY_WIDGET_DENSITY] = widgetDensity.takeIf { it in setOf("compact", "balanced", "expanded") } ?: "balanced"
        }
    }

    suspend fun setAgentNotificationToggles(
        needsInput: Boolean,
        taskCompleted: Boolean,
        taskFailed: Boolean,
        taskCancelled: Boolean = false,
        urgentBypassQuietHours: Boolean = false
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_NOTIF_AGENT_NEEDS_INPUT_ENABLED] = needsInput
            prefs[KEY_NOTIF_TASK_COMPLETED_ENABLED] = taskCompleted
            prefs[KEY_NOTIF_TASK_FAILED_ENABLED] = taskFailed
            prefs[KEY_NOTIF_TASK_CANCELLED_ENABLED] = taskCancelled
            prefs[KEY_NOTIF_URGENT_BYPASS_QUIET_HOURS] = urgentBypassQuietHours
        }
    }

    suspend fun setStandbyModelsExpanded(expanded: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_STANDBY_MODELS_EXPANDED] = expanded
        }
    }

    suspend fun saveAllSettings(settings: SettingsPayload) {
        dataStore.edit { prefs ->
            prefs[KEY_SIMULATION_ENABLED] = settings.simulationMode
            prefs[KEY_BRIDGE_URL] = settings.bridgeUrl.trim()
            prefs[KEY_THEME_MODE] = settings.themeMode.name
            prefs[KEY_NOTIFICATIONS_ENABLED] = settings.notificationsEnabled
            prefs[KEY_NOTIF_5H_LOW_ENABLED] = settings.notif5hLowEnabled
            prefs[KEY_5H_LOW_THRESHOLD] = settings.threshold5h
            prefs[KEY_NOTIF_WEEKLY_LOW_ENABLED] = settings.notifWeeklyLowEnabled
            prefs[KEY_WEEKLY_LOW_THRESHOLD] = settings.thresholdWeekly
            prefs[KEY_NOTIF_WEEKLY_RESET_APPROACHING_ENABLED] = settings.notifWeeklyResetApproachingEnabled
            prefs[KEY_NOTIF_WEEKLY_RESET_COMPLETED_ENABLED] = settings.notifWeeklyResetCompletedEnabled
            prefs[KEY_NOTIF_DATA_STALE_ENABLED] = settings.notifDataStaleEnabled
            prefs[KEY_STALE_THRESHOLD_MINUTES] = settings.staleThresholdMinutes
            prefs[KEY_NOTIF_COLLECTOR_OFFLINE_ENABLED] = settings.notifCollectorOfflineEnabled
            prefs[KEY_NOTIF_SYNC_RESTORED_ENABLED] = settings.notifSyncRestoredEnabled
        }
    }

    suspend fun setLastNotifiedState(state: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_NOTIFIED_STATE] = state
        }
    }

    suspend fun saveLastNotifiedState(state: String) = setLastNotifiedState(state)

    suspend fun setLastNotified5hEpoch(epochMs: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_NOTIFIED_5H_EPOCH] = epochMs
        }
    }

    suspend fun saveLastNotified5hEpoch(epochMs: Long) = setLastNotified5hEpoch(epochMs)

    suspend fun setLastNotifiedWeeklyEpoch(epochMs: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_NOTIFIED_WEEKLY_EPOCH] = epochMs
        }
    }

    suspend fun saveLastNotifiedWeeklyEpoch(epochMs: Long) = setLastNotifiedWeeklyEpoch(epochMs)

    suspend fun setLastNotifiedStale(stale: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_NOTIFIED_STALE] = stale
        }
    }

    suspend fun saveAlertState(state: com.example.antigravitylimits.data.worker.AlertState) {
        dataStore.edit { prefs ->
            prefs[KEY_LATCH_5H_LOW] = state.is5hLowLatched
            prefs[KEY_LATCH_WEEKLY_LOW] = state.isWeeklyLowLatched
            prefs[KEY_LATCH_WEEKLY_RESET_APPROACHING] = state.isWeeklyResetApproachingLatched
            prefs[KEY_LAST_WEEKLY_RESET_EPOCH] = state.lastWeeklyResetEpochMs
            prefs[KEY_LATCH_STALE] = state.isStaleLatched
            prefs[KEY_LATCH_OFFLINE] = state.isOfflineLatched
        }
    }

    suspend fun recordSyncAttempt(attemptEpochMs: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_ATTEMPT_EPOCH] = attemptEpochMs
        }
    }

    suspend fun recordSyncSuccess(durationMs: Long, successEpochMs: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_SUCCESS_EPOCH] = successEpochMs
            prefs[KEY_LAST_SYNC_DURATION_MS] = durationMs
            prefs[KEY_LAST_SYNC_ERROR] = ""
        }
    }

    suspend fun recordSyncFailure(durationMs: Long, error: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_DURATION_MS] = durationMs
            prefs[KEY_LAST_SYNC_ERROR] = error
        }
    }
}
