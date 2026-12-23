package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stored-row cleanup: the stages a session was saved with, judged by the engine's own rule. */
class IdleDaytimeSleepTest {

    private val noon = 1_796_990_400L // 12:00 UTC
    private val night = 10 * 3_600L // an offset that moves noon to 22:00

    private fun stored(vararg runs: Pair<Int, String>): String {
        var t = noon
        return runs.joinToString(",", "[", "]") { (minutes, stage) ->
            val end = t + minutes * 60L
            val segment = """{"end":$end,"stage":"$stage","start":$t}"""
            t = end
            segment
        }
    }

    private fun idle(json: String, offset: Long = 0L) =
        RustScores.isIdleDaytimeSleep(noon, noon + 6_000L, offset, IntelligenceEngine.storedSegments(json))

    @Test
    fun aStillAfternoonWithHardlyAnySleepIsNamed() {
        val json = stored(40 to "wake", 14 to "light", 46 to "wake")
        assertEquals(3, IntelligenceEngine.storedSegments(json).size)
        assertTrue(idle(json))
        assertFalse("the same span at local night is kept", idle(json, night))
    }

    @Test
    fun aRealNapAndARowWithoutStagesAreKept() {
        assertFalse(idle(stored(20 to "wake", 50 to "light", 30 to "wake")))
        assertTrue(IntelligenceEngine.storedSegments("""{"light":14,"wake":86}""").isEmpty())
        assertFalse(idle("""{"light":14,"wake":86}"""))
        assertFalse(idle("""[{"stage":"light","min":14}]"""))
    }
}
