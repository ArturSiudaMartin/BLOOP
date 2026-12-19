package dev.whoop4.bloop.cloud

import dev.whoop4.bloop.data.ActivitySessionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/*
 * What an account stores, independent of the band and of this phone's row ids. Every item is one JSON string.
 * A fingerprint covers the content but not when it was computed, so recomputing a day to the same result uploads nothing.
 */

internal fun fingerprint(content: Any): String =
    MessageDigest.getInstance("SHA-256").digest(content.toString().toByteArray()).take(12).joinToString("") { "%02x".format(it) }

private fun JSONObject.str(k: String) = if (isNull(k)) null else getString(k)
private fun JSONObject.num(k: String) = if (isNull(k)) null else getDouble(k)
private fun JSONObject.lng(k: String) = if (isNull(k)) null else getLong(k)
private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

data class MetricData(val key: String, val value: Double, val kind: String, val method: String, val version: Int, val confidence: Double?)
data class StageData(val start: Long, val end: Long, val stage: String, val confidence: Double)
data class SleepData(val start: Long, val end: Long, val method: String, val version: Int, val confidence: Double, val stages: List<StageData>)

/** One day: its metrics and the night that ended on it. */
data class DayData(
    val date: String, val zone: String, val start: Long, val end: Long, val coverage: Double, val computedAt: Long,
    val metrics: List<MetricData>, val sleep: List<SleepData>,
) {
    /** Seconds of heart-rate data behind the day: of two copies, the one with more is the better one. */
    val dataSeconds: Double get() = coverage * (minOf(end, computedAt) - start).coerceAtLeast(0) / 1000.0
    val fingerprint: String get() = fingerprint(copy(computedAt = 0, coverage = 0.0))
    /** Days without readings or sleep only hold a computed sleep need: not worth storing. */
    val hasData: Boolean get() = coverage > 0 || sleep.isNotEmpty()

    fun betterThan(o: DayData): Boolean = when {
        dataSeconds > o.dataSeconds * 1.02 -> true
        o.dataSeconds > dataSeconds * 1.02 -> false
        else -> computedAt > o.computedAt
    }

    fun encode(): String = JSONObject().put("date", date).put("zone", zone).put("start", start).put("end", end)
        .put("coverage", coverage).put("computedAt", computedAt)
        .put("metrics", JSONArray(metrics.map {
            JSONObject().put("k", it.key).put("v", it.value).put("t", it.kind).put("m", it.method).put("n", it.version).put("c", it.confidence ?: JSONObject.NULL)
        }))
        .put("sleep", JSONArray(sleep.map { s ->
            JSONObject().put("s", s.start).put("e", s.end).put("m", s.method).put("n", s.version).put("c", s.confidence)
                .put("stages", JSONArray(s.stages.map { JSONArray(listOf(it.start, it.end, it.stage, it.confidence)) }))
        })).toString()

    companion object {
        fun decode(json: String): DayData = JSONObject(json).let { o ->
            DayData(o.getString("date"), o.getString("zone"), o.getLong("start"), o.getLong("end"), o.getDouble("coverage"), o.getLong("computedAt"),
                o.getJSONArray("metrics").objects().map { MetricData(it.getString("k"), it.getDouble("v"), it.getString("t"), it.getString("m"), it.getInt("n"), it.num("c")) },
                o.getJSONArray("sleep").objects().map { s ->
                    val st = s.getJSONArray("stages")
                    SleepData(s.getLong("s"), s.getLong("e"), s.getString("m"), s.getInt("n"), s.getDouble("c"),
                        (0 until st.length()).map { i -> st.getJSONArray(i).let { StageData(it.getLong(0), it.getLong(1), it.getString(2), it.getDouble(3)) } })
                })
        }
    }
}

