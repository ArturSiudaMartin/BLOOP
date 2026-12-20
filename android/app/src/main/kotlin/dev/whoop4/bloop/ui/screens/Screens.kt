package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxHeight
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.WakeAlarm
import dev.whoop4.bloop.data.SampleSource
import kotlinx.coroutines.launch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import dev.whoop4.bloop.analytics.Recovery as RecoveryModel
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.analytics.SleepConsistency
import dev.whoop4.bloop.analytics.SleepDebt
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.MetricKind
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.flow.flowOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/*
 * Phase 8/9 dashboards. Every number comes from metric_value rows written by AnalyticsRunner; a metric
 * without a row shows "—" and the reason. Computed values carry a small "estimate" or "derived" tag.
 */

/** All stored metrics for the last [days] days, grouped by local date (newest first). */
@Composable
private fun rememberDays(days: Long = 30): List<Pair<LocalDate, Map<String, MetricValueEntity>>> {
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

private fun nightsWithBaseline(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>) =
    days.count { it.second.containsKey(MetricKeys.HRV_LN_RMSSD) && it.second.containsKey(MetricKeys.RHR) }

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

@Composable
fun RecoveryScreen() {
    val days = rememberDays()
    val pick = rememberPickedDay()
    val day = pick.day
    val today = days.firstOrNull { it.first == day }?.second.orEmpty()
    val baseline = days.filter { it.first < day }.take(RecoveryModel.BASELINE_DAYS)
    Page(pick.scroll) {
        pick.Banner()
        val rec = today[MetricKeys.RECOVERY]?.value
        BigRing("Recovery", recoveryColor(rec), rec?.let { it / 100 }, rec?.let { "%.0f%%".format(it) })
        History("Recovery, last 14 days", days.take(14), MetricKeys.RECOVERY, BloopColors.Recovery, 100.0, colorOf = ::recoveryColor,
            selected = pick.picked, onPick = pick::open) { "%.0f%%".format(it) }
        History("HRV, last 14 days", days.take(14), MetricKeys.HRV_RMSSD, BloopColors.Recovery, null, selected = pick.picked, onPick = pick::open) { "%.0f ms".format(it) }
        rec?.let { AccentCard(recoveryColor(it)) { Text(recoveryMeaning(it), style = MaterialTheme.typography.bodyMedium) } }
        if (today[MetricKeys.RECOVERY] == null && pick.isToday) CalibratingNote(nightsWithBaseline(days))
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricRow("HRV (RMSSD)", today[MetricKeys.HRV_RMSSD]) { "%.0f ms".format(it) }
                Baseline("28-day average", baseline.mapNotNull { it.second[MetricKeys.HRV_RMSSD]?.value }) { "%.0f ms".format(it) }
                MetricRow("Resting heart rate", today[MetricKeys.RHR]) { "%.0f bpm".format(it) }
                Baseline("28-day average", baseline.mapNotNull { it.second[MetricKeys.RHR]?.value }) { "%.0f bpm".format(it) }
                MetricRow("Respiratory rate", today[MetricKeys.RESP_RATE]) { "%.1f /min".format(it) }
                Baseline("28-day average", baseline.mapNotNull { it.second[MetricKeys.RESP_RATE]?.value }) { "%.1f /min".format(it) }
                MetricRow("Sleep performance", today[MetricKeys.SLEEP_PERFORMANCE]) { "%.0f%%".format(it * 100) }
            }
        }
        InfoCard("How recovery works", "A model fitted to WHOOP's own recovery scores: last night's HRV, resting heart rate and respiratory rate, each " +
            "minus your recent baseline (a weighted average of earlier nights, recent ones counting most: half-life 7 days), plus sleep performance, " +
            "through an S-shaped curve to 1–99 %. HRV counts by far the most, then sleep performance, resting heart rate and breathing. HRV and resting heart rate are measured like WHOOP's: 5-minute windows every 30 seconds " +
            "through your sleep, awake periods left out, with calm (deep-sleep-like) and later windows counting more. Breathing comes from the rhythm " +
            "it puts into your heartbeat. Shown once ${RecoveryModel.MIN_NIGHTS} nights have HRV and resting HR.")
    }
}

