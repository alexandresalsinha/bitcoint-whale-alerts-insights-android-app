package pt.fullsix.btcwhale.data.sources

import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.LargeTrades
import pt.fullsix.btcwhale.data.OrderBook
import pt.fullsix.btcwhale.data.Ticker
import pt.fullsix.btcwhale.data.Wall
import kotlin.math.abs
import kotlin.math.max

// Port of src/sources/binanceSpot.js
object BinanceSpot {
    private const val BASE = "https://api.binance.com"
    private const val SYMBOL = "BTCUSDT"

    suspend fun getTicker(): Ticker {
        val t = Http.fetchJson("$BASE/api/v3/ticker/24hr?symbol=$SYMBOL")
        return Ticker(
            price = t.getString("lastPrice").toDouble(),
            change24hPct = t.getString("priceChangePercent").toDouble(),
            volume24hBtc = t.getString("volume").toDouble(),
        )
    }

    private data class Level(val price: Double, val btc: Double)

    // Scan the order book for resting limit walls (PDF section 3B: "Spot Depth Chart & Large Limit Walls").
    suspend fun getDepthWalls(rangePct: Double = 5.0, topN: Int = 4): OrderBook {
        val d = Http.fetchJson("$BASE/api/v3/depth?symbol=$SYMBOL&limit=1000")
        fun levels(key: String): List<Level> {
            val arr = d.getJSONArray(key)
            return (0 until arr.length()).map { i ->
                val l = arr.getJSONArray(i)
                Level(l.getString(0).toDouble(), l.getString(1).toDouble())
            }
        }
        val bids = levels("bids")
        val asks = levels("asks")
        if (bids.isEmpty() || asks.isEmpty()) throw Exception("empty order book")
        val mid = (bids[0].price + asks[0].price) / 2

        fun inRange(lvls: List<Level>) = lvls.filter { abs(it.price - mid) / mid <= rangePct / 100 }
        val bidsR = inRange(bids)
        val asksR = inRange(asks)

        val sizes = (bidsR + asksR).map { it.btc }.sorted()
        val median = if (sizes.isNotEmpty()) sizes[sizes.size / 2] else 0.0
        // A "wall" is a single level dramatically larger than typical book depth.
        val threshold = max(15.0, median * 10)

        fun pickWalls(lvls: List<Level>): List<Wall> = lvls
            .filter { it.btc >= threshold }
            .sortedByDescending { it.btc }
            .take(topN)
            .map { Wall(it.price, it.btc, it.btc * it.price, (it.price - mid) / mid * 100) }

        fun near(lvls: List<Level>, pct: Double) = lvls.filter { abs(it.price - mid) / mid <= pct / 100 }

        return OrderBook(
            midPrice = mid,
            wallThresholdBtc = threshold,
            buyWalls = pickWalls(bidsR),
            sellWalls = pickWalls(asksR),
            bidDepth2PctBtc = near(bidsR, 2.0).sumOf { it.btc },
            askDepth2PctBtc = near(asksR, 2.0).sumOf { it.btc },
        )
    }

    // Recent large taker trades (PDF section 3C: market trades feed, TWAP detection heuristic).
    suspend fun getLargeTrades(minUsd: Double): LargeTrades? {
        val trades = Http.fetchJsonArray("$BASE/api/v3/aggTrades?symbol=$SYMBOL&limit=1000")
        if (trades.length() == 0) return null
        val windowMs = trades.getJSONObject(trades.length() - 1).getLong("T") - trades.getJSONObject(0).getLong("T")
        var buyUsd = 0.0
        var sellUsd = 0.0
        var count = 0
        var largestUsd: Double? = null
        var largestSide: String? = null
        for (i in 0 until trades.length()) {
            val t = trades.getJSONObject(i)
            val usd = t.getString("p").toDouble() * t.getString("q").toDouble()
            if (usd < minUsd) continue
            count++
            // m == true: buyer is the maker, i.e. an aggressive SELL hit the bid.
            if (t.getBoolean("m")) sellUsd += usd else buyUsd += usd
            if (largestUsd == null || usd > largestUsd) {
                largestUsd = usd
                largestSide = if (t.getBoolean("m")) "sell" else "buy"
            }
        }
        return LargeTrades(count, buyUsd, sellUsd, largestUsd, largestSide, windowMs / 60000.0)
    }
}
