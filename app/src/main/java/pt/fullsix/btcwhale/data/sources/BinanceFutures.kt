package pt.fullsix.btcwhale.data.sources

import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import org.json.JSONArray
import org.json.JSONObject
import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.Derivatives

// Port of src/sources/binanceFutures.js
// Derivatives positioning (PDF: "Derivative Metrics" + section 3A "Smart Money & Top Trader Data").
object BinanceFutures {
    private const val BASE = "https://fapi.binance.com"
    private const val SYMBOL = "BTCUSDT"

    suspend fun getDerivatives(): Derivatives = supervisorScope {
        val premiumD = async { runCatching { Http.fetchJson("$BASE/fapi/v1/premiumIndex?symbol=$SYMBOL") } }
        val fundingD = async { runCatching { Http.fetchJsonArray("$BASE/fapi/v1/fundingRate?symbol=$SYMBOL&limit=21") } }
        val oiD = async { runCatching { Http.fetchJsonArray("$BASE/futures/data/openInterestHist?symbol=$SYMBOL&period=1h&limit=25") } }
        val topPosD = async { runCatching { Http.fetchJsonArray("$BASE/futures/data/topLongShortPositionRatio?symbol=$SYMBOL&period=1h&limit=2") } }
        val topAccD = async { runCatching { Http.fetchJsonArray("$BASE/futures/data/topLongShortAccountRatio?symbol=$SYMBOL&period=1h&limit=2") } }
        val globalAccD = async { runCatching { Http.fetchJsonArray("$BASE/futures/data/globalLongShortAccountRatio?symbol=$SYMBOL&period=1h&limit=2") } }
        val takerD = async { runCatching { Http.fetchJsonArray("$BASE/futures/data/takerlongshortRatio?symbol=$SYMBOL&period=1h&limit=12") } }

        val premium: JSONObject? = premiumD.await().getOrNull()
        val fundingHist: JSONArray? = fundingD.await().getOrNull()
        val oiHist: JSONArray? = oiD.await().getOrNull()
        val topPos: JSONArray? = topPosD.await().getOrNull()
        val topAcc: JSONArray? = topAccD.await().getOrNull()
        val globalAcc: JSONArray? = globalAccD.await().getOrNull()
        val taker: JSONArray? = takerD.await().getOrNull()

        fun last(arr: JSONArray?): JSONObject? =
            if (arr != null && arr.length() > 0) arr.getJSONObject(arr.length() - 1) else null

        fun avg(arr: JSONArray?, field: String): Double? {
            if (arr == null || arr.length() == 0) return null
            var sum = 0.0
            for (i in 0 until arr.length()) sum += arr.getJSONObject(i).getString(field).toDouble()
            return sum / arr.length()
        }

        var oiBtc: Double? = null
        var oiUsd: Double? = null
        var oiChange24hPct: Double? = null
        if (oiHist != null && oiHist.length() >= 2) {
            val first = oiHist.getJSONObject(0)
            val latest = oiHist.getJSONObject(oiHist.length() - 1)
            oiBtc = latest.getString("sumOpenInterest").toDouble()
            oiUsd = latest.getString("sumOpenInterestValue").toDouble()
            val firstOi = first.getString("sumOpenInterest").toDouble()
            oiChange24hPct = (oiBtc - firstOi) / firstOi * 100
        }

        val out = Derivatives(
            fundingRatePct = premium?.getString("lastFundingRate")?.toDoubleOrNull()?.times(100),
            fundingAvg7dPct = avg(fundingHist, "fundingRate")?.times(100),
            markPrice = premium?.getString("markPrice")?.toDoubleOrNull(),
            oiBtc = oiBtc,
            oiUsd = oiUsd,
            oiChange24hPct = oiChange24hPct,
            topPositionRatio = last(topPos)?.getString("longShortRatio")?.toDoubleOrNull(),
            topAccountRatio = last(topAcc)?.getString("longShortRatio")?.toDoubleOrNull(),
            globalAccountRatio = last(globalAcc)?.getString("longShortRatio")?.toDoubleOrNull(),
            takerBuySellRatio12h = avg(taker, "buySellRatio"),
        )

        val gotAnything = listOf(
            out.fundingRatePct, out.fundingAvg7dPct, out.markPrice, out.oiBtc, out.oiUsd,
            out.oiChange24hPct, out.topPositionRatio, out.topAccountRatio,
            out.globalAccountRatio, out.takerBuySellRatio12h,
        ).any { it != null }
        if (!gotAnything) throw Exception("all Binance futures endpoints failed")
        out
    }
}
