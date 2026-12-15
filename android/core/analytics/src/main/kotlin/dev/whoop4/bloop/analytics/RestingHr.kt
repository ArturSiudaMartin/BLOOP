package dev.whoop4.bloop.analytics

/**
 * Resting heart rate, WHOOP-style: a weighted average of 5-minute mean heart rates through the sleep period
 * (windows every 30 s, awake periods left out, calm and later windows counting more: see [SleepWindows]),
 * not the single lowest window. A window needs 80 % of its seconds covered. The 5th percentile of all sleep HR
 * is kept alongside as a cross-check.
 */
object RestingHr {
    const val METHOD = "5min-weighted-v2"
    const val WINDOW_MS = SleepWindows.LENGTH_MS
    const val MIN_COVERAGE = 0.8

    data class Result(val bpm: Double, val p5Bpm: Double)

    fun during(hr: List<HrPoint>, fromMs: Long, toMs: Long, wake: List<Pair<Long, Long>> = emptyList()): Metric<Result> {
        val pts = hr.filter { it.tsMs in fromMs until toMs && it.hr in 25..220 }.sortedBy { it.tsMs }
        if (pts.isEmpty()) return Metric.Missing("no heart rate during sleep")

        val needed = (WINDOW_MS / 1000 * MIN_COVERAGE).toInt()
        val ts = LongArray(pts.size) { pts[it].tsMs }
        val starts = SleepWindows.starts(fromMs, toMs, wake).filter { t ->
            SleepWindows.lowerBound(ts, t + WINDOW_MS) - SleepWindows.lowerBound(ts, t) >= needed
        }
        if (starts.isEmpty()) return Metric.Missing("no 5-minute window with enough heart-rate samples")
        val means = SleepWindows.meanHr(pts, starts)
        val w = SleepWindows.weights(starts, fromMs, toMs, means)
        val bpm = starts.indices.sumOf { w[it] * means[it] } / w.sum()
        val p5 = percentile(pts.map { it.hr.toDouble() }, 5.0)
        val coverage = pts.size / ((toMs - fromMs) / 1000.0)
        return Metric.Derived(Result(bpm, p5), METHOD, coverage.coerceIn(0.0, 1.0))
    }
}
