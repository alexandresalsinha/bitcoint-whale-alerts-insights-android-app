package pt.fullsix.btcwhale.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import pt.fullsix.btcwhale.MainActivity
import pt.fullsix.btcwhale.WhaleApp
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.Collect
import pt.fullsix.btcwhale.data.Overall
import pt.fullsix.btcwhale.data.TgMessage
import pt.fullsix.btcwhale.data.sources.Telegram
import pt.fullsix.btcwhale.insights.Fmt
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Background monitoring — the Android equivalent of `npm run watch`.
 * Every ~15 minutes (WorkManager's floor for periodic work) it:
 *  1. polls the public Whale Alert Telegram feed and notifies about significant
 *     labeled BTC transfers (≥ watchMinBtc), and
 *  2. collects a full snapshot (without the Gemini call — no credits burned in
 *     the background) and notifies when the overall market bias label shifts.
 */
class WatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val config = Config.load(ctx)
        if (!config.watchEnabled) return Result.success()
        val prefs = ctx.getSharedPreferences("whale_watch", Context.MODE_PRIVATE)
        val summary = StringBuilder()

        // ── 1. Significant whale movements (Telegram Whale Alert feed) ──────
        try {
            val feed = Telegram.getFeed(config.telegramChannel)
            val lastSeen = prefs.getLong("last_seen_id", -1)
            val maxId = feed.messages.maxOfOrNull { it.id } ?: lastSeen
            prefs.edit().putLong("last_seen_id", maxId).apply()
            val significant = feed.messages.filter { m ->
                m.id > lastSeen &&
                    m.event?.kind?.startsWith("btc-") == true &&
                    m.event.amount >= config.watchMinBtc
            }
            Log.i(TAG, "movements: ${feed.messages.size} msgs, ${significant.size} significant ≥${config.watchMinBtc} BTC (lastSeen=$lastSeen)")
            summary.append("${significant.size} transfer(s) ≥${Fmt.fmtInt(config.watchMinBtc)} BTC")
            // First run only records the watermark — no notification backlog spam.
            if (lastSeen >= 0 && significant.isNotEmpty()) notifyMovements(ctx, significant)
        } catch (e: Exception) {
            Log.w(TAG, "movement watch failed", e)
            summary.append("feed error")
        }

        // ── 2. Important insights (bias label shift or a big score jump) ─────
        try {
            // Blank key = skip Gemini: background checks must not burn AI credits.
            val snapshot = Collect.collectSnapshot(ctx, config.copy(geminiKey = ""))
            val o = snapshot.insights.overall
            val prevLabel = prefs.getString("last_bias_label", null)
            val prevScore = prefs.getInt("last_bias_score", 0)
            Log.i(TAG, "insights: bias ${o.label} (${o.score}) prev=$prevLabel ($prevScore) coverage=${o.confidencePct}%")
            summary.append(" · bias ${o.label} (${if (o.score >= 0) "+" else ""}${o.score})")
            val shifted = prevLabel != null && (prevLabel != o.label || abs(o.score - prevScore) >= 25)
            if (shifted) {
                val topSignals = snapshot.insights.signals
                    .filter { it.available && it.score != 0.0 }
                    .sortedByDescending { abs(it.score * it.weight) }
                    .take(2)
                notifyInsight(ctx, o, prevLabel!!, prevScore, topSignals.map { "${it.name}: ${it.direction}" })
            }
            // Only move the baseline when we notified (or on first run), so slow
            // drifts accumulate toward the jump threshold instead of resetting every 15 min.
            if (prevLabel == null || shifted) {
                prefs.edit().putString("last_bias_label", o.label).putInt("last_bias_score", o.score).apply()
            }
        } catch (e: Exception) {
            Log.w(TAG, "insight watch failed", e)
            summary.append(" · snapshot error")
        }

        if (!canNotify(ctx)) summary.append(" · notifications blocked!")
        prefs.edit()
            .putLong("last_run_at", System.currentTimeMillis())
            .putString("last_run_summary", summary.toString())
            .apply()
        return Result.success()
    }

    private fun canNotify(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun contentIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notifyMovements(ctx: Context, events: List<TgMessage>) {
        if (!canNotify(ctx)) return
        val newest = events.sortedByDescending { it.id }
        val lines = newest.take(4).joinToString("\n") { it.text }
        val n = NotificationCompat.Builder(ctx, WhaleApp.CHANNEL_WHALE_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("🐋 ${events.size} significant whale transfer${if (events.size > 1) "s" else ""}")
            .setContentText(newest.first().text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines))
            .setContentIntent(contentIntent(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_MOVEMENTS, n)
    }

    private fun notifyInsight(
        ctx: Context,
        o: Overall,
        prevLabel: String,
        prevScore: Int,
        topSignals: List<String>,
    ) {
        if (!canNotify(ctx)) return
        val score = "${if (o.score >= 0) "+" else ""}${o.score}"
        val prev = "$prevLabel (${if (prevScore >= 0) "+" else ""}$prevScore)"
        val body = "was $prev · ${o.confidencePct}% data coverage"
        val big = (listOf(body) + topSignals).joinToString("\n")
        val n = NotificationCompat.Builder(ctx, WhaleApp.CHANNEL_INSIGHTS)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("📊 Market bias now ${o.label} ($score)")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setContentIntent(contentIntent(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_INSIGHTS, n)
    }

    companion object {
        private const val TAG = "WhaleWatch"
        private const val WORK_NAME = "whale_watch"
        private const val NOTIF_MOVEMENTS = 1001
        private const val NOTIF_INSIGHTS = 1002

        fun schedule(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, periodic)
            // Kick off one check right away so the watermark/bias baseline is set
            // without waiting for the first periodic slot.
            val now = OneTimeWorkRequestBuilder<WatchWorker>().setConstraints(constraints).build()
            WorkManager.getInstance(ctx)
                .enqueueUniqueWork("${WORK_NAME}_now", ExistingWorkPolicy.REPLACE, now)
        }

        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME)
            WorkManager.getInstance(ctx).cancelUniqueWork("${WORK_NAME}_now")
        }
    }
}
