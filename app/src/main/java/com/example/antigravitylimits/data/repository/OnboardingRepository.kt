package com.example.antigravitylimits.data.repository

import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot

/** Minimal boundary used by onboarding so QR refresh and pairing can be unit-tested. */
interface OnboardingRepository {
    suspend fun pairWithBridge(bridgeUrl: String, pairingCode: String): Result<String>
    suspend fun refreshLimits(): Result<AntigravityLimitsState>
    suspend fun fetchQrPayload(): Result<String>
    suspend fun fetchAgentStatus(): Result<AgentStatusSnapshot>
    fun updateWidgets()
}
