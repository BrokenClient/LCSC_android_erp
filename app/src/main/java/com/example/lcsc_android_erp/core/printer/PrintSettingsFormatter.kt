package com.example.lcsc_android_erp.core.printer

import android.content.Context
import com.example.lcsc_android_erp.R

fun PrintDensityLevel.labelResId(): Int = when (this) {
    PrintDensityLevel.LIGHT -> R.string.printer_density_light
    PrintDensityLevel.MEDIUM_LIGHT -> R.string.printer_density_medium_light
    PrintDensityLevel.NORMAL -> R.string.printer_density_normal
    PrintDensityLevel.DARK -> R.string.printer_density_dark
}

fun PrintPaperType.labelResId(): Int = when (this) {
    PrintPaperType.LABEL -> R.string.printer_paper_label
    PrintPaperType.BLACK_MARK -> R.string.printer_paper_black_mark
    PrintPaperType.CONTINUOUS -> R.string.printer_paper_continuous
}

fun PrintAlignment.labelResId(): Int = when (this) {
    PrintAlignment.LEFT -> R.string.printer_align_left
    PrintAlignment.CENTER -> R.string.printer_align_center
    PrintAlignment.RIGHT -> R.string.printer_align_right
}

fun PrintSettings.formatSummary(context: Context): String {
    val normalized = normalized()
    return context.getString(
        R.string.printer_settings_summary,
        normalized.labelWidthMm,
        normalized.labelHeightMm,
        context.getString(normalized.density.labelResId()),
        context.getString(normalized.paperType.labelResId()),
        normalized.copies
    )
}

fun HmT260LStatus.formatStatusSummary(context: Context): String {
    if (isReady) {
        return context.getString(R.string.printer_status_ready)
    }
    val issues = buildList {
        if (isOutOfPaper) add(context.getString(R.string.printer_error_out_of_paper))
        if (isCoverOpen) add(context.getString(R.string.printer_error_cover_open))
        if (isOverheated) add(context.getString(R.string.printer_error_overheated))
        if (isLowTemperature) add(context.getString(R.string.printer_error_low_temp))
        if (isShutdownLowBattery) {
            add(context.getString(R.string.printer_error_shutdown_low_battery))
        } else if (isLowBattery) {
            add(context.getString(R.string.printer_error_low_battery))
        }
        if (isPositionFailed) add(context.getString(R.string.printer_error_position_fail))
    }
    return if (issues.isEmpty()) {
        context.getString(R.string.printer_status_ready)
    } else {
        issues.joinToString(" / ")
    }
}
