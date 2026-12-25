package pt.fullsix.btcwhale.data

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.sources.BinanceFutures
import pt.fullsix.btcwhale.data.sources.BinanceSpot
import pt.fullsix.btcwhale.data.sources.Farside
import pt.fullsix.btcwhale.data.sources.FearGreedSource
import pt.fullsix.btcwhale.data.sources.FxSource
import pt.fullsix.btcwhale.data.sources.StablecoinsSource
import pt.fullsix.btcwhale.data.sources.Telegram
import pt.fullsix.btcwhale.data.sources.WhaleAlertSource
import pt.fullsix.btcwhale.insights.Ai
import pt.fullsix.btcwhale.insights.Analyzer
import pt.fullsix.btcwhale.insights.AnalyzerInput

// Port of src/collect.js — pull every source in parallel; a failing source
// degrades the report, never kills it.
object Collect {

    suspend fun collectSnapshot(ctx: android.content.Context, config: Config): Snapshot = supervisorScope {
        val tickerD = async { runCatching { BinanceSpot.getTicker() } }
        val whalesD = async { runCatching { WhalesRepo.collectWhaleTxs(config) } }
        val orderBookD = async { runCatching { BinanceSpot.getDepthWalls(rangePct = config.wallRangePct) } }
        val largeTradesD = async { runCatching { BinanceSpot.getLargeTrades(config.largeTradeUsd) } }
        val derivativesD = async { runCatching { BinanceFutures.getDerivatives() } }
        val etfD = async { runCatching { Farside.getEtfFlows(ctx) } }
        val whaleAlertD = async { runCatching { WhaleAlertSource.getWhaleAlertFeed(config.whaleAlertKey) } }
        val fxD = async { runCatching { FxSource.getUsdToEur() } }
        val stablecoinsD = async { runCatching { StablecoinsSource.getStablecoinSupply() } }
        val telegramD = async { runCatching { Telegram.getFeed(config.telegramChannel) } }
        val fearGreedD = async { runCatching { FearGreedSource.getFearGreed() } }

        val sources = linkedMapOf<String, String>()
        suspend fun <T> settle(key: String, d: Deferred<Result<T>>): T? {
            val r = d.await()
            return r.fold(
                onSuccess = { v ->
                    sources[key] = if (v == null) "skipped (no API key)" else "ok"
                    v
                },
                onFailure = { e ->
                    sources[key] = "error: ${e.message ?: e.toString()}"
                    android.util.Log.w("WhaleCollect", "source $key failed", e)
                    null
                },
            )
        }

        val ticker = settle("ticker", tickerD)
        val whales = settle("whales", whalesD)
        val orderBook = settle("orderBook", orderBookD)
        val largeTrades = settle("largeTrades", largeTradesD)
        val derivatives = settle("derivatives", derivativesD)
        val etf = settle("etf", etfD)
        val whaleAlert = settle("whaleAlert", whaleAlertD)
        val fx = settle("fx", fxD)
        val stablecoins = settle("stablecoins", stablecoinsD)
        val telegram = settle("telegram", telegramD)
        val fearGreed = settle("fearGreed", fearGreedD)

        val insights = Analyzer.analyze(
            AnalyzerInput(
                fx = fx, price = ticker, whales = whales, orderBook = orderBook,
                largeTrades = largeTrades, derivatives = derivatives, etf = etf,
                whaleAlert = whaleAlert, stablecoins = stablecoins,
                telegram = telegram, fearGreed = fearGreed,
            ),
            config,
        )

        var snapshot = Snapshot(
            generatedAt = System.currentTimeMillis(),
            whaleMinBtc = config.whaleMinBtc,
            lookbackHours = config.lookbackHours,
            dormantYears = config.dormantYears,
            currency = config.currency,
            fx = fx,
            price = ticker,
            whales = whales,
            orderBook = orderBook,
            largeTrades = largeTrades,
            derivatives = derivatives,
            etf = etf,
            whaleAlert = whaleAlert,
            stablecoins = stablecoins,
            telegram = telegram,
            fearGreed = fearGreed,
            sources = sources,
            insights = insights,
        )

        // Second opinion from Gemini (non-fatal; skipped without a key)
        if (config.geminiKey.isNotBlank()) {
            try {
                val ai = Ai.getAiInsights(snapshot, config)
                sources["gemini"] = "ok"
                snapshot = snapshot.copy(ai = ai, sources = sources.toMap())
            } catch (e: Exception) {
                sources["gemini"] = "error: ${e.message}"
                snapshot = snapshot.copy(sources = sources.toMap())
            }
        } else {
            sources["gemini"] = "skipped (no API key)"
            snapshot = snapshot.copy(sources = sources.toMap())
        }

        snapshot
    }
}
