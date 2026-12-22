// The Sleep tab: the order of its cards and the explanation texts. The bigger cards have their own files.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.SleepConsistency
import dev.whoop4.bloop.app.MetricKeys
import dev.whoop4.bloop.ui.theme.BloopColors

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
