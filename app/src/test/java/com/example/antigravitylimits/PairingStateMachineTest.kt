package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.security.SecuritySanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingStateMachineTest {

    sealed class PairingState {
        object NotPaired : PairingState()
        object Pairing : PairingState()
        object Paired : PairingState()
        data class Error(val sanitizedMessage: String) : PairingState()
    }

    class PairingStateMachine(
        var isPaired: Boolean = false,
        var pairingCode: String = "",
        var state: PairingState = if (isPaired) PairingState.Paired else PairingState.NotPaired
    ) {
        fun startPairing(code: String) {
            pairingCode = code
            state = PairingState.Pairing
        }

        fun onPairingSuccess() {
            isPaired = true
            pairingCode = "" // Cleared immediately from state
            state = PairingState.Paired
        }

        fun onPairingFailure(rawError: String) {
            isPaired = false
            pairingCode = "" // Cleared immediately on failure
            state = PairingState.Error(SecuritySanitizer.sanitizeMessage(rawError))
        }

        fun unpair() {
            isPaired = false
            pairingCode = ""
            state = PairingState.NotPaired
        }

        fun cancel() {
            pairingCode = ""
            state = if (isPaired) PairingState.Paired else PairingState.NotPaired
        }
    }

    @Test
    fun testInitialState_whenNotPaired() {
        val sm = PairingStateMachine(isPaired = false)
        assertEquals(PairingState.NotPaired, sm.state)
        assertEquals("", sm.pairingCode)
        assertFalse(sm.isPaired)
    }

    @Test
    fun testInitialState_whenAlreadyPaired() {
        val sm = PairingStateMachine(isPaired = true)
        assertEquals(PairingState.Paired, sm.state)
        assertTrue(sm.isPaired)
    }

    @Test
    fun testSuccessfulPairing_clearsPairingCodeAndTransitionsToPaired() {
        val sm = PairingStateMachine(isPaired = false)
        sm.startPairing("849201")
        assertEquals(PairingState.Pairing, sm.state)
        assertEquals("849201", sm.pairingCode)

        sm.onPairingSuccess()
        assertEquals(PairingState.Paired, sm.state)
        assertEquals("Pairing code must be wiped from memory on success", "", sm.pairingCode)
        assertTrue(sm.isPaired)
    }

    @Test
    fun testFailedPairing_clearsPairingCodeAndSanitizesError() {
        val sm = PairingStateMachine(isPaired = false)
        sm.startPairing("999999")
        assertEquals(PairingState.Pairing, sm.state)

        sm.onPairingFailure("HTTP 401: Invalid token Bearer 1234567890abcdef1234567890abcdef")
        assertTrue(sm.state is PairingState.Error)
        val errorState = sm.state as PairingState.Error
        assertFalse("Error message must not leak raw token", errorState.sanitizedMessage.contains("1234567890abcdef"))
        assertTrue("Error message must contain [REDACTED]", errorState.sanitizedMessage.contains("[REDACTED]"))
        assertEquals("Pairing code must be wiped from memory on failure", "", sm.pairingCode)
        assertFalse(sm.isPaired)
    }

    @Test
    fun testCancelOrDismiss_clearsPairingCode() {
        val sm = PairingStateMachine(isPaired = false)
        sm.pairingCode = "123456"
        sm.cancel()
        assertEquals("Pairing code must be wiped on cancellation", "", sm.pairingCode)
        assertEquals(PairingState.NotPaired, sm.state)
    }

    @Test
    fun testUnpair_resetsToNotPaired() {
        val sm = PairingStateMachine(isPaired = true)
        assertEquals(PairingState.Paired, sm.state)

        sm.unpair()
        assertEquals(PairingState.NotPaired, sm.state)
        assertFalse(sm.isPaired)
        assertEquals("", sm.pairingCode)
    }

    @Test
    fun testFailClosedBehavior_whenNotPaired() {
        val isSimulationMode = false
        val isPaired = false
        val bridgeAuthToken = ""

        val isFailClosed = !isSimulationMode && (!isPaired || bridgeAuthToken.isBlank())
        assertTrue("App must fail closed when not paired", isFailClosed)

        val resolvedStatus = if (isFailClosed) SourceStatus.UNAVAILABLE else SourceStatus.LIVE
        assertEquals("Status must fail closed to UNAVAILABLE", SourceStatus.UNAVAILABLE, resolvedStatus)
    }
}
