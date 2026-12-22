package com.example.antigravitylimits.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.annotation.ColorInt

data class ColumnBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

object ColumnLayoutCalculator {

    fun clampPercent(percent: Int?): Float {
        return (percent ?: 0).coerceIn(0, 100) / 100f
    }

    fun calculateBaselineY(heightPx: Int): Float {
        return heightPx.toFloat() - 2f
    }

    fun calculateTopY(): Float {
        return 2f
    }

    fun calculateFullHeight(heightPx: Int): Float {
        return calculateBaselineY(heightPx) - calculateTopY()
    }

    fun calculateColumnWidth(widthPx: Int, columnCount: Int, spacing: Float = 5f): Float {
        val totalSpacing = (columnCount - 1) * spacing
        return (widthPx.toFloat() - totalSpacing) / columnCount.toFloat()
    }

    fun calculateTrackBounds(
        colIndex: Int,
        widthPx: Int,
        heightPx: Int,
        columnCount: Int = 7,
        spacing: Float = 5f
    ): ColumnBounds {
        val colWidth = calculateColumnWidth(widthPx, columnCount, spacing)
        val leftX = colIndex * (colWidth + spacing)
        val rightX = leftX + colWidth
        val topY = calculateTopY()
        val bottomY = calculateBaselineY(heightPx)
        return ColumnBounds(leftX, topY, rightX, bottomY)
    }

    fun calculateFilledTopY(
        heightPx: Int,
        percent: Int?
    ): Float {
        val bottomY = calculateBaselineY(heightPx)
        val fullHeight = calculateFullHeight(heightPx)
        val pct = clampPercent(percent)
        val activeHeight = fullHeight * pct
        return bottomY - activeHeight
    }

    fun getColumnColors(isDark: Boolean, isWeekly: Boolean): Pair<Int, Int> {
        val progress = if (isWeekly) {
            if (isDark) 0xFF00E5FF.toInt() else 0xFF0284C7.toInt()
        } else {
            if (isDark) 0xFF00FF66.toInt() else 0xFF059669.toInt()
        }
        val track = if (isWeekly) {
            if (isDark) 0x3300E5FF.toInt() else 0x260284C7.toInt()
        } else {
            if (isDark) 0x3300FF66.toInt() else 0x26059669.toInt()
        }
        return Pair(progress, track)
    }
}

object RingBitmapGenerator {

    fun generateRingBitmap(
        percent: Int?,
        sizePx: Int = 180,
        strokeWidthPx: Float = 16f,
        @ColorInt progressColor: Int = 0xFF4CAF50.toInt(),
        @ColorInt trackColor: Int = 0x334CAF50.toInt(),
        showSecondary: Boolean = false,
        secondaryPercent: Int? = null,
        @ColorInt secondaryColor: Int = 0xFF81C784.toInt()
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = trackColor
            strokeCap = Paint.Cap.ROUND
        }

