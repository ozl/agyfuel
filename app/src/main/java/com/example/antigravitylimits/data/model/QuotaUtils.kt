package com.example.antigravitylimits.data.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object QuotaUtils {

    fun formatCountdown(targetEpochMs: Long?, currentEpochMs: Long = System.currentTimeMillis()): String {
        if (targetEpochMs == null || targetEpochMs <= 0) return "--"
        val diffMs = targetEpochMs - currentEpochMs
        if (diffMs <= 0) return "Ready"

        val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(diffMs) % 60

        return when {
            hours > 24 -> {
                val days = hours / 24
                "${days}d ${hours % 24}h"
            }
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    fun formatMedium5hBadge(targetEpochMs: Long?, currentEpochMs: Long = System.currentTimeMillis()): String {
        val countdown = formatCountdown(targetEpochMs, currentEpochMs)
        return "⚡ 5h · $countdown"
    }

    fun formatWeeklyCountdown(targetEpochMs: Long?, currentEpochMs: Long = System.currentTimeMillis()): String {
        if (targetEpochMs == null || targetEpochMs <= 0L) return "--"
        val diffMs = targetEpochMs - currentEpochMs
        if (diffMs <= 0L) return "Ready"

        val days = TimeUnit.MILLISECONDS.toDays(diffMs)
        val hours = TimeUnit.MILLISECONDS.toHours(diffMs) % 24
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs) % 60

        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m"
            else -> "<1m"
        }
    }

    fun formatWeeklyResetLabel(targetEpochMs: Long?, currentEpochMs: Long = System.currentTimeMillis()): String {
        val countdown = formatWeeklyCountdown(targetEpochMs, currentEpochMs)
        return if (countdown == "--") "WEEKLY: --" else "WEEKLY: $countdown"
    }

    fun formatTimerLabel(
        mode: TimerMode,
        fiveHourEpochMs: Long?,
        weeklyEpochMs: Long?,
        currentEpochMs: Long = System.currentTimeMillis()
    ): String {
        return when (mode) {
            TimerMode.FIVE_HOUR -> {
                val cd = formatCountdown(fiveHourEpochMs, currentEpochMs)
                if (cd == "--") "5H: --" else "5H: $cd"
            }
            TimerMode.WEEKLY -> {
                val cd = formatWeeklyCountdown(weeklyEpochMs, currentEpochMs)
                if (cd == "--") "WEEKLY: --" else "WEEKLY: $cd"
            }
        }
    }

    fun formatCompactStatus(status: SourceStatus): String {
        return when (status) {
            SourceStatus.LIVE -> "LIVE"
            SourceStatus.CACHED -> "CACHED"
            SourceStatus.STALE -> "STALE"
            SourceStatus.DEMO -> "DEMO"
            SourceStatus.ERROR -> "ERROR"
            SourceStatus.UNAVAILABLE -> "UNAVAILABLE"
        }
    }

    fun formatSyncedLabel(observedEpochMs: Long?, currentEpochMs: Long = System.currentTimeMillis()): String {
        if (observedEpochMs == null || observedEpochMs <= 0) return "SYNCED: --"
        val age = formatRelativeAge(observedEpochMs, currentEpochMs)
        return "SYNCED: ${age.uppercase()}"
    }

    fun formatResetDate(targetEpochMs: Long?): String {
        if (targetEpochMs == null || targetEpochMs <= 0) return "Unknown"
        val sdf = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        return sdf.format(Date(targetEpochMs))
    }

    fun formatSyncAge(observedEpochMs: Long, currentEpochMs: Long = System.currentTimeMillis()): String {
        if (observedEpochMs <= 0) return "--"
        val diffMs = currentEpochMs - observedEpochMs
        if (diffMs < 0) return "< 1m"

        val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
        val hours = TimeUnit.MILLISECONDS.toHours(diffMs)

        return when {
            minutes < 1 -> "< 1m"
            minutes < 60 -> "${minutes}m"
            hours < 24 -> "${hours}h ${minutes % 60}m"
            else -> "${hours / 24}d"
        }
    }

    fun formatHeaderStatus(
        sourceStatus: SourceStatus,
        observedEpochMs: Long,
        currentEpochMs: Long = System.currentTimeMillis(),
        compact: Boolean = false
    ): String {
        val statusStr = formatCompactStatus(sourceStatus)
        val ageStr = formatSyncAge(observedEpochMs, currentEpochMs)
        return if (compact) "AGYFuel\n$statusStr • $ageStr" else "AGYFuel · $statusStr • $ageStr"
    }

    fun formatWidgetTimer(prefix: String, countdown: String): String {
        return when (countdown) {
            "Ready", "--" -> countdown
            else -> "$prefix $countdown"
        }
    }

    data class LimitingPoolInfo(
        val poolName: String,
        val remainingPercent: Int?,
        val statusCategory: String // "READY", "WATCH", "LOW", "UNKNOWN"
    )

    fun computeLimitingPool(state: AntigravityLimitsState): LimitingPoolInfo {
        val candidates = mutableListOf<Pair<String, Int>>()
        state.geminiQuota?.fiveHour?.remainingPercent?.let { candidates.add("Gemini 5H" to it) }
        state.geminiQuota?.weekly?.remainingPercent?.let { candidates.add("Gemini Wkly" to it) }
        state.claudeGptQuota?.fiveHour?.remainingPercent?.let { candidates.add("Claude 5H" to it) }
        state.claudeGptQuota?.weekly?.remainingPercent?.let { candidates.add("Claude Wkly" to it) }

        if (candidates.isEmpty()) {
            return LimitingPoolInfo(poolName = "Unknown", remainingPercent = null, statusCategory = "UNKNOWN")
        }

        val minPool = candidates.minByOrNull { it.second } ?: return LimitingPoolInfo(poolName = "Unknown", remainingPercent = null, statusCategory = "UNKNOWN")
        val category = when {
            minPool.second < 20 -> "LOW"
            minPool.second < 50 -> "WATCH"
            else -> "READY"
        }

        return LimitingPoolInfo(
            poolName = minPool.first,
            remainingPercent = minPool.second,
            statusCategory = category
        )
    }

    fun formatActionableStatusLine(state: AntigravityLimitsState): String {
        val limiting = computeLimitingPool(state)
        if (limiting.remainingPercent == null) {
            return "● -- • Quota Telemetry Unavailable"
        }
        val symbol = when (limiting.statusCategory) {
            "LOW" -> "●"
            "WATCH" -> "▲"
            else -> "●"
        }
        return "$symbol ${limiting.statusCategory} • ${limiting.poolName} Limiting (${limiting.remainingPercent}%)"
    }

    fun computeNextMoveRecommendation(
        state: AntigravityLimitsState,
        currentEpochMs: Long = System.currentTimeMillis()
    ): String {
        when (state.sourceStatus) {
            SourceStatus.UNAVAILABLE, SourceStatus.ERROR -> return "Telemetry unavailable"
            SourceStatus.STALE -> {
                val age = formatSyncAge(state.observedAtEpochMs, currentEpochMs)
                return if (age.isNotBlank() && age != "< 1m") {
                    "Refresh needed · STALE $age"
                } else {
                    "Refresh needed · STALE"
                }
            }
            SourceStatus.CACHED -> return "Refresh recommended · CACHED"
            SourceStatus.DEMO -> return "Demo telemetry · Preview"
            SourceStatus.LIVE -> { /* evaluate dynamic quota pools */ }
        }

        if (state.observedAtEpochMs > 0 && (currentEpochMs - state.observedAtEpochMs) > TimeUnit.MINUTES.toMillis(15)) {
            val age = formatSyncAge(state.observedAtEpochMs, currentEpochMs)
            return "Snapshot stale ($age) · Refresh recommended"
        }

        val gemini5h = state.geminiQuota?.fiveHour
        val geminiWk = state.geminiQuota?.weekly
        val claude5h = state.claudeGptQuota?.fiveHour
        val claudeWk = state.claudeGptQuota?.weekly

        val gemini5hPct = gemini5h?.remainingPercent
        val geminiWkPct = geminiWk?.remainingPercent
        val claude5hPct = claude5h?.remainingPercent
        val claudeWkPct = claudeWk?.remainingPercent

        if (gemini5hPct == null && geminiWkPct == null && claude5hPct == null && claudeWkPct == null) {
            return "Telemetry incomplete"
        }

        val isGeminiAvailable = gemini5hPct != null && gemini5hPct >= 15 && geminiWkPct != null && geminiWkPct >= 25
        val isClaudeAvailable = claude5hPct != null && claude5hPct >= 20 && claudeWkPct != null && claudeWkPct >= 20

        // Exhausted pools (0%)
        when {
            claudeWkPct != null && claudeWkPct == 0 -> {
                return if (isGeminiAvailable) {
                    "Claude weekly depleted — switch to Gemini"
                } else {
                    "Claude weekly depleted"
                }
            }
            claude5hPct != null && claude5hPct == 0 -> {
                return if (isGeminiAvailable) {
                    "Claude 5H depleted — switch to Gemini"
                } else {
                    "Claude 5H depleted"
                }
            }
            geminiWkPct != null && geminiWkPct == 0 -> {
                return if (isClaudeAvailable) {
                    "Gemini weekly depleted — switch to Claude"
                } else {
                    "Gemini weekly depleted"
                }
            }
            gemini5hPct != null && gemini5hPct == 0 -> return "Gemini 5H depleted — awaiting refill"
        }

        // Constrained / Low pools (< 20%)
        when {
            claudeWkPct != null && claudeWkPct < 20 -> {
                val resetMs = claudeWk.resetTimestampEpochMs
                return if (resetMs != null && resetMs > currentEpochMs && (resetMs - currentEpochMs) <= TimeUnit.HOURS.toMillis(12)) {
                    "Claude weekly low ($claudeWkPct%) — reset in ${formatCountdown(resetMs, currentEpochMs)}"
                } else if (isGeminiAvailable) {
                    "Claude weekly low ($claudeWkPct%) — switch to Flash"
                } else {
                    "Claude weekly low ($claudeWkPct%)"
                }
            }
            claude5hPct != null && claude5hPct < 20 -> {
                return if (isGeminiAvailable) {
                    "Switch to Flash — preserve quota"
                } else {
                    "Claude 5H low ($claude5hPct%) — preserve quota"
                }
            }
            gemini5hPct != null && gemini5hPct < 15 -> {
                val refillMs = gemini5h.resetTimestampEpochMs
                return if (refillMs != null && refillMs > currentEpochMs && (refillMs - currentEpochMs) <= TimeUnit.HOURS.toMillis(2)) {
                    "Gemini 5H low — refill in ${formatCountdown(refillMs, currentEpochMs)}"
                } else {
                    "Gemini 5H low — awaiting refill"
                }
            }
            geminiWkPct != null && geminiWkPct < 25 -> {
                val resetMs = geminiWk.resetTimestampEpochMs
                return if (resetMs != null && resetMs > currentEpochMs && (resetMs - currentEpochMs) <= TimeUnit.HOURS.toMillis(24)) {
                    "Pacing advised — weekly reset in ${formatCountdown(resetMs, currentEpochMs)}"
                } else {
                    "Pacing advised — Gemini weekly low ($geminiWkPct%)"
                }
            }
        }

        // If individual windows in the present categories are missing or unavailable, telemetry is incomplete
        val windows = listOfNotNull(gemini5h, geminiWk, claude5h, claudeWk)
        if (windows.any { !it.isAvailable || it.remainingPercent == null }) {
            return "Quota status incomplete"
        }

        if (state.geminiQuota == null || state.claudeGptQuota == null) {
            return "Available compute pools healthy"
        }

        return "All compute pools healthy — full speed"
    }

    fun computeBurnRateFormatted(currentPercent: Int?, previousPercent: Int?, deltaMinutes: Long): String {
        if (currentPercent == null || previousPercent == null || deltaMinutes <= 0) {
            return "Trend unavailable"
        }
        val drop = previousPercent - currentPercent
        if (drop <= 0) {
            return "Stable (0%/h)"
        }
        val ratePerHour = (drop * 60f / deltaMinutes).toInt()
        return if (ratePerHour >= 20) "⚡ -$ratePerHour%/h" else "🐢 -$ratePerHour%/h"
    }

    fun computeRunwayHours(remainingPercent: Int?, dropPercentPerHour: Double?): Double? {
        if (remainingPercent == null || dropPercentPerHour == null || dropPercentPerHour <= 0.0 || remainingPercent <= 0) {
            return null
        }
        return remainingPercent / dropPercentPerHour
    }

    fun formatRunway(runwayHours: Double?): String {
        if (runwayHours == null) return "Estimate unavailable"
        return if (runwayHours < 1.0) {
            val mins = (runwayHours * 60).toInt().coerceAtLeast(1)
            "~${mins}m left"
        } else {
            "~${String.format(Locale.US, "%.0f", runwayHours)}h left"
        }
    }

    fun formatResetWithClockTime(
        resetEpochMs: Long?,
        currentEpochMs: Long = System.currentTimeMillis()
    ): String {
        if (resetEpochMs == null || resetEpochMs <= 0L) return "--"
        if (resetEpochMs <= currentEpochMs) return "Ready"

        val relative = formatCountdown(resetEpochMs, currentEpochMs)
        val diffMs = resetEpochMs - currentEpochMs
        val isOver24h = diffMs > TimeUnit.HOURS.toMillis(24)

        val pattern = if (isOver24h) "EEE h:mma" else "h:mma"
        val sdf = SimpleDateFormat(pattern, Locale.US)
        val clockStr = sdf.format(Date(resetEpochMs)).lowercase(Locale.US)

        return "$relative ($clockStr)"
    }

    fun formatWeeklyResetWithClockTime(
        resetEpochMs: Long?,
        currentEpochMs: Long = System.currentTimeMillis()
    ): String {
        if (resetEpochMs == null || resetEpochMs <= 0L) return "--"
        if (resetEpochMs <= currentEpochMs) return "Ready"

        val relative = formatWeeklyCountdown(resetEpochMs, currentEpochMs)
        val sdf = SimpleDateFormat("EEE h:mma", Locale.US)
        val clockStr = sdf.format(Date(resetEpochMs)).lowercase(Locale.US)

        return "$relative ($clockStr)"
    }

    fun formatSecondaryPoolGlance(state: AntigravityLimitsState): String {
        val claude5h = state.claudeGptQuota?.fiveHour?.remainingPercent
        val claudeWk = state.claudeGptQuota?.weekly?.remainingPercent
        return when {
            claude5h != null && claudeWk != null -> {
                if (claudeWk < 20 || claude5h < 20) {
                    "Claude: Wk $claudeWk% • 5H $claude5h%"
                } else {
                    "Claude: $claude5h% (5H) • Wk $claudeWk%"
                }
            }
            claude5h != null -> "Claude: $claude5h% (5H)"
            claudeWk != null -> "Claude: $claudeWk% (Wk)"
            else -> "Claude: --"
        }
    }

    fun formatActionableStatusLineWithRunway(state: AntigravityLimitsState, dropPercentPerHour: Double? = null): String {
        val limiting = computeLimitingPool(state)
        val runwayHours = computeRunwayHours(limiting.remainingPercent, dropPercentPerHour)
        val runwayText = if (runwayHours != null) " • " + formatRunway(runwayHours) else ""
        if (limiting.remainingPercent == null) {
            return "● -- • Quota Telemetry Unavailable$runwayText"
        }
        val symbol = when (limiting.statusCategory) {
            "LOW" -> "●"
            "WATCH" -> "▲"
            else -> "●"
        }
        return "$symbol ${limiting.statusCategory} • ${limiting.poolName} Limiting (${limiting.remainingPercent}%)$runwayText"
    }

    fun formatRelativeAge(observedEpochMs: Long, currentEpochMs: Long = System.currentTimeMillis()): String {
        if (observedEpochMs <= 0) return "Unknown"
        val diffMs = currentEpochMs - observedEpochMs
        if (diffMs < 0) return "Just now"

        val seconds = TimeUnit.MILLISECONDS.toSeconds(diffMs)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
        val hours = TimeUnit.MILLISECONDS.toHours(diffMs)

        return when {
            seconds < 45 -> "just now"
            minutes < 60 -> "${minutes}m ago"
            hours < 24 -> "${hours}h ago"
            else -> {
                val sdf = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                sdf.format(Date(observedEpochMs))
            }
        }
    }


    fun createInitialState(): AntigravityLimitsState {
        val now = System.currentTimeMillis()
        val fiveHourReset = now + TimeUnit.HOURS.toMillis(2) + TimeUnit.MINUTES.toMillis(45)
        val weeklyReset = now + TimeUnit.DAYS.toMillis(4) + TimeUnit.HOURS.toMillis(12)

        val geminiModels = listOf(
            ModelInfo(
                id = "gemini-3.7-flash-low",
                displayName = "Gemini 3.7 Flash — Low",
                speedBadge = "Low",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.7-flash-medium",
                displayName = "Gemini 3.7 Flash — Medium",
                speedBadge = "Medium",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.7-flash-high",
                displayName = "Gemini 3.7 Flash — High",
                speedBadge = "High",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI,
                isSelected = true
            ),
            ModelInfo(
                id = "gemini-3.6-flash-low",
                displayName = "Gemini 3.6 Flash — Low",
                speedBadge = "Low",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.6-flash-medium",
                displayName = "Gemini 3.6 Flash — Medium",
                speedBadge = "Medium",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.6-flash-high",
                displayName = "Gemini 3.6 Flash — High",
                speedBadge = "High",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.8-flash-low",
                displayName = "Gemini 3.8 Flash — Low",
                speedBadge = "Low",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.8-flash-medium",
                displayName = "Gemini 3.8 Flash — Medium",
                speedBadge = "Medium",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.8-flash-high",
                displayName = "Gemini 3.8 Flash — High",
                speedBadge = "High",
                tierBadge = "Fast",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.1-pro-low",
                displayName = "Gemini 3.1 Pro — Low",
                speedBadge = "Low",
                tierBadge = "Pro",
                category = QuotaCategory.GEMINI
            ),
            ModelInfo(
                id = "gemini-3.1-pro-high",
                displayName = "Gemini 3.1 Pro — High",
                speedBadge = "High",
                tierBadge = "Pro",
                category = QuotaCategory.GEMINI
            )
        )

        val claudeGptModels = listOf(
            ModelInfo(
                id = "claude-sonnet-4.6",
                displayName = "Claude Sonnet 4.6 — Thinking",
                speedBadge = "Thinking",
                tierBadge = "Pro",
                category = QuotaCategory.CLAUDE_GPT,
                isThinking = true
            ),
            ModelInfo(
                id = "claude-opus-4.6",
                displayName = "Claude Opus 4.6 — Thinking",
                speedBadge = "Thinking",
                tierBadge = "Pro",
                category = QuotaCategory.CLAUDE_GPT,
                isThinking = true
            ),
            ModelInfo(
                id = "gpt-oss-120b",
                displayName = "GPT-OSS 120B — Medium",
                speedBadge = "Medium",
                tierBadge = "Open",
                category = QuotaCategory.CLAUDE_GPT
            )
        )

        val geminiQuota = CategoryQuota(
            category = QuotaCategory.GEMINI,
            title = "Gemini Models",
            weekly = QuotaWindow(
                name = "Weekly Limit Remaining",
                remainingPercent = 78,
                resetTimestampEpochMs = weeklyReset,
                description = "You have used some of your weekly compute quota",
                isAvailable = true
            ),
            fiveHour = QuotaWindow(
                name = "Five Hour Limit Remaining",
                remainingPercent = 81,
                resetTimestampEpochMs = fiveHourReset,
                description = "You have used some of your 5-hour window",
                isAvailable = true
            ),
            models = geminiModels
        )

        val claudeGptQuota = CategoryQuota(
            category = QuotaCategory.CLAUDE_GPT,
            title = "Claude models",
            weekly = QuotaWindow(
                name = "Weekly Limit Remaining",
                remainingPercent = 100,
                resetTimestampEpochMs = weeklyReset,
                description = "Full weekly limit available",
                isAvailable = true
            ),
            fiveHour = QuotaWindow(
                name = "Five Hour Limit Remaining",
                remainingPercent = 100,
                resetTimestampEpochMs = fiveHourReset,
                description = "Full 5-hour limit available",
                isAvailable = true
            ),
            models = claudeGptModels
        )

        return AntigravityLimitsState(
            accountEmail = "",
            tierName = "Google AI Pro",
            categories = listOf(geminiQuota, claudeGptQuota),
            activeModelId = "gemini-3.7-flash-high",
            lastUpdatedEpochMs = now,
            observedAtEpochMs = now,
            sourceStatus = SourceStatus.LIVE,
            source = "demo_simulator",
            isSimulationMode = true
        )
    }
}
