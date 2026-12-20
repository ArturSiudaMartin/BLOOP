package dev.whoop4.bloop.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.whoop4.bloop.analytics.HeartRateMax
import dev.whoop4.bloop.analytics.HrMax
import dev.whoop4.bloop.analytics.Metric
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.analytics.valueOrNull
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.analytics.Zones
import dev.whoop4.bloop.app.Activities
import dev.whoop4.bloop.app.ActivityType
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.app.Tcx
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.SampleSource
import dev.whoop4.bloop.ui.ActivityIcon
import dev.whoop4.bloop.ui.ActivityIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.togetherWith
import dev.whoop4.bloop.ui.BloopIcons
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.ceil

/*
 * Activity sessions: a time range with an activity type (recorded now, or added afterwards) whose heart rate is read
 * from the band-stored samples plus live readings for any gaps. Nothing is copied: the numbers update as syncs bring
 * data in.
 */

private const val GAP_MS = 60_000L   // a longer gap in the data breaks the chart line
private const val MAX_DT_MS = 5_000L // a sample counts for the time until the next one, at most this
private val ZONE_COLORS = listOf(BloopColors.Muted, BloopColors.Sleep, BloopColors.Recovery, BloopColors.Caution, BloopColors.Strain)

data class SessionStats(val avg: Double, val max: Int, val min: Int, val minutesWithData: Double, val zoneMinutes: List<Double>?)

/** Simple stats over the samples (≈1 per second). Zones only when bpm bounds or a max HR are known. */
internal fun sessionStats(hr: List<HrPoint>, zoneOf: ((Int) -> Int)?): SessionStats? {
    if (hr.isEmpty()) return null
    val zones = DoubleArray(6)
    var covered = 0L
    for (i in hr.indices) {
        val next = if (i + 1 < hr.size) hr[i + 1].tsMs else hr[i].tsMs + 1000
        val dt = (next - hr[i].tsMs).coerceIn(0, MAX_DT_MS)
        covered += dt
        zoneOf?.let { zones[it(hr[i].hr)] += dt / 60_000.0 }
    }
    return SessionStats(hr.map { it.hr }.average(), hr.maxOf { it.hr }, hr.minOf { it.hr }, covered / 60_000.0, zoneOf?.let { zones.toList() })
}

private fun ActivitySessionEntity.title() = name ?: Activities.of(type).label

// ------------------------------------------------------------------ on the Live screen

/** Start / end a session, add a past one, and the list of sessions. */
@Composable
internal fun SessionsSection(granted: Boolean, onOpen: (Long) -> Unit) {
    val ctx = LocalContext.current
    val app = remember { BloopApplication.from(ctx) }
    val s by app.band.status.collectAsState()
    val running by app.db.activities().observeRunning().collectAsState(initial = null)
    val all by app.db.activities().observeAll().collectAsState(initial = emptyList())
    var picking by remember { mutableStateOf(false) }
    var addingPast by remember { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }
    val recent = all.map { it.type }.distinct().filter { it != "workout" && it != Activities.GENERIC }.take(4).map { Activities.of(it) }

    // ---- a running activity, or the two ways to add one
    val r = running
    if (r != null) {
        AccentCard(BloopColors.Exertion) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconDisc(Activities.of(r.type), BloopColors.Exertion, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        SectionLabel("In progress")
                        Text(r.title(), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(elapsed(now - r.startUtcMs), style = MaterialTheme.typography.headlineMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("View", Modifier.weight(1f), icon = BloopIcons.Open) { onOpen(r.id) }
                    SecondaryButton("End", Modifier.weight(1f), icon = BloopIcons.Stop) {
                        app.scope.launch {
                            app.db.activities().update(r.copy(endUtcMs = System.currentTimeMillis()))
                            if (app.settings.sessionStartedLive) { app.settings.sessionStartedLive = false; app.band.stopLive() }
                            app.recomputeToday()
                        }
                    }
                }
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ActionTile("Start", BloopIcons.Play, BloopColors.Exertion, s.address != null, Modifier.weight(1f)) { picking = true }
            ActionTile("Add past", BloopIcons.Clock, BloopColors.Sleep, s.address != null, Modifier.weight(1f)) { addingPast = true }
        }
    }

    // ---- the day's activities: swipe this box (or tap ‹ ›) to change day
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var shown by remember { mutableStateOf(today) }
    if (shown > today) shown = today
    val done = all.filter { it.endUtcMs != null }
    // Earliest first, in the order they happened during the day.
    val ofDay = done.filter { Instant.ofEpochMilli(it.startUtcMs).atZone(zone).toLocalDate() == shown }.sortedBy { it.startUtcMs }
    val oldest = done.minOfOrNull { Instant.ofEpochMilli(it.startUtcMs).atZone(zone).toLocalDate() }
    CardBox(Modifier.fillMaxWidth().pointerInput(Unit) {
        // Swipe right for the day before, left for the day after (never past today). Consumed here, so the
        // page swipe doesn't also fire.
        var drag = 0f
        detectHorizontalDragGestures(
            onDragStart = { drag = 0f },
            onDragEnd = {
                val step = 60.dp.toPx()
                if (drag > step) shown = shown.minusDays(1)
                else if (drag < -step && shown < LocalDate.now(zone)) shown = shown.plusDays(1)
            },
        ) { change, dx -> change.consume(); drag += dx }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("Activities")
                    Text(dayLabel(shown).uppercase(), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.clickable(enabled = shown != today) { shown = today })
                }
                androidx.compose.material3.IconButton({ shown = shown.minusDays(1) }) {
                    Icon(BloopIcons.Back, contentDescription = "Day before", tint = BloopColors.Muted)
                }
                androidx.compose.material3.IconButton({ shown = shown.plusDays(1) }, enabled = shown < today) {
                    Icon(BloopIcons.Open, contentDescription = "Day after", tint = if (shown < today) BloopColors.Muted else BloopColors.Outline)
                }
            }
            androidx.compose.animation.AnimatedContent(shown to ofDay, label = "day", transitionSpec = {
                val dir = if (targetState.first > initialState.first) 1 else -1
                (androidx.compose.animation.slideInHorizontally { dir * it / 2 } + androidx.compose.animation.fadeIn()) togetherWith
                    (androidx.compose.animation.slideOutHorizontally { -dir * it / 2 } + androidx.compose.animation.fadeOut())
            }) { (day, list) ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.isEmpty()) {
                        Text(if (oldest == null) "No activities yet." else if (day < oldest) "No activities before ${dayLabel(oldest)}." else "No activities.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        val total = list.sumOf { (it.endUtcMs ?: it.startUtcMs) - it.startUtcMs }
                        Text("${list.size} · ${elapsed(total)}", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                        list.forEach { a -> ActivityCard(app, a) { onOpen(a.id) } }
                    }
                }
            }
        }
    }

    if (picking) ActivityPicker(recent, onDismiss = { picking = false }) { type ->
        picking = false
        app.scope.launch {
            val t = System.currentTimeMillis()
            val id = app.db.activities().insert(ActivitySessionEntity(
                deviceAddress = s.address, type = type.key, origin = "MANUAL", startUtcMs = t, createdAtUtcMs = t,
            ))
            // No Live for a nap: only the band's own recording has the motion that sleep is scored from.
            if (type.key != Activities.NAP && granted && !app.band.status.value.liveRequested && !app.band.status.value.syncing) {
                BandService.ensureRunning(ctx)
                app.band.startLive()
                app.settings.sessionStartedLive = true
            }
            withContext(Dispatchers.Main) { onOpen(id) }   // navigation must run on the main thread
        }
    }
    if (addingPast) PastSessionDialog(recent, onDismiss = { addingPast = false }) { type, name, from, to ->
        addingPast = false
        shown = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        app.scope.launch {
            val id = app.db.activities().insert(ActivitySessionEntity(
                deviceAddress = s.address, type = type.key, origin = "MANUAL", startUtcMs = from, endUtcMs = to,
                name = name, createdAtUtcMs = System.currentTimeMillis(),
            ))
            app.recomputeFrom(from)
            withContext(Dispatchers.Main) { onOpen(id) }   // navigation must run on the main thread
        }
    }
}

