package com.example.lcsc_android_erp.core.printer

import android.content.Context
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray

enum class PrinterProtocolType(val displayName: String) {
    DELI_Q5("Deli Q5 (80CA)"),
    POLI("PoLi (ESC/PoLi)"),
    TSPL("TSPL"),
    CPCL("CPCL"),
    ZPL("ZPL"),
    ESC_POS("ESC/POS");

    companion object {
        fun fromCode(code: String): PrinterProtocolType {
            return entries.firstOrNull { it.name.equals(code.trim(), ignoreCase = true) } ?: TSPL
        }
    }
}

data class PrinterModelSpec(
    val id: String,
    val brand: String,
    val model: String,
    val btName: String,
    val protocol: PrinterProtocolType,
    val dpi: Int = 203,
    val headWidthDots: Int = 384,
    val paperWidthDots: Int = 400,
    val defaultCompressed: Boolean = false,
    val lzoSliceKb: Int = 0,
    val commandVersion: Int = 1,
) {
    val dotsPerMm: Double
        get() = when (dpi) {
            300 -> 11.811
            600 -> 23.622
            else -> 8.0
        }

    val headWidthMm: Int
        get() = (headWidthDots / dotsPerMm).roundToInt().coerceAtLeast(15)

    val maxPaperWidthMm: Int
        get() = (max(headWidthDots, paperWidthDots) / dotsPerMm)
            .roundToInt()
            .coerceIn(PrintSettings.MIN_LABEL_WIDTH_MM, PrintSettings.MAX_LABEL_WIDTH_MM)

    val bluetoothMatchTokens: List<String>
        get() = buildList {
            btName.split(',')
                .map(String::trim)
                .filter { it.isNotEmpty() }
                .forEach(::add)
            if (isEmpty() && model.isNotBlank() && !brand.startsWith("通用")) {
                add(model.trim())
            }
        }

    fun matchScoreForBluetoothName(deviceName: String?): Int {
        val normalizedDevice = deviceName?.trim()?.uppercase().orEmpty()
        if (normalizedDevice.isEmpty()) return 0

        if (protocol == PrinterProtocolType.DELI_Q5) {
            return when {
                normalizedDevice.startsWith("Q5") -> 100
                normalizedDevice.contains("DELI") || normalizedDevice.contains("得力") -> 90
                normalizedDevice.contains("Q5") -> 80
                else -> 0
            }
        }

        var best = 0
        for (rawToken in bluetoothMatchTokens) {
            val token = rawToken.uppercase()
            if (token.isEmpty()) continue
            val score = matchToken(normalizedDevice, token)
            if (score > best) {
                best = score
            }
        }
        return best
    }

    private fun matchToken(deviceUpper: String, tokenUpper: String): Int {
        if (deviceUpper == tokenUpper) {
            return 1000 + tokenUpper.length
        }
        val compactDevice = deviceUpper.replace("-", "").replace("_", "").replace(" ", "")
        val compactToken = tokenUpper.replace("-", "").replace("_", "").replace(" ", "")
        if (tokenUpper.length <= 3) {
            // Avoid false matches on short 2-3 char names like M1, B1, H1, F8
            val startsWithBoundary = deviceUpper.startsWith("$tokenUpper-") ||
                deviceUpper.startsWith("${tokenUpper}_") ||
                deviceUpper.startsWith("$tokenUpper ")
            return if (startsWithBoundary) 200 + tokenUpper.length else 0
        }
        return when {
            deviceUpper.startsWith(tokenUpper) -> 500 + tokenUpper.length
            compactToken.length >= 4 && compactDevice.startsWith(compactToken) -> 450 + compactToken.length
            deviceUpper.contains(tokenUpper) -> 300 + tokenUpper.length
            compactToken.length >= 5 && compactDevice.contains(compactToken) -> 250 + compactToken.length
            else -> 0
        }
    }
}

object PrinterCatalog {
    private const val ASSET_FILE = "printer_catalog.json"