/** One finished activity, with the Strava activity it was uploaded as (so another phone doesn't upload it twice). */
data class ActivityData(
    val type: String, val origin: String, val start: Long, val end: Long, val name: String?, val notes: String?, val createdAt: Long,
    val distanceMeters: Double?, val powerWatts: Double?, val speedMps: Double?, val stravaId: Long?,
) {
    val id: String get() = "act_$createdAt-$start"
    val fingerprint: String get() = fingerprint(this)

    fun encode(): String = JSONObject().put("type", type).put("origin", origin).put("start", start).put("end", end)
        .put("name", name ?: JSONObject.NULL).put("notes", notes ?: JSONObject.NULL).put("createdAt", createdAt)
        .put("distance", distanceMeters ?: JSONObject.NULL).put("power", powerWatts ?: JSONObject.NULL)
        .put("speed", speedMps ?: JSONObject.NULL).put("strava", stravaId ?: JSONObject.NULL).toString()

    fun toEntity(id: Long, device: String?) = ActivitySessionEntity(id, device, type, origin, start, end, name, notes, createdAt, distanceMeters, powerWatts, speedMps)

    companion object {
        /** Null while the activity is still running. */
        fun of(a: ActivitySessionEntity, stravaId: Long?): ActivityData? = a.endUtcMs?.let {
            ActivityData(a.type, a.origin, a.startUtcMs, it, a.name, a.notes, a.createdAtUtcMs, a.distanceMeters, a.powerWatts, a.speedMps, stravaId)
        }
        fun decode(json: String): ActivityData = JSONObject(json).let { o ->
            ActivityData(o.getString("type"), o.getString("origin"), o.getLong("start"), o.getLong("end"), o.str("name"), o.str("notes"), o.getLong("createdAt"),
                o.num("distance"), o.num("power"), o.num("speed"), o.lng("strava"))
        }
    }
}

/** Profile, tuned formulas, alert choices and the band. Strava logins and the wake alarm stay on each phone. */
data class ProfileData(
    val birthEpochDay: Long?, val weightKg: Double?, val sex: String?, val maxHr: Int?, val restingHr: Int?, val zoneBounds: List<Int>?,
    val scoreParams: String?, val scoreReport: String?, val batteryAlert: Boolean, val chargeAlert: Boolean,
    val bandAddress: String?, val bandName: String?, val rejected: List<Pair<Long, Long>>,
) {
    val fingerprint: String get() = fingerprint(this)
    /** This phone has nothing the user entered yet (a new phone). */
    private val filled get() = listOf(birthEpochDay, weightKg, sex, maxHr, restingHr, zoneBounds, scoreParams)

    /** First login on a phone: the account's values, with this phone's filling whatever the account doesn't have. */
    fun withGapsFrom(o: ProfileData) = copy(
        birthEpochDay = birthEpochDay ?: o.birthEpochDay, weightKg = weightKg ?: o.weightKg, sex = sex ?: o.sex, maxHr = maxHr ?: o.maxHr,
        restingHr = restingHr ?: o.restingHr, zoneBounds = zoneBounds ?: o.zoneBounds, scoreParams = scoreParams ?: o.scoreParams,
        scoreReport = if (scoreParams != null) scoreReport else o.scoreReport,
        bandAddress = o.bandAddress ?: bandAddress, bandName = if (o.bandAddress != null) o.bandName else bandName,
    )
    fun withRejected(o: ProfileData) = copy(rejected = (rejected + o.rejected).distinct().sortedBy { it.first }.takeLast(500))
    /** True when the values the scores depend on differ. */
    fun scoresDiffer(o: ProfileData) = filled != o.filled

    fun encode(): String = JSONObject().put("birth", birthEpochDay ?: JSONObject.NULL).put("weight", weightKg ?: JSONObject.NULL).put("sex", sex ?: JSONObject.NULL)
        .put("maxHr", maxHr ?: JSONObject.NULL).put("restingHr", restingHr ?: JSONObject.NULL)
        .put("zones", zoneBounds?.let { JSONArray(it) } ?: JSONObject.NULL)
        .put("params", scoreParams ?: JSONObject.NULL).put("report", scoreReport ?: JSONObject.NULL)
        .put("batteryAlert", batteryAlert).put("chargeAlert", chargeAlert)
        .put("band", bandAddress ?: JSONObject.NULL).put("bandName", bandName ?: JSONObject.NULL)
        .put("rejected", JSONArray(rejected.map { JSONArray(listOf(it.first, it.second)) })).toString()

    companion object {
        fun decode(json: String): ProfileData = JSONObject(json).let { o ->
            ProfileData(o.lng("birth"), o.num("weight"), o.str("sex"), o.lng("maxHr")?.toInt(), o.lng("restingHr")?.toInt(),
                if (o.isNull("zones")) null else o.getJSONArray("zones").let { a -> (0 until a.length()).map { a.getInt(it) } },
                o.str("params"), o.str("report"), o.optBoolean("batteryAlert", true), o.optBoolean("chargeAlert", true),
                o.str("band"), o.str("bandName"),
                o.optJSONArray("rejected")?.let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getLong(0) to it.getLong(1) } } }.orEmpty())
        }
    }
}