@Composable
fun SleepScreen(onOpenSession: (Long) -> Unit = {}) {
    val days = rememberDays()
    val pick = rememberPickedDay()
    val today = days.firstOrNull { it.first == pick.day }?.second.orEmpty()
    Page(pick.scroll) {
        pick.Banner()
        BigRing("Sleep performance", BloopColors.Sleep, today[MetricKeys.SLEEP_PERFORMANCE]?.value, today[MetricKeys.SLEEP_PERFORMANCE]?.let { "%.0f%%".format(it.value * 100) })
        History("Time asleep, last 14 nights", days.take(14), MetricKeys.SLEEP_ASLEEP_MS, BloopColors.Sleep, 10 * 3_600_000.0,
            selected = pick.picked, onPick = pick::open) { fmtDuration(it) }
        SleepHeartRateCard(today[MetricKeys.SLEEP_START]?.value?.toLong(), today[MetricKeys.SLEEP_END]?.value?.toLong())
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricRow("Asleep", today[MetricKeys.SLEEP_ASLEEP_MS]) { fmtDuration(it) }
                MetricRow("Awake during the night", today[MetricKeys.SLEEP_AWAKE_MS]) { fmtDuration(it) }
                MetricRow("Disturbances", today[MetricKeys.SLEEP_DISTURBANCES]) { "%.0f".format(it) }
                MetricRow("Fell asleep", today[MetricKeys.SLEEP_START]) { fmtClock(it) }
                MetricRow("Woke up", today[MetricKeys.SLEEP_END]) { fmtClock(it) }
                val asleep = today[MetricKeys.SLEEP_ASLEEP_MS]?.value; val awake = today[MetricKeys.SLEEP_AWAKE_MS]?.value
                Row2("Efficiency", if (asleep != null && awake != null && asleep + awake > 0) "%.0f%%".format(100 * asleep / (asleep + awake)) else "—")
                MetricRow("Sleep needed", today[MetricKeys.SLEEP_NEED_MS]) { fmtDuration(it) }
                MetricRow("Respiratory rate", today[MetricKeys.RESP_RATE]) { "%.1f /min".format(it) }
            }
        }
        NapsCard(pick.day, today[MetricKeys.SLEEP_ASLEEP_MS]?.value, days, onOpenSession)
        SleepDebtCard(days, pick)
        ConsistencyCard(days, pick)
        if (pick.isToday) LastNightData(today[MetricKeys.SLEEP_END]?.value?.toLong())
        InfoCard("How sleep debt works", "Fitted to WHOOP's own numbers: the debt going into a night is about 25 min plus 44 % of how far the night " +
            "before fell short of its need (sleeping past your need lowers it), between 0 and 2 h 7 min. A night without data counts as even.")
        InfoCard("How sleep need works", "About 7 h 18 min, plus 93 % of your sleep debt, plus 6 min per point of the previous day's strain. " +
            "Every minute napped that day takes about a minute off. Fitted to WHOOP's sleep need.")
        InfoCard("How naps work", "Add a nap on the activity page like any workout (choose Nap as the activity). BLOOP also finds them itself: at least " +
            "10 minutes of stillness starting between 7:00 and 22:00, with your heart rate near its resting level and lower than before. It waits until " +
            "you've been up for an hour, so a nap appears at the first sync after that. Lying very still can look like a nap: delete it and it won't " +
            "come back. Naps lower the sleep you need that night and don't change last night's sleep performance.")
        InfoCard("How sleep consistency works", "Fitted to WHOOP's: how far your bedtime and wake time drift from the previous " +
            "${SleepConsistency.PREVIOUS_NIGHTS} nights, the night before counting most. No drift ≈ 94 %, and every 6 minutes of drift costs about 1 %. " +
            "85 %+ is optimal, 70–84 % sufficient, under 70 % poor. Needs at least ${SleepConsistency.MIN_PREVIOUS} of the previous nights.")
        InfoCard("How sleep performance works", "Fitted to WHOOP's: mostly how much of your sleep need you got, which counts fully up to 65 % of the " +
            "need and less after that, plus sleep efficiency (the share of the night you were asleep) and sleep consistency.")
        InfoCard("How sleep is detected", "The sleep period comes from wrist motion (arm-angle method of van Hees et al.): the longest quiet period " +
            "between 18:00 and 14:00. Inside it, like WHOOP, every 30 seconds is scored from movement and heart rate together: you're awake when your " +
            "arm moves and your heart rate rises above its sleeping level, or when you keep moving for 2 minutes. Turning over with a steady heart rate " +
            "stays asleep. Each awake bout is a disturbance. Times with the band off your wrist are never counted as sleep. Light, deep and REM stages are " +
            "not estimated: a wrist band can't tell them apart reliably.")
    }
}

