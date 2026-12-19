package dev.whoop4.bloop.cloud

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.whoop4.bloop.app.Settings
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import dev.whoop4.bloop.data.DailySummaryEntity
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.data.SleepSessionEntity
import dev.whoop4.bloop.data.SleepStageEntity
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
import java.time.LocalDate
import java.time.ZoneId

/** Two phones sharing one account through an in-memory store. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CloudSyncTest {
    private class FakeStore : CloudStore {
        val docs = LinkedHashMap<String, Pair<Long, String?>>()
        var n = 0L
        var writes = 0
        override suspend fun changes(uid: String, cursor: String?) = CloudChanges(
            docs.filter { it.value.first > (cursor?.toLong() ?: 0) }.entries.sortedBy { it.value.first }.map { CloudItem(it.key, it.value.second) }, n.toString())
        override suspend fun put(uid: String, items: List<CloudItem>) { n++; items.forEach { docs[it.id] = n to it.json; writes++ } }
        override suspend fun deleteAll(uid: String) = docs.clear()
    }

    /** A phone: its own preferences and database. */
    private class Phone(name: String, store: CloudStore) {
        val ctx = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
            override fun getSharedPreferences(n: String, mode: Int) = super.getSharedPreferences("$name-$n", mode)
        }
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), BloopDatabase::class.java).allowMainThreadQueries().build()
        val settings = Settings(ctx)
        val state = CloudState(ctx).also { it.reset("me") }
        val sync = CloudSync(db, settings, state, store, { it() }, {})
        suspend fun sync() = sync.sync("me")
        suspend fun recovery(band: String, d: LocalDate) = db.metrics().between(band, at(d), at(d) + 1).firstOrNull { it.key == "recovery" }?.value

        suspend fun day(band: String, d: LocalDate, recovery: Double, coverage: Double, computedAt: Long) {
            db.metrics().deleteDay(band, at(d))
            db.metrics().upsert(listOf(MetricValueEntity(deviceAddress = band, key = "recovery", periodStartUtcMs = at(d), periodEndUtcMs = at(d.plusDays(1)),
                value = recovery, kind = "ESTIMATED", method = "m", methodVersion = 1, confidence = null, computedAtUtcMs = computedAt)))
            val sleepStart = at(d) - 3_600_000
            db.sleep().deleteOverlappingAnyMethod(band, sleepStart, at(d) + 1)
            val id = db.sleep().upsertSession(SleepSessionEntity(deviceAddress = band, startUtcMs = sleepStart, endUtcMs = at(d) + 6 * 3_600_000, method = "s", methodVersion = 1, confidence = 0.8, computedAtUtcMs = computedAt))
            db.sleep().insertStages(listOf(SleepStageEntity(sleepSessionId = id, startUtcMs = sleepStart, endUtcMs = at(d), stage = "ASLEEP", confidence = 0.8)))
            db.metrics().upsertDaily(DailySummaryEntity(band, d.toString(), zone.id, at(d), at(d.plusDays(1)), coverage, computedAt))
        }
        suspend fun activity(start: Long, origin: String = "MANUAL", type: String = "run") = db.activities().insert(
            ActivitySessionEntity(deviceAddress = null, type = type, origin = origin, startUtcMs = start, endUtcMs = start + 3_600_000, createdAtUtcMs = start + created++))
    }

    private companion object {
        val zone: ZoneId = ZoneId.of("Europe/Dublin")
        var created = 1L
        fun at(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        const val BAND = "AA:AA"
    }

    private val store = FakeStore()
    private val a = Phone("a", store)
    private val b = Phone("b", store)
    private val d1 = LocalDate.of(2026, 12, 1)
    private val later = at(d1.plusDays(5))

    @After fun close() { a.db.close(); b.db.close() }

    @Test fun newPhoneGetsEverything() = runTest {
        a.settings.bandAddress = BAND; a.settings.weightKg = 72.3; a.settings.sex = "F"; a.settings.birthDate = LocalDate.of(1990, 2, 3)
        a.settings.zoneBounds = listOf(100, 120, 140, 160, 180); a.settings.scoreParamsJson = "{\"activityA\":7.1}"
        a.day(BAND, d1, 61.5, 0.9, later)
        val id = a.activity(at(d1) + 1000); a.settings.setStravaActivity(id, 42)
        a.sync()
        val r = b.sync()
        assertEquals(BAND, b.settings.bandAddress); assertEquals(BAND, r.band?.first)
        assertTrue(r.profileChanged)
        assertEquals(a.settings.weightKg, b.settings.weightKg); assertEquals("F", b.settings.sex)
        assertEquals(LocalDate.of(1990, 2, 3), b.settings.birthDate); assertEquals(a.settings.zoneBounds, b.settings.zoneBounds)
        assertEquals(a.settings.scoreParamsJson, b.settings.scoreParamsJson)
        assertEquals(61.5, b.recovery(BAND, d1)!!, 0.0)
        val night = b.db.sleep().overlapping(BAND, 0, Long.MAX_VALUE).single()
        assertEquals("ASLEEP", b.db.sleep().stages(night.id).single().stage)
        val act = b.db.activities().all().single()
        assertEquals("run", act.type); assertEquals(42L, b.settings.stravaActivity(act.id))
        assertEquals(0.9 * 86_400, b.state.restored(d1.toString())!!, 1.0)
    }

    @Test fun nothingChangedUploadsNothing() = runTest {
        a.settings.bandAddress = BAND; a.settings.weightKg = 72.3
        a.day(BAND, d1, 60.0, 0.9, later); a.activity(at(d1))
        a.sync(); b.sync(); a.sync(); b.sync()
        val w = store.writes
        a.sync(); b.sync(); a.sync(); b.sync()
        a.day(BAND, d1, 60.0, 0.9, later + 5)   // recomputed to the same result
        a.sync(); b.sync()
        assertEquals(w, store.writes)
    }

    @Test fun theCopyWithMoreDataWins() = runTest {
        a.settings.bandAddress = BAND; b.settings.bandAddress = BAND
        a.day(BAND, d1, 70.0, 0.9, later)
        b.day(BAND, d1, 20.0, 0.2, later + 1000)   // newer, but hardly any readings
        a.sync(); b.sync(); a.sync()
        assertEquals(70.0, b.recovery(BAND, d1)!!, 0.0); assertEquals(70.0, a.recovery(BAND, d1)!!, 0.0)
        // and the other way round: the fuller copy replaces the account's
        b.day(BAND, d1.plusDays(1), 30.0, 0.1, later); b.sync()
        a.day(BAND, d1.plusDays(1), 80.0, 0.8, later); a.sync(); b.sync()
        assertEquals(80.0, b.recovery(BAND, d1.plusDays(1))!!, 0.0)
    }

    @Test fun editsAndDeletionsTravel() = runTest {
        val id = a.activity(at(d1)); a.activity(at(d1) + 9_000_000)
        a.sync(); b.sync()
        assertEquals(2, b.db.activities().all().size)
        a.db.activities().update(a.db.activities().get(id)!!.copy(name = "Park"))
        a.sync(); b.sync()
        assertNotNull(b.db.activities().all().firstOrNull { it.name == "Park" })
        b.db.activities().delete(b.db.activities().all().first { it.name == "Park" }.id)
        b.sync(); val r = a.sync()
        assertEquals(1, a.db.activities().all().size); assertEquals(at(d1), r.recomputeFrom)
        a.sync(); b.sync()
        assertEquals(1, b.db.activities().all().size)
    }

    @Test fun aWorkoutBothPhonesDetectedIsListedOnce() = runTest {
        a.activity(at(d1), "AUTO"); b.activity(at(d1) + 20_000, "AUTO")
        a.sync(); b.sync(); a.sync(); b.sync()
        assertEquals(1, a.db.activities().all().size); assertEquals(1, b.db.activities().all().size)
    }

    @Test fun firstLoginKeepsTheAccountsProfileAndFillsGaps() = runTest {
        a.settings.weightKg = 70.0; a.sync()
        b.settings.weightKg = 99.0; b.settings.maxHr = 190; b.sync(); a.sync()
        assertEquals(70.0, b.settings.weightKg!!, 0.0); assertEquals(190, a.settings.maxHr)
        b.settings.weightKg = 71.0; b.sync(); a.sync()   // a later edit does win
        assertEquals(71.0, a.settings.weightKg!!, 0.0)
        a.settings.weightKg = null; a.sync(); b.sync()
        assertNull(b.settings.weightKg)
    }

    @Test fun aNewBandKeepsTheHistory() = runTest {
        a.settings.bandAddress = BAND; a.day(BAND, d1, 55.0, 0.9, later); a.sync()
        a.settings.bandAddress = "BB:BB"; a.sync()
        assertEquals(55.0, a.recovery("BB:BB", d1)!!, 0.0)
    }

    @Test fun loggingInAgainKeepsRestoredDaysProtected() = runTest {
        a.settings.bandAddress = BAND; a.day(BAND, d1, 55.0, 0.9, later); a.sync(); b.sync()
        b.state.reset("me"); b.sync()
        assertNotNull(b.state.restored(d1.toString()))
        assertEquals(55.0, b.recovery(BAND, d1)!!, 0.0)
    }

    @Test fun recomputingWithoutReadingsKeepsRestoredDays() = runTest {
        val day = LocalDate.now(ZoneId.systemDefault()).minusDays(1)
        a.settings.bandAddress = BAND; a.day(BAND, day, 55.0, 0.9, at(day.plusDays(1))); a.sync(); b.sync()
        val log = dev.whoop4.bloop.ble.DebugLog(java.io.File.createTempFile("bloop", ".log"))
        val runner = dev.whoop4.bloop.app.AnalyticsRunner(b.db, b.settings, log)
        runner.restoredDataSeconds = { b.state.restored(it.toString()) }
        runner.recompute(BAND, at(day))
        assertEquals(55.0, b.recovery(BAND, day)!!, 0.0)
        assertEquals(1, b.db.sleep().overlapping(BAND, at(day) - 1, at(day) + 1).size)
        runner.restoredDataSeconds = { null }   // the guard is what keeps it
        runner.recompute(BAND, at(day))
        assertNull(b.recovery(BAND, day))
    }

    @Test fun anotherAccountIsRefused() = runTest {
        assertTrue(runCatching { a.sync.sync("someone else") }.isFailure)
        assertTrue(store.docs.isEmpty())
    }
}
