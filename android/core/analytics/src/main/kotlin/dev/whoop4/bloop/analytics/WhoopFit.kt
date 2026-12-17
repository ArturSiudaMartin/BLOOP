package dev.whoop4.bloop.analytics

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Re-fits [ScoreModel.Params] to one person's WHOOP data export, the same way as the reference script
 * (whoop_approx.py): non-linear least squares for activity strain, day strain and recovery, ordinary least squares
 * for sleep debt, sleep need, consistency and sleep performance. Each model is kept only if it had enough rows and
 * fits that person's WHOOP numbers at least as well as the current parameters; otherwise the current ones stay.
 */
object WhoopFit {
    data class ModelFit(
        val name: String,
        val rows: Int,
        /** Mean absolute error against WHOOP's numbers with the parameters before, and after the fit. */
        val errorBefore: Double,
        val errorAfter: Double,
        val used: Boolean,
        val unit: String,
    )

    data class Result(val params: ScoreModel.Params, val fits: List<ModelFit>, val cycles: Int)

    /** Rows needed per fitted parameter (and at least [MIN_ROWS]) before a model is replaced. */
    const val ROWS_PER_PARAM = 4
    const val MIN_ROWS = 14

    private class Cycle(
        val start: String, val rec: Double?, val rhr: Double?, val hrv: Double?, val skin: Double?, val rr: Double?,
        val sp: Double?, val strain: Double?, val cal: Double?, val asl: Double?, val need: Double?, val debt: Double?,
        val eff: Double?, val cons: Double?, val onset: Double?, val wake: Double?,
    ) {
        var nap = 0.0
        var wload = 0.0
        var wcal = 0.0
    }

