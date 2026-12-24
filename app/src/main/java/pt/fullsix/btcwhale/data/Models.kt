package pt.fullsix.btcwhale.data

// Data model for the snapshot — mirrors the JSON shape produced by the Node app.

data class Ticker(
    val price: Double,
    val change24hPct: Double,
    val volume24hBtc: Double,
)

data class Wall(
    val price: Double,
    val btc: Double,
    val usd: Double,
    val distPct: Double,
)

data class OrderBook(
    val midPrice: Double,
    val wallThresholdBtc: Double,
    val buyWalls: List<Wall>,
    val sellWalls: List<Wall>,
    val bidDepth2PctBtc: Double,
    val askDepth2PctBtc: Double,
)

data class LargeTrades(
    val count: Int,
    val buyUsd: Double,
    val sellUsd: Double,
    val largestUsd: Double?,
    val largestSide: String?,
    val windowMinutes: Double,
)

data class Derivatives(
    val fundingRatePct: Double?,     // % per 8h
    val fundingAvg7dPct: Double?,
    val markPrice: Double?,
    val oiBtc: Double?,
    val oiUsd: Double?,
    val oiChange24hPct: Double?,
    val topPositionRatio: Double?,
    val topAccountRatio: Double?,
    val globalAccountRatio: Double?,
    val takerBuySellRatio12h: Double?,
)

data class EtfDay(val date: String, val totalM: Double)

data class EtfFlows(
    val latest: EtfDay,
    val last7: List<EtfDay>,
    val sum7M: Double,
)

data class WhaleTx(
    val txid: String,
    val time: Long?,                 // epoch millis
    val btc: Double,
    val classification: String,      // inflow | outflow | internal | unknown
    val exchange: String?,
    val flowBtc: Double,
    val totalBtc: Double,
    val dormantYears: Double?,
)

data class Netflow(
    val inflowBtc: Double,
    val outflowBtc: Double,
    val internalBtc: Double,
    val unknownBtc: Double,
    val discoveredCount: Int,
    val analyzedCount: Int,
    val windowHours: Double?,
    val discoverySource: String,
) {
    val netBtc: Double get() = inflowBtc - outflowBtc
}

data class Whales(
    val txs: List<WhaleTx>,
    val netflow: Netflow,
    val dormant: List<WhaleTx>,
)

data class StableCoin(
    val symbol: String,
    val supplyUsd: Double,
    val minted1dUsd: Double,
    val minted7dUsd: Double,
    val minted7dPct: Double,
)

data class Stablecoins(
    val coins: List<StableCoin>,
    val totalMinted1dUsd: Double,
    val totalMinted7dUsd: Double,
)

data class TgEvent(
    val amount: Double,
    val symbol: String,
    val usd: Double,
    val action: String,
    val from: String?,
    val to: String?,
    val kind: String,
)

data class TgMessage(
    val id: Long,
    val time: Long?,
    val text: String,
    val event: TgEvent?,
)

data class TgNetflow(
    val inflowBtc: Double,
    val outflowBtc: Double,
    val internalBtc: Double,
    val unknownBtc: Double,
    val btcEventCount: Int,
    val stableToExchangeUsd: Double,
    val windowHours: Double?,
) {
    val netBtc: Double get() = inflowBtc - outflowBtc
}

data class TelegramFeed(
    val channel: String,
    val messages: List<TgMessage>,
    val netflow: TgNetflow,
)

data class FearGreed(
    val value: Int,
    val classification: String,
    val yesterday: Int?,
    val weekAgo: Int?,
)

data class Fx(val usdToEur: Double, val source: String)

data class WhaleAlertTx(
    val hash: String,
    val btc: Double,
    val usd: Double,
    val time: Long,
    val from: String,
    val fromType: String,
    val to: String,
    val toType: String,
)

data class WhaleAlertFeed(
    val txs: List<WhaleAlertTx>,
    val inflowBtc: Double,
    val outflowBtc: Double,
    val windowHours: Double,
) {
    val netBtc: Double get() = inflowBtc - outflowBtc
}

data class Signal(
    val id: String,
    val name: String,
    val category: String,
    val weight: Int,
    val score: Double,
    val direction: String,           // bullish | bearish | neutral | unavailable
    val detail: String,
    val available: Boolean,
)

data class Overall(
    val score: Int,                  // -100 .. +100
    val label: String,
    val confidencePct: Int,
    val availableSignals: Int,
    val totalSignals: Int,
)

data class Insights(
    val signals: List<Signal>,
    val overall: Overall,
    val caveats: List<String>,
)

data class AiOutlook(val bias: String, val text: String)

data class AiInsights(
    val headline: String,
    val summary: String,
    val shortTerm: AiOutlook?,
    val mediumTerm: AiOutlook?,
    val keyObservations: List<String>,
    val risks: List<String>,
    val watchItems: List<String>,
    val contrarianView: String?,
    val confidencePct: Int,
    val model: String,
    val generatedAt: Long,
)

data class Snapshot(
    val generatedAt: Long,
    val whaleMinBtc: Double,
    val lookbackHours: Double,
    val dormantYears: Double,
    val currency: String,
    val fx: Fx?,
    val price: Ticker?,
    val whales: Whales?,
    val orderBook: OrderBook?,
    val largeTrades: LargeTrades?,
    val derivatives: Derivatives?,
    val etf: EtfFlows?,
    val whaleAlert: WhaleAlertFeed?,
    val stablecoins: Stablecoins?,
    val telegram: TelegramFeed?,
    val fearGreed: FearGreed?,
    val sources: Map<String, String>,
    val insights: Insights,
    val ai: AiInsights? = null,
)
