package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StrengthLogTest {

    private val bench = StrengthEntry("Bench press", 4, 10, 60.0)
    private val squat = StrengthEntry("Squat", 3, 8, 82.5)

    @Test fun `entries round-trip through the stored text`() {
        assertEquals(listOf(bench, squat), StrengthLog.decode(StrengthLog.encode(listOf(bench, squat))))
    }

    @Test fun `malformed lines are skipped`() {
        assertEquals(listOf(bench), StrengthLog.decode(StrengthLog.encode(listOf(bench)) + "\nbad\tline"))
        assertEquals(emptyList<StrengthEntry>(), StrengthLog.decode(null))
    }

    @Test fun `volume is sets times reps times kg`() {
        assertEquals(2400.0 + 1980.0, StrengthLog.totalVolume(listOf(bench, squat)), 1e-9)
    }

    @Test fun `last best reads the most recent earlier workout only`() {
        val history = mapOf(
            100L to listOf(bench.copy(kg = 55.0)),
            200L to listOf(bench, bench.copy(kg = 62.5, reps = 6)),
            300L to listOf(bench.copy(kg = 70.0)),
        )
        assertEquals(62.5, StrengthLog.lastBest(history, "bench PRESS", 300L)!!.kg, 0.0)
        assertNull(StrengthLog.lastBest(history, "Deadlift", 300L))
        assertNull(StrengthLog.lastBest(history, "Bench press", 100L))
    }
}
