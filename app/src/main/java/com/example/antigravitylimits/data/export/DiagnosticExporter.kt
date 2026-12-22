package com.example.antigravitylimits.data.export

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.example.antigravitylimits.BuildConfig
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.security.SecuritySanitizer
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File

object DiagnosticExporter {

    private val json = Json { prettyPrint = true }

    suspend fun generateDiagnosticJson(
        context: Context,
        state: AntigravityLimitsState,
        codexState: CodexLimitsState,
        preferences: LimitsPreferences
    ): String {
        val bridgeUrl = preferences.bridgeUrlFlow.first()
        val isPaired = preferences.isPairedFlow.first()
        val isSimulation = preferences.simulationEnabledFlow.first()
        val notifEnabled = preferences.notificationsEnabledFlow.first()
        val threshold5h = preferences.threshold5hFlow.first()
        val thresholdWeekly = preferences.thresholdWeeklyFlow.first()
        val staleMinutes = preferences.staleThresholdMinutesFlow.first()

        val notif5h = preferences.notif5hLowEnabledFlow.first()
        val notifWeekly = preferences.notifWeeklyLowEnabledFlow.first()
        val notifWeeklyApproaching = preferences.notifWeeklyResetApproachingEnabledFlow.first()
        val notifWeeklyCompleted = preferences.notifWeeklyResetCompletedEnabledFlow.first()
        val notifStale = preferences.notifDataStaleEnabledFlow.first()
        val notifOffline = preferences.notifCollectorOfflineEnabledFlow.first()
        val notifRestored = preferences.notifSyncRestoredEnabledFlow.first()

        val lastAttempt = preferences.lastSyncAttemptEpochFlow.first()
        val lastSuccess = preferences.lastSyncSuccessEpochFlow.first()
        val lastDuration = preferences.lastSyncDurationMsFlow.first()
        val lastError = preferences.lastSyncErrorFlow.first()

        // Derive dynamically from package info and BuildConfig
        val packageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()

        val versionName = packageInfo?.versionName ?: BuildConfig.VERSION_NAME
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.longVersionCode?.toInt() ?: BuildConfig.VERSION_CODE
        } else {
            @Suppress("DEPRECATION")
            packageInfo?.versionCode ?: BuildConfig.VERSION_CODE
        }
        val targetSdk = context.applicationInfo.targetSdkVersion
        val minSdk = context.applicationInfo.minSdkVersion

        val rawReport = buildJsonObject {
            putJsonObject("app") {
                put("package", sanitizeText(context.packageName))
                put("version_name", sanitizeText(versionName))
                put("version_code", versionCode)
                put("target_sdk", targetSdk)
                put("min_sdk", minSdk)
            }
            putJsonObject("system") {
                put("os_version", sanitizeText(Build.VERSION.RELEASE))
                put("sdk_int", Build.VERSION.SDK_INT)
                put("manufacturer", sanitizeText(Build.MANUFACTURER))
                put("model", sanitizeText(Build.MODEL))
            }
            putJsonObject("connection") {
                put("simulation_mode", isSimulation)
                put("is_paired", isPaired)
                put("bridge_configured", bridgeUrl.isNotBlank() && !isSimulation)
                put("transport_scheme", if (bridgeUrl.startsWith("https://", ignoreCase = true)) "HTTPS" else if (bridgeUrl.startsWith("http://", ignoreCase = true)) "HTTP" else "NONE")
            }
            putJsonObject("sync_metrics") {
                put("last_attempt_epoch_ms", lastAttempt)
                put("last_success_epoch_ms", lastSuccess)
                put("last_duration_ms", lastDuration)
                put("last_error", sanitizeText(lastError))
            }
            putJsonObject("telemetry_summary") {
                put("tier_name", sanitizeText(state.tierName))
                put("source_status", state.sourceStatus.name)
                put("source", sanitizeText(state.source))
                put("active_model", sanitizeText(state.activeModel?.displayName ?: "None"))
                put("gemini_5h_percent", state.geminiQuota?.fiveHour?.remainingPercent?.toString() ?: "N/A")
                put("gemini_weekly_percent", state.geminiQuota?.weekly?.remainingPercent?.toString() ?: "N/A")
                put("codex_plan_status", codexState.planLimits.sourceStatus.name)
                put("codex_plan_percent", codexState.planLimits.remainingPercent?.toString() ?: "N/A")
                put("openai_spend_configured", codexState.apiUsage.isConfigured)
            }
            putJsonObject("preferences") {
                put("notifications_enabled", notifEnabled)
                put("threshold_5h", threshold5h)
                put("threshold_weekly", thresholdWeekly)
                put("stale_threshold_minutes", staleMinutes)
                put("notif_5h_low", notif5h)
                put("notif_weekly_low", notifWeekly)
                put("notif_weekly_reset_approaching", notifWeeklyApproaching)
                put("notif_weekly_reset_completed", notifWeeklyCompleted)
                put("notif_data_stale", notifStale)
                put("notif_collector_offline", notifOffline)
                put("notif_sync_restored", notifRestored)
            }
        }

