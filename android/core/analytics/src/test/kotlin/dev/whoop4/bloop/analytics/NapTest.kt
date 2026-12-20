package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class NapTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val rest = 52.0

    /** 1 Hz day of [hours]: moving at ~80 bpm, except the [still] stretches (from, to, bpm), where the arm doesn't move. */
    private fun day(hours: Int, vararg still: Triple<Long, Long, Int>, skip: LongRange? = null): List<HrPoint> {
        val r = Random(3)
        fun wild() = (r.nextDouble() * 2 - 1).toFloat()
        fun noise() = ((r.nextDouble() - 0.5) * 0.004).toFloat()
        return (0 until hours * 3600).map { it * 1000L }.filter { skip == null || it !in skip }.map { t ->
            val s = still.firstOrNull { t >= it.first && t < it.second }
            if (s != null) HrPoint(t, s.third + r.nextInt(0, 3), 0.2f + noise(), -0.3f + noise(), 0.93f + noise())
            else HrPoint(t, 75 + r.nextInt(0, 12), wild(), wild(), wild())
        }
    }

    private fun find(hr: List<HrPoint>, hours: Int, nights: List<Pair<Long, Long>> = emptyList()) =
        NapDetector.detect(hr, 0, hours * hour, rest, nights)

    @Test fun findsANap() {
        val n = find(day(6, Triple(2 * hour, 2 * hour + 45 * min, 55)), 6).single()
        assertTrue("start ${n.first / min}", abs(n.first - 2 * hour) <= 5 * min)
        assertTrue("end ${n.second / min}", abs(n.second - (2 * hour + 45 * min)) <= 5 * min)
    }

    @Test fun findsAShortNap() = assertEquals(1, find(day(6, Triple(2 * hour, 2 * hour + 12 * min, 55)), 6).size)

    @Test fun sittingStillIsNotANap() = assertTrue(find(day(6, Triple(2 * hour, 3 * hour, 70)), 6).isEmpty())

    @Test fun tooShortOrTooLongIsNotANap() {
        assertTrue(find(day(6, Triple(2 * hour, 2 * hour + 7 * min, 55)), 6).isEmpty())
        assertTrue(find(day(9, Triple(2 * hour, 7 * hour, 55)), 9).isEmpty())
    }

    @Test fun waitsUntilUpForAnHour() {
        val nap = Triple(2 * hour, 2 * hour + 30 * min, 55)
        assertTrue(find(day(3, nap), 3).isEmpty())
        assertEquals(1, find(day(5, nap), 5).size)
    }

    /** 40 min asleep, 30 min up, then asleep until the data ends. */
    @Test fun restlessStartOfANightIsNotANap() =
        assertTrue(find(day(5, Triple(2 * hour, 2 * hour + 40 * min, 54), Triple(3 * hour + 10 * min, 5 * hour, 54)), 5).isEmpty())

    @Test fun lyingInAfterTheNightIsNotANap() =
        assertTrue(find(day(6, Triple(2 * hour, 2 * hour + 45 * min, 55)), 6, listOf(-5 * hour to 2 * hour - 20 * min)).isEmpty())

    @Test fun bandOffIsNotANap() = assertTrue(find(day(6, skip = 2 * hour until 3 * hour), 6).isEmpty())

    /** Logged 10 min too early: the awake lead-in isn't sleep. */
    @Test fun scoresALoggedNap() {
        val r = NapScorer.of(day(4, Triple(2 * hour, 2 * hour + 40 * min, 55)), 2 * hour - 10 * min, 2 * hour + 40 * min)
        assertTrue(r.scored)
        assertTrue("${r.asleepMs / min}", abs(r.asleepMs - 40 * min) <= 3 * min)
    }

    @Test fun withoutBandDataTheWholeNapCounts() {
        val r = NapScorer.of(emptyList(), 0, 30 * min)
        assertFalse(r.scored)
        assertEquals(30 * min, r.asleepMs)
    }

    @Test fun nappingLowersTheNextNeed() {
        val d = java.time.LocalDate.of(2026, 12, 5)
        fun need(nap: Double) = SleepDebt.compute(emptyMap(), emptyMap(), mapOf(d to 10.0), d, napMin = nap).nextNeedMs / 60_000.0
        assertEquals(30 * ScoreModel.DEFAULT.needPrevNapMin, need(30.0) - need(0.0), 0.01)
    }
}
