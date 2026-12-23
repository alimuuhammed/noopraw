package com.noop.analytics

import android.content.Context
import com.noop.data.DailyMetric
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import com.noop.ui.NoopPrefs
import com.noop.ui.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.whoop_ffi.CalorieFitInfo
import uniffi.whoop_ffi.CalorieWorkoutInfo
import uniffi.whoop_ffi.DayStrainFitInfo
import uniffi.whoop_ffi.RecoveryFitInfo
import uniffi.whoop_ffi.ReferenceDayInfo
import uniffi.whoop_ffi.ReferenceWorkoutInfo
import uniffi.whoop_ffi.StrainFitInfo
import java.time.LocalDate
import java.time.ZoneId

/*
 * PersonalFit.kt — the wearer's opt-in fit of recovery, strain and calories to their imported WHOOP history.
 * whoop-rs fits and scores; this gathers the samples, keeps the result and hands the fits to RustScores.
 */
object PersonalFit {
    private const val KEY_RESULT = "noop.personalFit.result"
    private const val KEY_ENABLED = "noop.personalFit.enabled"
    private const val IMPORTED = "my-whoop"

    /** Days of strap history the daily match reads and a calibrated rescore covers. */
    const val WINDOW_DAYS = 90
    private const val REFERENCE_DAYS = 120
    private const val MIN_WORN_MINUTES = 14 * 60

    /** The fits RustScores scores with; null while switched off or when that score's fit was refused. */
    @Volatile
    var recovery: RecoveryFitInfo? = null
        private set

    @Volatile
    var strain: StrainFitInfo? = null
        private set

    @Volatile
    var dayStrain: DayStrainFitInfo? = null
        private set

    @Volatile
    var calories: CalorieFitInfo? = null
        private set

    /** Held-out mean error against WHOOP, in 0-100 points. */
    data class Holdout(val test: Int, val maeStandard: Double, val maeFitted: Double, val accepted: Boolean)

    data class Outcome(val samples: Int, val needed: Int, val holdout: Holdout?) {
        val accepted: Boolean get() = holdout?.accepted == true
    }

    /** The daily match: days on each side and the typical day's 0-100 strain, three ways. */
    data class DayOutcome(
        val strapDays: Int,
        val exportDays: Int,
        val needed: Int,
        val typicalExport: Double?,
        val typicalStandard: Double?,
        val typicalFitted: Double?,
        val accepted: Boolean,
    )

    data class Result(
        val recovery: Outcome,
        val strain: Outcome,
        val recoveryFit: RecoveryFitInfo?,
        val strainFit: StrainFitInfo?,
        val day: DayOutcome? = null,
        val dayFit: DayStrainFitInfo? = null,
        /** Held-out error in kcal per workout. */
        val calories: Outcome? = null,
        val calorieFit: CalorieFitInfo? = null,
    ) {
        val anyAccepted: Boolean
            get() = recovery.accepted || strain.accepted || day?.accepted == true || calories?.accepted == true
    }

    /** One well-worn strap day: its load and its standard score. */
    private data class StrapDay(val load: Double, val standard: Double)

    fun load(context: Context) = apply(saved(context), enabled(context))

    fun enabled(context: Context): Boolean = NoopPrefs.of(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        NoopPrefs.of(context).edit().putBoolean(KEY_ENABLED, on).apply()
        apply(saved(context), on)
    }

    fun saved(context: Context): Result? =
        NoopPrefs.of(context).getString(KEY_RESULT, null)?.let { runCatching { decode(it) }.getOrNull() }

    /** Fits the scores to the imported history and stores the outcome. */
    suspend fun calibrate(context: Context, repo: WhoopRepository, onDay: (Int) -> Unit = {}): Result {
        val days = repo.days(IMPORTED)
        val workouts = repo.workouts(IMPORTED, 0L, System.currentTimeMillis() / 1000L)
        val result = withContext(Dispatchers.Default) {
            val scores = fit(referenceDays(days), referenceWorkouts(workouts))
            val withCalories = matchCalories(context, scores, days, referenceCalories(workouts))
            matchDays(withCalories, strapDays(context, repo, onDay), referenceStrain(days))
        }
        NoopPrefs.of(context).edit().putString(KEY_RESULT, encode(result)).apply()
        apply(result, enabled(context))
        return result
    }

    private fun apply(result: Result?, on: Boolean) {
        recovery = result?.takeIf { on && it.recovery.accepted }?.recoveryFit
        strain = result?.takeIf { on && it.strain.accepted }?.strainFit
        dayStrain = result?.takeIf { on && it.day?.accepted == true }?.dayFit
        calories = result?.takeIf { on && it.calories?.accepted == true }?.calorieFit
    }

    /** The newest export days that carry WHOOP's day strain. */
    internal fun referenceStrain(days: List<DailyMetric>): List<Double> =
        days.filter { it.strain != null }.sortedBy { it.day }.takeLast(REFERENCE_DAYS).mapNotNull { it.strain }

