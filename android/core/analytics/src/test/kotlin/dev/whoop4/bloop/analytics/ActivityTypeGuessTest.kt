package dev.whoop4.bloop.analytics

import dev.whoop4.bloop.analytics.ActivityTypeGuess.Features
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityTypeGuessTest {
    private fun commute(m: Int = 0) = "commute" to Features(8 * 60 + m, false, 25.0 + m / 5.0, 118.0 + m / 5.0, 0.15)
    private fun gym(m: Int = 0) = "strength" to Features(18 * 60 + m, false, 65.0 + m / 5.0, 124.0, 0.4)
    private val history = listOf(commute(), commute(10), commute(-10), gym(), gym(15), gym(-20))

    @Test fun suggestsWhatUsuallyHappensThen() {
        assertEquals("commute", ActivityTypeGuess.suggest(commute(5).second, history))
        assertEquals("strength", ActivityTypeGuess.suggest(gym(5).second, history))
    }

    @Test fun staysSilentWithoutAGoodMatch() {
        assertNull("nothing like it", ActivityTypeGuess.suggest(Features(13 * 60, true, 180.0, 160.0, 0.9), history))
        assertNull("too few examples", ActivityTypeGuess.suggest(commute().second, listOf(commute(), commute())))
        assertNull(ActivityTypeGuess.suggest(commute().second, emptyList()))
    }

    @Test fun staysSilentWhenTwoTypesFitEquallyWell() {
        val mixed = listOf(0, 5, 10).flatMap { listOf(commute(it), "cycling" to commute(it).second) }
        assertNull(ActivityTypeGuess.suggest(commute(5).second, mixed))
    }
}
