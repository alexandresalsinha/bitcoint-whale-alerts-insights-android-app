package pt.fullsix.btcwhale.insights

import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.AiInsights
import pt.fullsix.btcwhale.data.Derivatives
import pt.fullsix.btcwhale.data.EtfFlows
import pt.fullsix.btcwhale.data.FearGreed
import pt.fullsix.btcwhale.data.Fx
import pt.fullsix.btcwhale.data.Insights
import pt.fullsix.btcwhale.data.LargeTrades
import pt.fullsix.btcwhale.data.OrderBook
import pt.fullsix.btcwhale.data.Overall
import pt.fullsix.btcwhale.data.Signal
import pt.fullsix.btcwhale.data.Stablecoins
import pt.fullsix.btcwhale.data.TelegramFeed
import pt.fullsix.btcwhale.data.Ticker
import pt.fullsix.btcwhale.data.Whales
import pt.fullsix.btcwhale.data.WhaleAlertFeed
import pt.fullsix.btcwhale.insights.Fmt.fmtB
import pt.fullsix.btcwhale.insights.Fmt.fmtInt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Everything the analyzer needs, before insights are attached. */
data class AnalyzerInput(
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
)

// Port of src/insights/analyzer.js.
// Each signal scores -2 (strongly bearish) .. +2 (strongly bullish).
// Weights reflect how much the field manual leans on each indicator.
object Analyzer {

    private fun clamp(v: Double, lo: Double, hi: Double) = maxOf(lo, minOf(hi, v))

    private fun signal(
        id: String, name: String, category: String, weight: Int,
        score: Double, detail: String, available: Boolean = true,
    ): Signal {
        val s = clamp(score, -2.0, 2.0)
        val direction = when {
            !available -> "unavailable"
            s > 0.25 -> "bullish"
            s < -0.25 -> "bearish"
            else -> "neutral"
        }
        return Signal(id, name, category, weight, if (available) s else 0.0, direction, detail, available)
    }

    private fun pct(n: Double, d: Int) = String.format(Locale.US, "%.${d}f", n)

