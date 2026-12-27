package dev.whoop4.bloop.analytics

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

/**
 * Suggests what kind of activity a detected workout was, by comparing it with the user's own past activities: time of day,
 * weekday or weekend, length, average heart rate and wrist movement. It only suggests a type the user has logged at least
 * [MIN_EXAMPLES] times, and only when most of the similar activities agree. Otherwise it stays silent.
 */
object ActivityTypeGuess {
    const val MIN_EXAMPLES = 3
    /** Share of the similarity the winning type needs. */
    const val MIN_SHARE = 0.6
    private const val MIN_SIMILARITY = 0.8     // in total: a single close match (1.0), or several looser ones

    /** [minuteOfDay] is the local start time; [movement] is the average change of the accelerometer (g), if known. */
    data class Features(val minuteOfDay: Int, val weekend: Boolean, val minutes: Double, val avgHr: Double, val movement: Double?)

    /** Average heart rate and movement of an activity; null without heart rate for at least half of it. */
    fun features(hr: List<HrPoint>, fromMs: Long, toMs: Long, minuteOfDay: Int, weekend: Boolean): Features? {
        val pts = hr.filter { it.hr > 0 && it.tsMs in fromMs until toMs }
        if (toMs <= fromMs || pts.size < (toMs - fromMs) / 2000) return null
        return Features(minuteOfDay, weekend, (toMs - fromMs) / 60_000.0, pts.map { it.hr }.average(), WorkoutDetector.movement(pts, fromMs, toMs))
    }

    /** The likely type of [a], from [past] activities as (type, features); null = no idea. */
    fun suggest(a: Features, past: List<Pair<String, Features>>): String? {
        val byType = past.groupBy({ it.first }, { similarity(a, it.second) })
        val total = byType.values.sumOf { it.sum() }
        val (type, scores) = byType.maxByOrNull { it.value.sum() } ?: return null
        return type.takeIf { scores.size >= MIN_EXAMPLES && scores.sum() >= MIN_SIMILARITY && scores.sum() >= MIN_SHARE * total }
    }

    /** 1 = the same, towards 0 = nothing alike. */
    private fun similarity(a: Features, b: Features): Double {
        val apart = abs(a.minuteOfDay - b.minuteOfDay).let { min(it, 24 * 60 - it) }
        var d = (apart / 120.0).pow(2) + (ln(a.minutes / b.minutes) / 0.5).pow(2) + ((a.avgHr - b.avgHr) / 12).pow(2)
        if (a.weekend != b.weekend) d += 0.25
        if (a.movement != null && b.movement != null) d += (ln((a.movement + 0.02) / (b.movement + 0.02)) / 0.4).pow(2)
        return exp(-d / 2)
    }
}