    fun fit(f: WhoopExport.Files, base: ScoreModel.Params = ScoreModel.DEFAULT): Result {
        val ct = f.cycles
        val cycles = ct.rows.mapNotNull { r ->
            val start = ct.str(r, "Cycle start time") ?: return@mapNotNull null
            Cycle(start, ct.num(r, "Recovery score %"), ct.num(r, "Resting heart rate (bpm)"), ct.num(r, "Heart rate variability (ms)"),
                ct.num(r, "Skin temp (celsius)"), ct.num(r, "Respiratory rate (rpm)"), ct.num(r, "Sleep performance %"),
                ct.num(r, "Day Strain"), ct.num(r, "Energy burned (cal)"), ct.num(r, "Asleep duration (min)"), ct.num(r, "Sleep need (min)"),
                ct.num(r, "Sleep debt (min)"), ct.num(r, "Sleep efficiency %"), ct.num(r, "Sleep consistency %"),
                WhoopExport.clockMinutes(ct.str(r, "Sleep onset")), WhoopExport.clockMinutes(ct.str(r, "Wake onset")))
        }.sortedBy { it.start }
        val byStart = cycles.associateBy { it.start }
        f.sleeps?.let { st -> st.rows.filter { st.bool(it, "Nap") }.forEach { r ->
            byStart[st.str(r, "Cycle start time")]?.let { it.nap += st.num(r, "Asleep duration (min)") ?: 0.0 } } }

        val fits = ArrayList<ModelFit>()
        var p = base

        // ---- 1a. activity strain = a·ln(1 + Σ minutes × weight), minutes below zone 1 and in zones 1–5
        val wt = f.workouts
        data class Workout(val start: String?, val m: DoubleArray, val strain: Double, val cal: Double)
        val workouts = wt?.rows?.mapNotNull { r ->
            val dur = wt.num(r, "Duration (min)") ?: return@mapNotNull null
            val z = (1..5).map { (wt.num(r, "HR Zone $it %") ?: return@mapNotNull null) / 100 * dur }
            val s = wt.num(r, "Activity Strain") ?: return@mapNotNull null
            Workout(wt.str(r, "Cycle start time"), doubleArrayOf(max(0.0, dur - z.sum())) + z.toDoubleArray(), s, wt.num(r, "Energy burned (cal)") ?: 0.0)
        }.orEmpty()
        run {
            val y = workouts.map { it.strain }.toDoubleArray()
            fun pred(q: DoubleArray, i: Int) = q[6] * ln(1 + (0..5).sumOf { workouts[i].m[it] * q[it] })
            val p0 = (base.zoneWeights + base.activityA).toDoubleArray()
            val best = if (workouts.size >= max(MIN_ROWS, 7 * ROWS_PER_PARAM)) {
                listOf(p0, p0.map { it * 0.5 }.toDoubleArray().also { it[6] = p0[6] }, p0.map { it * 2 }.toDoubleArray().also { it[6] = p0[6] })
                    .map { Lm.fit(it, DoubleArray(7), DoubleArray(7) { i -> if (i < 6) 5.0 else 50.0 }, y.size, ::pred, y) }
                    .minBy { sse(it, y, ::pred) }
            } else null
            val fitIt = record(fits, "Activity strain", "", y, p0, best, 7) { q, i -> pred(q, i) }
            if (fitIt != null) p = p.copy(zoneWeights = fitIt.take(6), activityA = fitIt[6])
        }
        // each cycle's workout load and calories, with the weights in use
        workouts.forEach { w -> w.start?.let { byStart[it] }?.let { c ->
            c.wload += (0..5).sumOf { w.m[it] * p.zoneWeights[it] }; c.wcal += w.cal } }

        // ---- 1b. day strain = A·(1 − e^(−k·(workout load + m·calories outside workouts)))
        run {
            val rows = cycles.filter { it.strain != null && it.cal != null }
            val y = rows.map { it.strain!! }.toDoubleArray()
            fun pred(q: DoubleArray, i: Int) = q[0] * (1 - exp(-q[1] * (rows[i].wload + q[2] * max(0.0, rows[i].cal!! - rows[i].wcal))))
            val p0 = doubleArrayOf(base.dayA, base.dayK, base.dayPerCal)
            val best = if (rows.size >= max(MIN_ROWS, 3 * ROWS_PER_PARAM))
                Lm.fit(p0, doubleArrayOf(5.0, 0.0, 0.0), doubleArrayOf(40.0, 5.0, 1.0), y.size, ::pred, y) else null
            record(fits, "Day strain", "", y, p0, best, 3) { q, i -> pred(q, i) }
                ?.let { p = p.copy(dayA = it[0], dayK = it[1], dayPerCal = it[2]) }
        }

        // ---- 2a. sleep debt = clip(b0 + b1·(last night's need − asleep), 0, cap)
        run {
            val rows = (1 until cycles.size).mapNotNull { i ->
                val a = cycles[i - 1]; val d = cycles[i].debt ?: return@mapNotNull null
                val dep = (a.need ?: return@mapNotNull null) - (a.asl ?: return@mapNotNull null)
                Pair(dep, d)
            }
            val cap = rows.maxOfOrNull { it.second }?.takeIf { it > base.debtCapMin } ?: base.debtCapMin
            val unc = rows.filter { it.second < cap }
            val ols = if (unc.size >= MIN_ROWS) Ols.fit(unc.map { doubleArrayOf(it.first) }, unc.map { it.second }, doubleArrayOf(base.debtSlope)) else null
            val y = rows.map { it.second }.toDoubleArray()
            fun pred(q: DoubleArray, i: Int) = (q[0] + q[1] * rows[i].first).coerceIn(0.0, cap)
            record(fits, "Sleep debt", "min", y, doubleArrayOf(base.debtIntercept, base.debtSlope), ols, 2) { q, i -> pred(q, i) }
                ?.let { p = p.copy(debtIntercept = it[0], debtSlope = it[1], debtCapMin = cap) }
        }

        // ---- 2b. sleep need = base + b1·debt + b2·yesterday's strain + b3·yesterday's naps
        run {
            val rows = (1 until cycles.size).mapNotNull { i ->
                val c = cycles[i]; val prev = cycles[i - 1]
                Pair(doubleArrayOf(c.debt ?: return@mapNotNull null, prev.strain ?: return@mapNotNull null, prev.nap), c.need ?: return@mapNotNull null)
            }
            val ols = if (rows.size >= max(MIN_ROWS, 4 * ROWS_PER_PARAM))
                Ols.fit(rows.map { it.first }, rows.map { it.second }, doubleArrayOf(base.needDebt, base.needPrevStrain, base.needPrevNapMin)) else null
            val y = rows.map { it.second }.toDoubleArray()
            fun pred(q: DoubleArray, i: Int) = q[0] + (0..2).sumOf { q[it + 1] * rows[i].first[it] }
            record(fits, "Sleep need", "min", y, doubleArrayOf(base.needBase, base.needDebt, base.needPrevStrain, base.needPrevNapMin), ols, 4) { q, i -> pred(q, i) }
                ?.let { p = p.copy(needBase = it[0], needDebt = it[1], needPrevStrain = it[2], needPrevNapMin = it[3]) }
        }

        // ---- 2c. consistency = clip(b0 + b1·drift); drift against the previous 4 nights, the night before weighing most
        val onClock = cycles.map { c -> c.onset?.let { if (it < 720) it + 1440 else it } to c.wake }
        val drift = cycles.indices.map { i ->
            if (i < 4) return@map null
            val (on, off) = onClock[i]; if (on == null || off == null) return@map null
            val prev = (1..4).map { b -> onClock[i - b] }
            if (prev.any { it.first == null || it.second == null }) return@map null
            val w = (1..4).map { ScoreModel.consistencyWeight(it) }; val ws = w.sum()
            (1..4).sumOf { b -> w[b - 1] * (abs(on - prev[b - 1].first!!) + abs(off - prev[b - 1].second!!)) } / ws
        }
        run {
            val rows = cycles.indices.mapNotNull { i -> Pair(drift[i] ?: return@mapNotNull null, cycles[i].cons ?: return@mapNotNull null) }
            val ols = if (rows.size >= MIN_ROWS) Ols.fit(rows.map { doubleArrayOf(it.first) }, rows.map { it.second }, doubleArrayOf(base.consSlope)) else null
            val y = rows.map { it.second }.toDoubleArray()
            record(fits, "Sleep consistency", "%", y, doubleArrayOf(base.consIntercept, base.consSlope), ols, 2) { q, i -> (q[0] + q[1] * rows[i].first).coerceIn(0.0, 100.0) }
                ?.let { p = p.copy(consIntercept = it[0], consSlope = it[1]) }
        }

        // ---- 2d. sleep performance = clip(b0 + b1·r + b2·max(0, r − knot) + b3·efficiency + b4·consistency)
        run {
            val k = base.spKnot
            val rows = cycles.mapNotNull { c ->
                val need = c.need?.takeIf { it > 0 } ?: return@mapNotNull null
                val r = min(100.0, (c.asl ?: return@mapNotNull null) / need * 100)
                Pair(doubleArrayOf(r, max(0.0, r - k), c.eff ?: return@mapNotNull null, c.cons ?: return@mapNotNull null), c.sp ?: return@mapNotNull null)
            }
            val ols = if (rows.size >= max(MIN_ROWS, 5 * ROWS_PER_PARAM))
                Ols.fit(rows.map { it.first }, rows.map { it.second }, doubleArrayOf(base.spRatio, base.spRatioAboveKnot, base.spEfficiency, base.spConsistency)) else null
            val y = rows.map { it.second }.toDoubleArray()
            record(fits, "Sleep performance", "%", y,
                doubleArrayOf(base.spIntercept, base.spRatio, base.spRatioAboveKnot, base.spEfficiency, base.spConsistency), ols, 5) { q, i ->
                (q[0] + (0..3).sumOf { q[it + 1] * rows[i].first[it] }).coerceIn(0.0, 100.0)
            }?.let { p = p.copy(spIntercept = it[0], spRatio = it[1], spRatioAboveKnot = it[2], spEfficiency = it[3], spConsistency = it[4]) }
        }

        // ---- 3. recovery: logistic of HRV, RHR, breathing and skin-temp differences from their EWMA baseline, plus sleep performance
        run {
            fun diffs(v: List<Double?>): List<Double?> = v.indices.map { i ->
                val x = v[i] ?: return@map null
                val past = (0 until i).mapNotNull { j -> v[j]?.let { (i - 1 - j).toLong() to it } }
                if (past.size < base.recMinBaseline) return@map null
                var sw = 0.0; var s = 0.0
                for ((age, y) in past) { val w = 0.5.pow(age / base.recHalfLifeDays); sw += w; s += w * y }
                x - s / sw
            }
            val cols = listOf(diffs(cycles.map { it.hrv }), diffs(cycles.map { it.rhr }), diffs(cycles.map { it.rr }),
                diffs(cycles.map { it.skin }), cycles.map { it.sp })
            // A feature missing from most of the export (e.g. skin temperature) is left out: its weight stays 0.
            val withRec = cycles.indices.filter { cycles[it].rec != null }
            val use = (0..4).filter { f -> withRec.count { cols[f][it] != null } >= withRec.size / 2 }
            val rows = withRec.filter { i -> use.all { cols[it][i] != null } }
            val y = rows.map { cycles[it].rec!! }.toDoubleArray()
            val mean = DoubleArray(5) { f -> if (f in use) rows.map { cols[f][it]!! }.average() else base.recMean[f] }
            val sd = DoubleArray(5) { f -> if (f in use) sqrt(rows.map { (cols[f][it]!! - mean[f]).pow(2) }.average()).takeIf { it > 1e-9 } ?: 1.0 else base.recSd[f] }
            fun x(i: Int, f: Int) = if (f in use) (cols[f][rows[i]]!! - mean[f]) / sd[f] else 0.0
            fun pred(q: DoubleArray, i: Int) = 100 / (1 + exp(-(q[5] + (0..4).sumOf { q[it] * x(i, it) })))
            fun v(i: Int, f: Int) = if (f in use) cols[f][rows[i]] else null
            val before = { i: Int -> ScoreModel.recovery(v(i, 0), v(i, 1), v(i, 2), v(i, 3), v(i, 4), base) }
            val best = if (rows.size >= max(MIN_ROWS, (use.size + 1) * ROWS_PER_PARAM)) {
                val lo = DoubleArray(6) { if (it < 5 && it !in use) 0.0 else -20.0 }
                val hi = DoubleArray(6) { if (it < 5 && it !in use) 0.0 else 20.0 }
                listOf(DoubleArray(6), DoubleArray(6) { if (it < 5 && it in use) base.recCoef[it] else if (it == 5) base.recIntercept else 0.0 })
                    .map { Lm.fit(it, lo, hi, y.size, ::pred, y) }.minBy { sse(it, y, ::pred) }
            } else null
            val errBefore = y.indices.map { abs(before(it) - y[it]) }.average().takeIf { !it.isNaN() } ?: 0.0
            val errAfter = best?.let { b -> y.indices.map { abs(pred(b, it) - y[it]) }.average() } ?: errBefore
            val used = best != null && errAfter <= errBefore
            fits += ModelFit("Recovery", y.size, errBefore, errAfter, used, "%")
            if (used) p = p.copy(recMean = mean.toList(), recSd = sd.toList(), recCoef = best!!.take(5), recIntercept = best[5])
        }
        return Result(p, fits, cycles.size)
    }

