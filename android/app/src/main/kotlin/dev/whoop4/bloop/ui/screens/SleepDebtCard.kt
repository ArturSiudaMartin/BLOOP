// Sleep tab card: sleep debt and its colours.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.SleepDebt
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Green under 45 min, yellow under 1.5 h, red from 1.5 h (the fitted debt tops out at 2 h 7 min). */
internal fun debtColor(ms: Long): Color = when {
    ms < 45 * 60_000L -> BloopColors.Recovery
    ms < 90 * 60_000L -> BloopColors.Caution
    else -> BloopColors.Strain
}

@Composable
internal fun SleepDebtCard(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, pick: PickedDay) {
    fun col(key: String) = days.mapNotNull { (d, m) -> m[key]?.value?.let { d to it } }.toMap()
    val asleep = remember(days) { col(MetricKeys.SLEEP_ASLEEP_MS).mapValues { it.value.toLong() } }
    val need = remember(days) { col(MetricKeys.SLEEP_NEED_MS).mapValues { it.value.toLong() } }
    val strain = remember(days) { col(MetricKeys.STRAIN) }
    val params = BloopApplication.from(LocalContext.current).settings.scoreParams
    val app = BloopApplication.from(LocalContext.current)
    val address = app.band.status.collectAsState().value.address
    val activities by remember { app.db.activities().observeAll() }.collectAsState(initial = emptyList())
    val napMs by produceState(0L, address, pick.day, activities, days) { value = address?.let { app.analytics.napMs(it, pick.day) } ?: 0L }
    val r = remember(asleep, need, strain, pick.day, params, napMs) { SleepDebt.compute(asleep, need, strain, pick.day, params, napMs / 60_000.0) }
    val fmt = DateTimeFormatter.ofPattern("EEE d")
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sleep debt", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(if (asleep.isEmpty()) "—" else if (r.debtMs == 0L) "None" else fmtDuration(r.debtMs.toDouble()),
                    style = MaterialTheme.typography.headlineMedium, color = if (asleep.isEmpty()) BloopColors.Muted else debtColor(r.debtMs))
            }
            Row2(if (pick.isToday) "Sleep needed tonight" else "Sleep needed the next night", fmtDuration(r.nextNeedMs.toDouble()),
                valueColor = if (r.debtMs > 0) debtColor(r.debtMs) else BloopColors.OnSurface)
            if (napMs > 0) Text("Already lowered for ${fmtDuration(napMs.toDouble())} of napping.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
            if (r.entries.any { it.asleepMs != null }) Dropdown("Last ${SleepDebt.WINDOW_NIGHTS} nights") { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Tap a night to open it.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                Row(Modifier.fillMaxWidth()) {
                    val st = MaterialTheme.typography.labelSmall
                    Text("Night", color = BloopColors.Muted, modifier = Modifier.width(64.dp), style = st)
                    Text("Asleep", color = BloopColors.Muted, modifier = Modifier.weight(1f), style = st)
                    Text("Need", color = BloopColors.Muted, modifier = Modifier.width(80.dp), textAlign = TextAlign.End, style = st)
                    Text("Debt after", color = BloopColors.Muted, modifier = Modifier.width(80.dp), textAlign = TextAlign.End, style = st)
                }
                r.entries.asReversed().forEach { e ->
                    val rowMod = Modifier.fillMaxWidth()
                        .then(if (e.date == pick.picked) Modifier.background(BloopColors.SurfaceHigh, RoundedCornerShape(6.dp)) else Modifier)
                        .then(if (e.asleepMs != null) Modifier.clickable { pick.open(e.date) } else Modifier)
                        .padding(vertical = 3.dp)
                    val st = MaterialTheme.typography.bodyMedium
                    val short = e.asleepMs.let { a -> e.needMs.let { n -> a != null && n != null && a < n } }
                    Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
                        Text(e.date.format(fmt), color = BloopColors.Muted, modifier = Modifier.width(64.dp), style = st)
                        Text(e.asleepMs?.let { fmtDuration(it.toDouble()) } ?: "no data", modifier = Modifier.weight(1f), style = st,
                            color = when { e.asleepMs == null -> BloopColors.Muted; short -> BloopColors.Strain; else -> BloopColors.Recovery })
                        Text(e.needMs?.let { fmtDuration(it.toDouble()) } ?: "—", color = BloopColors.Muted,
                            modifier = Modifier.width(80.dp), textAlign = TextAlign.End, style = st)
                        Text(if (e.debtAfterMs == 0L) "0" else fmtDuration(e.debtAfterMs.toDouble()), modifier = Modifier.width(80.dp),
                            color = debtColor(e.debtAfterMs), textAlign = TextAlign.End, style = st)
                    }
                }
                Text("Red = slept less than that night's need, green = met it.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
            } }
        }
    }
}
