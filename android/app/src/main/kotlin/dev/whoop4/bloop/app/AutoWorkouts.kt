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
 * it overlaps any existing activity or one the user deleted. A detected nap is saved as a nap under the same rules. New ones are listed in [unseen] for the Home pop-up.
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

    /** Zone 1's lower bound in bpm: the custom zones, else 50 % of heart-rate reserve (50 % of max without a resting HR). */
    private suspend fun zone1(device: String): Int? {
        settings.zoneBounds?.let { return it[0] }
        val max = settings.maxHr?.toDouble() ?: settings.age?.let { HeartRateMax.tanaka(it).bpm }
            ?: db.metrics().observe(device, MetricKeys.ZONE_MAX, 1).first().firstOrNull()?.value ?: return null
        val rest = settings.restingHr?.toDouble() ?: db.metrics().observe(device, MetricKeys.ZONE_REST, 1).first().firstOrNull()?.value
        return Math.round(if (rest != null && rest < max) Zones.lowerBpm(1, rest, max) else max * Zones.lowerFraction(1)).toInt()
    }

    /** Returns the start of the earliest activity it added, or null: scores from that day on need recomputing. */
    suspend fun detect(device: String, fromUtcMs: Long): Long? = lock.withLock {
        val now = System.currentTimeMillis()
        // The first run looks back a week, not over the whole history (that would flood the list with old workouts).
        val since = settings.autoDetectSince ?: (now - FIRST_LOOKBACK_MS).also { settings.autoDetectSince = it }
        val from = maxOf(fromUtcMs, since) - LEAD_MS   // a little earlier, so a workout crossing `from` is seen whole
        val hr = analytics.heartRate(device, from, now)
        val rejected = settings.rejectedAutoActivities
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
                earliest = minOf(earliest ?: s, s)
                added++
            }
            _unseen.value = settings.unseenAutoActivities
            return added
        }

        val threshold = zone1(device)
        if (threshold == null) log.i("auto-detect: no zone 1 yet (set zones, age or max HR in Profile)")
        else {
            val r = WorkoutDetector.detect(hr, threshold, now)
            val added = add(r.workouts, Activities.GENERIC)
            log.i("auto-detect: zone 1 from $threshold bpm, ${hr.size} samples, ${r.workouts.size} workout(s) found, $added new" +
                (r.inProgressSinceMs?.let { ", one in progress since ${java.time.Instant.ofEpochMilli(it)}" } ?: ""))
        }

        val rest = settings.restingHr?.toDouble() ?: db.metrics().observe(device, MetricKeys.ZONE_REST, 1).first().firstOrNull()?.value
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

    /** The user deleted a detected activity: don't detect it again. */
    fun rejected(a: ActivitySessionEntity) {
        if (a.origin != "AUTO") return
        settings.rejectedAutoActivities = (settings.rejectedAutoActivities + (a.startUtcMs to (a.endUtcMs ?: a.startUtcMs))).takeLast(500)
        markSeen(listOf(a.id))
    }

    private companion object {
        const val FIRST_LOOKBACK_MS = 7 * 24 * 3_600_000L
        const val LEAD_MS = 3 * 3_600_000L
        val NAP_HOURS = 7..21
    }
}