    fun analyze(s: AnalyzerInput, config: Config): Insights {
        val signals = mutableListOf<Signal>()
        val priceChange = s.price?.change24hPct
        val money = Money(s.fx, config.currency)
        val sym = money.sym
        fun conv(n: Double?) = money.conv(n)

        // ── 1. Exchange netflow from classified on-chain whale txs ──────────────
        if (s.whales != null) {
            val nf = s.whales.netflow
            val classified = nf.inflowBtc + nf.outflowBtc
            var score = 0.0
            if (classified >= 100) {
                val net = nf.netBtc // positive = coins moving TO exchanges = selling pressure
                score = when {
                    net >= 2000 -> -2.0
                    net >= 500 -> -1.0
                    net <= -2000 -> 2.0
                    net <= -500 -> 1.0
                    else -> 0.0
                }
            }
            signals.add(
                signal(
                    "netflow", "Exchange netflow (on-chain)", "on-chain", 3, score,
                    if (classified >= 100)
                        "${fmtInt(nf.inflowBtc)} BTC in → exchanges, ${fmtInt(nf.outflowBtc)} BTC out " +
                            "(net ${fmtInt(nf.netBtc)} BTC, ${Fmt.hours(nf.windowHours)}h). " +
                            "${fmtInt(nf.internalBtc)} BTC internal reshuffles filtered out; " +
                            "${fmtInt(nf.unknownBtc)} BTC unlabeled wallet-to-wallet."
                    else
                        "Only ${fmtInt(classified)} BTC of whale volume matched known exchange wallets — too little to judge direction. " +
                            "${fmtInt(nf.unknownBtc)} BTC moved between unlabeled wallets (possible OTC settlement)."
                )
            )

            // ── 2. Dormant wallet activation ──────────────────────────────────────
            val dormant = s.whales.dormant
            val big = dormant.filter { it.btc >= 500 }
            val score2 = when {
                big.size >= 2 || big.any { (it.dormantYears ?: 0.0) >= 5 && it.btc >= 1000 } -> -2.0
                big.size == 1 -> -1.0
                else -> 0.0
            }
            signals.add(
                signal(
                    "dormant", "Dormant wallet activation", "on-chain", 2, score2,
                    if (dormant.isNotEmpty())
                        dormant.joinToString("; ") {
                            "${fmtInt(it.btc)} BTC moved after ~${pct(it.dormantYears ?: 0.0, 1)}y dormant (${it.txid.take(12)}…)"
                        }
                    else
                        "No coins older than ${Fmt.hours(config.dormantYears)}y spotted among the checked whale txs."
                )
            )
        } else {
            signals.add(signal("netflow", "Exchange netflow (on-chain)", "on-chain", 3, 0.0, "source unavailable", false))
            signals.add(signal("dormant", "Dormant wallet activation", "on-chain", 2, 0.0, "source unavailable", false))
        }

        // ── 3. Whale Alert labeled netflow (optional key) ────────────────────────
        if (s.whaleAlert != null) {
            val wa = s.whaleAlert
            val score = when {
                wa.netBtc >= 1000 -> -2.0
                wa.netBtc >= 250 -> -1.0
                wa.netBtc <= -1000 -> 2.0
                wa.netBtc <= -250 -> 1.0
                else -> 0.0
            }
            signals.add(
                signal(
                    "whale-alert", "Whale Alert labeled flows (1h)", "on-chain", 1, score,
                    "${wa.txs.size} large transfers; ${fmtInt(wa.inflowBtc)} BTC → exchanges, " +
                        "${fmtInt(wa.outflowBtc)} BTC withdrawn."
                )
            )
        }

        // ── 3a. Whale Alert Telegram feed — entity-labeled flows, polled in realtime ──
        if (s.telegram != null) {
            val tnf = s.telegram.netflow
            var score = 0.0
            if (tnf.btcEventCount > 0) {
                val net = tnf.netBtc // positive = BTC arriving at exchanges = selling pressure
                score = when {
                    net >= 1000 -> -2.0
                    net >= 250 -> -1.0
                    net <= -1000 -> 2.0
                    net <= -250 -> 1.0
                    else -> 0.0
                }
            }
            val windowTxt = tnf.windowHours?.let { "~${Fmt.hours(it)}h" } ?: "recent feed"
            val stableTxt =
                if (tnf.stableToExchangeUsd > 0)
                    " Plus $sym${fmtB(conv(tnf.stableToExchangeUsd))} stablecoins moved to exchanges (dry powder)."
                else ""
            signals.add(
                signal(
                    "telegram-feed", "Whale Alert feed (Telegram)", "on-chain", 2, score,
                    if (tnf.btcEventCount > 0)
                        "${tnf.btcEventCount} labeled BTC transfers over $windowTxt: ${fmtInt(tnf.inflowBtc)} BTC → exchanges, " +
                            "${fmtInt(tnf.outflowBtc)} BTC withdrawn (net ${fmtInt(tnf.netBtc)}), " +
                            "${fmtInt(tnf.internalBtc)} internal." + stableTxt
                    else
                        "No BTC transfers in the latest @${s.telegram.channel} messages." + stableTxt
                )
            )
        } else {
            signals.add(signal("telegram-feed", "Whale Alert feed (Telegram)", "on-chain", 2, 0.0, "source unavailable", false))
        }

        // ── 3b. Stablecoin supply — minted coins are dry powder (PDF: "Stablecoin Reserves") ──
        if (s.stablecoins != null) {
            val sc = s.stablecoins
            val w7 = sc.totalMinted7dUsd
            val score = when {
                w7 >= 3e9 -> 2.0
                w7 >= 750e6 -> 1.0
                w7 <= -3e9 -> -2.0
                w7 <= -750e6 -> -1.0
                else -> 0.0
            }
            val coinsTxt = sc.coins.joinToString("; ") { c ->
                "${c.symbol}: ${if (c.minted7dUsd >= 0) "+" else "-"}$sym${fmtB(abs(conv(c.minted7dUsd) ?: 0.0))} minted 7d " +
                    "(${if (c.minted7dPct >= 0) "+" else ""}${pct(c.minted7dPct, 2)}%, supply $sym${fmtB(conv(c.supplyUsd))})"
            }
            val tail = when {
                score > 0 -> "Fresh supply minted — buying power building on the sidelines."
                score < 0 -> "Net burn — stablecoin capital leaving the market."
                else -> "Supply roughly flat."
            }
            signals.add(signal("stablecoins", "Stablecoin supply (dry powder)", "on-chain", 2, score, "$coinsTxt. $tail"))
        } else {
            signals.add(signal("stablecoins", "Stablecoin supply (dry powder)", "on-chain", 2, 0.0, "source unavailable", false))
        }

        // ── 4. Funding rate (contrarian read on leveraged crowding) ─────────────
        val d = s.derivatives
        if (d?.fundingRatePct != null) {
            val f = d.fundingRatePct
            val score = when {
                f >= 0.1 -> -2.0
                f >= 0.05 -> -1.0
                f <= -0.05 -> 2.0
                f <= -0.005 -> 1.0
                else -> 0.0
            }
            val read = when {
                f >= 0.05 -> "Longs crowded and paying heavily — overheated, squeeze risk."
                f <= -0.005 -> "Shorts paying longs — bearish crowd, short-squeeze fuel."
                else -> "Near neutral."
            }
            signals.add(
                signal(
                    "funding", "Futures funding rate", "derivatives", 2, score,
                    "${pct(f, 4)}%/8h (7d avg ${d.fundingAvg7dPct?.let { pct(it, 4) } ?: "?"}%). $read"
                )
            )
        } else {
            signals.add(signal("funding", "Futures funding rate", "derivatives", 2, 0.0, "source unavailable", false))
        }

        // ── 5. Open interest vs price ────────────────────────────────────────────
        if (d?.oiChange24hPct != null && priceChange != null) {
            val oi = d.oiChange24hPct
            var score = 0.0
            var read = "Stable positioning."
            if (oi > 3 && priceChange > 1) {
                score = if (oi > 8) 2.0 else 1.0
                read = "Rising OI with rising price — new money confirming the up-move."
            } else if (oi > 3 && priceChange < -1) {
                score = if (oi > 8) -2.0 else -1.0
                read = "Rising OI with falling price — aggressive shorts / trapped longs."
            } else if (oi < -5) {
                read = "Falling OI — deleveraging, previous move losing fuel."
            }
            signals.add(
                signal(
                    "oi", "Open interest trend (24h)", "derivatives", 2, score,
                    "OI ${if (oi >= 0) "+" else ""}${pct(oi, 1)}% to ${fmtInt(d.oiBtc)} BTC " +
                        "(~$sym${fmtB(conv(d.oiUsd))}), price ${if (priceChange >= 0) "+" else ""}${pct(priceChange, 1)}%. $read"
                )
            )
        } else {
            signals.add(signal("oi", "Open interest trend (24h)", "derivatives", 2, 0.0, "source unavailable", false))
        }

        // ── 6. Top-trader positioning vs the crowd (Binance "Smart Money") ──────
        if (d?.topPositionRatio != null && d.topAccountRatio != null) {
            val dvg = d.topPositionRatio / d.topAccountRatio
            val score = when {
                dvg >= 1.6 -> 2.0
                dvg >= 1.25 -> 1.0
                dvg <= 0.6 -> -2.0
                dvg <= 0.8 -> -1.0
                else -> 0.0
            }
            val read = when {
                score > 0 -> "Biggest position sizes skew longer than the account count — whales absorbing."
                score < 0 -> "Big accounts positioned shorter than the crowd."
                else -> "Big accounts roughly aligned with the crowd."
            }
            signals.add(
                signal(
                    "top-traders", "Top-trader long/short positioning", "derivatives", 2, score,
                    "Positions ratio ${pct(d.topPositionRatio, 2)} vs accounts ratio ${pct(d.topAccountRatio, 2)} " +
                        "(crowd ${d.globalAccountRatio?.let { pct(it, 2) } ?: "?"}). $read"
                )
            )
        } else {
            signals.add(signal("top-traders", "Top-trader long/short positioning", "derivatives", 2, 0.0, "source unavailable", false))
        }

        // ── 7. Order-book limit walls ────────────────────────────────────────────
        val ob = s.orderBook
        if (ob != null) {
            val buy = ob.buyWalls.sumOf { it.btc }
            val sell = ob.sellWalls.sumOf { it.btc }
            var score = 0.0
            if (buy + sell > 0) {
                val r = (buy - sell) / (buy + sell)
                score = when {
                    r > 0.6 -> 2.0
                    r > 0.3 -> 1.0
                    r < -0.6 -> -2.0
                    r < -0.3 -> -1.0
                    else -> 0.0
                }
            }
            signals.add(
                signal(
                    "walls", "Resting limit walls (±${Fmt.hours(config.wallRangePct)}%)", "order-book", 2, score,
                    "${ob.buyWalls.size} buy wall(s) totalling ${fmtInt(buy)} BTC vs ${ob.sellWalls.size} sell wall(s) " +
                        "totalling ${fmtInt(sell)} BTC. Caveat: walls can be spoofed and pulled before execution."
                )
            )

            val bid = ob.bidDepth2PctBtc
            val ask = ob.askDepth2PctBtc
            val ratio = if (ask > 0) bid / ask else null
            val score8 = when {
                ratio == null -> 0.0
                ratio > 1.6 -> 2.0
                ratio > 1.25 -> 1.0
                ratio < 0.62 -> -2.0
                ratio < 0.8 -> -1.0
                else -> 0.0
            }
            signals.add(
                signal(
                    "depth", "Order-book depth imbalance (±2%)", "order-book", 1, score8,
                    "${fmtInt(bid)} BTC bid-side vs ${fmtInt(ask)} BTC ask-side (ratio ${ratio?.let { pct(it, 2) } ?: "?"})."
                )
            )
        } else {
            signals.add(signal("walls", "Resting limit walls", "order-book", 2, 0.0, "source unavailable", false))
            signals.add(signal("depth", "Order-book depth imbalance", "order-book", 1, 0.0, "source unavailable", false))
        }

        // ── 8. Aggressive large-trade flow (TWAP heuristic) ──────────────────────
        val lt = s.largeTrades
        if (lt != null && lt.buyUsd + lt.sellUsd > 0) {
            val share = lt.buyUsd / (lt.buyUsd + lt.sellUsd)
            val score = when {
                share > 0.72 -> 2.0
                share > 0.6 -> 1.0
                share < 0.28 -> -2.0
                share < 0.4 -> -1.0
                else -> 0.0
            }
            val thresholdK = ((conv(config.largeTradeUsd) ?: config.largeTradeUsd) / 1000).roundToInt()
            signals.add(
                signal(
                    "large-trades", "Large market trades (>$sym${thresholdK}k)", "order-book", 1, score,
                    "${lt.count} large trades in ~${pct(lt.windowMinutes, 0)}min: $sym${fmtB(conv(lt.buyUsd))} bought " +
                        "vs $sym${fmtB(conv(lt.sellUsd))} sold (${(share * 100).roundToInt()}% buy-side). " +
                        "Consecutive same-side blocks suggest institutional TWAP execution."
                )
            )
        } else {
            signals.add(
                signal(
                    "large-trades", "Large market trades", "order-book", 1, 0.0,
                    if (lt != null) "no large trades in window" else "source unavailable", lt != null
                )
            )
        }

        // ── 9. Taker buy/sell pressure ───────────────────────────────────────────
        if (d?.takerBuySellRatio12h != null) {
            val r = d.takerBuySellRatio12h
            val score = when {
                r > 1.15 -> 2.0
                r > 1.05 -> 1.0
                r < 0.87 -> -2.0
                r < 0.95 -> -1.0
                else -> 0.0
            }
            val read = if (r > 1) "net aggressive buying" else if (r < 1) "net aggressive selling" else "balanced"
            signals.add(
                signal(
                    "taker", "Taker buy/sell ratio (12h avg)", "derivatives", 1, score,
                    "Futures taker flow ratio ${pct(r, 3)} — $read."
                )
            )
        } else {
            signals.add(signal("taker", "Taker buy/sell ratio", "derivatives", 1, 0.0, "source unavailable", false))
        }

        // ── 10. Spot ETF flows (institutional demand) ────────────────────────────
        if (s.etf != null) {
            val m = s.etf.latest.totalM
            val w = s.etf.sum7M
            // Guide step 3: a single day is noise — blend the latest day with the 7-session trend.
            val dayScore = when {
                m >= 500 -> 2.0
                m >= 100 -> 1.0
                m <= -500 -> -2.0
                m <= -100 -> -1.0
                else -> 0.0
            }
            val weekScore = when {
                w >= 2000 -> 2.0
                w >= 500 -> 1.0
                w <= -2000 -> -2.0
                w <= -500 -> -1.0
                else -> 0.0
            }
            val score = clamp(dayScore + weekScore, -2.0, 2.0)
            val weekTxt = if (weekScore < 0) "(sustained outflows)" else if (weekScore > 0) "(sustained inflows)" else ""
            signals.add(
                signal(
                    "etf", "Spot ETF net flows", "institutional", 3, score,
                    "Latest day (${s.etf.latest.date}): ${if (m < 0) "-" else "+"}$sym${pct(abs(conv(m) ?: 0.0), 1)}M. " +
                        "Trailing 7 sessions: ${if (w < 0) "-" else "+"}$sym${pct(abs(conv(w) ?: 0.0), 0)}M $weekTxt."
                )
            )
        } else {
            signals.add(signal("etf", "Spot ETF net flows", "institutional", 3, 0.0, "source unavailable", false))
        }

        // ── 11. Fear & Greed Index — contrarian sentiment read ──────────────────
        if (s.fearGreed != null) {
            val v = s.fearGreed.value
            val score = when {
                v <= 10 -> 2.0
                v <= 20 -> 1.0
                v >= 90 -> -2.0
                v >= 80 -> -1.0
                else -> 0.0
            }
            val trend = if (s.fearGreed.weekAgo != null)
                " (yesterday ${s.fearGreed.yesterday}, week ago ${s.fearGreed.weekAgo})" else ""
            val read = when {
                score > 0 -> "Extreme fear — contrarian buy zone historically."
                score < 0 -> "Extreme greed — contrarian distribution zone."
                else -> "No extreme — sentiment not actionable on its own."
            }
            signals.add(
                signal(
                    "fear-greed", "Fear & Greed Index", "sentiment", 1, score,
                    "$v/100 — ${s.fearGreed.classification}$trend. $read"
                )
            )
        } else {
            signals.add(signal("fear-greed", "Fear & Greed Index", "sentiment", 1, 0.0, "source unavailable", false))
        }

        // ── Overall bias ─────────────────────────────────────────────────────────
        val avail = signals.filter { it.available }
        val weighted = avail.sumOf { it.score * it.weight }
        val maxWeighted = avail.sumOf { 2.0 * it.weight }
        val totalWeight = signals.sumOf { it.weight }
        val score = if (maxWeighted > 0) (weighted / maxWeighted * 100).roundToInt() else 0
        val label = when {
            score >= 40 -> "Strongly Bullish"
            score >= 15 -> "Bullish"
            score <= -40 -> "Strongly Bearish"
            score <= -15 -> "Bearish"
            else -> "Neutral"
        }

        return Insights(
            signals = signals,
            overall = Overall(
                score = score,
                label = label,
                confidencePct = if (totalWeight > 0) (avail.sumOf { it.weight }.toDouble() / totalWeight * 100).roundToInt() else 0,
                availableSignals = avail.size,
                totalSignals = signals.size,
            ),
            caveats = listOf(
                "Single transfers are often noise — the guide's step 3: only sustained multi-day netflow shifts signal true direction.",
                "Order-book walls can be spoofed; treat wall signals as the weakest evidence.",
                "Exchange attribution relies on a local address list (assets/exchange-addresses.json) — unlabeled flows may still be exchange traffic or OTC settlement.",
                "This is market intelligence, not financial advice.",
            ),
        )
    }
}
