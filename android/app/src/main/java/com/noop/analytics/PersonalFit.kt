package com.noop.analytics

import android.content.Context
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.ui.NoopPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.whoop_ffi.RecoveryFitInfo
import uniffi.whoop_ffi.ReferenceDayInfo
import uniffi.whoop_ffi.ReferenceWorkoutInfo
import uniffi.whoop_ffi.StrainFitInfo
import java.time.LocalDate

/*
 * PersonalFit.kt — the wearer's opt-in fit of recovery and strain to their imported WHOOP history.
 * whoop-rs fits and scores; this gathers the samples, keeps the result and hands the fits to RustScores.
 */
object PersonalFit {
    private const val KEY_RESULT = "noop.personalFit.result"
    private const val KEY_ENABLED = "noop.personalFit.enabled"
    private const val IMPORTED = "my-whoop"

    /** The fits RustScores scores with; null while switched off or when that score's fit was refused. */
    @Volatile
    var recovery: RecoveryFitInfo? = null
        private set

    @Volatile
    var strain: StrainFitInfo? = null
        private set

    /** Held-out mean error against WHOOP, in 0-100 points. */
    data class Holdout(val test: Int, val maeStandard: Double, val maeFitted: Double, val accepted: Boolean)

    data class Outcome(val samples: Int, val needed: Int, val holdout: Holdout?) {
        val accepted: Boolean get() = holdout?.accepted == true
    }

    data class Result(
        val recovery: Outcome,
        val strain: Outcome,
        val recoveryFit: RecoveryFitInfo?,
        val strainFit: StrainFitInfo?,
    ) {
        val anyAccepted: Boolean get() = recovery.accepted || strain.accepted
    }

    fun load(context: Context) = apply(saved(context), enabled(context))

    fun enabled(context: Context): Boolean = NoopPrefs.of(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        NoopPrefs.of(context).edit().putBoolean(KEY_ENABLED, on).apply()
        apply(saved(context), on)
    }

    fun saved(context: Context): Result? =
        NoopPrefs.of(context).getString(KEY_RESULT, null)?.let { runCatching { decode(it) }.getOrNull() }

    /** Fits both scores to the imported history and stores the outcome. */
    suspend fun calibrate(context: Context, repo: WhoopRepository): Result {
        val days = repo.days(IMPORTED)
        val workouts = repo.workouts(IMPORTED, 0L, System.currentTimeMillis() / 1000L)
        val result = withContext(Dispatchers.Default) { fit(referenceDays(days), referenceWorkouts(workouts)) }
        NoopPrefs.of(context).edit().putString(KEY_RESULT, encode(result)).apply()
        apply(result, enabled(context))
        return result
    }

    private fun apply(result: Result?, on: Boolean) {
        recovery = result?.takeIf { on && it.recovery.accepted }?.recoveryFit
        strain = result?.takeIf { on && it.strain.accepted }?.strainFit
    }

    internal fun fit(days: List<ReferenceDayInfo>, workouts: List<ReferenceWorkoutInfo>): Result {
        val info = uniffi.whoop_ffi.fitPersonal(days, workouts)
        fun holdout(h: uniffi.whoop_ffi.HoldoutInfo?) =
            h?.let { Holdout(it.test.toInt(), it.maeStandard, it.maeFitted, it.accepted) }
        return Result(
            recovery = Outcome(info.recoveryDays.toInt(), info.recoveryDaysNeeded.toInt(), holdout(info.recoveryHoldout)),
            strain = Outcome(info.strainWorkouts.toInt(), info.strainWorkoutsNeeded.toInt(), holdout(info.strainHoldout)),
            recoveryFit = info.recoveryFit,
            strainFit = info.strainFit,
        )
    }

    /** Imported rows carry WHOOP's own scores, and the absolute skin temperature in `skinTempDevC`. */
    internal fun referenceDays(days: List<DailyMetric>): List<ReferenceDayInfo> = days.mapNotNull { d ->
        val day = runCatching { LocalDate.parse(d.day).toEpochDay() }.getOrNull() ?: return@mapNotNull null
        ReferenceDayInfo(
            day = day,
            hrv = d.avgHrv,
            rhr = d.restingHr?.toDouble(),
            resp = d.respRateBpm,
            sleepPerf = RestScorer.restFromDaily(d)?.let { it / 100.0 } ?: d.efficiency,
            skinTempC = d.skinTempDevC,
            strain = d.strain,
            recovery = d.recovery,
        )
    }

    /** Imported workouts that carry a strain and their percent of time in each zone. */
    internal fun referenceWorkouts(rows: List<WorkoutRow>): List<ReferenceWorkoutInfo> = rows.mapNotNull { w ->
        if (w.source != IMPORTED) return@mapNotNull null
        val strain = w.strain ?: return@mapNotNull null
        val zones = w.zonesJSON?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@mapNotNull null
        val seconds = w.durationS ?: (w.endTs - w.startTs).toDouble()
        if (seconds <= 0.0) return@mapNotNull null
        ReferenceWorkoutInfo(
            start = w.startTs,
            minutes = seconds / 60.0,
            zone1Pct = zones.optDouble("zone1", 0.0),
            zone2Pct = zones.optDouble("zone2", 0.0),
            zone3Pct = zones.optDouble("zone3", 0.0),
            zone4Pct = zones.optDouble("zone4", 0.0),
            zone5Pct = zones.optDouble("zone5", 0.0),
            strain = strain,
            maxHr = w.maxHr?.toDouble(),
        )
    }

    private fun encode(r: Result): String {
        fun outcome(o: Outcome) = JSONObject().put("samples", o.samples).put("needed", o.needed).apply {
            o.holdout?.let {
                put("test", it.test).put("standard", it.maeStandard).put("fitted", it.maeFitted)
                put("accepted", it.accepted)
            }
        }
        val json = JSONObject().put("recovery", outcome(r.recovery)).put("strain", outcome(r.strain))
        r.recoveryFit?.let { json.put("coefficients", JSONArray(it.coefficients)) }
        r.strainFit?.let { f ->
            json.put("a", f.a).put("b", f.b)
            f.maxHr?.let { json.put("maxHr", it) }
        }
        return json.toString()
    }

    private fun decode(text: String): Result {
        val json = JSONObject(text)
        fun outcome(o: JSONObject) = Outcome(
            samples = o.getInt("samples"),
            needed = o.getInt("needed"),
            holdout = if (o.has("accepted")) {
                Holdout(o.getInt("test"), o.getDouble("standard"), o.getDouble("fitted"), o.getBoolean("accepted"))
            } else {
                null
            },
        )
        val coefficients = json.optJSONArray("coefficients")
        return Result(
            recovery = outcome(json.getJSONObject("recovery")),
            strain = outcome(json.getJSONObject("strain")),
            recoveryFit = coefficients?.let { a -> RecoveryFitInfo(List(a.length()) { a.getDouble(it) }) },
            strainFit = if (json.has("a")) {
                StrainFitInfo(json.getDouble("a"), json.getDouble("b"), if (json.has("maxHr")) json.getDouble("maxHr") else null)
            } else {
                null
            },
        )
    }
}
