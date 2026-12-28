package com.example.antigravitylimits.ui.sync

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.repository.QuotaRepository
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncDetailsScreen(
    repository: QuotaRepository,
    preferences: LimitsPreferences,
    onBack: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenExport: () -> Unit
) {
    val context = LocalContext.current
    val state by repository.limitsState.collectAsState(initial = QuotaUtils.createInitialState())
    val codexState by repository.codexState.collectAsState(initial = CodexLimitsState())

    val isPaired by preferences.isPairedFlow.collectAsState(initial = false)
    val isSimulation by preferences.simulationEnabledFlow.collectAsState(initial = false)
    val notifEnabled by preferences.notificationsEnabledFlow.collectAsState(initial = false)
    val threshold5h by preferences.threshold5hFlow.collectAsState(initial = 15)
    val thresholdWeekly by preferences.thresholdWeeklyFlow.collectAsState(initial = 15)

    val lastAttempt by preferences.lastSyncAttemptEpochFlow.collectAsState(initial = 0L)
    val lastSuccess by preferences.lastSyncSuccessEpochFlow.collectAsState(initial = 0L)
    val lastDuration by preferences.lastSyncDurationMsFlow.collectAsState(initial = 0L)
    val lastError by preferences.lastSyncErrorFlow.collectAsState(initial = "")

    val scope = rememberCoroutineScope()
    var isSyncing by remember { mutableStateOf(false) }
    var syncResultFeedback by remember { mutableStateOf<String?>(null) }

    val hasNotifPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    val infiniteTransition = rememberInfiniteTransition(label = "sync_spin")
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing)
        ),
        label = "sync_angle"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Sync Details & Health",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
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
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Collector State Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Collector Status",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        StatusChip(status = state.sourceStatus, isSimulation = isSimulation)
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    DetailRow(label = "Telemetry Source", value = if (isSimulation) "Simulation Mode" else state.source.ifBlank { "windows-daemon" })
                    DetailRow(label = "Pairing Status", value = if (isPaired) "Paired (Keystore AES-GCM)" else "Unpaired")
                    DetailRow(label = "Tier Detected", value = state.tierName)
                    DetailRow(label = "Active Model", value = state.activeModel?.displayName ?: "None")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Sync Timestamps & Metrics Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Sync Telemetry & Metrics",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DetailRow(label = "Last Sync Attempt", value = formatEpoch(lastAttempt))
                    DetailRow(label = "Last Sync Success", value = formatEpoch(lastSuccess))
                    DetailRow(label = "Sync Duration", value = if (lastDuration > 0) "${lastDuration} ms" else "--")
                    DetailRow(label = "Data Freshness", value = formatFreshness(state.observedAtEpochMs))

                    if (lastError.isNotBlank() || state.syncError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "Error: ${lastError.ifBlank { state.syncError }}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.Medium
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Version & Transport Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Version & Transport Security",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DetailRow(label = "Application Version", value = "1.0 (API 36)")
                    DetailRow(label = "Transport Encryption", value = "Mandatory HTTPS / TLS 1.3")
                    DetailRow(label = "Client Storage", value = "Hardware Keystore (AES-256-GCM)")
                    DetailRow(label = "Workstation Storage", value = "Windows DPAPI (User Bound)")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Notification State Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Alerts & Notifications Health",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DetailRow(label = "Notifications Master", value = if (notifEnabled) "Enabled" else "Disabled")
                    DetailRow(label = "System Permission", value = if (hasNotifPermission) "Granted" else "Denied")
                    DetailRow(label = "5-Hour Low Threshold", value = "$threshold5h%")
                    DetailRow(label = "Weekly Low Threshold", value = "$thresholdWeekly%")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (syncResultFeedback != null) {
                Text(
                    text = syncResultFeedback!!,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Action Buttons
            Button(
                onClick = {
                    scope.launch {
                        isSyncing = true
                        syncResultFeedback = null
                        val r1 = repository.refreshLimits()
                        val r2 = repository.refreshCodexLimits()
                        runCatching { repository.refreshClaudeCodeLimits() }
                        isSyncing = false
                        if (r1.isSuccess) {
                            syncResultFeedback = "✓ Sync successful! Telemetry is fresh."
                        } else {
                            syncResultFeedback = "✗ Sync failed: ${r1.exceptionOrNull()?.message ?: "Check connection"}"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                enabled = !isSyncing
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Syncing...")
                } else {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Manual Sync Now")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenExport,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export Diagnostics", maxLines = 1, fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = onOpenManual,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(imageVector = Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("User Manual", maxLines = 1, fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

@Composable
fun StatusChip(status: SourceStatus, isSimulation: Boolean) {
    val (label, bg, fg) = when {
        isSimulation -> Triple("DEMO", Color(0xFF9C27B0), Color.White)
        status == SourceStatus.LIVE -> Triple("LIVE", Color(0xFF2E7D32), Color.White)
        status == SourceStatus.CACHED -> Triple("CACHED", Color(0xFF1565C0), Color.White)
        status == SourceStatus.STALE -> Triple("STALE", Color(0xFFEF6C00), Color.White)
        status == SourceStatus.ERROR -> Triple("ERROR", Color(0xFFC62828), Color.White)
        else -> Triple("UNAVAILABLE", Color(0xFF757575), Color.White)
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = fg,
                fontSize = 10.sp
            )
        )
    }
}

private fun formatEpoch(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    val sdf = SimpleDateFormat("MMM d, h:mm:ss a", Locale.getDefault())
    return sdf.format(Date(epochMs))
}

private fun formatFreshness(observedAtEpochMs: Long): String {
    if (observedAtEpochMs <= 0L) return "Unknown"
    val diffSec = (System.currentTimeMillis() - observedAtEpochMs) / 1000
    return when {
        diffSec < 60 -> "Just now ($diffSec s ago)"
        diffSec < 3600 -> "${diffSec / 60}m ago"
        diffSec < 86400 -> "${diffSec / 3600}h ago"
        else -> "${diffSec / 86400}d ago"
    }
}
