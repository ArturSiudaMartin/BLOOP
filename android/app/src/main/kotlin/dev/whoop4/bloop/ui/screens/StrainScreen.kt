// The Strain tab: ring, chart, time in zones, and the day's data.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.app.BloopApplication
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.ui.theme.BloopColors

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
