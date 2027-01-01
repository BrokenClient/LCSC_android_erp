package com.example.lcsc_android_erp.core.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Multi-protocol thermal label image encoder supporting all mined printer models:
 * - DELI_Q5 (80CA band compression)
 * - POLI (HPRT ESC/PoLi, 1D 76 30 30 LZO or 1D 76 30 00 raw, 203/300 DPI)
 * - TSPL (SIZE / GAP / DENSITY / CLS / BITMAP / PRINT)
 * - CPCL (! 0 dpi dpi height copies / PW / CONTRAST / CG / FORM / PRINT)
 * - ZPL (^XA / ^PW / ^LL / ~SD / ^FO / ^GFA / ^PQ / ^XZ)
 * - ESC_POS (1B 40 / 1B 61 / 1D 76 30 00)
 */
object UniversalLabelImageEncoder {
    private const val LUMINANCE_THRESHOLD = 180
    private const val TX_CHUNK_BYTES = 1024

    fun computeTargetDimensions(
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): Pair<Int, Int> {
        val normalized = settings.normalized()
        val rawWidthDots = min(
            (normalized.labelWidthMm * spec.dotsPerMm).roundToInt(),
            spec.headWidthDots,
        )
        val widthDots = ((rawWidthDots / 8) * 8).coerceIn(8, spec.headWidthDots)

        val rawHeightDots = (normalized.labelHeightMm * spec.dotsPerMm).roundToInt()
        val marginDots = spec.dotsPerMm.roundToInt().coerceAtLeast(8)
        val heightDots = when (normalized.paperType) {
            PrintPaperType.CONTINUOUS -> rawHeightDots.coerceAtLeast(8)
            PrintPaperType.LABEL,
            PrintPaperType.BLACK_MARK -> (rawHeightDots - marginDots).coerceAtLeast(64)
        }
        return widthDots to heightDots
    }

    fun buildBitmapPrintChunks(
        bitmap: Bitmap,
        spec: PrinterModelSpec,
        settings: PrintSettings = PrintSettings(),
    ): List<Q5TxChunk> {
        val normalized = settings.normalized()
        if (spec.protocol == PrinterProtocolType.DELI_Q5) {
            val singleCopy = Q5ImageEncoder.buildBitmapPrintChunks(bitmap)
            return buildList {
                repeat(normalized.copies) { addAll(singleCopy) }
            }
        }

        val raster = rasterize(bitmap, spec, normalized)
        return buildRasterPrintChunks(raster, spec, normalized)
    }

    fun buildRasterPrintChunks(
        raster: HmT260LImageEncoder.RasterImage,
        spec: PrinterModelSpec,
        settings: PrintSettings = PrintSettings(),
    ): List<Q5TxChunk> {
        val normalized = settings.normalized()
        return when (spec.protocol) {
            PrinterProtocolType.DELI_Q5 -> emptyList()
            PrinterProtocolType.POLI -> buildPoliChunks(raster, spec, normalized)
            PrinterProtocolType.TSPL -> buildTsplChunks(raster, spec, normalized)
            PrinterProtocolType.CPCL -> buildCpclChunks(raster, spec, normalized)
            PrinterProtocolType.ZPL -> buildZplChunks(raster, spec, normalized)
            PrinterProtocolType.ESC_POS -> buildEscPosChunks(raster, normalized)
        }
    }

    private fun buildPoliChunks(
        raster: HmT260LImageEncoder.RasterImage,
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): List<Q5TxChunk> {
        val useLzo = settings.useLzoCompression && spec.defaultCompressed
        val sliceMaxRawBytes = if (spec.lzoSliceKb > 0) {
            spec.lzoSliceKb * 1024
        } else {
            raster.monoBytes.size
        }

        return buildList {
            if (spec.commandVersion >= 3) {
                add(
                    Q5TxChunk(
                        label = "poli runtime settings",
                        bytes = HmT260LProtocol.buildSetDensityCommand(settings.density) +
                            HmT260LProtocol.buildSetPaperTypeCommand(settings.paperType),
                        delayAfterMs = 40,
                    )
                )
            }

            val alignCmd = HmT260LProtocol.buildAlignmentCommand(settings.alignment)
            val feedCmd = HmT260LProtocol.buildFeedCommand(settings.paperType)

            repeat(settings.copies) { copyIndex ->
                add(
                    Q5TxChunk(
                        label = "poli copy ${copyIndex + 1} align",
                        bytes = alignCmd,
                        delayAfterMs = 10,
                    )
                )
                if (useLzo) {
                    val slices = HmT260LProtocol.buildLzoRasterSlices(
                        monoData = raster.monoBytes,
                        widthBytes = raster.widthBytes,
                        height = raster.heightDots,
                        sliceMaxRawBytes = sliceMaxRawBytes,
                    )
                    slices.forEachIndexed { idx, bytes ->
                        add(
                            Q5TxChunk(
                                label = "poli copy ${copyIndex + 1} lzo slice ${idx + 1}",
                                bytes = bytes,
                                delayAfterMs = 20,
                            )
                        )
                    }
                } else {
                    val full = HmT260LProtocol.buildUncompressedRasterCommand(
                        monoData = raster.monoBytes,
                        widthBytes = raster.widthBytes,
                        height = raster.heightDots,
                    )
                    addAll(splitChunks(full, "poli copy ${copyIndex + 1} raw", delayMs = 15))
                }
                add(
                    Q5TxChunk(
                        label = "poli copy ${copyIndex + 1} feed",
                        bytes = feedCmd,
                        delayAfterMs = 150,
                    )
                )
            }
        }
    }

