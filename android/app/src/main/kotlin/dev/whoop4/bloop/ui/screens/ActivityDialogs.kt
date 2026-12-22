// Pop-ups for activities: pick a type, name, effort, distance, add a past one, edit times.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.app.Activities
import dev.whoop4.bloop.app.ActivityType
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.ui.ActivityIcon
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ActivityPicker(recent: List<ActivityType>, onDismiss: () -> Unit, onPick: (ActivityType) -> Unit) {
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
internal fun NameDialog(title: String, confirm: String, initial: String, placeholder: String, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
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

/**
 * Your own average watts and pace (or speed) for the workout: what you set, e.g. from the machine or watch for the
 * main set, so warm-up and cool-down don't count. Kept in Bloop only. Rowing pace is per 500 m, running and cycling
 * per km, everything else is km/h. Either can be left empty.
 */
@Composable
internal fun EffortDialog(unit: dev.whoop4.bloop.app.PaceUnit, watts: Double?, speedMps: Double?, onDismiss: () -> Unit,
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
internal fun DistanceDialog(initialMeters: Double?, uploaded: Boolean, onDismiss: () -> Unit, onConfirm: (Double?) -> Unit) {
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
internal fun PastSessionDialog(recent: List<ActivityType>, onDismiss: () -> Unit, onConfirm: (ActivityType, String?, Long, Long) -> Unit) {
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
internal fun EditTimesDialog(a: ActivitySessionEntity, onStrava: Boolean, onDismiss: () -> Unit, onConfirm: (Long, Long?) -> Unit) {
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
