package com.example.antigravitylimits.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.example.antigravitylimits.data.model.ThemeMode
import com.example.antigravitylimits.data.security.SecuritySanitizer
import com.example.antigravitylimits.data.storage.LimitsPreferences
import com.example.antigravitylimits.data.worker.QuotaSyncWorker
import kotlinx.coroutines.launch

@Composable
fun SettingsDialog(
    preferences: LimitsPreferences,
    onDismiss: () -> Unit,
    onPair: (suspend (bridgeUrl: String, pairingCode: String) -> Result<String>)? = null,
    onUnpair: (() -> Unit)? = null,
    onOpenSyncDetails: () -> Unit = {},
    onOpenManual: () -> Unit = {},
    onOpenExport: () -> Unit = {},
    onOpenOnboarding: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val initialBridgeUrl by preferences.bridgeUrlFlow.collectAsState(initial = "https://your-domain.example/quota")
    val isPaired by preferences.isPairedFlow.collectAsState(initial = false)
    val initialSimulation by preferences.simulationEnabledFlow.collectAsState(initial = false)
    val initialThemeMode by preferences.themeModeFlow.collectAsState(initial = ThemeMode.AUTOMATIC)

    val initialNotifications by preferences.notificationsEnabledFlow.collectAsState(initial = false)
    val initial5hLow by preferences.notif5hLowEnabledFlow.collectAsState(initial = true)
    val initialThreshold5h by preferences.threshold5hFlow.collectAsState(initial = 15)
    val initialWeeklyLow by preferences.notifWeeklyLowEnabledFlow.collectAsState(initial = true)
    val initialThresholdWeekly by preferences.thresholdWeeklyFlow.collectAsState(initial = 15)
    val initialWeeklyApproaching by preferences.notifWeeklyResetApproachingEnabledFlow.collectAsState(initial = true)
    val initialWeeklyCompleted by preferences.notifWeeklyResetCompletedEnabledFlow.collectAsState(initial = true)
    val initialDataStale by preferences.notifDataStaleEnabledFlow.collectAsState(initial = true)
    val initialCollectorOffline by preferences.notifCollectorOfflineEnabledFlow.collectAsState(initial = true)
    val initialSyncRestored by preferences.notifSyncRestoredEnabledFlow.collectAsState(initial = true)
    val initialHaptics by preferences.hapticsEnabledFlow.collectAsState(initial = true)
    val initialQuietHours by preferences.quietHoursEnabledFlow.collectAsState(initial = false)
    val initialQuietStart by preferences.quietHoursStartMinuteFlow.collectAsState(initial = 22 * 60)
    val initialQuietEnd by preferences.quietHoursEndMinuteFlow.collectAsState(initial = 7 * 60)
    val initialReducedMotion by preferences.reducedMotionFlow.collectAsState(initial = false)
    val initialHighContrast by preferences.highContrastFlow.collectAsState(initial = false)
    val initialDensity by preferences.widgetDensityFlow.collectAsState(initial = "balanced")
    val initialNotifAgentNeedsInput by preferences.notifAgentNeedsInputEnabledFlow.collectAsState(initial = true)
    val initialNotifTaskCompleted by preferences.notifTaskCompletedEnabledFlow.collectAsState(initial = false)
    val initialNotifTaskFailed by preferences.notifTaskFailedEnabledFlow.collectAsState(initial = true)
    val initialNotifTaskCancelled by preferences.notifTaskCancelledEnabledFlow.collectAsState(initial = false)
    val initialNotifUrgentBypass by preferences.notifUrgentBypassQuietHoursFlow.collectAsState(initial = false)

    val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    var bridgeUrl by remember(initialBridgeUrl) { mutableStateOf(initialBridgeUrl) }
    var simulation by remember(initialSimulation) { mutableStateOf(initialSimulation) }
    var notifications by remember(initialNotifications, hasPermission) { mutableStateOf(initialNotifications && hasPermission) }
    var notif5hLow by remember(initial5hLow) { mutableStateOf(initial5hLow) }
    var threshold5h by remember(initialThreshold5h) { mutableFloatStateOf(initialThreshold5h.toFloat()) }
    var notifWeeklyLow by remember(initialWeeklyLow) { mutableStateOf(initialWeeklyLow) }
    var thresholdWeekly by remember(initialThresholdWeekly) { mutableFloatStateOf(initialThresholdWeekly.toFloat()) }
    var notifWeeklyApproaching by remember(initialWeeklyApproaching) { mutableStateOf(initialWeeklyApproaching) }
    var notifWeeklyCompleted by remember(initialWeeklyCompleted) { mutableStateOf(initialWeeklyCompleted) }
    var notifDataStale by remember(initialDataStale) { mutableStateOf(initialDataStale) }
    var notifCollectorOffline by remember(initialCollectorOffline) { mutableStateOf(initialCollectorOffline) }
    var notifSyncRestored by remember(initialSyncRestored) { mutableStateOf(initialSyncRestored) }
    var haptics by remember(initialHaptics) { mutableStateOf(initialHaptics) }
    var quietHours by remember(initialQuietHours) { mutableStateOf(initialQuietHours) }
    var quietStart by remember(initialQuietStart) { mutableStateOf("%02d:%02d".format(initialQuietStart / 60, initialQuietStart % 60)) }
    var quietEnd by remember(initialQuietEnd) { mutableStateOf("%02d:%02d".format(initialQuietEnd / 60, initialQuietEnd % 60)) }
    var reducedMotion by remember(initialReducedMotion) { mutableStateOf(initialReducedMotion) }
    var highContrast by remember(initialHighContrast) { mutableStateOf(initialHighContrast) }
    var widgetDensity by remember(initialDensity) { mutableStateOf(initialDensity) }
    var notifAgentNeedsInput by remember(initialNotifAgentNeedsInput) { mutableStateOf(initialNotifAgentNeedsInput) }
    var notifTaskCompleted by remember(initialNotifTaskCompleted) { mutableStateOf(initialNotifTaskCompleted) }
    var notifTaskFailed by remember(initialNotifTaskFailed) { mutableStateOf(initialNotifTaskFailed) }
    var notifTaskCancelled by remember(initialNotifTaskCancelled) { mutableStateOf(initialNotifTaskCancelled) }
    var notifUrgentBypass by remember(initialNotifUrgentBypass) { mutableStateOf(initialNotifUrgentBypass) }

    var themeMode by remember(initialThemeMode) { mutableStateOf(initialThemeMode) }
    var permissionDeniedError by remember { mutableStateOf(false) }

    var pairingCode by remember { mutableStateOf("") }
    var isPairing by remember { mutableStateOf(false) }
    var currentPairedState by remember(isPaired) { mutableStateOf(isPaired) }
    var pairingErrorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var saveErrorMessage by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            notifications = true
            permissionDeniedError = false
        } else {
            notifications = false
            permissionDeniedError = true
        }
    }

    Dialog(onDismissRequest = {
        pairingCode = ""
        onDismiss()
    }) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Settings & Configuration",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Quick Action Shortcuts
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenSyncDetails()
                        },
                        modifier = Modifier.weight(1f).shadow(6.dp, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    ) {
                        Icon(imageVector = Icons.Default.Info, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Sync Info", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenManual()
                        },
                        modifier = Modifier.weight(1f).shadow(6.dp, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    ) {
                        Icon(imageVector = Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Manual", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenExport()
                        },
                        modifier = Modifier.weight(1.1f).shadow(6.dp, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    ) {
                        Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Export", fontSize = 11.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenOnboarding()
                    },
                    modifier = Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Launch First-Run Setup Wizard", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Simulation Mode
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Demo / Simulation Mode",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "Uses sample data for offline testing",
                            style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    Switch(checked = simulation, onCheckedChange = { simulation = it })
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Bridge URL
                OutlinedTextField(
                    value = bridgeUrl,
                    onValueChange = { bridgeUrl = it },
                    label = { Text("Collector Bridge URL") },
                    placeholder = { Text("https://your-domain.example/quota") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    enabled = !simulation
                )

                Spacer(modifier = Modifier.height(14.dp))

                // One-Time Pairing Section
                if (!simulation) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Bridge Pairing",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                                )

                                val statusText = when {
                                    isPairing -> "Pairing…"
                                    currentPairedState -> "Paired"
                                    else -> "Not paired"
                                }
                                val statusBg = when {
                                    isPairing -> MaterialTheme.colorScheme.tertiaryContainer
                                    currentPairedState -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                val statusFg = when {
                                    isPairing -> MaterialTheme.colorScheme.onTertiaryContainer
                                    currentPairedState -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(statusBg)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = statusFg,
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            if (currentPairedState) {
                                Text(
                                    text = "Device is paired. Bearer token is protected in Android Keystore.",
                                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onUnpair?.invoke()
                                            currentPairedState = false
                                            pairingErrorMessage = null
                                        },
                                        modifier = Modifier.shadow(4.dp, RoundedCornerShape(10.dp)),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Text("Unpair")
                                    }
                                }
                            } else {
                                Text(
                                    text = "Generate a 6-digit code on PC with python collector/antigravity_collector.py --pair",
                                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = pairingCode,
                                        onValueChange = { if (it.length <= 8) pairingCode = it },
                                        label = { Text("6-digit Code") },
                                        placeholder = { Text("123456") },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp),
                                        singleLine = true,
                                        enabled = !isPairing
                                    )
                                    Button(
                                        onClick = {
                                            if (pairingCode.isNotBlank() && bridgeUrl.isNotBlank() && onPair != null) {
                                                isPairing = true
                                                pairingErrorMessage = null
                                                val codeToSubmit = pairingCode
                                                pairingCode = ""
                                                scope.launch {
                                                    val res = onPair(bridgeUrl, codeToSubmit)
                                                    isPairing = false
                                                    res.onSuccess {
                                                        currentPairedState = true
                                                        pairingErrorMessage = null
                                                    }.onFailure { err ->
                                                        currentPairedState = false
                                                        pairingErrorMessage = SecuritySanitizer.sanitizeMessage(err.message ?: "Pairing failed")
                                                    }
                                                }
                                            }
                                        },
                                        enabled = !isPairing && pairingCode.isNotBlank() && bridgeUrl.isNotBlank(),
                                        modifier = Modifier.shadow(6.dp, RoundedCornerShape(10.dp)),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        if (isPairing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        } else {
                                            Text("Pair")
                                        }
                                    }
                                }
                            }

                            if (pairingErrorMessage != null) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = pairingErrorMessage!!,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Notifications Master Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Notifications Master",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "Alerts on quota depletion, resets, and sync status",
                            style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                    Switch(
                        checked = notifications,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val isGranted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED

                                    if (isGranted) {
                                        notifications = true
                                        permissionDeniedError = false
                                    } else {
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                } else {
                                    notifications = true
                                    permissionDeniedError = false
                                }
                            } else {
                                notifications = false
                                permissionDeniedError = false
                            }
                        }
                    )
                }

                if (permissionDeniedError) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Notification permission was denied. Please grant permission in Android Settings.",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }

                // Configurable Notifications Section
                if (notifications) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Alert Channels & Thresholds",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            // 5-Hour Low Quota
                            NotificationSubToggle(
                                label = "5-Hour Low Quota Alert",
                                checked = notif5hLow,
                                onCheckedChange = { notif5hLow = it }
                            )
                            if (notif5hLow) {
                                Text(
                                    text = "5H Threshold: ${threshold5h.toInt()}%",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                                )
                                Slider(
                                    value = threshold5h,
                                    onValueChange = { threshold5h = it },
                                    valueRange = 5f..40f,
                                    steps = 6
                                )
                            }

                            // Weekly Low Quota
                            NotificationSubToggle(
                                label = "Weekly Low Quota Alert",
                                checked = notifWeeklyLow,
                                onCheckedChange = { notifWeeklyLow = it }
                            )
                            if (notifWeeklyLow) {
                                Text(
                                    text = "Weekly Threshold: ${thresholdWeekly.toInt()}%",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                                )
                                Slider(
                                    value = thresholdWeekly,
                                    onValueChange = { thresholdWeekly = it },
                                    valueRange = 5f..40f,
                                    steps = 6
                                )
                            }

                            // Weekly Reset Approaching
                            NotificationSubToggle(
                                label = "Weekly Reset Approaching (<12h)",
                                checked = notifWeeklyApproaching,
                                onCheckedChange = { notifWeeklyApproaching = it }
                            )

                            // Weekly Reset Completed
                            NotificationSubToggle(
                                label = "Weekly Reset Completed (100%)",
                                checked = notifWeeklyCompleted,
                                onCheckedChange = { notifWeeklyCompleted = it }
                            )

                            // Data Stale Alert
                            NotificationSubToggle(
                                label = "Telemetry Stale Alert (>30m)",
                                checked = notifDataStale,
                                onCheckedChange = { notifDataStale = it }
                            )

                            // Collector Offline Alert
                            NotificationSubToggle(
                                label = "Collector Offline Alert",
                                checked = notifCollectorOffline,
                                onCheckedChange = { notifCollectorOffline = it }
                            )

                            // Sync Restored Alert
                            NotificationSubToggle(
                                label = "Sync Restored Alert",
                                checked = notifSyncRestored,
                                onCheckedChange = { notifSyncRestored = it }
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedButton(
                                onClick = {
                                    QuotaSyncWorker.sendTestNotification(context)
                                    Toast.makeText(context, "Dispatched test notification", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .shadow(6.dp, RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                )
                            ) {
                                Icon(imageVector = Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Send Safe Test Notification", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Agent notification events — shown regardless of quota notification toggle
                // because agent events use the same OS notification permission.
                if (notifications) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Agent Event Alerts",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            Text(
                                text = "Notifications for agent session state changes",
                                style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            NotificationSubToggle(
                                label = "Agent needs input (decision/approval)",
                                checked = notifAgentNeedsInput,
                                onCheckedChange = { notifAgentNeedsInput = it }
                            )
                            NotificationSubToggle(
                                label = "Task completed (idle after running)",
                                checked = notifTaskCompleted,
                                onCheckedChange = { notifTaskCompleted = it }
                            )
                            NotificationSubToggle(
                                label = "Task failed",
                                checked = notifTaskFailed,
                                onCheckedChange = { notifTaskFailed = it }
                            )
                            NotificationSubToggle(
                                label = "Task cancelled or stopped",
                                checked = notifTaskCancelled,
                                onCheckedChange = { notifTaskCancelled = it }
                            )
                            NotificationSubToggle(
                                label = "Critical failures bypass quiet hours",
                                checked = notifUrgentBypass,
                                onCheckedChange = { notifUrgentBypass = it }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text("Widget experience", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                Spacer(modifier = Modifier.height(6.dp))
                NotificationSubToggle(label = "Haptic feedback", checked = haptics, onCheckedChange = { haptics = it })
                NotificationSubToggle(label = "Quiet hours", checked = quietHours, onCheckedChange = { quietHours = it })
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = quietStart, onValueChange = { quietStart = it.take(5) }, label = { Text("Quiet start") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = quietEnd, onValueChange = { quietEnd = it.take(5) }, label = { Text("Quiet end") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                NotificationSubToggle(label = "Reduced motion", checked = reducedMotion, onCheckedChange = { reducedMotion = it })
                NotificationSubToggle(label = "High contrast", checked = highContrast, onCheckedChange = { highContrast = it })
                Text("Widget density", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("compact" to "Compact", "balanced" to "Balanced", "expanded" to "Expanded").forEach { (value, label) ->
                        val selected = widgetDensity == value
                        if (selected) Button(
                            onClick = { widgetDensity = value },
                            modifier = Modifier.weight(1f).shadow(5.dp, RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) { Text(label, fontSize = 11.sp) }
                        else OutlinedButton(
                            onClick = { widgetDensity = value },
                            modifier = Modifier.weight(1f).shadow(4.dp, RoundedCornerShape(10.dp)),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) { Text(label, fontSize = 11.sp) }
                    }
                }

                // Theme Selection
                Text(
                    text = "Theme Selection",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ThemeMode.AUTOMATIC to "Auto",
                        ThemeMode.DARK to "Dark",
                        ThemeMode.LIGHT to "Light"
                    ).forEach { (mode, label) ->
                        val isSelected = themeMode == mode
                        if (isSelected) {
                            Button(
                                onClick = { themeMode = mode },
                                modifier = Modifier.weight(1f).shadow(5.dp, RoundedCornerShape(10.dp)),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text(label, maxLines = 1, fontSize = 12.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { themeMode = mode },
                                modifier = Modifier.weight(1f).shadow(4.dp, RoundedCornerShape(10.dp)),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                )
                            ) {
                                Text(label, maxLines = 1, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if (saveErrorMessage != null) {
                    Text(
                        text = saveErrorMessage ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            pairingCode = ""
                            onDismiss()
                        },
                        enabled = !isSaving
                    ) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        modifier = Modifier.shadow(8.dp, RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        onClick = {
                            isSaving = true
                            saveErrorMessage = null
                            scope.launch {
                                try {
                                    preferences.saveAllSettings(
                                        com.example.antigravitylimits.data.storage.SettingsPayload(
                                            simulationMode = simulation,
                                            bridgeUrl = bridgeUrl,
                                            themeMode = themeMode,
                                            notificationsEnabled = notifications,
                                            notif5hLowEnabled = notif5hLow,
                                            threshold5h = threshold5h.toInt(),
                                            notifWeeklyLowEnabled = notifWeeklyLow,
                                            thresholdWeekly = thresholdWeekly.toInt(),
                                            notifWeeklyResetApproachingEnabled = notifWeeklyApproaching,
                                            notifWeeklyResetCompletedEnabled = notifWeeklyCompleted,
                                            notifDataStaleEnabled = notifDataStale,
                                            notifCollectorOfflineEnabled = notifCollectorOffline,
                                            notifSyncRestoredEnabled = notifSyncRestored
                                        )
                                    )
                                    preferences.saveWidgetPresentationSettings(
                                        hapticsEnabled = haptics,
                                        quietHoursEnabled = quietHours,
                                        quietHoursStartMinute = parseClockMinutes(quietStart, 22 * 60),
                                        quietHoursEndMinute = parseClockMinutes(quietEnd, 7 * 60),
                                        reducedMotion = reducedMotion,
                                        highContrast = highContrast,
                                        widgetDensity = widgetDensity
                                    )
                                    preferences.setAgentNotificationToggles(
                                        needsInput = notifAgentNeedsInput,
                                        taskCompleted = notifTaskCompleted,
                                        taskFailed = notifTaskFailed,
                                        taskCancelled = notifTaskCancelled,
                                        urgentBypassQuietHours = notifUrgentBypass
                                    )
                                    pairingCode = ""
                                    onDismiss()
                                } catch (e: Exception) {
                                    saveErrorMessage = "Failed to save: ${e.message}"
                                    isSaving = false
                                }
                            }
                        },
                        enabled = !isSaving
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Saving...")
                        } else {
                            Text("Save Settings")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationSubToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

private fun parseClockMinutes(value: String, fallback: Int): Int {
    val parts = value.trim().split(":")
    if (parts.size != 2) return fallback
    val hour = parts[0].toIntOrNull() ?: return fallback
    val minute = parts[1].toIntOrNull() ?: return fallback
    return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else fallback
}
