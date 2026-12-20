package dev.whoop4.bloop.analytics

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sqrt

enum class SleepState { ASLEEP, WAKE }

data class SleepSegment(val startMs: Long, val endMs: Long, val state: SleepState)

data class SleepResult(
    /** Sleep period: from first falling asleep to final waking (the HDCZA "sleep period time window"). */
    val startMs: Long,
    val endMs: Long,
    val asleepMs: Long,
    val awakeMs: Long,
    val segments: List<SleepSegment>,
    /** Fraction of the sleep period with motion data. */
    val coverage: Double,
    /** Wake bouts between falling asleep and final waking (WHOOP calls these disturbances). */
    val disturbances: Int = segments.count { it.state == SleepState.WAKE },
) {
    val inBedMs: Long get() = endMs - startMs
    val efficiency: Double get() = if (inBedMs == 0L) 0.0 else asleepMs.toDouble() / inBedMs
}

/**
 * Sleep from wrist motion, following van Hees et al.:
 *  - **Sleep period** (2018, "HDCZA", Sci Rep 8:12975): the arm angle z = atan(az / √(ax²+ay²)) per 5-s epoch;
 *    absolute change between epochs; 5-minute rolling median; threshold = 10th percentile × 15 (bounded to
 *    0.13–0.50°); quiet blocks longer than 30 min, joined across gaps shorter than 60 min; the longest
 *    block is the main sleep period.
 *  - **Sleep vs wake inside it**, scored like WHOOP's (which stages sleep from heart rate, HRV and motion in
 *    30-second epochs): an epoch is awake when the arm moves (angle change > 5° between 5-s samples) *and* heart
 *    rate rises above the local sleeping level (30th percentile of the surrounding ±30 min, + max(6 bpm, 10 %))
 *    in that epoch or the next one. Moving for 2 minutes or more is awake even without a rise, and so is any
 *    movement in an epoch without heart rate. A posture change with a steady heart rate stays asleep. Sleep
 *    of under a minute between two awake epochs is joined into the wake bout.
 * Only the angle is used, so the accelerometer's unit does not matter. Seconds without a band sample
 * (off the wrist, or HR = 0 records, which are not stored) count as missing, never as quiet.
 * This is an estimate; light / deep / REM stages are not attempted.
 */
object SleepDetector {
    const val METHOD = "hdcza+hr-wake-v2"
    /** Sleep/wake scoring epoch, as in polysomnography and WHOOP. */
    const val WAKE_EPOCH_MS = 30_000L
    private const val PER_WAKE_EPOCH = (WAKE_EPOCH_MS / 5_000L).toInt()
    private const val MOVE_DEG = 5.0
    private const val HR_RISE_MIN_BPM = 6.0
    private const val HR_RISE_FRAC = 0.10
    private const val HR_BASE_HALF = 60            // ±30 min of 30-s epochs
    private const val HR_BASE_PCT = 30.0
    private const val SUSTAINED_MOVE_EPOCHS = 4    // 2 min of movement = awake
    private const val MIN_SLEEP_BETWEEN_WAKE = 2   // shorter sleep between wake epochs is joined into the bout
    private const val MAX_BRIDGE_WAKE_EPOCHS = 30  // 15 min
    const val EPOCH_MS = 5_000L
    private const val ROLL_EPOCHS = 60          // 5 min
    private const val MIN_BLOCK_MS = 30 * 60_000L
    private const val MAX_GAP_MS = 60 * 60_000L
    /** Data gaps up to this long between quiet/asleep epochs are bridged (bands drop records now and then). */
    private const val MAX_BRIDGE_EPOCHS = 180   // 15 min
    private const val MIN_ROLL_VALUES = 10
    const val MIN_SLEEP_PERIOD_MS = 2 * 60 * 60_000L

    /** A time range in 5-s epochs: arm angle and its change (NaN = no data), and heart rate. */
    internal class Epochs(val fromMs: Long, val n: Int, val angle: DoubleArray, val diff: DoubleArray, val hrSum: DoubleArray, val hrN: IntArray) {
        /** 5-minute rolling median of the angle change (needs [MIN_ROLL_VALUES] values in the window). */
        val rolled: DoubleArray by lazy {
            DoubleArray(n) { i ->
                val lo = maxOf(0, i - ROLL_EPOCHS / 2); val hi = minOf(n, i + ROLL_EPOCHS / 2)
                val vals = (lo until hi).map { diff[it] }.filter { !it.isNaN() }
                if (vals.size >= MIN_ROLL_VALUES) median(vals) else Double.NaN
            }
        }
        fun ms(i: Int) = fromMs + i * EPOCH_MS
    }

