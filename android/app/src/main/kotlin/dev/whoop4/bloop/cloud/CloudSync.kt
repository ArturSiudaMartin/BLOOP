package dev.whoop4.bloop.cloud

import android.content.Context
import androidx.room.withTransaction
import dev.whoop4.bloop.app.Settings
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import dev.whoop4.bloop.data.DailySummaryEntity
import dev.whoop4.bloop.data.MetricValueEntity
import dev.whoop4.bloop.data.SleepSessionEntity
import dev.whoop4.bloop.data.SleepStageEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** What this phone last agreed on with the account: whose data it is, how far it has read, and a fingerprint per item. */
class CloudState(c: Context) {
    private val p = c.getSharedPreferences("bloop_cloud", Context.MODE_PRIVATE)
    /** Account this phone's history belongs to (kept after logging out). */
    val owner: String? get() = p.getString("owner", null)
    var cursor: String?
        get() = p.getString("cursor", null)
        set(v) = p.edit().putString("cursor", v).apply()
    /** Band the restored days were stored under. */
    var band: String?
        get() = p.getString("band", null)
        set(v) = p.edit().putString("band", v).apply()
    var lastSyncAt: Long
        get() = p.getLong("lastSyncAt", 0)
        set(v) = p.edit().putLong("lastSyncAt", v).apply()

    fun synced(id: String): String? = p.getString("i_$id", null)
    fun setSynced(id: String, v: String?) = p.edit().apply { if (v == null) remove("i_$id") else putString("i_$id", v) }.apply()
    fun syncedIds(prefix: String): List<String> = p.all.keys.filter { it.startsWith("i_$prefix") }.map { it.removePrefix("i_") }

    /** Seconds of data behind a day restored from the account, or null (see AnalyticsRunner.restoredDataSeconds). */
    fun restored(date: String): Double? = p.getFloat("r_$date", -1f).takeIf { it >= 0 }?.toDouble()
    fun setRestored(date: String, seconds: Double?) = p.edit().apply { if (seconds == null) remove("r_$date") else putFloat("r_$date", seconds.toFloat()) }.apply()

    /** Starts over for [owner]; null = belongs to nobody. */
    fun reset(owner: String?) = p.edit().apply {
        // Restored days stay protected from recomputing, whoever logs in next.
        p.all.keys.filter { !it.startsWith("r_") && it != "band" }.forEach { remove(it) }
        if (owner != null) putString("owner", owner)
    }.apply()
    /** Another band: days are stored per band, so read the account's days again for this one. */
    fun resetDays() = p.edit().apply { p.all.keys.filter { it.startsWith("i_day_") || it.startsWith("r_") }.forEach { remove(it) }; remove("cursor") }.apply()
}

/**
 * Keeps this phone and the account the same: first reads what changed in the account, then uploads what changed here.
 *  - A day exists once per account. Of two copies the one with more heart-rate data wins, then the newer one.
 *  - An activity or profile changed on this phone since the last sync wins over the account's copy.
 *  - Days are never deleted; a deleted activity is deleted everywhere.
 */
