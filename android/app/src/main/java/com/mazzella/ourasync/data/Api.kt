package com.mazzella.ourasync.data

import android.content.Context
import android.util.Base64
import com.mazzella.ourasync.Ring
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone

/** Reads the Mac mini's dashboard API (the server computes everything; the app only displays). */
object Api {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun tzHours(): Double = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000.0

    suspend fun summary(ctx: Context): Summary =
        json.decodeFromString(Summary.serializer(), get(ctx, "/api/summary?tz=${tzHours()}", cache = "summary.json"))

    suspend fun heartRate(ctx: Context, minutes: Int = 15): HrBins =
        json.decodeFromString(HrBins.serializer(), get(ctx, "/api/hourly-hr?minutes=$minutes&days=2&tz=${tzHours()}"))

    /** The last summary we fetched, so the app opens instantly and works offline. */
    fun cachedSummary(ctx: Context): Summary? = try {
        File(ctx.cacheDir, "summary.json").takeIf { it.exists() }
            ?.let { json.decodeFromString(Summary.serializer(), it.readText()) }
    } catch (_: Exception) {
        null
    }

    private suspend fun get(ctx: Context, path: String, cache: String? = null): String = withContext(Dispatchers.IO) {
        val p = Ring.prefs(ctx)
        val user = p.getString("dashUser", null)
        val pass = p.getString("dashPass", null)
        if (user.isNullOrEmpty() || pass.isNullOrEmpty()) error("Set the dashboard login in Ring settings")
        val conn = URL(Ring.server(ctx) + path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 120_000 // the first summary after new data can take a while to compute
            conn.setRequestProperty("Authorization",
                "Basic " + Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP))
            when (val code = conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().readText().also { body ->
                    if (cache != null) File(ctx.cacheDir, cache).writeText(body)
                }
                401 -> error("Dashboard login rejected — check it in Ring settings")
                else -> error("Server error $code")
            }
        } finally {
            conn.disconnect()
        }
    }
}
