package com.example.antigravitylimits.ui.dashboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.model.CategoryQuota
import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.QuotaRepository
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.worker.AgentStatusNotifier
import com.example.antigravitylimits.data.worker.AgentStatusNotificationPolicy
import com.example.antigravitylimits.data.model.GraphMode
import com.example.antigravitylimits.theme.agyPrimaryColor
import com.example.antigravitylimits.theme.agyTrackColor
import com.example.antigravitylimits.ui.components.ModelSelectorCard
import com.example.antigravitylimits.ui.components.QuotaRing
import com.example.antigravitylimits.ui.components.VerticalColumnsProgress
import com.example.antigravitylimits.ui.components.SettingsDialog
import com.example.antigravitylimits.ui.components.WidgetPreviewSection
import com.example.antigravitylimits.ui.export.DiagnosticExportDialog
import com.example.antigravitylimits.ui.manual.UserManualScreen
import com.example.antigravitylimits.ui.sync.SyncDetailsScreen
import kotlinx.coroutines.launch

internal fun dashboardStateForDisplay(
    state: AntigravityLimitsState,
    bridgeUrl: String,
    simulationMode: Boolean
): AntigravityLimitsState =
    if (bridgeUrl.isBlank() && !simulationMode) {
        state.copy(
            categories = emptyList(),
            activeModelId = "",
            lastUpdatedEpochMs = 0L,
            observedAtEpochMs = 0L,
            sourceStatus = SourceStatus.UNAVAILABLE,
            source = "",
            isSimulationMode = false
        )
    } else {
        state
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    repository: QuotaRepository,
    preferences: LimitsPreferences,
    initialScreen: String? = null,
    onClearInitialScreen: (() -> Unit)? = null,
    onOpenOnboarding: (() -> Unit)? = null
) {
    val state by repository.limitsState.collectAsState(initial = QuotaUtils.createInitialState())
    val codexState by repository.codexState.collectAsState(initial = CodexLimitsState())

    val bridgeUrl by preferences.bridgeUrlFlow.collectAsState(initial = "")
    val simulationMode by preferences.simulationEnabledFlow.collectAsState(initial = false)
    val isStandbyModelsExpanded by preferences.standbyModelsExpandedFlow.collectAsState(initial = false)
    val displayState = dashboardStateForDisplay(state, bridgeUrl, simulationMode)

    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    var agentStatus by remember { mutableStateOf(AgentStatusSnapshot()) }
    val appContext = LocalContext.current.applicationContext
    var showSettings by remember(initialScreen) { mutableStateOf(initialScreen == "settings") }
    var showSyncDetails by remember(initialScreen) { mutableStateOf(initialScreen == "sync_details") }
    var showUserManual by remember(initialScreen) { mutableStateOf(initialScreen == "manual") }
    var showDiagnosticExport by remember(initialScreen) { mutableStateOf(initialScreen == "export") }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { repository.refreshLimits() } catch (_: Exception) {}
            try { repository.refreshCodexLimits() } catch (_: Exception) {}
            try { repository.refreshClaudeCodeLimits() } catch (_: Exception) {}
            try {
                repository.fetchAgentStatus().onSuccess {
                    agentStatus = it
                    AgentStatusNotifier.dispatch(appContext, preferences, it)
                }
            } catch (_: Exception) {}
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "spin_transition")
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spin_angle"
    )

    if (showSyncDetails) {
        SyncDetailsScreen(
            repository = repository,
            preferences = preferences,
            onBack = { showSyncDetails = false },
            onOpenManual = {
                showSyncDetails = false
                showUserManual = true
            },
            onOpenExport = {
                showSyncDetails = false
                showDiagnosticExport = true
            }
        )
        return
    }

    if (showUserManual) {
        UserManualScreen(
            onBack = { showUserManual = false }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "AGYFuel",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "Resource Limits Tracker",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showSyncDetails = true }) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Sync Health"
                        )
                    }
                    IconButton(onClick = { showUserManual = true }) {
                        Icon(
                            imageVector = Icons.Default.MenuBook,
                            contentDescription = "User Manual"
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                isRefreshing = true
                                repository.refreshLimits()
                                repository.refreshCodexLimits()
                                runCatching { repository.refreshClaudeCodeLimits() }
                                repository.fetchAgentStatus().onSuccess {
                                    agentStatus = it
                                    AgentStatusNotifier.dispatch(appContext, preferences, it)
                                }
                                isRefreshing = false
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            modifier = if (isRefreshing) Modifier.rotate(rotationAngle) else Modifier
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Agent sessions", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    if (!agentStatus.available) {
                        Text("Status unavailable", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(
                            "${agentStatus.sessions.count { it.state == "running" }} running · " +
                                "${agentStatus.sessions.count { it.needsDecision }} awaiting decision",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (bridgeUrl.isBlank() && !simulationMode) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clickable { showSettings = true },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Collector Bridge Not Configured",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Enter your workstation HTTPS endpoint in Settings to sync live quota telemetry.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Live / Cached / Stale Status banner (Clickable -> opens Sync Details)
            Box(modifier = Modifier.clickable { showSyncDetails = true }) {
                HeaderBanner(displayState)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Hub: Sync Info, Manual, Export
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showSyncDetails = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(imageVector = Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sync Info", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { showUserManual = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(imageVector = Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Manual", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { showDiagnosticExport = true },
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Export", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (displayState.categories.isNotEmpty()) {
                // Dual Category Quota Cards (Gemini & Claude/GPT)
                displayState.categories.forEach { categoryQuota ->
                    QuotaCategoryCard(categoryQuota = categoryQuota)
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // Models Status Card (Read-only monitor with Standby models dropdown)
                val allModels = displayState.categories.flatMap { it.models }
                if (allModels.isNotEmpty() || displayState.activeModelId.isNotBlank()) {
                    ModelSelectorCard(
                        models = allModels,
                        activeModelId = displayState.activeModelId,
                        isExpanded = isStandbyModelsExpanded,
                        onToggleExpanded = {
                            scope.launch {
                                preferences.setStandbyModelsExpanded(!isStandbyModelsExpanded)
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // Dedicated CODEX Usage Section (Strictly Isolated in Data & Aesthetics)
                com.example.antigravitylimits.ui.components.CodexSection(
                    codexState = codexState,
                    onSaveSnapshot = { pct, resetMs, source ->
                        scope.launch {
                            repository.saveManualCodexSnapshot(pct, resetMs, source)
                        }
                    },
                    onSaveOpenAiSnapshot = { spend, budget, source ->
                        scope.launch {
                            if (spend == null) {
                                repository.clearManualOpenAiSpendSnapshot()
                            } else {
                                repository.saveManualOpenAiSpendSnapshot(spend, budget, source)
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Standalone Claude Code Plan Quota Section
                ClaudeCodeSection(claudeState = displayState.claudeCodeState)

                Spacer(modifier = Modifier.height(22.dp))

                // Widget Preview & Home Screen Pin Section
                WidgetPreviewSection(state = state)

                Spacer(modifier = Modifier.height(24.dp))
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Quota data unavailable",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Configure the Collector Bridge to display live quota data.",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            preferences = preferences,
            onDismiss = { showSettings = false },
            onPair = { url, code -> repository.pairWithBridge(url, code) },
            onUnpair = {
                scope.launch {
                    preferences.clearBridgeAuthToken()
                    repository.refreshLimits()
                }
            },
            onOpenSyncDetails = { showSyncDetails = true },
            onOpenManual = { showUserManual = true },
            onOpenExport = { showDiagnosticExport = true },
            onOpenOnboarding = {
                showSettings = false
                onOpenOnboarding?.invoke()
            }
        )
    }

    if (showDiagnosticExport) {
        DiagnosticExportDialog(
            state = state,
            codexState = codexState,
            preferences = preferences,
            onDismiss = { showDiagnosticExport = false }
        )
    }
}

@Composable
fun PlanBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun HeaderBanner(state: AntigravityLimitsState) {
    val isDemo = state.isSimulationMode
    val (statusText, statusBg, statusFg) = when {
        isDemo -> Triple("Simulation Mode", Color(0xFFE1BEE7), Color(0xFF4A148C))
        state.sourceStatus == SourceStatus.LIVE -> Triple("Connected · LIVE", Color(0xFFC8E6C9), Color(0xFF1B5E20))
        state.sourceStatus == SourceStatus.CACHED -> Triple("Cached", Color(0xFFBBDEFB), Color(0xFF0D47A1))
        state.sourceStatus == SourceStatus.STALE -> Triple("Stale", Color(0xFFFFE0B2), Color(0xFFE65100))
        state.sourceStatus == SourceStatus.ERROR -> Triple("Unavailable", Color(0xFFFFCDD2), Color(0xFFB71C1C))
        else -> Triple("Unavailable", Color(0xFFE0E0E0), Color(0xFF424242))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusFg)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            letterSpacing = 0.5.sp
                        )
                    )
                    Text(
                        text = if (state.observedAtEpochMs > 0) {
                            "Updated: ${QuotaUtils.formatCountdown(state.observedAtEpochMs)}"
                        } else {
                            "Sync details →"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(statusBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = state.sourceStatus.name,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Black,
                        fontSize = 10.sp,
                        color = statusFg
                    )
                )
            }
        }
    }
}

@Composable
fun QuotaCategoryCard(categoryQuota: CategoryQuota) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = categoryQuota.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.ElectricBolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "POOLED",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Weekly Quota Window
            QuotaItemRow(
                title = "Weekly Limit",
                remaining = categoryQuota.weekly.remainingPercent,
                isAvailable = categoryQuota.weekly.isAvailable,
                subtitle = categoryQuota.weekly.description,
                resetTime = QuotaUtils.formatResetDate(categoryQuota.weekly.resetTimestampEpochMs)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 5-Hour Quota Window
            QuotaItemRow(
                title = "5-Hour Window",
                remaining = categoryQuota.fiveHour.remainingPercent,
                isAvailable = categoryQuota.fiveHour.isAvailable,
                subtitle = categoryQuota.fiveHour.description,
                resetTime = QuotaUtils.formatCountdown(categoryQuota.fiveHour.resetTimestampEpochMs)
            )
        }
    }
}

@Composable
fun QuotaItemRow(
    title: String,
    remaining: Int?,
    isAvailable: Boolean,
    subtitle: String,
    resetTime: String
) {
    var graphMode by remember { mutableStateOf(GraphMode.RING) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable {
                graphMode = if (graphMode == GraphMode.RING) GraphMode.BAR else GraphMode.RING
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    ),
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            val displayValue = if (isAvailable && remaining != null) "$remaining% rem" else "Unavailable"
            Text(
                text = displayValue,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = if (isAvailable && remaining != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = if (isAvailable && remaining != null) 15.sp else 13.sp
                )
            )
            if (isAvailable && remaining != null) {
                Spacer(modifier = Modifier.width(10.dp))
                if (graphMode == GraphMode.RING) {
                    QuotaRing(
                        remainingPercent = remaining,
                        size = 32.dp,
                        strokeWidth = 3.5.dp,
                        primaryColor = agyPrimaryColor(),
                        trackColor = agyTrackColor()
                    )
                } else {
                    VerticalColumnsProgress(
                        percent = remaining,
                        width = 46.dp,
                        height = 20.dp,
                        columnCount = 5,
                        columnColor = agyPrimaryColor(),
                        trackColor = agyTrackColor()
                    )
                }
            }
        }
    }
}

@Composable
fun ClaudeCodeSection(claudeState: com.example.antigravitylimits.data.model.ClaudeCodeLimitsState) {
    val planLabel = claudeState.plan?.trim()?.ifBlank { null }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Claude Code",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    if (planLabel != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        PlanBadge(text = planLabel)
                    }
                }
                Text(
                    text = claudeState.sourceStatus.name,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (claudeState.hasAnyWindow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (claudeState.hasAnyWindow) {
                QuotaItemRow(
                    title = "5-Hour Window",
                    remaining = claudeState.fiveHour.remainingPercent,
                    isAvailable = claudeState.fiveHour.isAvailable,
                    subtitle = claudeState.fiveHour.resetTimestampEpochMs?.let {
                        "Resets in ${QuotaUtils.formatCountdown(it)}"
                    } ?: "",
                    resetTime = QuotaUtils.formatCountdown(claudeState.fiveHour.resetTimestampEpochMs)
                )

                Spacer(modifier = Modifier.height(10.dp))

                QuotaItemRow(
                    title = "Weekly Limit",
                    remaining = claudeState.weekly.remainingPercent,
                    isAvailable = claudeState.weekly.isAvailable,
                    subtitle = claudeState.weekly.resetTimestampEpochMs?.let {
                        "Resets ${QuotaUtils.formatResetDate(it)}"
                    } ?: "",
                    resetTime = QuotaUtils.formatResetDate(claudeState.weekly.resetTimestampEpochMs)
                )
            } else {
                Text(
                    text = "Unavailable. Sign in to Claude Code CLI on your workstation or set a manual snapshot.",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}
