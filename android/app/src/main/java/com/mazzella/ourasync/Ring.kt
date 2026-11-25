package com.mazzella.ourasync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.oura_core.SyncProgressListener
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

/** Pair, sync and upload. One operation at a time across the UI and the background worker. */
object Ring {
    private val busy = Mutex()
    private const val UPLOAD_BATCH = 2000

    fun prefs(ctx: Context) = ctx.getSharedPreferences("ring", Context.MODE_PRIVATE)

    /** The Mac mini's base URL: dashboard at `/`, uploads at `/upload/events`. */
    fun server(ctx: Context): String =
        prefs(ctx).getString("server", null)?.trim()?.trimEnd('/')?.removeSuffix("/upload")?.ifEmpty { null }
            ?: "https://oura.example.com"
    fun dbPath(ctx: Context) = File(ctx.filesDir, "oura.db").path

    /** Adopt a factory-reset ring. Reuses [existingKey] (hex) if given, else mints one. Returns the key. */
    suspend fun pair(ctx: Context, existingKey: String?, log: (String) -> Unit): String = busy.withLock {
        log("scanning for a ring…")
        val device = RingLink.scan(ctx)
        val link = RingLink.open(ctx, device, bond = true, log)
        try {
            val r = link.session.pair(existingKey?.trim()?.lowercase()?.ifEmpty { null })
            // The ring never hands the key back: persist before anything else can fail.
            prefs(ctx).edit()
                .putString("key", r.keyHex).putString("address", device.address).putString("serial", r.serial)
                .commit()
            log("paired ${r.serial} (${if (r.minted) "new key" else "existing key"})")
            // A self-paired ring measures nothing until these are on.
            try {
                link.session.enableMeasurements(r.keyHex).lines().forEach(log)
            } catch (e: Throwable) {
                log("couldn't enable measurements (${e.message}); use the button to retry")
            }
            r.keyHex
        } finally {
            link.close("done")
        }
    }

    /** Turn on every data-producing ring feature (all off after a self-pairing). */
    suspend fun enableMeasurements(ctx: Context, log: (String) -> Unit) = busy.withLock {
        val p = prefs(ctx)
        val key = p.getString("key", null) ?: error("not paired")
        val address = p.getString("address", null) ?: error("not paired")
        val link = RingLink.open(ctx, RingLink.adapter(ctx).getRemoteDevice(address), bond = false, log)
        try {
            link.session.enableMeasurements(key).lines().forEach(log)
        } finally {
            link.close("done")
        }
    }

    /** Sync the ring into the phone's DB, then upload anything the server hasn't seen. */
    suspend fun syncAndUpload(ctx: Context, log: (String) -> Unit) = busy.withLock {
        val p = prefs(ctx)
        val key = p.getString("key", null) ?: error("not paired")
        val address = p.getString("address", null) ?: error("not paired")
        val link = RingLink.open(ctx, RingLink.adapter(ctx).getRemoteDevice(address), bond = false, log)
        try {
            val r = link.session.sync(dbPath(ctx), key, object : SyncProgressListener {
                override fun onProgress(stage: String, bytesLeft: ULong, eventsSynced: UInt) {
                    if (stage == "sync") log("synced $eventsSynced events, ${bytesLeft / 1024u} KB left")
                }
            })
            p.edit().putLong("lastSync", System.currentTimeMillis()).apply()
            log("sync done: ${r.eventsSynced} events, ${r.inserted} new")
        } finally {
            link.close("done")
        }
        upload(ctx, log)
    }

    /**
     * Send events with id > the last acknowledged id, in batches. The server inserts with
     * INSERT OR IGNORE on the store's natural key, so a resend after a lost response is harmless.
     */
    private suspend fun upload(ctx: Context, log: (String) -> Unit) = withContext(Dispatchers.IO) {
        val p = prefs(ctx)
        val server = server(ctx)
        val token = p.getString("token", null) ?: return@withContext log("no upload token set; skipping upload")
        SQLiteDatabase.openDatabase(dbPath(ctx), null, SQLiteDatabase.OPEN_READONLY).use { db ->
            var after = p.getLong("uploadedId", 0)
            val maxId = db.rawQuery("SELECT COALESCE(MAX(id), 0) FROM events", null).use { it.moveToFirst(); it.getLong(0) }
            if (maxId < after) after = 0 // phone DB was recreated; resend everything (deduped server-side)
            var sent = 0
            while (true) {
                val events = JSONArray()
                var last = after
                db.rawQuery(
                    "SELECT id, serial, tag, name, ring_timestamp, body, decoded_json, captured_unix FROM events WHERE id > ? ORDER BY id LIMIT $UPLOAD_BATCH",
                    arrayOf(after.toString()),
                ).use { c ->
                    while (c.moveToNext()) {
                        last = c.getLong(0)
                        events.put(JSONObject()
                            .put("serial", c.getString(1)).put("tag", c.getInt(2)).put("name", c.getString(3))
                            .put("ring_timestamp", c.getLong(4))
                            .put("body", Base64.encodeToString(c.getBlob(5), Base64.NO_WRAP))
                            .put("decoded_json", if (c.isNull(6)) JSONObject.NULL else c.getString(6))
                            .put("captured_unix", c.getLong(7)))
                    }
                }
                if (events.length() == 0) break
                val device = JSONArray()
                db.rawQuery("SELECT serial, hardware_id, firmware, api_version, mac, updated_unix FROM device", null).use { c ->
                    while (c.moveToNext()) device.put(JSONObject()
                        .put("serial", c.getString(0)).put("hardware_id", c.getString(1)).put("firmware", c.getString(2))
                        .put("api_version", c.getString(3)).put("mac", c.getString(4)).put("updated_unix", c.getLong(5)))
                }
                post("$server/upload/events", token, JSONObject().put("device", device).put("events", events))
                after = last
                sent += events.length()
                p.edit().putLong("uploadedId", after).apply()
            }
            log(if (sent == 0) "server already up to date" else "uploaded $sent events")
        }
    }

    private fun post(url: String, token: String, body: JSONObject) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Content-Encoding", "gzip")
            GZIPOutputStream(conn.outputStream).use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code != 200) {
                val msg = conn.errorStream?.bufferedReader()?.readText()?.trim()
                error("upload failed: HTTP $code ${msg.orEmpty()}")
            }
        } finally {
            conn.disconnect()
        }
    }
}
