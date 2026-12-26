package pt.fullsix.btcwhale.core

import android.content.Context
import android.content.SharedPreferences
import pt.fullsix.btcwhale.BuildConfig

/**
 * App configuration — port of src/config.js. Defaults match the Node app;
 * values are user-editable in the Settings screen and stored in SharedPreferences.
 */
data class Config(
    // On-chain whale discovery
    val whaleMinBtc: Double = 100.0,     // single-tx size that counts as a whale move
    val lookbackHours: Double = 24.0,    // discovery window
    val maxTxDetails: Int = 15,          // how many txs to fetch full details for
    val fallbackBlocks: Int = 6,         // blocks to scan when Blockchair is unavailable (~10 min each)
    val dormantYears: Double = 2.0,      // input age that counts as "dormant coins"
    val dormantCheckTxs: Int = 6,        // how many top txs get an input-age check

    // Market structure
    val largeTradeUsd: Double = 250_000.0, // single market trade that counts as institutional-sized
    val wallRangePct: Double = 5.0,        // how far from mid-price to scan for limit walls

    // Runtime
    val refreshSec: Int = 120,

    // Display currency: EUR (converted from USD sources at the live rate) or USD
    val currency: String = "EUR",

    // Telegram Whale Alert channel (public web preview, no credentials needed)
    val telegramChannel: String = "whale_alert_io",
    val telegramPollSec: Int = 30,

    // AI insights via Google Gemini (skipped when no key)
    val geminiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash",
    // Regenerate the AI insight at most this often — every dashboard refresh
    // would burn through API credits for near-identical data.
    val aiRefreshMin: Int = 15,

    // Optional keyed sources (left empty = source skipped)
    val whaleAlertKey: String = "",

    // Background monitoring (the Android equivalent of --watch)
    val watchEnabled: Boolean = true,
    // Single labeled transfer (BTC) big enough to notify about
    val watchMinBtc: Double = 500.0,
) {
    companion object {
        private fun prefs(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences("whale_config", Context.MODE_PRIVATE)

        fun load(ctx: Context): Config {
            val p = prefs(ctx)
            val d = Config()
            fun num(key: String, dflt: Double): Double {
                val v = p.getString(key, null)?.toDoubleOrNull()
                return if (v != null && v > 0) v else dflt
            }
            fun int(key: String, dflt: Int): Int {
                val v = p.getString(key, null)?.toIntOrNull()
                return if (v != null && v > 0) v else dflt
            }
            return Config(
                whaleMinBtc = num("whale_min_btc", d.whaleMinBtc),
                lookbackHours = num("lookback_hours", d.lookbackHours),
                maxTxDetails = int("max_tx_details", d.maxTxDetails),
                fallbackBlocks = int("fallback_blocks", d.fallbackBlocks),
                dormantYears = num("dormant_years", d.dormantYears),
                dormantCheckTxs = int("dormant_check_txs", d.dormantCheckTxs),
                largeTradeUsd = num("large_trade_usd", d.largeTradeUsd),
                wallRangePct = num("wall_range_pct", d.wallRangePct),
                refreshSec = int("refresh_sec", d.refreshSec),
                currency = (p.getString("currency", d.currency) ?: d.currency).uppercase(),
                telegramChannel = p.getString("telegram_channel", d.telegramChannel)?.ifBlank { d.telegramChannel } ?: d.telegramChannel,
                telegramPollSec = int("telegram_poll_sec", d.telegramPollSec),
                // Empty pref falls back to the build-time default from local.properties.
                geminiKey = (p.getString("gemini_key", "") ?: "").ifBlank { BuildConfig.GEMINI_API_KEY },
                geminiModel = p.getString("gemini_model", d.geminiModel)?.ifBlank { d.geminiModel } ?: d.geminiModel,
                aiRefreshMin = int("ai_refresh_min", d.aiRefreshMin),
                whaleAlertKey = (p.getString("whale_alert_key", "") ?: "").ifBlank { BuildConfig.WHALE_ALERT_API_KEY },
                // v2 key: watch became on-by-default; older saves wrote "watch_enabled"
                watchEnabled = p.getBoolean("watch_enabled_v2", true),
                watchMinBtc = num("watch_min_btc", d.watchMinBtc),
            )
        }

        fun save(ctx: Context, c: Config) {
            prefs(ctx).edit()
                .putString("whale_min_btc", c.whaleMinBtc.toString())
                .putString("lookback_hours", c.lookbackHours.toString())
                .putString("max_tx_details", c.maxTxDetails.toString())
                .putString("fallback_blocks", c.fallbackBlocks.toString())
                .putString("dormant_years", c.dormantYears.toString())
                .putString("dormant_check_txs", c.dormantCheckTxs.toString())
                .putString("large_trade_usd", c.largeTradeUsd.toString())
                .putString("wall_range_pct", c.wallRangePct.toString())
                .putString("refresh_sec", c.refreshSec.toString())
                .putString("currency", c.currency)
                .putString("telegram_channel", c.telegramChannel)
                .putString("telegram_poll_sec", c.telegramPollSec.toString())
                .putString("gemini_key", c.geminiKey)
                .putString("gemini_model", c.geminiModel)
                .putString("ai_refresh_min", c.aiRefreshMin.toString())
                .putString("whale_alert_key", c.whaleAlertKey)
                .putBoolean("watch_enabled_v2", c.watchEnabled)
                .putString("watch_min_btc", c.watchMinBtc.toString())
                .apply()
        }
    }
}
