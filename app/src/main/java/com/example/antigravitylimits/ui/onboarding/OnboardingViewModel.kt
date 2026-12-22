package com.example.antigravitylimits.ui.onboarding

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.OnboardingRepository
import com.example.antigravitylimits.data.storage.OnboardingPreferences
import com.example.antigravitylimits.widget.WidgetPinHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class OnboardingUiState(
    val currentStep: OnboardingStep = OnboardingStep.PRE_FLIGHT,
    val connectionStatus: String = OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND,
    val isDiscovering: Boolean = false,
    val isPairing: Boolean = false,
    val isTesting: Boolean = false,
    val collectorAddress: String = "",
    val pairingCode: String = "",
    val isPaired: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val limitsState: AntigravityLimitsState? = null,
    val selectedWidgetIndex: Int = 2, // 0: Small, 1: Medium, 2: Large
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val pinnedSuccessCount: Int = 0,
    val isFetchingQr: Boolean = false
)

class OnboardingViewModel(
    private val repository: OnboardingRepository,
    private val preferences: OnboardingPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    init {
        loadInitialState()
    }

    fun loadInitialState() {
        viewModelScope.launch {
            val isPaired = preferences.isPairedFlow.first()
            val bridgeUrl = preferences.bridgeUrlFlow.first()
            val notifEnabled = preferences.notificationsEnabledFlow.first()
            val state = preferences.stateFlow.first()

            val statusLabel = when {
                isPaired -> OnboardingLogic.mapSourceStatusToLabel(state.sourceStatus)
                bridgeUrl.isNotBlank() -> OnboardingLogic.STATUS_PAIRING_REQUIRED
                else -> OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND
            }

            _uiState.value = _uiState.value.copy(
                isPaired = isPaired,
                collectorAddress = if (bridgeUrl.isNotBlank()) bridgeUrl else "",
                hasNotificationPermission = notifEnabled,
                connectionStatus = statusLabel,
                limitsState = state
            )
        }
    }

    fun setNotificationPermission(granted: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationsEnabled(granted)
            _uiState.value = _uiState.value.copy(hasNotificationPermission = granted)
        }
    }

    fun setCollectorAddress(address: String) {
        _uiState.value = _uiState.value.copy(collectorAddress = address, errorMessage = null, infoMessage = null)
    }

    fun setPairingCode(code: String) {
        if (code.length <= 6) {
            _uiState.value = _uiState.value.copy(pairingCode = code, errorMessage = null, infoMessage = null)
        }
    }

    fun handleScannedQr(rawPayload: String?) {
        when (val result = PairingQrParser.parse(rawPayload)) {
            is PairingQrResult.Valid -> {
                _uiState.value = _uiState.value.copy(
                    collectorAddress = result.address,
                    pairingCode = result.code,
                    errorMessage = null,
                    infoMessage = "Pairing details loaded. Review the address and tap Pair to finish."
                )
            }
            is PairingQrResult.Invalid -> {
                _uiState.value = _uiState.value.copy(
                    errorMessage = result.reason,
                    infoMessage = null
                )
            }
        }
    }

    fun handleScanFailure(message: String) {
        _uiState.value = _uiState.value.copy(
            errorMessage = message,
            infoMessage = null
        )
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    fun setSelectedWidgetIndex(index: Int) {
        _uiState.value = _uiState.value.copy(selectedWidgetIndex = OnboardingLogic.coerceWidgetIndex(index))
    }

    fun goToStep(step: OnboardingStep) {
        if (!OnboardingLogic.canTransitionToStep(_uiState.value.currentStep, step, _uiState.value.isPaired)) {
            val err = when (step) {
                OnboardingStep.WIDGET_PREVIEW -> "Pairing with workstation required before choosing widgets."
                OnboardingStep.COMPLETE -> "Pairing with workstation required before completing setup."
                else -> "Invalid step transition."
            }
            _uiState.value = _uiState.value.copy(errorMessage = err)
            return
        }
        _uiState.value = _uiState.value.copy(currentStep = step, errorMessage = null)
    }

    fun testCollectorAddress() {
        val currentUrl = _uiState.value.collectorAddress.trim()
        val candidates = OnboardingLogic.getProbeCandidates(currentUrl)

        if (candidates.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                connectionStatus = OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND,
                errorMessage = "Enter a valid workstation address starting with https:// (or http://127.0.0.1 for local testing)."
            )
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isDiscovering = true,
                connectionStatus = OnboardingLogic.STATUS_CONNECTING,
                errorMessage = null
            )

            var discoveredUrl: String? = null
            withContext(Dispatchers.IO) {
                for (url in candidates) {
                    try {
                        val base = url.removeSuffix("/").removeSuffix("/quota")
                        val healthUrl = "$base/health"
                        val req = Request.Builder().url(healthUrl).get().build()
                        probeClient.newCall(req).execute().use { response ->
                            if (response.isSuccessful || response.code == 401) {
                                discoveredUrl = "$base/quota"
                                return@withContext
                            }
                        }
                    } catch (_: Exception) {
                        // probe next candidate
                    }
                }
            }

            val finalDiscoveredUrl = discoveredUrl
            if (finalDiscoveredUrl != null) {
                _uiState.value = _uiState.value.copy(
                    isDiscovering = false,
                    collectorAddress = finalDiscoveredUrl,
                    connectionStatus = OnboardingLogic.STATUS_PAIRING_REQUIRED,
                    errorMessage = null
                )
            } else {
                _uiState.value = _uiState.value.copy(
                    isDiscovering = false,
                    connectionStatus = OnboardingLogic.STATUS_COLLECTOR_NOT_FOUND,
                    errorMessage = "Collector connection failed. Verify PC bridge is running and URL is reachable."
                )
            }
        }
    }

    fun pairWithCollector() {
        val address = _uiState.value.collectorAddress.trim()
        val code = _uiState.value.pairingCode.trim()

        if (!OnboardingLogic.isValidCollectorAddress(address)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Enter a valid workstation address starting with https:// (or http://127.0.0.1 for local testing)."
            )
            return
        }
        if (!OnboardingLogic.isValidPairingCode(code)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Enter the 6-digit numeric pairing code from your PC."
            )
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isPairing = true,
                connectionStatus = OnboardingLogic.STATUS_CONNECTING,
                errorMessage = null
            )

            val pairResult = repository.pairWithBridge(address, code)
            pairResult.fold(
                onSuccess = {
                    val refreshRes = repository.refreshLimits()
                    val state = refreshRes.getOrNull() ?: preferences.stateFlow.first()
                    val statusLabel = OnboardingLogic.mapSourceStatusToLabel(state.sourceStatus)

                    _uiState.value = _uiState.value.copy(
                        isPairing = false,
                        isPaired = true,
                        connectionStatus = statusLabel,
                        limitsState = state,
                        pairingCode = "",
                        currentStep = OnboardingStep.WIDGET_PREVIEW
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isPairing = false,
                        connectionStatus = OnboardingLogic.STATUS_PAIRING_REQUIRED,
                        errorMessage = error.message ?: "Pairing failed. Verify 6-digit code and ensure PC bridge is running."
                    )
                }
            )
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isTesting = true, errorMessage = null)
            val refreshRes = repository.refreshLimits()
            val state = refreshRes.getOrNull() ?: preferences.stateFlow.first()
            val statusLabel = OnboardingLogic.mapSourceStatusToLabel(state.sourceStatus)
            _uiState.value = _uiState.value.copy(
                isTesting = false,
                connectionStatus = statusLabel,
                limitsState = state
            )
        }
    }

    // Refresh QR payload from bridge without modifying pairing/auth state
    fun refreshQr() {
        // Prevent duplicate concurrent refreshes
        if (_uiState.value.isFetchingQr) return
        _uiState.value = _uiState.value.copy(isFetchingQr = true, errorMessage = null)
        viewModelScope.launch {
            val result = repository.fetchQrPayload()
            result.fold(onSuccess = { payload ->
                // Process payload as scanned QR
                handleScannedQr(payload)
                _uiState.value = _uiState.value.copy(isFetchingQr = false)
            }, onFailure = { error ->
                _uiState.value = _uiState.value.copy(
                    isFetchingQr = false,
                    errorMessage = error.message ?: "QR refresh failed"
                )
            })
        }
    }

    fun pinWidget(context: Context, size: WidgetPinHelper.WidgetSize): Boolean {
        val success = WidgetPinHelper.requestPinWidget(context, size)
        if (success) {
            _uiState.value = _uiState.value.copy(
                pinnedSuccessCount = _uiState.value.pinnedSuccessCount + 1
            )
        }
        return success
    }

    fun completeOnboarding(onFinished: () -> Unit) {
        val state = _uiState.value
        if (!OnboardingLogic.isEligibleForCompletion(state.isPaired, state.limitsState?.sourceStatus, state.currentStep)) {
            val err = when {
                !state.isPaired -> "Pairing required before completing setup."
                state.limitsState?.sourceStatus != SourceStatus.LIVE -> "Live telemetry required to complete setup (current state: ${state.connectionStatus})."
                state.currentStep != OnboardingStep.COMPLETE -> "Complete prior setup steps before finishing."
                else -> "Setup cannot be completed in current state."
            }
            _uiState.value = _uiState.value.copy(errorMessage = err)
            return
        }

        viewModelScope.launch {
            preferences.setOnboardingCompleted(true)
            repository.updateWidgets()
            onFinished()
        }
    }

    fun dismissOnboarding(onDismissed: () -> Unit) {
        viewModelScope.launch {
            preferences.setOnboardingCompleted(true)
            onDismissed()
        }
    }
}
