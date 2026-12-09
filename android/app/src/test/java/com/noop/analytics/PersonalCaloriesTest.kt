package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalCaloriesTest {

    @Test fun `resting heart rate bills the resting rate`() {
        assertEquals(85.0, PersonalCalories.kcalPerHour(60.0, 60.0, 111.0), 1e-9)
        assertEquals(85.0, PersonalCalories.kcalPerHour(50.0, 60.0, 111.0), 1e-9)
    }

    @Test fun `light movement stays close to resting and hard effort climbs`() {
        val light = PersonalCalories.kcalPerHour(90.0, 61.0, 111.0)
        val hard = PersonalCalories.kcalPerHour(135.0, 61.0, 111.0)
        assertTrue(light in 100.0..140.0)
        assertEquals(612.0, hard, 1e-9)
    }

    @Test fun `weight scales the curve`() {
        assertEquals(85.0 * 100.0 / 111.0, PersonalCalories.kcalPerHour(60.0, 60.0, 100.0), 1e-9)
    }

    @Test fun `extrapolates past the top of the curve`() {
        assertEquals(728.0 + 11.6 * 10, PersonalCalories.kcalPerHour(155.0, 61.0, 111.0), 1e-6)
    }

    @Test fun `a resting hour bills about 85 kcal with nothing active`() {
        val hour = (0 until 3600 step 5).map { it.toLong() to 60 }
        val r = PersonalCalories.bill(hour, 60.0, 111.0)
        assertEquals(85.0, r.totalKcal, 0.1)
        assertEquals(0.0, r.activeKcal, 0.1)
    }

    @Test fun `gaps are capped`() {
        val r = PersonalCalories.bill(listOf(0L to 60, 36_000L to 60), 60.0, 111.0)
        assertEquals(85.0 / 3600.0 * 301.0, r.totalKcal, 1e-6)
    }
}
