package dev.whoop4.bloop.analytics

import kotlin.math.ln
import kotlin.math.sqrt

data class HrvResult(val rmssdMs: Double, val lnRmssd: Double, val windows: Int, val artefactFraction: Double)

/**
 * Heart-rate variability as RMSSD (Task Force of the ESC/NASPE, 1996) over clean RR intervals, measured the way
 * WHOOP describes: 5-minute windows stepping every 30 s through the sleep period, awake periods left out, and a
 * weighted average that favours calm (deep-sleep-like) and later windows (see [SleepWindows]). A window counts if
 * it holds at least [MIN_DIFFS_PER_WINDOW] successive differences.
 */
object Hrv {
    const val METHOD = "rmssd-5min-weighted-v2"
    const val WINDOW_MS = SleepWindows.LENGTH_MS
    const val MIN_DIFFS_PER_WINDOW = 60
    /** Independent 5-minute windows' worth of data needed (overlapping windows step 30 s: 10 per 5 min). */
    const val MIN_WINDOWS = 3

    /** RMSSD over all runs, or null with fewer than 2 successive differences. */
    fun rmssd(segments: List<List<RrPoint>>): Double? {
        var sum = 0.0
        var n = 0
        for (seg in segments) for (i in 1 until seg.size) {
            val d = seg[i].rrMs - seg[i - 1].rrMs
            sum += d * d; n++
        }
        return if (n < 2) null else sqrt(sum / n)
    }

    /**
     * Nightly HRV over [fromMs, toMs) (the sleep period). [wake] = awake periods to leave out; [hr] (sorted) marks
     * the calm windows. Both optional.
     */
    fun nightly(rr: List<RrPoint>, fromMs: Long, toMs: Long, wake: List<Pair<Long, Long>> = emptyList(),
                hr: List<HrPoint> = emptyList()): Metric<HrvResult> {
        val inWindow = rr.filter { it.tsMs in fromMs until toMs }
        if (inWindow.isEmpty()) return Metric.Missing("no RR intervals during sleep")
        val clean = RrCleaner.clean(inWindow)

        // Squared successive differences, taken only inside a clean run, stamped with the later beat.
        val ts = ArrayList<Long>(); val sq = ArrayList<Double>()
        for (seg in clean.segments) for (i in 1 until seg.size) {
            val d = seg[i].rrMs - seg[i - 1].rrMs
            ts += seg[i].tsMs; sq += d * d
        }
        val order = ts.indices.sortedBy { ts[it] }
        val tsA = LongArray(order.size) { ts[order[it]] }
        val prefix = DoubleArray(order.size + 1).also { for (i in order.indices) it[i + 1] = it[i] + sq[order[i]] }

        val starts = SleepWindows.starts(fromMs, toMs, wake)
        val usable = ArrayList<Long>(); val values = ArrayList<Double>()
        for (t in starts) {
            val lo = SleepWindows.lowerBound(tsA, t); val hi = SleepWindows.lowerBound(tsA, t + WINDOW_MS)
            if (hi - lo >= MIN_DIFFS_PER_WINDOW) { usable += t; values += sqrt((prefix[hi] - prefix[lo]) / (hi - lo)) }
        }
        val independent = usable.size * SleepWindows.STEP_MS / WINDOW_MS.toDouble()
        if (independent < MIN_WINDOWS) {
            return Metric.Missing("only ${"%.0f".format(independent)} usable 5-minute RR windows (need $MIN_WINDOWS)")
        }
        val windowHr = if (hr.isEmpty()) null else SleepWindows.meanHr(hr, usable)
        val w = SleepWindows.weights(usable, fromMs, toMs, windowHr)
        val value = values.indices.sumOf { w[it] * values[it] } / w.sum()
        val coverage = usable.size / starts.size.coerceAtLeast(1).toDouble()
        // Full confidence once half the (non-wake) windows are usable and there are no artefacts.
        val confidence = (coverage / 0.5).coerceAtMost(1.0) * (1 - clean.artefactFraction)
        return Metric.Derived(HrvResult(value, ln(value), usable.size, clean.artefactFraction), METHOD, confidence.coerceIn(0.0, 1.0))
    }
}
