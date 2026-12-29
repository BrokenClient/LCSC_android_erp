package com.example.lcsc_android_erp.core.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt

object HmT260LImageEncoder {
    private const val LUMINANCE_THRESHOLD = 180
    private const val LABEL_BOTTOM_MARGIN_DOTS = 8
    private const val UNCOMPRESSED_TX_CHUNK_BYTES = 1024

    data class RasterImage(
        val widthDots: Int,
        val widthBytes: Int,
        val heightDots: Int,
        val monoBytes: ByteArray,
    )

    fun computeTargetDimensions(settings: PrintSettings): Pair<Int, Int> {
        val normalized = settings.normalized()
        val rawWidthDots = min(
            normalized.labelWidthMm * HmT260LProtocol.DOTS_PER_MM,
            HmT260LProtocol.MAX_PRINT_HEAD_WIDTH_DOTS,
        )
        val widthDots = ((rawWidthDots / 8) * 8).coerceIn(8, HmT260LProtocol.MAX_PRINT_HEAD_WIDTH_DOTS)
        val rawHeightDots = normalized.labelHeightMm * HmT260LProtocol.DOTS_PER_MM
        val heightDots = when (normalized.paperType) {
            PrintPaperType.CONTINUOUS -> rawHeightDots.coerceAtLeast(8)
            PrintPaperType.LABEL,
            PrintPaperType.BLACK_MARK -> (rawHeightDots - LABEL_BOTTOM_MARGIN_DOTS).coerceAtLeast(64)
        }
        return widthDots to heightDots
    }

    fun buildBitmapPrintChunks(
        bitmap: Bitmap,
        settings: PrintSettings = PrintSettings(),
    ): List<Q5TxChunk> {
        val normalized = settings.normalized()
        val raster = rasterize(bitmap, normalized)
        return buildRasterPrintChunks(raster, normalized)
    }

    fun buildRasterPrintChunks(
        raster: RasterImage,
        settings: PrintSettings = PrintSettings(),
    ): List<Q5TxChunk> {
        val normalized = settings.normalized()
        return buildList {
            // Apply runtime density and paper type before printing (does not write flash)
            add(
                Q5TxChunk(
                    label = "hm-t260l runtime settings",
                    bytes = HmT260LProtocol.buildSetDensityCommand(normalized.density) +
                        HmT260LProtocol.buildSetPaperTypeCommand(normalized.paperType),
                    delayAfterMs = 40,
                )
            )

            val alignCmd = HmT260LProtocol.buildAlignmentCommand(normalized.alignment)
            val feedCmd = HmT260LProtocol.buildFeedCommand(normalized.paperType)

            repeat(normalized.copies) { copyIndex ->
                add(
                    Q5TxChunk(
                        label = "hm-t260l copy ${copyIndex + 1} align",
                        bytes = alignCmd,
                        delayAfterMs = 10,
                    )
                )

                if (normalized.useLzoCompression) {
                    val slices = HmT260LProtocol.buildLzoRasterSlices(
                        monoData = raster.monoBytes,
                        widthBytes = raster.widthBytes,
                        height = raster.heightDots,
                    )
                    slices.forEachIndexed { sliceIndex, sliceBytes ->
                        add(
                            Q5TxChunk(
                                label = "hm-t260l copy ${copyIndex + 1} lzo slice ${sliceIndex + 1}",
                                bytes = sliceBytes,
                                delayAfterMs = 20,
                            )
                        )
                    }
                } else {
                    val fullCmd = HmT260LProtocol.buildUncompressedRasterCommand(
                        monoData = raster.monoBytes,
                        widthBytes = raster.widthBytes,
                        height = raster.heightDots,
                    )
                    var offset = 0
                    var chunkIndex = 0
                    while (offset < fullCmd.size) {
                        val end = min(offset + UNCOMPRESSED_TX_CHUNK_BYTES, fullCmd.size)
                        add(
                            Q5TxChunk(
                                label = "hm-t260l copy ${copyIndex + 1} raw chunk ${++chunkIndex}",
                                bytes = fullCmd.copyOfRange(offset, end),
                                delayAfterMs = 15,
                            )
                        )
                        offset = end
                    }
                }

                add(
                    Q5TxChunk(
                        label = "hm-t260l copy ${copyIndex + 1} feed",
                        bytes = feedCmd,
                        delayAfterMs = 150,
                    )
                )
            }
        }
    }