    private fun buildTsplChunks(
        raster: HmT260LImageEncoder.RasterImage,
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): List<Q5TxChunk> {
        val density = when (settings.density) {
            PrintDensityLevel.LIGHT -> 4
            PrintDensityLevel.MEDIUM_LIGHT -> 7
            PrintDensityLevel.NORMAL -> 10
            PrintDensityLevel.DARK -> 14
        }
        val mediaLine = when (settings.paperType) {
            PrintPaperType.LABEL -> "GAP 2 mm,0 mm\r\n"
            PrintPaperType.BLACK_MARK -> "BLINE 2 mm,0 mm\r\n"
            PrintPaperType.CONTINUOUS -> "GAP 0 mm,0 mm\r\n"
        }
        val xOffset = computeHorizontalOffsetDots(
            pageWidthDots = min(
                (settings.labelWidthMm * spec.dotsPerMm).roundToInt(),
                spec.headWidthDots,
            ),
            rasterWidthDots = raster.widthDots,
            alignment = settings.alignment,
        )

        val header = buildString {
            append("SIZE ${settings.labelWidthMm} mm,${settings.labelHeightMm} mm\r\n")
            append(mediaLine)
            append("DIRECTION 1\r\n")
            append("DENSITY $density\r\n")
            append("CLS\r\n")
            append("BITMAP $xOffset,0,${raster.widthBytes},${raster.heightDots},0,")
        }.toByteArray(StandardCharsets.US_ASCII)

        // TSPL BITMAP polarity: 0 = black dot, 1 = white dot
        val invertedMono = ByteArray(raster.monoBytes.size) { idx ->
            (raster.monoBytes[idx].toInt() xor 0xFF).toByte()
        }
        val trailer = "\r\nPRINT ${settings.copies},1\r\n".toByteArray(StandardCharsets.US_ASCII)

        val out = ByteArrayOutputStream(header.size + invertedMono.size + trailer.size)
        out.write(header)
        out.write(invertedMono)
        out.write(trailer)
        return splitChunks(out.toByteArray(), "tspl", delayMs = 15)
    }

