package com.example.lcsc_android_erp.core.printer

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

data class HmT260LStatus(
    val errorFlags: Int,
    val isCharging: Boolean,
    val batteryPercent: Int,
    val temperatureRaw: Int,
    val rawFrame: ByteArray,
) {
    val isReady: Boolean
        get() = errorFlags == 0

    val isOutOfPaper: Boolean
        get() = (errorFlags and ERROR_OUT_OF_PAPER) != 0

    val isOverheated: Boolean
        get() = (errorFlags and ERROR_HIGH_TEMP) != 0

    val isLowTemperature: Boolean
        get() = (errorFlags and ERROR_LOW_TEMP) != 0

    val isLowBattery: Boolean
        get() = (errorFlags and ERROR_LOW_BATTERY) != 0

    val isCoverOpen: Boolean
        get() = (errorFlags and ERROR_COVER_OPEN) != 0

    val isShutdownLowBattery: Boolean
        get() = (errorFlags and ERROR_SHUTDOWN_LOW_BATTERY) != 0

    val isPositionFailed: Boolean
        get() = (errorFlags and ERROR_POSITION_FAIL) != 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HmT260LStatus) return false
        return errorFlags == other.errorFlags &&
            isCharging == other.isCharging &&
            batteryPercent == other.batteryPercent &&
            temperatureRaw == other.temperatureRaw &&
            rawFrame.contentEquals(other.rawFrame)
    }

    override fun hashCode(): Int {
        var result = errorFlags
        result = 31 * result + isCharging.hashCode()
        result = 31 * result + batteryPercent
        result = 31 * result + temperatureRaw
        result = 31 * result + rawFrame.contentHashCode()
        return result
    }

    companion object {
        const val ERROR_OUT_OF_PAPER = 0x01
        const val ERROR_HIGH_TEMP = 0x02
        const val ERROR_LOW_TEMP = 0x04
        const val ERROR_LOW_BATTERY = 0x08
        const val ERROR_COVER_OPEN = 0x10
        const val ERROR_SHUTDOWN_LOW_BATTERY = 0x20
        const val ERROR_POSITION_FAIL = 0x40
    }
}

/**
 * HPRT HM-T260L (`PoLi` / `ESC_POLI`, command version 3) Bluetooth SPP protocol.
 *
 * Hardware characteristics:
 * - Resolution: 203 DPI (8 dots/mm)
 * - Print head width: 384 dots (48 bytes/row, 48 mm max printable width)
 * - Max paper width: 400 dots (50 mm)
 * - Default image compression: miniLZO (`1D 76 30 30`), 3072 uncompressed bytes per slice
 */
object HmT260LProtocol {
    const val DOTS_PER_MM = 8
    const val MAX_PRINT_HEAD_WIDTH_DOTS = 384
    const val MAX_PRINT_HEAD_WIDTH_BYTES = MAX_PRINT_HEAD_WIDTH_DOTS / 8
    const val LZO_SLICE_MAX_RAW_BYTES = 3 * 1024
    const val STATUS_FRAME_LENGTH = 17

    const val KEY_DENSITY = 203
    const val KEY_PAPER_TYPE = 206
    const val KEY_SLEEP_WAIT_SECONDS = 400
    const val KEY_SHUTDOWN_WAIT_MINUTES = 401

    private const val LABEL_FEED_MAX_DOTS = 960
    private const val CONTINUOUS_FEED_DOTS = 90

    val queryStatus: ByteArray = byteArrayOf(0x1B, 0x12, 0x73)
    val queryDeviceInfo: ByteArray = byteArrayOf(0x1B, 0x12, 0x64)
    val clearBuffer: ByteArray = byteArrayOf(0x1B, 0x12, 0x43, 0x1B, 0x12, 0x43)
    val printSelfTest: ByteArray = byteArrayOf(0x1B, 0x1B, 0x00)
    val saveParamZone: ByteArray =
        byteArrayOf(0x1B, 0x1C) + "& V1 do \"save_param_zone\"\r\n".toByteArray(StandardCharsets.US_ASCII)
    val resetPrinter: ByteArray =
        byteArrayOf(0x1B, 0x1C) + "& V1 do \"reset_printer\"\r\n".toByteArray(StandardCharsets.US_ASCII)

    fun buildAlignmentCommand(alignment: PrintAlignment): ByteArray {
        return byteArrayOf(0x1B, 0x61, alignment.protocolValue.toByte())
    }

    fun buildFeedCommand(paperType: PrintPaperType): ByteArray {
        return when (paperType) {
            PrintPaperType.CONTINUOUS -> byteArrayOf(
                0x1B,
                0x1B,
                0x01,
                (CONTINUOUS_FEED_DOTS and 0xFF).toByte(),
                ((CONTINUOUS_FEED_DOTS ushr 8) and 0xFF).toByte(),
            )

            PrintPaperType.LABEL,
            PrintPaperType.BLACK_MARK -> byteArrayOf(
                0x1D,
                0x66,
                (LABEL_FEED_MAX_DOTS and 0xFF).toByte(),
                ((LABEL_FEED_MAX_DOTS ushr 8) and 0xFF).toByte(),
            )
        }
    }

    fun buildSetDensityCommand(density: PrintDensityLevel): ByteArray {
        return buildSetKeyU8Command(KEY_DENSITY, density.hmT260LValue)
    }

