package pt.fullsix.btcwhale.insights

import org.json.JSONArray
import org.json.JSONObject
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.AiInsights
import pt.fullsix.btcwhale.data.AiOutlook
import pt.fullsix.btcwhale.data.Snapshot
import java.time.Instant
import kotlin.math.roundToLong

// Port of src/insights/ai.js — second-opinion layer: the whole snapshot is condensed
// into a digest and sent to Google Gemini, which returns structured narrative insights.
object Ai {

    private fun digest(s: Snapshot, config: Config): JSONObject {
        val money = Money(s.fx, config.currency)
        fun eur(n: Double?): Any = money.conv(n)?.roundToLong() ?: JSONObject.NULL

        val root = JSONObject()
        root.put("generated_at", Instant.ofEpochMilli(s.generatedAt).toString())
        root.put("display_currency", money.sym)
        root.put("btc_price", eur(s.price?.price))
        root.put("price_change_24h_pct", s.price?.change24hPct ?: JSONObject.NULL)

        val overall = JSONObject()
            .put("score", s.insights.overall.score)
            .put("label", s.insights.overall.label)
            .put("confidencePct", s.insights.overall.confidencePct)
        root.put("overall_bias", overall)

        val sigs = JSONArray()
        for (sg in s.insights.signals) {
            sigs.put(
                JSONObject()
                    .put("name", sg.name)
                    .put("category", sg.category)
                    .put("direction", sg.direction)
                    .put("score", sg.score)
                    .put("weight", sg.weight)
                    .put("detail", sg.detail)
            )
        }
        root.put("signals", sigs)

        val nf = s.whales?.netflow
        root.put(
            "onchain_whale_netflow_btc",
            if (nf == null) JSONObject.NULL else JSONObject()
                .put("inflowBtc", nf.inflowBtc).put("outflowBtc", nf.outflowBtc)
                .put("internalBtc", nf.internalBtc).put("unknownBtc", nf.unknownBtc)
                .put("netBtc", nf.netBtc).put("windowHours", nf.windowHours ?: JSONObject.NULL)
        )

        val dormant = JSONArray()
        s.whales?.dormant?.forEach {
            dormant.put(JSONObject().put("btc", it.btc).put("years_dormant", it.dormantYears ?: JSONObject.NULL))
        }
        root.put("dormant_activations", dormant)

        root.put(
            "whale_alert_telegram",
            if (s.telegram == null) JSONObject.NULL else JSONObject()
                .put(
                    "netflow", JSONObject()
                        .put("inflowBtc", s.telegram.netflow.inflowBtc)
                        .put("outflowBtc", s.telegram.netflow.outflowBtc)
                        .put("netBtc", s.telegram.netflow.netBtc)
                        .put("btcEventCount", s.telegram.netflow.btcEventCount)
                        .put("stableToExchangeUsd", s.telegram.netflow.stableToExchangeUsd)
                )
                .put("recent_messages", JSONArray(s.telegram.messages.takeLast(12).map { it.text }))
        )

        root.put(
            "stablecoin_supply",
            if (s.stablecoins == null) JSONObject.NULL else JSONObject()
                .put("coins", JSONArray(s.stablecoins.coins.map { c ->
                    JSONObject().put("symbol", c.symbol).put("supplyUsd", c.supplyUsd)
                        .put("minted7dUsd", c.minted7dUsd).put("minted7dPct", c.minted7dPct)
                }))
                .put("totalMinted7dUsd", s.stablecoins.totalMinted7dUsd)
        )

        root.put(
            "fear_greed_index",
            if (s.fearGreed == null) JSONObject.NULL else JSONObject()
                .put("value", s.fearGreed.value)
                .put("classification", s.fearGreed.classification)
                .put("yesterday", s.fearGreed.yesterday ?: JSONObject.NULL)
                .put("weekAgo", s.fearGreed.weekAgo ?: JSONObject.NULL)
        )

        root.put(
            "etf_flows_last7_usd_millions",
            if (s.etf == null) JSONObject.NULL
            else JSONArray(s.etf.last7.map { JSONObject().put("date", it.date).put("totalM", it.totalM) })
        )

        val d = s.derivatives
        root.put(
            "derivatives",
            if (d == null) JSONObject.NULL else JSONObject()
                .put("fundingRatePct", d.fundingRatePct ?: JSONObject.NULL)
                .put("fundingAvg7dPct", d.fundingAvg7dPct ?: JSONObject.NULL)
                .put("oiBtc", d.oiBtc ?: JSONObject.NULL)
                .put("oiChange24hPct", d.oiChange24hPct ?: JSONObject.NULL)
                .put("topPositionRatio", d.topPositionRatio ?: JSONObject.NULL)
                .put("topAccountRatio", d.topAccountRatio ?: JSONObject.NULL)
                .put("globalAccountRatio", d.globalAccountRatio ?: JSONObject.NULL)
                .put("takerBuySellRatio12h", d.takerBuySellRatio12h ?: JSONObject.NULL)
        )

        val ob = s.orderBook
        fun walls(ws: List<pt.fullsix.btcwhale.data.Wall>) = JSONArray(ws.map { w ->
            JSONObject().put("price", w.price).put("btc", w.btc).put("usd", w.usd).put("distPct", w.distPct)
        })
        root.put(
            "order_book",
            if (ob == null) JSONObject.NULL else JSONObject()
                .put("buy_walls", walls(ob.buyWalls))
                .put("sell_walls", walls(ob.sellWalls))
                .put("bid_depth_2pct_btc", ob.bidDepth2PctBtc)
                .put("ask_depth_2pct_btc", ob.askDepth2PctBtc)
        )

        return root
    }

