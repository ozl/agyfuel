package com.example.antigravitylimits.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import com.example.antigravitylimits.theme.agyPrimaryColor
import com.example.antigravitylimits.theme.agySecondaryColor
import com.example.antigravitylimits.theme.agyTrackColor

@Composable
fun QuotaRing(
    remainingPercent: Int?,
    modifier: Modifier = Modifier,
    size: Dp = 90.dp,
    strokeWidth: Dp = 8.dp,
    primaryColor: Color = agyPrimaryColor(),
    trackColor: Color = agyTrackColor(),
    showSecondary: Boolean = false,
    secondaryPercent: Int? = null,
    secondaryColor: Color = agySecondaryColor(),
    showText: Boolean = false
) {
    val targetVal = (remainingPercent ?: 0).toFloat()
    val animatedPercent by animateFloatAsState(
        targetValue = targetVal,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "quota_ring_anim"
    )

    val targetSecVal = (secondaryPercent ?: 0).toFloat()
    val animatedSecondary by animateFloatAsState(
        targetValue = targetSecVal,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "secondary_ring_anim"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()

            // Outer Track
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Outer Progress
            if (remainingPercent != null) {
                val outerSweep = (animatedPercent.coerceIn(0f, 100f) / 100f) * 360f
                drawArc(
                    color = primaryColor,
                    startAngle = -90f,
                    sweepAngle = outerSweep,
                    useCenter = false,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }

            // Optional Inner Ring for Weekly
            if (showSecondary) {
                val innerStrokePx = strokePx * 0.75f
                val innerInset = strokePx + 4.dp.toPx()
                val innerSize = this.size.width - (innerInset * 2)

                drawArc(
                    color = secondaryColor.copy(alpha = 0.2f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(innerInset, innerInset),
                    size = androidx.compose.ui.geometry.Size(innerSize, innerSize),
                    style = Stroke(width = innerStrokePx, cap = StrokeCap.Round)
                )

                if (secondaryPercent != null) {
                    val innerSweep = (animatedSecondary.coerceIn(0f, 100f) / 100f) * 360f
                    drawArc(
                        color = secondaryColor,
                        startAngle = -90f,
                        sweepAngle = innerSweep,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(innerInset, innerInset),
                        size = androidx.compose.ui.geometry.Size(innerSize, innerSize),
                        style = Stroke(width = innerStrokePx, cap = StrokeCap.Round)
                    )
                }
            }
        }

        if (showText) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (remainingPercent != null) "$remainingPercent%" else "--",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                )
            }
        }
    }
}
