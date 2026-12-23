package com.noop.analytics

import com.noop.data.DailyMetric
import com.noop.data.WorkoutRow
import com.noop.ui.daySummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.ln

/** Imported-shaped rows reach whoop-rs through [PersonalFit], and a fit that tracks them is accepted. */
class PersonalFitTest {

    private fun days() = (0 until 120).map { i ->
        val hrv = 40.0 + (i * 37 % 31)
        val rhr = 52 + (i * 17 % 13)
        DailyMetric(
            deviceId = "my-whoop",
            day = LocalDate.ofEpochDay(20454L + i).toString(),
            efficiency = 0.8,
            restingHr = rhr,
            avgHrv = hrv,
            recovery = (60.0 + 1.8 * (hrv - 55.0) - 2.5 * (rhr - 58.0)).coerceIn(1.0, 99.0),
            strain = 30.0 + (i * 11 % 40),
            skinTempDevC = 33.5 + 0.1 * (i % 5),
            respRateBpm = 15.0,
        )
    }

    private fun workouts() = (0 until 60).map { i ->
        val zones = listOf(i * 7 % 40, i * 13 % 25, i * 5 % 20, i * 3 % 10, i % 5)
        val minutes = 20 + (i * 19 % 70)
        val load = minutes * zones.withIndex().sumOf { (z, pct) -> (z + 1) * pct / 100.0 }
        val start = 1_000_000L + i * 86_400L
        WorkoutRow(
            deviceId = "my-whoop",
            startTs = start,
            endTs = start + minutes * 60L,
            sport = "Running",
            source = "my-whoop",
            durationS = minutes * 60.0,
            maxHr = 150 + (i % 30),
            strain = (22.0 * ln(1.0 + load / 12.0)).coerceAtMost(100.0),
            zonesJSON = zones.withIndex().joinToString(",", "{", "}") { (z, pct) -> "\"zone${z + 1}\":$pct" },
        )
    }

    @Test
    fun importedHistoryIsFittedAndBeatsTheStandardScores() {
        val result = PersonalFit.fit(PersonalFit.referenceDays(days()), PersonalFit.referenceWorkouts(workouts()))

        // The first workout has no time in any zone, so the engine leaves it out.
        assertEquals(59, result.strain.samples)
        assertTrue("recovery: ${result.recovery}", result.recovery.accepted)
        assertTrue("strain: ${result.strain}", result.strain.accepted)
    }

    @Test
    fun workoutsFromOtherSourcesAreNotUsedAsReferences() {
        val manual = workouts().map { it.copy(source = "manual") }

        assertTrue(PersonalFit.referenceWorkouts(manual).isEmpty())
    }

    @Test
    fun theDailyMatchReadsOnlyTheNewestExportDays() {
        val days = (0 until 150).map { i ->
            DailyMetric(deviceId = "my-whoop", day = LocalDate.ofEpochDay(20000L + i).toString(), strain = i / 2.0)
        }

        val reference = PersonalFit.referenceStrain(days.reversed())

        assertEquals(120, reference.size)
        assertEquals(15.0, reference.first(), 0.0)
    }

    @Test
    fun theDailyVerdictSaysWhatATypicalDayReadsThreeWays() {
        val day = PersonalFit.DayOutcome(80, 120, 30, 50.0, 10.0, 40.0, accepted = true)

        assertEquals(
            "Daily Strain: typical day 10.5 on WHOOP, 8.4 calibrated, 2.1 standard (80 days).",
            daySummary(day, 0.21),
        )
    }
}
