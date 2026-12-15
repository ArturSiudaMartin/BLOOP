package dev.whoop4.bloop.analytics

data class NightAnalysis(
    val sleep: Metric<SleepResult>,
    val performance: Metric<Double>,
    val hrv: Metric<HrvResult>,
    val restingHr: Metric<RestingHr.Result>,
    /** Breaths per minute during sleep. */
    val respiratoryRate: Metric<Double> = Metric.Missing("not computed"),
)

/**
 * One night: find the main sleep period in [fromMs, toMs) (typically 18:00 the evening before to 14:00
 * on the wake-up day), then compute HRV, resting HR and breathing rate inside it, leaving out the awake
 * periods. Without a sleep period there are none of these: they are defined as sleep values, and daytime
 * values would not be comparable. [consistencyPct] (if known) goes into sleep performance.
 */
object NightAnalyzer {
    fun analyze(hr: List<HrPoint>, rr: List<RrPoint>, fromMs: Long, toMs: Long, sleepNeedMs: Long,
                consistencyPct: Double? = null): NightAnalysis {
        val sleep = SleepDetector.detect(hr, fromMs, toMs)
        val period = sleep.valueOrNull
            ?: return NightAnalysis(sleep, SleepPerformance.of(sleep, sleepNeedMs), Metric.Missing("no sleep detected"),
                Metric.Missing("no sleep detected"), Metric.Missing("no sleep detected"))
        val wake = period.segments.filter { it.state == SleepState.WAKE }.map { it.startMs to it.endMs }
        val sleepHr = hr.filter { it.tsMs in period.startMs until period.endMs }.sortedBy { it.tsMs }
        return NightAnalysis(
            sleep = sleep,
            performance = SleepPerformance.of(sleep, sleepNeedMs, consistencyPct),
            hrv = Hrv.nightly(rr, period.startMs, period.endMs, wake, sleepHr),
            restingHr = RestingHr.during(hr, period.startMs, period.endMs, wake),
            respiratoryRate = RespiratoryRate.during(rr, period.startMs, period.endMs, wake),
        )
    }
}
