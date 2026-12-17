package dev.whoop4.bloop.analytics

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Sleep consistency with the fitted WHOOP model ([ScoreModel.consistency]): how far tonight's bedtime and wake time
 * drift from the previous [PREVIOUS_NIGHTS] nights. The drift is the recency-weighted average gap to those
 * bedtimes (the night before weighs most, each night further back 0.6× as much) plus the same for wake times, in
 * minutes; 0 min of drift ≈ 94 %, and each extra 6 minutes costs about 1 %. Nights without data are skipped; at least
 * [MIN_PREVIOUS] of the previous nights are needed.
 */
object SleepConsistency {
    const val PREVIOUS_NIGHTS = 4
    /** Days shown: tonight and the previous nights. */
    const val WINDOW_DAYS = PREVIOUS_NIGHTS + 1
    const val MIN_PREVIOUS = 2
    private const val DAY_MIN = 24 * 60.0

    /** One night: fell asleep and woke up (epoch ms). */
    data class Night(val startMs: Long, val endMs: Long)

    data class Result(
        val score: Double,              // 0..100
        val nights: Int,                // nights recorded in the window, tonight included
        val driftMin: Double,           // bedtime drift + wake-time drift, minutes
        val bedDriftMin: Double,        // weighted average gap to the previous bedtimes
        val wakeDriftMin: Double,       // weighted average gap to the previous wake times
        val bedtimeSdMin: Double,       // spread of bedtimes, minutes
        val wakeSdMin: Double,          // spread of wake times, minutes
        val avgBedMin: Double,          // minutes after noon
        val avgWakeMin: Double,         // minutes after noon
        /** The window's nights, oldest first, on the noon-to-noon clock (null = not recorded). */
        val window: List<Pair<LocalDate, Pair<Double, Double>?>>,
    )

    /** Score for the night that ended on [day]. [nights] maps the wake-up date to that night. */
    fun score(nights: Map<LocalDate, Night>, day: LocalDate, zone: ZoneId, params: ScoreModel.Params = ScoreModel.DEFAULT): Result? {
        if (nights[day] == null) return null
        val window = (WINDOW_DAYS - 1 downTo 0).map { back ->
            val d = day.minusDays(back.toLong())
            d to nights[d]?.takeIf { it.endMs > it.startMs }?.let { onClock(it, d, zone) }
        }
        val tonight = window.last().second ?: return null
        val previous = (1..PREVIOUS_NIGHTS).mapNotNull { b -> window[window.size - 1 - b].second?.let { b to it } }
        if (previous.size < MIN_PREVIOUS) return null
        val wSum = previous.sumOf { ScoreModel.consistencyWeight(it.first) }
        val bed = previous.sumOf { (b, n) -> ScoreModel.consistencyWeight(b) * abs(tonight.first - n.first) } / wSum
        val wake = previous.sumOf { (b, n) -> ScoreModel.consistencyWeight(b) * abs(tonight.second - n.second) } / wSum
        val present = window.mapNotNull { it.second }
        return Result(
            score = ScoreModel.consistency(bed + wake, params), nights = present.size, driftMin = bed + wake,
            bedDriftMin = bed, wakeDriftMin = wake,
            bedtimeSdMin = sd(present.map { it.first }), wakeSdMin = sd(present.map { it.second }),
            avgBedMin = present.map { it.first }.average(), avgWakeMin = present.map { it.second }.average(),
            window = window,
        )
    }

    /** Minutes after 12:00 on the day before [wakeDate], for start and end. */
    internal fun onClock(n: Night, wakeDate: LocalDate, zone: ZoneId): Pair<Double, Double> {
        val noon = wakeDate.minusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return ((n.startMs - noon) / 60_000.0).coerceIn(0.0, DAY_MIN) to ((n.endMs - noon) / 60_000.0).coerceIn(0.0, DAY_MIN * 1.5)
    }

    private fun sd(v: List<Double>): Double {
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
    }
}
