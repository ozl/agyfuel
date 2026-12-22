package com.example.antigravitylimits.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import com.example.antigravitylimits.data.model.GraphMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.antigravitylimits.data.model.CodexLimitsState
import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.OpenAiApiUsage
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.theme.codexButtonTextColor
import com.example.antigravitylimits.theme.codexCardBgColor
import com.example.antigravitylimits.theme.codexContainerColor
import com.example.antigravitylimits.theme.codexDarkColor
import com.example.antigravitylimits.theme.codexPrimaryColor
import com.example.antigravitylimits.theme.codexSecondaryColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun CodexSection(
    codexState: CodexLimitsState,
    onSaveSnapshot: (percent: Int?, resetTimestampEpochMs: Long?, source: String) -> Unit,
    onSaveOpenAiSnapshot: (spendUsd: Double?, budgetUsd: Double?, source: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val codexColor = codexPrimaryColor()
    val codexDark = codexDarkColor()

    Column(modifier = modifier.fillMaxWidth()) {
        // Section Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(codexColor.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "C",
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = codexColor,
                        fontWeight = FontWeight.Black
                    )
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Codex & OpenAI Usage",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(codexColor.copy(alpha = 0.15f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "SEPARATE SOURCE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = codexDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Card 1: Codex plan limits
        CodexPlanLimitsCard(
            planLimits = codexState.planLimits,
            onSaveSnapshot = onSaveSnapshot
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Card 2: OpenAI API usage
        OpenAiApiUsageCard(
            apiUsage = codexState.apiUsage,
            onSaveSnapshot = onSaveOpenAiSnapshot
        )
    }
}

@Composable
fun CodexPlanLimitsCard(
    planLimits: CodexPlanLimits,
    onSaveSnapshot: (percent: Int?, resetTimestampEpochMs: Long?, source: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showSnapshotDialog by remember { mutableStateOf(false) }
    val codexColor = codexPrimaryColor()
    val codexDark = codexDarkColor()
    val codexBg = codexCardBgColor()

    val statusColor = when (planLimits.sourceStatus) {
        SourceStatus.LIVE -> codexColor
        SourceStatus.CACHED -> Color(0xFFEAB308)
        SourceStatus.STALE -> Color(0xFFF97316)
        SourceStatus.DEMO -> Color(0xFFA855F7)
        SourceStatus.ERROR -> Color(0xFFEF4444)
        SourceStatus.UNAVAILABLE -> Color(0xFF9CA3AF)
    }

    val statusText = when (planLimits.sourceStatus) {
        SourceStatus.LIVE -> if (planLimits.source.contains("Snapshot", ignoreCase = true)) "MANUAL SNAPSHOT" else "LIVE SNAPSHOT"
        SourceStatus.CACHED -> "CACHED SNAPSHOT"
        SourceStatus.STALE -> "STALE SNAPSHOT"
        SourceStatus.DEMO -> "DEMO DATA"
        SourceStatus.ERROR -> "ERROR"
        SourceStatus.UNAVAILABLE -> "UNKNOWN"
    }

    val captureAgeText = planLimits.capturedAtEpochMs?.let { QuotaUtils.formatRelativeAge(it) } ?: "Unknown"
    val resetText = planLimits.resetTimestampEpochMs?.let { QuotaUtils.formatResetDate(it) } ?: "Unknown"

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = codexBg.copy(alpha = 0.8f)
        )
    ) {
        var graphMode by remember { mutableStateOf(GraphMode.RING) }
        Column(modifier = Modifier.padding(18.dp)) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(codexColor.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = codexColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Codex plan limits",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Snapshot display row (Clickable to toggle Bars <-> Circles)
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
                        text = if (planLimits.isAvailable) "Plan Quota Remaining" else "Snapshot Not Available",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (planLimits.isAvailable) {
                            "Captured $captureAgeText · Resets $resetText"
                        } else {
                            "Provide manual snapshot via operator CLI or capture dialog"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        ),
                        maxLines = 1
                    )
                    if (planLimits.source != "None" && planLimits.source.isNotBlank()) {
                        Text(
                            text = "Source: ${planLimits.source}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = codexDark,
                                fontSize = 10.sp
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val displayValue = if (planLimits.isAvailable && planLimits.remainingPercent != null) {
                        "${planLimits.remainingPercent}% rem"
                    } else {
                        "Unavailable"
                    }

                    Text(
                        text = displayValue,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (planLimits.isAvailable) codexColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = if (planLimits.isAvailable) 16.sp else 13.sp
                        )
                    )
                    if (planLimits.isAvailable && planLimits.remainingPercent != null) {
                        Spacer(modifier = Modifier.width(10.dp))
                        if (graphMode == GraphMode.RING) {
                            QuotaRing(
                                remainingPercent = planLimits.remainingPercent,
                                size = 34.dp,
                                strokeWidth = 4.dp,
                                primaryColor = codexColor,
                                trackColor = codexColor.copy(alpha = 0.2f)
                            )
                        } else {
                            VerticalColumnsProgress(
                                percent = planLimits.remainingPercent,
                                width = 48.dp,
                                height = 22.dp,
                                columnCount = 5,
                                columnColor = codexColor,
                                trackColor = codexColor.copy(alpha = 0.2f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Action / Edit snapshot button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = { showSnapshotDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = codexColor
                    )
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (planLimits.isAvailable) "Update Snapshot" else "Record Snapshot",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showSnapshotDialog) {
        CodexSnapshotDialog(
            initialPercent = planLimits.remainingPercent,
            initialResetEpochMs = planLimits.resetTimestampEpochMs,
            onDismiss = { showSnapshotDialog = false },
            onSave = { pct, resetMs, source ->
                onSaveSnapshot(pct, resetMs, source)
                showSnapshotDialog = false
            }
        )
    }
}

@Composable
fun OpenAiApiUsageCard(
    apiUsage: OpenAiApiUsage,
    onSaveSnapshot: (spendUsd: Double?, budgetUsd: Double?, source: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    var showSpendDialog by remember { mutableStateOf(false) }
    val codexColor = codexPrimaryColor()
    val codexDark = codexDarkColor()
    val codexBg = codexCardBgColor()

    val statusColor = when (apiUsage.sourceStatus) {
        SourceStatus.LIVE -> codexColor
        SourceStatus.CACHED -> Color(0xFFEAB308)
        SourceStatus.STALE -> Color(0xFFF97316)
        SourceStatus.DEMO -> Color(0xFFA855F7)
        SourceStatus.ERROR -> Color(0xFFEF4444)
        SourceStatus.UNAVAILABLE -> Color(0xFF9CA3AF)
    }

    val statusText = when (apiUsage.sourceStatus) {
        SourceStatus.LIVE -> "MANUAL SNAPSHOT"
        SourceStatus.CACHED -> "MANUAL SNAPSHOT"
        SourceStatus.STALE -> "STALE SNAPSHOT"
        SourceStatus.DEMO -> "DEMO DATA"
        SourceStatus.ERROR -> "ERROR"
        SourceStatus.UNAVAILABLE -> "NOT CONFIGURED"
    }

    val periodText = if (apiUsage.periodStartEpochMs != null && apiUsage.periodEndEpochMs != null) {
        val sdf = SimpleDateFormat("MMM d", Locale.getDefault())
        val startStr = sdf.format(Date(apiUsage.periodStartEpochMs))
        val endStr = sdf.format(Date(apiUsage.periodEndEpochMs))
        "Period: $startStr – $endStr"
    } else {
        "Monthly Billing Period"
    }

    val refreshAgeText = if (apiUsage.observedAtEpochMs > 0) {
        QuotaUtils.formatRelativeAge(apiUsage.observedAtEpochMs)
    } else {
        "Never"
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = codexBg.copy(alpha = 0.8f)
        )
    ) {
        var graphMode by remember { mutableStateOf(GraphMode.BAR) }
        Column(modifier = Modifier.padding(18.dp)) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(codexColor.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Default.Api,
                            contentDescription = null,
                            tint = codexColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "OpenAI API usage",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Spend & Budget Box
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "Current Month Spend",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (apiUsage.isConfigured) apiUsage.spendFormatted else "Unknown",
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Black,
                                    color = if (apiUsage.isConfigured) codexColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (apiUsage.budgetLimitUsd != null) {
                                    "Budget: $${String.format(Locale.US, "%.2f", apiUsage.budgetLimitUsd)}"
                                } else {
                                    "Budget not configured"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium
                                )
                            )
                            if (apiUsage.isConfigured && apiUsage.budgetLimitUsd != null && apiUsage.budgetLimitUsd > 0) {
                                val pctUsed = ((apiUsage.spendUsd ?: 0.0) / apiUsage.budgetLimitUsd * 100).toInt()
                                Text(
                                    text = "$pctUsed% of budget",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = if (pctUsed > 90) Color(0xFFEF4444) else codexDark,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    }

                    val budgetLimit = apiUsage.budgetLimitUsd
                    val hasValidBudget = apiUsage.isConfigured && budgetLimit != null && budgetLimit > 0
                    val pctUsed = if (hasValidBudget && budgetLimit != null) {
                        ((apiUsage.spendUsd ?: 0.0) / budgetLimit * 100).toInt()
                    } else null

                    if (hasValidBudget && pctUsed != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    graphMode = if (graphMode == GraphMode.BAR) GraphMode.RING else GraphMode.BAR
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Budget Usage Progress (tap to toggle)",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp
                                )
                            )
                            if (graphMode == GraphMode.RING) {
                                QuotaRing(
                                    remainingPercent = pctUsed,
                                    size = 32.dp,
                                    strokeWidth = 3.5.dp,
                                    primaryColor = if (pctUsed > 90) Color(0xFFEF4444) else codexColor,
                                    trackColor = codexColor.copy(alpha = 0.2f)
                                )
                            } else {
                                VerticalColumnsProgress(
                                    percent = pctUsed,
                                    width = 46.dp,
                                    height = 20.dp,
                                    columnCount = 5,
                                    columnColor = if (pctUsed > 90) Color(0xFFEF4444) else codexColor,
                                    trackColor = codexColor.copy(alpha = 0.2f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = periodText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        )
                        Text(
                            text = "Refreshed $refreshAgeText",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        )
                    }

                    if (apiUsage.errorMessage != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = apiUsage.errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (apiUsage.sourceStatus == SourceStatus.UNAVAILABLE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Action / Edit snapshot button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = { showSpendDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = codexColor
                    )
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (apiUsage.isConfigured) "Update Snapshot" else "Record Snapshot",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showSpendDialog) {
        OpenAiSpendSnapshotDialog(
            initialSpend = apiUsage.spendUsd,
            initialBudget = apiUsage.budgetLimitUsd,
            onDismiss = { showSpendDialog = false },
            onSave = { spend, budget, source ->
                onSaveSnapshot(spend, budget, source)
                showSpendDialog = false
            }
        )
    }
}

@Composable
fun OpenAiSpendSnapshotDialog(
    initialSpend: Double?,
    initialBudget: Double?,
    onDismiss: () -> Unit,
    onSave: (spendUsd: Double?, budgetUsd: Double?, source: String) -> Unit
) {
    var spendText by remember { mutableStateOf(initialSpend?.let { String.format(Locale.US, "%.2f", it) } ?: "") }
    var budgetText by remember { mutableStateOf(initialBudget?.let { String.format(Locale.US, "%.2f", it) } ?: "") }
    var sourceText by remember { mutableStateOf("Manual Snapshot") }
    var isError by remember { mutableStateOf(false) }

    val codexColor = codexPrimaryColor()
    val buttonTextColor = codexButtonTextColor()

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "OpenAI API Spend Snapshot",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Record your current monthly spend and optional budget limit.",
                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = spendText,
                    onValueChange = {
                        spendText = it
                        isError = false
                    },
                    label = { Text("Current Spend (USD)") },
                    placeholder = { Text("14.85") },
                    isError = isError,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = budgetText,
                    onValueChange = { budgetText = it },
                    label = { Text("Optional Budget Limit (USD)") },
                    placeholder = { Text("50.00") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = sourceText,
                    onValueChange = { sourceText = it },
                    label = { Text("Source Label") },
                    placeholder = { Text("Manual Snapshot") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (initialSpend != null) {
                        TextButton(
                            onClick = {
                                onSave(null, null, "None")
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Clear", fontSize = 12.sp)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val spend = spendText.toDoubleOrNull()
                                if (spend == null || spend < 0.0) {
                                    isError = true
                                    return@Button
                                }
                                val budget = budgetText.toDoubleOrNull()
                                onSave(spend, budget, sourceText.ifBlank { "Manual Snapshot" })
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = codexColor
                            )
                        ) {
                            Text("Save Snapshot", color = buttonTextColor, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CodexSnapshotDialog(
    initialPercent: Int?,
    initialResetEpochMs: Long?,
    onDismiss: () -> Unit,
    onSave: (percent: Int?, resetTimestampEpochMs: Long?, source: String) -> Unit
) {
    var percentText by remember { mutableStateOf(initialPercent?.toString() ?: "") }
    var sourceText by remember { mutableStateOf("Manual Snapshot") }
    var hoursUntilReset by remember { mutableStateOf("24") }
    var isError by remember { mutableStateOf(false) }

    val codexColor = codexPrimaryColor()
    val buttonTextColor = codexButtonTextColor()

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Codex Plan Snapshot",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Record your current Codex / ChatGPT quota snapshot.",
                    style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = percentText,
                    onValueChange = {
                        percentText = it.filter { c -> c.isDigit() }
                        isError = false
                    },
                    label = { Text("Remaining Percentage (0 - 100)") },
                    placeholder = { Text("75") },
                    isError = isError,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = hoursUntilReset,
                    onValueChange = { hoursUntilReset = it.filter { c -> c.isDigit() } },
                    label = { Text("Hours until reset") },
                    placeholder = { Text("24") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = sourceText,
                    onValueChange = { sourceText = it },
                    label = { Text("Source Label") },
                    placeholder = { Text("Manual Snapshot") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (initialPercent != null) {
                        TextButton(
                            onClick = {
                                onSave(null, null, "None")
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Clear", fontSize = 12.sp)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val pct = percentText.toIntOrNull()
                                if (pct == null || pct !in 0..100) {
                                    isError = true
                                    return@Button
                                }
                                val hours = hoursUntilReset.toLongOrNull() ?: 24L
                                val resetEpoch = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(hours)
                                onSave(pct, resetEpoch, sourceText.ifBlank { "Manual Snapshot" })
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = codexColor
                            )
                        ) {
                            Text("Save Snapshot", color = buttonTextColor, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
