package dev.whoop4.bloop.app

import dev.whoop4.bloop.analytics.HeartRateMax
import dev.whoop4.bloop.analytics.NapDetector
import dev.whoop4.bloop.analytics.WorkoutDetector
import dev.whoop4.bloop.analytics.Zones
import dev.whoop4.bloop.ble.DebugLog
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns [WorkoutDetector] and [NapDetector] results into activities. Runs after analytics (after a sync, on start, after Live).
 * A detected workout is saved as type "activity" (origin AUTO) until the user picks a type, and is skipped when
 * it overlaps any existing activity or one the user deleted. The exception is an earlier detection whose times the user hasn't
 * changed: it is extended when more of the same workout turns up (a sync that stopped halfway). A detected nap is saved as a
 * nap. New ones are listed in [unseen] for the Home pop-up.
 */
class AutoWorkouts(private val db: BloopDatabase, private val settings: Settings, private val analytics: AnalyticsRunner, private val log: DebugLog) {
    private val lock = Mutex()
    private val _unseen = MutableStateFlow(settings.unseenAutoActivities)
    /** Detected activities the user hasn't been told about yet (oldest first). */
    val unseen: StateFlow<List<Long>> = _unseen

    fun markSeen(ids: Collection<Long>) {
        settings.unseenAutoActivities = settings.unseenAutoActivities - ids.toSet()
        _unseen.value = settings.unseenAutoActivities
    }

    private suspend fun restingHr(device: String): Double? =
        settings.restingHr?.toDouble() ?: db.metrics().observe(device, MetricKeys.ZONE_REST, 1).first().firstOrNull()?.value

    /** Zone 1's lower bound in bpm: the custom zones, else 50 % of heart-rate reserve (50 % of max without a resting HR). */
    private suspend fun zone1(device: String, rest: Double?): Int? {
        settings.zoneBounds?.let { return it[0] }
        val max = settings.maxHr?.toDouble() ?: settings.age?.let { HeartRateMax.tanaka(it).bpm }
            ?: db.metrics().observe(device, MetricKeys.ZONE_MAX, 1).first().firstOrNull()?.value ?: return null
        return Math.round(if (rest != null && rest < max) Zones.lowerBpm(1, rest, max) else max * Zones.lowerFraction(1)).toInt()
    }

    /** Returns the start of the earliest activity it added or extended, or null: scores from that day on need recomputing. */
    suspend fun detect(device: String, fromUtcMs: Long): Long? = lock.withLock {
        val now = System.currentTimeMillis()
        // The first run looks back a week, not over the whole history (that would flood the list with old workouts).
        val since = settings.autoDetectSince ?: (now - FIRST_LOOKBACK_MS).also { settings.autoDetectSince = it }
        val from = maxOf(fromUtcMs, since) - LEAD_MS   // a little earlier, so a workout crossing `from` is seen whole
        val hr = analytics.heartRate(device, from, now)
        val rejected = settings.rejectedAutoActivities
        val rest = restingHr(device)
        var earliest: Long? = null
        suspend fun add(found: List<Pair<Long, Long>>, type: String): Int {
            var added = 0
            for ((s, e) in found) {
                if (e <= since) continue
                if (db.activities().overlapping(s, e).isNotEmpty()) continue
                if (rejected.any { (rs, re) -> rs < e && re > s }) continue
                val id = db.activities().insert(ActivitySessionEntity(
                    deviceAddress = device, type = type, origin = "AUTO", startUtcMs = s, endUtcMs = e, createdAtUtcMs = now,
                ))
                settings.unseenAutoActivities = settings.unseenAutoActivities + id
                if (type == Activities.GENERIC) settings.autoActivityTimes = settings.autoActivityTimes + (id to (s to e))
                earliest = minOf(earliest ?: s, s)
                added++
            }
            _unseen.value = settings.unseenAutoActivities
            return added
        }

        val threshold = zone1(device, rest)
        if (threshold == null) log.i("auto-detect: no zone 1 yet (set zones, age or max HR in Profile)")
        else {
            val raised = if (rest != null && rest < threshold) rest + RAISED_SHARE * (threshold - rest) else threshold * 0.85
            val r = WorkoutDetector.detect(hr, threshold, now, raised)
            var extended = 0
            val fresh = r.workouts.mapNotNull { w ->
                val from1 = extendEarlier(w)
                if (from1 != null) { earliest = minOf(earliest ?: from1, from1); extended++; null } else clip(w, rejected)
            }
            val added = add(fresh, Activities.GENERIC)
            log.i("auto-detect: zone 1 from $threshold bpm, ${hr.size} samples, ${r.workouts.size} workout(s) found, $added new, $extended extended" +
                (r.inProgressSinceMs?.let { ", one in progress since ${java.time.Instant.ofEpochMilli(it)}" } ?: ""))
        }

        if (rest == null) log.i("auto-detect: no resting heart rate yet, so no naps")
        else {
            val nights = db.sleep().overlapping(device, from - NapDetector.NIGHT_PAD_MS, now).map { it.startUtcMs to it.endUtcMs }
            // A short sleep that starts late at night is more likely a piece of a night the band recorded badly.
            val naps = NapDetector.detect(hr, from, now, rest, nights).filter { (s, _) ->
                java.time.Instant.ofEpochMilli(s).atZone(java.time.ZoneId.systemDefault()).hour in NAP_HOURS
            }
            log.i("auto-detect: ${naps.size} nap(s) found, ${add(naps, Activities.NAP)} new")
        }
        earliest
    }

