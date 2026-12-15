package dev.whoop4.bloop.analytics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Breathing rate during sleep from respiratory sinus arrhythmia: the heartbeat interval speeds up on each breath in
 * and slows on each breath out, so the RR series oscillates at the breathing frequency (WHOOP derives its
 * respiratory rate from the same heart data). Per non-overlapping 5-minute window outside wake: clean RR resampled
 * at 2 Hz, detrended, Hann-windowed, and the strongest frequency between 6 and 27 breaths/min taken if it stands
 * out clearly (at least [MIN_PEAK_SHARE] of the band's power within ±0.025 Hz of the peak). The night's value is the median of those windows.
 */
object RespiratoryRate {
    const val METHOD = "rsa-spectral-5min-v1"
    private const val WINDOW_MS = 5 * 60_000L
    private const val FS = 2.0
    private const val MIN_HZ = 0.10
    private const val MAX_HZ = 0.45
    private const val STEP_HZ = 0.005
    private const val MAX_INTERP_GAP_MS = 3_000L
    /** Share of the band's power that must lie within ±[PEAK_HALF_WIDTH_HZ] of the peak (a clear rhythm, not noise). */
    private const val MIN_PEAK_SHARE = 0.40
    private const val PEAK_HALF_WIDTH_HZ = 0.025
    const val MIN_WINDOWS = 3

    fun during(rr: List<RrPoint>, fromMs: Long, toMs: Long, wake: List<Pair<Long, Long>> = emptyList()): Metric<Double> {
        val clean = RrCleaner.clean(rr.filter { it.tsMs in fromMs until toMs })
        // One value per timestamp (records can carry two beats), in time order.
        val pts = clean.segments.flatten().groupBy { it.tsMs }.map { (t, v) -> t to v.map { it.rrMs }.average() }.sortedBy { it.first }
        if (pts.size < 200) return Metric.Missing("not enough RR intervals during sleep")
        val ts = LongArray(pts.size) { pts[it].first }

        val rates = ArrayList<Double>()
        var possible = 0
        var t = fromMs
        while (t + WINDOW_MS <= toMs) {
            val overlap = wake.sumOf { (a, b) -> (minOf(b, t + WINDOW_MS) - maxOf(a, t)).coerceAtLeast(0) }
            if (overlap <= 0.1 * WINDOW_MS) {
                possible++
                windowRate(pts, ts, t)?.let { rates += it }
            }
            t += WINDOW_MS
        }
        if (rates.size < MIN_WINDOWS) return Metric.Missing("only ${rates.size} 5-minute windows with a clear breathing rhythm (need $MIN_WINDOWS)")
        val confidence = (rates.size / possible.coerceAtLeast(1).toDouble() / 0.5).coerceAtMost(1.0)
        return Metric.Derived(median(rates), METHOD, confidence)
    }

    /** Breaths per minute in [t0, t0 + 5 min), or null when the data has gaps or no clear rhythm. */
    internal fun windowRate(pts: List<Pair<Long, Double>>, ts: LongArray, t0: Long): Double? {
        var i = SleepWindows.lowerBound(ts, t0)
        val end = SleepWindows.lowerBound(ts, t0 + WINDOW_MS)
        if (end - i < 150) return null
        val n = (WINDOW_MS / 1000.0 * FS).toInt()
        val x = DoubleArray(n)
        for (k in 0 until n) {
            val tk = t0 + (k * 1000.0 / FS).toLong()
            while (i + 1 < end && ts[i + 1] <= tk) i++
            if (ts[i] > tk || i + 1 >= end) {
                // The last few samples of a window may run past the final beat: hold the last value; elsewhere it's a gap.
                if (k == 0 || k < n - 4) return null
                x[k] = x[k - 1]; continue
            }
            val (ta, va) = pts[i]; val (tb, vb) = pts[i + 1]
            if (tb - ta > MAX_INTERP_GAP_MS) return null
            x[k] = va + (vb - va) * (tk - ta) / (tb - ta).toDouble()
        }
        // Remove the linear trend, then taper with a Hann window.
        val mt = (n - 1) / 2.0; val mx = x.average()
        var sxy = 0.0; var sxx = 0.0
        for (k in 0 until n) { sxy += (k - mt) * (x[k] - mx); sxx += (k - mt) * (k - mt) }
        val slope = sxy / sxx
        for (k in 0 until n) x[k] = (x[k] - mx - slope * (k - mt)) * (0.5 - 0.5 * cos(2 * PI * k / (n - 1)))

        val freqs = ArrayList<Double>(); val power = ArrayList<Double>()
        var f = MIN_HZ
        while (f <= MAX_HZ + 1e-9) {
            var re = 0.0; var im = 0.0
            for (k in 0 until n) { val a = 2 * PI * f * k / FS; re += x[k] * cos(a); im -= x[k] * sin(a) }
            freqs += f; power += re * re + im * im
            f += STEP_HZ
        }
        val total = power.sum()
        if (total <= 0) return null
        val best = power.indices.maxBy { power[it] }
        val near = power.indices.filter { kotlin.math.abs(freqs[it] - freqs[best]) <= PEAK_HALF_WIDTH_HZ + 1e-9 }.sumOf { power[it] }
        if (near < MIN_PEAK_SHARE * total) return null
        return freqs[best] * 60
    }
}
