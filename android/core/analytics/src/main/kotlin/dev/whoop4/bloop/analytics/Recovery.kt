package dev.whoop4.bloop.analytics

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** One past night's inputs for the baseline. Null = that value was missing that night. */
data class NightValues(val dayIndex: Long, val lnRmssd: Double?, val restingHr: Double?, val sleepPerformance: Double?,
                       val respiratoryRate: Double? = null)

data class RecoveryResult(
    /** 1..99 %. */
    val score: Double,
    val hrvZ: Double,
    val rhrZ: Double,
    val sleepZ: Double?,
    val baselineNights: Int,
    val respZ: Double? = null,
)

/**
 * Recovery as a comparison with the user's own baseline (Plews et al. 2013; Buchheit 2014), with WHOOP's inputs:
 * tonight's ln RMSSD, resting HR and breathing rate as z-scores against the previous 28 days (at least
 * [MIN_NIGHTS] valid nights), plus sleep performance. WHOOP says HRV carries most of the weight, resting HR and
 * sleep much less (they overlap with HRV) and breathing rate rarely moves the score; it publishes no weights, so
 * Bloop uses 0.60·z(HRV) − 0.25·z(RHR) + 0.15·z(sleep) − 0.10·z(breathing), normalised and mapped through the
 * normal CDF to 1–99 %: 50 % means a typical night for this person. Breathing counts once 4 baseline nights have it.
 * Standard deviations have floors (0.10 ln-ms, 2 bpm, 0.5 breaths/min) so a very stable baseline doesn't
 * exaggerate small changes.
 */
object Recovery {
    const val METHOD = "baseline-z-v2"
    const val W_HRV = 0.60
    const val W_RHR = 0.25
    const val W_SLEEP = 0.15
    const val W_RESP = 0.10
    const val MIN_NIGHTS = 4
    const val FULL_CONFIDENCE_NIGHTS = 14
    const val BASELINE_DAYS = 28

    fun of(today: NightValues, history: List<NightValues>, hrvConfidence: Double): Metric<RecoveryResult> {
        val ln = today.lnRmssd ?: return Metric.Missing("no HRV for last night")
        val rhr = today.restingHr ?: return Metric.Missing("no resting heart rate for last night")
        val base = history.filter {
            it.dayIndex < today.dayIndex && it.dayIndex >= today.dayIndex - BASELINE_DAYS && it.lnRmssd != null && it.restingHr != null
        }
        if (base.size < MIN_NIGHTS) return Metric.Missing("calibrating: ${base.size} of $MIN_NIGHTS nights with HRV and resting HR")

        val hrvZ = (ln - mean(base.map { it.lnRmssd!! })) / maxOf(sd(base.map { it.lnRmssd!! }), 0.10)
        val rhrZ = (rhr - mean(base.map { it.restingHr!! })) / maxOf(sd(base.map { it.restingHr!! }), 2.0)
        // Sleep: performance against 85 % (one SD ≈ 15 %), when known.
        val sleepZ = today.sleepPerformance?.let { ((it - 0.85) / 0.15).coerceIn(-3.0, 3.0) }

        val respBase = base.mapNotNull { it.respiratoryRate }
        val respZ = today.respiratoryRate?.takeIf { respBase.size >= MIN_NIGHTS }
            ?.let { (it - mean(respBase)) / maxOf(sd(respBase), 0.5) }

        val terms = mutableListOf(W_HRV to hrvZ.coerceIn(-4.0, 4.0), -W_RHR to rhrZ.coerceIn(-4.0, 4.0))
        sleepZ?.let { terms += W_SLEEP to it }
        respZ?.let { terms += -W_RESP to it.coerceIn(-4.0, 4.0) }
        val combined = terms.sumOf { it.first * it.second } / sqrt(terms.sumOf { it.first * it.first })
        val score = (100 * normalCdf(combined)).coerceIn(1.0, 99.0)

        val confidence = minOf(1.0, base.size.toDouble() / FULL_CONFIDENCE_NIGHTS) * hrvConfidence
        return Metric.Estimated(RecoveryResult(score, hrvZ, rhrZ, sleepZ, base.size, respZ), METHOD, confidence.coerceIn(0.0, 1.0))
    }

    /** Φ(x) via the Abramowitz–Stegun 7.1.26 erf approximation (|error| < 1.5e-7). */
    internal fun normalCdf(x: Double): Double {
        val z = abs(x) / sqrt(2.0)
        val t = 1 / (1 + 0.3275911 * z)
        val erf = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-z * z)
        return if (x >= 0) 0.5 * (1 + erf) else 0.5 * (1 - erf)
    }
}
