// The list on the Activity tab: Start and Add past tiles, the running activity, and a card per activity.
package dev.whoop4.bloop.ui.screens

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.HeartRateMax
import dev.whoop4.bloop.analytics.HrMax
import dev.whoop4.bloop.analytics.Metric
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.analytics.valueOrNull
import dev.whoop4.bloop.app.Activities
import dev.whoop4.bloop.app.ActivityType
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Activity sessions: a time range with an activity type (recorded now, or added afterwards) whose heart rate is read
 * from the band-stored samples plus live readings for any gaps. Nothing is copied: the numbers update as syncs bring
 * data in.
 */

internal fun ActivitySessionEntity.title() = name ?: Activities.of(type).label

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

/**
 * One finished activity: icon, name, times, and its strain and duration on the right. Swiping it left uncovers a
 * bin at its end; tapping the bin asks before deleting. A rightward swipe on a closed card is left alone, so it still
 * changes the day like the rest of the box.
 */
@Composable
private fun ActivityCard(app: BloopApplication, a: ActivitySessionEntity, onClick: () -> Unit) {
    val endMs = a.endUtcMs ?: return
    val isNap = a.type == Activities.NAP
    val guess = rememberTypeGuess(app, a)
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
            IconDisc(guess ?: Activities.of(a.type), if (isNap) BloopColors.Sleep else BloopColors.Exertion, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (guess != null && a.name == null) "${guess.label}?" else a.title(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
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

/** BLOOP's suggestion for a detected activity without a type yet, or null. */
@Composable
internal fun rememberTypeGuess(app: BloopApplication, a: ActivitySessionEntity): ActivityType? {
    val guess by produceState<ActivityType?>(null, a) { value = null; value = runCatching { app.suggestions.suggest(a) }.getOrNull() }
    return guess
}

/** The same strain the activity screen shows: its heart rate on the day's resting / max heart rate. */
internal suspend fun activityStrain(app: BloopApplication, a: ActivitySessionEntity): Double? {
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
