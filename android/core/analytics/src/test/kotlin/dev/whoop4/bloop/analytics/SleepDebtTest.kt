package dev.whoop4.bloop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SleepDebtTest {
    private val min = 60_000L
    private val day = LocalDate.of(2026, 12, 5)
    private val p = ScoreModel.DEFAULT

    @Test fun debtFollowsLastNight() {
        val r = SleepDebt.compute(mapOf(day to 420 * min), mapOf(day to 480 * min), mapOf(day to 10.0), day)
        val debt = p.debtIntercept + p.debtSlope * 60
        assertEquals(debt, r.debtMs / 60_000.0, 0.01)
        assertEquals(p.needBase + p.needDebt * debt + p.needPrevStrain * 10, r.nextNeedMs / 60_000.0, 0.01)
    }

    @Test fun debtIsCapped() {
        assertEquals(p.debtCapMin, SleepDebt.compute(mapOf(day to 60 * min), mapOf(day to 480 * min), emptyMap(), day).debtMs / 60_000.0, 0.01)
        assertEquals(0L, SleepDebt.compute(mapOf(day to 600 * min), mapOf(day to 480 * min), emptyMap(), day).debtMs)
    }

    @Test fun missingNightCountsAsEven() {
        val r = SleepDebt.compute(emptyMap(), mapOf(day to 480 * min), emptyMap(), day)
        assertNull(r.entries.last().asleepMs)
        assertEquals(p.debtIntercept, r.debtMs / 60_000.0, 0.01)
        assertEquals(SleepDebt.WINDOW_NIGHTS, r.entries.size)
    }
}