@Composable
fun StrainScreen() {
    val app = BloopApplication.from(LocalContext.current)
    val days = rememberDays()
    val pick = rememberPickedDay()
    val today = days.firstOrNull { it.first == pick.day }?.second.orEmpty()
    val dayWord = if (pick.isToday) "today" else "that day"
    val maxBpm = today[MetricKeys.ZONE_MAX]?.value
    val restBpm = today[MetricKeys.ZONE_REST]?.value
    val custom = app.settings.zoneBounds
    Page(pick.scroll) {
        pick.Banner(dayLabel = true)
        BigRing("Strain", BloopColors.Exertion, today[MetricKeys.STRAIN]?.let { it.value / 21 }, today[MetricKeys.STRAIN]?.let { "%.1f".format(it.value) })
        History("Strain, last 14 days", days.take(14), MetricKeys.STRAIN, BloopColors.Exertion, 21.0,
            selected = pick.picked, onPick = pick::open) { "%.1f".format(it) }
        if (today[MetricKeys.STRAIN] == null) Text(
            "Strain needs a resting heart rate (one synced night) and either your age (Device screen → Profile) or 3 days of data.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium,
        )
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Time in heart-rate zones $dayWord", style = MaterialTheme.typography.titleMedium)
                val zoneColors = listOf(BloopColors.Muted, BloopColors.Sleep, BloopColors.Recovery, BloopColors.Caution, BloopColors.Strain)
                val mins = (1..5).map { today[MetricKeys.zoneMinutes(it)]?.value }
                val top = mins.filterNotNull().maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
                for (z in 1..5) {
                    if (custom != null) {
                        ZoneBar("Zone $z", if (z < 5) "${custom[z - 1]}–${custom[z] - 1} bpm" else "${custom[4]}+ bpm", mins[z - 1], top, zoneColors[z - 1])
                        continue
                    }
                    val Z = dev.whoop4.bloop.analytics.Zones
                    val lo = if (maxBpm != null && restBpm != null) "%.0f".format(Z.lowerBpm(z, restBpm, maxBpm)) else null
                    val hi = if (maxBpm != null && restBpm != null) (if (z == 5) "max" else "%.0f".format(Z.lowerBpm(z + 1, restBpm, maxBpm) - 1)) else null
                    ZoneBar("Zone $z", if (lo != null) "$lo–$hi bpm" else "${40 + 10 * z}–${50 + 10 * z} % HRR", mins[z - 1], top, zoneColors[z - 1])
                }
                val inZones = mins.filterNotNull().sum()
                if (today[MetricKeys.STRAIN_DATA_MIN] != null) Row2("Total in zones 1–5", fmtMinutes(inZones))
            }
        }
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (pick.isToday) "Today's data" else "That day's data", style = MaterialTheme.typography.titleMedium)
                Row2("Heart rate recorded", today[MetricKeys.STRAIN_DATA_MIN]?.let { fmtMinutes(it.value) } ?: "—")
                today[MetricKeys.STRAIN_LIVE_MIN]?.takeIf { it.value >= 1 }?.let { Row2("   of which from live readings", fmtMinutes(it.value)) }
                Row2("Latest reading", today[MetricKeys.STRAIN_LAST_MS]?.let { fmtClock(it.value) } ?: "—")
                Row2("Max heart rate used", maxBpm?.let { "%.0f bpm".format(it) } ?: "—")
                today[MetricKeys.ZONE_MAX]?.method?.takeIf { it.isNotEmpty() }?.let { Row2("", it, BloopColors.Muted) }
                Row2("Resting heart rate used", restBpm?.let { "%.0f bpm".format(it) } ?: "—")
                today[MetricKeys.ZONE_REST]?.method?.takeIf { it.isNotEmpty() }?.let { Row2("", restSource(it), BloopColors.Muted) }
                if (custom != null && (maxBpm != null || restBpm != null)) Text("Your custom zones are on, so these don't change the zones or strain.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                if (maxBpm == null || restBpm == null) Text("Not known yet: enter them in Device settings → Profile, or set your date of birth and sync a night.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                MetricRow("Average heart rate", today[MetricKeys.HR_AVG]) { "%.0f bpm".format(it) }
                MetricRow("Workout load", today[MetricKeys.TRIMP]) { "%.1f".format(it) }
                MetricRow("Calories burned", today[MetricKeys.CALORIES]) { "%,.0f kcal".format(it) }
                if (app.settings.weightKg == null || app.settings.sex == null) Text("Add your weight and sex in Device settings → Profile for accurate calories (they feed strain).",
                    color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                Text("Minutes only count once the band's data is on the phone: sync after a workout (or record it with Go live). " +
                    "If strain looks off, check the max and resting heart rate used above.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                if (pick.isToday) SecondaryButton("Recalculate today", Modifier.fillMaxWidth()) { app.recomputeToday() }
            }
        }
        InfoCard("How strain works", "A model fitted to WHOOP's own strain scores. Each activity's minutes are weighted by heart-rate zone " +
            "(a minute in zone 5 counts about 12× one below zone 1) into a workout load. Day strain adds up the loads of the day's activities plus the " +
            "calories you burn outside them (from heart rate, weight, age and sex), on a 0–21 curve that gets harder to climb: a quiet day ≈ 6. " +
            "Workouts only count fully when they're activities in BLOOP (recorded, or detected and kept). " + (if (app.settings.zoneBounds != null) "Your custom zones change the time in zones shown above, not the score. " else "") +
            "Zones are heart-rate reserve too: zone 1 starts at 50 % of the way from resting to max, each zone 10 % more. " +
            "Max heart rate comes from your date of birth (208 − 0.7 × age, the Tanaka formula) unless you enter it; " +
            "an accurate max matters most, so set it in Device settings → Profile if you know it.")
    }
}

