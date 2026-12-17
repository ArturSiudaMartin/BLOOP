package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs
import kotlin.random.Random

/** A synthetic export made with known parameters: the fit, started from other parameters, should find them again. */
class WhoopFitTest {
    private val truth = ScoreModel.DEFAULT

    private fun export(days: Int = 120): WhoopExport.Files {
        val rnd = Random(3)
        val cyc = StringBuilder("Cycle start time,Recovery score %,Resting heart rate (bpm),Heart rate variability (ms),Skin temp (celsius)," +
            "Respiratory rate (rpm),Sleep performance %,Day Strain,Energy burned (cal),Asleep duration (min),Sleep need (min),Sleep debt (min)," +
            "Sleep efficiency %,Sleep consistency %,Sleep onset,Wake onset\n")
        val wk = StringBuilder("Cycle start time,Duration (min),HR Zone 1 %,HR Zone 2 %,HR Zone 3 %,HR Zone 4 %,HR Zone 5 %,Activity Strain,Energy burned (cal)\n")
        val sl = StringBuilder("Cycle start time,Nap,Asleep duration (min)\n")
        var prevNeed: Double? = null; var prevAsl: Double? = null; var prevStrain = 10.0; var prevNap = 0.0
        val onsets = ArrayList<Double>(); val wakes = ArrayList<Double>()
        val hrv = ArrayList<Double>(); val rhr = ArrayList<Double>(); val rr = ArrayList<Double>()
        val d0 = LocalDate.of(2026, 1, 1)
        for (i in 0 until days) {
            val start = "${d0.plusDays(i.toLong())} 07:00:00"
            // workout
            val dur = rnd.nextDouble(20.0, 90.0)
            val z = DoubleArray(5) { rnd.nextDouble(0.0, 18.0) }
            val m = doubleArrayOf(dur * (1 - z.sum() / 100)) + z.map { it / 100 * dur }.toDoubleArray()
            val load = ScoreModel.load(m.toList(), truth)
            val wcal = rnd.nextDouble(150.0, 600.0)
            wk.append("$start,${"%.4f".format(dur)},${z.joinToString(",") { "%.4f".format(it) }},${"%.6f".format(ScoreModel.activityStrain(load, truth))},$wcal\n")
            val nap = if (i % 9 == 0) rnd.nextDouble(15.0, 60.0) else 0.0
            if (nap > 0) sl.append("$start,true,$nap\n")
            sl.append("$start,false,400\n")
            // sleep
            val debt = ScoreModel.debtMin(prevNeed, prevAsl, truth)
            val need = ScoreModel.needMin(debt, prevStrain, prevNap, truth)
            val asl = rnd.nextDouble(330.0, 540.0)
            val eff = rnd.nextDouble(80.0, 97.0)
            val on = 1380 + rnd.nextDouble(-90.0, 90.0); val wake = 420 + rnd.nextDouble(-60.0, 60.0)
            onsets += on; wakes += wake
            val cons = if (i >= 4) {
                val w = (1..4).map { ScoreModel.consistencyWeight(it) }
                ScoreModel.consistency((1..4).sumOf { b -> w[b - 1] * (abs(on - onsets[i - b]) + abs(wake - wakes[i - b])) } / w.sum(), truth)
            } else 80.0
            val sp = ScoreModel.sleepPerformance(asl, need, eff, cons, truth)
            val cal = wcal + rnd.nextDouble(1800.0, 2600.0)
            val strain = ScoreModel.dayStrain(load, cal - wcal, truth)
            // recovery from the differences to the EWMA baseline
            val h = rnd.nextDouble(40.0, 90.0); val r = rnd.nextDouble(48.0, 60.0); val b = rnd.nextDouble(14.0, 16.5)
            fun diff(v: List<Double>, x: Double) = ScoreModel.baseline(v.mapIndexed { j, y -> j.toLong() to y }, i.toLong(), truth)?.let { x - it }
            val rec = ScoreModel.recovery(diff(hrv, h), diff(rhr, r), diff(rr, b), null, sp, truth)
            hrv += h; rhr += r; rr += b
            val clock = { mins: Double -> val t = ((mins % 1440) + 1440) % 1440; "%02d:%02d:%02d".format((t / 60).toInt(), (t % 60).toInt(), ((t * 60) % 60).toInt()) }
            cyc.append("$start,${"%.6f".format(rec)},$r,$h,,$b,${"%.6f".format(sp)},${"%.6f".format(strain)},${"%.3f".format(cal)},$asl,${"%.6f".format(need)}," +
                "${"%.6f".format(debt)},$eff,${"%.6f".format(cons)},2026-01-01 ${clock(on)},2026-01-02 ${clock(wake)}\n")
            prevNeed = need; prevAsl = asl; prevStrain = strain; prevNap = nap
        }
        return WhoopExport.from(mapOf("physiological_cycles.csv" to cyc.toString(), "workouts.csv" to wk.toString(), "sleeps.csv" to sl.toString()))!!
    }

    @Test fun recoversTheParameters() {
        val start = truth.copy(
            zoneWeights = truth.zoneWeights.map { it * 1.4 }, activityA = 5.0, dayA = 18.0, dayK = 0.2, dayPerCal = 0.003,
            debtSlope = 0.3, debtIntercept = 10.0, needBase = 470.0, needDebt = 0.5, needPrevStrain = 3.0,
            consIntercept = 85.0, consSlope = -0.1, spIntercept = -10.0, spRatio = 0.9, spEfficiency = 0.3,
            recCoef = listOf(0.4, -0.3, 0.0, 0.0, 0.3), recIntercept = 0.0,
        )
        val r = WhoopFit.fit(export(), start)
        r.fits.forEach { assertTrue("${it.name} used (${it.errorBefore} → ${it.errorAfter})", it.used) }
        r.fits.forEach { assertTrue("${it.name} error ${it.errorAfter}", it.errorAfter < 0.6) }
        val p = r.params
        assertEquals(truth.activityA, p.activityA, 0.05)
        assertEquals(truth.zoneWeights[3], p.zoneWeights[3], 0.005)
        assertEquals(truth.dayA, p.dayA, 0.3)
        assertEquals(truth.debtSlope, p.debtSlope, 0.01)
        assertEquals(truth.needBase, p.needBase, 1.0)
        assertEquals(truth.needPrevNapMin, p.needPrevNapMin, 0.05)
        assertEquals(truth.consSlope, p.consSlope, 0.001)
        assertEquals(truth.spRatio, p.spRatio, 0.01)
    }

    @Test fun tooLittleDataKeepsTheParameters() {
        val r = WhoopFit.fit(export(8), truth)
        assertTrue(r.fits.none { it.used })
        assertEquals(truth, r.params)
    }

    @Test fun csvQuotes() {
        val t = WhoopExport.parseCsv("a,\"b, c\",d\r\n1,\"say \"\"hi\"\"\",3\r\n")
        assertEquals(listOf("a", "b, c", "d"), t.header)
        assertEquals("say \"hi\"", t.str(t.rows[0], "b, c"))
        assertEquals(23 * 60 + 14.5, WhoopExport.clockMinutes("2026-11-20 23:14:30")!!, 1e-9)
    }
}