    fun buildSetPaperTypeCommand(paperType: PrintPaperType): ByteArray {
        return buildSetKeyU8Command(KEY_PAPER_TYPE, paperType.hmT260LValue)
    }

    fun buildSetSleepWaitCommand(seconds: Int): ByteArray {
        return buildSetKeyU32Command(KEY_SLEEP_WAIT_SECONDS, seconds.coerceIn(0, 600))
    }

    fun buildSetShutdownWaitCommand(minutes: Int): ByteArray {
        return buildSetKeyU32Command(KEY_SHUTDOWN_WAIT_MINUTES, minutes.coerceIn(0, 120))
    }

    fun buildSetKeyU8Command(key: Int, value: Int): ByteArray {
        return buildSetKeyCommand(key, byteArrayOf((value and 0xFF).toByte()))
    }

    fun buildSetKeyU32Command(key: Int, value: Int): ByteArray {
        return buildSetKeyCommand(
            key = key,
            valueBytes = byteArrayOf(
                (value and 0xFF).toByte(),
                ((value ushr 8) and 0xFF).toByte(),
                ((value ushr 16) and 0xFF).toByte(),
                ((value ushr 24) and 0xFF).toByte(),
            ),
        )
    }

    fun buildSetKeyCommand(key: Int, valueBytes: ByteArray): ByteArray {
        require(valueBytes.size in 1..255) { "invalid value length: ${valueBytes.size}" }
        val prefix = byteArrayOf(0x1B, 0x1C) +
            "& V1 setkey\r\n".toByteArray(StandardCharsets.US_ASCII)
        val body = byteArrayOf(
            0x01,
            (key and 0xFF).toByte(),
            ((key ushr 8) and 0xFF).toByte(),
            (valueBytes.size and 0xFF).toByte(),
        )
        return prefix + body + valueBytes
    }

    fun buildLzoRasterSlices(
        monoData: ByteArray,
        widthBytes: Int,
        height: Int,
        sliceMaxRawBytes: Int = LZO_SLICE_MAX_RAW_BYTES,
    ): List<ByteArray> {
        require(widthBytes in 1..512) { "invalid widthBytes: $widthBytes" }
        require(height > 0) { "invalid height: $height" }
        require(monoData.size == widthBytes * height) {
            "monoData size ${monoData.size} != widthBytes($widthBytes) * height($height)"
        }

        val effectiveSliceMax = if (sliceMaxRawBytes > 0) sliceMaxRawBytes else monoData.size
        val linesPerSlice = (effectiveSliceMax / widthBytes).coerceAtLeast(1)
        val slices = mutableListOf<ByteArray>()
        var y = 0
        while (y < height) {
            val curLines = minOf(linesPerSlice, height - y)
            val rawStart = y * widthBytes
            val rawEnd = rawStart + curLines * widthBytes
            val rawSlice = monoData.copyOfRange(rawStart, rawEnd)
            val compressed = Lzo1xCompressor.compress(rawSlice)

            val out = ByteArrayOutputStream(12 + compressed.size)
            out.write(0x1D)
            out.write(0x76)
            out.write(0x30)
            out.write(0x30)
            writeLe16(out, widthBytes)
            writeLe16(out, curLines)
            writeLe32(out, compressed.size)
            out.write(compressed)
            slices += out.toByteArray()

            y += curLines
        }
        return slices
    }

    fun buildUncompressedRasterCommand(
        monoData: ByteArray,
        widthBytes: Int,
        height: Int,
    ): ByteArray {
        require(widthBytes in 1..512) { "invalid widthBytes: $widthBytes" }
        require(height > 0) { "invalid height: $height" }
        require(monoData.size == widthBytes * height) {
            "monoData size ${monoData.size} != widthBytes($widthBytes) * height($height)"
        }

        val out = ByteArrayOutputStream(8 + monoData.size)
        out.write(0x1D)
        out.write(0x76)
        out.write(0x30)
        out.write(0x00)
        writeLe16(out, widthBytes)
        writeLe16(out, height)
        out.write(monoData)
        return out.toByteArray()
    }

    fun parseStatusFrame(frame: ByteArray): HmT260LStatus? {
        if (frame.size < STATUS_FRAME_LENGTH) {
            return null
        }
        val chargingByte = frame[2].toInt() and 0xFF
        val battery = frame[3].toInt() and 0xFF
        if (chargingByte !in 0..1 || battery !in 0..100) {
            return null
        }
        val errorFlags = frame[0].toInt() and 0xFF
        val temperatureRaw = (frame[4].toInt() and 0xFF) or ((frame[5].toInt() and 0xFF) shl 8)
        return HmT260LStatus(
            errorFlags = errorFlags,
            isCharging = chargingByte == 1,
            batteryPercent = battery,
            temperatureRaw = temperatureRaw,
            rawFrame = frame.copyOfRange(0, STATUS_FRAME_LENGTH),
        )
    }

    fun matchesDeviceName(deviceName: String?): Boolean {
        if (deviceName.isNullOrBlank()) return false
        return deviceName.contains("HM-T260", ignoreCase = true) ||
            deviceName.contains("T260", ignoreCase = true) ||
            deviceName.contains("HPRT", ignoreCase = true) ||
            deviceName.contains("HANIN", ignoreCase = true) ||
            deviceName.contains("汉印", ignoreCase = true)
    }

    private fun writeLe16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
