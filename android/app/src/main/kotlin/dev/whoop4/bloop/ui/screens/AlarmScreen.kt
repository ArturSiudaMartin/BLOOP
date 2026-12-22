// The Alarm page (alarm icon at the top right). Ringing the band is in app/WakeAlarm.kt.
package dev.whoop4.bloop.ui.screens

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BandService
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.WakeAlarm
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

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

internal fun fmtClockDay(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
