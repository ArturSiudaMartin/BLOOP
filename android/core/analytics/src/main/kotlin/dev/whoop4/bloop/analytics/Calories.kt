package dev.whoop4.bloop.analytics

/**
 * Energy burned, for day strain (which counts calories outside workouts). Two published formulas:
 *  - resting: Schofield (WHO/FAO 1985) basal metabolic rate from weight, age and sex;
 *  - active: Keytel et al. (2005, J Sports Sci 23:289) from heart rate, weight, age and sex.
 * Each second with heart rate burns the larger of the two; seconds without heart rate burn the resting rate.
 * Without a known sex the male and female formulas are averaged; without weight or age, 75 kg and 30 years.
 */
object Calories {
    data class Body(val weightKg: Double?, val age: Int?, val sex: String?) {
        val w: Double get() = weightKg ?: 75.0
        val a: Int get() = age ?: 30
    }

    /** Basal metabolic rate, kcal per day. */
    fun bmrPerDay(b: Body): Double {
        val w = b.w; val a = b.a
        val male = when { a < 18 -> 17.686 * w + 658.2; a < 30 -> 15.057 * w + 692.2; a < 60 -> 11.472 * w + 873.1; else -> 11.711 * w + 587.7 }
        val female = when { a < 18 -> 13.384 * w + 692.6; a < 30 -> 14.818 * w + 486.6; a < 60 -> 8.126 * w + 845.6; else -> 9.082 * w + 658.5 }
        return when (b.sex) { "M" -> male; "F" -> female; else -> (male + female) / 2 }
    }

    /** Keytel heart-rate formula, kcal per minute (can be below the resting rate at low heart rates). */
    fun activePerMin(hr: Int, b: Body): Double {
        val w = b.w; val a = b.a
        val male = (-55.0969 + 0.6309 * hr + 0.1988 * w + 0.2017 * a) / 4.184
        val female = (-20.4022 + 0.4472 * hr - 0.1263 * w + 0.074 * a) / 4.184
        return when (b.sex) { "M" -> male; "F" -> female; else -> (male + female) / 2 }
    }

    /** kcal burned between [fromMs] and [toMs]. Each sample counts until the next one, at most [Strain.MAX_DT_MS]. */
    fun of(hr: List<HrPoint>, fromMs: Long, toMs: Long, b: Body): Double {
        if (toMs <= fromMs) return 0.0
        val restPerMin = bmrPerDay(b) / 1440
        val pts = hr.filter { it.tsMs in fromMs until toMs && it.hr in 25..240 }.sortedBy { it.tsMs }
        var kcal = 0.0
        var covered = 0L
        for (i in pts.indices) {
            val next = if (i + 1 < pts.size) pts[i + 1].tsMs else minOf(pts[i].tsMs + 1000, toMs)
            val dt = (next - pts[i].tsMs).coerceIn(0, Strain.MAX_DT_MS)
            covered += dt
            kcal += dt / 60_000.0 * maxOf(restPerMin, activePerMin(pts[i].hr, b))
        }
        return kcal + (toMs - fromMs - covered).coerceAtLeast(0) / 60_000.0 * restPerMin
    }
}