    val DELI_Q5 = PrinterModelSpec(
        id = "deli_q5",
        brand = "Deli / 得力",
        model = "Deli Q5",
        btName = "Q5",
        protocol = PrinterProtocolType.DELI_Q5,
        dpi = 203,
        headWidthDots = 384,
        paperWidthDots = 400,
        defaultCompressed = true,
        lzoSliceKb = 0,
        commandVersion = 1,
    )

    val HPRT_HM_T260L = PrinterModelSpec(
        id = "hprt_hm_t260l",
        brand = "HPRT / 汉印",
        model = "HM-T260L",
        btName = "HM-T260L",
        protocol = PrinterProtocolType.POLI,
        dpi = 203,
        headWidthDots = 384,
        paperWidthDots = 400,
        defaultCompressed = true,
        lzoSliceKb = 3,
        commandVersion = 3,
    )

    val FALLBACK_MODELS: List<PrinterModelSpec> = listOf(DELI_Q5, HPRT_HM_T260L)

    private val BRAND_ORDER = listOf(
        "HPRT / 汉印",
        "Deli / 得力",
        "iDPRT / 汉印商用",
        "SPRT / 思普瑞特",
        "STAR",
        "Yesido",
        "HPRT OEM",
        "HPRT 生态 / 其他",
        "通用协议 / Generic",
    )

    @Volatile
    private var cachedModels: List<PrinterModelSpec>? = null

    fun load(context: Context): List<PrinterModelSpec> {
        cachedModels?.let { return it }
        val parsed = runCatching {
            context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { reader ->
                parseJson(reader.readText())
            }
        }.getOrElse { FALLBACK_MODELS }.ifEmpty { FALLBACK_MODELS }
        cachedModels = parsed
        return parsed
    }

    fun parseJson(jsonText: String): List<PrinterModelSpec> {
        val array = JSONArray(jsonText)
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                add(
                    PrinterModelSpec(
                        id = obj.getString("id"),
                        brand = obj.getString("brand"),
                        model = obj.getString("model"),
                        btName = obj.optString("btName", ""),
                        protocol = PrinterProtocolType.fromCode(obj.optString("protocol", "TSPL")),
                        dpi = obj.optInt("dpi", 203).coerceAtLeast(100),
                        headWidthDots = obj.optInt("headWidthDots", 384).coerceAtLeast(64),
                        paperWidthDots = obj.optInt("paperWidthDots", 400).coerceAtLeast(64),
                        defaultCompressed = obj.optBoolean("compress", false),
                        lzoSliceKb = obj.optInt("sliceKb", 0).coerceAtLeast(0),
                        commandVersion = obj.optInt("cmdVersion", 1),
                    )
                )
            }
        }
    }

    fun orderedBrands(models: List<PrinterModelSpec>): List<String> {
        val present = models.map { it.brand }.toSet()
        val ordered = BRAND_ORDER.filter { it in present }
        val extras = (present - ordered.toSet()).sorted()
        return ordered + extras
    }

    fun modelsForBrand(models: List<PrinterModelSpec>, brand: String): List<PrinterModelSpec> {
        return models.filter { it.brand == brand }
    }

    fun findById(models: List<PrinterModelSpec>, id: String?): PrinterModelSpec? {
        if (id.isNullOrBlank()) return null
        return models.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }

    fun autoDetect(models: List<PrinterModelSpec>, deviceName: String?): PrinterModelSpec {
        if (deviceName.isNullOrBlank()) {
            return findById(models, DELI_Q5.id) ?: DELI_Q5
        }
        val best = models
            .asSequence()
            .filter { !it.brand.startsWith("通用") }
            .map { spec -> spec to spec.matchScoreForBluetoothName(deviceName) }
            .filter { (_, score) -> score > 0 }
            .maxByOrNull { (_, score) -> score }
            ?.first

        if (best != null) {
            return best
        }
        if (HmT260LProtocol.matchesDeviceName(deviceName)) {
            return findById(models, HPRT_HM_T260L.id) ?: HPRT_HM_T260L
        }
        return findById(models, DELI_Q5.id) ?: DELI_Q5
    }
}
