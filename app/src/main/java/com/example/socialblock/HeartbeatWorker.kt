package com.example.socialblock

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * v1.13.1: életjel a szervernek. Ha a telefon 24 óráig nem jelentkezik (pl. az appot törölték),
 * a számítógépes modul felengedi a tiltást, 30 nap után pedig a szerver törli a fiókot.
 * Csak akkor fut, ha a szinkron be van kapcsolva; új adatot nem küld, csak a meglévő szabályokat.
 */
class HeartbeatWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        SyncManager.syncIfNeeded(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "socialock-heartbeat"

        fun schedule(ctx: Context) {
            try {
                val req = PeriodicWorkRequestBuilder<HeartbeatWorker>(4, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(ctx.applicationContext)
                    .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
            } catch (_: Throwable) {}
        }
    }
}
