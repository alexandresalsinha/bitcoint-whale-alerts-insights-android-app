package pt.fullsix.btcwhale.data

import android.content.Context
import org.json.JSONObject

/**
 * Exchange address labeling — port of src/exchanges.js.
 * Seed list of well-known, publicly documented exchange wallets ships in
 * assets/exchange-addresses.json. The more addresses listed, the better the
 * inflow/outflow classification.
 */
object Exchanges {
    @Volatile
    private var labels: Map<String, String> = emptyMap()

    fun init(ctx: Context) {
        if (labels.isNotEmpty()) return
        labels = try {
            val raw = ctx.assets.open("exchange-addresses.json").bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val map = mutableMapOf<String, String>()
            for (key in json.keys()) {
                if (!key.startsWith("_")) map[key] = json.getString(key)
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun labelFor(addr: String?): String? = if (addr == null) null else labels[addr]

    fun knownAddressCount(): Int = labels.size
}
