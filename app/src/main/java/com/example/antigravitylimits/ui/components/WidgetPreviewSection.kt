package com.example.antigravitylimits.ui.components

import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.theme.agyPrimaryColor
import com.example.antigravitylimits.theme.agySecondaryColor
import com.example.antigravitylimits.theme.codexDarkColor
import com.example.antigravitylimits.theme.codexPrimaryColor
import com.example.antigravitylimits.theme.codexSecondaryColor
import com.example.antigravitylimits.widget.WidgetPinHelper

@Composable
fun WidgetPreviewSection(
    state: AntigravityLimitsState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableIntStateOf(2) } // Default to 2: Large 4×4

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Widgets,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Pixel Home Screen Widgets",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val primaryColor = MaterialTheme.colorScheme.primary
            val unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant

            // Widget Size Switcher TabRow
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp)),
                divider = {}
            ) {
                listOf("Small 2×2", "Medium 4×2", "Large 4×4").forEachIndexed { index, label ->
                    val isSelected = selectedTab == index
                    Tab(
                        selected = isSelected,
                        onClick = { selectedTab = index },
                        selectedContentColor = primaryColor,
                        unselectedContentColor = unselectedColor,
                        text = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Simulated Widget Frame
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                when (selectedTab) {
                    0 -> SmallSimulatedWidget(state)
                    1 -> MediumSimulatedWidget(state)
                    else -> LargeSimulatedWidget(state)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Pin to Home Screen Buttons
            val selectedSizeName = listOf("Small 2×2", "Medium 4×2", "Large 4×4")[selectedTab]
            Button(
                onClick = {
                    val targetSize = when (selectedTab) {
                        0 -> WidgetPinHelper.WidgetSize.SMALL
                        1 -> WidgetPinHelper.WidgetSize.MEDIUM
                        else -> WidgetPinHelper.WidgetSize.LARGE
                    }
                    val success = WidgetPinHelper.requestPinWidget(context, targetSize)
                    if (success) {
                        Toast.makeText(context, "Adding $selectedSizeName widget to home screen...", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Long-press home screen -> Widgets -> Antigravity Limits", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            ) {
                Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Add $selectedSizeName to Home Screen", fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        selectedTab = 0
                        WidgetPinHelper.requestPinWidget(context, WidgetPinHelper.WidgetSize.SMALL)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("+ Small", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }

                OutlinedButton(
                    onClick = {
                        selectedTab = 1
                        WidgetPinHelper.requestPinWidget(context, WidgetPinHelper.WidgetSize.MEDIUM)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("+ Medium", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }

                OutlinedButton(
                    onClick = {
                        selectedTab = 2
                        WidgetPinHelper.requestPinWidget(context, WidgetPinHelper.WidgetSize.LARGE)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("+ Large", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun QuotaBar(
    primaryPercent: Int?,
    secondaryPercent: Int?,
    modifier: Modifier = Modifier,
    primaryColor: Color = agyPrimaryColor(),
    secondaryColor: Color = agySecondaryColor(),
    showSecondary: Boolean = true
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.Center
        ) {
            // Primary (5H) Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(primaryColor.copy(alpha = 0.2f))
            ) {
                if (primaryPercent != null && primaryPercent > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(primaryPercent.coerceIn(0, 100) / 100f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(primaryColor)
                    )
                }
            }

            if (showSecondary) {
                Spacer(modifier = Modifier.height(4.dp))
                // Secondary (Weekly) Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(secondaryColor.copy(alpha = 0.2f))
                ) {
                    if (secondaryPercent != null && secondaryPercent > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(secondaryPercent.coerceIn(0, 100) / 100f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(secondaryColor)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SmallSimulatedWidget(state: AntigravityLimitsState) {
    val gemini = state.geminiQuota
    val percent5h = gemini?.fiveHour?.remainingPercent
    val percentWeekly = gemini?.weekly?.remainingPercent

    var timerMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) }
    var graphMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.GraphMode.RING) }

    val header = QuotaUtils.formatHeaderStatus(state.sourceStatus, state.observedAtEpochMs, compact = true)
    val timerLabel = QuotaUtils.formatTimerLabel(
        mode = timerMode,
        fiveHourEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
        weeklyEpochMs = gemini?.weekly?.resetTimestampEpochMs
    )

    Column(
        modifier = Modifier
            .width(140.dp)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelSmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 2
        )
        Spacer(modifier = Modifier.height(4.dp))

        // Interactive Graph Tap (Ring ↔ Bar)
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    graphMode = if (graphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
                        com.example.antigravitylimits.data.model.GraphMode.BAR
                    } else {
                        com.example.antigravitylimits.data.model.GraphMode.RING
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (graphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
                QuotaRing(
                    remainingPercent = percent5h,
                    size = 64.dp,
                    strokeWidth = 6.5.dp,
                    showSecondary = true,
                    secondaryPercent = percentWeekly,
                    showText = true
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    QuotaBar(
                        primaryPercent = percent5h,
                        secondaryPercent = percentWeekly,
                        modifier = Modifier.size(width = 60.dp, height = 28.dp),
                        primaryColor = agyPrimaryColor(),
                        secondaryColor = agySecondaryColor()
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (percent5h != null) "$percent5h%" else "--",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Interactive Timer Tap (5H ↔ WEEKLY)
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .clickable {
                    timerMode = if (timerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) {
                        com.example.antigravitylimits.data.model.TimerMode.WEEKLY
                    } else {
                        com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                    }
                }
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = timerLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
fun MediumSimulatedWidget(state: AntigravityLimitsState) {
    val gemini = state.geminiQuota
    val gemini5h = gemini?.fiveHour?.remainingPercent
    val geminiWeekly = gemini?.weekly?.remainingPercent
    val codexPlan = state.codexState.planLimits
    val openAi = state.codexState.apiUsage

    var geminiTimerMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) }
    var claudeTimerMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) }
    var geminiGraphMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.GraphMode.RING) }
    var claudeGraphMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.GraphMode.RING) }

    val compactStatus = QuotaUtils.formatCompactStatus(state.sourceStatus)
    val headerTimerLabel = QuotaUtils.formatTimerLabel(
        mode = geminiTimerMode,
        fiveHourEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
        weeklyEpochMs = gemini?.weekly?.resetTimestampEpochMs
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "AGYFuel · $compactStatus",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable {
                        geminiTimerMode = if (geminiTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) {
                            com.example.antigravitylimits.data.model.TimerMode.WEEKLY
                        } else {
                            com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    "⚡ $headerTimerLabel",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (codexPlan.isAvailable || openAi.isConfigured) {
                SimulatedCategoryCard(
                    title = "Gemini",
                    fiveHour = gemini5h,
                    weekly = geminiWeekly,
                    fiveHourResetEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
                    weeklyResetEpochMs = gemini?.weekly?.resetTimestampEpochMs,
                    timerMode = geminiTimerMode,
                    graphMode = geminiGraphMode,
                    onToggleTimer = {
                        geminiTimerMode = if (geminiTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) com.example.antigravitylimits.data.model.TimerMode.WEEKLY else com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                    },
                    onToggleGraph = {
                        geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    },
                    isCodex = false,
                    modifier = Modifier.weight(1f)
                )
                SimulatedCodexCard(
                    planLimits = codexPlan,
                    apiUsage = openAi,
                    graphMode = geminiGraphMode,
                    onToggleGraph = {
                        geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    },
                    modifier = Modifier.weight(1f)
                )
            } else {
                val claude = state.claudeGptQuota
                val claude5h = claude?.fiveHour?.remainingPercent
                val claudeWeekly = claude?.weekly?.remainingPercent

                SimulatedCategoryCard(
                    title = "Gemini",
                    fiveHour = gemini5h,
                    weekly = geminiWeekly,
                    fiveHourResetEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
                    weeklyResetEpochMs = gemini?.weekly?.resetTimestampEpochMs,
                    timerMode = geminiTimerMode,
                    graphMode = geminiGraphMode,
                    onToggleTimer = {
                        geminiTimerMode = if (geminiTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) com.example.antigravitylimits.data.model.TimerMode.WEEKLY else com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                    },
                    onToggleGraph = {
                        geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    },
                    isCodex = false,
                    modifier = Modifier.weight(1f)
                )
                SimulatedCategoryCard(
                    title = "Claude",
                    fiveHour = claude5h,
                    weekly = claudeWeekly,
                    fiveHourResetEpochMs = claude?.fiveHour?.resetTimestampEpochMs,
                    weeklyResetEpochMs = claude?.weekly?.resetTimestampEpochMs,
                    timerMode = claudeTimerMode,
                    graphMode = claudeGraphMode,
                    onToggleTimer = {
                        claudeTimerMode = if (claudeTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) com.example.antigravitylimits.data.model.TimerMode.WEEKLY else com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                    },
                    onToggleGraph = {
                        claudeGraphMode = if (claudeGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    },
                    isCodex = false,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun SimulatedCategoryCard(
    title: String,
    fiveHour: Int?,
    weekly: Int?,
    fiveHourResetEpochMs: Long? = null,
    weeklyResetEpochMs: Long? = null,
    timerMode: com.example.antigravitylimits.data.model.TimerMode = com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR,
    graphMode: com.example.antigravitylimits.data.model.GraphMode = com.example.antigravitylimits.data.model.GraphMode.RING,
    onToggleTimer: (() -> Unit)? = null,
    onToggleGraph: (() -> Unit)? = null,
    isCodex: Boolean = false,
    modifier: Modifier = Modifier
) {
    val fiveHourStr = if (fiveHour != null) "$fiveHour%" else "--"
    val weeklyStr = if (weekly != null) "$weekly%" else "--"
    val primaryColor = if (isCodex) codexPrimaryColor() else agyPrimaryColor()
    val secondaryColor = if (isCodex) codexSecondaryColor() else agySecondaryColor()
    val timerLabel = QuotaUtils.formatTimerLabel(
        mode = timerMode,
        fiveHourEpochMs = fiveHourResetEpochMs,
        weeklyEpochMs = weeklyResetEpochMs
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = onToggleGraph != null) { onToggleGraph?.invoke() },
            contentAlignment = Alignment.Center
        ) {
            if (graphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
                QuotaRing(
                    remainingPercent = fiveHour,
                    size = 54.dp,
                    strokeWidth = 5.5.dp,
                    primaryColor = primaryColor,
                    trackColor = primaryColor.copy(alpha = 0.2f),
                    showSecondary = true,
                    secondaryPercent = weekly,
                    secondaryColor = secondaryColor
                )
            } else {
                QuotaBar(
                    primaryPercent = fiveHour,
                    secondaryPercent = weekly,
                    modifier = Modifier.size(width = 50.dp, height = 24.dp),
                    primaryColor = primaryColor,
                    secondaryColor = secondaryColor
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                maxLines = 1
            )
            Text(
                text = "$fiveHourStr / $weeklyStr",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = onToggleTimer != null) { onToggleTimer?.invoke() }
            ) {
                Text(
                    text = timerLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun SimulatedCodexCard(
    planLimits: com.example.antigravitylimits.data.model.CodexPlanLimits,
    apiUsage: com.example.antigravitylimits.data.model.OpenAiApiUsage,
    graphMode: com.example.antigravitylimits.data.model.GraphMode = com.example.antigravitylimits.data.model.GraphMode.RING,
    onToggleGraph: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDemo = planLimits.sourceStatus == com.example.antigravitylimits.data.model.SourceStatus.DEMO || apiUsage.sourceStatus == com.example.antigravitylimits.data.model.SourceStatus.DEMO
    val isPlanAvailable = planLimits.isAvailable && planLimits.remainingPercent != null
    val planStr = if (isPlanAvailable) "${planLimits.remainingPercent}%" else "--"
    val spendStr = if (apiUsage.isConfigured) apiUsage.spendFormatted else "--"
    val codexColor = codexPrimaryColor()
    val codexDark = codexDarkColor()

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(enabled = onToggleGraph != null) { onToggleGraph?.invoke() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (graphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
            QuotaRing(
                remainingPercent = if (isPlanAvailable) planLimits.remainingPercent else null,
                size = 54.dp,
                strokeWidth = 5.5.dp,
                primaryColor = codexColor,
                trackColor = codexColor.copy(alpha = 0.2f),
                showSecondary = false
            )
        } else {
            VerticalColumnsProgress(
                percent = if (isPlanAvailable) planLimits.remainingPercent else null,
                width = 54.dp,
                height = 24.dp,
                columnCount = 5,
                columnColor = codexColor,
                trackColor = codexColor.copy(alpha = 0.2f)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(
                text = if (isDemo) "CODEX [demo]" else "CODEX",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    color = codexDark,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Text(
                text = "$planStr · $spendStr",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    }
}

@Composable
fun LargeSimulatedWidget(state: AntigravityLimitsState) {
    val gemini = state.geminiQuota
    val claude = state.claudeGptQuota

    val gemini5h = gemini?.fiveHour?.remainingPercent
    val geminiWeekly = gemini?.weekly?.remainingPercent
    val claude5h = claude?.fiveHour?.remainingPercent
    val claudeWeekly = claude?.weekly?.remainingPercent

    val codexPlan = state.codexState.planLimits
    val openAi = state.codexState.apiUsage

    var geminiTimerMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) }
    var claudeTimerMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) }
    var geminiGraphMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.GraphMode.RING) }
    var claudeGraphMode by rememberSaveable { mutableStateOf(com.example.antigravitylimits.data.model.GraphMode.RING) }

    val codexCountdown = QuotaUtils.formatCountdown(codexPlan.resetTimestampEpochMs)

    Column(modifier = Modifier.fillMaxWidth()) {
        // Top row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    "AGYFuel",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
                val isDemo = state.sourceStatus == com.example.antigravitylimits.data.model.SourceStatus.DEMO || state.isSimulationMode
                val compactStatus = QuotaUtils.formatCompactStatus(state.sourceStatus)
                val headerSubtitle = "${state.tierName} · $compactStatus"
                Text(
                    headerSubtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (isDemo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isDemo) FontWeight.Bold else FontWeight.Normal
                    )
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    "↻ SYNC",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // AGY section cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SimulatedCategoryCard(
                title = "Gemini",
                fiveHour = gemini5h,
                weekly = geminiWeekly,
                fiveHourResetEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
                weeklyResetEpochMs = gemini?.weekly?.resetTimestampEpochMs,
                timerMode = geminiTimerMode,
                graphMode = geminiGraphMode,
                onToggleTimer = {
                    geminiTimerMode = if (geminiTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) com.example.antigravitylimits.data.model.TimerMode.WEEKLY else com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                },
                onToggleGraph = {
                    geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                },
                isCodex = false,
                modifier = Modifier.weight(1f)
            )
            SimulatedCategoryCard(
                title = "Claude",
                fiveHour = claude5h,
                weekly = claudeWeekly,
                fiveHourResetEpochMs = claude?.fiveHour?.resetTimestampEpochMs,
                weeklyResetEpochMs = claude?.weekly?.resetTimestampEpochMs,
                timerMode = claudeTimerMode,
                graphMode = claudeGraphMode,
                onToggleTimer = {
                    claudeTimerMode = if (claudeTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) com.example.antigravitylimits.data.model.TimerMode.WEEKLY else com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                },
                onToggleGraph = {
                    claudeGraphMode = if (claudeGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                },
                isCodex = false,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // CODEX section cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Codex Plan limits card
            val isCodexAvailable = codexPlan.isAvailable && codexPlan.remainingPercent != null
            val planDisplay = if (isCodexAvailable) "${codexPlan.remainingPercent}%" else "Unknown"
            val codexColor = codexPrimaryColor()
            val codexDark = codexDarkColor()
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .clickable {
                        geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
                    QuotaRing(
                        remainingPercent = if (isCodexAvailable) codexPlan.remainingPercent else null,
                        size = 46.dp,
                        strokeWidth = 4.5.dp,
                        primaryColor = codexColor,
                        trackColor = codexColor.copy(alpha = 0.2f),
                        showSecondary = false
                    )
                } else {
                    VerticalColumnsProgress(
                        percent = if (isCodexAvailable) codexPlan.remainingPercent else null,
                        width = 46.dp,
                        height = 22.dp,
                        columnCount = 5,
                        columnColor = codexColor,
                        trackColor = codexColor.copy(alpha = 0.2f)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        "Codex plan limits",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1
                    )
                    Text(
                        planDisplay,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Text(
                        "Reset: $codexCountdown",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 8.sp,
                            color = codexDark
                        )
                    )
                }
            }

            // OpenAI API usage card
            val budgetLimit = openAi.budgetLimitUsd
            val hasValidBudget = openAi.isConfigured && budgetLimit != null && budgetLimit > 0
            val openAiPctUsed = if (hasValidBudget && budgetLimit != null) {
                (((openAi.spendUsd ?: 0.0) / budgetLimit) * 100).toInt().coerceIn(0, 100)
            } else null
            val spendDisplay = if (openAi.isConfigured) openAi.spendFormatted else "Unknown"
            val budgetDisplay = if (openAi.budgetLimitUsd != null) {
                if (openAiPctUsed != null) "(${openAiPctUsed}% used)" else "/ $${String.format(Locale.US, "%.0f", openAi.budgetLimitUsd)}"
            } else {
                "No budget"
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .clickable {
                        geminiGraphMode = if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) com.example.antigravitylimits.data.model.GraphMode.BAR else com.example.antigravitylimits.data.model.GraphMode.RING
                    }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasValidBudget && openAiPctUsed != null) {
                    if (geminiGraphMode == com.example.antigravitylimits.data.model.GraphMode.RING) {
                        QuotaRing(
                            remainingPercent = openAiPctUsed,
                            size = 46.dp,
                            strokeWidth = 4.5.dp,
                            primaryColor = codexColor,
                            trackColor = codexColor.copy(alpha = 0.2f),
                            showSecondary = false
                        )
                    } else {
                        VerticalColumnsProgress(
                            percent = openAiPctUsed,
                            width = 46.dp,
                            height = 22.dp,
                            columnCount = 5,
                            columnColor = codexColor,
                            trackColor = codexColor.copy(alpha = 0.2f)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Column {
                    Text(
                        "OpenAI API usage",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "$spendDisplay $budgetDisplay",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 1
                    )
                    val openAiStatusLabel = when (openAi.sourceStatus) {
                        com.example.antigravitylimits.data.model.SourceStatus.LIVE -> "Status: live"
                        com.example.antigravitylimits.data.model.SourceStatus.CACHED -> "Status: cached"
                        com.example.antigravitylimits.data.model.SourceStatus.STALE -> "Status: stale"
                        com.example.antigravitylimits.data.model.SourceStatus.DEMO -> "Status: demo"
                        com.example.antigravitylimits.data.model.SourceStatus.ERROR -> "Status: error"
                        com.example.antigravitylimits.data.model.SourceStatus.UNAVAILABLE -> "Status: unavailable"
                    }
                    Text(
                        openAiStatusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 8.sp
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        val footerTimerLabel = QuotaUtils.formatTimerLabel(
            mode = geminiTimerMode,
            fiveHourEpochMs = gemini?.fiveHour?.resetTimestampEpochMs,
            weeklyEpochMs = gemini?.weekly?.resetTimestampEpochMs
        )
        val weeklyResetLabel = QuotaUtils.formatWeeklyResetLabel(gemini?.weekly?.resetTimestampEpochMs)

        // Footer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        geminiTimerMode = if (geminiTimerMode == com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR) {
                            com.example.antigravitylimits.data.model.TimerMode.WEEKLY
                        } else {
                            com.example.antigravitylimits.data.model.TimerMode.FIVE_HOUR
                        }
                    }
            ) {
                Text(
                    "AGY Refill: $footerTimerLabel",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    weeklyResetLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    maxLines = 1
                )
            }
            Text(
                "Server Default: ${state.activeModel?.displayName?.take(16) ?: state.activeModelId.take(16)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}


