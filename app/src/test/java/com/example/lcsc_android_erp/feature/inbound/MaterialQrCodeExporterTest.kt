package com.example.lcsc_android_erp.feature.inbound

import com.example.lcsc_android_erp.domain.model.ComponentDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialQrCodeExporterTest {

    private fun component(
        partNumber: String,
        name: String? = null,
        category: String? = null,
        packageName: String? = null,
        brand: String? = null,
        specs: Map<String, String> = emptyMap(),
    ) = ComponentDetail(
        partNumber = partNumber,
        mpn = name,
        name = name,
        brand = brand,
        packageName = packageName,
        category = category,
        description = null,
        stockQuantity = null,
        price = null,
        productUrl = null,
        datasheetUrl = null,
        imageLocalPath = null,
        imageUrl = null,
        specifications = specs,
    )

    @Test
    fun resistor_promotesResistanceToTopAndOmitsDuplicateFromBody() {
        val comp = component(
            partNumber = "C25804",
            name = "RC0603FR-0710KL",
            category = "贴片电阻",
            packageName = "0603",
            brand = "YAGEO",
            specs = mapOf("阻值" to "10kΩ", "精度" to "±1%", "功率" to "100mW")
        )
        val header = MaterialQrCodeExporter.resolveHeaderInfo(comp)
        assertEquals("10kΩ · 贴片电阻", header.headerText)
        assertEquals("阻值", header.promotedSpecKey)
        assertEquals(
            "±1% · 100mW",
            MaterialQrCodeExporter.exporterSecondarySummary(comp, excludedKey = header.promotedSpecKey)
        )
    }

    @Test
    fun capacitor_promotesCapacitanceOverVoltage() {
        val comp = component(
            partNumber = "C14663",
            name = "CL10B104KB8NNNC",
            category = "贴片电容(MLCC)",
            packageName = "0603",
            specs = mapOf("容值" to "100nF", "额定电压" to "50V", "精度" to "±10%")
        )
        val header = MaterialQrCodeExporter.resolveHeaderInfo(comp)
        assertEquals("100nF · 贴片电容(MLCC)", header.headerText)
        assertEquals("容值", header.promotedSpecKey)
        assertEquals(
            "±10% · 50V",
            MaterialQrCodeExporter.exporterSecondarySummary(comp, excludedKey = header.promotedSpecKey)
        )
    }

    @Test
    fun ldo_promotesOutputVoltage() {
        val comp = component(
            partNumber = "C6186",
            name = "AMS1117-3.3",
            category = "线性稳压器(LDO)",
            packageName = "SOT-223",
            specs = mapOf("输出电压" to "3.3V", "输出电流" to "1A")
        )
        val header = MaterialQrCodeExporter.resolveHeaderInfo(comp)
        assertEquals("3.3V · 线性稳压器(LDO)", header.headerText)
        assertEquals("输出电压", header.promotedSpecKey)
    }

    @Test
    fun transistor_keepsCategoryInHeaderWithoutFalsePromotion() {
        val comp = component(
            partNumber = "C75554",
            name = "PDTC114ET,215",
            category = "数字晶体管",
            packageName = "SOT-23",
            specs = mapOf("结构" to "1个NPN-预偏置", "功率" to "250mW", "额定电流" to "100mA")
        )
        val header = MaterialQrCodeExporter.resolveHeaderInfo(comp)
        assertEquals("数字晶体管", header.headerText)
        assertNull(header.promotedSpecKey)
    }
}