        val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = progressColor
            strokeCap = Paint.Cap.ROUND
        }

        val padding = strokeWidthPx / 2f + 4f
        val rect = RectF(padding, padding, sizePx - padding, sizePx - padding)

        // Draw track
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)

        // Draw primary progress if available
        if (percent != null) {
            val sweepAngle = (percent.coerceIn(0, 100) / 100f) * 360f
            canvas.drawArc(rect, -90f, sweepAngle, false, progressPaint)
        }

        if (showSecondary) {
            val innerPadding = padding + strokeWidthPx + 6f
            val innerRect = RectF(innerPadding, innerPadding, sizePx - innerPadding, sizePx - innerPadding)

            val innerTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeWidthPx * 0.75f
                color = trackColor
                strokeCap = Paint.Cap.ROUND
            }
            val innerProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeWidthPx * 0.75f
                color = secondaryColor
                strokeCap = Paint.Cap.ROUND
            }

            canvas.drawArc(innerRect, 0f, 360f, false, innerTrackPaint)
            if (secondaryPercent != null) {
                val innerSweep = (secondaryPercent.coerceIn(0, 100) / 100f) * 360f
                canvas.drawArc(innerRect, -90f, innerSweep, false, innerProgressPaint)
            }
        }

        return bitmap
    }

    fun generateBarBitmap(
        percent: Int?,
        widthPx: Int = 180,
        heightPx: Int = 180,
        @ColorInt progressColor: Int = 0xFF00E676.toInt(),
        @ColorInt trackColor: Int = 0x3300E676.toInt(),
        showSecondary: Boolean = false,
        secondaryPercent: Int? = null,
        @ColorInt secondaryColor: Int = 0xFF00E5FF.toInt()
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = trackColor
        }

        val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = progressColor
        }

        val secondaryProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = secondaryColor
        }

        val paddingX = 4f
        val availableWidth = widthPx - 2 * paddingX
        val cornerRadius = 14f

        if (showSecondary) {
            val barHeight = 40f
            val barGap = 20f
            val topY = (heightPx - (2 * barHeight + barGap)) / 2f

            // Top Bar: Primary (5H)
            val topRect = RectF(paddingX, topY, paddingX + availableWidth, topY + barHeight)
            canvas.drawRoundRect(topRect, cornerRadius, cornerRadius, trackPaint)
            if (percent != null && percent > 0) {
                val fillWidth = (availableWidth * (percent.coerceIn(0, 100) / 100f)).coerceAtLeast(barHeight)
                val fillRect = RectF(paddingX, topY, paddingX + fillWidth, topY + barHeight)
                canvas.drawRoundRect(fillRect, cornerRadius, cornerRadius, progressPaint)
            }

            // Bottom Bar: Secondary (Weekly)
            val bottomY = topY + barHeight + barGap
            val bottomRect = RectF(paddingX, bottomY, paddingX + availableWidth, bottomY + barHeight)
            canvas.drawRoundRect(bottomRect, cornerRadius, cornerRadius, trackPaint)
            if (secondaryPercent != null && secondaryPercent > 0) {
                val fillWidth = (availableWidth * (secondaryPercent.coerceIn(0, 100) / 100f)).coerceAtLeast(barHeight)
                val fillRect = RectF(paddingX, bottomY, paddingX + fillWidth, bottomY + barHeight)
                canvas.drawRoundRect(fillRect, cornerRadius, cornerRadius, secondaryProgressPaint)
            }
        } else {
            val barHeight = 44f
            val topY = (heightPx - barHeight) / 2f
            val rect = RectF(paddingX, topY, paddingX + availableWidth, topY + barHeight)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, trackPaint)
            if (percent != null && percent > 0) {
                val fillWidth = (availableWidth * (percent.coerceIn(0, 100) / 100f)).coerceAtLeast(barHeight)
                val fillRect = RectF(paddingX, topY, paddingX + fillWidth, topY + barHeight)
                canvas.drawRoundRect(fillRect, cornerRadius, cornerRadius, progressPaint)
            }
        }

        return bitmap
    }

    fun generateDonutRingBitmap(
        percent: Int?,
        sizePx: Int = 200,
        strokeWidthPx: Float = 24f,
        @ColorInt progressColor: Int = 0xFF00FF66.toInt(),
        @ColorInt trackColor: Int = 0x3300FF66.toInt(),
        percentText: String? = null,
        @ColorInt textColor: Int = 0xFFFFFFFF.toInt()
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = trackColor
            strokeCap = Paint.Cap.ROUND
        }

        val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = progressColor
            strokeCap = Paint.Cap.ROUND
        }

        val padding = strokeWidthPx / 2f + 4f
        val rect = RectF(padding, padding, sizePx - padding, sizePx - padding)

        // Draw background track ring
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)

        // Draw progress arc
        if (percent != null && percent > 0) {
            val sweepAngle = (percent.coerceIn(0, 100) / 100f) * 360f
            canvas.drawArc(rect, -90f, sweepAngle, false, progressPaint)
        }

        // Draw centered percent text
        val text = percentText ?: if (percent != null) "$percent%" else "--"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = sizePx * 0.27f
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        val fontMetrics = textPaint.fontMetrics
        val baseline = (sizePx / 2f) - (fontMetrics.descent + fontMetrics.ascent) / 2f
        canvas.drawText(text, sizePx / 2f, baseline, textPaint)

        return bitmap
    }

    fun generateVerticalColumnsBitmap(
        percent: Int?,
        widthPx: Int = 280,
        heightPx: Int = 80,
        @ColorInt columnColor: Int = 0xFF00FF66.toInt(),
        @ColorInt trackColor: Int = 0x3300FF66.toInt(),
        columnCount: Int = 7,
        cornerRadius: Float = 4f
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = trackColor
        }

        val columnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = columnColor
        }

        val bottomY = ColumnLayoutCalculator.calculateBaselineY(heightPx)
        val topY = ColumnLayoutCalculator.calculateTopY()
        val fullHeight = ColumnLayoutCalculator.calculateFullHeight(heightPx)
        val spacing = 5f
        val colWidth = ColumnLayoutCalculator.calculateColumnWidth(widthPx, columnCount, spacing)
        val pct = ColumnLayoutCalculator.clampPercent(percent)

        for (i in 0 until columnCount) {
            val bounds = ColumnLayoutCalculator.calculateTrackBounds(i, widthPx, heightPx, columnCount, spacing)

            // Track background column (empty column in muted track color)
            val trackRect = RectF(bounds.left, bounds.top, bounds.right, bounds.bottom)
            canvas.drawRoundRect(trackRect, cornerRadius, cornerRadius, trackPaint)

            // Active filled column growing upward from shared baseline
            if (percent != null && percent > 0) {
                val filledTop = ColumnLayoutCalculator.calculateFilledTopY(heightPx, percent)
                if (bottomY - filledTop > 1f) {
                    val activeRect = RectF(bounds.left, filledTop, bounds.right, bounds.bottom)
                    canvas.drawRoundRect(activeRect, cornerRadius, cornerRadius, columnPaint)
                }
            }
        }

        return bitmap
    }
}

