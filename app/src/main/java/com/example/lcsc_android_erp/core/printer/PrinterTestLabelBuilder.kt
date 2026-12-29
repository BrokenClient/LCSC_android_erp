package com.example.lcsc_android_erp.core.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import kotlin.math.min

object PrinterTestLabelBuilder {
    private const val PIXELS_PER_MM = 24

    fun createTestBitmap(
        printerLabel: String,
        settings: PrintSettings,
        densityLabel: String,
        paperTypeLabel: String,
    ): Bitmap {
        val normalized = settings.normalized()
        val width = (normalized.labelWidthMm * PIXELS_PER_MM).coerceAtLeast(360)
        val height = (normalized.labelHeightMm * PIXELS_PER_MM).coerceAtLeast(240)
        val scale = min(width / 1200f, height / 720f).coerceIn(0.45f, 1.3f)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val inset = 20f * scale
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = (6f * scale).coerceAtLeast(3f)
        }
        canvas.drawRoundRect(
            RectF(inset, inset, width - inset, height - inset),
            18f * scale,
            18f * scale,
            borderPaint,
        )

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 72f * scale
            typeface = PrintTypeface.bold
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 48f * scale
            typeface = PrintTypeface.regular
        }
        val fillPaint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }

        val left = inset + 28f * scale
        var y = inset + 32f * scale - titlePaint.ascent()
        canvas.drawText(printerLabel, left, y, titlePaint)

        y += 66f * scale
        canvas.drawText(
            "${normalized.labelWidthMm}x${normalized.labelHeightMm} mm  |  $densityLabel",
            left,
            y,
            bodyPaint,
        )

        y += 62f * scale
        canvas.drawText(
            "$paperTypeLabel  |  LZO: ${if (normalized.useLzoCompression) "ON" else "OFF"}",
            left,
            y,
            bodyPaint,
        )

        val barTop = (y + 34f * scale).coerceAtMost(height - inset - 80f * scale)
        val barBottom = height - inset - 28f * scale
        if (barBottom > barTop + 20f * scale) {
            val patternWidths = intArrayOf(6, 3, 9, 3, 4, 6, 3, 10, 4, 3, 8, 5, 4, 7, 3, 6)
            var barX = left
            val maxBarX = width - inset - 28f * scale
            var index = 0
            while (barX < maxBarX) {
                val barW = patternWidths[index % patternWidths.size] * 4f * scale
                if (index % 2 == 0) {
                    canvas.drawRect(
                        barX,
                        barTop,
                        min(barX + barW, maxBarX),
                        barBottom,
                        fillPaint,
                    )
                }
                barX += barW
                index++
            }
        }

        return bitmap
    }
}