    private fun sse(q: DoubleArray, y: DoubleArray, pred: (DoubleArray, Int) -> Double) = y.indices.sumOf { (pred(q, it) - y[it]).pow(2) }

    /** Compares [before] and [fitted] on the rows and records the outcome; returns the fitted parameters when they win. */
    private fun record(fits: MutableList<ModelFit>, name: String, unit: String, y: DoubleArray, before: DoubleArray, fitted: DoubleArray?,
                       nParams: Int, pred: (DoubleArray, Int) -> Double): DoubleArray? {
        val errBefore = if (y.isEmpty()) 0.0 else y.indices.map { abs(pred(before, it) - y[it]) }.average()
        val errAfter = fitted?.let { f -> y.indices.map { abs(pred(f, it) - y[it]) }.average() } ?: errBefore
        val used = fitted != null && y.size >= max(MIN_ROWS, nParams * ROWS_PER_PARAM) && errAfter <= errBefore && fitted.all { it.isFinite() }
        fits += ModelFit(name, y.size, errBefore, errAfter, used, unit)
        return if (used) fitted else null
    }
}

/** Ordinary least squares with an intercept: returns [intercept, coefficients…]. A feature with no spread keeps [fallback]. */
internal object Ols {
    fun fit(x: List<DoubleArray>, y: List<Double>, fallback: DoubleArray): DoubleArray? {
        val n = x.size; if (n == 0) return null
        val k = x[0].size
        val active = (0 until k).filter { j -> val v = x.map { it[j] }; (v.maxOrNull() ?: 0.0) - (v.minOrNull() ?: 0.0) > 1e-9 }
        val yAdj = y.indices.map { i -> y[i] - (0 until k).filter { it !in active }.sumOf { fallback[it] * x[i][it] } }
        val cols = active.size + 1
        val a = Array(cols) { DoubleArray(cols) }; val b = DoubleArray(cols)
        for (i in 0 until n) {
            val row = DoubleArray(cols) { c -> if (c == 0) 1.0 else x[i][active[c - 1]] }
            for (r in 0 until cols) { b[r] += row[r] * yAdj[i]; for (c in 0 until cols) a[r][c] += row[r] * row[c] }
        }
        val sol = Linear.solve(a, b) ?: return null
        return DoubleArray(k + 1) { j -> if (j == 0) sol[0] else active.indexOf(j - 1).let { idx -> if (idx >= 0) sol[idx + 1] else fallback[j - 1] } }
    }
}

