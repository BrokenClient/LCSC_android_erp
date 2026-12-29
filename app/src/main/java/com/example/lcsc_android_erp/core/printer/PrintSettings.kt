package com.example.lcsc_android_erp.core.printer

import kotlin.math.abs

enum class PrinterDriverType {
    DELI_Q5,
    HPRT_HM_T260L,
}

enum class PrintDensityLevel(val hmT260LValue: Int) {
    LIGHT(35),
    MEDIUM_LIGHT(55),
    NORMAL(75),
    DARK(95);

    companion object {
        fun fromHmT260LValue(value: Int): PrintDensityLevel {
            return entries.minByOrNull { abs(it.hmT260LValue - value) } ?: NORMAL
        }
    }
}

enum class PrintPaperType(val hmT260LValue: Int) {
    CONTINUOUS(0),
    BLACK_MARK(1),
    LABEL(2);

    companion object {
        fun fromHmT260LValue(value: Int): PrintPaperType {
            return entries.firstOrNull { it.hmT260LValue == value } ?: LABEL
        }
    }
}

enum class PrintAlignment(val protocolValue: Int) {
    LEFT(0),
    CENTER(1),
    RIGHT(2);

    companion object {
        fun fromProtocolValue(value: Int): PrintAlignment {
            return entries.firstOrNull { it.protocolValue == value } ?: CENTER
        }
    }
}

data class LabelSizePreset(
    val widthMm: Int,
    val heightMm: Int,
)

data class PrintSettings(
    val labelWidthMm: Int = DEFAULT_LABEL_WIDTH_MM,
    val labelHeightMm: Int = DEFAULT_LABEL_HEIGHT_MM,
    val density: PrintDensityLevel = PrintDensityLevel.NORMAL,
    val paperType: PrintPaperType = PrintPaperType.LABEL,
    val alignment: PrintAlignment = PrintAlignment.CENTER,
    val copies: Int = DEFAULT_COPIES,
    val useLzoCompression: Boolean = true,
) {
    fun normalized(): PrintSettings = copy(
        labelWidthMm = labelWidthMm.coerceIn(MIN_LABEL_WIDTH_MM, MAX_LABEL_WIDTH_MM),
        labelHeightMm = labelHeightMm.coerceIn(MIN_LABEL_HEIGHT_MM, MAX_LABEL_HEIGHT_MM),
        copies = copies.coerceIn(MIN_COPIES, MAX_COPIES),
    )

    companion object {
        const val MIN_LABEL_WIDTH_MM = 15
        const val MAX_LABEL_WIDTH_MM = 110
        const val DEFAULT_LABEL_WIDTH_MM = 50

        const val MIN_LABEL_HEIGHT_MM = 10
        const val MAX_LABEL_HEIGHT_MM = 200
        const val DEFAULT_LABEL_HEIGHT_MM = 30

        const val MIN_COPIES = 1
        const val MAX_COPIES = 20
        const val DEFAULT_COPIES = 1

        val PRESET_LABEL_SIZES = listOf(
            LabelSizePreset(40, 30),
            LabelSizePreset(50, 30),
            LabelSizePreset(40, 20),
            LabelSizePreset(30, 20),
            LabelSizePreset(50, 40),
            LabelSizePreset(48, 30),
            LabelSizePreset(70, 50),
            LabelSizePreset(100, 150),
        )
    }
}