// ------------------------------------------------------------------ session detail

@Composable
fun SessionScreen(id: Long, onClosed: () -> Unit, onUploadStrava: (Long) -> Unit = {}) {
    val ctx = LocalContext.current
    val app = BloopApplication.from(ctx)
    val session by remember(id) { app.db.activities().observe(id) }.collectAsState(initial = null)
    LaunchedEffect(id) { app.autoWorkouts.markSeen(listOf(id)) }   // opened: no pop-up for it any more
    val address = app.band.status.collectAsState().value.address
    val maxFlow = remember(address) { address?.let { app.db.metrics().observe(it, MetricKeys.ZONE_MAX, 1) } ?: flowOf(emptyList()) }
    val storedMax by maxFlow.collectAsState(initial = emptyList())
    val restFlow = remember(address) { address?.let { app.db.metrics().observe(it, MetricKeys.ZONE_REST, 1) } ?: flowOf(emptyList()) }
    val storedRest by restFlow.collectAsState(initial = emptyList())
    val latestSample by remember(address) {
        address?.let { app.db.samples().observeLatest(it, SampleSource.HISTORICAL) } ?: flowOf(null)
    }.collectAsState(initial = null)
    val stravaAthlete by app.strava.athlete.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    var editingDistance by remember { mutableStateOf(false) }
    var editingEffort by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var changingType by remember { mutableStateOf(false) }
    var editingTimes by remember { mutableStateOf(false) }
    var selectedZone by remember { mutableStateOf<Int?>(null) }
    var stravaState by remember { mutableStateOf<String?>(null) }
    var stravaBusy by remember { mutableStateOf(false) }
    // Re-read on return from the in-app Strava page, which stores the new activity's ID.
    val resumed = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    var stravaId by remember(id, resumed) { mutableStateOf(app.settings.stravaActivity(id)) }

    val a = session ?: return Page { Text("Loading…", color = BloopColors.Muted) }
    // Which of your own figures the effort tile shows: pace (or speed) or watts.
    var showWatts by remember(a.id) { mutableStateOf(a.speedMps == null && a.powerWatts != null) }
    val type = Activities.of(a.type)
    val device = a.deviceAddress ?: address
    val running = a.endUtcMs == null
    // Reload when the session changes, new band data arrives, and every 5 s while it is running.
    val hr by produceState(emptyList<HrPoint>(), a, device, latestSample) {
        if (device == null) return@produceState
        do {
            value = app.analytics.heartRate(device, a.startUtcMs, a.endUtcMs ?: System.currentTimeMillis())
            if (running) delay(5_000)
        } while (running)
    }
    val custom = app.settings.zoneBounds
    val maxHr = app.settings.maxHr?.toDouble() ?: app.settings.age?.let { HeartRateMax.tanaka(it).bpm } ?: storedMax.firstOrNull()?.value
    val restHr = app.settings.restingHr?.toDouble() ?: storedRest.firstOrNull()?.value
    val zoneOf: ((Int) -> Int)? = when {
        custom != null -> { h -> Zones.ofBounds(h, custom) }
        maxHr != null && restHr != null -> { h -> Zones.zone(h, restHr, maxHr) }
        maxHr != null -> { h -> Zones.ofMax(h, maxHr) }
        else -> null
    }
    val stats = remember(hr, custom, maxHr, restHr) { sessionStats(hr, zoneOf) }
    val end = a.endUtcMs ?: System.currentTimeMillis()
    val strainResult = remember(hr, maxHr, restHr, custom, type) {
        Strain.of(hr, a.startUtcMs, end + 1,
            restHr?.let { Metric.Derived(it, "stored", 1.0) } ?: Metric.Missing("no resting HR"),
            maxHr?.let { HrMax(it, "stored", 1.0) }, custom, app.settings.scoreParams).valueOrNull
    }
    val activityStrain = strainResult?.score
    val isNap = a.type == Activities.NAP
    val nap by produceState<dev.whoop4.bloop.analytics.NapScorer.Result?>(null, a, device, latestSample) {
        value = if (isNap && !running && device != null) app.analytics.nap(device, a) else null
    }

    Page {
        Row(Modifier.fillMaxWidth().clickable { changingType = true }, verticalAlignment = Alignment.CenterVertically) {
            ActivityIcon(type, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title(), style = MaterialTheme.typography.headlineMedium)
                Text((if (a.name != null) type.label + " · " else "") + dayLabel(Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault()).toLocalDate()) + " · " + clock(a.startUtcMs) + "–" +
                    (a.endUtcMs?.let(::clock) ?: "now") + " · " + elapsed(end - a.startUtcMs),
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            Text("Change", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
        }
        if (a.type == Activities.GENERIC) CardBox(Modifier.fillMaxWidth().clickable { changingType = true }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Detected automatically", style = MaterialTheme.typography.titleMedium)
                Text("BLOOP saw your heart rate stay in zone 1 or above for this time. What was it?",
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                PrimaryButton("Choose activity type") { changingType = true }
            }
        }
        if (isNap) CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Asleep", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(nap?.let { fmtMinutes(it.asleepMs / 60_000.0) } ?: "—", style = MaterialTheme.typography.headlineMedium, color = BloopColors.Sleep)
                }
                Text((if (a.origin == "AUTO") "Detected automatically. If it wasn't a nap, tap Change at the top or delete it. " else "") +
                    (if (nap?.scored == false) "There's no movement data from the band for this time yet, so all of it counts as asleep. " else "") +
                    (if (nap?.asleepMs == 0L) "The band recorded you moving all through this time, so none of it counts as sleep. Check the times if that's wrong."
                        else "It counts in your sleep data and lowers the sleep you need that night. It isn't scored as a workout."),
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        // Strain ("14.9") needs a character more than the BPM tiles, so it gets a wider share of the row.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile("Avg", stats?.let { "%.0f".format(it.avg) }, Modifier.weight(1f))
            StatTile("Max", stats?.max?.toString(), Modifier.weight(1f))
            StatTile("Min", stats?.min?.toString(), Modifier.weight(1f))
            if (!isNap) StatTile("Strain", activityStrain?.let { "%.1f".format(it) }, Modifier.weight(1.3f), unit = "")
        }
        // Distance, and your own pace / speed or watts (set under Effort: your figure, so warm-up and cool-down don't
        // drag it down). Without a set pace, the pace comes from distance ÷ the whole session.
        if (!isNap) run {
            val unit = type.paceUnit
            val sessionEnd = a.endUtcMs ?: System.currentTimeMillis()
            val derived = a.distanceMeters?.takeIf { it > 0 }?.let { it / ((sessionEnd - a.startUtcMs) / 1000.0).coerceAtLeast(1.0) }
            val speed = a.speedMps ?: derived
            val hasEffort = speed != null || a.powerWatts != null
            if (a.distanceMeters != null || hasEffort) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    a.distanceMeters?.let { m -> StatTile("Distance", "%.2f".format(m / 1000), Modifier.weight(1f), unit = " KM") }
                    if (hasEffort) {
                        val label = if (showWatts) "Watts" else if (unit.isSplit) (if (a.speedMps != null) "Pace" else "Avg pace") else "Speed"
                        StatTile(label, if (showWatts) a.powerWatts?.let { "%.0f".format(it) } else speed?.let(unit::format),
                            Modifier.weight(1f).clickable { showWatts = !showWatts }, unit = if (showWatts) " W" else unit.suffix)
                    }
                }
                if (hasEffort) EffortToggle(showWatts, if (unit.isSplit) "Pace" else "Speed") { showWatts = it }
            }
        }
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Heart rate", style = MaterialTheme.typography.titleMedium)
                if (stats == null) Text(
                    if (device == null) "Choose your band on the Device screen first."
                    else "No heart rate for this time yet. Run Sync now on the Device screen to download it from the band.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium,
                )
                else {
                    HrChart(hr, a.startUtcMs, end, stats.avg, zoneOf, selectedZone)
                    Text("Touch and hold the chart (or tap it) to see the time and heart rate. Dashed line: average. Gaps: no data.",
                        color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                    Row2("Heart rate recorded", fmtMinutes(stats.minutesWithData) + " of " + fmtMinutes((end - a.startUtcMs) / 60_000.0))
                }
            }
        }
        if (!isNap) stats?.zoneMinutes?.let { mins ->
            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Time in heart-rate zones", style = MaterialTheme.typography.titleMedium)
                    Text("Tap a zone to highlight it on the chart.", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                    val top = mins.drop(1).maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
                    for (z in 1..5) {
                        val range = if (custom != null) (if (z < 5) "${custom[z - 1]}–${custom[z] - 1} bpm" else "${custom[4]}+ bpm")
                            else "%.0f–%s bpm".format(maxHr!! * Zones.lowerFraction(z), if (z == 5) "max" else "%.0f".format(maxHr * Zones.lowerFraction(z + 1) - 1))
                        val sel = selectedZone == z
                        ZoneBar("Zone $z", range, mins[z], top, ZONE_COLORS[z - 1],
                            Modifier.background(if (sel) BloopColors.SurfaceHigh else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { selectedZone = if (sel) null else z }.padding(horizontal = 6.dp, vertical = 6.dp))
                    }
                }
            }
        }

        // ---- export
        if (!isNap) CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Export", style = MaterialTheme.typography.titleMedium)
                when {
                    running -> Text("End the activity first.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    stats == null -> Text("Nothing to export until there is heart-rate data.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                    stravaAthlete == null -> {
                        PrimaryButton("Strava", color = Color(0xFFFC5200), icon = BloopIcons.Upload) { onUploadStrava(a.id) }
                        Text("Opens Strava's upload page inside BLOOP: sign in once, tap Choose files and BLOOP gives it this activity, then tap Save & View. " +
                            "Strava doesn't allow apps to press that last button for you without its paid developer access.",
                            color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                        TextButton({ uploadHelper(ctx, a, hr, stats)?.let { stravaState = it } }) { Text("Use the browser instead", color = BloopColors.Muted) }
                    }
                    stravaId != null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("On Strava", color = BloopColors.Recovery)
                            Spacer(Modifier.width(6.dp))
                            Icon(ActivityIcons.Check, contentDescription = null, tint = BloopColors.Recovery, modifier = Modifier.size(18.dp))
                        }
                        SecondaryButton("Open in Strava", Modifier.fillMaxWidth(), icon = BloopIcons.Open) {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.strava.com/activities/$stravaId")))
                        }
                    }
                    else -> PrimaryButton(if (stravaBusy) "Uploading…" else "Strava", enabled = !stravaBusy, color = Color(0xFFFC5200), icon = BloopIcons.Upload) {
                        stravaBusy = true; stravaState = null
                        app.scope.launch {
                            app.strava.upload(a, hr) { stravaState = it }
                                .onSuccess { app.settings.setStravaActivity(a.id, it); stravaId = it; stravaState = null }
                                .onFailure { stravaState = "Upload failed: ${it.message}" }
                            stravaBusy = false
                        }
                    }
                }
                stravaState?.let { Text(it, color = if (it.startsWith("Upload failed")) BloopColors.Strain else BloopColors.Muted, style = MaterialTheme.typography.bodyMedium) }
                if (!running && stats != null) SecondaryButton("Share file", Modifier.fillMaxWidth(), icon = BloopIcons.Share) { shareTcx(ctx, a, hr) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolButton("Times", BloopIcons.Clock, Modifier.weight(1f)) { editingTimes = true }
            ToolButton("Name", BloopIcons.Edit, Modifier.weight(1f)) { renaming = true }
            if (!isNap) ToolButton("Distance", BloopIcons.Ruler, Modifier.weight(1f)) { editingDistance = true }
            if (!isNap) ToolButton("Effort", BloopIcons.Bolt, Modifier.weight(1f)) { editingEffort = true }
            ToolButton("Delete", BloopIcons.Trash, Modifier.weight(1f), BloopColors.Strain) { deleting = true }
        }
        Text("Only the activity's times are saved; its heart rate comes from your synced band data, so it fills in after a sync.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
    }

    if (changingType) ActivityPicker(emptyList(), onDismiss = { changingType = false }) { t ->
        changingType = false
        app.scope.launch { app.db.activities().update(a.copy(type = t.key)); app.recomputeFrom(a.startUtcMs) }
    }
    if (editingTimes) EditTimesDialog(a, onStrava = stravaId != null, onDismiss = { editingTimes = false }) { from, to ->
        editingTimes = false
        app.scope.launch {
            app.db.activities().update(a.copy(startUtcMs = from, endUtcMs = to))
            app.recomputeFrom(minOf(from, a.startUtcMs))   // strain of the old and the new days
        }
    }
    if (renaming) NameDialog("Rename", "Save", initial = a.name.orEmpty(), placeholder = type.label, onDismiss = { renaming = false }) { name ->
        renaming = false
        app.scope.launch { app.db.activities().update(a.copy(name = name)) }
    }
    if (editingEffort) EffortDialog(type.paceUnit, a.powerWatts, a.speedMps, onDismiss = { editingEffort = false }) { w, v ->
        editingEffort = false
        if (w != null && v == null) showWatts = true else if (v != null && w == null) showWatts = false
        app.scope.launch { app.db.activities().update(a.copy(powerWatts = w, speedMps = v)) }
    }
    if (editingDistance) DistanceDialog(a.distanceMeters, uploaded = stravaId != null, onDismiss = { editingDistance = false }) { m ->
        editingDistance = false
        app.scope.launch { app.db.activities().update(a.copy(distanceMeters = m)) }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this activity?") },
        text = { Text("Only the activity is removed from BLOOP (not from Strava). Its heart-rate data stays on the phone.") },
        confirmButton = { TextButton({ deleting = false; app.scope.launch { app.db.activities().delete(a.id); app.autoWorkouts.rejected(a); app.settings.setStravaActivity(a.id, null); app.recomputeFrom(a.startUtcMs) }; onClosed() }) { Text("Delete", color = BloopColors.Strain) } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

/** Strava's upload helper page on the GitHub Pages site (web/strava.html). */
private const val STRAVA_HELPER = "https://artursiudamartin.github.io/BLOOP/web/strava.html"

/**
 * Saves the activity as a .tcx in Downloads/Bloop and opens the upload helper page with its details.
 * Returns an error message, or null when the page was opened.
 */
private fun uploadHelper(ctx: Context, a: ActivitySessionEntity, hr: List<HrPoint>, stats: SessionStats?): String? {
    if (android.os.Build.VERSION.SDK_INT < 29) { shareTcx(ctx, a, hr); return null }   // no MediaStore Downloads before Android 10
    val type = Activities.of(a.type)
    val date = Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val name = "bloop-${type.key}-$date-${a.id}.tcx"
    val saved = runCatching {
        val r = ctx.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.garmin.tcx+xml")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Bloop")
        }
        // Replace an earlier save of the same activity instead of piling up "name (1).tcx" copies.
        r.delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name))
        val uri = r.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("could not create the file")
        r.openOutputStream(uri)!!.use { it.write(Tcx.build(a, hr, type).toByteArray()) }
    }
    saved.exceptionOrNull()?.let { return "Couldn't save the file: ${it.message}" }
    val end = a.endUtcMs ?: a.startUtcMs
    val sport = type.strava.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
    val url = Uri.parse(STRAVA_HELPER).buildUpon()
        .appendQueryParameter("file", name)
        .appendQueryParameter("title", a.title())
        .appendQueryParameter("sport", sport)
        .appendQueryParameter("when", dayLabel(date) + ", " + clock(a.startUtcMs) + "–" + clock(end))
        .appendQueryParameter("dur", elapsed(end - a.startUtcMs))
        .apply { stats?.let { appendQueryParameter("avg", "%.0f".format(it.avg)); appendQueryParameter("max", it.max.toString()) } }
        .build()
    ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return null
}