        val formatted = json.encodeToString(JsonObject.serializer(), rawReport)
        return sanitizeFinalReport(formatted)
    }

    fun createShareIntent(context: Context, sanitizedReportJson: String): Intent {
        val diagnosticsDir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val reportFile = File(diagnosticsDir, "antigravity_limits_diagnostic.json")
        reportFile.writeText(sanitizedReportJson)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            reportFile
        )

        return Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, sanitizedReportJson)
            putExtra(Intent.EXTRA_SUBJECT, "Antigravity Limits Diagnostic Export")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun sanitizeText(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return sanitizeFinalReport(SecuritySanitizer.sanitizeMessage(value))
    }

    fun sanitizeFinalReport(text: String): String {
        var sanitized = text

        // 1. Redact Authorization headers, Bearer tokens, and token fields
        sanitized = sanitized.replace(Regex("""(?i)(?:authorization\s*:\s*bearer|bearer|token)\s+[A-Za-z0-9_\-\.]{8,}"""), "[REDACTED_TOKEN]")
        sanitized = sanitized.replace(Regex("""(?i)(token["\s:]+)[A-Za-z0-9_\-\.]{8,}"""), "$1[REDACTED_TOKEN]")

        // 2. Redact API keys (e.g. OpenAI sk-..., Google AIza..., generic key prefixes)
        sanitized = sanitized.replace(Regex("""(?:sk-[A-Za-z0-9_\-]{16,}|AIza[0-9A-Za-z\-_]{35})"""), "[REDACTED_API_KEY]")
        sanitized = sanitized.replace(Regex("""(?i)(api[_-]?key["\s:=]+)[A-Za-z0-9_\-\.]{8,}"""), "$1[REDACTED_API_KEY]")

        // 3. Redact 6-digit pairing codes
        sanitized = sanitized.replace(Regex("""\b(?:PAIR-)?[0-9]{6}\b"""), "[REDACTED_PAIRING_CODE]")

        // 4. Redact URLs with embedded credentials or sensitive query parameters
        sanitized = sanitized.replace(Regex("""https?://[^:\s/@]+:[^:\s/@]+@[^\s"']+"""), "[REDACTED_URL_AUTH]")
        sanitized = sanitized.replace(Regex("""(?<=[?&](?:token|key|secret|auth|api_key|session|pair|user_code|code|continue)=)[^&\s"']+""", RegexOption.IGNORE_CASE), "[REDACTED_QUERY_TOKEN]")

        // 5. Redact email addresses
        sanitized = sanitized.replace(Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}"""), "[REDACTED_EMAIL]")

        // 6. Redact IPv6 addresses
        sanitized = sanitized.replace(Regex("""\b(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}\b|\b(?:[0-9a-fA-F]{1,4}:){1,7}:\b|\b::(?:[0-9a-fA-F]{1,4}:){0,6}[0-9a-fA-F]{1,4}\b|\bfe80::[0-9a-fA-F:]+\b"""), "[REDACTED_IPV6]")

        // 7. Redact IPv4 addresses with optional ports
        sanitized = sanitized.replace(Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}(:\d+)?\b"""), "[REDACTED_IP]")

        // 8. Redact localhost endpoints
        sanitized = sanitized.replace(Regex("""\b(?:localhost|127\.0\.0\.1)(?::\d+)?\b""", RegexOption.IGNORE_CASE), "[REDACTED_LOCALHOST]")

        // 9. Redact Windows local user paths and drive paths
        sanitized = sanitized.replace(Regex("""[A-Za-z]:\\[^"\n\r,]+"""), "[REDACTED_PATH]")

        // 10. Redact Unix/Android local paths
        sanitized = sanitized.replace(Regex("""/(?:home|Users|sdcard|data/data|storage|var|etc)/[^\s"\n\r,]+"""), "[REDACTED_PATH]")

        return sanitized
    }
}
