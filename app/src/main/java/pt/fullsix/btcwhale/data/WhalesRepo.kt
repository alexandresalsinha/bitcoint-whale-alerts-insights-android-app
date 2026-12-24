package pt.fullsix.btcwhale.data

import org.json.JSONObject
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.core.Http
import pt.fullsix.btcwhale.data.sources.BlockchainInfo
import pt.fullsix.btcwhale.data.sources.Blockchair
import pt.fullsix.btcwhale.data.sources.DiscoveredTx
import pt.fullsix.btcwhale.data.sources.MempoolSpace
import kotlin.math.roundToInt

// Port of src/whales.js — discovery → classification → dormancy (guide steps 1–3).
object WhalesRepo {

    private const val YEAR_MS = 365.25 * 24 * 3600_000.0

    private data class Classified(
        val classification: String,
        val exchange: String?,
        val flowBtc: Double,
        val totalBtc: Double,
    )

    // PDF step 2 "Identify Entity": classify each large tx as exchange inflow,
    // outflow, internal reshuffle (noise — both sides are the same kind of entity),
    // or unknown wallet-to-wallet.
    private fun classify(tx: JSONObject): Classified {
        val vin = tx.optJSONArray("vin")
        val vout = tx.optJSONArray("vout")

        val inLabels = linkedSetOf<String>()
        if (vin != null) for (i in 0 until vin.length()) {
            val prevout = vin.getJSONObject(i).optJSONObject("prevout")
            val label = Exchanges.labelFor(prevout?.optString("scriptpubkey_address")?.ifBlank { null })
            if (label != null) inLabels.add(label)
        }

        data class Out(val btc: Double, val label: String?)
        val outs = mutableListOf<Out>()
        if (vout != null) for (i in 0 until vout.length()) {
            val o = vout.getJSONObject(i)
            outs.add(
                Out(
                    btc = o.optLong("value", 0) / 1e8,
                    label = Exchanges.labelFor(o.optString("scriptpubkey_address").ifBlank { null }),
                )
            )
        }
        val outLabels = outs.mapNotNull { it.label }.toCollection(linkedSetOf())
        val totalBtc = outs.sumOf { it.btc }

        if (inLabels.isNotEmpty() && outLabels.isNotEmpty()) {
            return Classified("internal", (inLabels + outLabels).joinToString(" / "), 0.0, totalBtc)
        }
        if (outLabels.isNotEmpty()) {
            val flowBtc = outs.filter { it.label != null }.sumOf { it.btc }
            return Classified("inflow", outLabels.joinToString(" / "), flowBtc, totalBtc)
        }
        if (inLabels.isNotEmpty()) {
            // Coins leaving a known exchange wallet toward unlabeled addresses.
            val flowBtc = outs.filter { it.label == null }.sumOf { it.btc }
            return Classified("outflow", inLabels.joinToString(" / "), flowBtc, totalBtc)
        }
        return Classified("unknown", null, totalBtc, totalBtc)
    }

    // Dormant-coin check: how old are the coins being spent? (PDF: "Dormant Wallet Activation")
    private suspend fun oldestInputAgeYears(tx: JSONObject, prevTxCache: MutableMap<String, JSONObject>): Double? {
        val vin = tx.optJSONArray("vin") ?: return null
        val prevTxids = linkedSetOf<String>()
        for (i in 0 until vin.length()) {
            val txid = vin.getJSONObject(i).optString("txid").ifBlank { null }
            if (txid != null) prevTxids.add(txid)
            if (prevTxids.size >= 2) break
        }
        var oldest: Long? = null
        for (txid in prevTxids) {
            try {
                val prev = prevTxCache.getOrPut(txid) { MempoolSpace.getTx(txid) }
                val t = prev.optJSONObject("status")?.optLong("block_time", 0) ?: 0
                if (t > 0 && (oldest == null || t < oldest)) oldest = t
            } catch (_: Exception) {
                // ignore: dormancy is best-effort
            }
        }
        return oldest?.let { (System.currentTimeMillis() - it * 1000) / YEAR_MS }
    }

    suspend fun collectWhaleTxs(config: Config): Whales {
        var discovered: List<DiscoveredTx>
        var windowHours: Double? = config.lookbackHours
        var discoverySource = "blockchair"
        try {
            discovered = Blockchair.findLargeTxs(
                minBtc = config.whaleMinBtc,
                lookbackHours = config.lookbackHours,
            )
        } catch (err: Exception) {
            // Blockchair throttles shared IPs aggressively — fall back to scanning
            // recent blocks straight from blockchain.info (shorter window, same data).
            val scan = BlockchainInfo.scanRecentBlocks(config.whaleMinBtc, config.fallbackBlocks)
            discovered = scan.txs
            windowHours = scan.windowHours?.let { (it * 10).roundToInt() / 10.0 }
            discoverySource = "blockchain.info (blockchair: ${err.message})"
        }

        val top = discovered.take(config.maxTxDetails)
        val details = Http.pool(top, 4) { MempoolSpace.getTx(it.txid) }

        val prevTxCache = mutableMapOf<String, JSONObject>()
        val txs = mutableListOf<WhaleTx>()
        for (i in top.indices) {
            val meta = top[i]
            val d = details[i].getOrNull()
            if (d == null || !d.has("vin")) {
                txs.add(
                    WhaleTx(meta.txid, meta.time, meta.btc, "unknown", null, meta.btc, meta.btc, null)
                )
                continue
            }
            val c = classify(d)
            txs.add(
                WhaleTx(meta.txid, meta.time, meta.btc, c.classification, c.exchange, c.flowBtc, c.totalBtc, null)
            )
        }

        // Input-age check only for the largest few non-internal txs (keeps API usage polite).
        val candidates = txs
            .filter { it.classification != "internal" }
            .sortedByDescending { it.btc }
            .take(config.dormantCheckTxs)
        for (t in candidates) {
            val i = top.indexOfFirst { it.txid == t.txid }
            val d = if (i >= 0) details[i].getOrNull() else null
            if (d != null) {
                val age = oldestInputAgeYears(d, prevTxCache)
                val idx = txs.indexOfFirst { it.txid == t.txid }
                if (idx >= 0) txs[idx] = txs[idx].copy(dormantYears = age)
            }
        }

        fun sumBy(cls: String) = txs.filter { it.classification == cls }.sumOf { it.flowBtc }
        val netflow = Netflow(
            inflowBtc = sumBy("inflow"),
            outflowBtc = sumBy("outflow"),
            internalBtc = txs.filter { it.classification == "internal" }.sumOf { it.totalBtc },
            unknownBtc = sumBy("unknown"),
            discoveredCount = discovered.size,
            analyzedCount = txs.size,
            windowHours = windowHours,
            discoverySource = discoverySource,
        )

        val dormant = txs.filter { it.dormantYears != null && it.dormantYears >= config.dormantYears }

        return Whales(txs, netflow, dormant)
    }
}
