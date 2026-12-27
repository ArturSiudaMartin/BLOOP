package dev.whoop4.bloop.analytics

import kotlin.math.sqrt

/**
 * Finds workouts in heart rate and wrist movement, in four steps:
 *
 *  1. **Pieces.** A piece starts when heart rate reaches zone 1 ([detect]'s thresholdBpm) and holds it for [HOLD_MS]; it
 *     ends when heart rate stays below zone 1 for as long. Shorter bounces across the line change nothing.
 *  2. **Pauses.** Pieces belong to one workout when the pause between them (rest between sets, traffic lights) is at most
 *     [PAUSE_MS], or [LONG_PAUSE_MS] while heart rate stays raised. A short burst after a longer pause (stairs on the way
 *     home) isn't added at either end.
 *  3. **Start and end.** Heart rate lags behind effort, so the start moves back (at most [EDGE_MS]) to where you began
 *     moving, and the end moves to where you stopped. Without movement data, the start follows the climb in heart rate.
 *  4. **Checks.** At least [MIN_DURATION_MS] long, with [MIN_ACTIVE_MS] of it, and [MIN_ACTIVE_SHARE] of it, in zone 1 or
 *     above. A joined workout that fails the last two is reported as its long enough pieces instead.
 *
 * A workout that could still go on at the newest reading is reported in [Result.inProgressSinceMs], not as a workout.
 */
object WorkoutDetector {
    const val MIN_DURATION_MS = 15 * 60_000L
    /** A pause up to this long never ends a workout. */
    const val PAUSE_MS = 5 * 60_000L
    /** A pause up to this long doesn't either, while heart rate stays raised. */
    const val LONG_PAUSE_MS = 10 * 60_000L
    const val MIN_ACTIVE_MS = 10 * 60_000L
    const val MIN_ACTIVE_SHARE = 0.5
    const val HOLD_MS = 30_000L
    const val EDGE_MS = 5 * 60_000L
    private const val MAX_TRIM_MS = 10 * 60_000L
    private const val RUN_GAP_MS = 15_000L        // a hole in the data this long restarts the 30-second count
    private const val STOP_GAP_MS = 5 * 60_000L   // a hole this long ends a piece
    private const val STEP_MS = 30_000L           // movement and heart rate are compared per half minute
    private const val MIN_MOVEMENT = 0.05         // g per second: a workout calmer than this says nothing about its edges
    private const val STILL_MOVING = 0.5          // share of the workout's own movement that counts as still going
    private const val STOPPED = 0.3               // … and below which you have stopped
    private const val CLIMB_BPM = 2.0

    data class Result(val workouts: List<Pair<Long, Long>>, val inProgressSinceMs: Long?)

    /** [raisedBpm]: heart rate above this is still clearly raised, though below zone 1. */
    fun detect(hr: List<HrPoint>, thresholdBpm: Int, nowMs: Long, raisedBpm: Double = thresholdBpm * 0.85,
               minDurationMs: Long = MIN_DURATION_MS): Result {
        val pts = hr.filter { it.hr > 0 }
        val last = pts.lastOrNull()?.tsMs ?: return Result(emptyList(), null)
        val pieces = pieces(pts, thresholdBpm)
        val groups = ArrayList<MutableList<Pair<Long, Long>>>()
        for (p in pieces) {
            val g = groups.lastOrNull()
            if (g != null && isPause(pts, g.last().second, p.first, raisedBpm)) g += p else groups += mutableListOf(p)
        }

        // It may go on after the newest reading: wait for the next sync, unless the readings stopped a while ago.
        var inProgress: Long? = null
        if (nowMs - last <= STOP_GAP_MS && groups.isNotEmpty() && last - groups.last().last().second < LONG_PAUSE_MS)
            inProgress = groups.removeAt(groups.lastIndex).first().first

        val out = ArrayList<Pair<Long, Long>>()
        fun report(g: List<Pair<Long, Long>>) {
            val (s, e) = edges(pts, g, raisedBpm)
            val from = maxOf(s, out.lastOrNull()?.second ?: s)
            if (e - from >= minDurationMs) out += from to e
        }
        for (g in groups) {
            dropStrays(g)
            val active = g.sumOf { length(it) }
            if (active >= minOf(MIN_ACTIVE_MS, minDurationMs) && active >= MIN_ACTIVE_SHARE * (g.last().second - g.first().first)) report(g)
            else g.filter { length(it) >= minDurationMs }.forEach { report(listOf(it)) }
        }
        return Result(out, inProgress)
    }

    private fun length(p: Pair<Long, Long>) = p.second - p.first