/** Levenberg–Marquardt least squares with box bounds and a numerical Jacobian. */
internal object Lm {
    fun fit(p0: DoubleArray, lo: DoubleArray, hi: DoubleArray, n: Int, f: (DoubleArray, Int) -> Double, y: DoubleArray, iterations: Int = 200): DoubleArray {
        var p = DoubleArray(p0.size) { p0[it].coerceIn(lo[it], hi[it]) }
        fun cost(q: DoubleArray) = (0 until n).sumOf { val r = f(q, it) - y[it]; if (r.isFinite()) r * r else 1e30 }
        var c = cost(p); var lambda = 1e-3
        repeat(iterations) {
            val r = DoubleArray(n) { f(p, it) - y[it] }
            val j = Array(n) { DoubleArray(p.size) }
            for (k in p.indices) {
                if (lo[k] == hi[k]) continue
                val h = 1e-6 * max(1.0, abs(p[k]))
                val q = p.copyOf(); q[k] += h
                for (i in 0 until n) j[i][k] = (f(q, i) - f(p, i)) / h
            }
            val a = Array(p.size) { r1 -> DoubleArray(p.size) { c1 -> (0 until n).sumOf { j[it][r1] * j[it][c1] } } }
            val g = DoubleArray(p.size) { k -> (0 until n).sumOf { j[it][k] * r[it] } }
            var improved = false
            while (lambda < 1e10) {
                val m = Array(p.size) { r1 -> DoubleArray(p.size) { c1 -> a[r1][c1] + if (r1 == c1) lambda * (a[r1][r1] + 1e-9) else 0.0 } }
                val d = Linear.solve(m, DoubleArray(p.size) { -g[it] }) ?: break
                val q = DoubleArray(p.size) { (p[it] + d[it]).coerceIn(lo[it], hi[it]) }
                val cq = cost(q)
                if (cq < c) { val rel = (c - cq) / max(c, 1e-12); p = q; c = cq; lambda = max(lambda / 3, 1e-12); improved = rel > 1e-12; break }
                lambda *= 4
            }
            if (!improved) return p
        }
        return p
    }
}

internal object Linear {
    /** Solves a·x = b by Gaussian elimination with partial pivoting; null if singular. */
    fun solve(a0: Array<DoubleArray>, b0: DoubleArray): DoubleArray? {
        val n = b0.size; val a = Array(n) { a0[it].copyOf() }; val b = b0.copyOf()
        for (col in 0 until n) {
            val piv = (col until n).maxBy { abs(a[it][col]) }
            if (abs(a[piv][col]) < 1e-12) return null
            a[col] = a[piv].also { a[piv] = a[col] }; b[col] = b[piv].also { b[piv] = b[col] }
            for (r in col + 1 until n) {
                val f = a[r][col] / a[col][col]
                for (c in col until n) a[r][c] -= f * a[col][c]
                b[r] -= f * b[col]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) x[r] = (b[r] - (r + 1 until n).sumOf { a[r][it] * x[it] }) / a[r][r]
        return x
    }
}
