package dev.whoop4.bloop.app

import android.content.Context
import kotlinx.coroutines.flow.first

/** Change to recompute every stored day once on the next start (0.4.6: clears rows 0.4.5 left next to the new strain). */
private val ANALYTICS_VERSION = listOf(
    dev.whoop4.bloop.analytics.Strain.METHOD, dev.whoop4.bloop.analytics.SleepDetector.METHOD, dev.whoop4.bloop.analytics.Hrv.METHOD,
    dev.whoop4.bloop.analytics.RestingHr.METHOD, dev.whoop4.bloop.analytics.Recovery.METHOD, dev.whoop4.bloop.analytics.SleepPerformance.METHOD,
    dev.whoop4.bloop.analytics.ScoreModel.VERSION).joinToString("+") + "+day-replace"

class Settings(c: Context) {
    private val p = c.getSharedPreferences("bloop", Context.MODE_PRIVATE)
    private val _profileMissing = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** True while date of birth, weight or sex is not set: the settings button and the Profile card show a red dot. */
    val profileMissing: kotlinx.coroutines.flow.StateFlow<Boolean> = _profileMissing
    private fun refreshProfile() { _profileMissing.value = birthDate == null || weightKg == null || sex == null }
    init { refreshProfile() }
    var bandAddress: String?
        get() = p.getString("bandAddress", null)
        set(v) = p.edit().putString("bandAddress", v).apply()
    var bandName: String?
        get() = p.getString("bandName", null)
        set(v) = p.edit().putString("bandName", v).apply()
    /** Read-only sync: download without ACKing, so nothing is freed on the band. Default off (plan D3). */
    var readOnlySync: Boolean
        get() = p.getBoolean("readOnlySync", false)
        set(v) = p.edit().putBoolean("readOnlySync", v).apply()
    /**
     * Date of birth, for the Tanaka maximum-HR formula; null = not set (maximum HR is then estimated from data).
     * Older versions stored only an age: that becomes a date of birth half a year past the birthday, so the age reads
     * the same, and is saved so it stays fixed from then on.
     */
    var birthDate: java.time.LocalDate?
        get() {
            p.getLong("birthEpochDay", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let { return java.time.LocalDate.ofEpochDay(it) }
            val oldAge = p.getInt("age", -1).takeIf { it > 0 } ?: return null
            val d = java.time.LocalDate.now().minusYears(oldAge.toLong()).minusMonths(6)
            p.edit().putLong("birthEpochDay", d.toEpochDay()).remove("age").apply()
            return d
        }
        set(v) { p.edit().apply { if (v == null) remove("birthEpochDay") else putLong("birthEpochDay", v.toEpochDay()) }.remove("age").apply(); refreshProfile() }
    /** Whole years today, from [birthDate]. */
    val age: Int?
        get() = birthDate?.let { java.time.Period.between(it, java.time.LocalDate.now()).years }?.takeIf { it > 0 }
    /** Maximum heart rate entered by the user (bpm); overrides the age formula and the estimate. */
    var maxHr: Int?
        get() = p.getInt("maxHr", -1).takeIf { it > 0 }
        set(v) = p.edit().putInt("maxHr", v ?: -1).apply()
    /** Resting heart rate entered by the user (bpm); overrides the value measured at night. */
    var restingHr: Int?
        get() = p.getInt("restingHr", -1).takeIf { it > 0 }
        set(v) = p.edit().putInt("restingHr", v ?: -1).apply()
    /** Custom zone lower bounds in bpm for zones 1..5 (ascending), or null for % of max HR. */
    var zoneBounds: List<Int>?
        get() = p.getString("zoneBounds", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 5 && it.zipWithNext().all { (a, b) -> a < b } }
        set(v) = p.edit().putString("zoneBounds", v?.joinToString(",")).apply()

    /** Body weight in kg, for the calorie estimate behind day strain; null = not set (a typical 75 kg is assumed). */
    var weightKg: Double?
        get() = p.getFloat("weightKg", -1f).takeIf { it > 0 }?.toDouble()
        set(v) { p.edit().putFloat("weightKg", v?.toFloat() ?: -1f).apply(); refreshProfile() }
    /** The user's own score parameters fitted from a WHOOP export (JSON), or null = the standard formulas. */
    var scoreParamsJson: String?
        get() = p.getString("scoreParams", null)
        set(v) = p.edit().putString("scoreParams", v).apply()
    /** What the last WHOOP-export fit found (JSON, see ScoreParamsJson.Report). */
    var scoreFitReport: String?
        get() = p.getString("scoreFitReport", null)
        set(v) = p.edit().putString("scoreFitReport", v).apply()
    private var paramsCache: Pair<String?, dev.whoop4.bloop.analytics.ScoreModel.Params>? = null
    /** Parameters for every score: the user's fitted ones, else the standard ones. */
    val scoreParams: dev.whoop4.bloop.analytics.ScoreModel.Params
        get() {
            val s = scoreParamsJson
            paramsCache?.takeIf { it.first == s }?.let { return it.second }
            return ScoreParamsJson.decode(s).also { paramsCache = s to it }
        }
    /** Sex for the calorie formulas: "M", "F", or null = not set (the two formulas are averaged). */
    var sex: String?
        get() = p.getString("sex", null)?.takeIf { it == "M" || it == "F" }
        set(v) { p.edit().putString("sex", v).apply(); refreshProfile() }
    /** Sync in the background every hour (AutoSync). On unless the user turns it off. */
    var autoSyncEnabled: Boolean
        get() = p.getBoolean("autoSyncEnabled", true)
        set(v) = p.edit().putBoolean("autoSyncEnabled", v).apply()
    /** When the next scheduled sync is planned (epoch ms), 0 = none. */
    var autoSyncNextAt: Long
        get() = p.getLong("autoSyncNextAt", 0)
        set(v) = p.edit().putLong("autoSyncNextAt", v).apply()
    /** Notify when the band's battery drops below 25 % (BatteryAlert). On unless the user turns it off. */
    var batteryAlertEnabled: Boolean
        get() = p.getBoolean("batteryAlertEnabled", true)
        set(v) = p.edit().putBoolean("batteryAlertEnabled", v).apply()
    /** The low-battery notification was posted and the band hasn't been charged since. */
    var batteryAlerted: Boolean
        get() = p.getBoolean("batteryAlerted", false)
        set(v) = p.edit().putBoolean("batteryAlerted", v).apply()
    /** Time of the newest battery reading already checked (epoch ms). */
    var batteryAlertLastAt: Long
        get() = p.getLong("batteryAlertLastAt", 0)
        set(v) = p.edit().putLong("batteryAlertLastAt", v).apply()
    /** Notify when the band starts charging and when it's full (BatteryAlert). On by default. */
    var batteryChargeAlertEnabled: Boolean
        get() = p.getBoolean("batteryChargeAlertEnabled", true)
        set(v) = p.edit().putBoolean("batteryChargeAlertEnabled", v).apply()
    /** Previous battery reading (%), to see the level rise on the charger. */
    var batteryLastPct: Double
        get() = p.getFloat("batteryLastPct", -1f).toDouble()
        set(v) = p.edit().putFloat("batteryLastPct", v.toFloat()).apply()
    var batteryCharging: Boolean
        get() = p.getBoolean("batteryCharging", false)
        set(v) = p.edit().putBoolean("batteryCharging", v).apply()
    var batteryFullAlerted: Boolean
        get() = p.getBoolean("batteryFullAlerted", false)
        set(v) = p.edit().putBoolean("batteryFullAlerted", v).apply()
    var alarmEnabled: Boolean
        get() = p.getBoolean("alarmEnabled", false)
        set(v) = p.edit().putBoolean("alarmEnabled", v).apply()
    /** Wake alarm time as minutes after midnight (local), or null if never set. */
    var alarmMinutes: Int?
        get() = p.getInt("alarmMinutes", -1).takeIf { it >= 0 }
        set(v) = p.edit().putInt("alarmMinutes", v ?: -1).apply()
    /**
     * Alarm time per weekday (index 0 = Monday) in minutes after midnight, null = no alarm that day. Before 0.4.2 there
     * was one daily time ([alarmMinutes]); it becomes the time for every day.
     */
    var alarmDays: List<Int?>
        get() = p.getString("alarmDays", null)?.split(",")?.map { it.toIntOrNull() }?.takeIf { it.size == 7 }
            ?: List(7) { alarmMinutes }
        set(v) = p.edit().putString("alarmDays", v.joinToString(",") { it?.toString().orEmpty() }).apply()
    /** The running activity session started Live, so ending the session stops Live too. */
    var sessionStartedLive: Boolean
        get() = p.getBoolean("sessionStartedLive", false)
        set(v) = p.edit().putBoolean("sessionStartedLive", v).apply()
    // Strava: the user's own API application, and the tokens from signing in (kept only on this phone).
    var stravaClientId: String?
        get() = p.getString("stravaClientId", null)
        set(v) = p.edit().putString("stravaClientId", v).apply()
    var stravaClientSecret: String?
        get() = p.getString("stravaClientSecret", null)
        set(v) = p.edit().putString("stravaClientSecret", v).apply()
    var stravaAccessToken: String?
        get() = p.getString("stravaAccessToken", null)
        set(v) = p.edit().putString("stravaAccessToken", v).apply()
    var stravaRefreshToken: String?
        get() = p.getString("stravaRefreshToken", null)
        set(v) = p.edit().putString("stravaRefreshToken", v).apply()
    var stravaAthlete: String?
        get() = p.getString("stravaAthlete", null)
        set(v) = p.edit().putString("stravaAthlete", v).apply()
    var stravaExpiresAt: Long
        get() = p.getLong("stravaExpiresAt", 0)
        set(v) = p.edit().putLong("stravaExpiresAt", v).apply()
    /** Strava activity ID a session was uploaded as, or null. */
    fun stravaActivity(sessionId: Long): Long? = p.getLong("strava_$sessionId", 0).takeIf { it > 0 }
    fun setStravaActivity(sessionId: Long, activityId: Long?) = p.edit().putLong("strava_$sessionId", activityId ?: 0).apply()
    /** Detected activities not yet announced by the Home pop-up. */
    var unseenAutoActivities: List<Long>
        get() = p.getString("unseenAuto", "")!!.split(",").mapNotNull { it.toLongOrNull() }
        set(v) = p.edit().putString("unseenAuto", v.distinct().joinToString(",")).apply()
    /**
     * Start and end BLOOP itself gave each detected workout, by activity id. While they still match, the user hasn't changed
     * the times, so BLOOP may extend them when more of the workout is downloaded.
     */
    var autoActivityTimes: Map<Long, Pair<Long, Long>>
        get() = p.getString("autoTimes", "")!!.split(",").mapNotNull { r ->
            r.split("-").mapNotNull { it.toLongOrNull() }.takeIf { it.size == 3 }?.let { (id, s, e) -> id to (s to e) }
        }.toMap()
        set(v) = p.edit().putString("autoTimes", v.entries.sortedBy { it.key }.takeLast(100).joinToString(",") { "${it.key}-${it.value.first}-${it.value.second}" }).apply()
    /** Detected activities the user deleted (start..end), so they aren't detected again. */
    var rejectedAutoActivities: List<Pair<Long, Long>>
        get() = p.getString("rejectedAuto", "")!!.split(",").mapNotNull { r ->
            r.split("-").takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { x -> b.toLongOrNull()?.let { y -> x to y } } }
        }
        set(v) = p.edit().putString("rejectedAuto", v.joinToString(",") { "${it.first}-${it.second}" }).apply()
    /** Workouts are detected only after this time (set a week back on the first run). */
    var autoDetectSince: Long?
        get() = p.getLong("autoDetectSince", 0).takeIf { it > 0 }
        set(v) = p.edit().putLong("autoDetectSince", v ?: 0).apply()
    /** The one-off test pop-up (0.6.0) was shown. */
    var testPopupShown: Boolean
        get() = p.getBoolean("testPopupShown", false)
        set(v) = p.edit().putBoolean("testPopupShown", v).apply()
    /** Version whose update pop-up the user closed with "Later" (it then shows again only for a newer one). */
    var updatePopupDismissed: String?
        get() = p.getString("updatePopupDismissed", null)
        set(v) = p.edit().putString("updatePopupDismissed", v).apply()
    /** When Bloop last asked GitHub for a newer release (epoch ms). */
    var updateLastCheck: Long
        get() = p.getLong("updateLastCheck", 0)
        set(v) = p.edit().putLong("updateLastCheck", v).apply()
    var analyticsBackfilled: Boolean
        // Tied to the analytics version, so a new model recomputes all stored days once.
        get() = p.getString("analyticsBackfilledFor", null) == ANALYTICS_VERSION
        set(v) = p.edit().putString("analyticsBackfilledFor", if (v) ANALYTICS_VERSION else null).apply()
}