    private suspend fun strapDays(context: Context, repo: WhoopRepository, onDay: (Int) -> Unit): List<StrapDay> {
        val profile = ProfileStore.from(context)
        val maxHr = profile.hrMaxOverride.takeIf { it > 0 }?.toDouble()
            ?: if (profile.age > 0) StrainScorer.tanakaHRmax(profile.ageYears) else null
        val resting = repo.daysMerged().mapNotNull { d -> d.restingHr?.let { d.day to it.toDouble() } }.toMap()
        val typicalResting = resting.values.sorted().getOrNull(resting.size / 2) ?: StrainScorer.defaultRestingHR
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        return (1..WINDOW_DAYS).mapNotNull { back ->
            onDay(back)
            val date = today.minusDays(back.toLong())
            val start = date.atStartOfDay(zone).toEpochSecond()
            val end = date.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1
            val hr = repo.hrSamplesUnion(start, end)
            if (hr.distinctBy { it.ts / 60 }.size < MIN_WORN_MINUTES) return@mapNotNull null
            val rest = resting[date.toString()] ?: typicalResting
            val load = RustScores.dayStrainLoad(hr, maxHr, rest, profile.sex) ?: return@mapNotNull null
            val standard = RustScores.strain(
                hr, maxHr, rest, StrainScorer.Method.EDWARDS, profile.sex, StrainScorer.strainDenominator,
            ) ?: return@mapNotNull null
            StrapDay(load, standard)
        }
    }

    private fun matchCalories(
        context: Context,
        scores: Result,
        days: List<DailyMetric>,
        workouts: List<CalorieWorkoutInfo>,
    ): Result {
        val profile = ProfileStore.from(context)
        val resting = days.mapNotNull { it.restingHr }.sorted()
        return fitCalories(
            scores, workouts, profile.weightKg, profile.heightCm, profile.age.toDouble(), profile.sex,
            profile.hrMax.toDouble(), resting.getOrNull(resting.size / 2)?.toDouble() ?: StrainScorer.defaultRestingHR,
        )
    }

    internal fun fitCalories(
        scores: Result,
        workouts: List<CalorieWorkoutInfo>,
        weightKg: Double,
        heightCm: Double,
        age: Double,
        sex: String,
        hrMax: Double,
        restingHr: Double,
    ): Result {
        val info = uniffi.whoop_ffi.fitCalories(workouts, weightKg, heightCm, age, sex, hrMax, restingHr)
        val holdout = info.holdout?.let { Holdout(it.test.toInt(), it.maeStandard, it.maeFitted, it.accepted) }
        return scores.copy(
            calories = Outcome(info.workouts.toInt(), info.workoutsNeeded.toInt(), holdout),
            calorieFit = info.fit,
        )
    }

    /** Imported workouts that carry WHOOP's energy and an average heart rate. */
    internal fun referenceCalories(rows: List<WorkoutRow>): List<CalorieWorkoutInfo> = rows.mapNotNull { w ->
        if (w.source != IMPORTED) return@mapNotNull null
        val kcal = w.energyKcal ?: return@mapNotNull null
        val avgHr = w.avgHr ?: return@mapNotNull null
        val seconds = w.durationS ?: (w.endTs - w.startTs).toDouble()
        if (seconds <= 0.0) return@mapNotNull null
        CalorieWorkoutInfo(start = w.startTs, minutes = seconds / 60.0, avgHr = avgHr.toDouble(), kcal = kcal)
    }

    private fun matchDays(scores: Result, strap: List<StrapDay>, export: List<Double>): Result {
        val match = uniffi.whoop_ffi.matchDayStrain(strap.map { it.load }, export)
        return scores.copy(
            day = DayOutcome(
                strapDays = match.strapDays.toInt(),
                exportDays = match.exportDays.toInt(),
                needed = match.daysNeeded.toInt(),
                typicalExport = match.typicalExport,
                typicalStandard = strap.map { it.standard }.sorted().getOrNull(strap.size / 2),
                typicalFitted = match.typicalFitted,
                accepted = match.accepted,
            ),
            dayFit = match.fit,
        )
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
        r.day?.let { d ->
            val day = JSONObject().put("strapDays", d.strapDays).put("exportDays", d.exportDays)
                .put("needed", d.needed).put("accepted", d.accepted)
            d.typicalExport?.let { day.put("export", it) }
            d.typicalStandard?.let { day.put("standard", it) }
            d.typicalFitted?.let { day.put("fitted", it) }
            r.dayFit?.let { day.put("a", it.a).put("b", it.b) }
            json.put("day", day)
        }
        r.calories?.let { json.put("calories", outcome(it)) }
        r.calorieFit?.let { f ->
            json.put("calorieBpm", JSONArray(f.bpm)).put("calorieKcal", JSONArray(f.kcalPerHour))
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
        val calorieBpm = json.optJSONArray("calorieBpm")
        val calorieKcal = json.optJSONArray("calorieKcal")
        fun JSONArray.doubles() = List(length()) { getDouble(it) }
        val day = json.optJSONObject("day")
        fun JSONObject.doubleOrNull(key: String) = if (has(key)) getDouble(key) else null
        return Result(
            day = day?.let { d ->
                DayOutcome(
                    d.getInt("strapDays"), d.getInt("exportDays"), d.getInt("needed"),
                    d.doubleOrNull("export"), d.doubleOrNull("standard"), d.doubleOrNull("fitted"),
                    d.getBoolean("accepted"),
                )
            },
            dayFit = day?.takeIf { it.has("a") }?.let { DayStrainFitInfo(it.getDouble("a"), it.getDouble("b")) },
            calories = json.optJSONObject("calories")?.let(::outcome),
            calorieFit = if (calorieBpm != null && calorieKcal != null) {
                CalorieFitInfo(calorieBpm.doubles(), calorieKcal.doubles())
            } else {
                null
            },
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
