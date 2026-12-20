package dev.whoop4.bloop.analytics

import java.time.LocalDate

/**
 * Sleep debt with the fitted WHOOP model ([ScoreModel.debtMin]): the debt going into a night follows from the night
 * before, a base of about 25 min plus 0.44 × how far that night fell short of its need (sleeping more than the need
 * lowers it), between 0 and 127 min. An unrecorded night counts as even. The need for the next sleep then adds the
 * debt and the day's strain to the base need ([ScoreModel.needMin]).
 */
object SleepDebt {
    const val WINDOW_NIGHTS = 14

    /** One night in the list, keyed by the wake-up date. */
    data class Entry(
        val date: LocalDate,
        val asleepMs: Long?,      // null = no data for that night
        val needMs: Long?,        // that night's need, when known
        val debtAfterMs: Long,    // debt going into the next night
    )

    data class Result(
        val entries: List<Entry>,  // oldest first, one per day in the window
        val debtMs: Long,          // going into the night after [day]
        val nextNeedMs: Long,      // need for the night after [day]
    )

    /**
     * For the nights ending on the [WINDOW_NIGHTS] days up to [day]. [asleep] and [need] map the wake-up date to that
     * night's time asleep and need; [strain] maps a date to its day strain. [napMin] is the time napped on [day],
     * which lowers the need for the night after it.
     */
    fun compute(asleep: Map<LocalDate, Long>, need: Map<LocalDate, Long>, strain: Map<LocalDate, Double>, day: LocalDate,
                params: ScoreModel.Params = ScoreModel.DEFAULT, napMin: Double = 0.0): Result {
        val entries = (WINDOW_NIGHTS - 1 downTo 0).map { back ->
            val d = day.minusDays(back.toLong())
            val a = asleep[d]?.takeIf { it > 0 }
            val n = need[d]
            Entry(d, a, n, (ScoreModel.debtMin(n?.let { it / 60_000.0 }, a?.let { it / 60_000.0 }, params) * 60_000).toLong())
        }
        val debt = entries.last().debtAfterMs
        return Result(entries, debt, (ScoreModel.needMin(debt / 60_000.0, strain[day], napMin, params) * 60_000).toLong())
    }
}
