package com.xterra.helmcompanion.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xterra.helmcompanion.MainActivity
import com.xterra.helmcompanion.net.HelmApi
import com.xterra.helmcompanion.net.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Background threshold alerts. The companion is otherwise a foreground-only
 * read view; this is the one piece that runs when the app is closed. A
 * [WorkManager] periodic job wakes ~every 15 min, fetches the same status
 * snapshot the UI polls, and raises a *local* notification when a value
 * crosses into a bad state. No push transport, no head-unit changes, no new
 * network destinations — just the existing WG-only status API.
 *
 * Chosen deliberately over a foreground service (no permanent notification /
 * battery cost) and over server push (no FCM/Google, keeps the vehicle's
 * traffic quiet). Trade-off: ~15-min latency and it only fires while the phone
 * can reach the head unit over WG — fine for the slow-moving house battery and
 * pack temperature this guards.
 */

/** Threshold keys, persisted in the shared "helm" prefs (same store as host). */
object AlertPrefs {
    const val STORE = "helm"
    const val ENABLED = "alerts_enabled"
    const val SOC = "alert_soc"          // notify at/below this SOC %
    const val TEMP_HI = "alert_temp_hi"  // notify at/above this pack °C
    const val TEMP_LO = "alert_temp_lo"  // notify at/below this pack °C
    const val DEF_SOC = 20
    const val DEF_HI = 45
    const val DEF_LO = 0
}

object Notifier {
    private const val CH = "helm_alerts"

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val ch = NotificationChannel(CH, "Vehicle alerts", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "House battery + pack-temperature warnings from the head unit" }
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(ch)
    }

    /** Post an alert. No-ops silently if POST_NOTIFICATIONS isn't granted. */
    fun post(ctx: Context, id: Int, title: String, text: String) {
        ensureChannel(ctx)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }
}

object AlertEngine {
    /** Evaluate thresholds against a snapshot and fire on crossings only. */
    fun evaluate(ctx: Context, prefs: SharedPreferences, s: Snapshot) {
        val b = s.battery ?: return
        if (!b.connected) return   // BLE link down — no trustworthy reading

        val socTh = prefs.getInt(AlertPrefs.SOC, AlertPrefs.DEF_SOC)
        cross(ctx, prefs, "soc", b.socPct <= socTh, ID_SOC,
            "House battery low", "${b.socPct}% · at/below $socTh%")

        val hi = prefs.getInt(AlertPrefs.TEMP_HI, AlertPrefs.DEF_HI)
        val lo = prefs.getInt(AlertPrefs.TEMP_LO, AlertPrefs.DEF_LO)
        b.tempC?.let { t ->
            cross(ctx, prefs, "packtemp", t >= hi || t <= lo, ID_TEMP,
                "Pack temp out of range", "%.0f °C · safe %d–%d °C".format(t, lo, hi))
        }
    }

    /**
     * Notify only on the transition *into* the bad state; re-arm once the value
     * recovers. Without this the 15-min job would re-notify every cycle while a
     * value sits below threshold.
     */
    private fun cross(ctx: Context, prefs: SharedPreferences, key: String,
                      bad: Boolean, id: Int, title: String, text: String) {
        val flag = "alerted_$key"
        val was = prefs.getBoolean(flag, false)
        if (bad && !was) {
            Notifier.post(ctx, id, title, text)
            prefs.edit().putBoolean(flag, true).apply()
        } else if (!bad && was) {
            prefs.edit().putBoolean(flag, false).apply()
        }
    }

    private const val ID_SOC = 1
    private const val ID_TEMP = 2
}

class AlertWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(AlertPrefs.STORE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(AlertPrefs.ENABLED, false)) return Result.success()
        val host = prefs.getString("host", MainActivity.DEFAULT_HOST) ?: return Result.success()
        val snap = withContext(Dispatchers.IO) {
            runCatching { HelmApi.fetchOnce(host) }.getOrNull()
        } ?: return Result.retry()   // off-VPN / head unit down — back off and retry
        AlertEngine.evaluate(applicationContext, prefs, snap)
        return Result.success()
    }
}

object AlertScheduler {
    private const val WORK = "helm_alerts"

    /** (Re)schedule or cancel the periodic check to match the enabled flag. */
    fun apply(ctx: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (!enabled) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .build()
        // UPDATE so threshold edits re-use the same unique job without a reset.
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}
