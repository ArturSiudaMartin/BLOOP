package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class SleepConsistencyTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 11, 30)

    /** Night ending on [wake]: asleep at bed (hh:mm the evening before, or after midnight if < 12:00) to up (hh:mm). */
    private fun night(wake: LocalDate, bedH: Int, bedM: Int, upH: Int, upM: Int): SleepConsistency.Night {
        val bedDate = if (bedH >= 12) wake.minusDays(1) else wake
        val s = bedDate.atTime(bedH, bedM).atZone(zone).toInstant().toEpochMilli()
        val e = wake.atTime(upH, upM).atZone(zone).toInstant().toEpochMilli()
        return SleepConsistency.Night(s, e)
    }

    private val p = ScoreModel.DEFAULT

    @Test fun identicalNightsHaveNoDrift() {
        val n = (0 until 5).associate { day.minusDays(it.toLong()) to night(day.minusDays(it.toLong()), 23, 0, 7, 0) }
        val r = SleepConsistency.score(n, day, zone)!!
        assertEquals(0.0, r.driftMin, 1e-9)
        assertEquals(p.consIntercept, r.score, 1e-9)
        assertEquals(0.0, r.bedtimeSdMin, 1e-9)
        assertEquals(5, r.nights)
    }

    @Test fun recentNightsWeighMost() {
        // tonight 23–07; the night before 00–08 (1 h off at both ends, weight 1); two back 23–07 (weight 0.6)
        val n = mapOf(
            day to night(day, 23, 0, 7, 0),
            day.minusDays(1) to night(day.minusDays(1), 0, 0, 8, 0),
            day.minusDays(2) to night(day.minusDays(2), 23, 0, 7, 0),
        )
        val r = SleepConsistency.score(n, day, zone)!!
        assertEquals(37.5, r.bedDriftMin, 1e-9)   // (1·60 + 0.6·0) / 1.6
        assertEquals(37.5, r.wakeDriftMin, 1e-9)
        assertEquals(p.consIntercept + p.consSlope * 75, r.score, 1e-9)
    }

    @Test fun crossesMidnightCorrectly() {
        // 01:30 bedtime vs 23:30 bedtimes: 2 h apart at each end
        val n = mapOf(
            day to night(day, 1, 30, 9, 30),
            day.minusDays(1) to night(day.minusDays(1), 23, 30, 7, 30),
            day.minusDays(2) to night(day.minusDays(2), 23, 30, 7, 30),
        )
        assertEquals(240.0, SleepConsistency.score(n, day, zone)!!.driftMin, 1e-9)
    }

    @Test fun veryIrregularFloorsAtZero() {
        val n = mapOf(
            day to night(day, 22, 0, 10, 0),
            day.minusDays(1) to SleepConsistency.Night(
                day.minusDays(2).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
                day.minusDays(2).atTime(22, 0).atZone(zone).toInstant().toEpochMilli()),
            day.minusDays(2) to SleepConsistency.Night(
                day.minusDays(3).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
                day.minusDays(3).atTime(22, 0).atZone(zone).toInstant().toEpochMilli()),
        )
        assertEquals(0.0, SleepConsistency.score(n, day, zone)!!.score, 1e-9)
    }

    @Test fun needsTonightAndTwoEarlierNights() {
        val two = mapOf(day to night(day, 23, 0, 7, 0), day.minusDays(1) to night(day.minusDays(1), 23, 0, 7, 0))
        assertNull(SleepConsistency.score(two, day, zone))
        val noTonight = (1..4).associate { day.minusDays(it.toLong()) to night(day.minusDays(it.toLong()), 23, 0, 7, 0) }
        assertNull(SleepConsistency.score(noTonight, day, zone))
        val gap = listOf(0L, 2L, 4L).associate { day.minusDays(it) to night(day.minusDays(it), 23, 0, 7, 0) }
        assertEquals(p.consIntercept, SleepConsistency.score(gap, day, zone)!!.score, 1e-9)   // gaps are skipped
    }
}
