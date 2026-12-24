package pt.fullsix.btcwhale.data.sources

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.FearGreed
import pt.fullsix.btcwhale.data.Fx
import pt.fullsix.btcwhale.data.StableCoin
import pt.fullsix.btcwhale.data.Stablecoins
import pt.fullsix.btcwhale.data.WhaleAlertFeed
import pt.fullsix.btcwhale.data.WhaleAlertTx

// Port of src/sources/fearGreed.js
// Crypto Fear & Greed Index (alternative.me — free, keyless). 0 = extreme fear, 100 = extreme greed.
object FearGreedSource {
    suspend fun getFearGreed(): FearGreed {
        val j = Http.fetchJson("https://api.alternative.me/fng/?limit=8")
        val data = j.optJSONArray("data") ?: throw Exception("empty fear & greed response")
        if (data.length() == 0) throw Exception("empty fear & greed response")
        fun valueAt(i: Int): Int? =
            if (i < data.length()) data.getJSONObject(i).getString("value").toIntOrNull() else null
        return FearGreed(
            value = valueAt(0) ?: throw Exception("empty fear & greed response"),
            classification = data.getJSONObject(0).getString("value_classification"),
            yesterday = valueAt(1),
            weekAgo = valueAt(7),
        )
    }
}

// Port of src/sources/fx.js
// Live USD→EUR rate. All upstream sources are USD-denominated; display-time conversion happens against this rate.
object FxSource {
    suspend fun getUsdToEur(): Fx {
        try {
            val p = Http.fetchJson("https://mempool.space/api/v1/prices")
            val usd = p.optDouble("USD")
            val eur = p.optDouble("EUR")
            if (!usd.isNaN() && !eur.isNaN() && usd > 0 && eur > 0) return Fx(eur / usd, "mempool.space")
            throw Exception("missing USD/EUR fields")
        } catch (_: Exception) {
            // Fallback: Binance EUR/USDT spot price (~1 EUR in USD)
            val t = Http.fetchJson("https://api.binance.com/api/v3/ticker/price?symbol=EURUSDT")
            return Fx(1 / t.getString("price").toDouble(), "binance EURUSDT")
        }
    }
}

// Port of src/sources/stablecoins.js
// Stablecoin supply tracking (PDF: "Stablecoin Reserves" — minted supply is dry powder waiting to buy).
// Keyless proxy: for a $1-pegged stablecoin, CoinGecko market cap ≈ circulating supply,
// so supply deltas ≈ net mint/burn.
object StablecoinsSource {
    private val COINS = listOf("usd-coin" to "USDC", "tether" to "USDT")

    private suspend fun coinSupply(id: String, symbol: String): StableCoin {
        val url = "https://api.coingecko.com/api/v3/coins/$id/market_chart?vs_currency=usd&days=8&interval=daily"
        val j = Http.fetchJson(url)
        val arr = j.optJSONArray("market_caps") ?: throw Exception("not enough supply history for $symbol")
        val caps = mutableListOf<Double>()
        for (i in 0 until arr.length()) {
            val cap = arr.getJSONArray(i).getDouble(1)
            if (cap > 0) caps.add(cap)
        }
        if (caps.size < 3) throw Exception("not enough supply history for $symbol")
        val now = caps[caps.size - 1]
        val prev1d = caps[caps.size - 2]
        val prev7d = caps[maxOf(0, caps.size - 8)]
        return StableCoin(
            symbol = symbol,
            supplyUsd = now,
            minted1dUsd = now - prev1d,
            minted7dUsd = now - prev7d,
            minted7dPct = (now - prev7d) / prev7d * 100,
        )
    }

    suspend fun getStablecoinSupply(): Stablecoins = supervisorScope {
        val results = COINS.map { (id, sym) -> async { runCatching { coinSupply(id, sym) } } }.awaitAll()
        val coins = results.mapNotNull { it.getOrNull() }
        if (coins.isEmpty()) throw Exception("all stablecoin supply lookups failed")
        Stablecoins(
            coins = coins,
            totalMinted1dUsd = coins.sumOf { it.minted1dUsd },
            totalMinted7dUsd = coins.sumOf { it.minted7dUsd },
        )
    }
}

// Port of src/sources/whaleAlert.js
// Optional: labeled large-transfer feed (requires free API key). Free plan allows ~1h lookback.
object WhaleAlertSource {
    suspend fun getWhaleAlertFeed(apiKey: String): WhaleAlertFeed? {
        if (apiKey.isBlank()) return null
        val start = System.currentTimeMillis() / 1000 - 3590
        val url = "https://api.whale-alert.io/v1/transactions" +
            "?api_key=$apiKey&min_value=10000000&start=$start&currency=btc"
        val json = Http.fetchJson(url)
        val arr = json.optJSONArray("transactions")
        val txs = mutableListOf<WhaleAlertTx>()
        if (arr != null) for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            val from = t.optJSONObject("from")
            val to = t.optJSONObject("to")
            txs.add(
                WhaleAlertTx(
                    hash = t.optString("hash"),
                    btc = t.optDouble("amount", 0.0),
                    usd = t.optDouble("amount_usd", 0.0),
                    time = t.optLong("timestamp") * 1000,
                    from = from?.optString("owner")?.ifBlank { "unknown" } ?: "unknown",
                    fromType = from?.optString("owner_type")?.ifBlank { "unknown" } ?: "unknown",
                    to = to?.optString("owner")?.ifBlank { "unknown" } ?: "unknown",
                    toType = to?.optString("owner_type")?.ifBlank { "unknown" } ?: "unknown",
                )
            )
        }
        var inflowBtc = 0.0
        var outflowBtc = 0.0
        for (t in txs) {
            val toEx = t.toType == "exchange"
            val fromEx = t.fromType == "exchange"
            if (toEx && !fromEx) inflowBtc += t.btc
            else if (fromEx && !toEx) outflowBtc += t.btc
        }
        return WhaleAlertFeed(txs, inflowBtc, outflowBtc, 1.0)
    }
}
