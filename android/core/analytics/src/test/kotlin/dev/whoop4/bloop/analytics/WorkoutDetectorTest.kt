package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkoutDetectorTest {
    private val t0 = 1_780_000_000_000L
    private val thr = 125

    /** One sample per second; each segment is (seconds, bpm). */
    private fun series(vararg segs: Pair<Int, Int>): List<HrPoint> {
        val out = ArrayList<HrPoint>()
        var t = t0
        for ((secs, bpm) in segs) repeat(secs) { out += HrPoint(t, bpm); t += 1000 }
        return out
    }
    private fun at(sec: Int) = t0 + sec * 1000L
    private val later = t0 + 24 * 3_600_000L

    @Test fun startsAndEndsAtTheFirstSampleOfEachHeldRun() {
        val r = WorkoutDetector.detect(series(600 to 80, 1200 to 145, 600 to 90), thr, later)
        assertEquals(listOf(at(600) to at(1800)), r.workouts)
        assertNull(r.inProgressSinceMs)
    }

    @Test fun shortBouncesDoNotStartOrEnd() {
        // 20 s spikes into zone 1 don't start anything; 20 s dips inside a workout don't end it.
        val r = WorkoutDetector.detect(series(300 to 80, 20 to 140, 300 to 80, 600 to 150, 20 to 100, 600 to 150, 300 to 80), thr, later)
        assertEquals(listOf(at(620) to at(1840)), r.workouts)
    }

    @Test fun exactlyThirtySecondsCounts() {
        val r = WorkoutDetector.detect(series(100 to 80, 31 to 130, 0 to 0), thr, later, minDurationMs = 0)
        assertEquals(1, r.workouts.size)
        assertEquals(at(100), r.workouts[0].first)
    }

    @Test fun tooShortWorkoutsAreDropped() {
        assertEquals(emptyList<Pair<Long, Long>>(), WorkoutDetector.detect(series(100 to 80, 120 to 140, 100 to 80), thr, later).workouts)
    }

    @Test fun fifteenMinutesIsTheMinimum() {
        assertEquals(emptyList<Pair<Long, Long>>(), WorkoutDetector.detect(series(100 to 80, 14 * 60 to 140, 100 to 80), thr, later).workouts)
        assertEquals(1, WorkoutDetector.detect(series(100 to 80, 15 * 60 to 140, 100 to 80), thr, later).workouts.size)
    }

    @Test fun stillGoingIsReportedAsInProgress() {
        val s = series(100 to 80, 1200 to 150)
        val r = WorkoutDetector.detect(s, thr, s.last().tsMs + 10_000)
        assertEquals(emptyList<Pair<Long, Long>>(), r.workouts)
        assertEquals(at(100), r.inProgressSinceMs)
    }

    @Test fun dataStoppingEndsTheWorkoutAtTheLastSample() {
        val s = series(100 to 80, 1200 to 150)
        val r = WorkoutDetector.detect(s, thr, s.last().tsMs + 3_600_000)
        assertEquals(listOf(at(100) to s.last().tsMs), r.workouts)
    }

    @Test fun aLongGapInsideAWorkoutSplitsIt() {
        val a = series(100 to 80, 1000 to 150)
        val b = series(1000 to 150, 100 to 80).map { it.copy(tsMs = it.tsMs + 3_600_000) }
        val r = WorkoutDetector.detect(a + b, thr, later)
        assertEquals(2, r.workouts.size)
        assertEquals(a.last().tsMs, r.workouts[0].second)
    }

    // ---------------------------------------------------------------- pauses

    @Test fun restsBetweenSetsStayOneWorkout() {
        // 12 sets of 2 minutes with 90-second rests below zone 1.
        val sets = (1..12).flatMap { listOf(120 to 140, 90 to 110) }.toTypedArray()
        val r = WorkoutDetector.detect(series(300 to 70, *sets, 1200 to 70), thr, later)
        assertEquals(listOf(at(300) to at(300 + 12 * 210 - 90)), r.workouts)
    }

    @Test fun aLongerPauseJoinsOnlyWhileHeartRateStaysRaised() {
        fun found(restBpm: Int) = WorkoutDetector.detect(series(300 to 70, 1200 to 140, 480 to restBpm, 1200 to 140, 1200 to 70), thr, later).workouts.size
        assertEquals(1, found(112))
        assertEquals(2, found(80))
    }

    @Test fun aShortBurstAfterwardsIsNotPartOfIt() {
        val r = WorkoutDetector.detect(series(300 to 70, 1200 to 145, 240 to 75, 40 to 135, 1200 to 70), thr, later)
        assertEquals(listOf(at(300) to at(1500)), r.workouts)
    }

    @Test fun scatteredBurstsAreNotAWorkout() {
        val chores = (1..10).flatMap { listOf(60 to 130, 200 to 80) }.toTypedArray()
        assertEquals(emptyList<Pair<Long, Long>>(), WorkoutDetector.detect(series(300 to 70, *chores, 1200 to 70), thr, later).workouts)
    }

    @Test fun aPauseAtTheNewestReadingIsStillInProgress() {
        val s = series(100 to 80, 1200 to 150, 240 to 90)
        val r = WorkoutDetector.detect(s, thr, s.last().tsMs + 10_000)
        assertEquals(emptyList<Pair<Long, Long>>(), r.workouts)
        assertEquals(at(100), r.inProgressSinceMs)
        val done = series(100 to 80, 1200 to 150, 700 to 90)
        assertEquals(1, WorkoutDetector.detect(done, thr, done.last().tsMs + 10_000).workouts.size)
    }

    // ---------------------------------------------------------------- start and end

    /** Adds wrist movement from second [from] to [to]; still outside it. */
    private fun List<HrPoint>.moving(from: Int, to: Int) = mapIndexed { i, p ->
        val on = p.tsMs >= at(from) && p.tsMs < at(to)
        p.copy(ax = if (on && i % 2 == 0) 0.6f else 0f, ay = 0f, az = 1f)
    }
    private fun ramp(secs: Int, from: Int, to: Int) = (0 until secs step 10).map { 10 to from + (to - from) * it / secs }.toTypedArray()

    @Test fun startAndEndFollowTheMovement() {
        // Moving from 600 s; heart rate climbs for 2 minutes before zone 1. Stops at 2400 s; heart rate needs 3 minutes to come down.
        val s = series(600 to 75, *ramp(120, 80, 124), 1680 to 150, *ramp(180, 145, 126), 1200 to 80).moving(600, 2400)
        val (a, b) = WorkoutDetector.detect(s, thr, later).workouts.single()
        assertEquals(at(600).toDouble(), a.toDouble(), 35_000.0)
        assertEquals(at(2400).toDouble(), b.toDouble(), 35_000.0)
    }

    @Test fun aStillWristDoesNotCutAWorkoutShort() {
        // Moves for the first half, then sits on a spin bike with still hands.
        val s = series(600 to 75, 3000 to 150, 1200 to 80).moving(600, 2300)
        assertEquals(at(3600), WorkoutDetector.detect(s, thr, later).workouts.single().second)
    }
}
