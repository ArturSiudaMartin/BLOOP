package dev.whoop4.bloop.app

import dev.whoop4.bloop.analytics.ActivityTypeGuess
import dev.whoop4.bloop.data.ActivitySessionEntity
import dev.whoop4.bloop.data.BloopDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** Suggests a type for a detected activity from the ones the user has already named ([ActivityTypeGuess]). Nothing is saved. */
class ActivitySuggestions(private val db: BloopDatabase, private val analytics: AnalyticsRunner) {
    private val lock = Mutex()
    private val known = HashMap<Triple<Long, Long, Long>, ActivityTypeGuess.Features>()

    /** Null when the activity already has a type, or nothing in the history looks enough like it. */
    suspend fun suggest(a: ActivitySessionEntity): ActivityType? = lock.withLock {
        if (a.type != Activities.GENERIC) return null
        val mine = features(a) ?: return null
        val past = db.activities().all().asReversed()
            .filter { it.id != a.id && it.endUtcMs != null && it.type !in NOT_A_TYPE && Activities.of(it.type).key == it.type }
            .take(MAX_PAST).mapNotNull { p -> features(p)?.let { p.type to it } }
        ActivityTypeGuess.suggest(mine, past)?.let(Activities::of)
    }

    private suspend fun features(a: ActivitySessionEntity): ActivityTypeGuess.Features? {
        val end = a.endUtcMs ?: return null
        val device = a.deviceAddress ?: return null
        val key = Triple(a.id, a.startUtcMs, end)
        known[key]?.let { return it }
        val t = Instant.ofEpochMilli(a.startUtcMs).atZone(ZoneId.systemDefault())
        return ActivityTypeGuess.features(analytics.heartRate(device, a.startUtcMs, end), a.startUtcMs, end,
            t.hour * 60 + t.minute, t.dayOfWeek >= DayOfWeek.SATURDAY)?.also { known[key] = it }
    }

    private companion object {
        const val MAX_PAST = 40
        val NOT_A_TYPE = setOf(Activities.GENERIC, Activities.NAP, "other")
    }
}
