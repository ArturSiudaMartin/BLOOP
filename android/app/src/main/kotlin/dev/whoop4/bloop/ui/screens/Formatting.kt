// How times, dates and durations are written.
package dev.whoop4.bloop.ui.screens

import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

internal fun fmtMinutes(m: Double): String {
    val t = m.toLong()
    return if (t < 60) "$t min" else "%dh %02dm".format(t / 60, t % 60)
}

internal fun fmtDuration(ms: Double): String {
    val m = (ms / 60_000).toLong()
    return "%dh %02dm".format(m / 60, m % 60)
}

internal fun fmtClock(epochMs: Double): String =
    Instant.ofEpochMilli(epochMs.toLong()).atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

internal fun clock(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

internal fun dayLabel(d: LocalDate): String =
    when (d) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> d.format(DateTimeFormatter.ofPattern("EEE d MMM"))
    }

internal fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%dh %02dm".format(s / 3600, (s % 3600) / 60)
}

internal fun fmtTime(ms: Long?) = ms?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: "never"
