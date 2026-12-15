package dev.whoop4.bloop.analytics

/**
 * The windows WHOOP describes for its overnight HRV and resting heart rate: 5 minutes long, a new one every
 * 30 seconds through the whole sleep period, with windows in awake periods left out, then a weighted average in
 * which likely slow-wave (deep) sleep and later windows count more.
 *
 * A wrist band can't tell deep sleep apart reliably, so Bloop uses its signature instead: the calmest third of the
 * night's windows (lowest heart rate) count [CALM_WEIGHT]×. Later windows count up to 3× (1 + 2·position²).
 */
internal object SleepWindows {
    const val LENGTH_MS = 5 * 60_000L
    const val STEP_MS = 30_000L
    /** A window overlapping wake by more than this share is left out. */
    const val MAX_WAKE_SHARE = 0.10
    const val CALM_WEIGHT = 3.0
    const val CALM_PERCENTILE = 33.0

    /** Window start times inside [fromMs, toMs) that are not mostly awake. */
    fun starts(fromMs: Long, toMs: Long, wake: List<Pair<Long, Long>>): List<Long> {
        val out = ArrayList<Long>()
        var t = fromMs
        while (t + LENGTH_MS <= toMs) {
            val overlap = wake.sumOf { (a, b) -> (minOf(b, t + LENGTH_MS) - maxOf(a, t)).coerceAtLeast(0) }
            if (overlap <= MAX_WAKE_SHARE * LENGTH_MS) out += t
            t += STEP_MS
        }
        return out
    }

    /** Mean heart rate per window start (NaN without samples). [hr] must be sorted by time. */
    fun meanHr(hr: List<HrPoint>, starts: List<Long>): DoubleArray {
        val ts = LongArray(hr.size) { hr[it].tsMs }
        val prefix = DoubleArray(hr.size + 1).also { for (i in hr.indices) it[i + 1] = it[i] + hr[i].hr }
        return DoubleArray(starts.size) { k ->
            val lo = lowerBound(ts, starts[k]); val hi = lowerBound(ts, starts[k] + LENGTH_MS)
            if (hi > lo) (prefix[hi] - prefix[lo]) / (hi - lo) else Double.NaN
        }
    }

    /** Weight of each window: later and calmer (lower heart rate) windows count more. */
    fun weights(starts: List<Long>, fromMs: Long, toMs: Long, windowHr: DoubleArray?): DoubleArray {
        val span = (toMs - fromMs - LENGTH_MS).coerceAtLeast(1).toDouble()
        val known = windowHr?.filter { !it.isNaN() }.orEmpty()
        val calmBelow = if (known.size >= 3) percentile(known, CALM_PERCENTILE) else Double.NaN
        val median = if (known.size >= 3) median(known) else Double.NaN
        return DoubleArray(starts.size) { k ->
            val pos = ((starts[k] - fromMs) / span).coerceIn(0.0, 1.0)
            // Calm = in the lowest third and strictly below the median (so a flat night doesn't make every window calm).
            val calm = windowHr != null && !calmBelow.isNaN() && !windowHr[k].isNaN() && windowHr[k] <= calmBelow && windowHr[k] < median
            (1 + 2 * pos * pos) * (if (calm) CALM_WEIGHT else 1.0)
        }
    }

    fun lowerBound(a: LongArray, x: Long): Int {
        var lo = 0; var hi = a.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (a[mid] < x) lo = mid + 1 else hi = mid }
        return lo
    }
}
