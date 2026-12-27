package dev.whoop4.bloop.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.whoop4.bloop.ble.DebugLog
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import dev.whoop4.bloop.data.HrSampleEntity
import dev.whoop4.bloop.data.SampleSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Detected workouts from the band's readings to the activity list, over several syncs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AutoWorkoutFlowTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(ctx, BloopDatabase::class.java).allowMainThreadQueries().build()
    private val settings = Settings(ctx).apply { restingHr = 52; maxHr = 190 }   // zone 1 from 121 bpm
    private val log = DebugLog(File(ctx.filesDir, "test.log"))
    private val runner = AnalyticsRunner(db, settings, log)
    private val auto = AutoWorkouts(db, settings, runner, log)
    private val suggestions = ActivitySuggestions(db, runner)
    private val min = 60_000L

    @After fun close() = db.close()

    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val t = noon(1)

    /** Heart rate [bpm] for minutes [from] until [to] after [base]. */
    private suspend fun wear(from: Int, to: Int, bpm: Int, base: Long = t) = db.samples().insertSamples(
        (base + from * min until base + to * min step 1000).map { HrSampleEntity(deviceAddress = BAND, source = SampleSource.HISTORICAL, tsUtcMs = it, subKey = 0, hr = bpm) })
    private suspend fun all() = db.activities().all()

    @Test fun theRestOfAWorkoutFromALaterSyncExtendsIt() = runTest {
        wear(-30, 0, 70); wear(0, 20, 150)
        auto.detect(BAND, t - 30 * min)
        val first = all().single()
        // Named by the user meanwhile: the type stays, the times grow.
        db.activities().update(first.copy(type = "running"))
        wear(20, 50, 150); wear(50, 80, 70)
        assertEquals(t, auto.detect(BAND, t + 20 * min))
        val whole = all().single()
        assertEquals(first.id, whole.id); assertEquals("running", whole.type)
        assertEquals(t + 50 * min, whole.endUtcMs)
        assertNull("nothing new the second time", auto.detect(BAND, t))
    }

    @Test fun timesTheUserChangedAreLeftAlone() = runTest {
        wear(-30, 0, 70); wear(0, 20, 150)
        auto.detect(BAND, t - 30 * min)
        val mine = all().single().copy(endUtcMs = t + 18 * min)
        db.activities().update(mine)
        wear(20, 50, 150); wear(50, 80, 70)
        assertNull(auto.detect(BAND, t))
        assertEquals(listOf(mine), all())
    }

    @Test fun aDeletedWorkoutDoesNotComeBack() = runTest {
        wear(-30, 0, 70); wear(0, 30, 150); wear(30, 60, 70)
        auto.detect(BAND, t - 30 * min)
        val a = all().single()
        db.activities().delete(a.id); auto.rejected(a)
        assertNull(auto.detect(BAND, t - 30 * min))
        assertEquals(emptyList<ActivitySessionEntity>(), all())
    }

    @Test fun suggestsTheTypeOfSimilarPastActivities() = runTest {
        for (d in 2L..4L) {
            wear(0, 40, 148, noon(d))
            db.activities().insert(ActivitySessionEntity(deviceAddress = BAND, type = "running", origin = "MANUAL",
                startUtcMs = noon(d), endUtcMs = noon(d) + 40 * min, createdAtUtcMs = d))
        }
        wear(-30, 0, 70); wear(0, 40, 150); wear(40, 70, 70)
        auto.detect(BAND, t - 30 * min)
        val a = all().single { it.origin == "AUTO" }
        assertEquals("running", suggestions.suggest(a)?.key)
        assertNull("already has a type", suggestions.suggest(a.copy(type = "yoga")))
    }

    private companion object { const val BAND = "AA:AA" }
}
