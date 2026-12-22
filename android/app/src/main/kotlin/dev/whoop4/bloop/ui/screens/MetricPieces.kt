package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.MetricKind
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flowOf

/*
 * Phase 8/9 dashboards. Every number comes from metric_value rows written by AnalyticsRunner; a metric
 * without a row shows "—" and the reason. Computed values carry a small "estimate" or "derived" tag.
 */

/** All stored metrics for the last [days] days, grouped by local date (newest first). */
@Composable
internal fun rememberDays(days: Long = 30): List<Pair<LocalDate, Map<String, MetricValueEntity>>> {
    val app = BloopApplication.from(LocalContext.current)
    val address = app.band.status.collectAsState().value.address
    val zone = ZoneId.systemDefault()
    val since = remember(days) { LocalDate.now(zone).minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli() }
    val flow = remember(address) { address?.let { app.db.metrics().observeSince(it, since) } ?: flowOf(emptyList()) }
    val rows by flow.collectAsState(initial = emptyList())
    return rows.groupBy { Instant.ofEpochMilli(it.periodStartUtcMs).atZone(zone).toLocalDate() }
        .mapValues { (_, v) -> v.sortedBy { it.computedAtUtcMs }.associateBy { it.key } }   // newest wins if a stale row is left
        .toList().sortedByDescending { it.first }
}

internal fun nightsWithBaseline(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>) =
    days.count { it.second.containsKey(MetricKeys.HRV_LN_RMSSD) && it.second.containsKey(MetricKeys.RHR) }

@Composable
internal fun MetricRow(label: String, m: MetricValueEntity?, fmt: (Double) -> String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, color = BloopColors.Muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    if (m == null) Text("—", color = BloopColors.Muted)
    else {
        KindTag(m)
        Spacer(Modifier.width(8.dp))
        Text(fmt(m.value), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun KindTag(m: MetricValueEntity) {
    val (t, c) = when (m.kind) {
        MetricKind.ESTIMATED -> "estimate" to BloopColors.Caution
        MetricKind.DERIVED -> "derived" to BloopColors.Muted
        else -> "measured" to BloopColors.Recovery
    }
    val conf = m.confidence?.let { if (it < 0.5) " · low confidence" else "" }.orEmpty()
    Text(t + conf, color = c, style = MaterialTheme.typography.labelSmall)
}

@Composable
internal fun Baseline(label: String, values: List<Double>, fmt: (Double) -> String) =
    Row2("   $label", if (values.isEmpty()) "—" else fmt(values.average()) + " (${values.size} nights)", BloopColors.Muted)

/**
 * One vertical bar per day for [key], oldest on the left; days without a value are an empty slot. Tap a bar to open
 * that day (when [onPick] is set). The dashed line is the average.
 */
@Composable
internal fun History(title: String, days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, key: String, color: Color, max: Double?,
                    colorOf: ((Double) -> Color)? = null, selected: LocalDate? = null, onPick: ((LocalDate) -> Unit)? = null,
                    fmt: (Double) -> String) {
    val vals = days.mapNotNull { it.second[key]?.value }
    if (vals.isEmpty()) return
    val top = max ?: (vals.max() * 1.1)
    val avg = vals.average()
    val zone = ZoneId.systemDefault()
    val newest = LocalDate.now(zone)
    val byDate = days.toMap()
    val slots = (13 downTo 0).map { newest.minusDays(it.toLong()) }
    var focused by remember(days) { mutableStateOf<LocalDate?>(null) }
    val shown = focused ?: selected ?: slots.lastOrNull { byDate[it]?.get(key) != null }
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    SectionLabel(title)
                    Text("avg " + fmt(avg), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
                val sv = shown?.let { byDate[it]?.get(key)?.value }
                Column(horizontalAlignment = Alignment.End) {
                    Text(sv?.let(fmt) ?: "—", style = MaterialTheme.typography.headlineMedium, color = sv?.let { colorOf?.invoke(it) ?: color } ?: BloopColors.Muted)
                    shown?.let { Text(dayLabel(it).uppercase(), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall) }
                }
            }
            Box(Modifier.fillMaxWidth().height(120.dp)) {
                Canvas(Modifier.matchParentSize()) {
                    val y = (size.height * (1 - (avg / top).toFloat().coerceIn(0f, 1f)))
                    drawLine(BloopColors.Muted.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                }
                Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    slots.forEach { date ->
                        val v = byDate[date]?.get(key)?.value
                        val c = v?.let { colorOf?.invoke(it) ?: color } ?: BloopColors.SurfaceHigh
                        val isShown = date == shown
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .clickable(enabled = v != null) { focused = date; onPick?.invoke(date) },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(v?.let { (it / top).toFloat().coerceIn(0.03f, 1f) } ?: 0.03f)
                                .background(if (v == null) c else c.copy(alpha = if (isShown || shown == null) 1f else 0.55f),
                                    RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 1.dp, bottomEnd = 1.dp)))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val f = DateTimeFormatter.ofPattern("EEEEE")
                slots.forEach { d ->
                    Text(d.format(f), modifier = Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                        color = if (d == shown) BloopColors.OnSurface else BloopColors.Muted)
                }
            }
            if (onPick != null) Text("Tap a bar to open that day.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}