    internal fun epochs(hr: List<HrPoint>, fromMs: Long, toMs: Long): Epochs {
        val n = ((toMs - fromMs) / EPOCH_MS).toInt().coerceAtLeast(0)
        // Arm angle per epoch (median of the samples in it), NaN where there is no data.
        val buckets = arrayOfNulls<MutableList<Double>>(n)
        val hrSum = DoubleArray(n); val hrN = IntArray(n)
        for (p in hr) {
            if (p.tsMs < fromMs || p.tsMs >= fromMs + n * EPOCH_MS) continue
            if (p.hr in 25..220) { val k = ((p.tsMs - fromMs) / EPOCH_MS).toInt(); hrSum[k] += p.hr; hrN[k]++ }
            val ax = p.ax ?: continue; val ay = p.ay ?: continue; val az = p.az ?: continue
            val h = sqrt((ax * ax + ay * ay).toDouble())
            if (h == 0.0 && az == 0f) continue
            val angle = Math.toDegrees(atan(az / h))
            val i = ((p.tsMs - fromMs) / EPOCH_MS).toInt()
            (buckets[i] ?: mutableListOf<Double>().also { buckets[i] = it }) += angle
        }
        val angle = DoubleArray(n) { i -> buckets[i]?.let { median(it) } ?: Double.NaN }
        val diff = DoubleArray(n) { i -> if (i == 0) Double.NaN else abs(angle[i] - angle[i - 1]) }
        return Epochs(fromMs, n, angle, diff, hrSum, hrN)
    }

    fun detect(hr: List<HrPoint>, fromMs: Long, toMs: Long): Metric<SleepResult> {
        val n = ((toMs - fromMs) / EPOCH_MS).toInt()
        if (n <= ROLL_EPOCHS) return Metric.Missing("window too short")
        val e = epochs(hr, fromMs, toMs)
        val present = e.angle.count { !it.isNaN() }
        if (present < n / 10) return Metric.Missing("not enough motion data in the night window (${present * 100 / n}% covered)")

        val rolled = e.rolled
        val valid = rolled.filter { !it.isNaN() }
        if (valid.isEmpty()) return Metric.Missing("not enough continuous motion data")
        val threshold = (percentile(valid, 10.0) * 15).coerceIn(0.13, 0.50)

        // Quiet blocks > 30 min, joined across gaps < 60 min; the longest is the sleep period.
        val quiet = bridgeGaps(BooleanArray(n) { !rolled[it].isNaN() && rolled[it] < threshold }, BooleanArray(n) { rolled[it].isNaN() })
        val blocks = runs(n) { quiet[it] }
            .filter { (a, b) -> (b - a) * EPOCH_MS > MIN_BLOCK_MS }
        if (blocks.isEmpty()) return Metric.Missing("no sustained period of rest found")
        val joined = mutableListOf(blocks.first())
        for (b in blocks.drop(1)) {
            val last = joined.last()
            if ((b.first - last.second) * EPOCH_MS < MAX_GAP_MS) joined[joined.size - 1] = last.first to b.second
            else joined += b
        }
        val (spStart, spEnd) = joined.maxBy { it.second - it.first }
        if ((spEnd - spStart) * EPOCH_MS < MIN_SLEEP_PERIOD_MS) return Metric.Missing("longest rest period is under 2 hours")

        val result = score(e, spStart, spEnd) ?: return Metric.Missing("no sleep detected in the rest period")
        // Wrist actigraphy agrees well with PSG on sleep/wake for the sleep period; confidence tracks data coverage.
        return Metric.Estimated(result, METHOD, (0.8 * result.coverage).coerceIn(0.0, 1.0))
    }

