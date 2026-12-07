package com.example.socialblock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * v1.13.3: életjel a szervernek 30 percenként. A telefon az irányadó: a gép csak akkor tilt, ha a telefon
 * az utóbbi 90 percben megerősítette az állapotát (vagy a mostani sáv kezdete előtt / alatt). Minden életjel a
 * telefon TELJES aktuális állapotát küldi fel (INAKTÍV / üres sáv is), így a szerveren nem maradhat régi állapot.
 * Két csatorna: WorkManager (újraindítás után is) + AlarmManager „allowWhileIdle” (alvó/Doze állapotban is).
 */
class HeartbeatWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        SyncManager.syncBlocking(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "socialock-heartbeat"
        private const val ALARM_MS = 30 * 60_000L

        fun schedule(ctx: Context) {
            try {
                val req = PeriodicWorkRequestBuilder<HeartbeatWorker>(30, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(ctx.applicationContext)
                    .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
            } catch (_: Throwable) {}
            scheduleAlarm(ctx)
        }

        fun scheduleAlarm(ctx: Context) {
            try {
                val app = ctx.applicationContext
                val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(app, 7301, Intent(app, HeartbeatAlarmReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ALARM_MS, pi)
            } catch (_: Throwable) {}
        }
    }
}

/** v1.13.3: Doze-ban is lefutó életjel; minden futáskor újraütemezi magát. */
class HeartbeatAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        HeartbeatWorker.scheduleAlarm(app)
        val pending = goAsync()
        thread(name = "socialock-beat") {
            try { SyncManager.syncBlocking(app) } finally { pending.finish() }
        }
    }
}
