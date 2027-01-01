package com.example.lcsc_android_erp.feature.inventory

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.example.lcsc_android_erp.R
import com.example.lcsc_android_erp.core.printer.PrintSettings
import com.example.lcsc_android_erp.core.printer.PrintTypeface
import com.example.lcsc_android_erp.domain.model.StockLocationCell
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LocationLabelExporter {
    private const val PIXELS_PER_MM = 24

    suspend fun createPreviewBitmap(
        context: Context,
        cell: StockLocationCell,
        inventoryCount: Int,
        labelWidthMm: Int = PrintSettings.DEFAULT_LABEL_WIDTH_MM,
        labelHeightMm: Int = PrintSettings.DEFAULT_LABEL_HEIGHT_MM
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        runCatching {
            createLabelBitmap(
                context = context,
                cell = cell,
                inventoryCount = inventoryCount,
                labelWidthMm = labelWidthMm,
                labelHeightMm = labelHeightMm
            )
        }
    }

    suspend fun saveBitmapToGallery(
        context: Context,
        locationCode: String,
        bitmap: Bitmap
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = buildFileName(locationCode)
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LCSC ERP")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: error("无法创建相册文件。")

            resolver.openOutputStream(uri)?.use { outputStream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)) {
                    "标签写入失败。"
                }
            } ?: error("无法打开相册输出流。")

            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null
            )
            fileName
        }
    }

    private fun buildFileName(locationCode: String): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "location_label_${locationCode.trim()}_$timestamp.png"
    }

    /**
     * A2 Thermal Label Layout matching MaterialQrCodeExporter:
     * - Top full-width inverted black banner with location name + type pill
     * - Lower 50/50 split: high-contrast location code block (left) + item count & quantity (right)
     */
    private fun createLabelBitmap(
        context: Context,
        cell: StockLocationCell,
        inventoryCount: Int,
        labelWidthMm: Int,
        labelHeightMm: Int
    ): Bitmap {
        val safeWidthMm = labelWidthMm.coerceIn(
            PrintSettings.MIN_LABEL_WIDTH_MM,
            PrintSettings.MAX_LABEL_WIDTH_MM
        )
        val safeHeightMm = labelHeightMm.coerceIn(
            PrintSettings.MIN_LABEL_HEIGHT_MM,
            PrintSettings.MAX_LABEL_HEIGHT_MM
        )
        val width = safeWidthMm * PIXELS_PER_MM
        val height = safeHeightMm * PIXELS_PER_MM
        val scale = min(width / 960f, height / 720f).coerceIn(0.48f, 1.35f)
        val isCompactHeight = safeHeightMm <= 20

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val pad = (if (isCompactHeight) 20f else 24f) * scale
        val bannerHeight = (if (isCompactHeight) 136f else 132f) * scale
        val bannerRadius = 16f * scale
        val bannerLeft = pad
        val bannerTop = pad
        val bannerRight = width - pad
        val bannerBottom = bannerTop + bannerHeight
        val bannerWidth = bannerRight - bannerLeft

        val blackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val whiteFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val codeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = (8f * scale).coerceAtLeast(4f)
        }

        // 1. Top inverted black banner
        canvas.drawRoundRect(
            RectF(bannerLeft, bannerTop, bannerRight, bannerBottom),
            bannerRadius,
            bannerRadius,
            blackFillPaint
        )

        val typeLabel = context.getString(R.string.inventory_location_label_type)
        val titleText = cell.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: typeLabel
        val codeText = cell.code.trim().ifBlank { "-" }
        val bannerInnerPad = 18f * scale
        var titleMaxRight = bannerRight - bannerInnerPad

        if (!titleText.equals(typeLabel, ignoreCase = true)) {
            val pillVerticalPad = 14f * scale
            val pillHeight = (bannerHeight - pillVerticalPad * 2f).coerceAtLeast(1f)
            val pillHorizontalPad = 18f * scale
            val maxPillWidth = bannerWidth * 0.40f
            val pillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = PrintTypeface.bold
            }
            pillPaint.textSize = fitSingleLineTextSize(
                paint = pillPaint,
                text = typeLabel,
                maxWidth = (maxPillWidth - pillHorizontalPad * 2f).coerceAtLeast(1f),
                maxHeight = pillHeight * 0.80f,
                minSize = 26f * scale,
                maxSize = 48f * scale
            )
            val pillWidth = min(maxPillWidth, pillPaint.measureText(typeLabel) + pillHorizontalPad * 2f)
            val pillRight = bannerRight - bannerInnerPad
            val pillLeft = pillRight - pillWidth
            val pillTop = bannerTop + pillVerticalPad
            val pillBottom = pillTop + pillHeight

            canvas.drawRoundRect(
                RectF(pillLeft, pillTop, pillRight, pillBottom),
                10f * scale,
                10f * scale,
                whiteFillPaint
            )
            val ellipsizedPill = TextUtils.ellipsize(
                typeLabel,
                pillPaint,
                (pillWidth - pillHorizontalPad * 2f).coerceAtLeast(1f),
                TextUtils.TruncateAt.END
            ).toString()
            val pillTextX = pillLeft + (pillWidth - pillPaint.measureText(ellipsizedPill)) / 2f
            val pillBaseline = pillTop + pillHeight / 2f - (pillPaint.descent() + pillPaint.ascent()) / 2f
            canvas.drawText(ellipsizedPill, pillTextX, pillBaseline, pillPaint)

            titleMaxRight = pillLeft - 14f * scale
        }

        val headerTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = PrintTypeface.bold
        }
        val titleMaxWidth = (titleMaxRight - (bannerLeft + bannerInnerPad)).coerceAtLeast(1f)
        headerTitlePaint.textSize = fitSingleLineTextSize(
            paint = headerTitlePaint,
            text = titleText,
            maxWidth = titleMaxWidth,
            maxHeight = bannerHeight * 0.72f,
            minSize = 30f * scale,
            maxSize = (if (isCompactHeight) 62f else 68f) * scale
        )
        val ellipsizedHeader = TextUtils.ellipsize(
            titleText,
            headerTitlePaint,
            titleMaxWidth,
            TextUtils.TruncateAt.END
        ).toString()
        val headerBaseline = bannerTop + bannerHeight / 2f -
            (headerTitlePaint.descent() + headerTitlePaint.ascent()) / 2f
        canvas.drawText(ellipsizedHeader, bannerLeft + bannerInnerPad, headerBaseline, headerTitlePaint)

        // 2. Lower 50/50 split: bold framed Location Code (left) + count/quantity (right)
        val bodyGap = (if (isCompactHeight) 14f else 18f) * scale
        val bodyTop = bannerBottom + bodyGap
        val bodyBottom = height - pad
        val bodyHeight = (bodyBottom - bodyTop).coerceAtLeast(1f)
        val innerWidth = width - pad * 2f
        val isHorizontal = width >= height * 1.05f

        val badgeLeft: Float
        val badgeTop: Float
        val badgeSize: Float
        val textLeft: Float
        val textAreaTop: Float
        val textAreaHeight: Float
        val textWidth: Int

        if (isHorizontal) {
            val sectionGap = 24f * scale
            badgeSize = min(bodyHeight, (innerWidth - sectionGap) * 0.50f).coerceAtLeast(1f)
            badgeLeft = pad
            badgeTop = bodyTop + (bodyHeight - badgeSize) / 2f
            textLeft = badgeLeft + badgeSize + sectionGap
            textAreaTop = bodyTop
            textAreaHeight = bodyHeight
            textWidth = (width - pad - textLeft).toInt().coerceAtLeast(1)
        } else {
            val sectionGap = 16f * scale
            badgeSize = min(innerWidth * 0.72f, bodyHeight * 0.54f).coerceAtLeast(1f)
            badgeLeft = pad + (innerWidth - badgeSize) / 2f
            badgeTop = bodyTop
            textLeft = pad
            textAreaTop = badgeTop + badgeSize + sectionGap
            textAreaHeight = (bodyBottom - textAreaTop).coerceAtLeast(1f)
            textWidth = innerWidth.toInt().coerceAtLeast(1)
        }

        val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeSize, badgeTop + badgeSize)
        canvas.drawRoundRect(badgeRect, 20f * scale, 20f * scale, codeBorderPaint)

        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = PrintTypeface.bold
        }
        val codeInset = 24f * scale
        codePaint.textSize = fitSingleLineTextSize(
            paint = codePaint,
            text = codeText,
            maxWidth = (badgeSize - codeInset * 2f).coerceAtLeast(1f),
            maxHeight = (badgeSize - codeInset * 2f).coerceAtLeast(1f),
            minSize = 48f * scale,
            maxSize = 360f * scale
        )
        val codeBaseline = badgeTop + badgeSize / 2f - (codePaint.descent() + codePaint.ascent()) / 2f
        canvas.drawText(codeText, badgeLeft + badgeSize / 2f, codeBaseline, codePaint)

        val countLine = context.getString(R.string.inventory_location_label_count, inventoryCount)
        val quantityLine = context.getString(
            R.string.inventory_location_label_quantity,
            displayQuantityText(context, cell.totalQuantity)
        )

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = PrintTypeface.bold
        }
        val lineGap = 16f * scale
        val maxBodySize = (if (isCompactHeight) 54f else 68f) * scale
        val minBodySize = (if (isCompactHeight) 34f else 40f) * scale
        var chosenSize = maxBodySize
        var countLayout = buildTextLayout(countLine, bodyPaint.apply { textSize = chosenSize }, textWidth, maxLines = 2)
        var quantityLayout = buildTextLayout(quantityLine, bodyPaint, textWidth, maxLines = 2)
        while (
            (countLayout.height + lineGap + quantityLayout.height > textAreaHeight ||
                countLayout.getEllipsisCount(countLayout.lineCount - 1) > 0 ||
                quantityLayout.getEllipsisCount(quantityLayout.lineCount - 1) > 0) &&
            chosenSize > minBodySize
        ) {
            chosenSize = (chosenSize - 2f * scale).coerceAtLeast(minBodySize)
            bodyPaint.textSize = chosenSize
            countLayout = buildTextLayout(countLine, bodyPaint, textWidth, maxLines = 2)
            quantityLayout = buildTextLayout(quantityLine, bodyPaint, textWidth, maxLines = 2)
        }
        val totalTextHeight = countLayout.height + lineGap + quantityLayout.height
        var currentY = textAreaTop + ((textAreaHeight - totalTextHeight) / 2f).coerceAtLeast(0f)

        drawLayout(canvas, countLayout, textLeft, currentY)
        currentY += countLayout.height + lineGap
        drawLayout(canvas, quantityLayout, textLeft, currentY)

        return bitmap
    }

    private fun displayQuantityText(context: Context, quantity: Int): String {
        return if (quantity == 0) {
            context.getString(R.string.inventory_unknown_quantity)
        } else {
            quantity.toString()
        }
    }

    private fun buildTextLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.06f)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun drawLayout(
        canvas: Canvas,
        layout: StaticLayout,
        x: Float,
        y: Float
    ) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun fitSingleLineTextSize(
        paint: TextPaint,
        text: String,
        maxWidth: Float,
        maxHeight: Float,
        minSize: Float,
        maxSize: Float
    ): Float {
        if (text.isBlank()) {
            return minSize
        }

        var low = minSize
        var high = maxSize.coerceAtLeast(minSize)
        var best = minSize
        repeat(24) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val measuredWidth = paint.measureText(text)
            val measuredHeight = paint.fontMetrics.let { it.descent - it.ascent }
            if (measuredWidth <= maxWidth && measuredHeight <= maxHeight) {
                best = mid
                low = mid
            } else {
                high = mid
            }
        }
        return best
    }
}
