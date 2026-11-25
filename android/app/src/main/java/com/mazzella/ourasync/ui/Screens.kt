package com.mazzella.ourasync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mazzella.ourasync.data.HrBins
import com.mazzella.ourasync.data.Night
import com.mazzella.ourasync.data.Summary
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private val good = Color(0xFF2E7D32)
private val bad = Color(0xFFC62828)

@Composable
private fun Screen(padding: PaddingValues, content: LazyListScope.() -> Unit) = LazyColumn(
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp,
        bottom = padding.calculateBottomPadding() + 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** Nights that actually have sleep in them, newest first. */
// the server can return a near-empty duplicate of a night (same bedtime); keep the one with the most readings
fun Summary.realNights() = nights.filter { it.durationH >= 1.0 }
    .groupBy { it.startUnix }.values.map { d -> d.maxBy { it.series?.temp?.size ?: 0 } }
    .sortedByDescending { it.startUnix ?: 0 }

// ───────────────────────────── Today ─────────────────────────────

@Composable
fun TodayScreen(s: Summary, padding: PaddingValues, open: (Tab) -> Unit) = Screen(padding) {
    val night = s.realNights().firstOrNull()
    val day = s.activityDaily.keys.maxOrNull()
    item {
        s.digest?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
    }
    item {
        HealthCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ScoreRing(s.readiness.lastOrNull()?.score?.toInt(), "Readiness", Area.readiness)
                ScoreRing(night?.sleepScore?.score?.toInt(), "Sleep", Area.sleep)
                ScoreRing(s.activityScore.lastOrNull()?.score?.toInt(), "Activity", Area.activity)
            }
        }
    }
    s.readiness.lastOrNull()?.let { r -> item { ReadinessCard(r) } }
    item {
        HealthCard(onClick = { open(Tab.Sleep) }) {
            CardHeader(Icons.Filled.Bedtime, "Sleep", Area.sleep, trailing = night?.day?.let(::prettyDay), chevron = true)
            Spacer(Modifier.height(16.dp))
            if (night == null) EmptyNote("No nights yet. Wear the ring to bed and sync in the morning.")
            else {
                StatRow {
                    Stat(hoursMinutes(night.durationH), caption = "${clock(night.start)} – ${clock(night.end)}", modifier = Modifier.weight(1f))
                    night.efficiency?.let { Stat(fmt(it), "%", "efficiency", Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(12.dp))
                if (night.hypnogram.size > 1) Hypnogram(night.hypnogram, height = 72.dp)
                else StageBar(night.deepPct ?: 0.0, night.lightPct ?: 0.0, night.remPct ?: 0.0, night.wakePct ?: 0.0)
            }
        }
    }
    s.stress?.days?.lastOrNull()?.let { d -> item { StressCard(d) } }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            VitalTile("Resting HR", fmt(s.vitals.rhr.latest), "bpm", s.vitals.rhr.deltaPct, higherIsBetter = false,
                icon = Icons.Filled.Favorite, tint = Area.heart, series = s.vitals.rhr.series, modifier = Modifier.weight(1f)) { open(Tab.Heart) }
            VitalTile("HRV", fmt(s.vitals.hrv.latest), "ms", s.vitals.hrv.deltaPct, higherIsBetter = true,
                icon = Icons.Filled.MonitorHeart, tint = Area.readiness, series = s.vitals.hrv.series, modifier = Modifier.weight(1f)) { open(Tab.Heart) }
        }
    }
    item {
        val stat = day?.let { s.activityDaily[it] }
        HealthCard(onClick = { open(Tab.Activity) }) {
            CardHeader(Icons.AutoMirrored.Filled.DirectionsWalk, "Activity", Area.activity, trailing = day?.let(::prettyDay), chevron = true)
            Spacer(Modifier.height(16.dp))
            if (stat == null) EmptyNote("No activity data yet.")
            else {
                StatRow {
                    Stat(thousands(stat.steps), caption = "steps", modifier = Modifier.weight(1f))
                    Stat(fmt(stat.activeKcal), "kcal", "active", Modifier.weight(1f))
                    Stat(fmt(stat.totalKcal), "kcal", "total", Modifier.weight(1f))
                }
                s.activityProfile[day]?.let { Spacer(Modifier.height(12.dp)); AreaChart(it, color = Area.activity, height = 64.dp) }
            }
        }
    }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val temps = s.realNights().reversed().mapNotNull { it.skinTemp }
            VitalTile("Skin temp", fmt(night?.skinTemp, 1), "°C", null, true, Icons.Filled.Thermostat, Area.vitals, temps,
                Modifier.weight(1f), caption = "last night")
            val spo2 = s.realNights().reversed().mapNotNull { it.spo2Mean }
            VitalTile("Blood oxygen", fmt(night?.spo2Mean), "%", null, true, Icons.Filled.WaterDrop, Area.heart, spo2,
                Modifier.weight(1f), caption = "last night")
        }
    }
    s.sleepDebt?.takeIf { it.valid }?.let { debt ->
        item {
            HealthCard(onClick = { open(Tab.Sleep) }) {
                CardHeader(Icons.Filled.HourglassBottom, "Sleep debt", Area.sleep, trailing = "14 days")
                Spacer(Modifier.height(12.dp))
                Stat(hoursMinutes(debt.debtMin / 60), caption = debt.state.replace('_', ' '))
            }
        }
    }
    s.symptoms?.takeIf { it.available }?.let { sym ->
        item {
            HealthCard {
                CardHeader(Icons.Filled.HealthAndSafety, "Symptom radar", Area.vitals)
                Spacer(Modifier.height(12.dp))
                val (text, color) = when (sym.trafficLight) {
                    "MAJOR_SIGNS" -> "Major signs of strain" to bad
                    "MINOR_SIGNS" -> "Minor signs of strain" to Color(0xFFF57C00)
                    else -> "No signs" to good
                }
                Text(text, style = MaterialTheme.typography.titleLarge, color = color)
                sym.biomarkers.filter { it.indicatesSymptoms }.forEach {
                    Text("${it.type} ${it.reason?.lowercase() ?: ""}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    s.device?.let { d ->
        item {
            Text(listOfNotNull(d.batteryPct?.let { "Ring battery $it%" }, d.synced?.let { "last synced $it" }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp))
        }
    }
}

private val activityNames = mapOf(
    "move_every_hour" to "Move every hour", "meet_daily_targets" to "Meet daily targets", "stay_active" to "Stay active",
    "training_volume" to "Training volume", "training_frequency" to "Training frequency",
)

private val contributorNames = mapOf(
    "resting_hr" to "Resting heart rate", "previous_night" to "Previous night", "hrv_balance" to "HRV balance",
    "temperature" to "Body temperature", "sleep_balance" to "Sleep balance", "previous_day_activity" to "Previous day activity",
    "recovery_index" to "Recovery index", "activity_balance" to "Activity balance",
)

@Composable
private fun ReadinessCard(r: com.mazzella.ourasync.data.Readiness) =
    ScoreCard(r, "Readiness", Icons.Filled.HealthAndSafety, Area.readiness, contributorNames,
        if (r.provisional) "learning · ${r.nightsOfHistory}/14 nights" else prettyDay(r.date))

@Composable
private fun ScoreCard(
    r: com.mazzella.ourasync.data.Readiness, title: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color, names: Map<String, String>, trailing: String,
) = HealthCard {
    CardHeader(icon, title, tint, trailing = trailing)
    Spacer(Modifier.height(12.dp))
    r.contributors.sortedByDescending { it.weight }.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text(names[c.key] ?: c.key, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.LinearProgressIndicator(
                progress = { (c.score / 100).toFloat() }, color = tint,
                modifier = Modifier.width(110.dp).height(6.dp), drawStopIndicator = {},
            )
            Text(fmt(c.score), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(36.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

object StressColors {
    val stressed = Color(0xFFE53935); val engaged = Color(0xFFFFB300); val relaxed = Color(0xFF64B5F6)
    val restored = Color(0xFF26A69A); val active = Color(0xFF7CB342)
    fun of(state: String) = when (state) {
        "stressed" -> stressed; "engaged" -> engaged; "relaxed" -> relaxed
        "restored" -> restored; "active" -> active; else -> Color.Gray.copy(alpha = 0.3f)
    }
}

@Composable
private fun StressCard(d: com.mazzella.ourasync.data.StressDay) = HealthCard {
    CardHeader(Icons.Filled.Spa, "Daytime stress", StressColors.restored, trailing = prettyDay(d.date))
    Spacer(Modifier.height(12.dp))
    val (title, color) = when (d.summary) {
        "stressful" -> "Stressful day" to StressColors.stressed
        "restored" -> "Restored" to StressColors.restored
        "learning" -> "Learning your baseline" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> "Normal" to MaterialTheme.colorScheme.onSurface
    }
    Text(title, style = MaterialTheme.typography.titleLarge, color = color)
    if (d.slots.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        // one segment per 15 min across the waking day
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val first = d.slots.first().unix
            val last = d.slots.last().unix
            val span = (last - first + 900).coerceAtLeast(900).toFloat()
            d.slots.forEach { sl ->
                val x = (sl.unix - first) / span * size.width
                drawRoundRect(StressColors.of(sl.state), androidx.compose.ui.geometry.Offset(x, 0f),
                    androidx.compose.ui.geometry.Size((900f / span * size.width - 2f).coerceAtLeast(2f), size.height),
                    androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            }
        }
        AxisLabels(listOf(d.slots.first().hm, d.slots.last().hm))
    }
    Spacer(Modifier.height(12.dp))
    StatRow {
        Stat("${d.stressedMin}", "min", "stressed", Modifier.weight(1f), captionColor = StressColors.stressed)
        Stat("${d.restoredMin}", "min", "restored", Modifier.weight(1f), captionColor = StressColors.restored)
        Stat("${d.activeMin}", "min", "active", Modifier.weight(1f), captionColor = StressColors.active)
    }
}

@Composable
private fun VitalTile(
    title: String, value: String, unit: String, deltaPct: Double?, higherIsBetter: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, series: List<Double>,
    modifier: Modifier = Modifier, caption: String? = null, onClick: (() -> Unit)? = null,
) {
    HealthCard(modifier, onClick) {
        CardHeader(icon, title, tint)
        Spacer(Modifier.height(12.dp))
        val (text, isGood) = deltaCaption(deltaPct, higherIsBetter)
        Stat(value, unit, caption ?: text, captionColor = when (isGood) { true -> good; false -> bad; null -> null })
        if (series.size > 1) { Spacer(Modifier.height(8.dp)); LineChart(series.takeLast(14), color = tint, height = 44.dp) }
    }
}

// ───────────────────────────── Sleep ─────────────────────────────

@Composable
fun SleepScreen(s: Summary, padding: PaddingValues) {
    val nights = s.realNights()
    var idx by remember { mutableIntStateOf(0) }
    Screen(padding) {
        if (nights.isEmpty()) { item { HealthCard { EmptyNote("No nights yet. Wear the ring to bed and sync in the morning.") } }; return@Screen }
        val n = nights[idx.coerceIn(nights.indices)]
        item { DayPager(prettyDay(n.day), (idx < nights.lastIndex), (idx > 0), { idx++ }, { idx-- }) }
        item {
            HealthCard {
                StatRow {
                    Stat(hoursMinutes(n.durationH), caption = "in bed", modifier = Modifier.weight(1f))
                    Stat("${clock(n.start)}", caption = "to ${clock(n.end)}", modifier = Modifier.weight(1f))
                    n.sleepScore?.let { Stat(fmt(it.score), caption = "sleep score", modifier = Modifier.weight(1f)) }
                }
            }
        }
        if (n.hypnogram.size > 1) item {
            HealthCard {
                CardHeader(Icons.Filled.Bedtime, "Sleep stages", Area.sleep,
                    trailing = if (n.stagingSource?.contains("estimate") == true || n.stagingSource == null) "estimated" else null)
                Spacer(Modifier.height(16.dp))
                val st = n.hypnogram
                val t0 = n.startUnix
                fun at(i: Int) = t0?.let { hm(it + i * 30L) } ?: "${i / 2} min"
                val runs = buildList {
                    var i = 0
                    while (i < st.size) {
                        var j = i
                        while (j < st.size && st[j] == st[i]) j++
                        add("${at(i)}–${at(j)}" to "${stageName(st[i])} · ${(j - i + 1) / 2} min")
                        i = j
                    }
                }
                Drill(st.size, { i -> at(i) to stageName(st[i]) }, slots = true, rows = runs) { Hypnogram(st) }
                AxisLabels(listOf(clock(n.start), clock(n.end)))
                Spacer(Modifier.height(16.dp))
                StageBar(n.deepPct ?: 0.0, n.lightPct ?: 0.0, n.remPct ?: 0.0, n.wakePct ?: 0.0)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Legend("Deep", n.deepPct, StageColors.deep); Legend("Light", n.lightPct, StageColors.light)
                    Legend("REM", n.remPct, StageColors.rem); Legend("Awake", n.wakePct, StageColors.awake)
                }
            }
        }
        n.metrics?.let { m ->
            fun num(k: String) = m[k]?.jsonPrimitive?.doubleOrNull
            item {
                HealthCard {
                    CardHeader(Icons.Filled.Bedtime, "Details", Area.sleep)
                    Spacer(Modifier.height(16.dp))
                    StatRow {
                        Stat(fmt(num("sol_min")), "min", "to fall asleep", Modifier.weight(1f))
                        Stat(fmt(num("waso_min")), "min", "awake in night", Modifier.weight(1f))
                        Stat(fmt(num("efficiency_pct") ?: n.efficiency), "%", "efficiency", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    StatRow {
                        Stat(fmt(num("rem_latency_min")), "min", "REM latency", Modifier.weight(1f))
                        Stat(fmt(num("awakenings")), caption = "awakenings", modifier = Modifier.weight(1f))
                        Stat(fmt(num("cycles")), caption = "cycles", modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        n.series?.let { ser ->
            item { SectionTitle("Overnight") }
            signal("Heart rate", ser.hr, "bpm", Area.heart, n.rhr, n)
            signal("HRV", ser.hrv, "ms", Area.readiness, n.hrvMs, n)
            signal("Blood oxygen", ser.spo2, "%", Area.vitals, n.spo2Mean, n)
            signal("Skin temperature", ser.temp, "°C", Color(0xFFF57C00), n.skinTemp, n, 1)
            n.breathRate?.let { br -> item { HealthCard { CardHeader(Icons.Filled.Air, "Breathing rate", Area.vitals); Spacer(Modifier.height(8.dp)); Stat(fmt(br, 1), "/min", "average") } } }
        }
        s.sleepDebt?.takeIf { it.days.isNotEmpty() }?.let { debt ->
            item {
                HealthCard {
                    CardHeader(Icons.Filled.HourglassBottom, "Sleep vs need", Area.sleep, trailing = "need ${fmt(debt.needH, 1)}h")
                    Spacer(Modifier.height(12.dp))
                    Drill(debt.days.size, { i -> debt.days[i].let { d -> d.totalSleepMin?.let { prettyDay(d.date) to hoursMinutes(it / 60) } } }) {
                        LineChart(debt.days.map { (it.totalSleepMin ?: 0.0) / 60 }, color = Area.sleep, baseline = debt.needH, showDots = true)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.signal(title: String, values: List<Double>, unit: String, color: Color, avg: Double?,
                                  night: com.mazzella.ourasync.data.Night, decimals: Int = 0) {
    if (values.count { it > 0 } < 2) return
    item {
        HealthCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("${fmt(avg, decimals)} $unit", style = MaterialTheme.typography.titleMedium, color = color)
            }
            Spacer(Modifier.height(8.dp))
            val a = night.startUnix
            val b = night.endUnix
            Drill(values.size, { i ->
                values[i].takeIf { it > 0 }?.let {
                    (if (a != null && b != null) hm(a + (b - a) * i / (values.size - 1).coerceAtLeast(1)) else "#${i + 1}") to "${fmt(it, decimals)} $unit"
                }
            }) { LineChart(values, color = color, height = 90.dp) }
        }
    }
}

@Composable
private fun Legend(label: String, pct: Double?, color: Color) = Row(verticalAlignment = Alignment.CenterVertically) {
    androidx.compose.foundation.Canvas(Modifier.width(10.dp).height(10.dp)) { drawCircle(color) }
    Spacer(Modifier.width(6.dp))
    Text("$label ${fmt(pct)}%", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun DayPager(label: String, hasOlder: Boolean, hasNewer: Boolean, older: () -> Unit, newer: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = older, enabled = hasOlder) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Older") }
        Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(onClick = newer, enabled = hasNewer) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Newer") }
    }

// ───────────────────────────── Activity ─────────────────────────────

@Composable
fun ActivityScreen(s: Summary, padding: PaddingValues) {
    val days = (s.activityDaily.keys + s.activityProfile.keys).distinct().sortedDescending()
    var idx by remember { mutableIntStateOf(0) }
    Screen(padding) {
        if (days.isEmpty()) { item { HealthCard { EmptyNote("No activity yet. Steps and movement show up after your first sync with the ring worn.") } }; return@Screen }
        val day = days[idx.coerceIn(days.indices)]
        val stat = s.activityDaily[day]
        val profile = s.activityProfile[day].orEmpty()
        item { DayPager(prettyDay(day), (idx < days.lastIndex), (idx > 0), { idx++ }, { idx-- }) }
        item {
            HealthCard {
                StatRow {
                    Stat(thousands(stat?.steps), caption = "steps", modifier = Modifier.weight(1f))
                    Stat(fmt(stat?.distanceM?.div(1000), 1), "km", "distance", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                StatRow {
                    Stat(fmt(stat?.activeKcal), "kcal", "active", Modifier.weight(1f))
                    Stat(fmt(stat?.totalKcal), "kcal", "total burn", Modifier.weight(1f))
                }
            }
        }
        if (profile.isNotEmpty()) item {
            HealthCard {
                CardHeader(Icons.AutoMirrored.Filled.DirectionsWalk, "Movement through the day", Area.activity)
                Spacer(Modifier.height(16.dp))
                Drill(profile.size, { i -> "%02d:%02d–%02d:%02d".format(i / 4, i % 4 * 15, (i + 1) / 4, (i + 1) % 4 * 15) to "${fmt(profile[i] + 1, 1)} MET" }) {
                    AreaChart(profile, color = Area.activity)
                }
                AxisLabels(listOf("00", "06", "12", "18", "24"))
                Spacer(Modifier.height(16.dp))
                // profile is MET above rest per 15 min: ≥ 2 above rest ≈ 3 MET (moderate), ≥ 5 ≈ vigorous
                StatRow {
                    Stat("${profile.count { it >= 5 } * 15}", "min", "vigorous", Modifier.weight(1f))
                    Stat("${profile.count { it in 2.0..<5.0 } * 15}", "min", "moderate", Modifier.weight(1f))
                    Stat(fmt(profile.maxOrNull()?.plus(1), 1), "MET", "peak", Modifier.weight(1f))
                }
            }
        }
        s.activityScore.find { it.date == day }?.let { a ->
            item {
                ScoreCard(a, "Activity score  ${fmt(a.score)}", Icons.AutoMirrored.Filled.DirectionsWalk, Area.activity, activityNames,
                    if (a.provisional) "learning · first week" else "")
            }
        }
        val sessions = s.activity.filter { it.day == day }
        item {
            HealthCard {
                CardHeader(Icons.Filled.FitnessCenter, "Sessions", Area.activity, trailing = if (sessions.isEmpty()) null else "${sessions.size}")
                Spacer(Modifier.height(8.dp))
                if (sessions.isEmpty()) EmptyNote("No sessions detected. Anything ≥ 10 minutes at a brisk pace shows up here.")
                sessions.forEach { w ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Icon(when (w.label) {
                            "running" -> Icons.AutoMirrored.Filled.DirectionsRun
                            "cycling" -> Icons.AutoMirrored.Filled.DirectionsBike
                            "walking" -> Icons.AutoMirrored.Filled.DirectionsWalk
                            else -> Icons.Filled.FitnessCenter
                        }, null, tint = Area.activity)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text((w.label ?: "activity").replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium)
                            Text("${clock(w.start)} – ${w.end ?: ""}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${fmt(w.durationMin)} min", style = MaterialTheme.typography.titleMedium)
                            w.activeKcal?.let { Text("${fmt(it)} kcal", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
        s.fitness?.vo2max?.let { v ->
            item { HealthCard { CardHeader(Icons.Filled.Favorite, "Cardio fitness", Area.heart); Spacer(Modifier.height(8.dp)); Stat(fmt(v, 1), "VO₂max", "estimated") } }
        }
    }
}

// ───────────────────────────── Heart ─────────────────────────────

@Composable
fun HeartScreen(s: Summary, hr: HrBins?, padding: PaddingValues) = Screen(padding) {
    item {
        HealthCard {
            CardHeader(Icons.Filled.Favorite, "Heart rate", Area.heart, trailing = hr?.latest?.let { "latest ${fmt(it.bpm)} bpm" })
            Spacer(Modifier.height(16.dp))
            val today = hr?.bins?.lastOrNull()?.ymd
            val bins = hr?.bins.orEmpty().filter { it.ymd == today }
            if (bins.isEmpty()) EmptyNote("No heart-rate readings yet today.")
            else {
                StatRow {
                    Stat(fmt(bins.minOf { it.low }), "bpm", "low", Modifier.weight(1f))
                    Stat(fmt(bins.map { it.median }.average()), "bpm", "average", Modifier.weight(1f))
                    Stat(fmt(bins.maxOf { it.high }), "bpm", "high", Modifier.weight(1f))
                }
                Spacer(Modifier.height(16.dp))
                Drill(bins.size, { i -> bins[i].let { b -> "%02d:%02d".format(b.hour, b.minute) to "${fmt(b.median)} bpm  (${fmt(b.low)}–${fmt(b.high)})" } }, slots = true) {
                    RangeBars(bins.map { it.low }, bins.map { it.high }, bins.map { it.median }, color = Area.heart)
                }
                AxisLabels(listOf("%02d:00".format(bins.first().hour), "%02d:00".format(bins.last().hour)))
            }
        }
    }
    trend("Resting heart rate", s.vitals.rhr, "bpm", Area.heart, higherIsBetter = false)
    trend("Heart rate variability", s.vitals.hrv, "ms", Area.readiness, higherIsBetter = true)
}

private fun LazyListScope.trend(title: String, t: com.mazzella.ourasync.data.Trend, unit: String, color: Color, higherIsBetter: Boolean) = item {
    HealthCard {
        CardHeader(Icons.Filled.MonitorHeart, title, color, trailing = "nightly")
        Spacer(Modifier.height(12.dp))
        val (text, isGood) = deltaCaption(t.deltaPct, higherIsBetter)
        Stat(fmt(t.latest), unit, text, captionColor = when (isGood) { true -> good; false -> bad; null -> null })
        if (t.series.size > 1) {
            Spacer(Modifier.height(12.dp))
            val last = t.series.lastIndex
            Drill(t.series.size, { i ->
                t.series[i].takeIf { it > 0 }?.let { (when (last - i) { 0 -> "Last night"; 1 -> "1 night before"; else -> "${last - i} nights before" }) to "${fmt(it)} $unit" }
            }) { LineChart(t.series, color = color, baseline = t.baseline, showDots = true) }
            Text("dashed line: your baseline", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else EmptyNote("Trends appear after a few nights.")
    }
}

private fun stageName(c: Int) = when (c) { 1 -> "Deep"; 2 -> "Light"; 3 -> "REM"; else -> "Awake" }

enum class Tab(val label: String) { Today("Today"), Sleep("Sleep"), Activity("Activity"), Heart("Heart"), Trends("Trends") }
