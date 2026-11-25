package com.mazzella.ourasync

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.mazzella.ourasync.data.Api
import com.mazzella.ourasync.data.HrBins
import com.mazzella.ourasync.data.Summary
import com.mazzella.ourasync.ui.ActivityScreen
import com.mazzella.ourasync.ui.HealthTheme
import com.mazzella.ourasync.ui.HeartScreen
import com.mazzella.ourasync.ui.SleepScreen
import com.mazzella.ourasync.ui.Tab
import com.mazzella.ourasync.ui.TodayScreen
import com.mazzella.ourasync.ui.TrendsScreen
import kotlinx.coroutines.launch

/** The app's home: native health screens rendered from the Mac mini's data. */
class HomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Ring.prefs(this).getString("key", null) != null) SyncWorker.schedule(this)
        setContent { HealthTheme { Home() } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Home() {
        var tab by remember { mutableStateOf(Tab.Today) }
        var summary by remember { mutableStateOf(Api.cachedSummary(this)) }
        var hr by remember { mutableStateOf<HrBins?>(null) }
        var busy by remember { mutableStateOf(false) }
        val snack = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        // Snackbars suspend until dismissed, so show them without holding up the refresh.
        fun say(msg: String) { scope.launch { snack.showSnackbar(msg) } }

        suspend fun fetch() {
            try {
                summary = Api.summary(this)
                hr = runCatching { Api.heartRate(this) }.getOrNull()
                summary?.error?.let { say("Server: $it") }
            } catch (e: Exception) {
                say(e.message ?: "Couldn't reach the server")
            }
        }

        /** Pull the ring over Bluetooth, upload, then refresh from the server. */
        fun syncAll() = scope.launch {
            if (busy) return@launch
            busy = true
            if (Ring.prefs(this@HomeActivity).getString("key", null) != null) {
                try {
                    Ring.syncAndUpload(this@HomeActivity) {}
                } catch (e: Exception) {
                    say("Ring sync failed: ${e.message}")
                }
            }
            fetch()
            busy = false
        }

        LaunchedEffect(Unit) { busy = true; fetch(); busy = false }

        val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            topBar = {
                LargeTopAppBar(
                    title = { Text(tab.label) },
                    actions = {
                        if (busy) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = { syncAll() }) { Icon(Icons.Filled.Sync, "Sync ring") }
                        IconButton(onClick = { startActivity(Intent(this@HomeActivity, SettingsActivity::class.java)) }) {
                            Icon(Icons.Filled.Settings, "Ring settings")
                        }
                    },
                    scrollBehavior = scroll,
                )
            },
            bottomBar = {
                NavigationBar {
                    for (t in Tab.entries) NavigationBarItem(
                        selected = tab == t, onClick = { tab = t }, label = { Text(t.label) },
                        icon = { Icon(when (t) {
                            Tab.Today -> Icons.Filled.Home
                            Tab.Sleep -> Icons.Filled.Bedtime
                            Tab.Activity -> Icons.AutoMirrored.Filled.DirectionsWalk
                            Tab.Heart -> Icons.Filled.Favorite
                            Tab.Trends -> Icons.Filled.Insights
                        }, null) },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snack) },
        ) { padding ->
            PullToRefreshBox(isRefreshing = busy, onRefresh = { syncAll() }, modifier = Modifier.fillMaxSize()) {
                val s = summary
                if (s == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (busy) CircularProgressIndicator() else Text("Pull down to load your data")
                    }
                } else when (tab) {
                    Tab.Today -> TodayScreen(s, padding) { tab = it }
                    Tab.Sleep -> SleepScreen(s, padding)
                    Tab.Activity -> ActivityScreen(s, padding)
                    Tab.Heart -> HeartScreen(s, hr, padding)
                    Tab.Trends -> TrendsScreen(s, padding)
                }
            }
        }
    }
}
