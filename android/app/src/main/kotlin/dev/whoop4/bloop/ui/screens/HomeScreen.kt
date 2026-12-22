// The Home tab: pull to sync, the three dials, daily outlook, key statistics, and the past-days calendar.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.whoop4.bloop.analytics.Recovery as RecoveryModel
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSession: (Long) -> Unit = {},
    onOpenTab: (dev.whoop4.bloop.ui.Dest) -> Unit = {},
    day: LocalDate? = null,
    onBackToToday: () -> Unit = {},
) {
    // [day] is an earlier day picked from the calendar (tap TODAY in the top bar); null means today. The extra
    // days loaded cover the baseline of the oldest day the calendar offers.
    val days = rememberDays(PAST_DAYS + RecoveryModel.BASELINE_DAYS + 1L)
    val shown = day ?: LocalDate.now()
    val today = days.firstOrNull { it.first == shown }?.second.orEmpty()
    val baseline = days.filter { it.first < shown }.take(RecoveryModel.BASELINE_DAYS)
    HomePopups(onOpenSession)
    val ctx = LocalContext.current
    val app = remember { dev.whoop4.bloop.app.BloopApplication.from(ctx) }
    val band by app.band.status.collectAsState()
    val (granted, request) = rememberBluetoothPermission()
    val pull = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    // Pull down at the top of Home: the page slides down with the finger and SYNC appears above it (green once far
    // enough). Letting go there runs Sync now (same as the button in Device settings) plus an update check; pushing
    // back up first cancels. Progress then shows as SYNCING in the top bar, so nothing covers the dials.
    val threshold = androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.PositionalThreshold
    val thresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { threshold.toPx() }
    // Rubber band: the page follows the finger at first, then resists more the further it goes (never past 2.2× the
    // trigger distance). On release it springs back with a slight bounce.
    val maxPx = thresholdPx * 2.2f
    val stretched = pull.distanceFraction.let { f -> maxPx * (1f - 1f / (f * thresholdPx * 1.6f / maxPx + 1f)) }
    val offset by androidx.compose.animation.core.animateFloatAsState(stretched,
        androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 900f), label = "pull")
    val armed = pull.distanceFraction >= 1f
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(armed) { if (armed) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) }
    val pop by androidx.compose.animation.core.animateFloatAsState(if (armed) 1.15f else 1f,
        androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 700f), label = "pop")
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = false,
        onRefresh = {
            app.scope.launch { app.updater.check() }
            when {
                !granted -> request()
                band.address == null -> android.widget.Toast.makeText(ctx, "Pair your band in Device settings first", android.widget.Toast.LENGTH_SHORT).show()
                !band.syncing -> act(ctx) { it.band.sync(it.settings.readOnlySync) }
            }
        },
        state = pull,
        indicator = {
            Text("SYNC", style = MaterialTheme.typography.labelLarge,
                color = if (armed) BloopColors.Recovery else BloopColors.Muted,
                modifier = Modifier.align(Alignment.TopCenter).graphicsLayer {
                    alpha = (offset / thresholdPx * 1.4f - 0.2f).coerceIn(0f, 1f)
                    translationY = offset / 2 - size.height / 2
                    scaleX = pop; scaleY = pop
                })
        },
    ) {
    Box(Modifier.graphicsLayer { translationY = offset }) {
    Page {
        UpdateCard(onlyWhenAvailable = true)
        if (day != null) CardBox(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(day.format(DateTimeFormatter.ofPattern("EEEE d MMM")), style = MaterialTheme.typography.titleMedium)
                    Text("You're looking at an earlier day.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onBackToToday) { Text("Back to today", color = BloopColors.Recovery) }
            }
        }
        val rec = today[MetricKeys.RECOVERY]?.value
        val sleep = today[MetricKeys.SLEEP_PERFORMANCE]?.value
        val strain = today[MetricKeys.STRAIN]?.value
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Dial("Sleep", BloopColors.Sleep, sleep, sleep?.let { "%.0f".format(it * 100) }, "%") { onOpenTab(dev.whoop4.bloop.ui.Dest.Sleep) }
            Dial("Recovery", recoveryColor(rec), rec?.let { it / 100 }, rec?.let { "%.0f".format(it) }, "%") { onOpenTab(dev.whoop4.bloop.ui.Dest.Recovery) }
            Dial("Strain", BloopColors.Exertion, strain?.let { it / 21 }, strain?.let { "%.1f".format(it) }, null) { onOpenTab(dev.whoop4.bloop.ui.Dest.Strain) }
        }
        if (rec != null) AccentCard(recoveryColor(rec)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel("Daily outlook")
                Text(recoveryMeaning(rec), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (days.isEmpty()) {
            InfoCard("No data yet", "Sync your band on the Device screen (sliders icon, top right). Sleep, HRV and resting heart rate appear after a synced night; recovery after ${RecoveryModel.MIN_NIGHTS} nights.")
        } else if (day != null && today.isEmpty()) {
            InfoCard("No data for this day", "Nothing was synced from the band for ${day.format(DateTimeFormatter.ofPattern("EEEE d MMM"))}.")
        } else {
            if (rec == null && day == null) CalibratingNote(nightsWithBaseline(days))
            SectionLabel("Key statistics", Modifier.padding(top = 4.dp))
            CardBox(Modifier.fillMaxWidth()) {
                Column {
                    KeyStat("HRV", today[MetricKeys.HRV_RMSSD]?.value, baseline.mapNotNull { it.second[MetricKeys.HRV_RMSSD]?.value }, higherIsBetter = true) { "%.0f".format(it) to "ms" }
                    KeyStatDivider()
                    KeyStat("Resting heart rate", today[MetricKeys.RHR]?.value, baseline.mapNotNull { it.second[MetricKeys.RHR]?.value }, higherIsBetter = false) { "%.0f".format(it) to "bpm" }
                    KeyStatDivider()
                    KeyStat("Respiratory rate", today[MetricKeys.RESP_RATE]?.value, baseline.mapNotNull { it.second[MetricKeys.RESP_RATE]?.value }, higherIsBetter = false) { "%.1f".format(it) to "rpm" }
                    KeyStatDivider()
                    KeyStat("Hours of sleep", today[MetricKeys.SLEEP_ASLEEP_MS]?.value, baseline.mapNotNull { it.second[MetricKeys.SLEEP_ASLEEP_MS]?.value }, higherIsBetter = true) { fmtDuration(it) to "" }
                    KeyStatDivider()
                    KeyStat("Sleep performance", sleep, baseline.mapNotNull { it.second[MetricKeys.SLEEP_PERFORMANCE]?.value }, higherIsBetter = true) { "%.0f".format(it * 100) to "%" }
                    KeyStatDivider()
                    KeyStat("Day strain", strain, baseline.mapNotNull { it.second[MetricKeys.STRAIN]?.value }, higherIsBetter = null) { "%.1f".format(it) to "" }
                    KeyStatDivider()
                    KeyStat("Average heart rate", today[MetricKeys.HR_AVG]?.value, baseline.mapNotNull { it.second[MetricKeys.HR_AVG]?.value }, higherIsBetter = null) { "%.0f".format(it) to "bpm" }
                }
            }
            Text(if (day == null) "Arrows compare today with your ${RecoveryModel.BASELINE_DAYS}-day average."
                 else "Arrows compare that day with the ${RecoveryModel.BASELINE_DAYS} days before it.", color = BloopColors.Muted,
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
        }
        InfoCard("About these numbers", "Measured: heart rate and RR from the band. Derived: fixed formulas on that data (HRV, resting HR). " +
            "Estimate: inferred by BLOOP's models (sleep, strain, recovery). Strain uses BLOOP's own 0–21 scale.")
    }
    }
    }
}

/** How far back the Home calendar goes. */
internal const val PAST_DAYS = 30

/**
 * The Home calendar: the last [PAST_DAYS] days in Monday-first weeks. Each day with data has a dot in its recovery
 * colour (grey when there's data but no recovery score); days outside the range are dimmed and can't be picked.
 */
@Composable
internal fun PastDayDialog(selected: LocalDate?, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val days = rememberDays(PAST_DAYS + 1L).toMap()
    val today = LocalDate.now()
    val first = today.minusDays(PAST_DAYS.toLong())
    val start = first.minusDays(first.dayOfWeek.value - 1L)
    val weeks = generateSequence(start) { it.plusWeeks(1) }.takeWhile { !it.isAfter(today) }.toList()
    val current = selected ?: today
    val short = DateTimeFormatter.ofPattern("d MMM")
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BloopColors.Surface,
        title = {
            Column {
                Text("Pick a day")
                Text("${first.format(short)} – ${today.format(short)}", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row {
                    listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                        Text(it, Modifier.weight(1f), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
                weeks.forEach { w ->
                    Row {
                        for (i in 0L..6L) {
                            val d = w.plusDays(i)
                            val inRange = !d.isBefore(first) && !d.isAfter(today)
                            val data = days[d]
                            val rec = data?.get(MetricKeys.RECOVERY)?.value
                            val isSel = d == current
                            Box(
                                Modifier.weight(1f).height(48.dp).padding(2.dp).clip(RoundedCornerShape(12.dp))
                                    .then(if (isSel) Modifier.background(BloopColors.Recovery.copy(alpha = 0.22f)) else Modifier)
                                    .then(if (d == today && !isSel) Modifier.border(1.dp, BloopColors.Outline, RoundedCornerShape(12.dp)) else Modifier)
                                    .clickable(enabled = inRange) { onPick(d) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (d.dayOfMonth == 1) Text(d.format(DateTimeFormatter.ofPattern("MMM")).uppercase(), fontSize = 8.sp,
                                        color = if (inRange) BloopColors.Muted else BloopColors.Outline)
                                    Text(d.dayOfMonth.toString(), style = MaterialTheme.typography.bodyMedium,
                                        color = when { !inRange -> BloopColors.Outline; isSel -> BloopColors.Recovery; else -> BloopColors.OnSurface })
                                    Box(Modifier.padding(top = 3.dp).size(5.dp).clip(RoundedCornerShape(50))
                                        .background(when { !inRange || data == null -> Color.Transparent; rec != null -> recoveryColor(rec); else -> BloopColors.Muted }))
                                }
                            }
                        }
                    }
                }
                Text("Dots show that day's recovery.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton({ onPick(today) }) { Text("Today", color = BloopColors.Recovery) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = BloopColors.Muted) } },
    )
}

/** One row of the Home key-statistics list: caps label, today's value, and an arrow against the baseline average. */
@Composable
private fun KeyStat(label: String, value: Double?, baseline: List<Double>, higherIsBetter: Boolean?, fmt: (Double) -> Pair<String, String>) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.OnSurface)
            Text(if (baseline.isEmpty()) "no baseline yet" else "avg " + fmt(baseline.average()).let { (v, u) -> if (u.isEmpty()) v else "$v $u" },
                style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
        }
        if (value != null && baseline.isNotEmpty()) {
            val avg = baseline.average()
            val diff = if (avg == 0.0) 0.0 else (value - avg) / kotlin.math.abs(avg)
            if (kotlin.math.abs(diff) >= 0.03) {
                val up = diff > 0
                val c = when (higherIsBetter) { null -> BloopColors.Muted; up -> BloopColors.Recovery; else -> BloopColors.Strain }
                Text(if (up) "▲" else "▼", color = c, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 8.dp))
            }
        }
        if (value == null) Text("—", color = BloopColors.Muted, style = MaterialTheme.typography.headlineMedium)
        else {
            val (v, unit) = fmt(value)
            Text(v, style = MaterialTheme.typography.headlineMedium)
            if (unit.isNotEmpty()) Text(" " + unit.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun KeyStatDivider() = Box(Modifier.fillMaxWidth().height(1.dp).background(BloopColors.Outline))
