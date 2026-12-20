package dev.whoop4.bloop.app

/**
 * Activity types a session can have. [key] is stored in activity_session.type; [strava] is Strava's sport_type
 * (Workout where Strava has no match). Sessions from before 0.4.1 have type "workout" and show as "Other".
 * [muscular] types add muscular load from wrist motion to strain (see Strain v4), since heart rate misses most of
 * the effort of lifting. [icon] names a line icon in ui.ActivityIcons.
 */
data class ActivityType(val key: String, val label: String, val icon: String, val strava: String, val muscular: Boolean = false) {
    /** How this activity's speed is shown: rowing per 500 m, running and cycling per km, everything else in km/h. */
    val paceUnit: PaceUnit
        get() = when (key) {
            "rowing", "indoor_rowing" -> PaceUnit.PER_500M
            "running", "trail_running", "treadmill", "cycling", "mountain_biking", "spin", "commute" -> PaceUnit.PER_KM
            else -> PaceUnit.KMH
        }
}

/** A way of writing speed. Split paces are time per [meters]; [KMH] is a speed. */
enum class PaceUnit(val meters: Double, val suffix: String) {
    PER_500M(500.0, " /500M"), PER_KM(1000.0, " /KM"), KMH(0.0, " KM/H");

    val isSplit get() = meters > 0

    /** [mps] written in this unit: "1:52" for a split, "24.5" for km/h. */
    fun format(mps: Double): String {
        if (mps <= 0) return "—"
        if (!isSplit) return "%.1f".format(mps * 3.6)
        val s = Math.round(meters / mps)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** m/s from a split of [seconds] per [meters], or from km/h. */
    fun fromSplitSeconds(seconds: Double) = if (seconds > 0) meters / seconds else null
    fun fromKmh(kmh: Double) = if (kmh > 0) kmh / 3.6 else null
}

object Activities {
    /** A nap: listed with the activities, but it counts as sleep (Sleep page, tonight's sleep need), never as a workout. */
    const val NAP = "nap"

    val all: List<ActivityType> = listOf(
        ActivityType(NAP, "Nap", "moon", "Workout"),
        ActivityType("running", "Running", "run", "Run"),
        ActivityType("trail_running", "Trail running", "run", "TrailRun"),
        ActivityType("treadmill", "Treadmill", "run", "VirtualRun"),
        ActivityType("walking", "Walking", "walk", "Walk"),
        ActivityType("hiking", "Hiking", "hike", "Hike"),
        ActivityType("cycling", "Cycling", "bike", "Ride"),
        ActivityType("mountain_biking", "Mountain biking", "bike", "MountainBikeRide"),
        ActivityType("spin", "Indoor cycling", "bike", "VirtualRide"),
        // A ride to or from work: on Strava a Ride marked as a commute.
        ActivityType("commute", "Commute", "commute", "Ride"),
        ActivityType("rowing", "Rowing", "row", "Rowing"),
        ActivityType("indoor_rowing", "Indoor rowing", "row", "VirtualRow"),
        ActivityType("swimming", "Swimming", "swim", "Swim"),
        ActivityType("strength", "Strength training", "dumbbell", "WeightTraining", muscular = true),
        ActivityType("functional", "Functional fitness", "kettlebell", "Crossfit", muscular = true),
        ActivityType("hiit", "HIIT", "flame", "HighIntensityIntervalTraining", muscular = true),
        ActivityType("yoga", "Yoga", "yoga", "Yoga"),
        ActivityType("pilates", "Pilates", "yoga", "Pilates"),
        ActivityType("elliptical", "Elliptical", "elliptical", "Elliptical"),
        ActivityType("stairmaster", "Stairmaster", "stairs", "StairStepper"),
        ActivityType("climbing", "Rock climbing", "carabiner", "RockClimbing", muscular = true),
        ActivityType("boxing", "Boxing", "glove", "Workout", muscular = true),
        ActivityType("martial_arts", "Martial arts", "kick", "Workout", muscular = true),
        ActivityType("football", "Football (soccer)", "football", "Soccer"),
        ActivityType("basketball", "Basketball", "basketball", "Workout"),
        ActivityType("tennis", "Tennis", "racket", "Tennis"),
        ActivityType("padel", "Padel", "racket", "Padel"),
        ActivityType("squash", "Squash", "racket", "Squash"),
        ActivityType("badminton", "Badminton", "shuttlecock", "Badminton"),
        ActivityType("table_tennis", "Table tennis", "racket", "TableTennis"),
        ActivityType("volleyball", "Volleyball", "volleyball", "Workout"),
        ActivityType("golf", "Golf", "flag", "Golf"),
        ActivityType("skiing", "Skiing", "snow", "AlpineSki"),
        ActivityType("cross_country_skiing", "Cross-country skiing", "snow", "NordicSki"),
        ActivityType("snowboarding", "Snowboarding", "snow", "Snowboard"),
        ActivityType("ice_skating", "Ice skating", "skate", "IceSkate"),
        ActivityType("inline_skating", "Inline skating", "rollerskate", "InlineSkate"),
        ActivityType("skateboarding", "Skateboarding", "skateboard", "Skateboard"),
        ActivityType("surfing", "Surfing", "surfboard", "Surfing"),
        ActivityType("kayaking", "Kayaking", "kayak", "Kayaking"),
        ActivityType("paddleboarding", "Paddleboarding", "surfboard", "StandUpPaddling"),
        ActivityType("dance", "Dance", "note", "Workout"),
        ActivityType("stretching", "Stretching", "stretch", "Workout"),
        ActivityType("other", "Other", "heart", "Workout"),
    )

    /** A detected workout whose type the user hasn't chosen yet. Not offered in the picker. */
    const val GENERIC = "activity"
    private val generic = ActivityType(GENERIC, "Activity", "heart", "Workout")

    private val byKey = all.associateBy { it.key } + (GENERIC to generic)

    fun of(key: String?): ActivityType = byKey[key] ?: byKey.getValue("other")

    /** (start, end) of the [sessions] whose type counts muscular load; a running session ends at [now]. */
    fun muscularWindows(sessions: List<dev.whoop4.bloop.data.ActivitySessionEntity>, now: Long): List<Pair<Long, Long>> =
        sessions.filter { of(it.type).muscular }.map { it.startUtcMs to (it.endUtcMs ?: now) }
}
