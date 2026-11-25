package com.mazzella.ourasync.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Material You: colours follow the wallpaper on Android 12+. */
@Composable
fun HealthTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Accent colours per health area (kept constant so Sleep is always "sleep blue", etc.). */
object Area {
    val sleep = Color(0xFF5C6BC0)
    val heart = Color(0xFFE53935)
    val activity = Color(0xFF43A047)
    val vitals = Color(0xFF00897B)
    val readiness = Color(0xFF8E24AA)
}

@Composable
fun HealthCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) { Column(Modifier.padding(20.dp)) { content() } }
}

/** Card header: tinted icon bubble, title, optional trailing text and chevron. */
@Composable
fun CardHeader(icon: ImageVector, title: String, tint: Color, trailing: String? = null, chevron: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Big number + unit + caption. */
@Composable
fun Stat(value: String, unit: String = "", caption: String, modifier: Modifier = Modifier, captionColor: Color? = null) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
            if (unit.isNotEmpty()) Text(" $unit", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
        }
        Text(caption, style = MaterialTheme.typography.bodySmall, color = captionColor ?: MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StatRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), content = content)

@Composable
fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp))

@Composable
fun EmptyNote(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))

// ── formatting ──

fun hoursMinutes(h: Double): String {
    val m = (h * 60).roundToInt()
    return "${m / 60}h ${m % 60}m"
}

fun fmt(v: Double?, decimals: Int = 0): String = when {
    v == null || !v.isFinite() -> "–"
    decimals == 0 -> v.roundToInt().toString()
    else -> String.format(Locale.US, "%.${decimals}f", v)
}

fun thousands(v: Double?): String = if (v == null) "–" else String.format(Locale.US, "%,d", v.roundToInt())

/** "+4% vs baseline" style caption and whether the change is good. */
fun deltaCaption(pct: Double?, higherIsBetter: Boolean): Pair<String, Boolean?> {
    if (pct == null || !pct.isFinite()) return "no baseline yet" to null
    val sign = if (pct >= 0) "+" else "−"
    return "$sign${fmt(abs(pct))}% vs baseline" to ((pct >= 0) == higherIsBetter)
}

fun prettyDay(ymd: String?): String = try {
    val d = LocalDate.parse(ymd)
    when (d) {
        LocalDate.now() -> "Today"
        LocalDate.now().minusDays(1) -> "Yesterday"
        else -> d.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    }
} catch (_: Exception) {
    ymd ?: ""
}

fun clock(s: String?): String = s?.takeLast(5) ?: "–"
