package com.mazzella.ourasync

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import uniffi.oura_core.hrBinsJson
import uniffi.oura_core.summaryJson
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.roundToLong

/**
 * open_health's web dashboard, bundled as assets and served from a fake origin. Its
 * `/api/…` calls are answered on-device from the phone's own oura.db via oura-core, so it
 * works offline. Endpoints that need the desktop server (profile, live HR, key export…)
 * answer 404 and the page shows its own error for them.
 */
class DashboardActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = Client()
        }
        val settingsButton = Button(this).apply {
            text = "Ring"
            setOnClickListener { startActivity(Intent(this@DashboardActivity, MainActivity::class.java)) }
        }
        setContentView(FrameLayout(this).apply {
            // Android 15+ draws edge-to-edge; keep the page clear of the status/nav bars.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(web)
            addView(settingsButton, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END,
            ).apply { setMargins(0, 0, 32, 48) })
        })
        if (Ring.prefs(this).getString("key", null) != null) SyncWorker.schedule(this)
        web.loadUrl("$ORIGIN/")
    }

    override fun onRestart() {
        super.onRestart()
        web.reload() // pick up a sync that ran while we were away
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            if (req.url.host == HOST) return false
            startActivity(Intent(Intent.ACTION_VIEW, req.url)) // external links open in the browser
            return true
        }

        // Runs on a WebView background thread, so blocking on Rust/BLE here is fine.
        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
            val url = req.url
            if (url.host != HOST) return null
            val path = url.path ?: "/"
            return if (path.startsWith("/api/")) api(req.method, path, url) else asset(path)
        }
    }

    private fun api(method: String, path: String, url: Uri): WebResourceResponse {
        val db = Ring.dbPath(this)
        val tz = url.getQueryParameter("tz")?.toDoubleOrNull()?.roundToLong()
            ?: (java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000L)
        return when {
            method == "GET" && path == "/api/summary" ->
                json(200, if (File(db).exists()) summaryJson(db, tz) else """{"error":"no data yet — sync the ring first"}""")
            method == "GET" && path == "/api/hourly-hr" -> json(200, hrBinsJson(db, tz,
                url.getQueryParameter("days")?.toUIntOrNull() ?: 0u,
                url.getQueryParameter("minutes")?.toUIntOrNull() ?: 60u))
            method == "POST" && path == "/api/sync" -> {
                val result = try {
                    runBlocking { Ring.syncAndUpload(this@DashboardActivity) {} }
                    JSONObject().put("ok", true).put("message", "Synced")
                } catch (e: Throwable) {
                    JSONObject().put("ok", false).put("message", e.message ?: e.toString())
                }
                json(200, result.toString())
            }
            else -> json(404, """{"error":"not available in the phone app"}""")
        }
    }

    private fun asset(path: String): WebResourceResponse {
        val name = if (path == "/") "index.html" else path.trimStart('/')
        if (name.contains("..")) return json(404, "{}")
        return try {
            WebResourceResponse(mime(name), "utf-8", assets.open("dashboard/$name"))
        } catch (_: java.io.IOException) {
            WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun json(code: Int, body: String) = WebResourceResponse(
        "application/json", "utf-8", code, if (code == 200) "OK" else "Error", null,
        ByteArrayInputStream(body.toByteArray()),
    )

    private fun mime(name: String) = when (name.substringAfterLast('.')) {
        "html" -> "text/html"
        "js" -> "text/javascript"
        "css" -> "text/css"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    companion object {
        private const val HOST = "dashboard.local"
        private const val ORIGIN = "https://$HOST"
    }
}
