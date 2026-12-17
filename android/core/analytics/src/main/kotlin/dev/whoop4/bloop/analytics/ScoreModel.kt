package dev.whoop4.bloop.analytics

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * BLOOP's score formulas. Each was fitted (least squares, logistic regression) to a WHOOP data export, so the scores
 * read like WHOOP's, and every fitted number lives in [Params]: a re-fit (for example from a user's own export) only
 * has to replace the [Params], not the code.
 *
 *  - **Activity strain** = a · ln(1 + load), load = Σ minutes in each heart-rate-reserve bucket (below zone 1,
 *    zones 1–5) × that bucket's weight.
 *  - **Day strain** = A · (1 − e^(−k · (workout load + m · calories outside workouts))).
 *  - **Sleep debt** (min) = clip(b0 + b1 · (last night's need − last night's sleep), 0, cap).
 *  - **Sleep need** (min) = base + b1 · debt + b2 · yesterday's day strain + b3 · yesterday's nap minutes.
 *  - **Sleep consistency** (%) = clip(b0 + b1 · drift, 0, 100), drift = recency-weighted mean |bedtime − the previous
 *    4 bedtimes| + the same for wake times, in minutes.
 *  - **Sleep performance** (%) = clip(b0 + b1·r + b2·max(0, r − knot) + b3·efficiency + b4·consistency, 0, 100),
 *    r = min(100, asleep ÷ need × 100).
 *  - **Recovery** (%) = 100 / (1 + e^−(Σ coefᵢ·(xᵢ − meanᵢ)/sdᵢ + b0)) over HRV, resting HR, breathing rate and skin
 *    temperature, each as the difference from its own exponentially weighted baseline (half-life 7 days), plus sleep
 *    performance.
 */
object ScoreModel {
    const val VERSION = "whoop-fit-v1"

    data class Params(
        /** Weight per minute below zone 1, then zones 1..5 (heart-rate reserve). */
        val zoneWeights: List<Double> = listOf(0.03897, 0.05342, 0.12061, 0.1928, 0.30691, 0.45248),
        val activityA: Double = 6.8815,
        val dayA: Double = 21.106,
        val dayK: Double = 0.11908,
        val dayPerCal: Double = 0.001479,
        val debtSlope: Double = 0.4357,
        val debtIntercept: Double = 24.81,
        val debtCapMin: Double = 127.0,
        val needBase: Double = 438.5,
        val needDebt: Double = 0.9273,
        val needPrevStrain: Double = 6.008,
        val needPrevNapMin: Double = -0.9895,
        val consIntercept: Double = 93.78,
        val consSlope: Double = -0.16756,
        val spIntercept: Double = -23.623,
        val spRatio: Double = 1.0918,
        val spRatioAboveKnot: Double = -0.8229,
        val spKnot: Double = 65.0,
        val spEfficiency: Double = 0.159,
        val spConsistency: Double = 0.2172,
        val recHalfLifeDays: Double = 7.0,
        /** Order: HRV (ms), resting HR (bpm), breathing (/min), skin temp (°C) differences, then sleep performance (%). */
        val recMean: List<Double> = listOf(-1.3767, 0.1138, 0.0502, -0.0277, 74.2105),
        val recSd: List<Double> = listOf(20.9119, 3.0221, 0.4729, 0.5433, 5.9079),
        val recCoef: List<Double> = listOf(0.7677, -0.1287, -0.0717, 0.0158, 0.1753),
        val recIntercept: Double = 0.1852,
        /** Baseline values needed before a difference counts (as the fit: 4). */
        val recMinBaseline: Int = 4,
    )

    val DEFAULT = Params()

    /** Previous-day strain assumed for the sleep need when none is known. */
    const val TYPICAL_STRAIN = 10.0
    /** Consistency assumed for sleep performance when it can't be computed yet (too few nights). */
    const val TYPICAL_CONSISTENCY = 80.0

    // ---------------------------------------------------------------- strain

    /** Load from minutes below zone 1 and in zones 1..5 (heart-rate reserve), index 0 = below zone 1. */
    fun load(zoneMinutes: List<Double>, p: Params = DEFAULT): Double =
        zoneMinutes.indices.sumOf { zoneMinutes[it] * p.zoneWeights.getOrElse(it) { 0.0 } }

