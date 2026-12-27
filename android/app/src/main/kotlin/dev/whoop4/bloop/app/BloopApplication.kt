package dev.whoop4.bloop.app

import android.app.Application
import android.content.Context
import dev.whoop4.bloop.ble.BandManager
import dev.whoop4.bloop.ble.DebugLog
import dev.whoop4.bloop.data.BloopDatabase
import dev.whoop4.bloop.data.DeviceEntity
import dev.whoop4.bloop.data.IngestRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Manual dependency container (plan §3: no Hilt). One instance per process. */
class BloopApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var db: BloopDatabase; private set
    lateinit var ingest: IngestRepository; private set
    lateinit var log: DebugLog; private set
    lateinit var band: BandManager; private set
    lateinit var settings: Settings; private set
    lateinit var analytics: AnalyticsRunner; private set
    lateinit var strava: Strava; private set
    lateinit var updater: Updater; private set
    lateinit var autoWorkouts: AutoWorkouts; private set
    lateinit var suggestions: ActivitySuggestions; private set
    lateinit var account: dev.whoop4.bloop.cloud.Account; private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        db = BloopDatabase.create(this)
        ingest = IngestRepository(db)
        log = DebugLog(File(filesDir, "logs/debug.log"))
        log.i("BLOOP ${packageManager.getPackageInfo(packageName, 0).versionName} started")
        // A crash would otherwise leave no trace in the shareable log (a sync on 2026-11-20 just stopped).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { log.w("CRASH in ${t.name}: ${e.stackTraceToString().take(4000)}") }
            previous?.uncaughtException(t, e)
        }
        logLastExit()
        band = BandManager(this, log, scope) { address -> RoomSyncStore(db, ingest, address) }
        analytics = AnalyticsRunner(db, settings, log)
        strava = Strava(settings, log)
        updater = Updater(this, settings, log)
        autoWorkouts = AutoWorkouts(db, settings, analytics, log)
        suggestions = ActivitySuggestions(db, analytics)
        account = dev.whoop4.bloop.cloud.Account(this)
        account.start()   // before any recompute, so days restored from the account are protected

        scope.launch { db.syncRuns().markInterrupted(System.currentTimeMillis()).takeIf { it > 0 }?.let { log.w("$it interrupted sync run(s) marked PARTIAL") } }
        // Live measurements are stored as they arrive.
        scope.launch {
            band.heartRate.collect { m ->
                val a = band.status.value.address ?: return@collect
                runCatching { ingest.ingestLive(a, m, System.currentTimeMillis()) }.onFailure { log.w("storing live HR failed: ${it.message}") }
            }
        }
        // Low-battery notification, from each new battery reading.
        scope.launch {
            db.devices().observeAll().collect { list ->
                list.forEach { d -> runCatching { BatteryAlert.check(this@BloopApplication, d) }.onFailure { log.w("battery alert failed: ${it.message}") } }
            }
        }
        settings.bandAddress?.let { band.selectBand(it, settings.bandName) }
        scheduleAnalytics()
        WakeAlarm.reschedule(this)
        AutoSync.reschedule(this)
    }

    /** Why the previous process ended (killed by the system, crash, user swipe…), from Android 11 on. */
    private fun logLastExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = getSystemService(android.app.ActivityManager::class.java)
            am.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()?.let { x ->
                log.i("previous exit: reason=${exitReason(x.reason)} importance=${x.importance} at=${java.time.Instant.ofEpochMilli(x.timestamp)} ${x.description ?: ""}")
            }
        }
    }

    private fun exitReason(r: Int) = when (r) {
        android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
        android.app.ApplicationExitInfo.REASON_CRASH -> "CRASH"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        android.app.ApplicationExitInfo.REASON_OTHER -> "OTHER"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED (force stop / swipe away)"
        android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        android.app.ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        else -> "code $r"
    }

    /** Metrics are recomputed on start (recent days, or everything once) and after every sync, from the run's earliest record. */
    private fun scheduleAnalytics() {
        scope.launch {
            // Wait for the band to be known (it can load a moment after start), so the one-off full recompute after
            // a formula change isn't skipped.
            val a = kotlinx.coroutines.withTimeoutOrNull(30_000) { band.status.first { it.address != null } }?.address ?: return@launch
            val now = System.currentTimeMillis()
            val from = if (settings.analyticsBackfilled) now - 2 * DAY_MS
                else db.samples().earliest(a, dev.whoop4.bloop.data.SampleSource.HISTORICAL) ?: return@launch
            analytics.recompute(a, from)
            settings.analyticsBackfilled = true
            detectWorkouts(a, now - 2 * DAY_MS)
            account.syncSoon()
        }
        scope.launch {
            var wasSyncing = false
            var wasLive = false
            band.status.collect { s ->
                if (wasLive && !s.liveRequested) recomputeToday()   // a live workout counts right away
                wasLive = s.liveRequested
                if (wasSyncing && !s.syncing) {
                    val a = s.address
                    val run = s.sync?.runId?.takeIf { it > 0 }
                    if (a != null && run != null) launch {
                        val from = db.samples().earliestInRun(run) ?: return@launch
                        analytics.recompute(a, from)   // only this run's days: the full recompute stays pending if it hasn't run
                        detectWorkouts(a, from)
                        account.syncSoon(0)   // a background band sync may not keep the app alive for long
                    }
                }
                wasSyncing = s.syncing
            }
        }
    }

    /** Recompute today (Strain screen refresh, end of a live session). */
    fun recomputeToday() {
        scope.launch {
            val a = band.status.value.address ?: return@launch
            val midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            analytics.recompute(a, midnight)
            detectWorkouts(a, midnight)
            account.syncSoon()
        }
    }

    private suspend fun detectWorkouts(device: String, from: Long) =
        runCatching { autoWorkouts.detect(device, from)?.let { analytics.recompute(device, it) } }.onFailure { log.w("auto-detect failed: ${it.javaClass.simpleName}: ${it.message}") }

    /** Recompute from the day containing [fromUtcMs] (e.g. after an activity was added, retyped or deleted). */
    fun recomputeFrom(fromUtcMs: Long) {
        scope.launch {
            val a = band.status.value.address ?: return@launch
            analytics.recompute(a, fromUtcMs)
            account.syncSoon()
        }
    }

    /** Gives an activity a type and recomputes its day. */
    fun setActivityType(a: dev.whoop4.bloop.data.ActivitySessionEntity, type: ActivityType) {
        scope.launch {
            // The row as it is now: detection may have extended its times while the question was on screen.
            val now = db.activities().get(a.id) ?: return@launch
            db.activities().update(now.copy(type = type.key))
            recomputeFrom(now.startUtcMs)
        }
    }

    /** Recompute everything (e.g. after the profile changed). */
    fun recomputeAll() {
        account.syncSoon()   // the profile itself, also when there is nothing to recompute
        scope.launch {
            val a = band.status.value.address ?: return@launch
            analytics.recompute(a, db.samples().earliest(a, dev.whoop4.bloop.data.SampleSource.HISTORICAL) ?: return@launch)
            account.syncSoon()
        }
    }

    fun chooseBand(address: String, name: String?) {
        settings.bandAddress = address; settings.bandName = name
        band.selectBand(address, name)
        AutoSync.reschedule(this)
        scope.launch {
            val now = System.currentTimeMillis()
            val d = db.devices().get(address)
            db.devices().upsert(d?.copy(name = name ?: d.name, lastSeenUtcMs = now) ?: DeviceEntity(address, name, now, firstSeenUtcMs = now))
            account.syncSoon()
        }
    }

    companion object {
        const val DAY_MS = 86_400_000L
        fun from(c: Context) = c.applicationContext as BloopApplication
    }
}
