package com.example.antigravitylimits.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.antigravitylimits.data.model.ModelInfo
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.theme.agyPrimaryColor

object ModelSelectorLogic {
    fun partitionModels(
        models: List<ModelInfo>,
        activeModelId: String
    ): Pair<ModelInfo?, List<ModelInfo>> {
        val trimmedActiveId = activeModelId.trim()
        val activeModel = if (trimmedActiveId.isNotEmpty()) {
            models.firstOrNull { it.id.equals(trimmedActiveId, ignoreCase = true) }
                ?: ModelInfo(
                    id = trimmedActiveId,
                    displayName = trimmedActiveId,
                    isAvailable = false
                )
        } else {
            models.firstOrNull { it.isSelected }
        }
        val standbyModels = if (activeModel != null) {
            models.filterNot { it.id.equals(activeModel.id, ignoreCase = true) }
        } else {
            models
        }
        return Pair(activeModel, standbyModels)
    }

    fun standbyContentDescription(isExpanded: Boolean, standbyCount: Int): String {
        return if (isExpanded) {
            "Collapse standby models ($standbyCount models)"
        } else {
            "Expand standby models ($standbyCount models)"
        }
    }

    fun modelContentDescription(model: ModelInfo, isActive: Boolean): String {
        val statusText = when {
            isActive -> "Default model"
            !model.isAvailable -> "Unavailable"
            else -> "Standby"
        }
        return "${model.displayName}, $statusText"
    }
}

@Composable
fun ModelSelectorCard(
    models: List<ModelInfo>,
    activeModelId: String,
    isExpanded: Boolean = false,
    onToggleExpanded: () -> Unit = {},
    modifier: Modifier = Modifier,
    onSelectModel: ((String) -> Unit)? = null
) {
    val (activeModel, standbyModels) = ModelSelectorLogic.partitionModels(models, activeModelId)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { heading() },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Language Server Default",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                    Text(
                        text = "Language server default override · Read-only",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            fontSize = 11.sp
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (models.isNotEmpty()) "${models.size} tracked" else "0 tracked",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Current Chat Model Row (Unavailable truthful upstream reporting)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.25f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Current Chat Model",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Text(
                        text = "Unavailable (session-scoped)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            fontSize = 10.5.sp
                        )
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Unavailable",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Server Default Model Row
            if (activeModel != null) {
                ModelRowItem(
                    model = activeModel,
                    isActive = true
                )
            } else {
                val fallbackModel = ModelInfo(
                    id = if (activeModelId.isNotBlank()) activeModelId else "--",
                    displayName = if (activeModelId.isNotBlank()) activeModelId else "--",
                    isAvailable = false
                )
                ModelRowItem(
                    model = fallbackModel,
                    isActive = false
                )
            }

            // Standby Models Dropdown Header & Expandable List
            if (standbyModels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                        .clickable(onClick = onToggleExpanded)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics {
                            contentDescription = ModelSelectorLogic.standbyContentDescription(isExpanded, standbyModels.size)
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Standby models",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "${standbyModels.size}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }

                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        standbyModels.forEach { model ->
                            ModelRowItem(
                                model = model,
                                isActive = false
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ModelRowItem(
    model: ModelInfo,
    isActive: Boolean
) {
    val availableColor = agyPrimaryColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.3f)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics {
                contentDescription = ModelSelectorLogic.modelContentDescription(model, isActive)
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Status indicator dot
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isActive -> MaterialTheme.colorScheme.primary
                        model.isAvailable -> availableColor.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                    }
                )
        )
        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                )
                if (model.speedBadge.isNotBlank() && !model.displayName.contains("—") && !model.displayName.contains(model.speedBadge)) {
                    Spacer(modifier = Modifier.width(8.dp))
                    BadgePill(text = model.speedBadge)
                }
                if (model.tierBadge.isNotBlank() && model.tierBadge != "Standard" && !model.displayName.contains("—") && !model.displayName.contains(model.tierBadge)) {
                    Spacer(modifier = Modifier.width(4.dp))
                    BadgePill(text = model.tierBadge, isSecondary = true)
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when (model.category) {
                    QuotaCategory.GEMINI -> "Gemini Quota Pool"
                    QuotaCategory.CLAUDE_GPT -> "Claude Quota Pool"
                    QuotaCategory.CUSTOM -> "Custom Quota Pool"
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    fontSize = 11.sp
                )
            )
        }

        if (isActive) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "Default",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                )
            }
        } else if (!model.isAvailable) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Unavailable",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp
                    )
                )
            }
        } else {
            Text(
                text = "Standby",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
            )
        }
    }
}

@Composable
fun BadgePill(text: String, isSecondary: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (isSecondary) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isSecondary) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
    }
}

