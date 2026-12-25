package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

/** A night is scored against the days before it only, so later nights never change its score. */
class EarlierNightsBaselineTest {

    private val imported = mapOf("2026-09-01" to 55.0, "2026-09-02" to 57.0)
    private val own = mapOf("2026-09-02" to 40.0, "2026-09-03" to 50.0, "2026-09-04" to 20.0)

    @Test fun theDayItselfAndLaterDaysAreLeftOut() {
        val (days, values) = IntelligenceEngine.valuesBefore("2026-09-04", imported, own)
        assertEquals(listOf("2026-09-01", "2026-09-02", "2026-09-03"), days)
        assertEquals(listOf<Double?>(55.0, 57.0, 50.0), values)
    }

    @Test fun aLaterNightDoesNotChangeAnEarlierDaysHistory() {
        val before = IntelligenceEngine.valuesBefore("2026-09-03", imported, own)
        val after = IntelligenceEngine.valuesBefore("2026-09-03", imported, own + ("2026-09-05" to 90.0))
        assertEquals(before, after)
    }
}
