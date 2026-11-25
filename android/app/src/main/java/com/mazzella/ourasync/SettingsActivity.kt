package com.mazzella.ourasync

import android.Manifest
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.ParcelUuid
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mazzella.ourasync.data.Api
import com.mazzella.ourasync.ui.Area
import com.mazzella.ourasync.ui.HealthTheme
import kotlinx.coroutines.launch

/** Ring, sync and server settings. */
class SettingsActivity : ComponentActivity() {
    private val log = mutableStateListOf<String>()
    private var companion by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val need = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        if (need.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(need, 1)
        setContent { HealthTheme { Settings() } }
    }

    override fun onResume() {
        super.onResume()
        companion = cdm().myAssociations.isNotEmpty()
    }

    private fun cdm() = getSystemService(CompanionDeviceManager::class.java)

    private fun say(line: String) {
        android.util.Log.i("OuraSync", line)
        runOnUiThread { log.add(0, line); if (log.size > 50) log.removeAt(log.lastIndex) }
    }

    /** One system prompt; afterwards Android lets the hourly sync run in the background and in Doze. */
    private fun associateRing() {
        if (companion) return say("Background sync is already allowed")
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(android.bluetooth.le.ScanFilter.Builder().setServiceUuid(ParcelUuid(RingLink.SERVICE)).build())
            .build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
        say("Looking for the ring… take it off and back on if nothing appears")
        cdm().associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(sender: IntentSender) {
                @Suppress("DEPRECATION")
                startIntentSenderForResult(sender, 2, null, 0, 0, 0)
            }
            override fun onAssociationCreated(info: AssociationInfo) {
                companion = true
                say("Background sync allowed")
            }
            override fun onFailure(error: CharSequence?) = say("Couldn't set up background sync: ${error ?: "unknown error"}")
        })
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Settings() {
        val p = remember { Ring.prefs(this) }
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf<String?>(null) }
        var dialog by remember { mutableStateOf<String?>(null) }
        var tick by remember { mutableStateOf(0) } // bumps after prefs change so rows re-read them
        val device = remember(tick) { Api.cachedSummary(this)?.device }

        fun run(label: String, block: suspend () -> Unit) {
            if (busy != null) return
            busy = label
            scope.launch {
                try { block() } catch (e: Exception) { say("${label}: ${e.message ?: e}") }
                busy = null
                tick++
            }
        }

        val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            topBar = {
                LargeTopAppBar(
                    title = { Text("Settings") },
                    navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    scrollBehavior = scroll,
                )
            },
        ) { padding ->
            val paired = p.getString("key", null) != null
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = tick) {
                    RingCard(
                        serial = p.getString("serial", null), battery = device?.batteryPct,
                        lastSync = p.getLong("lastSync", 0), companion = companion, busy = busy,
                    )
                }
                group("Ring") {
                    Row(Icons.Filled.Sync, "Sync now", "Pull from the ring and upload to the server",
                        enabled = paired && busy == null) { run("Sync") { Ring.syncAndUpload(this@SettingsActivity, ::say) } }
                    Row(Icons.Filled.Schedule, "Background sync",
                        if (companion) "On · syncs about every hour" else "Off · tap to allow (one-time prompt)",
                        trailing = { StatusDot(companion) }, enabled = paired) { associateRing() }
                    Row(Icons.Filled.MonitorHeart, "Turn on all measurements", "Heart rate, SpO2, steps, exercise HR, cardio PPG",
                        enabled = paired && busy == null) { run("Measurements") { Ring.enableMeasurements(this@SettingsActivity, ::say) } }
                    Row(Icons.Filled.Link, if (paired) "Re-pair ring" else "Pair a ring",
                        "For a factory-reset ring") { dialog = "pair" }
                    Row(Icons.Filled.ContentCopy, "Copy ring key",
                        if (paired) "The only copy — keep it in a password manager" else "Not paired", enabled = paired) {
                        getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("ring key", p.getString("key", "")))
                        say("Ring key copied")
                    }
                }
                group("Server") {
                    Row(Icons.Filled.Dns, "Server", Ring.server(this@SettingsActivity)) { dialog = "server" }
                    Row(Icons.Filled.CloudUpload, "Upload token",
                        if (p.getString("token", null).isNullOrEmpty()) "Not set" else "Set") { dialog = "token" }
                    Row(Icons.Filled.Lock, "Dashboard login",
                        p.getString("dashUser", null)?.takeIf { it.isNotEmpty() } ?: "Not set") { dialog = "login" }
                }
                if (log.isNotEmpty()) group("Recent activity") {
                    log.take(12).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                item {
                    Text("Oura Sync ${packageManager.getPackageInfo(packageName, 0).versionName}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }

        when (dialog) {
            "server" -> TextDialog("Server", "Base URL, e.g. https://oura.example.com",
                listOf(Field("URL", Ring.server(this))), onDismiss = { dialog = null }) { (url) ->
                p.edit().putString("server", url.trim()).apply(); tick++
            }
            "token" -> TextDialog("Upload token", "Must match ~/.oura-upload-token on the server",
                listOf(Field("Token", p.getString("token", "") ?: "", secret = true)), onDismiss = { dialog = null }) { (t) ->
                p.edit().putString("token", t.trim()).apply(); tick++
            }
            "login" -> TextDialog("Dashboard login", "The username and password set with htpasswd",
                listOf(Field("Username", p.getString("dashUser", "") ?: ""), Field("Password", p.getString("dashPass", "") ?: "", secret = true)),
                onDismiss = { dialog = null }) { (u, pw) ->
                p.edit().putString("dashUser", u.trim()).putString("dashPass", pw).apply(); tick++
            }
            "pair" -> TextDialog("Pair a reset ring",
                "Put the factory-reset ring next to the phone. Paste your existing key to keep it, or leave empty to create a new one.",
                listOf(Field("Existing key (optional)", "", mono = true)), confirm = "Pair", onDismiss = { dialog = null }) { (k) ->
                run("Pairing") { Ring.pair(this@SettingsActivity, k, ::say); SyncWorker.schedule(this@SettingsActivity) }
            }
        }
    }
}

// ── pieces ──

@Composable
private fun RingCard(serial: String?, battery: Int?, lastSync: Long, companion: Boolean, busy: String?) {
    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    // a ring: two concentric circles
                    androidx.compose.foundation.Canvas(Modifier.size(30.dp)) {
                        drawCircle(Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(5.dp.toPx()))
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Oura Ring", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(serial ?: "Not paired", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                }
                if (busy != null) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            }
            Spacer(Modifier.height(20.dp))
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(Icons.Filled.BatteryStd, battery?.let { "$it%" } ?: "Battery –")
                Chip(Icons.Filled.Sync, when {
                    busy != null -> "$busy…"
                    lastSync > 0 -> DateUtils.getRelativeTimeSpanString(lastSync).toString()
                    else -> "Never synced"
                })
                Chip(Icons.Filled.Schedule, if (companion) "Auto" else "Manual")
            }
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, text: String) = AssistChip(
    onClick = {}, label = { Text(text, maxLines = 1) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
    colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
    border = null,
)

@Composable
private fun StatusDot(on: Boolean) = Icon(Icons.Filled.Circle, null, Modifier.size(12.dp),
    tint = if (on) Area.activity else MaterialTheme.colorScheme.outline)

private fun LazyListScope.group(title: String, content: @Composable () -> Unit) = item(key = title) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(vertical = 8.dp)) { content() }
        }
    }
}

@Composable
private fun Row(
    icon: ImageVector, title: String, subtitle: String, enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(subtitle, maxLines = 2) },
    leadingContent = { Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) },
    trailingContent = trailing,
    colors = ListItemDefaults.colors(
        containerColor = Color.Transparent,
        headlineColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
    ),
    modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
)

private class Field(val label: String, val initial: String, val secret: Boolean = false, val mono: Boolean = false)

@Composable
private fun TextDialog(
    title: String, help: String, fields: List<Field>, confirm: String = "Save",
    onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit,
) {
    val values = remember { mutableStateListOf(*fields.map { it.initial }.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(help, style = MaterialTheme.typography.bodyMedium)
                fields.forEachIndexed { i, f ->
                    OutlinedTextField(
                        value = values[i], onValueChange = { values[i] = it }, label = { Text(f.label) }, singleLine = true,
                        visualTransformation = if (f.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(keyboardType = if (f.secret) KeyboardType.Password else KeyboardType.Uri, autoCorrectEnabled = false),
                        textStyle = if (f.mono) MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(values.toList()); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
