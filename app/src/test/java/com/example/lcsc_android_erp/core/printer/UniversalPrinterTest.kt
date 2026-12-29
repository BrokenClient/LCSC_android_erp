package com.example.lcsc_android_erp.core.printer

import java.nio.charset.StandardCharsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalPrinterTest {

    private val sampleRaster = HmT260LImageEncoder.RasterImage(
        widthDots = 8,
        widthBytes = 1,
        heightDots = 2,
        monoBytes = byteArrayOf(0xA5.toByte(), 0x0F.toByte()),
    )

    @Test
    fun autoDetect_prefersLongestBluetoothMatchAndAvoidsShortFalsePositives() {
        val t260 = PrinterModelSpec(
            id = "hprt_hm_t260",
            brand = "HPRT / 汉印",
            model = "HM-T260",
            btName = "HM-T260",
            protocol = PrinterProtocolType.POLI,
            dpi = 300,
            headWidthDots = 640,
        )
        val t260lr = PrinterModelSpec(
            id = "hprt_hm_t260lr",
            brand = "HPRT / 汉印",
            model = "HM-T260LR",
            btName = "HM-T260LR",
            protocol = PrinterProtocolType.POLI,
            dpi = 203,
            headWidthDots = 384,
        )
        val m1 = PrinterModelSpec(
            id = "hprt_m1",
            brand = "HPRT / 汉印",
            model = "M1",
            btName = "M1",
            protocol = PrinterProtocolType.POLI,
        )
        val models = listOf(PrinterCatalog.DELI_Q5, t260, PrinterCatalog.HPRT_HM_T260L, t260lr, m1)

        assertEquals("hprt_hm_t260lr", PrinterCatalog.autoDetect(models, "HM-T260LR-9988").id)
        assertEquals("hprt_hm_t260l", PrinterCatalog.autoDetect(models, "HM-T260L-ed02").id)
        assertEquals("deli_q5", PrinterCatalog.autoDetect(models, "Q5-1234").id)
        assertEquals("hprt_m1", PrinterCatalog.autoDetect(models, "M1-AABB").id)
        // Must not falsely match 2-char "M1" inside unrelated device names
        assertEquals("deli_q5", PrinterCatalog.autoDetect(models, "Redmi Buds M10").id)
    }

    @Test
    fun tsplEncoder_emitsInvertedBitmapAndStandardHeaders() {
        val spec = PrinterModelSpec(
            id = "hprt_d25",
            brand = "HPRT / 汉印",
            model = "D25",
            btName = "D25",
            protocol = PrinterProtocolType.TSPL,
            dpi = 203,
            headWidthDots = 384,
        )
        val chunks = UniversalLabelImageEncoder.buildRasterPrintChunks(
            raster = sampleRaster,
            spec = spec,
            settings = PrintSettings(
                labelWidthMm = 40,
                labelHeightMm = 30,
                density = PrintDensityLevel.DARK,
                paperType = PrintPaperType.LABEL,
                alignment = PrintAlignment.LEFT,
                copies = 2,
            ),
        )
        val allBytes = chunks.fold(ByteArray(0)) { acc, c -> acc + c.bytes }
        val text = String(allBytes, StandardCharsets.ISO_8859_1)

        assertTrue(text.contains("SIZE 40 mm,30 mm\r\n"))
        assertTrue(text.contains("GAP 2 mm,0 mm\r\n"))
        assertTrue(text.contains("DENSITY 14\r\n"))
        assertTrue(text.contains("BITMAP 0,0,1,2,0,"))
        assertTrue(text.endsWith("\r\nPRINT 2,1\r\n"))

        // Verify TSPL polarity inversion (0xA5 ^ 0xFF = 0x5A, 0x0F ^ 0xFF = 0xF0)
        val bitmapMarker = "BITMAP 0,0,1,2,0,".toByteArray(StandardCharsets.US_ASCII)
        val idx = indexOfSubArray(allBytes, bitmapMarker)
        assertTrue(idx >= 0)
        val dataStart = idx + bitmapMarker.size
        assertArrayEquals(
            byteArrayOf(0x5A.toByte(), 0xF0.toByte()),
            allBytes.copyOfRange(dataStart, dataStart + 2),
        )
    }

    @Test
    fun cpclEncoder_emitsHeaderGraphicsAndFormFeed() {
        val spec = PrinterModelSpec(
            id = "hprt_hm_a300",
            brand = "HPRT / 汉印",
            model = "HM-A300",
            btName = "HM-A300",
            protocol = PrinterProtocolType.CPCL,
            dpi = 203,
            headWidthDots = 576,
        )
        val chunks = UniversalLabelImageEncoder.buildRasterPrintChunks(
            raster = sampleRaster,
            spec = spec,
            settings = PrintSettings(labelWidthMm = 50, labelHeightMm = 30, paperType = PrintPaperType.LABEL),
        )
        val text = String(chunks.fold(ByteArray(0)) { acc, c -> acc + c.bytes }, StandardCharsets.ISO_8859_1)
        assertTrue(text.startsWith("! 0 203 203 240 1\r\n"))
        assertTrue(text.contains("CONTRAST 2\r\n"))
        assertTrue(text.contains("CG 1 2 "))
        assertTrue(text.contains("GAP-SENSE\r\nFORM\r\nPRINT\r\n"))
    }

    @Test
    fun zplEncoder_emitsHexGfaFrame() {
        val spec = PrinterModelSpec(
            id = "hprt_it4p",
            brand = "iDPRT / 汉印商用",
            model = "iT4P",
            btName = "",
            protocol = PrinterProtocolType.ZPL,
            dpi = 203,
            headWidthDots = 864,
        )
        val chunks = UniversalLabelImageEncoder.buildRasterPrintChunks(
            raster = sampleRaster,
            spec = spec,
            settings = PrintSettings(labelWidthMm = 50, labelHeightMm = 30, copies = 3),
        )
        val text = String(chunks.fold(ByteArray(0)) { acc, c -> acc + c.bytes }, StandardCharsets.US_ASCII)
        assertTrue(text.startsWith("^XA\r\n"))
        assertTrue(text.contains("~SD20\r\n"))
        assertTrue(text.contains("^GFA,2,2,1,A50F^FS\r\n"))
        assertTrue(text.contains("^PQ3\r\n^XZ\r\n"))
    }

    @Test
    fun escPosAndUncompressedPoli_emitStandardGsV0Frames() {
        val t360 = PrinterModelSpec(
            id = "hprt_hm_t360",
            brand = "HPRT / 汉印",
            model = "HM-T360",
            btName = "HM-T360",
            protocol = PrinterProtocolType.POLI,
            dpi = 300,
            headWidthDots = 864,
            defaultCompressed = false,
            lzoSliceKb = 0,
            commandVersion = 3,
        )
        val poliChunks = UniversalLabelImageEncoder.buildRasterPrintChunks(
            raster = sampleRaster,
            spec = t360,
            settings = PrintSettings(useLzoCompression = true),
        )
        val poliBytes = poliChunks.fold(ByteArray(0)) { acc, c -> acc + c.bytes }
        // HM-T360 has defaultCompressed=false so it must automatically emit uncompressed 1D 76 30 00
        assertTrue(indexOfSubArray(poliBytes, byteArrayOf(0x1D, 0x76, 0x30, 0x00, 0x01, 0x00, 0x02, 0x00)) >= 0)

        val escSpec = PrinterModelSpec(
            id = "generic_escpos_203",
            brand = "通用协议 / Generic",
            model = "ESC/POS",
            btName = "",
            protocol = PrinterProtocolType.ESC_POS,
        )
        val escChunks = UniversalLabelImageEncoder.buildRasterPrintChunks(
            raster = sampleRaster,
            spec = escSpec,
            settings = PrintSettings(paperType = PrintPaperType.LABEL),
        )
        val escBytes = escChunks.fold(ByteArray(0)) { acc, c -> acc + c.bytes }
        assertEquals(0x1B.toByte(), escBytes[0])
        assertEquals(0x40.toByte(), escBytes[1])
        assertEquals(0x0C.toByte(), escBytes.last())
    }

    private fun indexOfSubArray(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