private fun shareTcx(ctx: Context, a: ActivitySessionEntity, hr: List<HrPoint>) {
    val type = Activities.of(a.type)
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val date = Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val f = File(dir, "bloop-${type.key}-$date-${a.id}.tcx").apply { writeText(Tcx.build(a, hr, type)) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    val send = Intent(Intent.ACTION_SEND).setType("application/vnd.garmin.tcx+xml").putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, a.title()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Share TCX file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
internal fun StatTile(label: String, value: String?, modifier: Modifier, unit: String = " BPM") = CardBox(modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        // One line always: on a narrow phone the text shrinks instead of wrapping "14.9" after the point.
        Text(value ?: "—", style = MaterialTheme.typography.headlineMedium, color = if (value == null) BloopColors.Muted else BloopColors.OnSurface,
            maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.headlineMedium.fontSize))
        Text(label.uppercase() + unit, style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted, maxLines = 1, softWrap = false)
    }
}

/**
 * Heart rate over the session, averaged into time buckets; gaps over a minute break the line. Touch and hold (or tap)
 * shows the nearest sample's time and bpm. With [selectedZone], the parts in that zone are coloured and shaded.
 * [shade] ranges (e.g. awake periods of a night) are drawn as light bands behind the line.
 */
@Composable
internal fun HrChart(hr: List<HrPoint>, from: Long, to: Long, avg: Double, zoneOf: ((Int) -> Int)?, selectedZone: Int?,
                     shade: List<Pair<Long, Long>> = emptyList(), shadeColor: Color = BloopColors.Caution) {
    val tm = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall.copy(color = BloopColors.Muted)
    val tipStyle = MaterialTheme.typography.labelSmall.copy(color = BloopColors.OnSurface)
    val n = 300
    val span = (to - from).coerceAtLeast(1)
    val buckets = remember(hr, from, to) {
        val sum = DoubleArray(n); val cnt = IntArray(n)
        for (p in hr) {
            val i = (((p.tsMs - from).toDouble() / span) * n).toInt().coerceIn(0, n - 1)
            sum[i] += p.hr; cnt[i]++
        }
        List(n) { if (cnt[it] > 0) (sum[it] / cnt[it]).toFloat() else null }
    }
    val times = remember(hr) { LongArray(hr.size) { hr[it].tsMs } }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val lo = (hr.minOf { it.hr } - 5).coerceAtLeast(0).toFloat()
    val hi = (hr.maxOf { it.hr } + 5).toFloat()
    val tipFmt = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }

    val shield = dev.whoop4.bloop.ui.LocalSwipeShield.current
    Canvas(
        Modifier.fillMaxWidth().height(220.dp)
            // A touch that starts on the chart belongs to the chart until the finger lifts: no swipe-back, no tab change.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); shield.touched = true } }
            // Sliding sideways along it scrubs the readout straight away (and keeps the drag from the tab pager);
            // up-and-down still scrolls the page.
            .pointerInput(hr) {
                detectHorizontalDragGestures(
                    onDragStart = { touchX = it.x },
                    onDragEnd = { touchX = null },
                    onDragCancel = { touchX = null },
                ) { change, _ -> touchX = change.position.x; change.consume() }
            }
            .pointerInput(hr) { detectTapGestures(onTap = { touchX = if (touchX == null) it.x else null }) },
    ) {
        val left = 30.dp.toPx(); val top = 26.dp.toPx(); val bottom = 18.dp.toPx()
        val w = size.width - left; val h = size.height - top - bottom
        fun y(v: Float) = top + h - (v - lo) / (hi - lo) * h
        fun x(t: Long) = left + (t - from).toFloat() / span * w
        fun bx(i: Int) = left + (i + 0.5f) / n * w
        val bucketMs = span.toDouble() / n
        val inZone = { v: Float -> selectedZone != null && zoneOf != null && zoneOf(v.toInt()) == selectedZone }

        // horizontal grid with bpm labels
        val step = listOf(5f, 10f, 20f, 25f, 50f).first { (hi - lo) / it <= 5 }
        var g = ceil(lo / step) * step
        while (g <= hi) {
            drawLine(BloopColors.Outline, Offset(left, y(g)), Offset(size.width, y(g)), 1f)
            drawText(tm, "%.0f".format(g), Offset(0f, y(g) - 7.dp.toPx()), label)
            g += step
        }
        // time labels: start, middle, end
        for ((t, anchor) in listOf(from to 0f, (from + span / 2) to 0.5f, to to 1f)) {
            val m = tm.measure(clock(t), label)
            drawText(m, topLeft = Offset((x(t) - m.size.width * anchor).coerceIn(left, size.width - m.size.width), size.height - m.size.height))
        }

        for ((a, b) in shade) {
            val xa = x(a.coerceIn(from, to)); val xb = x(b.coerceIn(from, to))
            if (xb > xa) drawRect(shadeColor.copy(alpha = 0.16f), Offset(xa, top), Size(xb - xa, h))
        }
        val zoneColor = selectedZone?.let { ZONE_COLORS[it - 1] }
        // shade the time spent in the selected zone
        if (zoneColor != null) buckets.forEachIndexed { i, v ->
            if (v != null && inZone(v)) drawRect(zoneColor.copy(alpha = 0.14f), Offset(left + i.toFloat() / n * w, top), Size(w / n + 0.5f, h))
        }
        // the heart-rate line (dimmed while a zone is selected), then the selected zone's parts on top
        fun line(keep: (Float) -> Boolean, color: Color, width: Float) {
            val path = Path()
            var last = -1
            buckets.forEachIndexed { i, v ->
                if (v == null || !keep(v)) { if (v != null) last = -1; return@forEachIndexed }
                val start = last < 0 || (i - last) * bucketMs > GAP_MS
                if (start) { path.moveTo(bx(i), y(v)); drawCircle(color, width / 2, Offset(bx(i), y(v))) } else path.lineTo(bx(i), y(v))
                last = i
            }
            drawPath(path, color, style = Stroke(width, join = StrokeJoin.Round, cap = StrokeCap.Round))
        }
        line({ true }, if (zoneColor != null) BloopColors.Live.copy(alpha = 0.3f) else BloopColors.Live, 2.dp.toPx())
        if (zoneColor != null) line(inZone, zoneColor, 3.dp.toPx())
        // average
        drawLine(BloopColors.OnSurface.copy(alpha = 0.6f), Offset(left, y(avg.toFloat())), Offset(size.width, y(avg.toFloat())), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))

        // touch read-out: the nearest real sample to the finger
        val tx = touchX
        if (tx != null && times.isNotEmpty()) {
            val t = from + ((tx - left) / w * span).toLong()
            var i = java.util.Arrays.binarySearch(times, t).let { if (it >= 0) it else (-it - 1) }
            if (i >= times.size || (i > 0 && abs(times[i - 1] - t) < abs(times[i] - t))) i = (i - 1).coerceAtLeast(0)
            val p = hr[i]
            val near = abs(p.tsMs - t) <= maxOf(GAP_MS / 2, (bucketMs * 2).toLong())
            val px = if (near) x(p.tsMs) else tx.coerceIn(left, size.width)
            drawLine(BloopColors.OnSurface.copy(alpha = 0.7f), Offset(px, top), Offset(px, top + h), 1.dp.toPx())
            val text = Instant.ofEpochMilli(if (near) p.tsMs else t).atZone(ZoneId.systemDefault()).format(tipFmt) +
                if (near) "   ${p.hr} bpm" + (zoneOf?.let { z -> z(p.hr).takeIf { it > 0 }?.let { "  · zone $it" } } ?: "") else "   no data"
            if (near) {
                drawCircle(BloopColors.Background, 5.dp.toPx(), Offset(px, y(p.hr.toFloat())))
                drawCircle(zoneOf?.let { z -> ZONE_COLORS.getOrNull(z(p.hr) - 1) } ?: BloopColors.Live, 3.5.dp.toPx(), Offset(px, y(p.hr.toFloat())))
            }
            val m = tm.measure(text, tipStyle)
            val pad = 6.dp.toPx()
            val bw = m.size.width + 2 * pad; val bh = m.size.height + pad
            val bxl = (px - bw / 2).coerceIn(0f, size.width - bw)
            drawRoundRect(BloopColors.SurfaceHigh, Offset(bxl, 0f), Size(bw, bh), CornerRadius(6.dp.toPx()))
            drawText(m, topLeft = Offset(bxl + pad, pad / 2))
        }
    }
}

