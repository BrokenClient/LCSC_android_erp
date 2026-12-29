package com.example.lcsc_android_erp.feature.inbound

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
import com.example.lcsc_android_erp.core.printer.PrintSettings
import com.example.lcsc_android_erp.core.printer.PrintTypeface
import com.example.lcsc_android_erp.domain.model.ComponentDetail
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MaterialQrCodeExporter {
    private const val PIXELS_PER_MM = 24

    suspend fun createPreviewBitmap(
        context: Context,
        component: ComponentDetail,
        labelWidthMm: Int = PrintSettings.DEFAULT_LABEL_WIDTH_MM,
        labelHeightMm: Int = PrintSettings.DEFAULT_LABEL_HEIGHT_MM
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = "{on:,pc:${component.partNumber.trim()},pm:,qty:,mc:,cc:,pdi:,hp:}"
            createLabelBitmap(
                component = component,
                qrBitmap = createQrBitmap(payload, size = 720),
                labelWidthMm = labelWidthMm,
                labelHeightMm = labelHeightMm
            )
        }
    }

    suspend fun saveBitmapToGallery(
        context: Context,
        partNumber: String,
        bitmap: Bitmap
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = buildFileName(partNumber)
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/LCSC ERP"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: error("无法创建相册文件。")

            resolver.openOutputStream(uri)?.use { outputStream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)) {
                    "二维码写入失败。"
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

    suspend fun saveToGallery(
        context: Context,
        component: ComponentDetail
    ): Result<String> = withContext(Dispatchers.IO) {
        createPreviewBitmap(context, component).fold(
            onSuccess = { bitmap -> saveBitmapToGallery(context, component.partNumber, bitmap) },
            onFailure = { Result.failure(it) }
        )
    }

    private fun buildFileName(partNumber: String): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "material_qr_${partNumber.trim()}_$timestamp.png"
    }

    /**
     * A2 Thermal Label Layout:
     * - Top full-width inverted black banner emphasizing component category (left) + package pill (right)
     * - Lower 50/50 split: compact high-contrast QR code (left, MARGIN=1) + model & merged params/LCSC part number (right)
     */
    private fun createLabelBitmap(
        component: ComponentDetail,
        qrBitmap: Bitmap,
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
        val qrPaint = Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
        }

        // 1. Top inverted black banner (Category + Package)
        canvas.drawRoundRect(
            RectF(bannerLeft, bannerTop, bannerRight, bannerBottom),
            bannerRadius,
            bannerRadius,
            blackFillPaint
        )

        val modelText = component.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: component.mpn?.trim()?.takeIf { it.isNotEmpty() }
            ?: component.partNumber.trim()
        val headerInfo = resolveHeaderInfo(component, modelText)
        val headerText = headerInfo.headerText
        val packageText = component.packageName?.trim()?.takeIf { it.isNotEmpty() }

        val bannerInnerPad = 18f * scale
        var titleMaxRight = bannerRight - bannerInnerPad

        if (packageText != null) {
            val pillVerticalPad = 14f * scale
            val pillHeight = (bannerHeight - pillVerticalPad * 2f).coerceAtLeast(1f)
            val pillHorizontalPad = 18f * scale
            val maxPillWidth = bannerWidth * 0.44f
            val pkgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = PrintTypeface.bold
            }
            pkgPaint.textSize = fitSingleLineTextSize(
                paint = pkgPaint,
                text = packageText,
                maxWidth = (maxPillWidth - pillHorizontalPad * 2f).coerceAtLeast(1f),
                maxHeight = pillHeight * 0.82f,
                minSize = 28f * scale,
                maxSize = (if (isCompactHeight) 52f else 56f) * scale
            )
            val measuredPkg = pkgPaint.measureText(packageText)
            val pillWidth = min(maxPillWidth, measuredPkg + pillHorizontalPad * 2f)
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

            val ellipsizedPkg = TextUtils.ellipsize(
                packageText,
                pkgPaint,
                (pillWidth - pillHorizontalPad * 2f).coerceAtLeast(1f),
                TextUtils.TruncateAt.END
            ).toString()
            val pkgWidthActual = pkgPaint.measureText(ellipsizedPkg)
            val pkgX = pillLeft + (pillWidth - pkgWidthActual) / 2f
            val pkgBaseline = pillTop + pillHeight / 2f - (pkgPaint.descent() + pkgPaint.ascent()) / 2f
            canvas.drawText(ellipsizedPkg, pkgX, pkgBaseline, pkgPaint)

            titleMaxRight = pillLeft - 14f * scale
        }

        val headerTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = PrintTypeface.bold
        }
        val titleMaxWidth = (titleMaxRight - (bannerLeft + bannerInnerPad)).coerceAtLeast(1f)
        headerTitlePaint.textSize = fitSingleLineTextSize(
            paint = headerTitlePaint,
            text = headerText,
            maxWidth = titleMaxWidth,
            maxHeight = bannerHeight * 0.72f,
            minSize = 30f * scale,
            maxSize = (if (isCompactHeight) 62f else 68f) * scale
        )
        val ellipsizedHeader = TextUtils.ellipsize(
            headerText,
            headerTitlePaint,
            titleMaxWidth,
            TextUtils.TruncateAt.END
        ).toString()
        val headerBaseline = bannerTop + bannerHeight / 2f -
            (headerTitlePaint.descent() + headerTitlePaint.ascent()) / 2f
        canvas.drawText(ellipsizedHeader, bannerLeft + bannerInnerPad, headerBaseline, headerTitlePaint)

        // 2. Lower body: 50/50 split on landscape labels, vertical stack on tall labels
        val bodyGap = (if (isCompactHeight) 14f else 18f) * scale
        val bodyTop = bannerBottom + bodyGap
        val bodyBottom = height - pad
        val bodyHeight = (bodyBottom - bodyTop).coerceAtLeast(1f)
        val innerWidth = width - pad * 2f
        val isHorizontal = width >= height * 1.05f

        val qrLeft: Float
        val qrTop: Float
        val qrSize: Float
        val textLeft: Float
        val textAreaTop: Float
        val textAreaHeight: Float
        val textWidth: Int

        if (isHorizontal) {
            val sectionGap = 16f * scale
            qrSize = min(bodyHeight, (innerWidth - sectionGap) * 0.50f).coerceAtLeast(1f)
            qrLeft = pad
            qrTop = bodyTop + (bodyHeight - qrSize) / 2f
            textLeft = qrLeft + qrSize + sectionGap
            textAreaTop = bodyTop
            textAreaHeight = bodyHeight
            textWidth = (width - pad - textLeft).toInt().coerceAtLeast(1)
        } else {
            val sectionGap = 14f * scale
            qrSize = min(innerWidth * 0.72f, bodyHeight * 0.54f).coerceAtLeast(1f)
            qrLeft = pad + (innerWidth - qrSize) / 2f
            qrTop = bodyTop
            textLeft = pad
            textAreaTop = qrTop + qrSize + sectionGap
            textAreaHeight = (bodyBottom - textAreaTop).coerceAtLeast(1f)
            textWidth = innerWidth.toInt().coerceAtLeast(1)
        }

        canvas.drawBitmap(
            qrBitmap,
            null,
            RectF(qrLeft, qrTop, qrLeft + qrSize, qrTop + qrSize),
            qrPaint
        )

        // 3. Right / bottom text block: bold model + unified brand/params/LCSC part number
        val showModelLine = !modelText.equals(headerText, ignoreCase = true)
        val secondarySummary = exporterSecondarySummary(
            component = component,
            excludedKey = headerInfo.promotedSpecKey
        )
        val mergedDetails = buildList {
            component.brand?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            secondarySummary?.let(::add)
            component.partNumber.trim().takeIf { it.isNotEmpty() }?.let(::add)
        }.distinct().joinToString(" · ")

        val modelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = PrintTypeface.bold
        }
        val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = PrintTypeface.regular
        }

        val modelLayout = if (showModelLine) {
            modelPaint.textSize = fitSingleLineTextSize(
                paint = modelPaint,
                text = modelText,
                maxWidth = textWidth.toFloat(),
                maxHeight = textAreaHeight * 0.34f,
                minSize = (if (isCompactHeight) 36f else 44f) * scale,
                maxSize = (if (isCompactHeight) 56f else 68f) * scale
            )
            buildTextLayout(
                text = modelText,
                paint = modelPaint,
                width = textWidth,
                maxLines = 2
            )
        } else {
            null
        }

        val blockGap = if (modelLayout != null && mergedDetails.isNotBlank()) 10f * scale else 0f
        val remainingForDetails = (textAreaHeight - (modelLayout?.height ?: 0) - blockGap).coerceAtLeast(1f)

        val detailLayout = if (mergedDetails.isNotBlank()) {
            val maxDetailSize = (if (isCompactHeight) 46f else 60f) * scale
            val minDetailSize = (if (isCompactHeight) 28f else 34f) * scale
            var chosenSize = maxDetailSize
            var bestLayout = buildTextLayout(
                text = mergedDetails,
                paint = detailPaint.apply { textSize = chosenSize },
                width = textWidth,
                maxLines = 8
            )
            while (
                (bestLayout.height > remainingForDetails ||
                    bestLayout.getEllipsisCount(bestLayout.lineCount - 1) > 0) &&
                chosenSize > minDetailSize
            ) {
                chosenSize = (chosenSize - 2f * scale).coerceAtLeast(minDetailSize)
                detailPaint.textSize = chosenSize
                bestLayout = buildTextLayout(
                    text = mergedDetails,
                    paint = detailPaint,
                    width = textWidth,
                    maxLines = 8
                )
            }
            bestLayout
        } else {
            null
        }

        val totalTextHeight = (modelLayout?.height ?: 0) + blockGap + (detailLayout?.height ?: 0)
        var currentY = textAreaTop + ((textAreaHeight - totalTextHeight) / 2f).coerceAtLeast(0f)

        modelLayout?.let { layout ->
            drawLayout(canvas, layout, textLeft, currentY)
            currentY += layout.height + blockGap
        }
        detailLayout?.let { layout ->
            drawLayout(canvas, layout, textLeft, currentY)
        }

        return bitmap
    }

    private fun createQrBitmap(content: String, size: Int): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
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
        repeat(20) {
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

    internal data class LabelHeaderInfo(
        val headerText: String,
        val promotedSpecKey: String?
    )

    internal fun resolveHeaderInfo(
        component: ComponentDetail,
        fallbackModel: String = component.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: component.mpn?.trim()?.takeIf { it.isNotEmpty() }
            ?: component.partNumber.trim()
    ): LabelHeaderInfo {
        val category = component.category?.trim()?.takeIf { it.isNotEmpty() }
        val promoted = findPrimarySpec(component.specifications, category)
        val baseTitle = category ?: fallbackModel

        if (promoted == null) {
            return LabelHeaderInfo(headerText = baseTitle, promotedSpecKey = null)
        }
        val (specKey, specValue) = promoted
        val headerText = if (baseTitle.contains(specValue, ignoreCase = true)) {
            baseTitle
        } else {
            "$specValue · $baseTitle"
        }
        return LabelHeaderInfo(headerText = headerText, promotedSpecKey = specKey)
    }

    private fun findPrimarySpec(
        specifications: Map<String, String>,
        category: String?
    ): Pair<String, String>? {
        if (specifications.isEmpty()) return null

        val alwaysPrimaryKeys = listOf(
            "阻值",
            "容值",
            "标称容量",
            "电感值",
            "电感量",
            "感值",
            "标称频率",
            "频率"
        )
        alwaysPrimaryKeys.forEach { key ->
            val value = specifications[key]?.trim()?.takeIf { it.isNotEmpty() }
            if (value != null) return key to value
        }

        val cat = category.orEmpty()
        val categoryKeys = when {
            cat.contains("磁珠", ignoreCase = true) -> listOf("阻抗@频率", "阻抗")
            cat.contains("稳压", ignoreCase = true) ||
                cat.contains("LDO", ignoreCase = true) ||
                cat.contains("DC-DC", ignoreCase = true) -> listOf("输出电压", "稳压值(标称值)", "稳压值")
            cat.contains("保险丝", ignoreCase = true) -> listOf("保持电流", "熔断电流", "额定电流")
            else -> emptyList()
        }
        categoryKeys.forEach { key ->
            val value = specifications[key]?.trim()?.takeIf { it.isNotEmpty() }
            if (value != null) return key to value
        }
        return null
    }

    internal fun exporterSecondarySummary(
        component: ComponentDetail,
        excludedKey: String? = null
    ): String? {
        val preferredKeys = listOf("电阻类型", "阻值", "容值", "精度", "功率")
        return buildList {
            preferredKeys.forEach { key ->
                if (key == excludedKey) return@forEach
                component.specifications[key]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(::add)
            }
            component.specifications
                .filterKeys { it != excludedKey && it !in preferredKeys }
                .toSortedMap()
                .values
                .map(String::trim)
                .filter { it.isNotEmpty() }
                .forEach(::add)
        }.distinct().joinToString(" · ").takeIf { it.isNotBlank() }
    }
}
