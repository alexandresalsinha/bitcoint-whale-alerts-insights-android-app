package pt.fullsix.btcwhale.data.sources

import android.content.Context
import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.core.WebFetcher
import pt.fullsix.btcwhale.data.EtfDay
import pt.fullsix.btcwhale.data.EtfFlows

// Port of src/sources/farside.js
// Daily Bitcoin spot-ETF net flows (PDF: "ETF Flow Trackers ... Farside Investors").
// Farside sits behind Cloudflare, which rejects the plain HTTP stack's TLS
// fingerprint (403) — like the Node app falls back to curl, this falls back to
// a hidden WebView (real Chrome network stack).
object Farside {
    private const val URL = "https://farside.co.uk/btc/"

    private fun decode(s: String): String = s
        .replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace(Regex("&#8208;|&minus;|−"), "-")
        .trim()

    // "(123.4)" => -123.4, "-" => 0 is invalid, "123.4" => 123.4 (values are US$ millions)
    private fun parseNum(cell: String?): Double? {
        if (cell.isNullOrBlank()) return null
        val neg = Regex("^\\(.*\\)$").matches(cell)
        val n = cell.replace(Regex("[(),$]"), "").toDoubleOrNull() ?: return null
        return if (neg) -n else n
    }

    private suspend fun getHtml(ctx: Context): String {
        try {
            val html = Http.fetchText(URL, headers = mapOf("Accept" to "text/html"), retries = 0)
            if (html.contains("<table")) return html
            throw Exception("blocked")
        } catch (_: Exception) {
            return WebFetcher.fetchHtml(ctx, URL)
        }
    }

    suspend fun getEtfFlows(ctx: Context): EtfFlows {
        val html = getHtml(ctx)
        if (!html.contains("<table")) throw Exception("Farside blocked the request (Cloudflare)")

        val rows = Regex("<tr[^>]*>([\\s\\S]*?)</tr>").findAll(html).map { m ->
            Regex("<t[dh][^>]*>([\\s\\S]*?)</t[dh]>").findAll(m.groupValues[1])
                .map { decode(it.groupValues[1]) }.toList()
        }.toList()

        val dateRe = Regex("^\\d{1,2} \\w{3} \\d{4}$")
        val daily = rows
            .filter { cells -> cells.size > 2 && dateRe.matches(cells[0]) }
            .mapNotNull { cells ->
                // Last numeric cell in the row is the "Total" column.
                var total: Double? = null
                for (i in cells.indices.reversed()) {
                    if (i == 0) break
                    val v = parseNum(cells[i])
                    if (v != null) { total = v; break }
                }
                total?.let { EtfDay(cells[0], it) }
            }

        if (daily.isEmpty()) throw Exception("could not parse the Farside ETF flow table (layout changed or blocked)")

        val last7 = daily.takeLast(7)
        return EtfFlows(
            latest = last7.last(),
            last7 = last7,
            sum7M = last7.sumOf { it.totalM },
        )
    }
}
