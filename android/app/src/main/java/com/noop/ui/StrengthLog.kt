package com.noop.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import com.noop.data.WorkoutRow
import java.util.Locale

/** One logged lift: [sets] x [reps] at [kg]. */
data class StrengthEntry(val exercise: String, val sets: Int, val reps: Int, val kg: Double) {
    val volumeKg: Double get() = sets * reps * kg
}

/**
 * Per-workout strength log kept in its own SharedPreferences file, keyed by the workout's deviceId and
 * startTs, so no Room table changes. One entry per line, tab-separated: exercise, sets, reps, kg.
 */
object StrengthLog {
    private const val FILE = "noop.strengthLog"

    fun key(row: WorkoutRow): String = "${row.deviceId}|${row.startTs}"

    fun encode(entries: List<StrengthEntry>): String = entries.joinToString("\n") {
        listOf(it.exercise.replace('\t', ' ').replace('\n', ' '), it.sets, it.reps, it.kg).joinToString("\t")
    }

    fun decode(text: String?): List<StrengthEntry> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size != 4) return@mapNotNull null
        val sets = p[1].toIntOrNull() ?: return@mapNotNull null
        val reps = p[2].toIntOrNull() ?: return@mapNotNull null
        val kg = p[3].toDoubleOrNull() ?: return@mapNotNull null
        StrengthEntry(p[0], sets, reps, kg)
    }

    fun totalVolume(entries: List<StrengthEntry>): Double = entries.sumOf { it.volumeKg }

    /** The heaviest prior entry for [exercise] across [byStart] (workout startTs -> entries) before [beforeTs]. */
    fun lastBest(byStart: Map<Long, List<StrengthEntry>>, exercise: String, beforeTs: Long): StrengthEntry? =
        byStart.entries.filter { it.key < beforeTs }.sortedByDescending { it.key }
            .firstNotNullOfOrNull { (_, list) ->
                list.filter { it.exercise.equals(exercise.trim(), ignoreCase = true) }.maxByOrNull { it.kg }
            }

    fun load(context: Context, row: WorkoutRow): List<StrengthEntry> =
        decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(key(row), null))

    fun save(context: Context, row: WorkoutRow, entries: List<StrengthEntry>) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        if (entries.isEmpty()) prefs.remove(key(row)) else prefs.putString(key(row), encode(entries))
        prefs.apply()
    }

    /** Every logged workout as startTs -> entries. */
    fun all(context: Context): Map<Long, List<StrengthEntry>> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.mapNotNull { (k, v) ->
            val ts = k.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
            ts to decode(v as? String)
        }.toMap()

    fun format(e: StrengthEntry): String =
        "${e.exercise} · ${e.sets}×${e.reps} × ${fmtKg(e.kg)} kg"

    fun fmtKg(kg: Double): String =
        if (kg % 1.0 == 0.0) kg.toLong().toString() else String.format(Locale.US, "%.1f", kg)
}

/** Add / remove lifts for one workout; shows each exercise's previous best and the session volume. */
@Composable
internal fun StrengthLogDialog(row: WorkoutRow, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(StrengthLog.load(context, row)) }
    val history = remember { StrengthLog.all(context) }
    var exercise by remember { mutableStateOf("") }
    var sets by remember { mutableStateOf("3") }
    var reps by remember { mutableStateOf("10") }
    var kg by remember { mutableStateOf("") }
    val previous = exercise.takeIf { it.isNotBlank() }?.let { StrengthLog.lastBest(history, it, row.startTs) }
    val known = remember(history) {
        history.values.flatten().map { it.exercise }.distinctBy { it.lowercase() }.sorted()
    }
    val candidate = run {
        val s = sets.trim().toIntOrNull()
        val r = reps.trim().toIntOrNull()
        val w = kg.trim().replace(',', '.').toDoubleOrNull() ?: 0.0
        if (exercise.isBlank() || s == null || r == null || s !in 1..50 || r !in 1..500 || w < 0 || w > 1000) null
        else StrengthEntry(exercise.trim(), s, r, w)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceOverlay,
        title = { Text("Strength log", style = NoopType.title2, color = Palette.textPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Metrics.space10),
            ) {
                if (entries.isEmpty()) {
                    Text("No lifts logged yet.", style = NoopType.footnote, color = Palette.textTertiary)
                } else {
                    entries.forEachIndexed { i, e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                StrengthLog.format(e),
                                style = NoopType.subhead,
                                color = Palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                entries = entries.filterIndexed { j, _ -> j != i }
                                StrengthLog.save(context, row, entries)
                            }) { Text("Remove", style = NoopType.footnote, color = Palette.statusCritical) }
                        }
                    }
                    Text(
                        "Total volume: ${StrengthLog.fmtKg(StrengthLog.totalVolume(entries))} kg",
                        style = NoopType.footnote,
                        color = Palette.textSecondary,
                    )
                }
                CardHairline()
                OutlinedTextField(
                    value = exercise, onValueChange = { exercise = it },
                    label = { Text("Exercise") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                val suggestions = known.filter { exercise.isNotBlank() && it.contains(exercise.trim(), true) && !it.equals(exercise.trim(), true) }.take(3)
                suggestions.forEach { name ->
                    Text(
                        name,
                        style = NoopType.footnote,
                        color = Palette.accent,
                        modifier = Modifier.clickable { exercise = name },
                    )
                }
                previous?.let {
                    Text(
                        "Last time: ${it.sets}×${it.reps} × ${StrengthLog.fmtKg(it.kg)} kg",
                        style = NoopType.footnote,
                        color = Palette.statusPositive,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    OutlinedTextField(
                        value = sets, onValueChange = { sets = it }, label = { Text("Sets") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = reps, onValueChange = { reps = it }, label = { Text("Reps") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = kg, onValueChange = { kg = it }, label = { Text("kg") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                }
                TextButton(
                    onClick = {
                        candidate?.let {
                            entries = entries + it
                            StrengthLog.save(context, row, entries)
                            kg = ""
                        }
                    },
                    enabled = candidate != null,
                ) {
                    Text(
                        "Add lift",
                        style = NoopType.body,
                        color = if (candidate != null) Palette.accent else Palette.textTertiary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", style = NoopType.body, color = Palette.accent) }
        },
    )
}