class CloudSync(
    private val db: BloopDatabase,
    private val settings: Settings,
    val state: CloudState,
    private val store: CloudStore,
    private val exclusive: suspend (suspend () -> Unit) -> Unit,
    private val log: (String) -> Unit,
) {
    private val lock = Mutex()

    data class Result(
        /** Days and activities that came from the account. */
        val downloaded: Int, val uploaded: Int,
        /** Score inputs changed, so days with readings on this phone need recomputing. */
        val profileChanged: Boolean,
        /** Earliest start of an activity that came from the account, else null. */
        val recomputeFrom: Long?,
        /** Band to select on a phone that has none yet. */
        val band: Pair<String, String?>?,
    )

    suspend fun sync(uid: String): Result = lock.withLock {
        check(state.owner == uid) { "this phone's history belongs to another account" }
        val ch = store.changes(uid, state.cursor)
        var profileChanged = false
        var newBand: Pair<String, String?>? = null

        // The profile first: it names the band, which the days are stored under.
        ch.items.firstOrNull { it.id == PROFILE }?.json?.let { json ->
            val cloud = ProfileData.decode(json); val local = profile(); val known = state.synced(PROFILE)
            val merged = (when {
                known == null -> cloud.withGapsFrom(local)
                local.fingerprint == known -> cloud
                else -> local
            }).withRejected(cloud).withRejected(local)
            if (merged != local) {
                apply(merged)
                profileChanged = merged.scoresDiffer(local)
                if (settings.bandAddress == null) cloud.bandAddress?.let {
                    settings.bandAddress = it; settings.bandName = cloud.bandName; newBand = it to cloud.bandName
                }
            }
            // Agreed only if nothing here is missing from the account; otherwise it is uploaded below.
            state.setSynced(PROFILE, if (merged == cloud) profile().fingerprint else STALE)
        }

        val band = settings.bandAddress
        var changes = ch
        if (band != null && band != state.band) {
            val again = state.band != null || state.cursor != null   // days read for another band, or before there was one
            if (state.band != null) state.resetDays()
            state.band = band
            if (again) changes = store.changes(uid, null)
        }

        var downloaded = 0
        var recomputeFrom: Long? = null
        var failed = 0
        exclusive {
            for (item in changes.items) runCatching {
                when {
                    item.id.startsWith(DAY) -> if (band != null && item.json != null && pullDay(band, item)) downloaded++
                    item.id.startsWith(ACTIVITY) -> pullActivity(band, item)?.let { at ->
                        downloaded++; recomputeFrom = minOf(recomputeFrom ?: at, at)
                    }
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; failed++; log("account: ${item.id} skipped: $it") }
        }
        if (failed == 0) state.cursor = changes.cursor   // else read the same changes again next time

        val out = ArrayList<Pair<CloudItem, String?>>()   // item → what to remember once it is stored
        profile().let { if (it.fingerprint != state.synced(PROFILE)) out += CloudItem(PROFILE, it.encode()) to it.fingerprint }
        if (band != null) for (s in db.metrics().allDaily(band)) {
            val id = DAY + s.localDate; val known = state.synced(id)
            if (known != null && known.substringAfter('|') == s.computedAtUtcMs.toString()) continue   // not recomputed since
            val d = day(band, s)
            val mark = "${d.fingerprint}|${d.computedAt}"
            if (!d.hasData) continue
            if (known?.substringBefore('|') == d.fingerprint) state.setSynced(id, mark) else out += CloudItem(id, d.encode()) to mark
        }
        val here = HashSet<String>()
        for (a in activities().values) {
            here += a.second.id
            if (state.synced(a.second.id) != a.second.fingerprint) out += CloudItem(a.second.id, a.second.encode()) to a.second.fingerprint
        }
        for (id in state.syncedIds(ACTIVITY)) if (id !in here) out += CloudItem(id, null) to null

        for (chunk in out.chunked(100)) {
            store.put(uid, chunk.map { it.first })
            chunk.forEach { (item, mark) -> state.setSynced(item.id, mark) }
        }
        state.lastSyncAt = System.currentTimeMillis()
        log("account sync: ${changes.items.size} change(s) read, $downloaded applied, ${out.size} uploaded")
        Result(downloaded, out.size, profileChanged, recomputeFrom, newBand)
    }

    /** Deletes everything the account stores, then runs [deleteLogin] before another sync can start. */
    suspend fun deleteAccount(uid: String, deleteLogin: suspend () -> Unit) = lock.withLock {
        store.deleteAll(uid)
        val mine = state.owner == uid
        if (mine) state.reset(uid)   // if deleting the login fails, the next sync uploads everything again
        deleteLogin()
        if (mine) state.reset(null)
    }

    // ---------------------------------------------------------------- days

    private suspend fun day(band: String, s: DailySummaryEntity): DayData {
        val (from, to) = night(s.localDate, s.zoneId)
        return DayData(
            s.localDate, s.zoneId, s.dayStartUtcMs, s.dayEndUtcMs, s.coverage, s.computedAtUtcMs,
            db.metrics().between(band, s.dayStartUtcMs, s.dayStartUtcMs + 1).sortedBy { it.key + it.method }
                .map { MetricData(it.key, it.value, it.kind, it.method, it.methodVersion, it.confidence) },
            db.sleep().overlapping(band, from, to).map { n ->
                SleepData(n.startUtcMs, n.endUtcMs, n.method, n.methodVersion, n.confidence,
                    db.sleep().stages(n.id).map { StageData(it.startUtcMs, it.endUtcMs, it.stage, it.confidence) })
            },
        )
    }

    /** The night that ends on [date]: 18:00 the day before to 14:00, as AnalyticsRunner uses. */
    private fun night(date: String, zone: String): Pair<Long, Long> {
        val d = LocalDate.parse(date); val z = ZoneId.of(zone)
        return d.minusDays(1).atTime(18, 0).atZone(z).toInstant().toEpochMilli() to d.atTime(14, 0).atZone(z).toInstant().toEpochMilli()
    }

    private suspend fun pullDay(band: String, item: CloudItem): Boolean {
        val cloud = DayData.decode(item.json!!)
        val row = db.metrics().daily(band, cloud.date)
        val local = row?.let { day(band, it) }
        if (local?.fingerprint == cloud.fingerprint) { state.setSynced(item.id, "${local.fingerprint}|${local.computedAt}"); return false }
        if (local != null && local.betterThan(cloud)) { state.setSynced(item.id, null); return false }   // uploaded below
        val (from, to) = night(cloud.date, cloud.zone)
        db.withTransaction {
            row?.let { db.metrics().deleteDay(band, it.dayStartUtcMs) }
            db.metrics().deleteDay(band, cloud.start)
            db.metrics().upsert(cloud.metrics.map {
                MetricValueEntity(deviceAddress = band, key = it.key, periodStartUtcMs = cloud.start, periodEndUtcMs = cloud.end, value = it.value,
                    kind = it.kind, method = it.method, methodVersion = it.version, confidence = it.confidence, computedAtUtcMs = cloud.computedAt)
            })
            db.sleep().deleteOverlappingAnyMethod(band, from, to)
            cloud.sleep.forEach { n ->
                val id = db.sleep().upsertSession(SleepSessionEntity(deviceAddress = band, startUtcMs = n.start, endUtcMs = n.end, method = n.method,
                    methodVersion = n.version, confidence = n.confidence, computedAtUtcMs = cloud.computedAt))
                db.sleep().insertStages(n.stages.map { SleepStageEntity(sleepSessionId = id, startUtcMs = it.start, endUtcMs = it.end, stage = it.stage, confidence = it.confidence) })
            }
            db.metrics().upsertDaily(DailySummaryEntity(band, cloud.date, cloud.zone, cloud.start, cloud.end, cloud.coverage, cloud.computedAt))
        }
        state.setRestored(cloud.date, cloud.dataSeconds)
        state.setSynced(item.id, "${cloud.fingerprint}|${cloud.computedAt}")
        return true
    }

    // ---------------------------------------------------------------- activities

    private suspend fun activities(): Map<String, Pair<ActivitySessionEntity, ActivityData>> = db.activities().all()
        .mapNotNull { a -> ActivityData.of(a, settings.stravaActivity(a.id))?.let { a to it } }.associateBy { it.second.id }

    /** Applies one activity from the account; returns its start when something here changed. */
    private suspend fun pullActivity(band: String?, item: CloudItem): Long? {
        val all = activities(); val local = all[item.id]; val known = state.synced(item.id)
        if (item.json == null) {   // deleted on another phone
            state.setSynced(item.id, null)
            if (local == null || local.second.fingerprint != known) return null   // edited here since: it is uploaded again
            db.activities().delete(local.first.id)
            return local.second.start
        }
        val cloud = ActivityData.decode(item.json)
        if (local != null) {
            if (local.second.fingerprint == cloud.fingerprint) { state.setSynced(item.id, cloud.fingerprint); return null }
            if (local.second.fingerprint != known) return null   // edited here: uploaded below
            return store(cloud, local.first.id, local.first.deviceAddress)
        }
        if (known != null) return null   // deleted here: the deletion is uploaded below
        // Both phones can detect the same workout: treat them as one instead of listing it twice.
        val twin = all.values.firstOrNull { (_, d) ->
            d.origin == cloud.origin && state.synced(d.id) == null && abs(d.start - cloud.start) < TWIN_MS && abs(d.end - cloud.end) < TWIN_MS
        }
        return store(cloud, twin?.first?.id ?: 0, twin?.first?.deviceAddress ?: band)
    }

    private suspend fun store(a: ActivityData, id: Long, device: String?): Long {
        val row = a.toEntity(id, device)
        val rowId = if (id == 0L) db.activities().insert(row) else id.also { db.activities().update(row) }
        settings.setStravaActivity(rowId, a.stravaId)
        state.setSynced(a.id, a.fingerprint)
        return a.start
    }

    // ---------------------------------------------------------------- profile

    private fun profile() = ProfileData(
        settings.birthDate?.toEpochDay(), settings.weightKg, settings.sex, settings.maxHr, settings.restingHr, settings.zoneBounds,
        settings.scoreParamsJson, settings.scoreFitReport, settings.batteryAlertEnabled, settings.batteryChargeAlertEnabled,
        settings.bandAddress, settings.bandName, settings.rejectedAutoActivities,
    )

    private fun apply(p: ProfileData) {
        settings.birthDate = p.birthEpochDay?.let { LocalDate.ofEpochDay(it) }
        settings.weightKg = p.weightKg; settings.sex = p.sex; settings.maxHr = p.maxHr; settings.restingHr = p.restingHr; settings.zoneBounds = p.zoneBounds
        settings.scoreParamsJson = p.scoreParams; settings.scoreFitReport = p.scoreReport
        settings.batteryAlertEnabled = p.batteryAlert; settings.batteryChargeAlertEnabled = p.chargeAlert
        settings.rejectedAutoActivities = p.rejected
    }

    private companion object {
        const val PROFILE = "profile"
        const val DAY = "day_"
        const val ACTIVITY = "act_"
        const val STALE = "-"
        const val TWIN_MS = 3 * 60_000L
    }
}
