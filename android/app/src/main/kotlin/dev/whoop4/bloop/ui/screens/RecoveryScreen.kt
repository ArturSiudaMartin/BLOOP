// The Recovery tab: ring, charts, the numbers behind it, and the recovery colours and wording.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.Recovery as RecoveryModel
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.ui.theme.BloopColors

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
internal fun CalibratingNote(nights: Int) = Text(
    "Recovery is calibrating: ${minOf(nights, RecoveryModel.MIN_NIGHTS)} of ${RecoveryModel.MIN_NIGHTS} nights with HRV and resting heart rate so far. Wear the band to sleep and sync in the morning.",
    color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium,
)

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

internal fun recoveryMeaning(pct: Double): String = when (Math.round(pct)) {
    in 67..100 -> "High readiness: well rested and primed for strenuous workouts or a demanding day."
    in 34..66 -> "Moderate readiness: suited to moderate activity or steady training."
    else -> "Low readiness: rest or light recovery. Poor sleep, high prior strain, stress, alcohol or illness can cause this."
}
