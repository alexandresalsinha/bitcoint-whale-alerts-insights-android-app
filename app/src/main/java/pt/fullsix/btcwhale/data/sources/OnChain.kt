package pt.fullsix.btcwhale.data.sources

import org.json.JSONObject
import pt.fullsix.btcwhale.core.Http
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Discovered-but-not-yet-classified large transaction. */
data class DiscoveredTx(val txid: String, val time: Long?, val btc: Double)

data class BlockScan(val txs: List<DiscoveredTx>, val windowHours: Double?)

// Port of src/sources/blockchair.js
// Discover recent large BTC transactions (the PDF's "Setup Alerts" step).
// Blockchair's free tier allows ~1440 requests/day without a key.
object Blockchair {
    suspend fun findLargeTxs(minBtc: Double, lookbackHours: Double, limit: Int = 40): List<DiscoveredTx> {
        val cutoff = System.currentTimeMillis() - (lookbackHours * 3600_000).toLong()
        // Date-only in the query keeps the URL clean; precise cutoff filtering happens below.
        val fromDate = Instant.ofEpochMilli(cutoff).atZone(ZoneOffset.UTC).toLocalDate().toString()
        val sats = Math.round(minBtc * 1e8)
        val url = "https://api.blockchair.com/bitcoin/transactions" +
            "?q=time($fromDate..),output_total($sats..)&s=output_total(desc)&limit=$limit"
        val json = Http.fetchJson(url)
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = mutableListOf<DiscoveredTx>()
        for (i in 0 until data.length()) {
            val t = data.getJSONObject(i)
            val timeStr = t.optString("time", "")
            val time = if (timeStr.isNotBlank()) {
                runCatching {
                    LocalDateTime.parse(timeStr.replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli()
                }.getOrNull()
            } else null
            val tx = DiscoveredTx(
                txid = t.getString("hash"),
                time = time,
                btc = t.getDouble("output_total") / 1e8,
            )
            if (tx.time == null || tx.time >= cutoff) out.add(tx)
        }
        return out
    }
}

// Port of src/sources/blockchaininfo.js
// Fallback whale discovery when Blockchair is unavailable: walk the last N
// blocks via blockchain.info's raw-block API (keyless, one request per block)
// and keep transactions whose total output clears the threshold.
object BlockchainInfo {
    private const val BASE = "https://blockchain.info"

    suspend fun scanRecentBlocks(minBtc: Double, blocks: Int = 6): BlockScan {
        val minSats = Math.round(minBtc * 1e8)
        val latest = Http.fetchJson("$BASE/latestblock")
        var hash: String? = latest.getString("hash")
        val found = mutableListOf<DiscoveredTx>()
        var oldestBlockTime: Long? = null

        var i = 0
        while (i < blocks && !hash.isNullOrBlank()) {
            val block = Http.fetchJson("$BASE/rawblock/$hash", timeoutMs = 45_000, retries = 1)
            oldestBlockTime = block.getLong("time")
            val txs = block.optJSONArray("tx")
            if (txs != null) {
                for (j in 0 until txs.length()) {
                    val tx = txs.getJSONObject(j)
                    val outs = tx.optJSONArray("out")
                    var sats = 0L
                    if (outs != null) for (k in 0 until outs.length()) sats += outs.getJSONObject(k).optLong("value", 0)
                    if (sats >= minSats) {
                        val time = if (tx.has("time")) tx.getLong("time") else block.getLong("time")
                        found.add(DiscoveredTx(tx.getString("hash"), time * 1000, sats / 1e8))
                    }
                }
            }
            hash = block.optString("prev_block", "")
            i++
        }

        found.sortByDescending { it.btc }
        val windowHours = oldestBlockTime?.let { (System.currentTimeMillis() - it * 1000) / 3600_000.0 }
        return BlockScan(found, windowHours)
    }
}

// Port of src/sources/mempoolspace.js
object MempoolSpace {
    private const val BASE = "https://mempool.space/api"

    /** Full transaction detail: inputs with prevout addresses, outputs, block time. */
    suspend fun getTx(txid: String): JSONObject = Http.fetchJson("$BASE/tx/$txid")
}
