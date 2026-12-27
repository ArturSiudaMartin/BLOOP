// One activity's page: tiles, chart, zones, and the edit, Strava and delete buttons.
package dev.whoop4.bloop.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.currentStateAsState
import dev.whoop4.bloop.analytics.HeartRateMax
import dev.whoop4.bloop.analytics.HrMax
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.analytics.Metric
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.analytics.Zones
import dev.whoop4.bloop.analytics.valueOrNull
import dev.whoop4.bloop.app.Activities
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.SampleSource
import dev.whoop4.bloop.ui.ActivityIcon
import dev.whoop4.bloop.ui.ActivityIcons
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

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
                val guess = rememberTypeGuess(app, a)
                Text("BLOOP saw your heart rate mostly in zone 1 or above for this time, short pauses included. " +
                    (if (guess != null) "Going by your past activities, it looks like: ${guess.label}." else "What was it?"),
                    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                if (guess != null) {
                    PrimaryButton("Yes, ${guess.label}") { app.setActivityType(a, guess) }
                    SecondaryButton("Something else", Modifier.fillMaxWidth()) { changingType = true }
                } else PrimaryButton("Choose activity type") { changingType = true }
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

/** Two-way switch under the effort tile: pace (or speed) | watts. */
@Composable
internal fun EffortToggle(watts: Boolean, paceLabel: String, onChange: (Boolean) -> Unit) = Row(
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