// ------------------------------------------------------------------ dialogs

/** Activity list like a sports app's: search, recently used first, then everything. */
/** A small icon-over-label button for a row of tools. */
@Composable
private fun ToolButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, tint: Color = BloopColors.OnSurface,
                       onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(12.dp)).background(BloopColors.Surface.copy(alpha = 0.92f)).clickable(onClick = onClick).padding(vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
}

/** A big square-ish button: icon in a coloured disc above a caps label. */
@Composable
private fun ActionTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, enabled: Boolean,
                       modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(BloopColors.Surface.copy(alpha = 0.92f))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(52.dp).background(color.copy(alpha = if (enabled) 0.18f else 0.06f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (enabled) color else BloopColors.Muted, modifier = Modifier.size(24.dp))
        }
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = if (enabled) BloopColors.OnSurface else BloopColors.Muted)
    }
}

/** An activity's icon in a tinted circle. */
@Composable
internal fun IconDisc(type: ActivityType, color: Color, size: androidx.compose.ui.unit.Dp) =
    Box(Modifier.size(size).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(ActivityIcons.of(type), contentDescription = type.label, tint = color, modifier = Modifier.size(size * 0.5f))
    }

/**
 * One finished activity: icon, name, times, and its strain and duration on the right. Swiping it left uncovers a
 * bin at its end; tapping the bin asks before deleting. A rightward swipe on a closed card is left alone, so it still
 * changes the day like the rest of the box.
 */