    fun activityStrain(load: Double, p: Params = DEFAULT): Double =
        if (load <= 0) 0.0 else (p.activityA * ln(1 + load)).coerceIn(0.0, 21.0)

    fun dayStrain(workoutLoad: Double, caloriesOutsideWorkouts: Double, p: Params = DEFAULT): Double =
        (p.dayA * (1 - exp(-p.dayK * (workoutLoad.coerceAtLeast(0.0) + p.dayPerCal * caloriesOutsideWorkouts.coerceAtLeast(0.0)))))
            .coerceIn(0.0, 21.0)

    // ---------------------------------------------------------------- sleep

    /** Debt (min) going into tonight, from last night's need and sleep (both min); an unknown night counts as even. */
    fun debtMin(prevNeedMin: Double?, prevAsleepMin: Double?, p: Params = DEFAULT): Double {
        val shortfall = if (prevNeedMin != null && prevAsleepMin != null) prevNeedMin - prevAsleepMin else 0.0
        return (p.debtIntercept + p.debtSlope * shortfall).coerceIn(0.0, p.debtCapMin)
    }

    /** Tonight's sleep need (min). */
    fun needMin(debtMin: Double, prevDayStrain: Double?, prevNapMin: Double = 0.0, p: Params = DEFAULT): Double =
        (p.needBase + p.needDebt * debtMin + p.needPrevStrain * (prevDayStrain ?: TYPICAL_STRAIN) + p.needPrevNapMin * prevNapMin)
            .coerceAtLeast(240.0)

    /** Consistency (%) from the drift (min) of bedtime and wake time against the previous nights. */
    fun consistency(driftMin: Double, p: Params = DEFAULT): Double = (p.consIntercept + p.consSlope * driftMin).coerceIn(0.0, 100.0)

    /** Recency weights for the previous nights, newest first (as the fit: 0.6 per night further back). */
    fun consistencyWeight(nightsBack: Int): Double = 0.6.pow(nightsBack - 1)

    /** Sleep performance (%) from time asleep and need (min), efficiency (%) and consistency (%). */
    fun sleepPerformance(asleepMin: Double, needMin: Double, efficiencyPct: Double, consistencyPct: Double?, p: Params = DEFAULT): Double {
        val r = minOf(100.0, if (needMin <= 0) 100.0 else asleepMin / needMin * 100)
        val v = p.spIntercept + p.spRatio * r + p.spRatioAboveKnot * maxOf(0.0, r - p.spKnot) +
            p.spEfficiency * efficiencyPct + p.spConsistency * (consistencyPct ?: TYPICAL_CONSISTENCY)
        return v.coerceIn(0.0, 100.0)
    }

    // ---------------------------------------------------------------- recovery

    /**
     * Exponentially weighted baseline of the days before [today] (half-life [Params.recHalfLifeDays]); null with fewer
     * than [Params.recMinBaseline] values. [values] holds (epoch day, value).
     */
    fun baseline(values: List<Pair<Long, Double>>, today: Long, p: Params = DEFAULT): Double? {
        val past = values.filter { it.first < today }
        if (past.size < p.recMinBaseline) return null
        var sw = 0.0; var s = 0.0
        for ((d, v) in past) { val w = 0.5.pow((today - d) / p.recHalfLifeDays); sw += w; s += w * v }
        return s / sw
    }

    /**
     * Recovery (%) from the differences against baseline (HRV ms, resting HR bpm, breathing /min, skin temp °C) and
     * sleep performance (%). A missing input sits at its average, so it doesn't move the score.
     */
    fun recovery(hrvDiff: Double?, rhrDiff: Double?, respDiff: Double?, skinDiff: Double?, sleepPerfPct: Double?, p: Params = DEFAULT): Double {
        val x = listOf(hrvDiff, rhrDiff, respDiff, skinDiff, sleepPerfPct)
        val z = p.recIntercept + x.indices.sumOf { i -> p.recCoef[i] * ((x[i] ?: p.recMean[i]) - p.recMean[i]) / p.recSd[i] }
        return 100 / (1 + exp(-z))
    }
}
