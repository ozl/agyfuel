package com.example.antigravitylimits.data.repository

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.model.CategoryQuota
import com.example.antigravitylimits.data.model.ModelInfo
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.QuotaWindow
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.widget.AntigravityGlanceWidget
import com.example.antigravitylimits.widget.AntigravityLargeGlanceWidget
import com.example.antigravitylimits.widget.AntigravityMediumGlanceWidget
import com.example.antigravitylimits.widget.AntigravitySmallGlanceWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class QuotaRepository(
    private val context: Context,
    private val preferences: LimitsPreferences = LimitsPreferences(context),
    customClient: OkHttpClient? = null,
    private val onWidgetUpdate: (() -> Unit)? = null
) : OnboardingRepository {
    companion object {
        private val sharedRefreshMutex = Mutex()
        private val sharedCodexRefreshMutex = Mutex()

        internal fun mergeManualCodexSnapshots(
            fetched: com.example.antigravitylimits.data.model.CodexLimitsState,
            manualPlan: com.example.antigravitylimits.data.model.CodexPlanLimits?,
            manualApi: com.example.antigravitylimits.data.model.OpenAiApiUsage?,
            nowMs: Long = System.currentTimeMillis()
        ): com.example.antigravitylimits.data.model.CodexLimitsState {
            var effective = fetched
            if (effective.planLimits.sourceStatus == SourceStatus.UNAVAILABLE && manualPlan != null && manualPlan.remainingPercent != null) {
                val snapAge = nowMs - (manualPlan.capturedAtEpochMs ?: 0L)
                val resetPassed = manualPlan.resetTimestampEpochMs != null && manualPlan.resetTimestampEpochMs <= nowMs
                val snapStatus = if (resetPassed || snapAge > 7 * 86400 * 1000L) SourceStatus.STALE else SourceStatus.LIVE
                effective = effective.copy(planLimits = manualPlan.copy(sourceStatus = snapStatus))
            }
            if (effective.apiUsage.sourceStatus == SourceStatus.UNAVAILABLE && manualApi != null) {
                val apiSnapAge = nowMs - manualApi.observedAtEpochMs
                val apiSnapStatus = if (apiSnapAge > 7 * 86400 * 1000L) SourceStatus.STALE else SourceStatus.LIVE
                effective = effective.copy(apiUsage = manualApi.copy(sourceStatus = apiSnapStatus))
            }
            return effective
        }
    }

    private val httpClient = customClient ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    val limitsState: Flow<AntigravityLimitsState> = preferences.stateFlow
    val codexState: Flow<com.example.antigravitylimits.data.model.CodexLimitsState> = preferences.codexStateFlow

    suspend fun saveManualCodexSnapshot(percent: Int?, resetTimestampEpochMs: Long?, source: String = "Manual Snapshot") {
        if (percent == null) {
            clearManualCodexSnapshot()
            return
        }
        val now = System.currentTimeMillis()
        val snapshot = com.example.antigravitylimits.data.model.CodexPlanLimits(
            remainingPercent = percent,
            resetTimestampEpochMs = resetTimestampEpochMs,
            capturedAtEpochMs = now,
            source = source,
            sourceStatus = SourceStatus.LIVE
        )
        preferences.saveManualCodexSnapshot(snapshot)
        val currentCodex = preferences.codexStateFlow.first()
        val updatedCodexState = currentCodex.copy(
            planLimits = snapshot,
            lastUpdatedEpochMs = now
        )
        preferences.saveCodexState(updatedCodexState)
        val currentLimits = limitsState.first()
        preferences.saveState(currentLimits.copy(codexState = updatedCodexState))
        updateWidgets()
    }

    suspend fun clearManualCodexSnapshot() {
        preferences.clearManualCodexSnapshot()
        val currentCodex = preferences.codexStateFlow.first()
        val updatedCodexState = currentCodex.copy(
            planLimits = com.example.antigravitylimits.data.model.CodexPlanLimits(
                remainingPercent = null,
                resetTimestampEpochMs = null,
                capturedAtEpochMs = null,
                source = "None",
                sourceStatus = SourceStatus.UNAVAILABLE
            ),
            lastUpdatedEpochMs = System.currentTimeMillis()
        )
        preferences.saveCodexState(updatedCodexState)
        val currentLimits = limitsState.first()
        preferences.saveState(currentLimits.copy(codexState = updatedCodexState))
        updateWidgets()
    }

    suspend fun saveManualOpenAiSpendSnapshot(
        spendUsd: Double?,
        budgetUsd: Double?,
        source: String = "Manual Snapshot"
    ) {
        val now = System.currentTimeMillis()
        val snapshot = com.example.antigravitylimits.data.model.OpenAiApiUsage(
            spendUsd = spendUsd,
            budgetLimitUsd = budgetUsd,
            currency = "USD",
            periodStartEpochMs = null,
            periodEndEpochMs = null,
            observedAtEpochMs = now,
            sourceStatus = if (spendUsd != null) SourceStatus.LIVE else SourceStatus.UNAVAILABLE,
            errorMessage = if (spendUsd != null) null else "Organization usage access unavailable"
        )
        preferences.saveManualOpenAiSnapshot(snapshot)
        val currentCodex = preferences.codexStateFlow.first()
        val updatedCodexState = currentCodex.copy(
            apiUsage = snapshot,
            lastUpdatedEpochMs = now
        )
        preferences.saveCodexState(updatedCodexState)
        updateWidgets()
    }

    suspend fun clearManualOpenAiSpendSnapshot() {
        preferences.clearManualOpenAiSnapshot()
        val currentCodex = preferences.codexStateFlow.first()
        val updatedCodexState = currentCodex.copy(
            apiUsage = com.example.antigravitylimits.data.model.OpenAiApiUsage(
                spendUsd = null,
                budgetLimitUsd = null,
                currency = "USD",
                periodStartEpochMs = null,
                periodEndEpochMs = null,
                observedAtEpochMs = 0L,
                sourceStatus = SourceStatus.UNAVAILABLE,
                errorMessage = "Organization usage access unavailable"
            ),
            lastUpdatedEpochMs = System.currentTimeMillis()
        )
        preferences.saveCodexState(updatedCodexState)
        updateWidgets()
    }

    override suspend fun refreshLimits(): Result<AntigravityLimitsState> = withContext(Dispatchers.IO) {
        sharedRefreshMutex.withLock {
            val startTime = System.currentTimeMillis()
            preferences.recordSyncAttempt(startTime)
            val simulationEnabled = preferences.simulationEnabledFlow.first()
            val bridgeUrl = preferences.bridgeUrlFlow.first()
            val authToken = preferences.bridgeAuthTokenFlow.first()
            val staleMinutes = preferences.staleThresholdMinutesFlow.first()
            val staleThresholdMs = staleMinutes * 60 * 1000L

            try {
                val updatedState: AntigravityLimitsState = when {
                    simulationEnabled -> fetchSimulatedState()
                    bridgeUrl.isBlank() -> error("Bridge URL is not configured")
                    authToken.isBlank() -> error("Bridge authentication token is not configured")
                    else -> {
                        val fetched = fetchFromBridge(bridgeUrl, authToken)
                        val age = System.currentTimeMillis() - fetched.observedAtEpochMs
                        val resolvedStatus = if (age > staleThresholdMs) {
                            SourceStatus.STALE
                        } else {
                            fetched.sourceStatus
                        }

                        // If bridge plan limits or spend are unconfigured, overlay locally saved manual snapshots if available
                        val manualSnap = preferences.manualCodexSnapshotFlow.first()
                        val manualApiSnap = preferences.manualOpenAiSnapshotFlow.first()

                        var effectiveCodexState = fetched.codexState

                        if (effectiveCodexState.planLimits.sourceStatus == SourceStatus.UNAVAILABLE && manualSnap != null) {
                            val snapAge = System.currentTimeMillis() - (manualSnap.capturedAtEpochMs ?: 0L)
                            val snapStatus = if (snapAge > 7 * 86400 * 1000L) SourceStatus.STALE else SourceStatus.LIVE
                            effectiveCodexState = effectiveCodexState.copy(planLimits = manualSnap.copy(sourceStatus = snapStatus))
                        }

                        if (effectiveCodexState.apiUsage.sourceStatus == SourceStatus.UNAVAILABLE && manualApiSnap != null) {
                            val apiSnapAge = System.currentTimeMillis() - manualApiSnap.observedAtEpochMs
                            val apiSnapStatus = if (apiSnapAge > 7 * 86400 * 1000L) SourceStatus.STALE else SourceStatus.LIVE
                            effectiveCodexState = effectiveCodexState.copy(apiUsage = manualApiSnap.copy(sourceStatus = apiSnapStatus))
                        }

                        fetched.copy(sourceStatus = resolvedStatus, codexState = effectiveCodexState)
                    }
                }

                // Atomic compare-and-swap persistence:
                // Persist ONLY if updatedState is newer or equal to current observedAtEpochMs.
                val accepted = preferences.saveStateIfNewer(updatedState)
                if (!accepted) {
                    // Rejected older snapshot; keep current state without advancing sync freshness or success timestamp
                    val currentState = limitsState.first()
                    return@withLock Result.success(currentState)
                }

                val durationMs = System.currentTimeMillis() - startTime
                preferences.recordSyncSuccess(durationMs)
                updateWidgets()
                Result.success(updatedState)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    throw e
                }
                val durationMs = System.currentTimeMillis() - startTime
                val currentState = limitsState.first()
                val now = System.currentTimeMillis()
                val age = now - currentState.observedAtEpochMs

                val isUnconfigured = !simulationEnabled && (bridgeUrl.isBlank() || authToken.isBlank())
                val fallbackStatus = when {
                    isUnconfigured -> SourceStatus.UNAVAILABLE
                    currentState.categories.isEmpty() -> SourceStatus.UNAVAILABLE
                    age > staleThresholdMs -> SourceStatus.STALE
                    else -> SourceStatus.CACHED
                }

                val sanitizedError = com.example.antigravitylimits.data.security.SecuritySanitizer.sanitizeMessage(
                    e.message ?: "Failed to refresh limits"
                )

                // Preserve last known good quota categories and observedAtEpochMs; only update status, error, and lastUpdated
                val errorState = currentState.copy(
                    sourceStatus = fallbackStatus,
                    isSimulationMode = simulationEnabled,
                    syncError = sanitizedError,
                    lastUpdatedEpochMs = now
                )
                preferences.saveState(errorState)
                preferences.recordSyncFailure(durationMs, sanitizedError)
                updateWidgets()
                Result.failure(e)
            }
        }
    }

    suspend fun refreshCodexLimits(): Result<com.example.antigravitylimits.data.model.CodexLimitsState> = withContext(Dispatchers.IO) {
        sharedCodexRefreshMutex.withLock {
            val bridgeUrl = preferences.bridgeUrlFlow.first()
            val authToken = preferences.bridgeAuthTokenFlow.first()
            val staleMinutes = preferences.staleThresholdMinutesFlow.first()
            val staleThresholdMs = staleMinutes * 60 * 1000L

            try {
                if (bridgeUrl.isBlank()) error("Bridge URL is not configured")
                if (authToken.isBlank()) error("Bridge authentication token is not configured")

                val codexUrl = bridgeUrl.trim().removeSuffix("/").removeSuffix("/quota") + "/codex"
                val fetchedCodex = fetchCodexFromBridge(codexUrl, authToken)

                val age = System.currentTimeMillis() - fetchedCodex.observedAtEpochMs
                val resolvedStatus = if (age > staleThresholdMs) {
                    SourceStatus.STALE
                } else {
                    fetchedCodex.sourceStatus
                }
                val manualSnap = preferences.manualCodexSnapshotFlow.first()
                val manualApiSnap = preferences.manualOpenAiSnapshotFlow.first()
                val mergedCodex = mergeManualCodexSnapshots(
                    fetched = fetchedCodex,
                    manualPlan = manualSnap,
                    manualApi = manualApiSnap,
                    nowMs = System.currentTimeMillis()
                )
                val finalCodexState = mergedCodex.copy(sourceStatus = resolvedStatus)

                // Save strictly to separate CODEX preferences key (does NOT mutate AGY state)
                preferences.saveCodexState(finalCodexState)

                // Update widget state cache
                val currentLimits = limitsState.first()
                preferences.saveState(currentLimits.copy(codexState = finalCodexState))
                updateWidgets()

                Result.success(finalCodexState)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    throw e
                }
                val currentCodex = codexState.first()
                val now = System.currentTimeMillis()
                val age = now - currentCodex.observedAtEpochMs
                val fallbackStatus = when {
                    bridgeUrl.isBlank() || authToken.isBlank() -> SourceStatus.UNAVAILABLE
                    age > staleThresholdMs -> SourceStatus.STALE
                    else -> SourceStatus.CACHED
                }
                val errorCodex = currentCodex.copy(
                    sourceStatus = fallbackStatus,
                    syncError = com.example.antigravitylimits.data.security.SecuritySanitizer.sanitizeMessage(e.message ?: "Failed to refresh Codex limits"),
                    lastUpdatedEpochMs = now
                )
                preferences.saveCodexState(errorCodex)
                val currentLimits = limitsState.first()
                preferences.saveState(currentLimits.copy(codexState = errorCodex))
                updateWidgets()
                Result.failure(e)
            }
        }
    }

    private suspend fun fetchSimulatedState(): AntigravityLimitsState {
        val current = limitsState.first()
        val now = System.currentTimeMillis()
        val baseState = QuotaUtils.createInitialState()

        val updatedCategories = baseState.categories.map { cat ->
            when (cat.category) {
                QuotaCategory.GEMINI -> {
                    cat.copy(
                        weekly = cat.weekly.copy(remainingPercent = 78, isAvailable = true),
                        fiveHour = cat.fiveHour.copy(remainingPercent = 81, isAvailable = true)
                    )
                }
                QuotaCategory.CLAUDE_GPT -> {
                    cat.copy(
                        weekly = cat.weekly.copy(remainingPercent = 100, isAvailable = true),
                        fiveHour = cat.fiveHour.copy(remainingPercent = 100, isAvailable = true)
                    )
                }
                else -> cat
            }
        }

        val simulatedCodex = com.example.antigravitylimits.data.model.CodexLimitsState(
            planLimits = com.example.antigravitylimits.data.model.CodexPlanLimits(
                remainingPercent = 65,
                resetTimestampEpochMs = now + TimeUnit.HOURS.toMillis(3) + TimeUnit.MINUTES.toMillis(20),
                capturedAtEpochMs = now,
                source = "Demo Plan Snapshot",
                sourceStatus = SourceStatus.DEMO
            ),
            apiUsage = com.example.antigravitylimits.data.model.OpenAiApiUsage(
                spendUsd = 14.85,
                budgetLimitUsd = 50.00,
                currency = "USD",
                periodStartEpochMs = now - TimeUnit.DAYS.toMillis(15),
                periodEndEpochMs = now,
                observedAtEpochMs = now,
                sourceStatus = SourceStatus.DEMO,
                errorMessage = null
            ),
            lastUpdatedEpochMs = now,
            observedAtEpochMs = now,
            sourceStatus = SourceStatus.DEMO
        )

        return current.copy(
            tierName = if (current.tierName.isNotBlank() && current.tierName != "Unknown") current.tierName else baseState.tierName,
            activeModelId = if (baseState.activeModelId.isNotBlank()) baseState.activeModelId else current.activeModelId,
            categories = updatedCategories,
            lastUpdatedEpochMs = now,
            observedAtEpochMs = now,
            sourceStatus = SourceStatus.DEMO,
            source = "Demo Data",
            isSimulationMode = true,
            syncError = null,
            codexState = simulatedCodex
        )
    }

    private fun fetchFromBridge(bridgeUrl: String, authToken: String): AntigravityLimitsState {
        val cleanUrl = bridgeUrl.trim()
        val uri = try {
            URI.create(cleanUrl)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid Bridge URL format: ${e.message}")
        }

        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""

        if (scheme == "http") {
            val isLoopback = host == "127.0.0.1" || host == "localhost"
            if (!isLoopback) {
                throw SecurityException("Insecure HTTP connections to remote hosts ($host) are prohibited. Use Cloudflare HTTPS or local ADB loopback (127.0.0.1).")
            }
        } else if (scheme != "https") {
            throw IllegalArgumentException("Unsupported URL scheme '$scheme'. Must be https:// (or local http://127.0.0.1)")
        }

        val reqBuilder = Request.Builder()
            .url(cleanUrl)
            .get()

        if (authToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $authToken")
            reqBuilder.addHeader("X-Bridge-Token", authToken)
        }

        val request = reqBuilder.build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Bridge returned HTTP ${response.code}")
            }
            val body = response.body?.string() ?: throw IllegalStateException("Empty bridge response")
            return BridgeQuotaParser.parse(body)
        }
    }

    private fun fetchCodexFromBridge(codexUrl: String, authToken: String): com.example.antigravitylimits.data.model.CodexLimitsState {
        val cleanUrl = codexUrl.trim()
        val uri = try {
            URI.create(cleanUrl)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid Codex Bridge URL format: ${e.message}")
        }

        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""

        if (scheme == "http") {
            val isLoopback = host == "127.0.0.1" || host == "localhost"
            if (!isLoopback) {
                throw SecurityException("Insecure HTTP connections to remote hosts ($host) are prohibited. Use Cloudflare HTTPS or local ADB loopback (127.0.0.1).")
            }
        } else if (scheme != "https") {
            throw IllegalArgumentException("Unsupported URL scheme '$scheme'. Must be https:// (or local http://127.0.0.1)")
        }

        val reqBuilder = Request.Builder()
            .url(cleanUrl)
            .get()

        if (authToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $authToken")
            reqBuilder.addHeader("X-Bridge-Token", authToken)
        }

        val request = reqBuilder.build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Bridge returned HTTP ${response.code}")
            }
            val body = response.body?.string() ?: throw IllegalStateException("Empty codex bridge response")
            return BridgeQuotaParser.parseCodex(body)
        }
    }

    suspend fun refreshClaudeCodeLimits(): Result<com.example.antigravitylimits.data.model.ClaudeCodeLimitsState> =
        withContext(Dispatchers.IO) {
            val bridgeUrl = preferences.bridgeUrlFlow.first()
            val authToken = preferences.bridgeAuthTokenFlow.first()
            val staleMinutes = preferences.staleThresholdMinutesFlow.first()
            val staleThresholdMs = staleMinutes * 60 * 1000L

            try {
                if (bridgeUrl.isBlank()) error("Bridge URL is not configured")
                if (authToken.isBlank()) error("Bridge authentication token is not configured")

                val claudeUrl = bridgeUrl.trim().removeSuffix("/").removeSuffix("/quota") + "/claude"
                val fetched = fetchClaudeCodeFromBridge(claudeUrl, authToken)

                val age = if (fetched.observedAtEpochMs > 0L) System.currentTimeMillis() - fetched.observedAtEpochMs else 0L
                val resolvedStatus = if (fetched.hasAnyWindow && age > staleThresholdMs) {
                    SourceStatus.STALE
                } else {
                    fetched.sourceStatus
                }
                val finalState = fetched.copy(sourceStatus = resolvedStatus)

                val currentLimits = limitsState.first()
                preferences.saveState(currentLimits.copy(claudeCodeState = finalState))
                updateWidgets()

                Result.success(finalState)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    throw e
                }
                Result.failure(e)
            }
        }

    private fun fetchClaudeCodeFromBridge(
        claudeUrl: String,
        authToken: String
    ): com.example.antigravitylimits.data.model.ClaudeCodeLimitsState {
        val cleanUrl = claudeUrl.trim()
        val uri = try {
            URI.create(cleanUrl)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid Claude Bridge URL format: ${e.message}")
        }

        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""

        if (scheme == "http") {
            val isLoopback = host == "127.0.0.1" || host == "localhost"
            if (!isLoopback) {
                throw SecurityException("Insecure HTTP connections to remote hosts ($host) are prohibited. Use Cloudflare HTTPS or local ADB loopback (127.0.0.1).")
            }
        } else if (scheme != "https") {
            throw IllegalArgumentException("Unsupported URL scheme '$scheme'. Must be https:// (or local http://127.0.0.1)")
        }

        val reqBuilder = Request.Builder()
            .url(cleanUrl)
            .get()

        if (authToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $authToken")
            reqBuilder.addHeader("X-Bridge-Token", authToken)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Bridge returned HTTP ${response.code}")
            }
            val body = response.body?.string() ?: throw IllegalStateException("Empty claude bridge response")
            return BridgeQuotaParser.parseClaudeCodeLimits(body)
        }
    }

    override suspend fun pairWithBridge(bridgeUrl: String, pairingCode: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = bridgeUrl.trim()
        val uri = try { URI.create(trimmed) } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid URL format: ${e.message}"))
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""
        val port = if (uri.port != -1) ":${uri.port}" else ""
        val baseAuthority = if (scheme.isNotBlank() && host.isNotBlank()) "$scheme://$host$port" else trimmed.removeSuffix("/").removeSuffix("/quota")
        if (scheme == "http" && host != "127.0.0.1" && host != "localhost") {
            return@withContext Result.failure(SecurityException("Insecure HTTP connections to remote hosts ($host) are prohibited. Use Cloudflare HTTPS."))
        }
        if (scheme != "http" && scheme != "https") {
            return@withContext Result.failure(IllegalArgumentException("Unsupported URL scheme '$scheme'. Must be https:// (or local http://127.0.0.1)"))
        }
        val payload = """{"pairing_code":"${pairingCode.trim()}"}"""
        val request = Request.Builder().url("$baseAuthority/pair")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(IllegalStateException("Pairing failed (HTTP ${response.code}: Invalid or expired pairing code)"))
                val body = response.body?.string() ?: return@withContext Result.failure(IllegalStateException("Empty pairing response"))
                val token = Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject["token"]?.jsonPrimitive?.content
                    ?: return@withContext Result.failure(IllegalStateException("Missing token in pairing response"))
                preferences.saveBridgeUrl("$baseAuthority/quota")
                preferences.saveBridgeAuthToken(token)
                Result.success(token)
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    override suspend fun fetchQrPayload(): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = preferences.bridgeUrlFlow.first().trim().removeSuffix("/").removeSuffix("/quota")
        if (baseUrl.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Bridge URL not configured"))
        }
        val uri = try { URI.create(baseUrl) } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Bridge URL format: ${e.message}"))
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""
        if (scheme == "http") {
            val isLoopback = host == "127.0.0.1" || host == "localhost"
            if (!isLoopback) {
                return@withContext Result.failure(SecurityException("Insecure HTTP connections to remote hosts ($host) are prohibited. Use Cloudflare HTTPS."))
            }
        } else if (scheme != "https") {
            return@withContext Result.failure(IllegalArgumentException("Unsupported URL scheme '$scheme'. Must be https://"))
        }
        val qrUrl = "$baseUrl/qr"
        val authToken = preferences.bridgeAuthTokenFlow.first()
        val requestBuilder = Request.Builder()
            .url(qrUrl)
            .get()
        if (authToken.isNotBlank()) {
            requestBuilder.addHeader("Authorization", "Bearer $authToken")
            requestBuilder.addHeader("X-Bridge-Token", authToken)
        }
        val request = requestBuilder.build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Bridge returned HTTP ${response.code}"))
                }
                val body = response.body?.string() ?: return@withContext Result.failure(IllegalStateException("Empty QR payload"))
                Result.success(body)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchAgentStatus(): Result<AgentStatusSnapshot> = withContext(Dispatchers.IO) {
        val baseUrl = preferences.bridgeUrlFlow.first().trim().removeSuffix("/").removeSuffix("/quota")
        if (baseUrl.isBlank()) return@withContext Result.failure(IllegalStateException("Bridge URL not configured"))
        val authToken = preferences.bridgeAuthTokenFlow.first()
        val requestBuilder = Request.Builder().url("$baseUrl/agent-status").get()
        if (authToken.isNotBlank()) {
            requestBuilder.addHeader("Authorization", "Bearer $authToken")
            requestBuilder.addHeader("X-Bridge-Token", authToken)
        }
        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(IllegalStateException("Bridge returned HTTP ${response.code}"))
                val body = response.body?.string() ?: return@withContext Result.failure(IllegalStateException("Empty agent status response"))
                Result.success(Json { ignoreUnknownKeys = true }.decodeFromString<AgentStatusSnapshot>(body))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    override fun updateWidgets() {
        onWidgetUpdate?.invoke()
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            try {
                AntigravityGlanceWidget().updateAll(context)
                AntigravitySmallGlanceWidget().updateAll(context)
                AntigravityMediumGlanceWidget().updateAll(context)
                AntigravityLargeGlanceWidget().updateAll(context)
            } catch (_: Throwable) {
                // Non-fatal if widget not attached
            }
        }
    }
}
