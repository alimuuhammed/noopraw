package com.noop.analytics

import kotlin.math.max
import kotlin.math.roundToInt

/*
 * SleepBreathing.kt — a night's breathing read from the 5/MG sleep SpO2 percent stream (spo2PctSample)
 * plus HR. Counts oxygen dips of >= 3 points below a running baseline (an ODI-style index per hour),
 * minutes under 90 %, the lowest reading, and how many dips ended in a heart-rate surge (an arousal sign).
 * Wellness screening only, never a diagnosis; the band names mirror the usual 5 / 15 / 30 per-hour cut-offs.
 */
object SleepBreathing {

    const val BUCKET_SEC = 30L
    const val DIP_POINTS = 3
    const val RECOVER_POINTS = 1
    const val BASELINE_BUCKETS = 6
    const val MAX_DIP_SEC = 180L
    const val MIN_COVERAGE_SEC = 2L * 3600L
    const val HR_SURGE_BPM = 6
    const val HR_PRE_SEC = 120L
    const val HR_POST_SEC = 60L
    private const val MIN_PCT = 70
    private const val MAX_PCT = 100

    enum class Band { NORMAL, MILD, MODERATE, SEVERE }

    data class Dip(val startTs: Long, val endTs: Long, val baseline: Int, val nadir: Int, val hrSurge: Boolean)

    data class Night(
        val coverageMin: Int,
        val meanPct: Double,
        val nadirPct: Int,
        val minutesBelow90: Double,
        val dips: List<Dip>,
        val dipsPerHour: Double,
        val hrSurgeDips: Int,
        val band: Band,
        val series: List<Pair<Long, Int>>,
    ) {
        val pctBelow90: Double get() = if (coverageMin > 0) 100.0 * minutesBelow90 / coverageMin else 0.0
    }

    fun band(dipsPerHour: Double): Band = when {
        dipsPerHour >= 30.0 -> Band.SEVERE
        dipsPerHour >= 15.0 -> Band.MODERATE
        dipsPerHour >= 5.0 -> Band.MILD
        else -> Band.NORMAL
    }

    /** 30 s medians of in-range readings inside [onset, wake], ascending. */
    fun buckets(spo2: List<Pair<Long, Int>>, onset: Long, wake: Long): List<Pair<Long, Int>> =
        spo2.asSequence()
            .filter { it.first in onset..wake && it.second in MIN_PCT..MAX_PCT }
            .groupBy { onset + ((it.first - onset) / BUCKET_SEC) * BUCKET_SEC }
            .map { (ts, rows) -> ts to median(rows.map { it.second }) }
            .sortedBy { it.first }

    /** Null when the night holds under [MIN_COVERAGE_SEC] of readings: too little to call a pattern. */
    fun analyze(
        spo2: List<Pair<Long, Int>>,
        hr: List<Pair<Long, Int>>,
        onset: Long,
        wake: Long,
    ): Night? {
        if (wake <= onset) return null
        val series = buckets(spo2, onset, wake)
        val coverageSec = series.size * BUCKET_SEC
        if (coverageSec < MIN_COVERAGE_SEC) return null

        val dips = findDips(series).map { d -> d.copy(hrSurge = hrSurge(hr, d.startTs, d.endTs)) }
        val hours = coverageSec / 3600.0
        val perHour = dips.size / hours
        return Night(
            coverageMin = (coverageSec / 60L).toInt(),
            meanPct = series.map { it.second }.average(),
            nadirPct = series.minOf { it.second },
            minutesBelow90 = series.count { it.second < 90 } * BUCKET_SEC / 60.0,
            dips = dips,
            dipsPerHour = perHour,
            hrSurgeDips = dips.count { it.hrSurge },
            band = band(perHour),
            series = series,
        )
    }

    /**
     * A dip opens when a bucket sits [DIP_POINTS] or more under the median of the previous
     * [BASELINE_BUCKETS] non-dip buckets, and closes once a bucket is back within [RECOVER_POINTS] of that
     * baseline, a gap breaks the trace, or [MAX_DIP_SEC] passes. The baseline is frozen while a dip is open.
     */
    fun findDips(series: List<Pair<Long, Int>>): List<Dip> {
        val out = ArrayList<Dip>()
        val history = ArrayDeque<Int>()
        var open: Dip? = null
        var lastTs: Long? = null
        for ((ts, pct) in series) {
            val gap = lastTs != null && ts - lastTs > 3 * BUCKET_SEC
            lastTs = ts
            if (gap) {
                open?.let { out.add(it) }
                open = null
                history.clear()
            }
            val cur = open
            if (cur != null) {
                val recovered = pct >= cur.baseline - RECOVER_POINTS
                if (recovered || ts - cur.startTs >= MAX_DIP_SEC) {
                    out.add(cur)
                    open = null
                } else {
                    open = cur.copy(endTs = ts + BUCKET_SEC, nadir = minOf(cur.nadir, pct))
                    continue
                }
            }
            if (history.size >= BASELINE_BUCKETS) {
                val base = median(history.toList())
                if (pct <= base - DIP_POINTS) {
                    open = Dip(ts, ts + BUCKET_SEC, base, pct, hrSurge = false)
                    continue
                }
            }
            history.addLast(pct)
            if (history.size > BASELINE_BUCKETS) history.removeFirst()
        }
        open?.let { out.add(it) }
        return out
    }

    /** The peak HR from dip start to [HR_POST_SEC] after it ends, against the median of the prior [HR_PRE_SEC]. */
    fun hrSurge(hr: List<Pair<Long, Int>>, start: Long, end: Long): Boolean {
        val pre = hr.filter { it.first in (start - HR_PRE_SEC) until start && it.second > 0 }.map { it.second }
        val post = hr.filter { it.first in start..(end + HR_POST_SEC) && it.second > 0 }.map { it.second }
        if (pre.size < 3 || post.isEmpty()) return false
        return post.max() - median(pre) >= HR_SURGE_BPM
    }

    /** Average dips/hour across nights that had enough readings; null when none did. */
    fun weeklyDipsPerHour(nights: List<Night?>): Double? {
        val ok = nights.filterNotNull()
        if (ok.isEmpty()) return null
        val hours = ok.sumOf { it.coverageMin } / 60.0
        return if (hours > 0) ok.sumOf { it.dips.size } / hours else null
    }

    internal fun median(values: List<Int>): Int {
        if (values.isEmpty()) return 0
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else ((s[n / 2 - 1] + s[n / 2]) / 2.0).roundToInt()
    }

    /** Whole-number display of dips/hour with one decimal under 10. */
    fun formatPerHour(v: Double): String =
        if (v < 10.0) String.format(java.util.Locale.US, "%.1f", max(v, 0.0)) else v.roundToInt().toString()
}
