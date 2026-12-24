package pt.fullsix.btcwhale.data.sources

import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.TelegramFeed
import pt.fullsix.btcwhale.data.TgEvent
import pt.fullsix.btcwhale.data.TgMessage
import pt.fullsix.btcwhale.data.TgNetflow
import java.time.OffsetDateTime
import kotlin.math.roundToInt

// Port of src/sources/telegram.js
// Realtime(ish) Whale Alert feed via the public Telegram channel preview
// (https://t.me/s/<channel>) — no account, bot token, or API key needed.
// Note: the guide's @whale_alert channel went silent in 2020; the live
// official channel is @whale_alert_io (default, override in Settings).
object Telegram {

    private val EXCHANGE_NAMES = listOf(
        "binance", "coinbase", "kraken", "okex", "okx", "bitfinex", "huobi", "htx", "bybit",
        "bitstamp", "gemini", "kucoin", "gate.io", "gateio", "crypto.com", "cryptocom",
        "bitget", "mexc", "upbit", "bithumb", "deribit", "bitmex", "robinhood", "bittrex",
        "poloniex", "korbit", "coinone", "bitflyer", "luno", "coincheck", "cex.io", "whitebit",
    )

    private val STABLECOINS = setOf("USDT", "USDC", "DAI", "TUSD", "FDUSD", "PYUSD")

    private fun isExchange(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val n = name.lowercase()
        return EXCHANGE_NAMES.any { n.contains(it) }
    }

    private fun decode(s: String): String = s
        .replace(Regex("<br\\s*/?>"), " ")
        .replace(Regex("<[^>]*>"), "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace(Regex("&#(\\d+);")) { m ->
            String(Character.toChars(m.groupValues[1].toInt()))
        }
        .replace(Regex("\\s+"), " ")
        .trim()

    private val MSG_RE = Regex(
        "([\\d,]+(?:\\.\\d+)?)\\s*[#$]\\s?([A-Za-z0-9]+)\\s*\\(\\s*([\\d,]+(?:\\.\\d+)?)\\s*USD\\s*\\)\\s*" +
            "(transferred|minted|burned|locked|unlocked)(?:\\s+(?:from|at)\\s+(.*?))?(?:\\s+to\\s+(.*))?$",
        RegexOption.IGNORE_CASE,
    )

    // "2,384 $BTC (112,302,863 USD) transferred from #Gemini to unknown wallet"
    fun parseWhaleMessage(raw: String): TgEvent? {
        val text = raw.replace(Regex("\\s*(Details|Tx:.*)$", RegexOption.IGNORE_CASE), "").trim()
        val m = MSG_RE.find(text) ?: return null
        fun num(x: String) = x.replace(",", "").toDouble()
        fun clean(x: String?): String? = x?.removePrefix("#")?.trim()?.ifBlank { null }

        val amount = num(m.groupValues[1])
        val symbol = m.groupValues[2].uppercase()
        val usd = num(m.groupValues[3])
        val action = m.groupValues[4].lowercase()
        val from = clean(m.groupValues[5].ifBlank { null })
        val to = clean(m.groupValues[6].ifBlank { null })

        val fromEx = isExchange(from)
        val toEx = isExchange(to)
        val kind = if (symbol == "BTC" && action == "transferred") {
            when {
                toEx && !fromEx -> "btc-inflow"
                fromEx && !toEx -> "btc-outflow"
                fromEx && toEx -> "btc-internal"
                else -> "btc-unknown"
            }
        } else if (symbol in STABLECOINS) {
            when {
                action == "minted" -> "stable-mint"
                action == "burned" -> "stable-burn"
                toEx && !fromEx -> "stable-inflow" // dry powder arriving at exchanges
                else -> "stable-other"
            }
        } else "other"

        return TgEvent(amount, symbol, usd, action, from, to, kind)
    }

    suspend fun getFeed(channel: String): TelegramFeed {
        val html = Http.fetchText("https://t.me/s/$channel", headers = mapOf("Accept" to "text/html"))
        val blockRe = Regex(
            "data-post=\"${Regex.escape(channel)}/(\\d+)\"([\\s\\S]*?)(?=data-post=\"${Regex.escape(channel)}/\\d+\"|$)"
        )
        val textRe = Regex("tgme_widget_message_text[^>]*>([\\s\\S]*?)</div>")
        val timeRe = Regex("<time datetime=\"([^\"]+)\"")

        val messages = mutableListOf<TgMessage>()
        for (b in blockRe.findAll(html)) {
            val body = b.groupValues[2]
            val textHtml = textRe.find(body)?.groupValues?.get(1) ?: continue
            val datetime = timeRe.find(body)?.groupValues?.get(1)
            val text = decode(textHtml)
            val time = datetime?.let {
                runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
            }
            messages.add(TgMessage(b.groupValues[1].toLong(), time, text, parseWhaleMessage(text)))
        }
        messages.sortBy { it.id }

        // BTC exchange netflow over whatever window the visible messages span
        val btc = messages.filter { it.event?.kind?.startsWith("btc-") == true }
        fun sum(kind: String) = btc.filter { it.event!!.kind == kind }.sumOf { it.event!!.amount }
        val times = messages.mapNotNull { it.time }
        val windowHours = if (times.size >= 2) (times.max() - times.min()) / 3600_000.0 else null
        val stableToExchangeUsd = messages
            .filter { it.event?.kind == "stable-inflow" }
            .sumOf { it.event!!.usd }

        val netflow = TgNetflow(
            inflowBtc = sum("btc-inflow"),
            outflowBtc = sum("btc-outflow"),
            internalBtc = sum("btc-internal"),
            unknownBtc = sum("btc-unknown"),
            btcEventCount = btc.size,
            stableToExchangeUsd = stableToExchangeUsd,
            windowHours = windowHours?.let { (it * 10).roundToInt() / 10.0 },
        )

        return TelegramFeed(channel, messages, netflow)
    }
}