private fun restSource(method: String) = when (method) {
    "median-7-nights" -> "median of your last 7 nights"
    else -> method
}

internal fun fmtMinutes(m: Double): String {
    val t = m.toLong()
    return if (t < 60) "$t min" else "%dh %02dm".format(t / 60, t % 60)
}

// ------------------------------------------------------------------ last night's data + wake alarm

/**
 * How much of last night (18:00 yesterday to 14:00 today) is on the phone: one bar per hour, the newest
 * downloaded record, and a warning while the night is still being downloaded, so a short sleep caused by a
 * partial sync is never mistaken for a short night.
 */
@Composable
private fun LastNightData(sleepEndMs: Long?) {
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
private fun NapsCard(day: LocalDate, nightMs: Double?, dataKey: Any, onOpen: (Long) -> Unit) {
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
private fun SleepHeartRateCard(startMs: Long?, endMs: Long?) {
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

/** The wake alarm, on its own page (opened from the alarm icon at the top). Works exactly as the old Sleep-screen card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmScreen() {
    val ctx = LocalContext.current
    val app = BloopApplication.from(ctx)
    val s = app.band.status.collectAsState().value
    var enabled by remember { mutableStateOf(app.settings.alarmEnabled) }
    var days by remember { mutableStateOf(app.settings.alarmDays) }
    var lastTime by remember { mutableStateOf(days.firstNotNullOfOrNull { it } ?: app.settings.alarmMinutes ?: (7 * 60)) }
    var picking by remember { mutableStateOf<Int?>(null) }   // weekday index being edited
    var next by remember { mutableStateOf(WakeAlarm.next(ctx)) }
    fun save() {
        app.settings.alarmEnabled = enabled; app.settings.alarmDays = days
        WakeAlarm.reschedule(ctx)
        next = WakeAlarm.next(ctx)
    }
    val locale = java.util.Locale.getDefault()
    val names = java.time.DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.FULL, locale) }
    val short = java.time.DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.SHORT, locale).take(2) }
    fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

    Page {
        // ---- next buzz, and the on/off switch
        AccentCard(if (enabled && next != null) BloopColors.Sleep else BloopColors.Outline) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionLabel(if (enabled) "Next buzz" else "Alarm off")
                    Text(next?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "--:--", style = MaterialTheme.typography.displayLarge,
                        color = if (enabled && next != null) BloopColors.OnSurface else BloopColors.Muted)
                    Text(next?.format(DateTimeFormatter.ofPattern("EEEE"))?.uppercase() ?: if (enabled) "CHOOSE AT LEAST ONE DAY" else "TURN ON TO WAKE WITH THE BAND",
                        style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
                }
                Switch(enabled, onCheckedChange = { enabled = it; save() }, enabled = s.address != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = BloopColors.Sleep))
            }
        }

        // ---- one toggle per weekday
        SectionLabel("Days")
        CardBox(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (d in 0 until 7) {
                    val on = days[d] != null
                    Box(
                        Modifier.size(40.dp)
                            .background(if (on) BloopColors.Sleep else BloopColors.SurfaceHigh, androidx.compose.foundation.shape.CircleShape)
                            .clickable {
                                days = days.toMutableList().also { it[d] = if (on) null else lastTime }
                                if (!on) enabled = true
                                save()
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(short[d], color = if (on) BloopColors.Background else BloopColors.Muted, style = MaterialTheme.typography.titleMedium) }
                }
            }
        }

        // ---- the time for each chosen day; tap to change it
        if (days.any { it != null }) {
            SectionLabel("Times")
            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (d in 0 until 7) {
                        val m = days[d] ?: continue
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)
                                .clickable { picking = d }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(dev.whoop4.bloop.ui.BloopIcons.Clock, contentDescription = null, tint = BloopColors.Muted, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(names[d].uppercase(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                                color = if (enabled) BloopColors.OnSurface else BloopColors.Muted)
                            Text(hm(m), style = MaterialTheme.typography.headlineMedium, color = if (enabled) BloopColors.OnSurface else BloopColors.Muted)
                        }
                    }
                }
            }
        } else Text("Tap the days you want the band to wake you, then tap a time to change it.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)

        // ---- try it
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(if (s.buzzing) "Buzzing…" else "Test", Modifier.weight(1f), enabled = s.address != null && !s.buzzing,
                icon = dev.whoop4.bloop.ui.BloopIcons.Play) {
                BandService.ensureRunning(ctx)
                app.scope.launch { app.band.buzz("test") }
            }
            SecondaryButton("Stop", Modifier.weight(1f), enabled = s.address != null, icon = dev.whoop4.bloop.ui.BloopIcons.Stop) {
                BandService.ensureRunning(ctx); app.band.stopBuzz()
            }
        }
        InfoCard("How the alarm works", "At alarm time BLOOP connects to the band and makes it vibrate; the phone itself makes no sound. " +
            "Keep Bluetooth on and the phone near you. Try Test first.")
    }

    picking?.let { d ->
        val m = days[d] ?: lastTime
        val state = rememberTimePickerState(m / 60, m % 60, is24Hour = true)
        fun set(all: Boolean) {
            val t = state.hour * 60 + state.minute
            lastTime = t
            days = days.mapIndexed { i, v -> if (i == d || (all && v != null)) t else v }
            enabled = true; picking = null; save()
        }
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(names[d]) },
            confirmButton = { TextButton({ set(false) }) { Text("Set") } },
            dismissButton = {
                Row {
                    TextButton({ picking = null }) { Text("Cancel") }
                    if (days.count { it != null } > 1) TextButton({ set(true) }) { Text("All days") }
                }
            },
            text = { TimePicker(state) },
            containerColor = BloopColors.Surface,
        )
    }
}

private fun fmtClockDay(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))

// ------------------------------------------------------------------ pieces

@Composable
private fun MetricRow(label: String, m: MetricValueEntity?, fmt: (Double) -> String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
private fun Baseline(label: String, values: List<Double>, fmt: (Double) -> String) =
    Row2("   $label", if (values.isEmpty()) "—" else fmt(values.average()) + " (${values.size} nights)", BloopColors.Muted)

@Composable
private fun CalibratingNote(nights: Int) = Text(
    "Recovery is calibrating: ${minOf(nights, RecoveryModel.MIN_NIGHTS)} of ${RecoveryModel.MIN_NIGHTS} nights with HRV and resting heart rate so far. Wear the band to sleep and sync in the morning.",
    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium,
)

@Composable
internal fun ZoneBar(label: String, range: String, minutes: Double?, top: Double, color: Color, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.width(96.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(range, color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
    }
    Box(Modifier.weight(1f).height(10.dp).background(BloopColors.SurfaceHigh, RoundedCornerShape(5.dp))) {
        if (minutes != null && minutes > 0) Box(Modifier.fillMaxWidth((minutes / top).toFloat().coerceIn(0.02f, 1f)).height(10.dp).background(color, RoundedCornerShape(5.dp)))
    }
    Text(minutes?.let { fmtMinutes(it) } ?: "—", modifier = Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
}

/**
 * One vertical bar per day for [key], oldest on the left; days without a value are an empty slot. Tap a bar to open
 * that day (when [onPick] is set). The dashed line is the average.
 */
@Composable
private fun History(title: String, days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, key: String, color: Color, max: Double?,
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

/**
 * A section that starts closed: tap the header (title, optional [summary], chevron) to show or hide [content].
 * Used for every long list so the screens stay short.
 */
@Composable
internal fun Dropdown(title: String, summary: String? = null, titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
                      content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = titleStyle, modifier = Modifier.weight(1f),
                color = if (titleStyle == MaterialTheme.typography.titleMedium) BloopColors.OnSurface else BloopColors.Muted)
            if (summary != null) Text(summary, color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Icon(dev.whoop4.bloop.ui.BloopIcons.Chevron, contentDescription = if (open) "Hide" else "Show",
                tint = BloopColors.Muted, modifier = Modifier.padding(start = 6.dp).size(20.dp).graphicsLayer { rotationZ = turn })
        }
        androidx.compose.animation.AnimatedVisibility(open) {
            Column(Modifier.padding(top = 4.dp)) { content() }
        }
    }
}

/**
 * Recovery bands (WHOOP-style): green 67–100 % high readiness, yellow 34–66 % moderate, red 0–33 % low.
 * Judged on the rounded value shown on screen, so "67%" is always green. Null (no score) stays the neutral green.
 */
internal fun recoveryColor(pct: Double?): Color {
    val r = pct?.let { Math.round(it) } ?: return BloopColors.Recovery
    return when {
        r >= 67 -> BloopColors.Recovery
        r >= 34 -> BloopColors.Caution
        else -> BloopColors.Strain
    }
}

private fun recoveryMeaning(pct: Double): String = when (Math.round(pct)) {
    in 67..100 -> "High readiness: well rested and primed for strenuous workouts or a demanding day."
    in 34..66 -> "Moderate readiness: suited to moderate activity or steady training."
    else -> "Low readiness: rest or light recovery. Poor sleep, high prior strain, stress, alcohol or illness can cause this."
}

private fun fmtDuration(ms: Double): String {
    val m = (ms / 60_000).toLong()
    return "%dh %02dm".format(m / 60, m % 60)
}

private fun fmtClock(epochMs: Double): String =
    Instant.ofEpochMilli(epochMs.toLong()).atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

// ------------------------------------------------------------------ building blocks

@Composable
internal fun Page(scroll: ScrollState? = null, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll ?: rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content(); Spacer(Modifier.height(8.dp)) }
}

@Composable
internal fun CardBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .background(BloopColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) { content() }
}

