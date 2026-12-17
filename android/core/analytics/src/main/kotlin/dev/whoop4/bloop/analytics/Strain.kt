package dev.whoop4.bloop.analytics

import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/** Maximum heart rate and where it came from. */
data class HrMax(val bpm: Double, val source: String, val confidence: Double)

object HeartRateMax {
    /** Tanaka, Monahan & Seals (2001): HRmax = 208 − 0.7 × age. */
    fun tanaka(age: Int) = HrMax(208 - 0.7 * age, "Tanaka formula (age $age)", 0.8)
}

object Zones {
    /** Lower bound of zone k (1..5) as a fraction of max HR (or of HRR for [zone]); zone 5 ends at max. */
    fun lowerFraction(k: Int) = 0.4 + 0.1 * k

    /** Zone k's lower bound in bpm on heart-rate reserve: rest + fraction × (max − rest). */
    fun lowerBpm(k: Int, rest: Double, max: Double) = rest + lowerFraction(k) * (max - rest)

    /**
     * Display zones, as % of maximum HR (the usual watch/app convention): zone k covers 50+10(k−1) % to
     * 60+10(k−1) % of HRmax. These are what the Strain screen shows as time in zones.
     */
    fun ofMax(hr: Int, max: Double): Int {
        if (max <= 0) return 0
        val f = hr / max
        return when {
            f < 0.5 -> 0
            f < 0.6 -> 1
            f < 0.7 -> 2
            f < 0.8 -> 3
            f < 0.9 -> 4
            else -> 5
        }
    }

    /** User-defined zones: [lower] holds the lower bound in bpm of zones 1..5, ascending. */
    fun ofBounds(hr: Int, lower: List<Int>): Int = lower.indexOfLast { hr >= it } + 1

    /** Karvonen heart-rate-reserve zones (as WHOOP): zone k covers 50+10(k−1) % to 60+10(k−1) % of HRR. These are the displayed zones. */
    fun zone(hr: Int, rest: Double, max: Double): Int {
        if (max <= rest) return 0
        val f = (hr - rest) / (max - rest)
        return when {
            f < 0.5 -> 0
            f < 0.6 -> 1
            f < 0.7 -> 2
            f < 0.8 -> 3
            f < 0.9 -> 4
            else -> 5
        }
    }
}

data class StrainResult(
    /** Activity strain of the period on the 0–21 scale: [ScoreModel.activityStrain] of [load]. */
    val score: Double,
    /** Load: minutes below zone 1 and in zones 1–5 (heart-rate reserve) × the fitted weights ([ScoreModel.load]). */
    val load: Double,
    /** Minutes in the display zones 1..5 (index 0 = below zone 1): heart-rate reserve, or the custom bpm zones. */
    val zoneMinutes: List<Double>,
    val coverage: Double,
    /** Minutes of the period that have heart-rate data. */
    val minutesWithData: Double = 0.0,
    /** Timestamp of the newest sample used. */
    val lastSampleMs: Long = 0,
    val restBpm: Double = 0.0,
    val maxBpm: Double = 0.0,
    /** Minutes below zone 1 and in zones 1..5 on heart-rate reserve, the input to [load] (whatever the display zones). */
    val hrrZoneMinutes: List<Double> = zoneMinutes,
)

/**
 * Strain of a period (an activity, or the heart rate of a whole day): minutes in each heart-rate-reserve bucket
 * (below zone 1, zones 1–5, Karvonen as WHOOP) weighted and mapped to 0–21 by [ScoreModel.activityStrain]. Day strain
 * itself combines the workouts' loads with the calories burned outside them ([ScoreModel.dayStrain]). Each sample
 * counts for the time until the next one, at most [MAX_DT_MS], so gaps add nothing. Custom bpm zones change only
 * the displayed time in zones, not the score.
 */
object Strain {
    const val METHOD = "whoop-fit-zones-v6"
    const val MAX_DT_MS = 5_000L
    /** Resting HR assumed when none is known yet (lowers confidence). */
    const val DEFAULT_REST = 60.0

    /**
     * With [customZones] (bpm lower bounds of zones 1..5) the displayed minutes use those zones. The score always
     * uses heart-rate reserve; without a known max, custom zones imply one (zone 5 starts at 90 % of max), and
     * without a resting HR [DEFAULT_REST] is assumed.
     */
    fun of(hr: List<HrPoint>, fromMs: Long, toMs: Long, rest: Metric<Double>, max: HrMax?, customZones: List<Int>? = null,
           params: ScoreModel.Params = ScoreModel.DEFAULT): Metric<StrainResult> {
        val custom = customZones?.takeIf { it.size == 5 }
        var conf = 1.0
        val r = rest.valueOrNull ?: if (custom != null) DEFAULT_REST.also { conf *= 0.6 } else return Metric.Missing("needs a resting heart rate (one night of sleep data)")
        val m = max ?: if (custom != null) HrMax(custom[4] / 0.9, "from your custom zones", 0.7) else return Metric.Missing("needs your age, or 3 days of data to estimate your maximum heart rate")
        if (m.bpm <= r + 20) return Metric.Missing("maximum heart rate (%.0f) is not above resting (%.0f)".format(m.bpm, r))
        val pts = hr.filter { it.tsMs in fromMs until toMs && it.hr in 25..240 }.sortedBy { it.tsMs }
        if (pts.isEmpty()) return Metric.Missing("no heart rate in this period")
        val shown = DoubleArray(6)
        val hrr = DoubleArray(6)
        var covered = 0L
        for (i in pts.indices) {
            val next = if (i + 1 < pts.size) pts[i + 1].tsMs else pts[i].tsMs + 1000
            val dt = (next - pts[i].tsMs).coerceIn(0, MAX_DT_MS)
            covered += dt
            val dtMin = dt / 60_000.0
            val z = Zones.zone(pts[i].hr, r, m.bpm)
            hrr[z] += dtMin
            shown[if (custom != null) Zones.ofBounds(pts[i].hr, custom) else z] += dtMin
        }
        val coverage = covered.toDouble() / (toMs - fromMs)
        val confidence = coverage.coerceAtMost(1.0) * conf * m.confidence * rest.confidenceOrZero.coerceAtLeast(0.5)
        val load = ScoreModel.load(hrr.toList(), params)
        return Metric.Estimated(StrainResult(ScoreModel.activityStrain(load, params), load, shown.toList(), coverage,
            covered / 60_000.0, pts.last().tsMs, r, m.bpm, hrr.toList()), METHOD, confidence.coerceIn(0.0, 1.0))
    }
}