    private val PROMPT = """You are a senior crypto on-chain and market-structure analyst.
You receive a live dataset about Bitcoin whale activity assembled using this methodology:
exchange inflows = potential selling pressure; exchange outflows = accumulation;
dormant wallet activation = caution; stablecoin minting / transfers to exchanges = dry powder;
spot ETF flows = institutional demand; funding/OI/top-trader ratios = leveraged positioning;
order-book walls = support/resistance but spoofable (weakest evidence).

Analyze the dataset and respond with ONLY a JSON object matching exactly this schema:
{
  "headline": "string, max 90 chars, punchy market read",
  "summary": "string, 2-4 sentences synthesizing the overall picture",
  "outlook": {
    "short_term": { "bias": "bullish|bearish|neutral", "text": "string, 1 sentence, hours-to-days" },
    "medium_term": { "bias": "bullish|bearish|neutral", "text": "string, 1 sentence, days-to-weeks" }
  },
  "key_observations": ["3-5 strings, each citing specific numbers from the data"],
  "risks": ["2-4 strings, what could invalidate the read"],
  "watch_items": ["2-4 strings, concrete things to monitor next"],
  "contrarian_view": "string, 1-2 sentences, the strongest argument against your own read",
  "confidence_pct": 0
}
Monetary values in the dataset are expressed in the display_currency given.
Be specific and quantitative; weigh signals by their stated weight and evidence quality.
Dataset:
"""

    suspend fun getAiInsights(snapshot: Snapshot, config: Config): AiInsights {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${config.geminiModel}:generateContent?key=${config.geminiKey}"
        val body = JSONObject()
            .put(
                "contents", JSONArray().put(
                    JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", PROMPT + digest(snapshot, config).toString()))
                    )
                )
            )
            .put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json").put("temperature", 0.4)
            )

        val resText = try {
            Http.fetchText(
                url,
                headers = mapOf("Content-Type" to "application/json"),
                timeoutMs = 60_000,
                retries = 0,
                method = "POST",
                body = body.toString(),
            )
        } catch (e: Http.HttpException) {
            // Never propagate the raw message — it contains the keyed URL.
            val hint = when (e.code) {
                402 -> " (credits depleted — top up at aistudio.google.com)"
                429 -> " (rate limited)"
                else -> ""
            }
            throw Exception("Gemini HTTP ${e.code}$hint")
        }
        val json = JSONObject(resText)
        var text = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
            ?: throw Exception("Gemini returned no content")
        text = text.replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "").replace(Regex("```\\s*$"), "")
        val ai = JSONObject(text)

        fun list(key: String): List<String> {
            val arr = ai.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).map { arr.getString(it) }
        }

        fun outlook(key: String): AiOutlook? {
            val o = ai.optJSONObject("outlook")?.optJSONObject(key) ?: return null
            return AiOutlook(o.optString("bias", "neutral"), o.optString("text", ""))
        }

        return AiInsights(
            headline = ai.optString("headline", ""),
            summary = ai.optString("summary", ""),
            shortTerm = outlook("short_term"),
            mediumTerm = outlook("medium_term"),
            keyObservations = list("key_observations"),
            risks = list("risks"),
            watchItems = list("watch_items"),
            contrarianView = ai.optString("contrarian_view", "").ifBlank { null },
            confidencePct = ai.optInt("confidence_pct", 0),
            model = config.geminiModel,
            generatedAt = System.currentTimeMillis(),
        )
    }
}
