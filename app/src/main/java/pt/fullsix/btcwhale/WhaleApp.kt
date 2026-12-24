package pt.fullsix.btcwhale

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import pt.fullsix.btcwhale.data.Exchanges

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
            ).apply { description = "New large BTC transfers from the Whale Alert feed" }
        )
    }

    companion object {
        const val CHANNEL_WHALE_ALERTS = "whale_alerts"
    }
}
