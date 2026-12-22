// Device settings card: date of birth, weight, sex, heart-rate limits and custom zones.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.ui.BloopIcons
import dev.whoop4.bloop.ui.theme.BloopColors
import java.util.Date

@Composable
internal fun ProfileCard(app: BloopApplication) = Collapsible("Profile", summary = app.settings.age?.let { "Age $it" },
    alert = app.settings.profileMissing.collectAsStateWithLifecycle().value) {
    var dob by remember { mutableStateOf(app.settings.birthDate) }
    var pickingDob by remember { mutableStateOf(false) }
    var maxText by remember { mutableStateOf(app.settings.maxHr?.toString().orEmpty()) }
    var restText by remember { mutableStateOf(app.settings.restingHr?.toString().orEmpty()) }
    val maxOk = maxText.isEmpty() || maxText.toIntOrNull() in 120..230
    val restOk = restText.isEmpty() || restText.toIntOrNull() in 30..100
    var weightText by remember { mutableStateOf(app.settings.weightKg?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }.orEmpty()) }
    val weightOk = weightText.isEmpty() || weightText.toDoubleOrNull()?.let { it in 30.0..250.0 } == true
    var sex by remember { mutableStateOf(app.settings.sex) }
    var customZones by remember { mutableStateOf(app.settings.zoneBounds != null) }
    val zoneText = remember { (app.settings.zoneBounds ?: DEFAULT_ZONES).map { mutableStateOf(it.toString()) } }
    val bounds = zoneText.map { it.value.toIntOrNull() }
    val zonesValid = bounds.all { it != null && it in 40..240 } && bounds.filterNotNull().zipWithNext().all { (a, b) -> a < b }
    // What the form holds vs what was last saved: while they differ, the save button gets a gold ring.
    val form = listOf(dob, maxText.toIntOrNull(), restText.toIntOrNull(), weightText.toDoubleOrNull(), sex,
        if (customZones && zonesValid) bounds.filterNotNull() else null)
    var saved by remember { mutableStateOf(form) }
    val unsaved = form != saved
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Date of birth: tap to pick (the age for the maximum-HR formula follows from it).
        Box { Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)
                .clickable { pickingDob = !pickingDob }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(BloopIcons.Calendar, contentDescription = null, tint = BloopColors.Muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("DATE OF BIRTH", style = MaterialTheme.typography.labelSmall, color = BloopColors.Muted)
                Text(dob?.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG)) ?: "Not set",
                    style = MaterialTheme.typography.bodyLarge)
            }
            dob?.let { Text("${java.time.Period.between(it, java.time.LocalDate.now()).years} y", color = BloopColors.Muted) }
        }
            if (dob == null) AlertDot(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp))
        }
        // The calendar slides open right here, under the date (no pop-up window).
        androidx.compose.animation.AnimatedVisibility(
            pickingDob,
            enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing), expandFrom = Alignment.Top) +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200, delayMillis = 100)),
            exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
        ) { DobPicker(dob, onDismiss = { pickingDob = false }) { dob = it; pickingDob = false } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = maxText,
                onValueChange = { v -> maxText = v.filter { it.isDigit() }.take(3) },
                label = { Text("Max HR (bpm)") },
                placeholder = { Text("auto") },
                isError = !maxOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.OutlinedTextField(
                value = restText,
                onValueChange = { v -> restText = v.filter { it.isDigit() }.take(3) },
                label = { Text("Resting HR (bpm)") },
                placeholder = { Text("auto") },
                isError = !restOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        if (!maxOk || !restOk) Text("Max HR must be 120–230 bpm and resting HR 30–100 bpm, or leave them empty.",
            color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { androidx.compose.material3.OutlinedTextField(
                value = weightText,
                onValueChange = { v -> weightText = v.filter { it.isDigit() || it == '.' }.take(5) },
                label = { Text("Weight (kg)") },
                placeholder = { Text("not set") },
                isError = !weightOk,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
                if (weightText.toDoubleOrNull() == null) AlertDot(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 4.dp))
            }
            // Sex: tap to choose; tap the chosen one again to clear it.
            Box(Modifier.weight(1f).padding(top = 8.dp)) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("M" to "Male", "F" to "Female").forEach { (code, label) ->
                    val on = sex == code
                    Box(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) BloopColors.Recovery.copy(alpha = 0.22f) else BloopColors.SurfaceHigh)
                            .clickable { sex = if (on) null else code },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (on) BloopColors.Recovery else BloopColors.OnSurface, style = MaterialTheme.typography.bodyMedium) }
                }
            }
                // Sits in the gap above the pair (it's for the choice, not for Female).
                if (sex == null) AlertDot(Modifier.align(Alignment.TopEnd).offset(y = (-3).dp).padding(end = 2.dp))
            }
        }
        if (!weightOk) Text("Weight must be 30–250 kg, or leave it empty.", color = BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Custom heart-rate zones")
                Text("Set where each zone starts, in bpm", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            androidx.compose.material3.Switch(customZones, onCheckedChange = { customZones = it })
        }
        if (customZones) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (z in 0 until 5) androidx.compose.material3.OutlinedTextField(
                    value = zoneText[z].value,
                    onValueChange = { v -> zoneText[z].value = v.filter { it.isDigit() }.take(3) },
                    label = { Text("Z${z + 1}") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(if (zonesValid) (0 until 5).joinToString("   ") { z -> "Z${z + 1}: ${bounds[z]}" + if (z < 4) "–${bounds[z + 1]!! - 1}" else "+" }
                else "Each zone must start higher than the one before (40–240 bpm).",
                color = if (zonesValid) BloopColors.Muted else BloopColors.Strain, style = MaterialTheme.typography.labelSmall)
        }
        // A gold ring around the button while there are changes that haven't been saved; with nothing to save it greys out.
        val ring by androidx.compose.animation.animateColorAsState(if (unsaved) BloopColors.Gold else Color.Transparent, label = "save ring")
        Box(Modifier.border(2.dp, ring, CircleShape).padding(4.dp)) {
            PrimaryButton("Save and recompute metrics", enabled = unsaved && (!customZones || zonesValid) && maxOk && restOk && weightOk) {
                app.settings.maxHr = maxText.toIntOrNull()
                app.settings.restingHr = restText.toIntOrNull()
                app.settings.zoneBounds = if (customZones && zonesValid) bounds.filterNotNull() else null
                app.settings.birthDate = dob
                app.settings.weightKg = weightText.toDoubleOrNull()
                app.settings.sex = sex
                saved = form
                app.recomputeAll()
            }
        }
        Text("Kept on this phone, and in your BLOOP account if you log in. Leave max and resting HR empty to have BLOOP work them out: max HR from your date of birth " +
            "(or, without an age, from the highest heart rate seen, which makes strain read high) and resting HR from your nights. " +
            "Weight, sex and age give the calories burned, which count towards day strain.",
            color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** An inline calendar for the date of birth, with Cancel / Set under it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DobPicker(current: java.time.LocalDate?, onDismiss: () -> Unit, onPick: (java.time.LocalDate) -> Unit) {
    val dayMs = 86_400_000L
    val thisYear = java.time.LocalDate.now().year
    val state = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = (current ?: java.time.LocalDate.now().minusYears(30)).toEpochDay() * dayMs,
        yearRange = (thisYear - 100)..(thisYear - 10),
        initialDisplayMode = androidx.compose.material3.DisplayMode.Picker,
    )
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BloopColors.SurfaceHigh)) {
        androidx.compose.material3.DatePicker(state, title = null, headline = null, showModeToggle = false,
            colors = androidx.compose.material3.DatePickerDefaults.colors(
                containerColor = BloopColors.SurfaceHigh,
                selectedDayContainerColor = BloopColors.Recovery, selectedDayContentColor = BloopColors.Background,
                selectedYearContainerColor = BloopColors.Recovery, selectedYearContentColor = BloopColors.Background,
                todayDateBorderColor = BloopColors.Muted, todayContentColor = BloopColors.OnSurface,
            ))
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onDismiss) { Text("CANCEL", color = BloopColors.Muted) }
            TextButton({ state.selectedDateMillis?.let { onPick(java.time.LocalDate.ofEpochDay(Math.floorDiv(it, dayMs))) } },
                enabled = state.selectedDateMillis != null) { Text("SET", color = BloopColors.Recovery) }
        }
    }
}

/** Starting values for custom zones: zone 2 = 140–154 bpm, 15 bpm per zone. */
private val DEFAULT_ZONES = listOf(125, 140, 155, 170, 185)