@Composable
private fun ActivityCard(app: BloopApplication, a: ActivitySessionEntity, onClick: () -> Unit) {
    val endMs = a.endUtcMs ?: return
    val isNap = a.type == Activities.NAP
    val strain by produceState<Double?>(null, a) { value = if (isNap) null else runCatching { activityStrain(app, a) }.getOrNull() }
    val bandAddress = app.band.status.collectAsState().value.address
    val asleepMs by produceState<Long?>(null, a, bandAddress) {
        value = if (isNap) (a.deviceAddress ?: bandAddress)?.let { app.analytics.nap(it, a).asleepMs } else null
    }
    val reveal = with(androidx.compose.ui.platform.LocalDensity.current) { 72.dp.toPx() }
    val offset = remember(a.id) { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        // The bin, under the card's right end.
        Box(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(60.dp).clip(RoundedCornerShape(12.dp))
                .background(BloopColors.Strain.copy(alpha = 0.2f)).clickable { confirming = true },
            contentAlignment = Alignment.Center,
        ) { Icon(BloopIcons.Trash, contentDescription = "Delete", tint = BloopColors.Strain, modifier = Modifier.size(22.dp)) }

        Row(
            Modifier.offset { androidx.compose.ui.unit.IntOffset(offset.value.toInt(), 0) }.fillMaxWidth()
                .pointerInput(a.id) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f; var dy = 0f
                        var dragging = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            val d = ch.positionChange()
                            if (!dragging) {
                                dx += d.x; dy += d.y
                                val slop = viewConfiguration.touchSlop
                                if (abs(dy) > slop && abs(dy) > abs(dx)) break          // a scroll: not ours
                                if (abs(dx) > slop) {
                                    if (dx < 0 || offset.value < 0f) dragging = true else break   // right on a closed card: day swipe
                                }
                            }
                            if (dragging) {
                                ch.consume()
                                val to = (offset.value + d.x).coerceIn(-reveal, 0f)
                                scope.launch { offset.snapTo(to) }
                            }
                        }
                        if (dragging) scope.launch { offset.animateTo(if (offset.value < -reveal / 2) -reveal else 0f) }
                    }
                }
                .clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)
                .clickable { if (offset.value != 0f) scope.launch { offset.animateTo(0f) } else onClick() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconDisc(Activities.of(a.type), if (isNap) BloopColors.Sleep else BloopColors.Exertion, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(clock(a.startUtcMs) + "–" + clock(endMs) + " · " + elapsed(endMs - a.startUtcMs),
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (isNap) Text(asleepMs?.let { fmtMinutes(it / 60_000.0) } ?: "—", style = MaterialTheme.typography.headlineMedium, color = BloopColors.Sleep)
                else Text(strain?.let { "%.1f".format(it) } ?: "—", style = MaterialTheme.typography.headlineMedium,
                    color = if (strain != null) BloopColors.Exertion else BloopColors.Muted)
                Text(if (isNap) "ASLEEP" else "STRAIN", style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
            }
        }
    }

    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false; scope.launch { offset.animateTo(0f) } },
        title = { Text("Delete ${a.title()}?") },
        text = { Text("Only the activity is removed from BLOOP (not from Strava). Its heart-rate data stays on the phone.") },
        confirmButton = {
            TextButton({
                confirming = false
                app.scope.launch {
                    app.db.activities().delete(a.id); app.autoWorkouts.rejected(a)
                    app.settings.setStravaActivity(a.id, null); app.recomputeFrom(a.startUtcMs)
                }
            }) { Text("Delete", color = BloopColors.Strain) }
        },
        dismissButton = { TextButton({ confirming = false; scope.launch { offset.animateTo(0f) } }) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

/** The same strain the activity screen shows: its heart rate on the day's resting / max heart rate. */
private suspend fun activityStrain(app: BloopApplication, a: ActivitySessionEntity): Double? {
    val device = a.deviceAddress ?: app.band.status.value.address ?: return null
    val end = a.endUtcMs ?: return null
    val hr = app.analytics.heartRate(device, a.startUtcMs, end)
    if (hr.isEmpty()) return null
    val maxHr = app.settings.maxHr?.toDouble() ?: app.settings.age?.let { HeartRateMax.tanaka(it).bpm }
        ?: app.db.metrics().observe(device, MetricKeys.ZONE_MAX, 1).first().firstOrNull()?.value
    val restHr = app.settings.restingHr?.toDouble() ?: app.db.metrics().observe(device, MetricKeys.ZONE_REST, 1).first().firstOrNull()?.value
    val type = Activities.of(a.type)
    return Strain.of(hr, a.startUtcMs, end + 1,
        restHr?.let { Metric.Derived(it, "stored", 1.0) } ?: Metric.Missing("no resting HR"),
        maxHr?.let { HrMax(it, "stored", 1.0) }, app.settings.zoneBounds, app.settings.scoreParams).valueOrNull?.score
}

@Composable
private fun ActivityPicker(recent: List<ActivityType>, onDismiss: () -> Unit, onPick: (ActivityType) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = Activities.all.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose activity") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    if (query.isBlank() && recent.isNotEmpty()) {
                        item { Text("RECENT", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(vertical = 4.dp)) }
                        items(recent, key = { "r" + it.key }) { ActivityRow(it) { onPick(it) } }
                        item { HorizontalDivider(color = BloopColors.Outline, modifier = Modifier.padding(vertical = 4.dp)) }
                    }
                    items(matches, key = { it.key }) { ActivityRow(it) { onPick(it) } }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

@Composable
private fun ActivityRow(t: ActivityType, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ActivityIcon(t, 24.dp, Modifier.width(36.dp))
        Text(t.label, style = MaterialTheme.typography.bodyLarge)
    }

@Composable
private fun NameDialog(title: String, confirm: String, initial: String, placeholder: String, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it.take(40) }, label = { Text("Name") }, placeholder = { Text(placeholder) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton({ onConfirm(text.trim().ifEmpty { null }) }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

/** Two-way switch under the effort tile: pace (or speed) | watts. */
@Composable
private fun EffortToggle(watts: Boolean, paceLabel: String, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.Surface.copy(alpha = 0.92f)).padding(4.dp),
) {
    for ((isW, label) in listOf(false to paceLabel, true to "Watts")) {
        val on = watts == isW
        Box(
            Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) BloopColors.SurfaceHigh else Color.Transparent)
                .clickable { onChange(isW) }.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = if (on) BloopColors.OnSurface else BloopColors.Muted) }
    }
}

