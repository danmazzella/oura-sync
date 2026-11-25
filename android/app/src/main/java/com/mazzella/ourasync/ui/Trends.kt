package com.mazzella.ourasync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mazzella.ourasync.data.Summary
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val ranges = listOf("Week" to 7, "Month" to 30, "3 months" to 90)

/** One value per calendar day in the range (null = no data that day). */
private class DaySeries(val days: List<LocalDate>, val values: List<Double?>) {
    val present get() = values.filterNotNull()
    val average get() = present.takeIf { it.isNotEmpty() }?.average()
}

private fun series(days: List<LocalDate>, byDay: Map<String, Double>) =
    DaySeries(days, days.map { byDay[it.toString()] })

@Composable
fun TrendsScreen(s: Summary, padding: PaddingValues) {
    var range by remember { mutableIntStateOf(0) }
    val n = ranges[range].second
    val today = LocalDate.now()
    val days = (n - 1 downTo 0).map { today.minusDays(it.toLong()) }

    // one main night per wake day: the longest
    val nights = s.realNights().filter { it.durationH >= 3 && it.day != null }
        .groupBy { it.day!! }.mapValues { (_, v) -> v.maxBy { it.durationH } }
    fun nightMetric(f: (com.mazzella.ourasync.data.Night) -> Double?) =
        series(days, nights.mapNotNull { (d, nt) -> f(nt)?.let { d to it } }.toMap())

    val readiness = series(days, s.readiness.associate { it.date to it.score })
    val sleepScore = nightMetric { it.sleepScore?.score }
    val sleepH = nightMetric { it.durationH }
    val rhr = nightMetric { it.rhr }
    val hrv = nightMetric { it.hrvMs }
    val temps = nightMetric { it.skinTemp }
    val tempBase = temps.present.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    val tempDev = DaySeries(days, temps.values.map { v -> if (v != null && tempBase != null) v - tempBase else null })
    val spo2 = nightMetric { it.spo2Mean }
    val steps = series(days, s.activityDaily.mapNotNull { (d, st) -> st.steps?.takeIf { it > 0 }?.let { d to it } }.toMap())
    val kcal = series(days, s.activityDaily.mapNotNull { (d, st) -> st.activeKcal?.let { d to it } }.toMap())

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ranges.forEachIndexed { i, (label, _) ->
                    SegmentedButton(selected = range == i, onClick = { range = i },
                        shape = SegmentedButtonDefaults.itemShape(i, ranges.size)) { Text(label) }
                }
            }
        }
        item { SectionTitle("Scores") }
        item { TrendCard("Readiness", readiness, "", Area.readiness, bars = true, fixedMax = 100.0) }
        item { TrendCard("Sleep score", sleepScore, "", Area.sleep, bars = true, fixedMax = 100.0) }
        item { SectionTitle("Sleep") }
        item { TrendCard("Time in bed", sleepH, "h", Area.sleep, bars = true, decimals = 1, goal = 8.0) }
        item { SectionTitle("Heart") }
        item { TrendCard("Resting heart rate", rhr, "bpm", Area.heart) }
        item { TrendCard("HRV", hrv, "ms", Area.readiness) }
        item { SectionTitle("Body") }
        item { TrendCard("Skin temperature vs usual", tempDev, "°C", Color(0xFFF57C00), decimals = 2, signed = true) }
        item { TrendCard("Blood oxygen", spo2, "%", Area.vitals) }
        item { SectionTitle("Activity") }
        item { TrendCard("Steps", steps, "", Area.activity, bars = true, thousandsFmt = true) }
        item { TrendCard("Active calories", kcal, "kcal", Area.activity, bars = true) }
    }
}

@Composable
private fun TrendCard(
    title: String, data: DaySeries, unit: String, color: Color,
    bars: Boolean = false, decimals: Int = 0, fixedMax: Double? = null, goal: Double? = null,
    signed: Boolean = false, thousandsFmt: Boolean = false,
) = HealthCard {
    fun show(v: Double?) = when {
        v == null -> "–"
        thousandsFmt -> thousands(v)
        signed && v >= 0 -> "+" + fmt(v, decimals)
        else -> fmt(v, decimals)
    }.let { "$it $unit".trim() }
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text("daily average", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(show(data.average), style = MaterialTheme.typography.headlineSmall, color = color)
    }
    Spacer(Modifier.height(12.dp))
    if (data.present.size < 2) EmptyNote("Not enough data in this range yet.")
    else {
        val fmtFull = DateTimeFormatter.ofPattern("EEE, MMM d")
        Drill(data.values.size, { i -> data.values[i]?.let { data.days[i].format(fmtFull) to show(it) } }, slots = bars,
            rows = data.days.indices.reversed().mapNotNull { i -> data.values[i]?.let { data.days[i].format(fmtFull) to show(it) } }) {
            if (bars) DayBars(data.values, color, fixedMax = fixedMax, goal = goal)
            else LineChart(data.values.map { it ?: Double.NaN }, color = color, height = 110.dp, showDots = data.values.size <= 31,
                baseline = if (signed) 0.0 else null, positiveOnly = !signed)
        }
        val fmtDay = DateTimeFormatter.ofPattern(if (data.days.size <= 7) "EEE" else "MMM d")
        AxisLabels(listOf(data.days.first().format(fmtDay), data.days[data.days.size / 2].format(fmtDay), data.days.last().format(fmtDay)))
    }
}

/** One rounded bar per day; empty days are left as gaps. */
@Composable
private fun DayBars(values: List<Double?>, color: Color, height: Dp = 110.dp, fixedMax: Double? = null, goal: Double? = null) {
    val guide = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val hi = fixedMax ?: maxOf(values.filterNotNull().maxOrNull() ?: 1.0, goal ?: 0.0)
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtLeast(2f)
        goal?.let {
            val y = (size.height * (1 - it / hi)).toFloat()
            drawLine(guide, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
        values.forEachIndexed { i, v ->
            if (v == null || v <= 0) return@forEachIndexed
            val h = (size.height * (v / hi)).toFloat().coerceIn(2f, size.height)
            drawRoundRect(color, Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(w / 2, w / 2))
        }
    }
}
