package com.riyadm.codeclyra.ui

import android.content.Context
import com.riyadm.codeclyra.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** In the digits of the chosen language, so that a line never mixes two kinds. */
private fun whole(n: Long) = String.format(Locale.getDefault(), "%d", n)

fun formatBytes(b: Long): String {
    if (b < 0) return "–"
    if (b < 1000) return "${whole(b)} B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = b / 1000.0
    var i = 0
    while (v >= 999.5 && i < units.lastIndex) { v /= 1000; i++ }
    return if (v >= 100 || i == 0) "${whole(v.roundToInt().toLong())} ${units[i]}" else String.format(Locale.getDefault(), "%.1f %s", v, units[i])
}

/** 1920×1080, kept in this order inside Arabic and Persian text as well. */
fun formatSize(w: Int, h: Int): String = "\u2066$w×$h\u2069".inDigits()

/** Writes numbers with the digits of the chosen language, so that a screen never mixes two kinds. */
fun String.inDigits(): String {
    val zero = java.text.DecimalFormatSymbols.getInstance(Locale.getDefault()).zeroDigit
    return if (zero == '0') this else map { if (it in '0'..'9') zero + (it - '0') else it }.joinToString("")
}

/** 4:05 or 1:02:03. */
fun formatDuration(ms: Long): String {
    val s = (ms + 500) / 1000
    val h = s / 3600
    return (if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)).inDigits()
}

/** 00:04:05.120, for exact cut points. */
fun formatTimecode(ms: Long): String {
    val h = ms / 3_600_000
    val base = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    return if (h > 0) "$h:$base" else base
}

/** Accepts "75", "1:15", "1:02:03.5"; null when it is not a time. */
fun parseTimecode(s: String): Long? {
    val parts = s.trim().replace(',', '.').split(':')
    if (parts.isEmpty() || parts.size > 3) return null
    var total = 0.0
    parts.forEach { p -> val v = p.toDoubleOrNull() ?: return null; if (v < 0) return null; total = total * 60 + v }
    return (total * 1000).toLong()
}

fun formatEta(c: Context, ms: Long): String {
    val s = (ms / 1000).toInt().coerceAtLeast(1)
    return when {
        s < 60 -> c.getString(R.string.eta_seconds, s)
        s < 3600 -> c.getString(R.string.eta_minutes, (s + 30) / 60)
        else -> c.getString(R.string.eta_hours, s / 3600, s / 60 % 60)
    }
}

fun formatFps(f: Double): String = if (abs(f - f.roundToInt()) < 0.01) whole(f.roundToInt().toLong()) else String.format(Locale.getDefault(), "%.2f", f).trimEnd('0')

fun formatBitrate(bps: Long): String = if (bps >= 1_000_000) String.format(Locale.getDefault(), "%.1f Mbps", bps / 1e6) else "${whole(bps / 1000)} kbps"

/** Percentage saved, or negative when the file grew. */
fun savedPercent(before: Long, after: Long): Int = if (before <= 0) 0 else ((1 - after.toDouble() / before) * 100).roundToInt()