/**
 * Your own average watts and pace (or speed) for the workout: what you set, e.g. from the machine or watch for the
 * main set, so warm-up and cool-down don't count. Kept in Bloop only. Rowing pace is per 500 m, running and cycling
 * per km, everything else is km/h. Either can be left empty.
 */
@Composable
private fun EffortDialog(unit: dev.whoop4.bloop.app.PaceUnit, watts: Double?, speedMps: Double?, onDismiss: () -> Unit,
                         onConfirm: (Double?, Double?) -> Unit) {
    var editWatts by remember { mutableStateOf(speedMps == null && watts != null) }
    var wText by remember { mutableStateOf(watts?.let { "%.0f".format(it) }.orEmpty()) }
    val split = speedMps?.takeIf { unit.isSplit }?.let { Math.round(unit.meters / it) }
    var minText by remember { mutableStateOf(split?.let { (it / 60).toString() }.orEmpty()) }
    var secText by remember { mutableStateOf(split?.let { "%02d".format(it % 60) }.orEmpty()) }
    var kmhText by remember { mutableStateOf(speedMps?.takeIf { !unit.isSplit }?.let { "%.1f".format(java.util.Locale.ROOT, it * 3.6) }.orEmpty()) }

    val w = wText.toDoubleOrNull()
    val wOk = wText.isBlank() || (w != null && w in 1.0..3000.0)
    val newSpeed: Double? = if (unit.isSplit) {
        if (minText.isBlank() && secText.isBlank()) null
        else unit.fromSplitSeconds((minText.toIntOrNull() ?: 0) * 60.0 + (secText.toIntOrNull() ?: 0))
    } else kmhText.replace(',', '.').toDoubleOrNull()?.let(unit::fromKmh)
    val sOk = if (unit.isSplit) (minText.isBlank() && secText.isBlank()) || (newSpeed != null && (secText.toIntOrNull() ?: 0) < 60)
              else kmhText.isBlank() || (newSpeed != null && newSpeed * 3.6 < 120)
    val paceLabel = if (unit.isSplit) "Pace" else "Speed"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Effort") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EffortToggle(editWatts, paceLabel) { editWatts = it }
                if (editWatts) OutlinedTextField(wText, { t -> wText = t.filter(Char::isDigit).take(4) }, label = { Text("Average watts") },
                    singleLine = true, isError = !wOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                else if (unit.isSplit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(minText, { t -> minText = t.filter(Char::isDigit).take(2) }, label = { Text("Min") }, singleLine = true,
                        isError = !sOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    Text(":", style = MaterialTheme.typography.headlineMedium)
                    OutlinedTextField(secText, { t -> secText = t.filter(Char::isDigit).take(2) }, label = { Text("Sec") }, singleLine = true,
                        isError = !sOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    Text(unit.suffix.trim(), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
                else OutlinedTextField(kmhText, { t -> kmhText = t.filter { it.isDigit() || it == '.' || it == ',' }.take(5) }, label = { Text("Average km/h") },
                    singleLine = true, isError = !sOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Text("Your own average for the workout, so warm-up and cool-down don't count. Kept in BLOOP only: it isn't sent to Strava. " +
                    "Leave a box empty to remove it.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ onConfirm(w?.takeIf { wText.isNotBlank() }, newSpeed) }, enabled = wOk && sOk) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

/** Distance in km (the band has no GPS). Empty clears it. */
@Composable
private fun DistanceDialog(initialMeters: Double?, uploaded: Boolean, onDismiss: () -> Unit, onConfirm: (Double?) -> Unit) {
    var text by remember { mutableStateOf(initialMeters?.let { "%.2f".format(java.util.Locale.ROOT, it / 1000).trimEnd('0').trimEnd('.') }.orEmpty()) }
    val km = text.replace(',', '.').toDoubleOrNull()
    val valid = text.isBlank() || (km != null && km > 0 && km < 1000)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Distance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { t -> text = t.filter { it.isDigit() || it == '.' || it == ',' }.take(7) }, label = { Text("Kilometres") },
                    placeholder = { Text("e.g. 5.2") }, singleLine = true, isError = !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Text("Sent to Strava with the activity file. Leave empty to remove it." +
                    if (uploaded) " This activity is already on Strava: change the distance there too (Strava doesn't let apps edit it)." else "",
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ onConfirm(if (text.isBlank()) null else km!! * 1000) }, enabled = valid) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )
}

/** An activity that already happened: type, a day, a start and an end time (an end before the start means the next day). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastSessionDialog(recent: List<ActivityType>, onDismiss: () -> Unit, onConfirm: (ActivityType, String?, Long, Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val nowT = LocalTime.now().withSecond(0).withNano(0)
    var type by remember { mutableStateOf(recent.firstOrNull() ?: Activities.of("running")) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var start by remember { mutableStateOf(nowT.minusHours(1)) }
    var end by remember { mutableStateOf(nowT) }
    var name by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf<Int?>(null) }   // 0 = start, 1 = end
    var choosingType by remember { mutableStateOf(false) }
    val from = date.atTime(start).atZone(zone).toInstant().toEpochMilli()
    val to = (if (end > start) date else date.plusDays(1)).atTime(end).atZone(zone).toInstant().toEpochMilli()
    val valid = to > from && from < System.currentTimeMillis()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a past activity") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth().clickable { choosingType = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActivityIcon(type, 24.dp, Modifier.width(36.dp))
                    Text(type.label, modifier = Modifier.weight(1f))
                    Text("Change", color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name (optional)") }, placeholder = { Text(type.label) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text), modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Day", modifier = Modifier.weight(1f))
                    TextButton({ date = date.minusDays(1) }) { Text("‹") }
                    Text(when (date) { LocalDate.now() -> "Today"; LocalDate.now().minusDays(1) -> "Yesterday"; else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM")) })
                    TextButton({ date = date.plusDays(1) }, enabled = date < LocalDate.now()) { Text("›") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Start", modifier = Modifier.weight(1f)); TextButton({ picking = 0 }) { Text(start.toString()) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("End" + if (end <= start) " (next day)" else "", modifier = Modifier.weight(1f)); TextButton({ picking = 1 }) { Text(end.toString()) }
                }
                if (!valid) Text("The activity must start in the past.", color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = { TextButton({ onConfirm(type, name.trim().ifEmpty { null }, from, to) }, enabled = valid) { Text("Add") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )

    if (choosingType) ActivityPicker(recent, onDismiss = { choosingType = false }) { type = it; choosingType = false }
    picking?.let { which ->
        val t = if (which == 0) start else end
        val state = rememberTimePickerState(t.hour, t.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = null },
            confirmButton = { TextButton({ LocalTime.of(state.hour, state.minute).let { if (which == 0) start = it else end = it }; picking = null }) { Text("Set") } },
            dismissButton = { TextButton({ picking = null }) { Text("Cancel") } },
            text = { TimePicker(state) },
            containerColor = BloopColors.Surface,
        )
    }
}

/**
 * Changes when a saved activity started and ended (only the start while it is still running). The end is on
 * the start's day, or the next day when it is earlier than the start (an activity past midnight).
 */
@Composable
private fun EditTimesDialog(a: ActivitySessionEntity, onStrava: Boolean, onDismiss: () -> Unit, onConfirm: (Long, Long?) -> Unit) {
    val zone = ZoneId.systemDefault()
    val running = a.endUtcMs == null
    val s0 = Instant.ofEpochMilli(a.startUtcMs).atZone(zone)
    val e0 = a.endUtcMs?.let { Instant.ofEpochMilli(it).atZone(zone) }
    var date by remember { mutableStateOf(s0.toLocalDate()) }
    var start by remember { mutableStateOf(s0.toLocalTime().withSecond(0).withNano(0)) }
    var end by remember { mutableStateOf((e0 ?: s0).toLocalTime().withSecond(0).withNano(0)) }
    var picking by remember { mutableStateOf<Int?>(null) }   // 0 = start, 1 = end
    // Unchanged minutes keep their original seconds, so opening and saving without edits changes nothing.
    fun ms(d: LocalDate, t: LocalTime, orig: java.time.ZonedDateTime?): Long =
        if (orig != null && orig.toLocalDate() == d && orig.toLocalTime().withSecond(0).withNano(0) == t) orig.toInstant().toEpochMilli()
        else d.atTime(t).atZone(zone).toInstant().toEpochMilli()
    val now = System.currentTimeMillis()
    val from = ms(date, start, s0)
    val to = if (running) null else ms(if (end > start) date else date.plusDays(1), end, e0)
    val error = when {
        from > now -> "The activity can't start in the future."
        to != null && to > now -> "The activity can't end in the future."
        to != null && to <= from -> "The end must be after the start."
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (running) "Change start time" else "Change times") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Day", modifier = Modifier.weight(1f))
                    TextButton({ date = date.minusDays(1) }) { Text("‹") }
                    Text(when (date) { LocalDate.now() -> "Today"; LocalDate.now().minusDays(1) -> "Yesterday"; else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM")) })
                    TextButton({ date = date.plusDays(1) }, enabled = date < LocalDate.now()) { Text("›") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Start", modifier = Modifier.weight(1f)); TextButton({ picking = 0 }) { Text(start.toString()) }
                }
                if (!running) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("End" + if (end <= start) " (next day)" else "", modifier = Modifier.weight(1f)); TextButton({ picking = 1 }) { Text(end.toString()) }
                }
                if (to != null && error == null) Text("Duration " + elapsed(to - from), color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
                error?.let { Text(it, color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall) }
                if (onStrava) Text("Already uploaded to Strava: change the times there too, BLOOP can't update it.",
                    color = BloopColors.Muted, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = { TextButton({ onConfirm(from, to) }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        containerColor = BloopColors.Surface,
    )

    picking?.let { which ->
        val t = if (which == 0) start else end
        val state = rememberTimePickerState(t.hour, t.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = null },
            confirmButton = { TextButton({ LocalTime.of(state.hour, state.minute).let { if (which == 0) start = it else end = it }; picking = null }) { Text("Set") } },
            dismissButton = { TextButton({ picking = null }) { Text("Cancel") } },
            text = { TimePicker(state) },
            containerColor = BloopColors.Surface,
        )
    }
}

// ------------------------------------------------------------------ Strava connection (Device screen)

@Composable
internal fun StravaCard(app: BloopApplication) = Collapsible("Strava",
    summary = if (app.strava.athlete.collectAsState().value != null) "Connected" else "Not connected") {
    val ctx = LocalContext.current
    val athlete by app.strava.athlete.collectAsState()
    var id by remember { mutableStateOf(app.settings.stravaClientId.orEmpty()) }
    var secret by remember { mutableStateOf(app.settings.stravaClientSecret.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Needs a Strava subscription: since June 2026 Strava only lets your own API application work while the " +
            "account that made it has a paid subscription (there's no separate API fee).",
            color = BloopColors.Caution, style = MaterialTheme.typography.bodyMedium)
        val a = athlete
        if (a != null) {
            Row2("Connected as", a)
            Text("Open an activity and tap Strava.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            SecondaryButton("Disconnect", Modifier.fillMaxWidth()) { app.strava.disconnect() }
        } else {
            Text("Strava only lets apps upload through an API application, so you make your own (about a minute):\n" +
                "1. In a browser, sign in at strava.com/settings/api and create an app. Any name, category and website will do; " +
                "set Authorization Callback Domain to localhost.\n" +
                "2. Copy its Client ID and Client Secret below.\n" +
                "3. Tap Connect and approve. The keys stay on this phone.",
                color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(id, { id = it.filter(Char::isDigit).take(12) }, label = { Text("Client ID") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(secret, { secret = it.trim().take(64) }, label = { Text("Client Secret") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            PrimaryButton("Connect Strava", enabled = id.isNotEmpty() && secret.length >= 20, color = Color(0xFFFC5200)) {
                app.settings.stravaClientId = id; app.settings.stravaClientSecret = secret
                ctx.startActivity(Intent(Intent.ACTION_VIEW, app.strava.authorizeUri()))
            }
        }
    }
}

// ------------------------------------------------------------------ formatting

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
