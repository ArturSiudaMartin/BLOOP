package dev.whoop4.bloop.app

/** metric_value keys. All values for a day share periodStart = local midnight of that day. */
object MetricKeys {
    const val SLEEP_START = "sleep_start_ms"          // epoch ms, the sleep period start
    const val SLEEP_END = "sleep_end_ms"
    const val SLEEP_ASLEEP_MS = "sleep_asleep_ms"
    const val SLEEP_AWAKE_MS = "sleep_awake_ms"
    const val SLEEP_PERFORMANCE = "sleep_performance" // 0..1
    const val SLEEP_NEED_MS = "sleep_need_ms"         // need for that night: base + debt + yesterday's strain
    const val SLEEP_DEBT_MS = "sleep_debt_ms"         // debt going into that night
    const val SLEEP_EFFICIENCY = "sleep_efficiency"   // 0..1, asleep ÷ sleep period
    const val SLEEP_CONSISTENCY = "sleep_consistency" // 0..100, as used in sleep performance
    const val SLEEP_DISTURBANCES = "sleep_disturbances"
    const val RESP_RATE = "resp_rate"                 // breaths per minute during sleep
    const val HRV_RMSSD = "hrv_rmssd_ms"
    const val HRV_LN_RMSSD = "hrv_ln_rmssd"
    const val RHR = "resting_hr"
    const val RECOVERY = "recovery"                   // 1..99
    const val STRAIN = "strain"                       // Bloop 0..21
    const val TRIMP = "trimp"                         // workout load of the day (fitted zone weights)
    const val CALORIES = "calories"                   // kcal burned that day (so far, for today)
    const val HR_P999 = "hr_p999"                     // the day's 99.9th percentile HR, for the observed-max estimate
    const val HR_AVG = "hr_avg"
    const val STRAIN_DATA_MIN = "strain_data_min"     // minutes of the day with heart rate
    const val STRAIN_LAST_MS = "strain_last_ms"       // newest sample used, epoch ms
    const val STRAIN_LIVE_MIN = "strain_live_min"     // of which filled in from live readings
    const val ZONE_REST = "zone_rest_bpm"
    const val ZONE_MAX = "zone_max_bpm"
    fun zoneMinutes(z: Int) = "zone${z}_min"
}
