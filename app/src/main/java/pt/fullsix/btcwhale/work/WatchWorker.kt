package pt.fullsix.btcwhale.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import pt.fullsix.btcwhale.MainActivity
import pt.fullsix.btcwhale.WhaleApp
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.sources.Telegram
import pt.fullsix.btcwhale.insights.Fmt
import java.util.concurrent.TimeUnit

/**
 * Background monitoring — the Android equivalent of `npm run watch`:
 * polls the public Whale Alert Telegram feed and raises a notification for
 * new labeled BTC transfers.
 */
class WatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val config = Config.load(ctx)
        if (!config.watchEnabled) return Result.success()

        val feed = try {
            Telegram.getFeed(config.telegramChannel)
        } catch (_: Exception) {
            return Result.retry()
        }

        val prefs = ctx.getSharedPreferences("whale_watch", Context.MODE_PRIVATE)
        val lastSeen = prefs.getLong("last_seen_id", -1)
        val fresh = feed.messages.filter { it.id > lastSeen && it.event?.kind?.startsWith("btc-") == true }
        val maxId = feed.messages.maxOfOrNull { it.id } ?: lastSeen
        prefs.edit().putLong("last_seen_id", maxId).apply()

        // First run only records the watermark — no notification backlog spam.
        if (lastSeen >= 0 && fresh.isNotEmpty()) notify(ctx, fresh.size, fresh.last().text, feed.netflow.netBtc)
        return Result.success()
    }

    private fun notify(ctx: Context, count: Int, latestText: String, netBtc: Double) {
        if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val intent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, WhaleApp.CHANNEL_WHALE_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("🐋 $count new whale transfer${if (count > 1) "s" else ""}")
            .setContentText(latestText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$latestText\n\nNet flow to exchanges in view: ${Fmt.fmtInt(netBtc)} BTC")
            )
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(1001, n)
    }

    companion object {
        private const val WORK_NAME = "whale_watch"

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME)
        }
    }
}
