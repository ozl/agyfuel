package com.example.antigravitylimits.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class QuotaCategory {
    GEMINI,
    CLAUDE_GPT,
    CUSTOM
}

@Serializable
enum class SourceStatus {
    LIVE,
    CACHED,
    STALE,
    DEMO,
    ERROR,
    UNAVAILABLE
}

@Serializable
enum class ThemeMode {
    AUTOMATIC,
    DARK,
    LIGHT
}

@Serializable
enum class TimerMode {
    FIVE_HOUR,
    WEEKLY
}

@Serializable
enum class GraphMode {
    RING,
    BAR
}

@Serializable
data class QuotaWindow(
    val name: String,
    val remainingPercent: Int? = null,
    val resetTimestampEpochMs: Long? = null,
    val description: String = "",
    val isAvailable: Boolean = true
) {
    val usedPercent: Int
        get() = if (remainingPercent != null) (100 - remainingPercent).coerceIn(0, 100) else 0

    val isFull: Boolean
        get() = remainingPercent != null && remainingPercent >= 100

    val isCritical: Boolean
        get() = remainingPercent != null && remainingPercent <= 15
}

@Serializable
data class ModelInfo(
    val id: String,
    val displayName: String,
    val speedBadge: String = "Fast",
    val tierBadge: String = "High",
    val category: QuotaCategory = QuotaCategory.GEMINI,
    val isThinking: Boolean = false,
    val isAvailable: Boolean = true,
    val isSelected: Boolean = false
)

@Serializable
data class CategoryQuota(
    val category: QuotaCategory,
    val title: String,
    val weekly: QuotaWindow,
    val fiveHour: QuotaWindow,
    val models: List<ModelInfo> = emptyList()
)

@Serializable
data class CodexPlanLimits(
    val remainingPercent: Int? = null,
    val resetTimestampEpochMs: Long? = null,
    val capturedAtEpochMs: Long? = null,
    val source: String = "None",
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE
) {
    val isAvailable: Boolean
        get() = remainingPercent != null && sourceStatus != SourceStatus.UNAVAILABLE && sourceStatus != SourceStatus.ERROR

    fun dashboardStatusBadge(): String = when (sourceStatus) {
        SourceStatus.LIVE -> "MANUAL SNAPSHOT"
        SourceStatus.CACHED -> "CACHED SNAPSHOT"
        SourceStatus.STALE -> "STALE SNAPSHOT"
        SourceStatus.DEMO -> "DEMO DATA"
        SourceStatus.ERROR -> "ERROR"
        SourceStatus.UNAVAILABLE -> "UNAVAILABLE"
    }

    fun widgetPrimaryText(): String {
        val pct = remainingPercent
        if (!isAvailable || pct == null) return "Unavailable"
        return if (sourceStatus == SourceStatus.STALE) "$pct% rem · Stale" else "$pct% rem"
    }

    fun widgetSubtitle(resetCountdown: String, syncAge: String): String {
        if (!isAvailable || remainingPercent == null) return "Reset $resetCountdown"
        val sourceLabel = if (source.contains("Manual", ignoreCase = true) || source.contains("Snapshot", ignoreCase = true)) {
            source
        } else {
            "Manual · $source"
        }
        return if (sourceStatus == SourceStatus.STALE) "Stale · $sourceLabel" else "$sourceLabel · $syncAge"
    }
}

@Serializable
data class OpenAiApiUsage(
    val spendUsd: Double? = null,
    val budgetLimitUsd: Double? = null,
    val currency: String = "USD",
    val periodStartEpochMs: Long? = null,
    val periodEndEpochMs: Long? = null,
    val observedAtEpochMs: Long = 0L,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE,
    val errorMessage: String? = null
) {
    val isConfigured: Boolean
        get() = sourceStatus != SourceStatus.UNAVAILABLE && sourceStatus != SourceStatus.ERROR && spendUsd != null

    val spendFormatted: String
        get() = if (spendUsd != null) String.format(java.util.Locale.US, "$%.2f", spendUsd) else "--"

    val budgetFormatted: String
        get() = if (budgetLimitUsd != null) String.format(java.util.Locale.US, "$%.2f", budgetLimitUsd) else "Budget not configured"

    val spendWithBudgetFormatted: String
        get() = if (spendUsd != null) {
            if (budgetLimitUsd != null) {
                String.format(java.util.Locale.US, "$%.2f / $%.2f", spendUsd, budgetLimitUsd)
            } else {
                String.format(java.util.Locale.US, "$%.2f", spendUsd)
            }
        } else {
            "Unknown"
        }
}

@Serializable
data class WorkCodexWindow(
    val remainingPercent: Int? = null,
    val resetTimestampEpochMs: Long? = null,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE
) {
    val isAvailable: Boolean
        get() = remainingPercent != null && sourceStatus != SourceStatus.UNAVAILABLE && sourceStatus != SourceStatus.ERROR

    fun formattedValue(): String {
        val pct = remainingPercent
        if (!isAvailable || pct == null) return "Unavailable"
        return if (sourceStatus == SourceStatus.STALE) "$pct% · Stale" else "$pct%"
    }

    fun compactToken(prefix: String): String {
        val pct = remainingPercent
        if (!isAvailable || pct == null) return "$prefix Unavailable"
        return if (sourceStatus == SourceStatus.STALE) "$prefix $pct% Stale" else "$prefix $pct%"
    }
}

