package pt.fullsix.btcwhale

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.Exchanges
import pt.fullsix.btcwhale.work.WatchWorker

class WhaleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Exchanges.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WHALE_ALERTS,
                "Whale alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "Significant BTC transfers from the Whale Alert feed" }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_INSIGHTS,
                "Market insights",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "Overall market bias shifts from the signal analyzer" }
        )
        // Background watch runs by default; the worker no-ops when disabled in Settings.
        if (Config.load(this).watchEnabled) WatchWorker.schedule(this)
    }

    companion object {
        const val CHANNEL_WHALE_ALERTS = "whale_alerts"
        const val CHANNEL_INSIGHTS = "insights"
    }
}
