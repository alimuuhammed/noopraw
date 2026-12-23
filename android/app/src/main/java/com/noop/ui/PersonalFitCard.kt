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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.noop.analytics.PersonalFit
import com.noop.ui.icons.Tune
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/** Opt-in calibration of Recovery and Strain to the imported WHOOP history, shown under Data Sources. */
@Composable
internal fun PersonalFitCard(vm: AppViewModel, hasHistory: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf(PersonalFit.saved(context)) }
    var enabled by remember { mutableStateOf(PersonalFit.enabled(context)) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val strainFactor = effortDisplayFactor(UnitPrefs.effortScale(context))

    SourceCard(
        title = "Match my WHOOP (experimental)",
        icon = Icons.Filled.Tune,
        subtitle = "Learns Recovery and workout Strain from your imported WHOOP history, then checks itself " +
            "on your newest entries, which it did not learn from. A score changes only if that lands closer to WHOOP.",
    ) {
        result?.let { r ->
            FitLine(fitSummary("Recovery", r.recovery, scale = 1.0, unit = "days"), r.recovery.accepted)
            FitLine(fitSummary("Workout Strain", r.strain, strainFactor, unit = "workouts"), r.strain.accepted)
        }
        error?.let { Text(it, style = NoopType.footnote, color = Palette.statusCritical) }
        BackupButton(
            label = if (running) "Calibrating…" else "Calibrate from my history",
            icon = Icons.Filled.Tune,
            enabled = hasHistory && !running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            running = true
            error = null
            scope.launch {
                try {
                    result = PersonalFit.calibrate(context, vm.repo)
                    if (enabled) vm.rescoreForPersonalFit()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = "Calibration failed: ${e.message}"
                }
                running = false
            }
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
                        "WHOOP export entries keep their numbers. Daily Strain stays standard.",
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
