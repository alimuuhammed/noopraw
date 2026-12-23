package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.analytics.PersonalFit
import com.noop.ui.icons.Tune
import java.util.Locale

/** Opt-in calibration of Recovery and Strain to the imported WHOOP history, shown under Data Sources. */
@Composable
internal fun PersonalFitCard(vm: AppViewModel, hasHistory: Boolean) {
    val context = LocalContext.current
    val calibration by vm.personalFitRun.collectAsStateWithLifecycle()
    val saved = remember(calibration.result) { PersonalFit.saved(context) }
    val result = calibration.result ?: saved
    var enabled by remember { mutableStateOf(PersonalFit.enabled(context)) }
    val strainFactor = effortDisplayFactor(UnitPrefs.effortScale(context))

    SourceCard(
        title = "Match my WHOOP (experimental)",
        icon = Icons.Filled.Tune,
        subtitle = "Learns Recovery, Strain and Calories from your imported WHOOP history. Recovery and workouts " +
            "are checked on your newest entries. Daily Strain spreads your days like your WHOOP days, so it " +
            "cannot be checked day by day.",
    ) {
        result?.let { r ->
            FitLine(fitSummary("Recovery", r.recovery, scale = 1.0, unit = "days"), r.recovery.accepted)
            FitLine(fitSummary("Workout Strain", r.strain, strainFactor, unit = "workouts"), r.strain.accepted)
            r.day?.let { FitLine(daySummary(it, strainFactor), it.accepted) }
            r.calories?.let { FitLine(calorieSummary(it), it.accepted) }
        }
        calibration.error?.let { Text(it, style = NoopType.footnote, color = Palette.statusCritical) }
        BackupButton(
            label = when {
                !calibration.running -> "Calibrate from my history"
                calibration.daysRead == 0 -> "Calibrating…"
                else -> "Calibrating… day ${calibration.daysRead} of ${PersonalFit.WINDOW_DAYS}"
            },
            icon = Icons.Filled.Tune,
            enabled = hasHistory && !calibration.running,
            modifier = Modifier.fillMaxWidth(),
        ) { vm.calibratePersonalFit() }
        if (calibration.running) {
            Text(
                "This takes a few minutes. You can leave this screen.",
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
        if (!hasHistory) {
            Text("Import your WHOOP export above first.", style = NoopType.footnote, color = Palette.textTertiary)
        }
        if (enabled || result?.anyAccepted == true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Metrics.space16),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Use my calibration", style = NoopType.subhead, color = Palette.textPrimary)
                    Text(
                        "WHOOP export entries keep their numbers.",
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        enabled = on
                        vm.setPersonalFit(on)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Palette.surfaceBase,
                        checkedTrackColor = Palette.accent,
                        uncheckedThumbColor = Palette.textSecondary,
                        uncheckedTrackColor = Palette.surfaceInset,
                        uncheckedBorderColor = Palette.hairline,
                    ),
                    modifier = Modifier.semantics { contentDescription = "Use my WHOOP calibration" },
                )
            }
        }
    }
}

@Composable
private fun FitLine(text: String, accepted: Boolean) {
    Text(text, style = NoopType.subhead, color = if (accepted) Palette.textPrimary else Palette.textSecondary)
}

/** One score's verdict; `scale` turns the 0-100 error into the axis the reader knows. */
internal fun fitSummary(name: String, outcome: PersonalFit.Outcome, scale: Double, unit: String): String {
    val held = outcome.holdout
        ?: return "$name: needs ${outcome.needed} $unit with WHOOP scores, found ${outcome.samples}."
    val standard = String.format(Locale.US, "%.1f", held.maeStandard * scale)
    val fitted = String.format(Locale.US, "%.1f", held.maeFitted * scale)
    val verdict = if (held.accepted) "closer" else "standard kept"
    return "$name: $verdict. Average miss $standard standard, $fitted calibrated (newest ${held.test} $unit)."
}

/** The calorie verdict, in kcal per workout. */
internal fun calorieSummary(outcome: PersonalFit.Outcome): String {
    val held = outcome.holdout
        ?: return "Workout Calories: needs ${outcome.needed} workouts with WHOOP calories, found ${outcome.samples}."
    val standard = String.format(Locale.US, "%.0f", held.maeStandard)
    val fitted = String.format(Locale.US, "%.0f", held.maeFitted)
    val verdict = if (held.accepted) "closer" else "standard kept"
    return "Workout Calories: $verdict. Average miss $standard kcal standard, $fitted calibrated " +
        "(newest ${held.test} workouts)."
}

/** The daily match's verdict: what a typical day reads on WHOOP, calibrated and standard. */
internal fun daySummary(day: PersonalFit.DayOutcome, scale: Double): String {
    fun show(v: Double) = String.format(Locale.US, "%.1f", v * scale)
    val export = day.typicalExport
    val fitted = day.typicalFitted
    val standard = day.typicalStandard
    if (export == null || fitted == null || standard == null) {
        return "Daily Strain: needs ${day.needed} well-worn days and WHOOP days, " +
            "found ${day.strapDays} and ${day.exportDays}."
    }
    if (!day.accepted) return "Daily Strain: standard kept. Your strap days do not spread like your WHOOP days."
    return "Daily Strain: typical day ${show(export)} on WHOOP, ${show(fitted)} calibrated, " +
        "${show(standard)} standard (${day.strapDays} days)."
}