@Serializable
data class WorkCodexSnapshot(
    val plan: String? = null,
    val capturedAtEpochMs: Long? = null,
    val fiveHour: WorkCodexWindow = WorkCodexWindow(),
    val weekly: WorkCodexWindow = WorkCodexWindow(),
    val dotDaily: WorkCodexWindow = WorkCodexWindow()
) {
    val hasAnyWindow: Boolean
        get() = fiveHour.isAvailable || weekly.isAvailable

    val anyStale: Boolean
        get() = fiveHour.sourceStatus == SourceStatus.STALE ||
            weekly.sourceStatus == SourceStatus.STALE

    fun compactSummaryText(): String {
        if (!hasAnyWindow) return "Unavailable"
        return "${fiveHour.compactToken("5H")} · ${weekly.compactToken("Wk")}"
    }

    fun expandedSummaryText(): String {
        if (!hasAnyWindow) return "Unavailable"
        return "${fiveHour.compactToken("5H")} · ${weekly.compactToken("Wk")}"
    }

    fun widgetTitle(): String = if (!plan.isNullOrBlank()) "Work/Codex · $plan" else "Work/Codex"

    fun widgetRows(isCompact: Boolean): List<String> =
        listOf(fiveHour.compactToken("5H"), weekly.compactToken("Wk"))

    fun primaryChartPercent(): Int? = listOfNotNull(
        fiveHour.takeIf { it.isAvailable }?.remainingPercent,
        weekly.takeIf { it.isAvailable }?.remainingPercent
    ).minOrNull()
}

@Serializable
data class CodexLimitsState(
    val planLimits: CodexPlanLimits = CodexPlanLimits(),
    val workCodex: WorkCodexSnapshot = WorkCodexSnapshot(),
    val apiUsage: OpenAiApiUsage = OpenAiApiUsage(),
    val lastUpdatedEpochMs: Long = 0L,
    val observedAtEpochMs: Long = 0L,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE,
    val syncError: String? = null
)

@Serializable
data class ClaudeCodeWindow(
    val isAvailable: Boolean = false,
    val remainingPercent: Int? = null,
    val resetTimestampEpochMs: Long? = null,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE
) {
    fun compactToken(prefix: String): String {
        val pct = remainingPercent
        if (!isAvailable || pct == null) return "$prefix Unavailable"
        return if (sourceStatus == SourceStatus.STALE) "$prefix $pct% Stale" else "$prefix $pct%"
    }
}

@Serializable
data class ClaudeCodeLimitsState(
    val plan: String? = null,
    val fiveHour: ClaudeCodeWindow = ClaudeCodeWindow(),
    val weekly: ClaudeCodeWindow = ClaudeCodeWindow(),
    val observedAtEpochMs: Long = 0L,
    val lastUpdatedEpochMs: Long = 0L,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE,
    val source: String = ""
) {
    val hasAnyWindow: Boolean
        get() = (fiveHour.isAvailable && fiveHour.remainingPercent != null) ||
            (weekly.isAvailable && weekly.remainingPercent != null)

    fun widgetTitle(): String = if (!plan.isNullOrBlank()) "Claude Code · $plan" else "Claude Code"

    fun widgetRows(): List<String> = listOf(fiveHour.compactToken("5H"), weekly.compactToken("Wk"))

    fun primaryChartPercent(): Int? = listOfNotNull(
        fiveHour.takeIf { it.isAvailable }?.remainingPercent,
        weekly.takeIf { it.isAvailable }?.remainingPercent
    ).minOrNull()
}

@Serializable
data class AntigravityLimitsState(
    val accountEmail: String = "",
    val tierName: String = "Unknown",
    val categories: List<CategoryQuota> = emptyList(),
    val activeModelId: String = "",
    val lastUpdatedEpochMs: Long = 0L,
    val observedAtEpochMs: Long = 0L,
    val sourceStatus: SourceStatus = SourceStatus.UNAVAILABLE,
    val source: String = "",
    val isSimulationMode: Boolean = false,
    val syncError: String? = null,
    val codexState: CodexLimitsState = CodexLimitsState(),
    val claudeCodeState: ClaudeCodeLimitsState = ClaudeCodeLimitsState()
) {
    val geminiQuota: CategoryQuota?
        get() = categories.firstOrNull { it.category == QuotaCategory.GEMINI }

    val claudeGptQuota: CategoryQuota?
        get() = categories.firstOrNull { it.category == QuotaCategory.CLAUDE_GPT }

    val activeModel: ModelInfo?
        get() = categories.flatMap { it.models }.firstOrNull { it.id == activeModelId }
}