    private fun buildCpclChunks(
        raster: HmT260LImageEncoder.RasterImage,
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): List<Q5TxChunk> {
        val dpi = spec.dpi.coerceAtLeast(200)
        val pageWidthDots = min(
            (settings.labelWidthMm * spec.dotsPerMm).roundToInt(),
            spec.headWidthDots,
        ).coerceAtLeast(raster.widthDots)
        val pageHeightDots = (settings.labelHeightMm * spec.dotsPerMm)
            .roundToInt()
            .coerceAtLeast(raster.heightDots)
        val contrast = when (settings.density) {
            PrintDensityLevel.LIGHT -> 0
            PrintDensityLevel.MEDIUM_LIGHT -> 1
            PrintDensityLevel.NORMAL -> 2
            PrintDensityLevel.DARK -> 3
        }
        val xOffset = computeHorizontalOffsetDots(pageWidthDots, raster.widthDots, settings.alignment)

        val header = buildString {
            append("! 0 $dpi $dpi $pageHeightDots ${settings.copies}\r\n")
            append("PW $pageWidthDots\r\n")
            append("CONTRAST $contrast\r\n")
            append("CG ${raster.widthBytes} ${raster.heightDots} $xOffset 0 ")
        }.toByteArray(StandardCharsets.US_ASCII)

        val footer = buildString {
            append("\r\n")
            when (settings.paperType) {
                PrintPaperType.LABEL -> {
                    append("GAP-SENSE\r\n")
                    append("FORM\r\n")
                }

                PrintPaperType.BLACK_MARK -> {
                    append("BAR-SENSE\r\n")
                    append("FORM\r\n")
                }

                PrintPaperType.CONTINUOUS -> Unit
            }
            append("PRINT\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)

        val out = ByteArrayOutputStream(header.size + raster.monoBytes.size + footer.size)
        out.write(header)
        out.write(raster.monoBytes)
        out.write(footer)
        return splitChunks(out.toByteArray(), "cpcl", delayMs = 15)
    }

    private fun buildZplChunks(
        raster: HmT260LImageEncoder.RasterImage,
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): List<Q5TxChunk> {
        val pageWidthDots = min(
            (settings.labelWidthMm * spec.dotsPerMm).roundToInt(),
            spec.headWidthDots,
        ).coerceAtLeast(raster.widthDots)
        val pageHeightDots = (settings.labelHeightMm * spec.dotsPerMm)
            .roundToInt()
            .coerceAtLeast(raster.heightDots)
        val darkness = when (settings.density) {
            PrintDensityLevel.LIGHT -> "08"
            PrintDensityLevel.MEDIUM_LIGHT -> "14"
            PrintDensityLevel.NORMAL -> "20"
            PrintDensityLevel.DARK -> "28"
        }
        val xOffset = computeHorizontalOffsetDots(pageWidthDots, raster.widthDots, settings.alignment)
        val hexChars = "0123456789ABCDEF"
        val hexBuilder = StringBuilder(raster.monoBytes.size * 2)
        for (b in raster.monoBytes) {
            val v = b.toInt() and 0xFF
            hexBuilder.append(hexChars[v ushr 4])
            hexBuilder.append(hexChars[v and 0x0F])
        }

        val totalBytes = raster.monoBytes.size
        val zpl = buildString(totalBytes * 2 + 128) {
            append("^XA\r\n")
            append("^PW$pageWidthDots\r\n")
            append("^LL$pageHeightDots\r\n")
            append("~SD$darkness\r\n")
            append("^FO$xOffset,0^GFA,$totalBytes,$totalBytes,${raster.widthBytes},")
            append(hexBuilder)
            append("^FS\r\n")
            append("^PQ${settings.copies}\r\n")
            append("^XZ\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)

        return splitChunks(zpl, "zpl", delayMs = 15)
    }

    private fun buildEscPosChunks(
        raster: HmT260LImageEncoder.RasterImage,
        settings: PrintSettings,
    ): List<Q5TxChunk> {
        val initCmd = byteArrayOf(0x1B, 0x40)
        val alignCmd = HmT260LProtocol.buildAlignmentCommand(settings.alignment)
        val imageCmd = HmT260LProtocol.buildUncompressedRasterCommand(
            monoData = raster.monoBytes,
            widthBytes = raster.widthBytes,
            height = raster.heightDots,
        )
        val feedCmd = when (settings.paperType) {
            PrintPaperType.CONTINUOUS -> byteArrayOf(0x1B, 0x4A, 0x48)
            PrintPaperType.LABEL,
            PrintPaperType.BLACK_MARK -> byteArrayOf(0x0C)
        }

        return buildList {
            repeat(settings.copies) { copyIndex ->
                add(
                    Q5TxChunk(
                        label = "escpos copy ${copyIndex + 1} init",
                        bytes = initCmd + alignCmd,
                        delayAfterMs = 15,
                    )
                )
                addAll(splitChunks(imageCmd, "escpos copy ${copyIndex + 1} raw", delayMs = 15))
                add(
                    Q5TxChunk(
                        label = "escpos copy ${copyIndex + 1} feed",
                        bytes = feedCmd,
                        delayAfterMs = 120,
                    )
                )
            }
        }
    }

    private fun computeHorizontalOffsetDots(
        pageWidthDots: Int,
        rasterWidthDots: Int,
        alignment: PrintAlignment,
    ): Int {
        val extra = (pageWidthDots - rasterWidthDots).coerceAtLeast(0)
        return when (alignment) {
            PrintAlignment.LEFT -> 0
            PrintAlignment.CENTER -> extra / 2
            PrintAlignment.RIGHT -> extra
        }
    }

    private fun splitChunks(
        payload: ByteArray,
        labelPrefix: String,
        delayMs: Long,
    ): List<Q5TxChunk> {
        val chunks = mutableListOf<Q5TxChunk>()
        var offset = 0
        var index = 0
        while (offset < payload.size) {
            val end = min(offset + TX_CHUNK_BYTES, payload.size)
            chunks += Q5TxChunk(
                label = "$labelPrefix chunk ${++index}",
                bytes = payload.copyOfRange(offset, end),
                delayAfterMs = delayMs,
            )
            offset = end
        }
        return chunks
    }

    private fun rasterize(
        source: Bitmap,
        spec: PrinterModelSpec,
        settings: PrintSettings,
    ): HmT260LImageEncoder.RasterImage {
        val (targetWidthDots, targetHeightDots) = computeTargetDimensions(spec, settings)
        val fitted = fitToCanvas(source, targetWidthDots, targetHeightDots)
        return try {
            val pixels = IntArray(targetWidthDots * targetHeightDots)
            fitted.getPixels(pixels, 0, targetWidthDots, 0, 0, targetWidthDots, targetHeightDots)
            HmT260LImageEncoder.packArgbToMonochrome(
                pixels = pixels,
                widthDots = targetWidthDots,
                heightDots = targetHeightDots,
                trimTrailingBlankRows = spec.protocol == PrinterProtocolType.POLI &&
                    settings.paperType != PrintPaperType.CONTINUOUS,
                threshold = LUMINANCE_THRESHOLD,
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
        canvas.drawBitmap(
            source,
            null,
            RectF(left, top, left + drawWidth, top + drawHeight),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return canvasBitmap
    }
}
