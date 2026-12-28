package com.example.antigravitylimits.data.repository

import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.CategoryQuota
import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.ModelInfo
import com.example.antigravitylimits.data.model.OpenAiApiUsage
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaWindow
import com.example.antigravitylimits.data.model.SourceStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

object BridgeQuotaParser {

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(jsonStr: String): AntigravityLimitsState {
        val root = try {
            jsonParser.parseToJsonElement(jsonStr).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("Malformed JSON string: ${e.message}", e)
        }

        val schemaVersion = root["schema_version"]?.jsonPrimitive?.intOrNull
            ?: error("schema_version is required")
        require(schemaVersion == 1) { "Unsupported schema_version: $schemaVersion" }

        val observedAt = root["observed_at_epoch_ms"]?.jsonPrimitive?.longOrNull
            ?: error("observed_at_epoch_ms is required")

        val now = System.currentTimeMillis()
        require(observedAt > 0L) { "Invalid observation timestamp" }
        require(observedAt <= now + 5 * 60_000L) { "Future observation timestamp" }

        val sourceStatus = root["source_status"]?.jsonPrimitive?.content
            ?.uppercase()
            ?.let { runCatching { SourceStatus.valueOf(it) }.getOrNull() }
            ?: error("Valid source_status is required")

        val source = root["source"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: error("source is required and cannot be blank")
        val tierName = root["tier_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: error("tier_name is required and cannot be blank")
        val activeModel = root["active_model"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: error("active_model is required and cannot be blank")
        val accountEmail = root["account_email"]?.jsonPrimitive?.content ?: ""

        val geminiObj = root["gemini"]?.let {
            try { it.jsonObject } catch (e: Exception) { throw IllegalArgumentException("Invalid 'gemini' section", e) }
        } ?: throw IllegalArgumentException("Missing required 'gemini' quota section in Schema v1 JSON")

        val claudeObj = root["claude_gpt"]?.let {
            try { it.jsonObject } catch (e: Exception) { null }
        } ?: root["claude"]?.let {
            try { it.jsonObject } catch (e: Exception) { null }
        } ?: throw IllegalArgumentException("Missing required 'claude_gpt' quota section in Schema v1 JSON")

        val geminiWeeklyWindow = parseBucketV1(geminiObj, "weekly", "Weekly Limit Remaining", "Weekly compute quota")
        val gemini5hWindow = parseBucketV1(geminiObj, "five_hour", "Five Hour Limit Remaining", "5-hour refill window")

        val claudeWeeklyWindow = parseBucketV1(claudeObj, "weekly", "Weekly Limit Remaining", "Weekly quota")
        val claude5hWindow = parseBucketV1(claudeObj, "five_hour", "Five Hour Limit Remaining", "5-hour refill window")

        val availableModelsElem = root["available_models"]
        val dynamicModels = if (availableModelsElem is JsonArray) {
            parseDynamicModels(availableModelsElem, activeModel)
        } else {
            null
        }

        val geminiQuota = CategoryQuota(
            category = QuotaCategory.GEMINI,
            title = "Gemini Models",
            weekly = geminiWeeklyWindow,
            fiveHour = gemini5hWindow,
            models = dynamicModels?.get(QuotaCategory.GEMINI) ?: listOf(
                ModelInfo("gemini-3.7-flash-low", "Gemini 3.7 Flash — Low (Reference Catalog)", "Low", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.7-flash-low")),
                ModelInfo("gemini-3.7-flash-medium", "Gemini 3.7 Flash — Medium (Reference Catalog)", "Medium", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.7-flash-medium")),
                ModelInfo("gemini-3.7-flash-high", "Gemini 3.7 Flash — High (Reference Catalog)", "High", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.7-flash-high")),
                ModelInfo("gemini-3.6-flash-low", "Gemini 3.6 Flash — Low (Reference Catalog)", "Low", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.6-flash-low")),
                ModelInfo("gemini-3.6-flash-medium", "Gemini 3.6 Flash — Medium (Reference Catalog)", "Medium", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.6-flash-medium")),
                ModelInfo("gemini-3.6-flash-high", "Gemini 3.6 Flash — High (Reference Catalog)", "High", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.6-flash-high")),
                ModelInfo("gemini-3.8-flash-low", "Gemini 3.8 Flash — Low (Reference Catalog)", "Low", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.8-flash-low")),
                ModelInfo("gemini-3.8-flash-medium", "Gemini 3.8 Flash — Medium (Reference Catalog)", "Medium", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.8-flash-medium")),
                ModelInfo("gemini-3.8-flash-high", "Gemini 3.8 Flash — High (Reference Catalog)", "High", "Fast", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.8-flash-high")),
                ModelInfo("gemini-3.1-pro-low", "Gemini 3.1 Pro — Low (Reference Catalog)", "Low", "Pro", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.1-pro-low")),
                ModelInfo("gemini-3.1-pro-high", "Gemini 3.1 Pro — High (Reference Catalog)", "High", "Pro", QuotaCategory.GEMINI, isSelected = (activeModel == "gemini-3.1-pro-high"))
            )
        )

        val claudeQuota = CategoryQuota(
            category = QuotaCategory.CLAUDE_GPT,
            title = "Claude models",
            weekly = claudeWeeklyWindow,
            fiveHour = claude5hWindow,
            models = dynamicModels?.get(QuotaCategory.CLAUDE_GPT) ?: listOf(
                ModelInfo("claude-sonnet-4.6", "Claude Sonnet 4.6 — Thinking (Reference Catalog)", "Thinking", "Pro", QuotaCategory.CLAUDE_GPT, isThinking = true, isSelected = (activeModel == "claude-sonnet-4.6" || activeModel == "claude-sonnet-4.6-thinking")),
                ModelInfo("claude-opus-4.6", "Claude Opus 4.6 — Thinking (Reference Catalog)", "Thinking", "Pro", QuotaCategory.CLAUDE_GPT, isThinking = true, isSelected = (activeModel == "claude-opus-4.6" || activeModel == "claude-opus-4.6-thinking")),
                ModelInfo("gpt-oss-120b", "GPT-OSS 120B — Medium (Reference Catalog)", "Medium", "Open", QuotaCategory.CLAUDE_GPT, isSelected = (activeModel == "gpt-oss-120b" || activeModel == "gpt-oss-120b-medium"))
            )
        )

        val codexObj = root["codex"]?.let {
            try { it.jsonObject } catch (_: Exception) { null }
        }
        val codexState = if (codexObj != null) {
            val planObj = codexObj["plan_limits"]?.let { try { it.jsonObject } catch (_: Exception) { null } }
            val apiObj = codexObj["api_usage"]?.let { try { it.jsonObject } catch (_: Exception) { null } }
            CodexLimitsState(
                planLimits = parsePlanLimits(planObj),
                apiUsage = parseApiUsage(apiObj, observedAt),
                lastUpdatedEpochMs = System.currentTimeMillis(),
                observedAtEpochMs = observedAt,
                sourceStatus = sourceStatus
            )
        } else {
            CodexLimitsState()
        }

        return AntigravityLimitsState(
            accountEmail = accountEmail,
            tierName = tierName,
            categories = listOf(geminiQuota, claudeQuota),
            activeModelId = activeModel,
            lastUpdatedEpochMs = System.currentTimeMillis(),
            observedAtEpochMs = observedAt,
            sourceStatus = sourceStatus,
            source = source,
            isSimulationMode = false,
            syncError = null,
            codexState = codexState
        )
    }

    fun parseCodex(jsonStr: String): CodexLimitsState {
        val root = try {
            jsonParser.parseToJsonElement(jsonStr).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("Malformed JSON string: ${e.message}", e)
        }

        val observedAt = root["observed_at_epoch_ms"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
        val sourceStatus = root["source_status"]?.jsonPrimitive?.content
            ?.uppercase()
            ?.let { runCatching { SourceStatus.valueOf(it) }.getOrNull() }
            ?: SourceStatus.LIVE

        val planObj = root["codex_plan"]?.let {
            try { it.jsonObject } catch (_: Exception) { null }
        }
        val apiObj = root["openai_api"]?.let {
            try { it.jsonObject } catch (_: Exception) { null }
        }

        val planLimits = parsePlanLimits(planObj)
        val workCodexObj = root["work_codex_snapshot"]?.let {
            try { it.jsonObject } catch (_: Exception) { null }
        }
        val workCodex = parseWorkCodexSnapshot(workCodexObj)
        val apiUsage = parseApiUsage(apiObj, observedAt)

        return CodexLimitsState(
            planLimits = planLimits,
            workCodex = workCodex,
            apiUsage = apiUsage,
            lastUpdatedEpochMs = System.currentTimeMillis(),
            observedAtEpochMs = observedAt,
            sourceStatus = sourceStatus,
            syncError = null
        )
    }

    private fun parseWorkCodexWindow(obj: JsonObject?): com.example.antigravitylimits.data.model.WorkCodexWindow {
        if (obj == null) return com.example.antigravitylimits.data.model.WorkCodexWindow()
        val remPct = obj["remaining_percentage"]?.jsonPrimitive?.intOrNull
        if (remPct != null && remPct !in 0..100) {
            throw IllegalArgumentException("Work/Codex window remaining_percentage out of range (0..100): $remPct")
        }
        val resetMs = obj["reset_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        val status = obj["source_status"]?.jsonPrimitive?.content
            ?.uppercase()
            ?.let {
                when (it) {
                    "UNKNOWN" -> SourceStatus.UNAVAILABLE
                    else -> runCatching { SourceStatus.valueOf(it) }.getOrNull()
                }
            }
            ?: if (remPct != null) SourceStatus.LIVE else SourceStatus.UNAVAILABLE
        return com.example.antigravitylimits.data.model.WorkCodexWindow(
            remainingPercent = remPct,
            resetTimestampEpochMs = resetMs,
            sourceStatus = status
        )
    }

    private fun parseWorkCodexSnapshot(obj: JsonObject?): com.example.antigravitylimits.data.model.WorkCodexSnapshot {
        if (obj == null) return com.example.antigravitylimits.data.model.WorkCodexSnapshot()
        val plan = obj["plan"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val capturedMs = obj["captured_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        val wcObj = obj["work_codex"]?.let { try { it.jsonObject } catch (_: Exception) { null } }
        val fiveHour = parseWorkCodexWindow(wcObj?.get("five_hour")?.let { try { it.jsonObject } catch (_: Exception) { null } })
        val weekly = parseWorkCodexWindow(wcObj?.get("weekly")?.let { try { it.jsonObject } catch (_: Exception) { null } })
        val dotDaily = parseWorkCodexWindow(obj["dot_daily"]?.let { try { it.jsonObject } catch (_: Exception) { null } })
        return com.example.antigravitylimits.data.model.WorkCodexSnapshot(
            plan = plan,
            capturedAtEpochMs = capturedMs,
            fiveHour = fiveHour,
            weekly = weekly,
            dotDaily = dotDaily
        )
    }

    private fun parseClaudeCodeWindow(obj: JsonObject?): com.example.antigravitylimits.data.model.ClaudeCodeWindow {
        if (obj == null) return com.example.antigravitylimits.data.model.ClaudeCodeWindow()
        val available = obj["available"]?.jsonPrimitive?.booleanOrNull ?: false
        val remPct = obj["remaining_percentage"]?.jsonPrimitive?.intOrNull
        if (remPct != null && remPct !in 0..100) {
            throw IllegalArgumentException("Claude Code remaining_percentage out of range (0..100): $remPct")
        }
        val resetMs = obj["reset_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        val status = obj["source_status"]?.jsonPrimitive?.contentOrNull
            ?.uppercase()
            ?.let { runCatching { SourceStatus.valueOf(it) }.getOrNull() }
            ?: if (available && remPct != null) SourceStatus.LIVE else SourceStatus.UNAVAILABLE
        val resolvedAvailable = available && remPct != null
        return com.example.antigravitylimits.data.model.ClaudeCodeWindow(
            isAvailable = resolvedAvailable,
            remainingPercent = if (resolvedAvailable) remPct else null,
            resetTimestampEpochMs = resetMs,
            sourceStatus = if (resolvedAvailable) status else SourceStatus.UNAVAILABLE
        )
    }

    fun parseClaudeCodeLimits(jsonString: String): com.example.antigravitylimits.data.model.ClaudeCodeLimitsState {
        val root = Json.parseToJsonElement(jsonString).jsonObject
        val observedAt = root["observed_at_epoch_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        val plan = root["plan"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val source = root["source"]?.jsonPrimitive?.contentOrNull ?: ""
        val fiveHour = parseClaudeCodeWindow(root["five_hour"]?.let { try { it.jsonObject } catch (_: Exception) { null } })
        val weekly = parseClaudeCodeWindow(root["weekly"]?.let { try { it.jsonObject } catch (_: Exception) { null } })
        val rawStatus = root["source_status"]?.jsonPrimitive?.contentOrNull
            ?.uppercase()
            ?.let { runCatching { SourceStatus.valueOf(it) }.getOrNull() }
            ?: SourceStatus.UNAVAILABLE
        val effectiveStatus = if (fiveHour.isAvailable || weekly.isAvailable) rawStatus else SourceStatus.UNAVAILABLE
        return com.example.antigravitylimits.data.model.ClaudeCodeLimitsState(
            plan = plan,
            fiveHour = fiveHour,
            weekly = weekly,
            observedAtEpochMs = observedAt,
            lastUpdatedEpochMs = System.currentTimeMillis(),
            sourceStatus = effectiveStatus,
            source = source
        )
    }

    private fun parsePlanLimits(obj: JsonObject?): com.example.antigravitylimits.data.model.CodexPlanLimits {
        if (obj == null) return com.example.antigravitylimits.data.model.CodexPlanLimits()

        val remPct = obj["remaining_percentage"]?.jsonPrimitive?.intOrNull
        if (remPct != null && remPct !in 0..100) {
            throw IllegalArgumentException("Codex plan remaining_percentage out of range (0..100): $remPct")
        }
        val resetMs = obj["reset_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        val capturedMs = obj["captured_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        val source = obj["source"]?.jsonPrimitive?.content ?: "None"
        val status = obj["source_status"]?.jsonPrimitive?.content
            ?.uppercase()
            ?.let {
                when (it) {
                    "UNKNOWN" -> SourceStatus.UNAVAILABLE
                    else -> runCatching { SourceStatus.valueOf(it) }.getOrNull()
                }
            }
            ?: if (remPct != null) SourceStatus.LIVE else SourceStatus.UNAVAILABLE

        return com.example.antigravitylimits.data.model.CodexPlanLimits(
            remainingPercent = remPct,
            resetTimestampEpochMs = resetMs,
            capturedAtEpochMs = capturedMs,
            source = source,
            sourceStatus = status
        )
    }

    private fun parseApiUsage(obj: JsonObject?, fallbackObservedAt: Long): com.example.antigravitylimits.data.model.OpenAiApiUsage {
        if (obj == null) return com.example.antigravitylimits.data.model.OpenAiApiUsage()

        val spendUsd = obj["spend_usd"]?.jsonPrimitive?.content?.toDoubleOrNull()
        val budgetUsd = obj["budget_limit_usd"]?.jsonPrimitive?.content?.toDoubleOrNull()
        val currency = obj["currency"]?.jsonPrimitive?.content ?: "USD"
        val periodStart = obj["period_start_epoch_ms"]?.jsonPrimitive?.longOrNull
        val periodEnd = obj["period_end_epoch_ms"]?.jsonPrimitive?.longOrNull
        val observedAt = obj["observed_at_epoch_ms"]?.jsonPrimitive?.longOrNull ?: fallbackObservedAt
        val status = obj["source_status"]?.jsonPrimitive?.content
            ?.uppercase()
            ?.let { runCatching { SourceStatus.valueOf(it) }.getOrNull() }
            ?: if (spendUsd != null) SourceStatus.LIVE else SourceStatus.UNAVAILABLE
        val errorMsg = obj["error_message"]?.jsonPrimitive?.content

        return com.example.antigravitylimits.data.model.OpenAiApiUsage(
            spendUsd = spendUsd,
            budgetLimitUsd = budgetUsd,
            currency = currency,
            periodStartEpochMs = periodStart,
            periodEndEpochMs = periodEnd,
            observedAtEpochMs = observedAt,
            sourceStatus = status,
            errorMessage = errorMsg
        )
    }

    private fun parseBucketV1(groupObj: JsonObject, key: String, defaultName: String, defaultDesc: String): QuotaWindow {
        val bucket = groupObj[key]?.let {
            try { it.jsonObject } catch (_: Exception) { null }
        }

        if (bucket == null) {
            return QuotaWindow(
                name = defaultName,
                remainingPercent = null,
                resetTimestampEpochMs = null,
                description = defaultDesc,
                isAvailable = false
            )
        }

        val available = bucket["available"]?.jsonPrimitive?.booleanOrNull ?: false
        val remPct = if (available) {
            val raw = bucket["remaining_percentage"]?.jsonPrimitive?.intOrNull
            if (raw != null && raw !in 0..100) {
                throw IllegalArgumentException("remaining_percentage out of range (0..100): $raw")
            }
            raw
        } else {
            null
        }

        val resetEpoch = if (available) {
            bucket["reset_at_epoch_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        } else {
            null
        }

        return QuotaWindow(
            name = defaultName,
            remainingPercent = remPct,
            resetTimestampEpochMs = resetEpoch,
            description = defaultDesc,
            isAvailable = available && remPct != null
        )
    }

    private fun parseDynamicModels(modelsArray: JsonArray, activeModel: String): Map<QuotaCategory, List<ModelInfo>> {
        val geminiList = mutableListOf<ModelInfo>()
        val claudeGptList = mutableListOf<ModelInfo>()

        for (elem in modelsArray) {
            val modelInfo = when (elem) {
                is JsonObject -> {
                    val id = elem["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        ?: elem["model_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        ?: continue
                    val displayName = elem["displayName"]?.jsonPrimitive?.contentOrNull
                        ?: elem["display_name"]?.jsonPrimitive?.contentOrNull
                        ?: elem["name"]?.jsonPrimitive?.contentOrNull
                        ?: formatDynamicDisplayName(id)
                    val speedBadge = elem["speedBadge"]?.jsonPrimitive?.contentOrNull
                        ?: elem["speed_badge"]?.jsonPrimitive?.contentOrNull
                        ?: if (id.contains("flash", ignoreCase = true)) "Fast" else ""
                    val tierBadge = elem["tierBadge"]?.jsonPrimitive?.contentOrNull
                        ?: elem["tier_badge"]?.jsonPrimitive?.contentOrNull
                        ?: if (id.contains("pro", ignoreCase = true) || id.contains("opus", ignoreCase = true)) "Pro" else ""
                    val catStr = elem["category"]?.jsonPrimitive?.contentOrNull?.uppercase()
                    val category = when (catStr) {
                        "GEMINI" -> QuotaCategory.GEMINI
                        "CLAUDE_GPT", "CLAUDE", "GPT" -> QuotaCategory.CLAUDE_GPT
                        "CUSTOM" -> QuotaCategory.CUSTOM
                        else -> deduceCategory(id)
                    }
                    val isThinking = elem["isThinking"]?.jsonPrimitive?.booleanOrNull
                        ?: elem["is_thinking"]?.jsonPrimitive?.booleanOrNull
                        ?: id.contains("thinking", ignoreCase = true)
                    val isAvailable = elem["isAvailable"]?.jsonPrimitive?.booleanOrNull
                        ?: elem["is_available"]?.jsonPrimitive?.booleanOrNull
                        ?: true
                    val isSelected = (id.equals(activeModel, ignoreCase = true) ||
                            (activeModel.isNotEmpty() && activeModel.startsWith(id, ignoreCase = true)))

                    ModelInfo(
                        id = id,
                        displayName = displayName,
                        speedBadge = speedBadge,
                        tierBadge = tierBadge,
                        category = category,
                        isThinking = isThinking,
                        isAvailable = isAvailable,
                        isSelected = isSelected
                    )
                }
                else -> {
                    val id = (elem as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val category = deduceCategory(id)
                    val isThinking = id.contains("thinking", ignoreCase = true)
                    val isSelected = (id.equals(activeModel, ignoreCase = true) ||
                            (activeModel.isNotEmpty() && activeModel.startsWith(id, ignoreCase = true)))
                    val speedBadge = if (id.contains("flash", ignoreCase = true)) "Fast" else ""
                    val tierBadge = if (id.contains("pro", ignoreCase = true) || id.contains("opus", ignoreCase = true)) "Pro" else ""

                    ModelInfo(
                        id = id,
                        displayName = formatDynamicDisplayName(id),
                        speedBadge = speedBadge,
                        tierBadge = tierBadge,
                        category = category,
                        isThinking = isThinking,
                        isAvailable = true,
                        isSelected = isSelected
                    )
                }
            }

            when (modelInfo.category) {
                QuotaCategory.GEMINI -> {
                    if (geminiList.none { it.id.equals(modelInfo.id, ignoreCase = true) }) {
                        geminiList.add(modelInfo)
                    }
                }
                QuotaCategory.CLAUDE_GPT, QuotaCategory.CUSTOM -> {
                    if (claudeGptList.none { it.id.equals(modelInfo.id, ignoreCase = true) }) {
                        claudeGptList.add(modelInfo)
                    }
                }
            }
        }

        return mapOf(
            QuotaCategory.GEMINI to geminiList,
            QuotaCategory.CLAUDE_GPT to claudeGptList
        )
    }

    private fun deduceCategory(id: String): QuotaCategory {
        val lower = id.lowercase()
        return when {
            lower.contains("gemini") -> QuotaCategory.GEMINI
            lower.contains("claude") || lower.contains("gpt") || lower.contains("3p") -> QuotaCategory.CLAUDE_GPT
            else -> QuotaCategory.CUSTOM
        }
    }

    private fun formatDynamicDisplayName(id: String): String {
        val words = id.replace("-", " ").replace("_", " ").split(" ")
        return words.joinToString(" ") { word ->
            when (word.lowercase()) {
                "gpt" -> "GPT"
                "oss" -> "OSS"
                "api" -> "API"
                else -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        }
    }
}


