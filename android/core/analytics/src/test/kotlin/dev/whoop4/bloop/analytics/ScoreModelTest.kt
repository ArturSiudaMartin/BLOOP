package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fitted formulas against values worked out by hand from the parameters. */
class ScoreModelTest {
    @Test fun activityStrain() {
        assertEquals(17.418, ScoreModel.activityStrain(ScoreModel.load(listOf(0.0, 0.0, 0.0, 60.0, 0.0, 0.0))), 0.01)   // 1 h in zone 3
        assertEquals(0.0, ScoreModel.activityStrain(0.0), 1e-9)
        assertTrue(ScoreModel.activityStrain(1e9) <= 21.0)
    }

    @Test fun dayStrain() {
        assertEquals(6.265, ScoreModel.dayStrain(0.0, 2000.0), 0.01)   // a quiet day
        assertTrue(ScoreModel.dayStrain(20.0, 2000.0) > ScoreModel.dayStrain(5.0, 2000.0))
        assertTrue(ScoreModel.dayStrain(1e6, 1e6) <= 21.0)
    }

    @Test fun debtAndNeed() {
        assertEquals(50.952, ScoreModel.debtMin(480.0, 420.0), 0.001)
        assertEquals(24.81, ScoreModel.debtMin(null, 420.0), 1e-9)
        assertEquals(0.0, ScoreModel.debtMin(480.0, 600.0), 1e-9)
        assertEquals(127.0, ScoreModel.debtMin(480.0, 0.0), 1e-9)
        assertEquals(545.828, ScoreModel.needMin(50.952, 10.0), 0.001)
        assertEquals(ScoreModel.needMin(0.0, ScoreModel.TYPICAL_STRAIN), ScoreModel.needMin(0.0, null), 1e-9)
    }

    @Test fun consistency() {
        assertEquals(93.78, ScoreModel.consistency(0.0), 1e-9)
        assertEquals(83.7264, ScoreModel.consistency(60.0), 1e-4)
        assertEquals(0.0, ScoreModel.consistency(10_000.0), 1e-9)
    }

    @Test fun sleepPerformance() {
        assertEquals(88.4415, ScoreModel.sleepPerformance(480.0, 480.0, 90.0, 80.0), 1e-3)
        assertEquals(ScoreModel.sleepPerformance(480.0, 480.0, 90.0, 80.0), ScoreModel.sleepPerformance(600.0, 480.0, 90.0, 80.0), 1e-9)   // r caps at 100
        assertTrue(ScoreModel.sleepPerformance(240.0, 480.0, 90.0, 80.0) < 70)
    }

    @Test fun recovery() {
        assertEquals(54.62, ScoreModel.recovery(null, null, null, null, null), 0.01)   // everything average
        assertTrue(ScoreModel.recovery(20.0, null, null, null, null) > ScoreModel.recovery(-20.0, null, null, null, null))
        assertTrue(ScoreModel.recovery(null, 5.0, null, null, null) < ScoreModel.recovery(null, -5.0, null, null, null))
    }

    @Test fun baseline() {
        assertNull(ScoreModel.baseline(listOf(1L to 10.0, 2L to 10.0, 3L to 10.0), 5))
        assertEquals(10.0, ScoreModel.baseline((1L..4L).map { it to 10.0 }, 5)!!, 1e-9)
        // the newer value weighs more: 7 days apart = half the weight
        assertEquals((20.0 + 0.5 * 10.0 * 4) / (1 + 0.5 * 4), ScoreModel.baseline(listOf(1L to 10.0, 1L to 10.0, 1L to 10.0, 1L to 10.0, 8L to 20.0), 9)!!, 1e-9)
    }

    @Test fun calories() {
        val b = Calories.Body(75.0, 30, "M")
        assertEquals(11.472 * 75 + 873.1, Calories.bmrPerDay(b), 1e-9)
        // no heart rate at all: a day at the resting rate
        assertEquals(Calories.bmrPerDay(b), Calories.of(emptyList(), 0, 86_400_000L, b), 1e-6)
        // an hour at 150 bpm burns well above resting
        val hr = (0 until 3600).map { HrPoint(it * 1000L, 150) }
        assertTrue(Calories.of(hr, 0, 3_600_000L, b) > 500)
    }
}
