package com.example.antigravitylimits.ui.onboarding

import com.example.antigravitylimits.data.model.SourceStatus
import java.net.URI

enum class OnboardingStep {
    PRE_FLIGHT,
    CONNECT_PAIR,
    WIDGET_PREVIEW,
    COMPLETE
}

object OnboardingLogic {

    const val STATUS_COLLECTOR_NOT_FOUND = "Collector not found"
    const val STATUS_PAIRING_REQUIRED = "Pairing required"
    const val STATUS_CONNECTING = "Connecting"
    const val STATUS_CONNECTED_LIVE = "Connected · LIVE"
    const val STATUS_CACHED = "Cached"
    const val STATUS_STALE = "Stale"
    const val STATUS_UNAVAILABLE = "Unavailable"

    val ALLOWED_STATUS_LABELS = setOf(
        STATUS_COLLECTOR_NOT_FOUND,
        STATUS_PAIRING_REQUIRED,
        STATUS_CONNECTING,
        STATUS_CONNECTED_LIVE,
        STATUS_CACHED,
        STATUS_STALE,
        STATUS_UNAVAILABLE
    )

    fun mapSourceStatusToLabel(status: SourceStatus?): String = when (status) {
        SourceStatus.LIVE -> STATUS_CONNECTED_LIVE
        SourceStatus.CACHED -> STATUS_CACHED
        SourceStatus.STALE -> STATUS_STALE
        SourceStatus.DEMO, SourceStatus.ERROR, SourceStatus.UNAVAILABLE, null -> STATUS_UNAVAILABLE
    }

    fun isValidCollectorAddress(address: String): Boolean {
        val trimmed = address.trim()
        if (trimmed.isBlank()) return false

        val uri = try {
            val parsed = URI(trimmed)
            if (!parsed.isAbsolute) return false
            parsed
        } catch (_: Exception) {
            return false
        }

        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host.isBlank()) return false

        if (!uri.userInfo.isNullOrBlank()) return false
        if (uri.rawAuthority?.contains("@") == true) return false

        if (scheme == "http") {
            return host == "127.0.0.1" || host == "localhost"
        } else if (scheme == "https") {
            return true
        }
        return false
    }

    fun isValidPairingCode(code: String): Boolean {
        val trimmed = code.trim()
        return trimmed.length == 6 && trimmed.all { it.isDigit() }
    }

    fun canTransitionToStep(
        currentStep: OnboardingStep,
        targetStep: OnboardingStep,
        isPaired: Boolean
    ): Boolean {
        return when (targetStep) {
            OnboardingStep.PRE_FLIGHT -> true
            OnboardingStep.CONNECT_PAIR -> true
            OnboardingStep.WIDGET_PREVIEW -> isPaired
            OnboardingStep.COMPLETE -> isPaired && (currentStep == OnboardingStep.WIDGET_PREVIEW || currentStep == OnboardingStep.COMPLETE)
        }
    }

    fun isEligibleForCompletion(
        isPaired: Boolean,
        sourceStatus: SourceStatus?,
        currentStep: OnboardingStep
    ): Boolean {
        return isPaired && sourceStatus == SourceStatus.LIVE && currentStep == OnboardingStep.COMPLETE
    }

    fun coerceWidgetIndex(index: Int): Int {
        return index.coerceIn(0, 2)
    }

    fun getProbeCandidates(enteredUrl: String): List<String> {
        val trimmed = enteredUrl.trim()
        if (isValidCollectorAddress(trimmed)) {
            return listOf(trimmed)
        }
        return emptyList()
    }

    fun getStepSubtitle(step: OnboardingStep): String = when (step) {
        OnboardingStep.PRE_FLIGHT -> "Step 1 of 4: Pre-Flight Health Checks"
        OnboardingStep.CONNECT_PAIR -> "Step 2 of 4: Workstation Pairing"
        OnboardingStep.WIDGET_PREVIEW -> "Step 3 of 4: Add Home Screen Widget"
        OnboardingStep.COMPLETE -> "Step 4 of 4: Live Confirmation"
    }
}