    /**
     * [w] is a longer version of workouts detected before: gives the first of them the full time and removes the other
     * pieces. Returns where it now starts, or null when nothing was changed. Never shortens one.
     */
    private suspend fun extendEarlier(w: Pair<Long, Long>): Long? {
        val times = settings.autoActivityTimes
        val old = db.activities().overlapping(w.first, w.second).sortedBy { it.startUtcMs }
        if (old.isEmpty() || old.any { a -> a.origin != "AUTO" || times[a.id] != a.startUtcMs to a.endUtcMs || settings.stravaActivity(a.id) != null }) return null
        // Keep the one the user has worked on (type, name, distance…). With two of those, leave both alone.
        val edited = old.filter { it.copy(id = 0, startUtcMs = 0, endUtcMs = null, createdAtUtcMs = 0) !=
            ActivitySessionEntity(deviceAddress = it.deviceAddress, type = Activities.GENERIC, origin = "AUTO", startUtcMs = 0, createdAtUtcMs = 0) }
        if (edited.size > 1) return null
        val keep = edited.firstOrNull() ?: old.first()
        val start = minOf(w.first, old.first().startUtcMs); val end = maxOf(w.second, old.maxOf { it.endUtcMs!! })
        if (old.size == 1 && keep.startUtcMs - start < MIN_EXTENSION_MS && end - keep.endUtcMs!! < MIN_EXTENSION_MS) return null
        // The longer version must not run into another activity or one the user deleted.
        if (settings.rejectedAutoActivities.any { (rs, re) -> rs < end && re > start }) return null
        if (db.activities().overlapping(start, end).any { o -> old.none { it.id == o.id } }) return null
        val gone = old.filter { it.id != keep.id }
        db.activities().update(keep.copy(startUtcMs = start, endUtcMs = end))
        gone.forEach { db.activities().delete(it.id) }
        settings.autoActivityTimes = times - gone.map { it.id }.toSet() + (keep.id to (start to end))
        markSeen(gone.map { it.id })
        return start
    }

    /** Cuts off a few minutes that another activity, or one the user deleted, already covers at either end. */
    private suspend fun clip(w: Pair<Long, Long>, rejected: List<Pair<Long, Long>>): Pair<Long, Long>? {
        var (s, e) = w
        val taken = db.activities().overlapping(s, e).map { it.startUtcMs to (it.endUtcMs ?: Long.MAX_VALUE) } + rejected
        for ((a, z) in taken) {
            if (a <= s && z > s && z - s <= WorkoutDetector.EDGE_MS) s = z
            if (z >= e && a < e && e - a <= WorkoutDetector.EDGE_MS) e = a
        }
        return (s to e).takeIf { e - s >= WorkoutDetector.MIN_DURATION_MS }
    }

    /** The user deleted a detected activity: don't detect it again. */
    fun rejected(a: ActivitySessionEntity) {
        if (a.origin != "AUTO") return
        settings.rejectedAutoActivities = (settings.rejectedAutoActivities + (a.startUtcMs to (a.endUtcMs ?: a.startUtcMs))).takeLast(500)
        markSeen(listOf(a.id))
    }

    private companion object {
        const val FIRST_LOOKBACK_MS = 7 * 24 * 3_600_000L
        const val LEAD_MS = 8 * 3_600_000L       // long enough for a day hike
        const val MIN_EXTENSION_MS = 60_000L
        const val RAISED_SHARE = 0.7             // "still raised" = 70 % of the way from resting to zone 1
        val NAP_HOURS = 7..21
    }
}
