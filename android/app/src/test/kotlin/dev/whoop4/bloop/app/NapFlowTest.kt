package dev.whoop4.bloop.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.whoop4.bloop.analytics.ScoreModel
import dev.whoop4.bloop.ble.DebugLog
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import dev.whoop4.bloop.data.HrSampleEntity
import dev.whoop4.bloop.data.SampleSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** A nap from the band's readings to the activity list and the next night's sleep need. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NapFlowTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(ctx, BloopDatabase::class.java).allowMainThreadQueries().build()
    private val settings = Settings(ctx).apply { restingHr = 52; maxHr = 190 }
    private val log = DebugLog(File(ctx.filesDir, "test.log"))
    private val runner = AnalyticsRunner(db, settings, log)
    private val auto = AutoWorkouts(db, settings, runner, log)
    private val zone = ZoneId.systemDefault()
    private val yesterday = LocalDate.now(zone).minusDays(1)
    private val min = 60_000L

    @After fun close() = db.close()

    private fun at(d: LocalDate, hour: Int) = d.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private suspend fun metric(d: LocalDate, key: String) = db.metrics().between(BAND, at(d, 0), at(d, 0) + 1).firstOrNull { it.key == key }?.value
    private suspend fun need() = metric(LocalDate.now(zone), MetricKeys.SLEEP_NEED_MS)!! / min

    /** Yesterday 11:00-17:00, lying still at 55 bpm from 14:00 to 14:45. */
    private suspend fun wear() {
        val r = Random(5); val nap = at(yesterday, 14)
        fun wild() = (r.nextDouble() * 2 - 1).toFloat()
        db.samples().insertSamples((at(yesterday, 11) until at(yesterday, 17) step 1000).map { t ->
            val still = t in nap until nap + 45 * min
            HrSampleEntity(deviceAddress = BAND, source = SampleSource.HISTORICAL, tsUtcMs = t, subKey = 0, hr = if (still) 55 else 75 + r.nextInt(12),
                accelX = if (still) 0.2f else wild(), accelY = if (still) -0.3f else wild(), accelZ = if (still) 0.93f else wild())
        })
    }

    @Test fun detectedNapIsListedAndLowersTheNextNeed() = runTest {
        wear()
        runner.recompute(BAND, at(yesterday, 0))
        val before = need(); val strain = metric(yesterday, MetricKeys.STRAIN)

        val from = auto.detect(BAND, at(yesterday, 0))
        val nap = db.activities().all().single()
        assertEquals(Activities.NAP, nap.type); assertEquals("AUTO", nap.origin)
        assertEquals(nap.startUtcMs, from)
        assertEquals(listOf(nap.id), auto.unseen.value)

        runner.recompute(BAND, from!!)
        val napMin = runner.napMs(BAND, yesterday) / min.toDouble()
        assertTrue("$napMin", napMin in 40.0..48.0)
        assertEquals(before + napMin * ScoreModel.DEFAULT.needPrevNapMin, need(), 1.0)
        assertEquals("a nap is not a workout", 0.0, metric(yesterday, MetricKeys.TRIMP)!!, 0.0)
        assertEquals(strain!!, metric(yesterday, MetricKeys.STRAIN)!!, 0.0)

        // Deleted: not detected again, and the need goes back.
        db.activities().delete(nap.id); auto.rejected(nap)
        assertNull(auto.detect(BAND, at(yesterday, 0)))
        runner.recompute(BAND, from)
        assertEquals(before, need(), 0.01)
    }

    @Test fun loggedNapIsNotDetectedTwice() = runTest {
        wear()
        db.activities().insert(ActivitySessionEntity(deviceAddress = BAND, type = Activities.NAP, origin = "MANUAL",
            startUtcMs = at(yesterday, 14), endUtcMs = at(yesterday, 14) + 30 * min, createdAtUtcMs = 1))
        assertNull(auto.detect(BAND, at(yesterday, 0)))
        assertNotNull(runner.naps(BAND, yesterday).singleOrNull())
        assertEquals(30.0, runner.napMs(BAND, yesterday) / min.toDouble(), 1.0)
    }

    private companion object { const val BAND = "AA:AA" }
}