/** A card with a coloured stripe on its left edge, for a short coaching message. */
@Composable
internal fun AccentCard(accent: Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)
        .background(BloopColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(16.dp))) {
        Box(Modifier.width(4.dp).fillMaxHeight().padding(vertical = 14.dp).background(accent, RoundedCornerShape(2.dp)))
        Box(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 16.dp)) { content() }
    }
}

/** Small spaced capitals above a section. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted, modifier = modifier)

@Composable
internal fun InfoCard(title: String, body: String) = CardBox(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(title)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = BloopColors.Muted)
    }
}

/** A Home-screen dial: ring with the score inside and a caps label under it; tap to open that tab. */
@Composable
private fun Dial(label: String, color: Color, fraction: Double?, text: String?, unit: String?, onClick: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Ring(color, 100.dp, fraction, text, unit)
        Spacer(Modifier.height(8.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.OnSurface)
    }

@Composable
private fun BigRing(label: String, color: Color, fraction: Double?, text: String?) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val unit = if (text?.endsWith("%") == true) "%" else null
        Ring(color, 210.dp, fraction, text?.removeSuffix("%"), unit)
        Spacer(Modifier.height(10.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.titleLarge, color = color.takeIf { fraction != null } ?: BloopColors.Muted,
            textAlign = TextAlign.Center)
    }

/** Ring filled to [fraction] with a soft glow; with no value it stays empty and shows "—". */
@Composable
private fun Ring(color: Color, size: Dp, fraction: Double?, text: String?, unit: String? = null) = Box(contentAlignment = Alignment.Center) {
    Canvas(Modifier.size(size)) {
        val w = this.size.minDimension * 0.075f
        val tl = Offset(w * 1.5f, w * 1.5f)
        val sz = Size(this.size.width - 3 * w, this.size.height - 3 * w)
        drawArc(Color.White.copy(alpha = 0.07f), 0f, 360f, false, style = Stroke(w), topLeft = tl, size = sz)
        if (fraction != null) {
            val sweep = 360f * fraction.toFloat().coerceIn(0f, 1f)
            drawArc(color.copy(alpha = 0.18f), -90f, sweep, false, style = Stroke(w * 2.6f, cap = StrokeCap.Round), topLeft = tl, size = sz)
            drawArc(color, -90f, sweep, false, style = Stroke(w, cap = StrokeCap.Round), topLeft = tl, size = sz)
        }
    }
    val big = size > 120.dp
    Row(verticalAlignment = Alignment.Top) {
        Text(text ?: "—", style = if (big) MaterialTheme.typography.displayLarge else MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp),
            color = if (text == null) BloopColors.Muted else BloopColors.OnSurface)
        if (text != null && unit != null) Text(unit, style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.labelSmall,
            color = BloopColors.OnSurface, modifier = Modifier.padding(top = if (big) 10.dp else 6.dp))
    }
}


