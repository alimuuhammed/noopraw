package com.noop.analytics

/*
 * PersonalCalories.kt — energy from HR with a curve fitted to this wearer's own WHOOP history:
 * 320 workouts (kcal/h by average HR above resting) plus 356 daily totals at 111 kg. Light movement
 * bills close to resting, hard effort climbs steeply. Scaled by profile weight against the 111 kg fit.
 * Replaces the Keytel day and bout estimates, which bill light movement at several times BMR.
 */
object PersonalCalories {

    const val REF_WEIGHT_KG = 111.0
    const val DEFAULT_RESTING_HR = 60.0
    const val GAP_CAP_S = 300.0

    /** (bpm above resting HR, kcal per hour at [REF_WEIGHT_KG]); linear between, extrapolated past the end. */
    val CURVE: List<Pair<Double, Double>> = listOf(
        0.0 to 85.0,
        24.0 to 99.0,
        34.0 to 130.0,
        44.0 to 206.0,
        54.0 to 325.0,
        64.0 to 487.0,
        74.0 to 612.0,
        84.0 to 728.0,
    )

    fun kcalPerHour(bpm: Double, restingHr: Double, weightKg: Double): Double {
        val d = (bpm - restingHr).coerceAtLeast(0.0)
        val base = interpolate(d)
        val w = if (weightKg > 0) weightKg else REF_WEIGHT_KG
        return base * (w / REF_WEIGHT_KG)
    }

    private fun interpolate(d: Double): Double {
        val c = CURVE
        if (d <= c.first().first) return c.first().second
        for (i in 1 until c.size) {
            val (x1, y1) = c[i]
            if (d <= x1) {
                val (x0, y0) = c[i - 1]
                return y0 + (y1 - y0) * (d - x0) / (x1 - x0)
            }
        }
        val (xa, ya) = c[c.size - 2]
        val (xb, yb) = c.last()
        return yb + (yb - ya) / (xb - xa) * (d - xb)
    }

    data class Result(val totalKcal: Double, val restingKcal: Double) {
        val activeKcal: Double get() = (totalKcal - restingKcal).coerceAtLeast(0.0)
    }

    /** Bills each sample until the next one, gaps capped at [GAP_CAP_S]; samples are (ts seconds, bpm). */
    fun bill(samples: List<Pair<Long, Int>>, restingHr: Double?, weightKg: Double): Result {
        if (samples.isEmpty()) return Result(0.0, 0.0)
        val rhr = restingHr ?: DEFAULT_RESTING_HR
        val sorted = samples.sortedBy { it.first }
        val restRate = kcalPerHour(rhr, rhr, weightKg) / 3600.0
        var total = 0.0
        var secs = 0.0
        for (i in sorted.indices) {
            val (ts, bpm) = sorted[i]
            val dur = sorted.getOrNull(i + 1)?.let { (it.first - ts).toDouble().coerceIn(1.0, GAP_CAP_S) } ?: 1.0
            if (bpm <= 0) continue
            total += kcalPerHour(bpm.toDouble(), rhr, weightKg) / 3600.0 * dur
            secs += dur
        }
        return Result(total, restRate * secs)
    }
}