    fun packArgbToMonochrome(
        pixels: IntArray,
        widthDots: Int,
        heightDots: Int,
        trimTrailingBlankRows: Boolean = false,
        threshold: Int = LUMINANCE_THRESHOLD,
    ): RasterImage {
        require(widthDots > 0 && widthDots % 8 == 0) { "widthDots must be a positive multiple of 8" }
        require(heightDots > 0) { "heightDots must be positive" }
        require(pixels.size >= widthDots * heightDots) { "pixel buffer too small" }

        val widthBytes = widthDots / 8
        var lastNonBlankRow = -1
        val fullBuffer = ByteArray(widthBytes * heightDots)

        for (y in 0 until heightDots) {
            val rowPixelOffset = y * widthDots
            val rowByteOffset = y * widthBytes
            var rowHasBlack = false
            for (x in 0 until widthDots) {
                val color = pixels[rowPixelOffset + x]
                val alpha = (color ushr 24) and 0xFF
                val red = (color ushr 16) and 0xFF
                val green = (color ushr 8) and 0xFF
                val blue = color and 0xFF
                val luminance = (red * 299 + green * 587 + blue * 114) / 1000
                val isBlack = alpha >= 128 && luminance < threshold
                if (isBlack) {
                    val byteIdx = rowByteOffset + (x ushr 3)
                    fullBuffer[byteIdx] = (fullBuffer[byteIdx].toInt() or (1 shl (7 - (x and 7)))).toByte()
                    rowHasBlack = true
                }
            }
            if (rowHasBlack) {
                lastNonBlankRow = y
            }
        }

        val finalHeight = if (trimTrailingBlankRows && lastNonBlankRow >= 0) {
            (lastNonBlankRow + 1).coerceAtLeast(1)
        } else {
            heightDots
        }

        val trimmed = if (finalHeight == heightDots) {
            fullBuffer
        } else {
            fullBuffer.copyOf(finalHeight * widthBytes)
        }

        return RasterImage(
            widthDots = widthDots,
            widthBytes = widthBytes,
            heightDots = finalHeight,
            monoBytes = trimmed,
        )
    }

    private fun rasterize(source: Bitmap, settings: PrintSettings): RasterImage {
        val (targetWidthDots, targetHeightDots) = computeTargetDimensions(settings)
        val fitted = fitToCanvas(source, targetWidthDots, targetHeightDots)
        return try {
            val pixels = IntArray(targetWidthDots * targetHeightDots)
            fitted.getPixels(pixels, 0, targetWidthDots, 0, 0, targetWidthDots, targetHeightDots)
            packArgbToMonochrome(
                pixels = pixels,
                widthDots = targetWidthDots,
                heightDots = targetHeightDots,
                trimTrailingBlankRows = settings.paperType != PrintPaperType.CONTINUOUS,
            )
        } finally {
            fitted.recycle()
        }
    }

    private fun fitToCanvas(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap {
        val canvasBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)

        if (source.width <= 0 || source.height <= 0) {
            return canvasBitmap
        }

        val scale = min(
            targetWidth.toFloat() / source.width.toFloat(),
            targetHeight.toFloat() / source.height.toFloat(),
        )
        val drawWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
        val drawHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
        val left = (targetWidth - drawWidth) / 2f
        val top = (targetHeight - drawHeight) / 2f

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            source,
            null,
            RectF(left, top, left + drawWidth, top + drawHeight),
            paint,
        )
        return canvasBitmap
    }
}
