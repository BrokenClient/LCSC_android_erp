package com.example.lcsc_android_erp.core.printer

import com.example.lcsc_android_erp.core.datastore.UserPreferencesRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HmT260LProtocolTest {

    @Test
    fun staticCommands_matchVerifiedProtocolBytes() {
        assertArrayEquals(byteArrayOf(0x1B, 0x12, 0x73), HmT260LProtocol.queryStatus)
        assertArrayEquals(byteArrayOf(0x1B, 0x12, 0x64), HmT260LProtocol.queryDeviceInfo)
        assertArrayEquals(byteArrayOf(0x1B, 0x12, 0x43, 0x1B, 0x12, 0x43), HmT260LProtocol.clearBuffer)
        assertArrayEquals(byteArrayOf(0x1B, 0x1B, 0x00), HmT260LProtocol.printSelfTest)
        assertArrayEquals(
            byteArrayOf(0x1B, 0x1C) + "& V1 do \"save_param_zone\"\r\n".toByteArray(Charsets.US_ASCII),
            HmT260LProtocol.saveParamZone
        )
    }

    @Test
    fun alignmentAndFeedCommands_matchProtocolSpec() {
        assertArrayEquals(byteArrayOf(0x1B, 0x61, 0x00), HmT260LProtocol.buildAlignmentCommand(PrintAlignment.LEFT))
        assertArrayEquals(byteArrayOf(0x1B, 0x61, 0x01), HmT260LProtocol.buildAlignmentCommand(PrintAlignment.CENTER))
        assertArrayEquals(byteArrayOf(0x1B, 0x61, 0x02), HmT260LProtocol.buildAlignmentCommand(PrintAlignment.RIGHT))

        assertArrayEquals(byteArrayOf(0x1D, 0x66, 0xC0.toByte(), 0x03), HmT260LProtocol.buildFeedCommand(PrintPaperType.LABEL))
        assertArrayEquals(byteArrayOf(0x1D, 0x66, 0xC0.toByte(), 0x03), HmT260LProtocol.buildFeedCommand(PrintPaperType.BLACK_MARK))
        assertArrayEquals(byteArrayOf(0x1B, 0x1B, 0x01, 0x5A, 0x00), HmT260LProtocol.buildFeedCommand(PrintPaperType.CONTINUOUS))
    }

    @Test
    fun setKeyCommands_densityAndPaperType_matchProtocolSpec() {
        val prefix = byteArrayOf(0x1B, 0x1C) + "& V1 setkey\r\n".toByteArray(Charsets.US_ASCII)

        assertArrayEquals(
            prefix + byteArrayOf(0x01, 0xCB.toByte(), 0x00, 0x01, 75),
            HmT260LProtocol.buildSetDensityCommand(PrintDensityLevel.NORMAL)
        )
        assertArrayEquals(
            prefix + byteArrayOf(0x01, 0xCB.toByte(), 0x00, 0x01, 95),
            HmT260LProtocol.buildSetDensityCommand(PrintDensityLevel.DARK)
        )
        assertArrayEquals(
            prefix + byteArrayOf(0x01, 0xCE.toByte(), 0x00, 0x01, 0x02),
            HmT260LProtocol.buildSetPaperTypeCommand(PrintPaperType.LABEL)
        )
        assertArrayEquals(
            prefix + byteArrayOf(0x01, 0xCE.toByte(), 0x00, 0x01, 0x00),
            HmT260LProtocol.buildSetPaperTypeCommand(PrintPaperType.CONTINUOUS)
        )
    }

    @Test
    fun buildLzoRasterSlices_splitsAt3072BytesAndRoundTrips() {
        val widthBytes = 48
        val height = 150 // 64 + 64 + 22 rows when sliceMaxRawBytes = 3072
        val raw = ByteArray(widthBytes * height) { idx ->
            if ((idx / widthBytes) % 4 == 0) 0xF0.toByte() else (idx and 0xFF).toByte()
        }

        val slices = HmT260LProtocol.buildLzoRasterSlices(raw, widthBytes, height)
        assertEquals(3, slices.size)

        val expectedHeights = listOf(64, 64, 22)
        val rebuilt = ByteArray(raw.size)
        var rowOffset = 0

        slices.forEachIndexed { index, slice ->
            assertEquals(0x1D.toByte(), slice[0])
            assertEquals(0x76.toByte(), slice[1])
            assertEquals(0x30.toByte(), slice[2])
            assertEquals(0x30.toByte(), slice[3])

            val encodedW = (slice[4].toInt() and 0xFF) or ((slice[5].toInt() and 0xFF) shl 8)
            val encodedH = (slice[6].toInt() and 0xFF) or ((slice[7].toInt() and 0xFF) shl 8)
            val compLen = (slice[8].toInt() and 0xFF) or
                ((slice[9].toInt() and 0xFF) shl 8) or
                ((slice[10].toInt() and 0xFF) shl 16) or
                ((slice[11].toInt() and 0xFF) shl 24)

            assertEquals(widthBytes, encodedW)
            assertEquals(expectedHeights[index], encodedH)
            assertEquals(slice.size - 12, compLen)

            val compPayload = slice.copyOfRange(12, slice.size)
            val decompressed = Lzo1xCompressorTest.lzo1xDecompressSafe(compPayload, widthBytes * encodedH)
            decompressed.copyInto(rebuilt, destinationOffset = rowOffset * widthBytes)
            rowOffset += encodedH
        }

        assertArrayEquals(raw, rebuilt)
    }

    @Test
    fun buildUncompressedRasterCommand_headerAndPayloadMatch() {
        val raw = byteArrayOf(0xAA.toByte(), 0x55, 0xFF.toByte(), 0x00, 0x0F, 0xF0.toByte())
        val cmd = HmT260LProtocol.buildUncompressedRasterCommand(raw, widthBytes = 2, height = 3)
        assertArrayEquals(
            byteArrayOf(0x1D, 0x76, 0x30, 0x00, 0x02, 0x00, 0x03, 0x00) + raw,
            cmd
        )
    }

    @Test
    fun parseStatusFrame_parsesBatteryChargingErrorsAndRejectsInvalid() {
        val readyFrame = ByteArray(17)
        readyFrame[0] = 0x00
        readyFrame[2] = 0x01 // charging
        readyFrame[3] = 88   // 88%
        readyFrame[4] = 0x20 // temp raw = 0x0120 = 288
        readyFrame[5] = 0x01

        val ready = HmT260LProtocol.parseStatusFrame(readyFrame)
        assertNotNull(ready)
        assertTrue(ready!!.isReady)
        assertTrue(ready.isCharging)
        assertEquals(88, ready.batteryPercent)
        assertEquals(0x0120, ready.temperatureRaw)

        val errFrame = ByteArray(17)
        errFrame[0] = (HmT260LStatus.ERROR_OUT_OF_PAPER or HmT260LStatus.ERROR_COVER_OPEN).toByte()
        errFrame[2] = 0x00
        errFrame[3] = 15
        val err = HmT260LProtocol.parseStatusFrame(errFrame)
        assertNotNull(err)
        assertFalse(err!!.isReady)
        assertTrue(err.isOutOfPaper)
        assertTrue(err.isCoverOpen)
        assertFalse(err.isOverheated)
        assertFalse(err.isCharging)
        assertEquals(15, err.batteryPercent)

        assertNull(HmT260LProtocol.parseStatusFrame(ByteArray(16)))
        val invalidBattery = ByteArray(17).apply { this[3] = 150.toByte() }
        assertNull(HmT260LProtocol.parseStatusFrame(invalidBattery))
    }

    @Test
    fun encoderDimensionsPackingAndDriverResolution_workAsExpected() {
        assertEquals(
            384 to 232,
            HmT260LImageEncoder.computeTargetDimensions(PrintSettings(labelWidthMm = 50, labelHeightMm = 30))
        )
        assertEquals(
            320 to 232,
            HmT260LImageEncoder.computeTargetDimensions(PrintSettings(labelWidthMm = 40, labelHeightMm = 30))
        )
        assertEquals(
            384 to 240,
            HmT260LImageEncoder.computeTargetDimensions(
                PrintSettings(labelWidthMm = 50, labelHeightMm = 30, paperType = PrintPaperType.CONTINUOUS)
            )
        )

        // 8x3 pixels: row 0 = [black, white, black, white, white, white, white, black] -> 0b10100001 = 0xA1
        // row 1 = all white, row 2 = all white -> trimmed to height 1 on label paper
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val pixels = IntArray(8 * 3) { white }
        pixels[0] = black
        pixels[2] = black
        pixels[7] = black

        val raster = HmT260LImageEncoder.packArgbToMonochrome(
            pixels = pixels,
            widthDots = 8,
            heightDots = 3,
            trimTrailingBlankRows = true
        )
        assertEquals(1, raster.widthBytes)
        assertEquals(1, raster.heightDots)
        assertArrayEquals(byteArrayOf(0xA1.toByte()), raster.monoBytes)

        val chunks = HmT260LImageEncoder.buildRasterPrintChunks(
            raster = raster,
            settings = PrintSettings(copies = 2, useLzoCompression = true)
        )
        // 1 runtime settings + 2 * (1 align + 1 lzo slice + 1 feed) = 7 chunks
        assertEquals(7, chunks.size)

        assertEquals(
            PrinterDriverType.HPRT_HM_T260L,
            Q5PrinterManager.resolveDriverType(UserPreferencesRepository.PRINTER_TYPE_AUTO, "HM-T260L-ed02")
        )
        assertEquals(
            PrinterDriverType.DELI_Q5,
            Q5PrinterManager.resolveDriverType(UserPreferencesRepository.PRINTER_TYPE_AUTO, "Q5-ABCD")
        )
        assertEquals(
            PrinterDriverType.HPRT_HM_T260L,
            Q5PrinterManager.resolveDriverType(UserPreferencesRepository.PRINTER_TYPE_HPRT_HM_T260L, "CustomBT")
        )
        assertEquals(
            PrinterDriverType.DELI_Q5,
            Q5PrinterManager.resolveDriverType(UserPreferencesRepository.PRINTER_TYPE_DELI_Q5, "HM-T260L-ed02")
        )
    }
}
