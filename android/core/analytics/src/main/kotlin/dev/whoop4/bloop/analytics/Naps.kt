package dev.whoop4.bloop.analytics

/**
 * Finds naps: short sleeps outside the main night, from the same wrist-motion method as [SleepDetector]. Sitting still
 * looks much like sleep to a wrist band, so a still block only counts as a nap when heart rate agrees:
 *  - it has heart rate for most of the block, at or below [MAX_HR_OVER_REST] × the resting heart rate;
 *  - that is at least [MIN_HR_DROP] bpm lower than in the hour before it.
 * A nap is [MIN_NAP_MS] to [MAX_NAP_MS] long and is only reported once the arm has been moving again for [SETTLE_MS], so
 * the beginning of a night isn't mistaken for one. These limits are BLOOP's own, not fitted to WHOOP data.
 */
object NapDetector {
    const val MIN_NAP_MS = 20 * 60_000L
    const val MAX_NAP_MS = 4 * 60 * 60_000L
    const val SETTLE_MS = 60 * 60_000L
    const val MAX_HR_OVER_REST = 1.2
    const val MIN_HR_DROP = 3.0
    /** Lying still in bed just before or after the night is not a nap. */
    const val NIGHT_PAD_MS = 60 * 60_000L
    private const val QUIET_DEG = 0.30          // middle of the night method's 0.13-0.50 degree range
    private const val JOIN_MS = 10 * 60_000L    // a brief stir doesn't split a nap
    private const val MIN_BLOCK_MS = 10 * 60_000L
    private const val MIN_HR_COVERAGE = 0.8
    private const val MIN_MOTION_COVERAGE = 0.7
    private const val MAX_MISSING_EPOCHS = 60   // 5 min

    /** Naps in [fromMs, toMs) as (fell asleep, woke up). [nights] are the main sleep periods. */
    fun detect(hr: List<HrPoint>, fromMs: Long, toMs: Long, restingHr: Double, nights: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val lastMs = hr.maxOfOrNull { it.tsMs } ?: return emptyList()
        val e = SleepDetector.epochs(hr, fromMs, toMs)
        val rolled = e.rolled
        val quiet = SleepDetector.bridgeGaps(BooleanArray(e.n) { !rolled[it].isNaN() && rolled[it] < QUIET_DEG },
            BooleanArray(e.n) { rolled[it].isNaN() }, MAX_MISSING_EPOCHS)
        val blocks = join(SleepDetector.runs(e.n) { quiet[it] }).filter { length(it) >= MIN_BLOCK_MS }

        val out = ArrayList<Pair<Long, Long>>()
        // Rests close together belong to one sleep: too long in total, or not clearly over yet, and it isn't a nap.
        for (group in groups(blocks)) {
            val whole = group.first().first to group.last().second
            if (length(whole) > MAX_NAP_MS || lastMs < e.ms(whole.second) + SETTLE_MS) continue
            for (b in group) {
                if (b.first == 0) continue   // cut off by the start of the range
                val s = SleepDetector.score(e, b.first, b.second) ?: continue
                if (s.inBedMs < MIN_NAP_MS || s.coverage < MIN_MOTION_COVERAGE) continue
                if (nights.any { (a, z) -> a - NIGHT_PAD_MS < s.endMs && z + NIGHT_PAD_MS > s.startMs }) continue
                if (heartRateFits(e, s, restingHr)) out += s.startMs to s.endMs
            }
        }
        return out
    }

    private fun heartRateFits(e: SleepDetector.Epochs, s: SleepResult, restingHr: Double): Boolean {
        fun index(ms: Long) = ((ms - e.fromMs) / SleepDetector.EPOCH_MS).toInt().coerceIn(0, e.n)
        fun bpm(from: Int, to: Int) = (from until to).filter { e.hrN[it] > 0 }.map { e.hrSum[it] / e.hrN[it] }
        val a = index(s.startMs); val z = index(s.endMs)
        val during = bpm(a, z)
        if (during.isEmpty() || during.size < MIN_HR_COVERAGE * (z - a)) return false
        val level = median(during)
        if (level > restingHr * MAX_HR_OVER_REST) return false
        val before = bpm(index(s.startMs - 60 * 60_000L), a)
        return before.size < 60 || median(before) - level >= MIN_HR_DROP   // under 5 min of readings before it: can't compare
    }

    private fun length(b: Pair<Int, Int>) = (b.second - b.first) * SleepDetector.EPOCH_MS

    private fun join(blocks: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        for (b in blocks) {
            val last = out.lastOrNull()
            if (last != null && length(last.second to b.first) < JOIN_MS) out[out.size - 1] = last.first to b.second else out += b
        }
        return out
    }

    private fun groups(blocks: List<Pair<Int, Int>>): List<List<Pair<Int, Int>>> {
        val out = mutableListOf<MutableList<Pair<Int, Int>>>()
        for (b in blocks) {
            val last = out.lastOrNull()
            if (last != null && length(last.last().second to b.first) < SETTLE_MS) last += b else out += mutableListOf(b)
        }
        return out
    }
}

/** Time asleep in a nap whose start and end are known. */
object NapScorer {
    /** [scored] is false when the band has too little motion data for the nap, which then counts as asleep throughout. */
    data class Result(val asleepMs: Long, val scored: Boolean)

    private const val MIN_COVERAGE = 0.5

    fun of(hr: List<HrPoint>, fromMs: Long, toMs: Long): Result {
        val e = SleepDetector.epochs(hr, fromMs, toMs)
        if (e.n == 0 || e.angle.count { !it.isNaN() } < MIN_COVERAGE * e.n) return Result((toMs - fromMs).coerceAtLeast(0), false)
        return Result(SleepDetector.score(e, 0, e.n)?.asleepMs ?: 0, true)
    }
}
