package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.repository.OnboardingRepository
import com.example.antigravitylimits.data.storage.OnboardingPreferences
import com.example.antigravitylimits.ui.onboarding.OnboardingViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Before
import org.junit.After

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    @Before
    fun setUpMainDispatcher() { Dispatchers.setMain(StandardTestDispatcher()) }

    @After
    fun tearDownMainDispatcher() { Dispatchers.resetMain() }

    @Test
    fun refreshQr_appliesPayloadAndClearsLoading() = runTest {
        val repository = FakeRepository(Result.success("{\"endpoint\":\"http://127.0.0.1:8765/quota\",\"code\":\"123456\"}"))
        val viewModel = OnboardingViewModel(repository, FakePreferences())
        advanceUntilIdle()

        viewModel.refreshQr()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isFetchingQr)
        assertEquals("http://127.0.0.1:8765/quota", viewModel.uiState.value.collectorAddress)
        assertEquals("123456", viewModel.uiState.value.pairingCode)
    }

    @Test
    fun refreshQr_reportsFailureAndClearsLoading() = runTest {
        val viewModel = OnboardingViewModel(FakeRepository(Result.failure(IllegalStateException("offline"))), FakePreferences())
        advanceUntilIdle()

        viewModel.refreshQr()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isFetchingQr)
        assertEquals("offline", viewModel.uiState.value.errorMessage)
    }

    @Test
    fun refreshQr_ignoresDuplicateRequests() = runTest {
        val repository = FakeRepository(Result.success("{\"endpoint\":\"http://127.0.0.1:8765/quota\",\"code\":\"123456\"}"))
        val viewModel = OnboardingViewModel(repository, FakePreferences())
        advanceUntilIdle()

        viewModel.refreshQr()
        viewModel.refreshQr()
        advanceUntilIdle()

        assertEquals(1, repository.fetchCount)
    }

    @Test
    fun dismissOnboarding_freshUnpairedUser_persistsCompletionAndExitsOnboarding() = runTest {
        val preferences = FakePreferences()
        val viewModel = OnboardingViewModel(FakeRepository(Result.failure(IllegalStateException("unused"))), preferences)
        advanceUntilIdle()

        var currentScreen: String? = null
        var dismissed = false
        val isPaired = false
        fun shouldShowOnboarding(): Boolean =
            (!preferences.onboardingCompleted && !isPaired && currentScreen == null) || currentScreen == "onboarding"

        assertTrue(shouldShowOnboarding())

        viewModel.dismissOnboarding {
            dismissed = true
            currentScreen = null
        }
        advanceUntilIdle()

        assertTrue(dismissed)
        assertTrue(preferences.onboardingCompleted)
        assertFalse(shouldShowOnboarding())
    }

    @Test
    fun dismissOnboarding_waitsForPersistenceBeforeInvokingCallback() = runTest {
        val gate = CompletableDeferred<Unit>()
        val preferences = FakePreferences(persistGate = gate)
        val viewModel = OnboardingViewModel(FakeRepository(Result.failure(IllegalStateException("unused"))), preferences)
        advanceUntilIdle()

        var dismissed = false
        viewModel.dismissOnboarding { dismissed = true }
        advanceUntilIdle()

        // Persistence is still suspended; callback must not have fired yet
        assertFalse(dismissed)
        assertFalse(preferences.onboardingCompleted)

        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(preferences.onboardingCompleted)
        assertTrue(dismissed)
    }

    @Test
    fun dismissOnboarding_settingsReentry_exitsToDashboardAndKeepsCompleted() = runTest {
        val preferences = FakePreferences(initialCompleted = true)
        val viewModel = OnboardingViewModel(FakeRepository(Result.failure(IllegalStateException("unused"))), preferences)
        advanceUntilIdle()

        var currentScreen: String? = "onboarding"
        viewModel.dismissOnboarding { currentScreen = null }
        advanceUntilIdle()

        assertEquals(null, currentScreen)
        assertTrue(preferences.onboardingCompleted)
    }

    @Test
    fun pastedPairingDetails_fillFieldsWithoutPairing() = runTest {
        val repository = FakeRepository(Result.failure(IllegalStateException("unused")))
        val viewModel = OnboardingViewModel(repository, FakePreferences())
        advanceUntilIdle()

        viewModel.handleScannedQr("""{"endpoint":"https://your-domain.example/quota","code":"123456"}""")
        advanceUntilIdle()

        assertEquals("https://your-domain.example/quota", viewModel.uiState.value.collectorAddress)
        assertEquals("123456", viewModel.uiState.value.pairingCode)
        assertFalse(viewModel.uiState.value.isPaired)
        assertEquals(0, repository.pairCount)
        assertEquals(0, repository.fetchCount)
    }

    @Test
    fun invalidPastedDetails_preserveExistingFieldsAndDoNotPair() = runTest {
        val repository = FakeRepository(Result.failure(IllegalStateException("unused")))
        val viewModel = OnboardingViewModel(repository, FakePreferences())
        advanceUntilIdle()
        viewModel.setCollectorAddress("https://your-domain.example/quota")
        viewModel.setPairingCode("123456")

        viewModel.handleScannedQr("""{"endpoint":"https://your-domain.example/quota","code":"654321","token":"forbidden"}""")
        advanceUntilIdle()

        assertEquals("https://your-domain.example/quota", viewModel.uiState.value.collectorAddress)
        assertEquals("123456", viewModel.uiState.value.pairingCode)
        assertTrue(viewModel.uiState.value.errorMessage != null)
        assertEquals(0, repository.pairCount)
    }

    private class FakeRepository(private val qrResult: Result<String>) : OnboardingRepository {
        var fetchCount = 0
        var pairCount = 0
        override suspend fun fetchQrPayload(): Result<String> { fetchCount++; return qrResult }
        override suspend fun fetchAgentStatus() = Result.success(AgentStatusSnapshot())
        override suspend fun pairWithBridge(bridgeUrl: String, pairingCode: String): Result<String> {
            pairCount++
            return Result.success("")
        }
        override suspend fun refreshLimits() = Result.success(AntigravityLimitsState())
        override fun updateWidgets() = Unit
    }

    private class FakePreferences(
        initialCompleted: Boolean = false,
        private val persistGate: CompletableDeferred<Unit>? = null
    ) : OnboardingPreferences {
        private val paired = MutableStateFlow(false)
        private val bridge = MutableStateFlow("")
        private val notifications = MutableStateFlow(false)
        private val state = MutableStateFlow(AntigravityLimitsState())
        override val isPairedFlow: Flow<Boolean> = paired
        override val bridgeUrlFlow: Flow<String> = bridge
        override val notificationsEnabledFlow: Flow<Boolean> = notifications
        override val stateFlow: Flow<AntigravityLimitsState> = state
        var onboardingCompleted = initialCompleted
        override suspend fun setNotificationsEnabled(enabled: Boolean) { notifications.value = enabled }
        override suspend fun setOnboardingCompleted(completed: Boolean) {
            persistGate?.await()
            onboardingCompleted = completed
        }
    }
}
