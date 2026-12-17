package dev.whoop4.bloop.analytics

/** One night's recovery inputs. Null = that value was missing that night. [sleepPerformance] is 0..1. */
data class NightValues(val dayIndex: Long, val lnRmssd: Double?, val restingHr: Double?, val sleepPerformance: Double?,
                       val respiratoryRate: Double? = null, val rmssdMs: Double? = null, val skinTempC: Double? = null)

data class RecoveryResult(
    /** 1..99 %. */
    val score: Double,
    /** Tonight minus baseline: HRV (ms), resting HR (bpm), breathing (/min), skin temperature (°C); null = not counted. */
    val hrvDiff: Double,
    val rhrDiff: Double,
    val respDiff: Double?,
    val skinDiff: Double?,
    val sleepPerformancePct: Double?,
    val baselineNights: Int,
)

/**
 * Recovery with the fitted WHOOP model ([ScoreModel.recovery]): tonight's HRV, resting HR, breathing rate and skin
 * temperature, each minus its own baseline (exponentially weighted over the earlier nights, half-life 7 days, at
 * least [ScoreModel.Params.recMinBaseline] nights), plus sleep performance, through a logistic curve. HRV carries
 * most of the weight. An input without enough baseline nights sits at its average and doesn't move the score.
 */
object Recovery {
    const val METHOD = "whoop-fit-logistic-v3"
    const val MIN_NIGHTS = 4
    const val FULL_CONFIDENCE_NIGHTS = 14
    const val BASELINE_DAYS = 28

    fun of(today: NightValues, history: List<NightValues>, hrvConfidence: Double, params: ScoreModel.Params = ScoreModel.DEFAULT): Metric<RecoveryResult> {
        val hrv = today.rmssdMs ?: return Metric.Missing("no HRV for last night")
        val rhr = today.restingHr ?: return Metric.Missing("no resting heart rate for last night")
        val past = history.filter { it.dayIndex < today.dayIndex && it.dayIndex >= today.dayIndex - BASELINE_DAYS }
        fun base(f: (NightValues) -> Double?) = ScoreModel.baseline(past.mapNotNull { n -> f(n)?.let { n.dayIndex to it } }, today.dayIndex, params)
        val hrvBase = base { it.rmssdMs }
        val rhrBase = base { it.restingHr }
        val nights = past.count { it.rmssdMs != null && it.restingHr != null }
        if (hrvBase == null || rhrBase == null) return Metric.Missing("calibrating: $nights of $MIN_NIGHTS nights with HRV and resting HR")
        val respDiff = today.respiratoryRate?.let { r -> base { it.respiratoryRate }?.let { r - it } }
        val skinDiff = today.skinTempC?.let { t -> base { it.skinTempC }?.let { t - it } }
        val sp = today.sleepPerformance?.let { it * 100 }
        val score = ScoreModel.recovery(hrv - hrvBase, rhr - rhrBase, respDiff, skinDiff, sp, params).coerceIn(1.0, 99.0)
        val confidence = minOf(1.0, nights.toDouble() / FULL_CONFIDENCE_NIGHTS) * hrvConfidence
        return Metric.Estimated(RecoveryResult(score, hrv - hrvBase, rhr - rhrBase, respDiff, skinDiff, sp, nights), METHOD, confidence.coerceIn(0.0, 1.0))
    }
}
