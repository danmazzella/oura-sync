package com.mazzella.ourasync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width

/** Sleep stage colours (fixed, not dynamic, so stages read the same everywhere). */
object StageColors {
    val deep = Color(0xFF3F51B5)
    val light = Color(0xFF8FA8F5)
    val rem = Color(0xFF26A69A)
    val awake = Color(0xFFFFA726)
    fun of(code: Int) = when (code) { 1 -> deep; 2 -> light; 3 -> rem; else -> awake }
}

/** Smooth line with a soft fill beneath; NaN/zero gaps are skipped. Optional dashed baseline. */
@Composable
fun LineChart(
    values: List<Double>,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    height: Dp = 120.dp,
    baseline: Double? = null,
    showDots: Boolean = false,
    positiveOnly: Boolean = true,
) {
    // positiveOnly treats 0 as "no reading" (HR, HRV…); signed series pass false.
    val pts = values.withIndex().filter { it.value.isFinite() && (!positiveOnly || it.value > 0) }
    val guide = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (pts.size < 2) return@Canvas
        val lo = (pts.minOf { it.value }).let { if (baseline != null) minOf(it, baseline) else it }
        val hi = (pts.maxOf { it.value }).let { if (baseline != null) maxOf(it, baseline) else it }
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 6.dp.toPx()
        fun x(i: Int) = i / (values.size - 1f).coerceAtLeast(1f) * size.width
        fun y(v: Double) = (pad + (1 - (v - lo) / span) * (size.height - 2 * pad)).toFloat()
        baseline?.let {
            drawLine(guide, Offset(0f, y(it)), Offset(size.width, y(it)), strokeWidth = 1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
        val line = Path().apply {
            pts.forEachIndexed { n, p -> if (n == 0) moveTo(x(p.index), y(p.value)) else lineTo(x(p.index), y(p.value)) }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(pts.last().index), size.height)
            lineTo(x(pts.first().index), size.height)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        if (showDots) pts.forEach { drawCircle(color, 3.dp.toPx(), Offset(x(it.index), y(it.value))) }
        drawCircle(color, 4.dp.toPx(), Offset(x(pts.last().index), y(pts.last().value)))
    }
}

/** Hypnogram: awake on top, deep at the bottom, coloured by stage. */
@Composable
fun Hypnogram(stages: List<Int>, modifier: Modifier = Modifier, height: Dp = 140.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (stages.isEmpty()) return@Canvas
        val rowH = size.height / 4
        val w = size.width / stages.size
        // row: awake 0, REM 1, light 2, deep 3
        fun row(c: Int) = when (c) { 4 -> 0; 3 -> 1; 2 -> 2; else -> 3 }
        var i = 0
        while (i < stages.size) {
            var j = i
            while (j < stages.size && stages[j] == stages[i]) j++
            val r = row(stages[i])
            drawRoundRect(StageColors.of(stages[i]), Offset(i * w, r * rowH + rowH * 0.15f),
                Size((j - i) * w, rowH * 0.7f), CornerRadius(4.dp.toPx()))
            i = j
        }
    }
}

/** Horizontal stacked bar of stage shares. */
@Composable
fun StageBar(deep: Double, light: Double, rem: Double, awake: Double, modifier: Modifier = Modifier) {
    val total = (deep + light + rem + awake).takeIf { it > 0 } ?: return
    Canvas(modifier.fillMaxWidth().height(14.dp)) {
        var x = 0f
        val r = CornerRadius(7.dp.toPx())
        drawRoundRect(StageColors.light, size = size, cornerRadius = r)
        for ((v, c) in listOf(deep to StageColors.deep, light to StageColors.light, rem to StageColors.rem, awake to StageColors.awake)) {
            val w = (v / total * size.width).toFloat()
            drawRect(c, Offset(x, 0f), Size(w, size.height))
            x += w
        }
    }
}

/** Filled area chart, e.g. MET across the day (96 × 15 min). */
@Composable
fun AreaChart(values: List<Double>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.tertiary, height: Dp = 140.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (values.size < 2) return@Canvas
        val hi = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val step = size.width / (values.size - 1)
        val path = Path().apply {
            moveTo(0f, size.height)
            values.forEachIndexed { i, v -> lineTo(i * step, (size.height * (1 - v / hi)).toFloat()) }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = 0.6f), color.copy(alpha = 0.1f))))
    }
}

/** Heart-rate range bars (5th–95th percentile) with a median tick per time slot. */
@Composable
fun RangeBars(lows: List<Double>, highs: List<Double>, medians: List<Double>, modifier: Modifier = Modifier,
              color: Color = MaterialTheme.colorScheme.error, height: Dp = 160.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (lows.isEmpty()) return@Canvas
        val lo = lows.min() - 5
        val hi = highs.max() + 5
        fun y(v: Double) = (size.height * (1 - (v - lo) / (hi - lo))).toFloat()
        val w = size.width / lows.size
        val barW = (w * 0.6f).coerceAtLeast(2f)
        lows.indices.forEach { i ->
            val cx = i * w + w / 2
            drawRoundRect(color.copy(alpha = 0.35f), Offset(cx - barW / 2, y(highs[i])),
                Size(barW, (y(lows[i]) - y(highs[i])).coerceAtLeast(2f)), CornerRadius(barW / 2))
            drawLine(color, Offset(cx - barW / 2, y(medians[i])), Offset(cx + barW / 2, y(medians[i])), strokeWidth = 2.dp.toPx())
        }
    }
}

/** Evenly spaced axis labels under a chart. */
@Composable
fun AxisLabels(labels: List<String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        }
    }
}

/** Circular score ring (0–100). */
@Composable
fun ScoreRing(score: Int?, label: String, color: Color, modifier: Modifier = Modifier, size: Dp = 84.dp) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
            Canvas(Modifier.width(size).height(size)) {
                val stroke = 9.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
                drawArc(track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                if (score != null) drawArc(color, -90f, 360f * score.coerceIn(0, 100) / 100f, false,
                    Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Text(score?.toString() ?: "–", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
