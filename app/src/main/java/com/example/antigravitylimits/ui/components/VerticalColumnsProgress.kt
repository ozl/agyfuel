package com.example.antigravitylimits.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.antigravitylimits.theme.agyPrimaryColor
import com.example.antigravitylimits.theme.agyTrackColor

@Composable
fun VerticalColumnsProgress(
    percent: Int?,
    modifier: Modifier = Modifier,
    width: Dp = 54.dp,
    height: Dp = 26.dp,
    columnCount: Int = 7,
    columnColor: Color = agyPrimaryColor(),
    trackColor: Color = agyTrackColor(),
    cornerRadiusDp: Dp = 2.dp,
    spacingDp: Dp = 2.dp
) {
    val targetPercent = (percent ?: 0).coerceIn(0, 100).toFloat()
    val animatedPercent by animateFloatAsState(
        targetValue = targetPercent,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "columns_anim"
    )

    Box(
        modifier = modifier.size(width = width, height = height),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = width, height = height)) {
            val totalSpacingPx = (columnCount - 1) * spacingDp.toPx()
            val colWidthPx = (size.width - totalSpacingPx) / columnCount.toFloat()
            val cornerRadiusPx = cornerRadiusDp.toPx()
            val totalHeight = size.height
            val activePct = animatedPercent / 100f
            val activeHeight = totalHeight * activePct

            for (i in 0 until columnCount) {
                val leftX = i * (colWidthPx + spacingDp.toPx())

                // Draw background track column
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(leftX, 0f),
                    size = Size(colWidthPx, totalHeight),
                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                )

                // Draw active filled column from baseline upward
                if (percent != null && percent > 0 && activeHeight > 1f) {
                    val topY = totalHeight - activeHeight
                    drawRoundRect(
                        color = columnColor,
                        topLeft = Offset(leftX, topY),
                        size = Size(colWidthPx, activeHeight),
                        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                    )
                }
            }
        }
    }
}
