package com.mazzella.ourasync

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.HttpAuthHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * The Mac mini's dashboard (all computation lives there). The phone only answers the
 * dashboard's Sync button itself, so it means "sync the ring over Bluetooth and upload".
 */
class DashboardActivity : Activity() {
    private lateinit var web: WebView
    private var authTries = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = Client()
        }
        val ringButton = Button(this).apply {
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
            addView(ringButton, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END,
            ).apply { setMargins(0, 0, 32, 48) })
        })
        if (Ring.prefs(this).getString("key", null) != null) SyncWorker.schedule(this)
        load()
    }

    override fun onRestart() {
        super.onRestart()
        load() // server address or login may have changed in the Ring screen
    }

    private fun load() {
        authTries = 0
        web.loadUrl(Ring.server(this) + "/")
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    private inner class Client : WebViewClient() {
        private fun ours(url: Uri) = url.host == Uri.parse(Ring.server(this@DashboardActivity)).host

        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            if (ours(req.url)) return false
            startActivity(Intent(Intent.ACTION_VIEW, req.url)) // external links open in the browser
            return true
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            val p = Ring.prefs(this@DashboardActivity)
            val user = p.getString("dashUser", null)
            val pass = p.getString("dashPass", null)
            if (user.isNullOrEmpty() || pass.isNullOrEmpty() || authTries++ > 0) {
                handler.cancel()
                Toast.makeText(this@DashboardActivity, "Set the dashboard login in Ring settings", Toast.LENGTH_LONG).show()
            } else {
                handler.proceed(user, pass)
            }
        }

        // Runs on a WebView background thread, so blocking on BLE + upload here is fine.
        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
            if (!(ours(req.url) && req.method == "POST" && req.url.path == "/api/sync")) return null
            val result = try {
                runBlocking { Ring.syncAndUpload(this@DashboardActivity) {} }
                JSONObject().put("ok", true).put("message", "Synced and uploaded")
            } catch (e: Throwable) {
                JSONObject().put("ok", false).put("message", e.message ?: e.toString())
            }
            return WebResourceResponse("application/json", "utf-8", 200, "OK", null,
                ByteArrayInputStream(result.toString().toByteArray()))
        }
    }
}