    private fun pieces(pts: List<HrPoint>, thresholdBpm: Int): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var inside = false
        var start = 0L
        var runStart: Long? = null   // first reading of the current above-zone (outside) or below-zone (inside) run
        var prev = pts.first().tsMs
        fun close(end: Long) { out += start to end; inside = false; runStart = null }
        for (p in pts) {
            val t = p.tsMs
            if (inside && t - prev > STOP_GAP_MS) close(prev)
            if (t - prev > RUN_GAP_MS) runStart = null
            if ((p.hr >= thresholdBpm) != inside) {
                val rs = runStart ?: t.also { runStart = it }
                if (t - rs >= HOLD_MS) { if (inside) close(rs) else { inside = true; start = rs; runStart = null } }
            } else runStart = null
            prev = t
        }
        if (inside) close(runStart ?: prev)
        return out
    }

    private fun isPause(pts: List<HrPoint>, from: Long, to: Long, raisedBpm: Double): Boolean {
        if (to - from <= PAUSE_MS) return true
        if (to - from > LONG_PAUSE_MS) return false
        val between = slice(pts, from, to)
        return between.size >= (to - from) / 2000 && median(between.map { it.hr.toDouble() }) >= raisedBpm
    }

    /** Removes first and last pieces shorter than half the pause that separates them from the rest. */
    private fun dropStrays(g: MutableList<Pair<Long, Long>>) {
        while (g.size > 1 && length(g.last()) * 2 < g.last().first - g[g.size - 2].second) g.removeAt(g.lastIndex)
        while (g.size > 1 && length(g.first()) * 2 < g[1].first - g.first().second) g.removeAt(0)
    }

    private fun edges(pts: List<HrPoint>, g: List<Pair<Long, Long>>, raisedBpm: Double): Pair<Long, Long> {
        val start = g.first().first; val end = g.last().second
        val steps = g.flatMap { (a, b) -> (a until b step STEP_MS).toList() }
        val moves = steps.mapNotNull { movement(pts, it, it + STEP_MS) }
        val level = if (moves.size * 2 >= steps.size && moves.isNotEmpty()) median(moves).takeIf { it >= MIN_MOVEMENT } else null
        fun bpm(at: Long) = slice(pts, at, at + STEP_MS).takeIf { it.size >= 5 }?.map { it.hr }?.average()
        fun moving(at: Long, share: Double) = movement(pts, at, at + STEP_MS)?.let { it >= share * level!! }

        var s = start
        while (start - s < EDGE_MS) {
            val here = bpm(s - STEP_MS) ?: break
            val climbing = here <= (bpm(s) ?: break) - CLIMB_BPM
            val goesOn = if (level != null) moving(s - STEP_MS, STILL_MOVING) == true && (climbing || here >= raisedBpm)
                else climbing && here >= raisedBpm
            if (!goesOn) break
            s -= STEP_MS
        }

        var e = end
        if (level != null) {
            // Stopped before heart rate came down: back to the last half minute with real movement.
            while (end - e < MAX_TRIM_MS && e - STEP_MS > s && moving(e - STEP_MS, STOPPED) == false) e -= STEP_MS
            // Still nothing after the longest trim: not a cool-down but a workout with a still wrist (e.g. a spin bike).
            if (end - e >= MAX_TRIM_MS) e = end
            if (e == end) while (e - end < EDGE_MS && moving(e, STILL_MOVING) == true && (bpm(e) ?: 0.0) >= raisedBpm) e += STEP_MS
        }
        return s to e
    }

    /** Average change of the accelerometer from one second to the next, in g; null without enough readings. */
    internal fun movement(pts: List<HrPoint>, from: Long, to: Long): Double? {
        var sum = 0.0; var n = 0
        var p: HrPoint? = null
        for (q in slice(pts, from, to)) {
            if (q.ax == null || q.ay == null || q.az == null) continue
            p?.takeIf { q.tsMs - it.tsMs <= 2_000 }?.let {
                val x = (q.ax - it.ax!!).toDouble(); val y = (q.ay - it.ay!!).toDouble(); val z = (q.az - it.az!!).toDouble()
                sum += sqrt(x * x + y * y + z * z); n++
            }
            p = q
        }
        return if (n >= (to - from) / 5_000) sum / n else null
    }

    /** The readings in [from, to); [pts] is in time order. */
    private fun slice(pts: List<HrPoint>, from: Long, to: Long): List<HrPoint> {
        fun index(ms: Long) = pts.binarySearchBy(ms) { it.tsMs }.let { i ->
            if (i < 0) -i - 1 else { var k = i; while (k > 0 && pts[k - 1].tsMs == ms) k--; k }
        }
        val a = index(from)
        return pts.subList(a, maxOf(a, index(to)))
    }
}
