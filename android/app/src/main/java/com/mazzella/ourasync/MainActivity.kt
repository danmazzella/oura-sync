package com.mazzella.ourasync

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = Ring.prefs(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        fun field(hint: String, value: String?) = EditText(this).apply {
            this.hint = hint; setText(value); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }.also(col::addView)
        fun button(label: String, onClick: () -> Unit) = Button(this).apply { text = label; setOnClickListener { onClick() } }.also(col::addView)

        val server = field("Mac mini server, e.g. https://oura.example.com", Ring.server(this))
        val token = field("upload token", p.getString("token", null)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dashUser = field("dashboard username", p.getString("dashUser", null))
        val dashPass = field("dashboard password", p.getString("dashPass", null)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        button("Save server") {
            p.edit()
                .putString("server", server.text.toString().trim())
                .putString("token", token.text.toString().trim())
                .putString("dashUser", dashUser.text.toString().trim())
                .putString("dashPass", dashPass.text.toString())
                .apply()
            log("saved")
        }
        val key = field("existing ring key (hex) — empty mints a new one", null)
        button("Pair reset ring") { launchOp { Ring.pair(this, key.text.toString(), ::log); SyncWorker.schedule(this) } }
        button("Sync now") { launchOp { Ring.syncAndUpload(this, ::log) } }
        button("Enable measurements") { launchOp { Ring.enableMeasurements(this, ::log) } }
        button("Allow background sync") { associateRing() }
        button("Copy key to clipboard") {
            val k = p.getString("key", null) ?: return@button log("not paired")
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ring key", k))
            log("key copied — store it somewhere safe")
        }
        out = TextView(this).apply { setTextIsSelectable(true) }.also(col::addView)
        setContentView(ScrollView(this).apply { addView(col) })

        val need = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        if (need.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(need, 1)
        if (p.getString("key", null) != null) SyncWorker.schedule(this)
    }

    /**
     * Companion-device association: one system prompt, after which Android treats the app
     * as the ring's companion and lets its hourly sync run in the background and in Doze.
     */
    private fun associateRing() {
        val cdm = getSystemService(android.companion.CompanionDeviceManager::class.java)
        if (cdm.myAssociations.isNotEmpty()) return log("background sync already allowed")
        val filter = android.companion.BluetoothLeDeviceFilter.Builder()
            .setScanFilter(android.bluetooth.le.ScanFilter.Builder()
                .setServiceUuid(android.os.ParcelUuid(RingLink.SERVICE)).build())
            .build()
        val request = android.companion.AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
        log("looking for the ring… (take it off and back on if nothing appears)")
        cdm.associate(request, mainExecutor, object : android.companion.CompanionDeviceManager.Callback() {
            override fun onAssociationPending(sender: android.content.IntentSender) {
                startIntentSenderForResult(sender, 2, null, 0, 0, 0)
            }
            override fun onAssociationCreated(info: android.companion.AssociationInfo) {
                log("background sync allowed")
            }
            override fun onFailure(error: CharSequence?) {
                log("couldn't set up background sync: ${error ?: "unknown error"}")
            }
        })
    }

    override fun onResume() {
        super.onResume()
        val p = Ring.prefs(this)
        out.text = ""
        log("ring: ${p.getString("serial", null) ?: "not paired"}")
        p.getLong("lastSync", 0).takeIf { it > 0 }?.let { log("last sync: ${DateFormat.getDateTimeInstance().format(Date(it))}") }
        p.getString("lastBackground", null)?.let { log("last background run: $it") }
        val companion = getSystemService(android.companion.CompanionDeviceManager::class.java).myAssociations.isNotEmpty()
        log(if (companion) "background sync: allowed" else "background sync: not allowed yet — tap \"Allow background sync\"")
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun launchOp(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: Throwable) {
            log("error: ${e.message ?: e}")
        }
    }

    private fun log(line: String) {
        android.util.Log.i("OuraSync", line)
        if (Thread.currentThread() != mainLooper.thread) return runOnUiThread { log(line) }
        out.append(line + "\n")
    }
}
