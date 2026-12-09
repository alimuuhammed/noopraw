package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.noop.analytics.SleepBreathing
import java.util.Locale
import kotlin.math.roundToInt

/** SpO2 axis floor and ceiling for the night trace; readings outside are clamped to the edge. */
private const val BREATH_AXIS_LO = 80f
private const val BREATH_AXIS_HI = 100f

internal fun breathingBandColor(band: SleepBreathing.Band): Color = when (band) {
    SleepBreathing.Band.NORMAL -> Palette.statusPositive
    SleepBreathing.Band.MILD -> Palette.metricAmber
    SleepBreathing.Band.MODERATE -> Palette.statusWarning
    SleepBreathing.Band.SEVERE -> Palette.statusCritical
}

internal fun breathingBandLabel(band: SleepBreathing.Band): String = when (band) {
    SleepBreathing.Band.NORMAL -> "طبيعي"
    SleepBreathing.Band.MILD -> "نزلات خفيفة"
    SleepBreathing.Band.MODERATE -> "نزلات متوسطة"
    SleepBreathing.Band.SEVERE -> "نزلات كثيرة"
}

internal fun breathingAdvice(band: SleepBreathing.Band, weekPerHour: Double?): String {
    val week = weekPerHour?.let { " معدل آخر 7 ليالي: ${SleepBreathing.formatPerHour(it)} بالساعة." } ?: ""
    val body = when (band) {
        SleepBreathing.Band.NORMAL ->
            "الأكسجين ثابت بالليل وما بيه نزلات متكررة."
        SleepBreathing.Band.MILD ->
            "أكو نزلات أكسجين متكررة بشكل خفيف. إذا تشخر وتگعد تعبان، تابعها كم ليلة."
        SleepBreathing.Band.MODERATE ->
            "نزلات الأكسجين متكررة. هذا النمط يشبه انقطاع النفس بالنوم، يستاهل تراجع دكتور وتسوي دراسة نوم."
        SleepBreathing.Band.SEVERE ->
            "نزلات الأكسجين كثيرة جداً. راجع دكتور واطلب دراسة نوم بأقرب وقت."
    }
    return body + week + " هذا مؤشر من السوار، مو تشخيص طبي."
}

/**
 * The Sleep tab's breathing card: the night's SpO2 trace with each counted dip marked, dips per hour,
 * lowest reading, minutes under 90 % and dips that ended in an HR surge. [night] null shows why.
 */
@Composable
fun SleepBreathingCard(
    night: SleepBreathing.Night?,
    weekPerHour: Double?,
) {
    if (night == null) {
        NoopCard(tint = Palette.restColor) {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Text("التنفس أثناء النوم", style = NoopType.headline, color = Palette.textPrimary)
                Text(
                    "ماكو قراءات أكسجين كافية لهاي الليلة (نحتاج ساعتين على الأقل). " +
                        "القراءات تجي من سوار 5.0 أو MG لمن يكون مربوط على NOOP طول الليل ويتزامن الصبح.",
                    style = NoopType.subhead,
                    color = Palette.textTertiary,
                )
                weekPerHour?.let {
                    Text(
                        "معدل آخر 7 ليالي: ${SleepBreathing.formatPerHour(it)} نزلة بالساعة.",
                        style = NoopType.footnote,
                        color = Palette.textSecondary,
                    )
                }
            }
        }
        return
    }
    val bandColor = breathingBandColor(night.band)
    ChartCard(
        title = "التنفس أثناء النوم",
        subtitle = "${breathingBandLabel(night.band)} · نزلات الأكسجين 3% أو أكثر",
        trailing = "${SleepBreathing.formatPerHour(night.dipsPerHour)}/ساعة",
        tint = bandColor,
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                ChartCardFooter(
                    listOf(
                        "المعدل" to String.format(Locale.US, "%.1f%%", night.meanPct),
                        "أوطأ" to "${night.nadirPct}%",
                        "تحت 90%" to "${night.minutesBelow90.roundToInt()} د",
                        "نبض يصعد" to "${night.hrSurgeDips}/${night.dips.size}",
                    ),
                )
                CardHairline()
                Text(
                    breathingAdvice(night.band, weekPerHour),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
            }
        },
    ) {
        BreathingTrace(night, bandColor)
    }
}

@Composable
private fun BreathingTrace(night: SleepBreathing.Night, dipColor: Color) {
    val series = night.series
    if (series.size < 2) return
    val lineColor = Palette.metricCyan
    val guideColor = Palette.hairlineStrong
    val t0 = series.first().first
    val span = (series.last().first - t0).coerceAtLeast(1L).toFloat()
    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
        fun x(ts: Long) = ((ts - t0) / span) * size.width
        fun y(pct: Float) =
            size.height * (1f - (pct.coerceIn(BREATH_AXIS_LO, BREATH_AXIS_HI) - BREATH_AXIS_LO) / (BREATH_AXIS_HI - BREATH_AXIS_LO))

        val y90 = y(90f)
        drawLine(
            guideColor, Offset(0f, y90), Offset(size.width, y90),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
        )
        night.dips.forEach { d ->
            val cx = x(d.startTs)
            drawLine(dipColor.copy(alpha = 0.35f), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 2.dp.toPx())
        }
        val path = Path()
        var prevTs: Long? = null
        series.forEach { (ts, pct) ->
            val px = x(ts)
            val py = y(pct.toFloat())
            val broken = prevTs == null || ts - prevTs!! > 3 * SleepBreathing.BUCKET_SEC
            if (broken) path.moveTo(px, py) else path.lineTo(px, py)
            prevTs = ts
        }
        drawPath(path, lineColor, style = Stroke(width = 2.dp.toPx()))
    }
}

/** The Home page's one-line breathing read for the shown night; taps through to the Sleep tab. */
@Composable
fun HomeBreathingCard(night: SleepBreathing.Night?, onClick: () -> Unit) {
    NoopCard(padding = Metrics.space14) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            NoopCardHeader("Night oxygen", onClick = onClick)
            if (night == null) {
                Text(
                    "No SpO2 readings for this night",
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            } else {
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = Arrangement.spacedBy(Metrics.space12),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        String.format(Locale.US, "%.0f%%", night.meanPct),
                        style = NoopType.number(20f),
                        color = Palette.textPrimary,
                        maxLines = 1,
                    )
                    Column {
                        Text(
                            "${SleepBreathing.formatPerHour(night.dipsPerHour)} dips/hr · ${breathingBandLabel(night.band)}",
                            style = NoopType.subhead,
                            color = breathingBandColor(night.band),
                            maxLines = 1,
                        )
                        Text(
                            "Lowest ${night.nadirPct}% · ${night.minutesBelow90.roundToInt()} min under 90%",
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
