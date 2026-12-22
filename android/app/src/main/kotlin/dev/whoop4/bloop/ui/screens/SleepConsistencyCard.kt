// Sleep tab card: sleep consistency, its colours and chart.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.SleepConsistency
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** WHOOP's bands: green 85+ (optimal), yellow 70–84 (sufficient), red below 70 (poor). */
internal fun consistencyColor(pct: Double): Color = when {
    Math.round(pct) >= 85 -> BloopColors.Recovery
    Math.round(pct) >= 70 -> BloopColors.Caution
    else -> BloopColors.Strain
}

private fun clockOf(minAfterNoon: Double): String {
    val m = ((Math.round(minAfterNoon) + 12 * 60) % 1440 + 1440) % 1440
    return "%02d:%02d".format(m / 60, m % 60)
}

@Composable
internal fun ConsistencyCard(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, pick: PickedDay) {
    val zone = ZoneId.systemDefault()
    val params = BloopApplication.from(LocalContext.current).settings.scoreParams
    val nights = remember(days) {
        days.mapNotNull { (d, m) ->
            val s = m[MetricKeys.SLEEP_START]?.value?.toLong(); val e = m[MetricKeys.SLEEP_END]?.value?.toLong()
            if (s != null && e != null && e > s) d to SleepConsistency.Night(s, e) else null
        }.toMap()
    }
    val history = remember(nights) {
        val newest = LocalDate.now(zone)
        (0L until 14L).map { newest.minusDays(it) }.map { it to SleepConsistency.score(nights, it, zone, params) }
    }
    val r = remember(nights, pick.day, params) { SleepConsistency.score(nights, pick.day, zone, params) }
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sleep consistency", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(r?.let { "%.0f%%".format(it.score) } ?: "—", style = MaterialTheme.typography.headlineMedium,
                    color = r?.let { consistencyColor(it.score) } ?: BloopColors.Muted)
            }
            if (r == null) {
                Text("Needs this night and at least ${SleepConsistency.MIN_PREVIOUS} of the ${SleepConsistency.PREVIOUS_NIGHTS} nights before it.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(consistencyMeaning(r.score), color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                ConsistencyChart(r)
                Row2("Average bedtime", clockOf(r.avgBedMin) + "  (± ${Math.round(r.bedtimeSdMin)} min)")
                Row2("Average wake time", clockOf(r.avgWakeMin) + "  (± ${Math.round(r.wakeSdMin)} min)")
                Row2("Drift from previous nights", "bed ${Math.round(r.bedDriftMin)} min · wake ${Math.round(r.wakeDriftMin)} min")
            }
            if (history.any { it.second != null }) Dropdown("Last 14 nights") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Tap a night to open it.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                    val fmt = DateTimeFormatter.ofPattern("EEE d")
                    history.forEach { (date, res) ->
                        val rowMod = Modifier.fillMaxWidth()
                            .then(if (date == pick.picked) Modifier.background(BloopColors.SurfaceHigh, RoundedCornerShape(6.dp)) else Modifier)
                            .then(if (res != null) Modifier.clickable { pick.open(date) } else Modifier)
                            .padding(vertical = 3.dp)
                        Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
                            Text(date.format(fmt), color = BloopColors.Muted, modifier = Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.weight(1f).height(8.dp).background(BloopColors.SurfaceHigh, RoundedCornerShape(4.dp))) {
                                if (res != null) Box(Modifier.fillMaxWidth((res.score / 100).toFloat().coerceIn(0.02f, 1f)).height(8.dp)
                                    .background(consistencyColor(res.score), RoundedCornerShape(4.dp)))
                            }
                            Text(res?.let { "%.0f%%".format(it.score) } ?: "—", modifier = Modifier.width(72.dp), textAlign = TextAlign.End,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

private fun consistencyMeaning(pct: Double): String = when (Math.round(pct)) {
    in 85..100 -> "Optimal: you fall asleep and wake up at nearly the same times each day."
    in 70..84 -> "Sufficient: your sleep times shift a little from day to day."
    else -> "Poor: your sleep times vary a lot. Regular bed and wake times help recovery."
}

/**
 * The window's nights as bars on one clock (WHOOP-style): one row per day, oldest at the top, the axis spanning
 * the earliest bedtime to the latest wake time with an hour of margin.
 */
@Composable
private fun ConsistencyChart(r: SleepConsistency.Result) {
    val present = r.window.mapNotNull { it.second }
    val lo = (kotlin.math.floor((present.minOf { it.first } - 60) / 60) * 60)
    val hi = (kotlin.math.ceil((present.maxOf { it.second } + 60) / 60) * 60)
    val span = (hi - lo).coerceAtLeast(60.0)
    val fmt = DateTimeFormatter.ofPattern("EEE")
    val barColor = consistencyColor(r.score)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        r.window.forEach { (date, w) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.format(fmt), color = BloopColors.Muted, modifier = Modifier.width(40.dp), style = MaterialTheme.typography.labelSmall)
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    val h = size.height
                    drawRoundRect(BloopColors.SurfaceHigh, size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
                    if (w != null) {
                        val x0 = ((w.first - lo) / span * size.width).toFloat()
                        val x1 = ((w.second - lo) / span * size.width).toFloat()
                        drawRoundRect(barColor, topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(h), h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
                    }
                }
                Text(w?.let { clockOf(it.first) + "–" + clockOf(it.second) } ?: "no data", color = BloopColors.Muted,
                    modifier = Modifier.width(92.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall)
            }
        }
        Row(Modifier.padding(start = 40.dp, end = 92.dp)) {
            Text(clockOf(lo), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(clockOf(hi), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}
