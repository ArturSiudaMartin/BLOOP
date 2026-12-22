// Sleep tab cards: last night's band data, naps, and heart rate during sleep.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.data.SampleSource
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.LocalDate
import java.time.ZoneId

/**
 * How much of last night (18:00 yesterday to 14:00 today) is on the phone: one bar per hour, the newest
 * downloaded record, and a warning while the night is still being downloaded, so a short sleep caused by a
 * partial sync is never mistaken for a short night.
 */
@Composable
internal fun LastNightData(sleepEndMs: Long?) {
    val app = BloopApplication.from(LocalContext.current)
    val address = app.band.status.collectAsState().value.address ?: return
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val from = today.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
    val to = today.atTime(14, 0).atZone(zone).toInstant().toEpochMilli()
    val latestFlow = remember(address) { app.db.samples().observeLatest(address, SampleSource.HISTORICAL) }
    val latest by latestFlow.collectAsState(initial = null)
    val counts by produceState(emptyMap<Long, Int>(), address, latest) {
        value = app.db.samples().hourlyCounts(address, SampleSource.HISTORICAL, from, to).associate { it.hour to it.n }
    }
    val reason = app.analytics.sleepReasons.collectAsState().value[today]
    val done = latest?.let { l -> l >= to || (sleepEndMs != null && l - sleepEndMs >= 30 * 60_000L) } == true

    // Folded by default; the summary says whether last night is fully downloaded.
    Collapsible("Last night's band data", summary = if (latest == null) "No data" else if (done) "Complete" else "Incomplete") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                var h = from / 3_600_000
                while (h < to / 3_600_000) {
                    val f = ((counts[h] ?: 0) / 3600f).coerceIn(0f, 1f)
                    Box(Modifier.weight(1f).height(36.dp).background(BloopColors.SurfaceHigh, RoundedCornerShape(2.dp)), contentAlignment = Alignment.BottomCenter) {
                        if (f > 0) Box(Modifier.fillMaxWidth().fillMaxHeight(f.coerceAtLeast(0.05f)).background(BloopColors.Sleep, RoundedCornerShape(2.dp)))
                    }
                    h++
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text("18:00", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Text("14:00", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
            }
            Text("Downloaded up to " + (latest?.let { fmtClockDay(it) } ?: "-") + ". Each bar is one hour of records.",
                color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            val l = latest
            val incomplete = l == null || (l < to && (sleepEndMs == null || l - sleepEndMs < 30 * 60_000L))
            if (incomplete && (l ?: 0) < System.currentTimeMillis() - 30 * 60_000L) Text(
                "Last night is not fully downloaded yet, so sleep may be missing or too short. Run Sync now in Device settings " +
                    "and let it finish: the band sends its oldest records first.",
                color = BloopColors.Caution, style = MaterialTheme.typography.bodyMedium,
            )
            reason?.let { Text("No sleep found: $it.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** Naps on [day], from the activity page. Hidden when there are none. */
@Composable
internal fun NapsCard(day: LocalDate, nightMs: Double?, dataKey: Any, onOpen: (Long) -> Unit) {
    val app = BloopApplication.from(LocalContext.current)
    val address = app.band.status.collectAsState().value.address ?: return
    val activities by remember { app.db.activities().observeAll() }.collectAsState(initial = emptyList())
    val naps by produceState(emptyList<Pair<dev.whoop4.bloop.data.ActivitySessionEntity, dev.whoop4.bloop.analytics.NapScorer.Result>>(), address, day, activities, dataKey) {
        value = app.analytics.naps(address, day).map { it to app.analytics.nap(address, it) }
    }
    val totalMs by produceState(0L, address, day, activities, dataKey) { value = app.analytics.napMs(address, day) }
    if (naps.isEmpty()) return
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (naps.size == 1) "Nap" else "Naps", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(fmtDuration(totalMs.toDouble()), style = MaterialTheme.typography.headlineMedium, color = BloopColors.Sleep)
            }
            naps.forEach { (a, r) ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(a.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.name ?: "Nap", style = MaterialTheme.typography.bodyLarge)
                        Text(clock(a.startUtcMs) + "–" + clock(a.endUtcMs ?: a.startUtcMs) + if (a.origin == "AUTO") " · detected" else "",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(fmtDuration(r.asleepMs.toDouble()) + " asleep", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (nightMs != null) Row2("Night and naps together", fmtDuration(nightMs + totalMs))
            Text("Tap a nap to open it.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Heart rate over last night's sleep (band data, live readings filling gaps), with awake periods shaded. */
@Composable
internal fun SleepHeartRateCard(startMs: Long?, endMs: Long?) {
    val app = BloopApplication.from(LocalContext.current)
    val address = app.band.status.collectAsState().value.address ?: return
    if (startMs == null || endMs == null || endMs <= startMs) return
    val sessionsFlow = remember(address) { app.db.sleep().observeRecent(address, 20) }
    val sessions by sessionsFlow.collectAsState(initial = emptyList())
    val session = sessions.firstOrNull { it.startUtcMs == startMs } ?: sessions.firstOrNull { it.endUtcMs > startMs && it.startUtcMs < endMs }
    val data by produceState<Pair<List<HrPoint>, List<Pair<Long, Long>>>?>(null, address, startMs, endMs, session?.id) {
        val hr = app.analytics.heartRate(address, startMs, endMs)
        val wake = session?.let { s -> app.db.sleep().stages(s.id).filter { it.stage == "WAKE" }.map { it.startUtcMs to it.endUtcMs } }.orEmpty()
        value = hr to wake
    }
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Heart rate during sleep", style = MaterialTheme.typography.titleMedium)
            val d = data
            when {
                d == null -> Text("Loading…", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                d.first.isEmpty() -> Text("No heart rate for this sleep on the phone.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                else -> {
                    val (hr, wake) = d
                    // lowest / highest of 1-minute averages, so a single noisy reading doesn't set them
                    val perMinute = remember(hr) { hr.groupBy { it.tsMs / 60_000 }.values.map { m -> m.sumOf { it.hr }.toDouble() / m.size } }
                    val avg = hr.sumOf { it.hr }.toDouble() / hr.size
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        StatTile("Average", "%.0f".format(avg), Modifier.weight(1f))
                        StatTile("Lowest", "%.0f".format(perMinute.min()), Modifier.weight(1f))
                        StatTile("Highest", "%.0f".format(perMinute.max()), Modifier.weight(1f))
                    }
                    HrChart(hr, startMs, endMs, avg, null, null, shade = wake)
                    Text("Shaded: awake. Dashed line: average. Gaps: no data. Touch and hold (or tap) the chart to read the time and heart rate.",
                        color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
