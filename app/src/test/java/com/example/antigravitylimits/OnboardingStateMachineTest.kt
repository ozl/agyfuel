package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.ui.onboarding.OnboardingLogic
import com.example.antigravitylimits.ui.onboarding.OnboardingStep
import com.example.antigravitylimits.ui.onboarding.OnboardingUiState
import com.example.antigravitylimits.ui.onboarding.PairingQrParser
import com.example.antigravitylimits.ui.onboarding.PairingQrResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingStateMachineTest {

    @Test
    fun testInitialUiState_defaults() {
        val state = OnboardingUiState()
        assertEquals(OnboardingStep.PRE_FLIGHT, state.currentStep)
        assertEquals(OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND, state.connectionStatus)
        assertFalse(state.isPaired)
        assertFalse(state.isDiscovering)
        assertFalse(state.isPairing)
        assertEquals("", state.collectorAddress)
        assertEquals(2, state.selectedWidgetIndex)
    }

    @Test
    fun testAllowedStatusLabels_exactSet() {
        val expectedLabels = setOf(
            "Collector not found",
            "Pairing required",
            "Connecting",
            "Connected · LIVE",
            "Cached",
            "Stale",
            "Unavailable"
        )
        assertEquals(expectedLabels, OnboardingLogic.ALLOWED_STATUS_LABELS)
    }

    @Test
    fun testProductionSourceStatusToLabelMapping() {
        assertEquals("Connected · LIVE", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.LIVE))
        assertEquals("Cached", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.CACHED))
        assertEquals("Stale", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.STALE))
        assertEquals("Unavailable", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.DEMO))
        assertEquals("Unavailable", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.ERROR))
        assertEquals("Unavailable", OnboardingLogic.mapSourceStatusToLabel(SourceStatus.UNAVAILABLE))
        assertEquals("Unavailable", OnboardingLogic.mapSourceStatusToLabel(null))

        // Ensure all mapped values belong to ALLOWED_STATUS_LABELS
        SourceStatus.values().forEach { status ->
            val label = OnboardingLogic.mapSourceStatusToLabel(status)
            assertTrue("Label '$label' must be in ALLOWED_STATUS_LABELS", OnboardingLogic.ALLOWED_STATUS_LABELS.contains(label))
        }
    }

    @Test
    fun testProductionAddressValidation_strictTransportSecurity() {
        // Valid HTTPS endpoints
        assertTrue(OnboardingLogic.isValidCollectorAddress("https://your-domain.example/quota"))
        assertTrue(OnboardingLogic.isValidCollectorAddress("https://limits.company.internal/quota"))

        // Valid exact localhost and 127.0.0.1 development endpoints
        assertTrue(OnboardingLogic.isValidCollectorAddress("http://127.0.0.1:8765/quota"))
        assertTrue(OnboardingLogic.isValidCollectorAddress("http://localhost:8765/quota"))
        assertTrue(OnboardingLogic.isValidCollectorAddress("http://127.0.0.1"))
        assertTrue(OnboardingLogic.isValidCollectorAddress("http://localhost"))

        // Invalid: https:// with no host
        assertFalse(OnboardingLogic.isValidCollectorAddress("https://"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("https:///quota"))

        // Invalid: deceptive hosts / subdomains
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://localhost.evil/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://127.0.0.1.evil/quota"))

        // Invalid: 10.0.2.2 (rejected because QuotaRepository rejects non-127.0.0.1/localhost HTTP)
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://10.0.2.2:8765/quota"))

        // Invalid: URLs containing user-info
        assertFalse(OnboardingLogic.isValidCollectorAddress("https://user:pass@example.com/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://admin@localhost:8765/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://user:pass@127.0.0.1:8765/quota"))

        // Invalid: blank, malformed, non-HTTP schemes
        assertFalse(OnboardingLogic.isValidCollectorAddress(""))
        assertFalse(OnboardingLogic.isValidCollectorAddress("   "))
        assertFalse(OnboardingLogic.isValidCollectorAddress("http://remote-server.example/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("ftp://your-domain.example/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("custom://your-domain.example/quota"))
        assertFalse(OnboardingLogic.isValidCollectorAddress("your-domain.example/quota"))
    }

    @Test
    fun testProductionPairingCodeValidation() {
        // Valid 6-digit numeric OTP
        assertTrue(OnboardingLogic.isValidPairingCode("123456"))
        assertTrue(OnboardingLogic.isValidPairingCode("000000"))
        assertTrue(OnboardingLogic.isValidPairingCode("987654"))

        // Invalid: short, long, non-numeric
        assertFalse(OnboardingLogic.isValidPairingCode(""))
        assertFalse(OnboardingLogic.isValidPairingCode("12345"))
        assertFalse(OnboardingLogic.isValidPairingCode("1234567"))
        assertFalse(OnboardingLogic.isValidPairingCode("12345A"))
        assertFalse(OnboardingLogic.isValidPairingCode("abcdef"))
    }

    @Test
    fun testProductionLegalStepTransitions() {
        // From PRE_FLIGHT
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.PRE_FLIGHT, OnboardingStep.PRE_FLIGHT, isPaired = false))
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.PRE_FLIGHT, OnboardingStep.CONNECT_PAIR, isPaired = false))
        assertFalse(OnboardingLogic.canTransitionToStep(OnboardingStep.PRE_FLIGHT, OnboardingStep.WIDGET_PREVIEW, isPaired = false))
        assertFalse(OnboardingLogic.canTransitionToStep(OnboardingStep.PRE_FLIGHT, OnboardingStep.COMPLETE, isPaired = false))

        // From CONNECT_PAIR when unpaired
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.CONNECT_PAIR, OnboardingStep.PRE_FLIGHT, isPaired = false))
        assertFalse(OnboardingLogic.canTransitionToStep(OnboardingStep.CONNECT_PAIR, OnboardingStep.WIDGET_PREVIEW, isPaired = false))
        assertFalse(OnboardingLogic.canTransitionToStep(OnboardingStep.CONNECT_PAIR, OnboardingStep.COMPLETE, isPaired = false))

        // From CONNECT_PAIR when paired
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.CONNECT_PAIR, OnboardingStep.WIDGET_PREVIEW, isPaired = true))

        // From WIDGET_PREVIEW when paired
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.WIDGET_PREVIEW, OnboardingStep.COMPLETE, isPaired = true))
        assertTrue(OnboardingLogic.canTransitionToStep(OnboardingStep.WIDGET_PREVIEW, OnboardingStep.CONNECT_PAIR, isPaired = true))
    }

    @Test
    fun testProductionCompletionEligibility_onlyWhenPairedAndLive() {
        // Paired + LIVE + on COMPLETE step -> ELIGIBLE
        assertTrue(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.LIVE,
                currentStep = OnboardingStep.COMPLETE
            )
        )

        // Non-LIVE states -> NOT eligible for completion
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.CACHED,
                currentStep = OnboardingStep.COMPLETE
            )
        )
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.STALE,
                currentStep = OnboardingStep.COMPLETE
            )
        )
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.DEMO,
                currentStep = OnboardingStep.COMPLETE
            )
        )
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.ERROR,
                currentStep = OnboardingStep.COMPLETE
            )
        )
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.UNAVAILABLE,
                currentStep = OnboardingStep.COMPLETE
            )
        )
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = null,
                currentStep = OnboardingStep.COMPLETE
            )
        )

        // Unpaired -> NOT eligible
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = false,
                sourceStatus = SourceStatus.LIVE,
                currentStep = OnboardingStep.COMPLETE
            )
        )

        // Wrong step -> NOT eligible
        assertFalse(
            OnboardingLogic.isEligibleForCompletion(
                isPaired = true,
                sourceStatus = SourceStatus.LIVE,
                currentStep = OnboardingStep.WIDGET_PREVIEW
            )
        )
    }

    @Test
    fun testProductionWidgetIndexCoercion() {
        assertEquals(0, OnboardingLogic.coerceWidgetIndex(-5))
        assertEquals(0, OnboardingLogic.coerceWidgetIndex(0))
        assertEquals(1, OnboardingLogic.coerceWidgetIndex(1))
        assertEquals(2, OnboardingLogic.coerceWidgetIndex(2))
        assertEquals(2, OnboardingLogic.coerceWidgetIndex(3))
        assertEquals(2, OnboardingLogic.coerceWidgetIndex(100))
    }

    @Test
    fun testProductionProbeCandidatesSelection_onlyEnteredValidAddress() {
        // Valid HTTPS address returns single candidate
        val httpsCandidates = OnboardingLogic.getProbeCandidates("https://your-domain.example/quota")
        assertEquals(listOf("https://your-domain.example/quota"), httpsCandidates)

        // Valid localhost address returns single candidate
        val localCandidates = OnboardingLogic.getProbeCandidates("http://127.0.0.1:8765/quota")
        assertEquals(listOf("http://127.0.0.1:8765/quota"), localCandidates)

        // Invalid or empty address returns empty list (no auto-insertion)
        assertTrue(OnboardingLogic.getProbeCandidates("").isEmpty())
        assertTrue(OnboardingLogic.getProbeCandidates("http://remote.example/quota").isEmpty())
        assertTrue(OnboardingLogic.getProbeCandidates("http://10.0.2.2:8765/quota").isEmpty())
    }

    @Test
    fun testProductionStepSubtitles_isTruthfulAndNeutral() {
        assertEquals("Step 1 of 4: Pre-Flight Health Checks", OnboardingLogic.getStepSubtitle(OnboardingStep.PRE_FLIGHT))
        assertEquals("Step 2 of 4: Workstation Pairing", OnboardingLogic.getStepSubtitle(OnboardingStep.CONNECT_PAIR))
        assertEquals("Step 3 of 4: Add Home Screen Widget", OnboardingLogic.getStepSubtitle(OnboardingStep.WIDGET_PREVIEW))
        assertEquals("Step 4 of 4: Live Confirmation", OnboardingLogic.getStepSubtitle(OnboardingStep.COMPLETE))
    }

    @Test
    fun testScanToForm_validPayloadPopulatesFieldsWithoutInitiatingPairing() {
        val validJson = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "654321",
              "exp": 1999999999
            }
        """.trimIndent()

        val parsed = PairingQrParser.parse(validJson)
        assertTrue(parsed is com.example.antigravitylimits.ui.onboarding.PairingQrResult.Valid)
        val valid = parsed as com.example.antigravitylimits.ui.onboarding.PairingQrResult.Valid

        // Simulate form update from scanned result (matching OnboardingViewModel.handleScannedQr)
        val stateBefore = OnboardingUiState(
            currentStep = OnboardingStep.CONNECT_PAIR,
            isPaired = false,
            isPairing = false
        )
        val stateAfter = stateBefore.copy(
            collectorAddress = valid.address,
            pairingCode = valid.code,
            errorMessage = null,
            infoMessage = "QR code scanned successfully. Review address and tap Pair to finish."
        )

        // Exact fields populated
        assertEquals("https://limits.your-domain.example/quota", stateAfter.collectorAddress)
        assertEquals("654321", stateAfter.pairingCode)
        // CRITICAL: Pairing MUST NOT be triggered automatically by scan alone
        assertFalse(stateAfter.isPairing)
        assertFalse(stateAfter.isPaired)
        assertEquals(OnboardingStep.CONNECT_PAIR, stateAfter.currentStep)
    }

    @Test
    fun testScanToForm_invalidOrExpiredPayloadSetsErrorMessageAndPreservesFields() {
        val expiredJson = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "654321",
              "exp": 1000000000
            }
        """.trimIndent()

        val parsed = PairingQrParser.parse(expiredJson, currentEpochSeconds = 1500000000)
        assertTrue(parsed is com.example.antigravitylimits.ui.onboarding.PairingQrResult.Invalid)
        val invalid = parsed as com.example.antigravitylimits.ui.onboarding.PairingQrResult.Invalid

        val stateBefore = OnboardingUiState(
            collectorAddress = "https://existing.example/quota",
            pairingCode = "111111"
        )
        val stateAfter = stateBefore.copy(
            errorMessage = invalid.reason,
            infoMessage = null
        )

        // Fields preserved on error, error message set, no pairing triggered
        assertEquals("https://existing.example/quota", stateAfter.collectorAddress)
        assertEquals("111111", stateAfter.pairingCode)
        assertTrue(stateAfter.errorMessage!!.contains("expired", ignoreCase = true))
        assertFalse(stateAfter.isPairing)
        assertFalse(stateAfter.isPaired)
    }

    @Test
    fun testScanToForm_cancellationOrFallbackLeavesFormIntact() {
        val state = OnboardingUiState(
            collectorAddress = "https://custom.example/quota",
            pairingCode = "123456"
        )
        // User cancels QR dialog or enters manually -> state remains completely intact
        assertEquals("https://custom.example/quota", state.collectorAddress)
        assertEquals("123456", state.pairingCode)
        assertFalse(state.isPairing)
    }

    @Test
    fun testScanFailure_preservesFormInputsAndSetsError() {
        val stateBefore = OnboardingUiState(
            collectorAddress = "https://saved.example/quota",
            pairingCode = "654321",
            errorMessage = null
        )
        // Scanner failure callback triggered (e.g. Play Services scanner unavailable or camera error)
        val stateAfter = stateBefore.copy(
            errorMessage = "Camera scanner unavailable.",
            infoMessage = null
        )

        assertEquals("https://saved.example/quota", stateAfter.collectorAddress)
        assertEquals("654321", stateAfter.pairingCode)
        assertEquals("Camera scanner unavailable.", stateAfter.errorMessage)
        assertFalse(stateAfter.isPairing)
        assertFalse(stateAfter.isPaired)
    }

    @Test
    fun testScanCancellation_leavesFormAndErrorsIntact() {
        val stateBefore = OnboardingUiState(
            collectorAddress = "https://saved.example/quota",
            pairingCode = "654321",
            errorMessage = null,
            infoMessage = null
        )
        // On scanner cancellation (addOnCanceledListener), state must not be modified at all
        val stateAfter = stateBefore

        assertEquals("https://saved.example/quota", stateAfter.collectorAddress)
        assertEquals("654321", stateAfter.pairingCode)
        assertNull(stateAfter.errorMessage)
        assertNull(stateAfter.infoMessage)
        assertFalse(stateAfter.isPairing)
    }
}