// ------------------------------------------------------------------ looking at an earlier night

/**
 * Which night a Sleep / Recovery screen shows: today unless one was tapped in its history list. Held with plain
 * `remember` (not saveable), so leaving the screen and coming back always starts at today again. Back returns to
 * today first.
 */
internal class PickedDay(val scroll: ScrollState, private val scope: kotlinx.coroutines.CoroutineScope) {
    var picked by mutableStateOf<LocalDate?>(null)
        private set
    val day: LocalDate get() = picked ?: LocalDate.now()
    val isToday: Boolean get() = picked == null

    fun open(date: LocalDate) {
        picked = if (date == LocalDate.now()) null else date
        scope.launch { scroll.animateScrollTo(0) }
    }

    fun backToToday() = open(LocalDate.now())

    @Composable
    fun Banner(dayLabel: Boolean = false) {
        val p = picked ?: return
        CardBox(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (dayLabel) p.format(DateTimeFormatter.ofPattern("EEEE d MMM"))
                        else "Night of " + p.minusDays(1).format(DateTimeFormatter.ofPattern("EEE d MMM")) + " → " + p.format(DateTimeFormatter.ofPattern("EEE d MMM")),
                        style = MaterialTheme.typography.titleMedium)
                    Text(if (dayLabel) "You're looking at an earlier day." else "You're looking at an earlier night.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton({ backToToday() }) { Text("Back to today", color = BloopColors.Recovery) }
            }
        }
    }
}

@Composable
internal fun rememberPickedDay(): PickedDay {
    val scroll = rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val p = remember { PickedDay(scroll, scope) }
    BackHandler(enabled = p.picked != null && dev.whoop4.bloop.ui.LocalPageActive.current) { p.backToToday() }
    return p
}


// ------------------------------------------------------------------ sleep consistency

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
private fun ConsistencyCard(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, pick: PickedDay) {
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


// ------------------------------------------------------------------ sleep debt

/** Green under 45 min, yellow under 1.5 h, red from 1.5 h (the fitted debt tops out at 2 h 7 min). */
internal fun debtColor(ms: Long): Color = when {
    ms < 45 * 60_000L -> BloopColors.Recovery
    ms < 90 * 60_000L -> BloopColors.Caution
    else -> BloopColors.Strain
}

@Composable
private fun SleepDebtCard(days: List<Pair<LocalDate, Map<String, MetricValueEntity>>>, pick: PickedDay) {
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
