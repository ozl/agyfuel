package com.example.antigravitylimits.data.storage

import com.example.antigravitylimits.data.model.AntigravityLimitsState
import kotlinx.coroutines.flow.Flow

/** Storage boundary used by onboarding for deterministic JVM tests. */
interface OnboardingPreferences {
    val isPairedFlow: Flow<Boolean>
    val bridgeUrlFlow: Flow<String>
    val notificationsEnabledFlow: Flow<Boolean>
    val stateFlow: Flow<AntigravityLimitsState>
    suspend fun setNotificationsEnabled(enabled: Boolean)
    suspend fun setOnboardingCompleted(completed: Boolean)
}
