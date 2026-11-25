package com.mazzella.ourasync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/** Hourly background sync + upload. Failures (ring out of range, off home Wi-Fi) just wait for the next run. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (Ring.prefs(applicationContext).getString("key", null) == null) return Result.success()
        var last = ""
        val outcome = try {
            Ring.syncAndUpload(applicationContext) { last = it; android.util.Log.i("OuraSync", "bg: $it") }
            "ok: $last"
        } catch (e: Throwable) {
            "failed: ${e.message ?: e}"
        }
        Ring.prefs(applicationContext).edit()
            .putString("lastBackground", "${DateFormat.getDateTimeInstance().format(Date())} — $outcome").apply()
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "ring-sync", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).build(),
            )
        }
    }
}
