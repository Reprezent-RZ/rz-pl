package app.mpvnova.player

import java.text.NumberFormat
import java.util.Locale

internal fun formatRzSpeed(speed: Double): String =
    NumberFormat.getNumberInstance(Locale.ROOT).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 2
        isGroupingUsed = false
    }.format(speed) + "×"