    /**
     * Sleep vs wake inside the epochs [spStart, spEnd), in 30-s epochs: movement together with a heart-rate rise.
     * The result runs from sleep onset to final waking; null when nothing in it is sleep.
     */
    internal fun score(e: Epochs, spStart: Int, spEnd: Int): SleepResult? {
        val n = e.n; val fromMs = e.fromMs; val angle = e.angle; val diff = e.diff; val hrSum = e.hrSum; val hrN = e.hrN
        val m = ((spEnd - spStart) + PER_WAKE_EPOCH - 1) / PER_WAKE_EPOCH
        val moved = BooleanArray(m); val hasData = BooleanArray(m); val epochHr = DoubleArray(m) { Double.NaN }
        for (k in 0 until m) {
            var sum = 0.0; var cnt = 0
            for (i in spStart + k * PER_WAKE_EPOCH until minOf(spEnd, spStart + (k + 1) * PER_WAKE_EPOCH)) {
                if (!diff[i].isNaN()) { hasData[k] = true; if (diff[i] > MOVE_DEG) moved[k] = true }
                sum += hrSum[i]; cnt += hrN[i]
            }
            if (cnt > 0) epochHr[k] = sum / cnt
        }
        val hrBase = DoubleArray(m) { k ->
            val vals = (maxOf(0, k - HR_BASE_HALF) until minOf(m, k + HR_BASE_HALF + 1)).map { epochHr[it] }.filter { !it.isNaN() }
            if (vals.size >= 10) percentile(vals, HR_BASE_PCT) else Double.NaN
        }
        val hrUp = BooleanArray(m) { k ->
            !epochHr[k].isNaN() && !hrBase[k].isNaN() && epochHr[k] > hrBase[k] + maxOf(HR_RISE_MIN_BPM, HR_RISE_FRAC * hrBase[k])
        }
        val wake = BooleanArray(m) { k ->
            moved[k] && ((hrUp[k] || (k + 1 < m && hrUp[k + 1])) || epochHr[k].isNaN())
        }
        for ((a, b) in runs(m) { moved[it] }) if (b - a >= SUSTAINED_MOVE_EPOCHS) for (k in a until b) wake[k] = true
        // Epochs without data: sleep when sleep on both sides and the gap is short (dropped records), else wake.
        val asleepE = BooleanArray(m) { hasData[it] && !wake[it] }
        val bridgedE = bridgeGaps(asleepE, BooleanArray(m) { !hasData[it] }, MAX_BRIDGE_WAKE_EPOCHS)
        // Brief sleep between two wake epochs belongs to the wake bout.
        for ((a, b) in runs(m) { bridgedE[it] }) if (a > 0 && b < m && b - a < MIN_SLEEP_BETWEEN_WAKE) for (k in a until b) bridgedE[k] = false
        val asleep = BooleanArray(n)
        for (i in spStart until spEnd) asleep[i] = bridgedE[(i - spStart) / PER_WAKE_EPOCH]
        // Sleep can't start before the first or run past the last motion sample of the period (30-s rounding).
        val firstData = (spStart until spEnd).firstOrNull { !diff[it].isNaN() } ?: spStart
        val lastData = (spStart until spEnd).lastOrNull { !diff[it].isNaN() } ?: (spEnd - 1)
        for (i in spStart until firstData) asleep[i] = false
        for (i in lastData + 1 until spEnd) asleep[i] = false
        val segments = mutableListOf<SleepSegment>()
        var i = spStart
        while (i < spEnd) {
            var j = i
            while (j < spEnd && asleep[j] == asleep[i]) j++
            segments += SleepSegment(fromMs + i * EPOCH_MS, fromMs + j * EPOCH_MS, if (asleep[i]) SleepState.ASLEEP else SleepState.WAKE)
            i = j
        }
        // Trim leading/trailing wake so the period runs from sleep onset to final waking.
        while (segments.isNotEmpty() && segments.first().state == SleepState.WAKE) segments.removeAt(0)
        while (segments.isNotEmpty() && segments.last().state == SleepState.WAKE) segments.removeAt(segments.size - 1)
        if (segments.isEmpty()) return null

        val start = segments.first().startMs; val end = segments.last().endMs
        val asleepMs = segments.filter { it.state == SleepState.ASLEEP }.sumOf { it.endMs - it.startMs }
        val e0 = ((start - fromMs) / EPOCH_MS).toInt(); val e1 = ((end - fromMs) / EPOCH_MS).toInt()
        val coverage = (e0 until e1).count { !angle[it].isNaN() }.toDouble() / maxOf(1, e1 - e0)
        return SleepResult(start, end, asleepMs, (end - start) - asleepMs, segments, coverage)
    }

    /** Sets runs of [missing] epochs (≤ [MAX_BRIDGE_EPOCHS]) to true when [flags] is true on both sides. */
    internal fun bridgeGaps(flags: BooleanArray, missing: BooleanArray, maxGap: Int = MAX_BRIDGE_EPOCHS): BooleanArray {
        val out = flags.copyOf()
        var i = 0
        while (i < flags.size) {
            if (!missing[i]) { i++; continue }
            var j = i
            while (j < flags.size && missing[j]) j++
            if (i > 0 && j < flags.size && flags[i - 1] && flags[j] && j - i <= maxGap) for (k in i until j) out[k] = true
            i = j
        }
        return out
    }

    /** Maximal runs [a, b) of consecutive indices where [pred] holds. */
    internal fun runs(n: Int, pred: (Int) -> Boolean): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        var i = 0
        while (i < n) {
            if (!pred(i)) { i++; continue }
            var j = i
            while (j < n && pred(j)) j++
            out += i to j
            i = j
        }
        return out
    }
}

/**
 * Sleep performance with the fitted WHOOP model ([ScoreModel.sleepPerformance]): mostly how much of tonight's
 * sleep need you got (time asleep ÷ need, which counts fully up to 65 % and much less above it), plus sleep
 * efficiency (asleep ÷ the sleep period) and sleep consistency. Stored as 0..1.
 */
object SleepPerformance {
    const val METHOD = "whoop-fit-performance-v3"

    fun of(sleep: Metric<SleepResult>, needMs: Long, consistencyPct: Double? = null, params: ScoreModel.Params = ScoreModel.DEFAULT): Metric<Double> = when (sleep) {
        is Metric.Estimated -> {
            val pct = ScoreModel.sleepPerformance(sleep.value.asleepMs / 60_000.0, needMs / 60_000.0,
                sleep.value.efficiency.coerceIn(0.0, 1.0) * 100, consistencyPct, params)
            Metric.Estimated(pct / 100, METHOD, sleep.confidence)
        }
        is Metric.Missing -> sleep
        else -> Metric.Missing("unsupported sleep input")
    }
}
