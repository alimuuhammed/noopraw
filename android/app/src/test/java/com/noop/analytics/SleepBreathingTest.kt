package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepBreathingTest {

    private val onset = 1_000_000L
    private val wake = onset + 6 * 3600L

    /** 10 s readings at 96 %, with a 60 s drop to 91 % every 6 minutes after the first hour. */
    private fun night(dipPct: Int = 91): Pair<List<Pair<Long, Int>>, List<Pair<Long, Int>>> {
        val spo2 = ArrayList<Pair<Long, Int>>()
        val hr = ArrayList<Pair<Long, Int>>()
        var t = onset
        while (t < wake) {
            val inDip = t - onset > 3600 && ((t - onset) / 60) % 6 == 3L
            spo2.add(t to if (inDip) dipPct else 96)
            hr.add(t to if (inDip) 70 else 58)
            t += 10
        }
        return spo2 to hr
    }

    @Test fun `repeated dips are counted per hour with heart-rate surges`() {
        val (spo2, hr) = night()
        val n = SleepBreathing.analyze(spo2, hr, onset, wake)!!
        assertEquals(50, n.dips.size)
        assertEquals(50, n.hrSurgeDips)
        assertEquals(SleepBreathing.Band.MILD, n.band)
        assertEquals(91, n.nadirPct)
        assertEquals(0.0, n.minutesBelow90, 0.0)
    }

    @Test fun `a flat night has no dips`() {
        val (spo2, hr) = night()
        val n = SleepBreathing.analyze(spo2.map { it.first to 95 }, hr, onset, wake)!!
        assertEquals(0, n.dips.size)
        assertEquals(SleepBreathing.Band.NORMAL, n.band)
    }

    @Test fun `a two point wobble is not a dip`() {
        val (spo2, hr) = night(dipPct = 94)
        assertEquals(0, SleepBreathing.analyze(spo2, hr, onset, wake)!!.dips.size)
    }

    @Test fun `time under 90 is measured`() {
        val (spo2, hr) = night(dipPct = 88)
        val n = SleepBreathing.analyze(spo2, hr, onset, wake)!!
        assertTrue(n.minutesBelow90 >= 50.0)
    }

    @Test fun `too few readings gives no verdict`() {
        val (spo2, hr) = night()
        assertNull(SleepBreathing.analyze(spo2.take(100), hr, onset, wake))
    }

    @Test fun `implausible readings are dropped`() {
        val rows = listOf(onset to 40, onset + 10 to 120, onset + 20 to 95)
        assertEquals(listOf(onset to 95), SleepBreathing.buckets(rows, onset, wake))
    }

    @Test fun `bands follow the 5 15 30 cut-offs`() {
        assertEquals(SleepBreathing.Band.NORMAL, SleepBreathing.band(4.9))
        assertEquals(SleepBreathing.Band.MILD, SleepBreathing.band(5.0))
        assertEquals(SleepBreathing.Band.MODERATE, SleepBreathing.band(15.0))
        assertEquals(SleepBreathing.Band.SEVERE, SleepBreathing.band(30.0))
    }
}
