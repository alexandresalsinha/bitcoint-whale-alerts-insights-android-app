package pt.fullsix.btcwhale.insights

import pt.fullsix.btcwhale.data.Fx
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Display-currency helper — port of src/insights/money.js. Source data stays in
 * USD; conversion happens only when rendering. Falls back to USD display if no
 * FX rate is available.
 */
class Money(fx: Fx?, currency: String) {
    private val useEur = currency == "EUR" && fx?.usdToEur != null
    val rate: Double = if (useEur) fx!!.usdToEur else 1.0
    val sym: String = if (useEur) "€" else "$"
    fun conv(n: Double?): Double? = n?.let { it * rate }
}

/** Shared number formatting — mirrors the fmt/fmtB helpers used across the Node app. */
object Fmt {
    fun fmt(n: Double?, d: Int = 0): String {
        if (n == null || n.isNaN()) return "—"
        val nf = NumberFormat.getNumberInstance(Locale.US)
        nf.maximumFractionDigits = d
        nf.minimumFractionDigits = d
        return nf.format(n)
    }

    /** Integer with thousand separators, '?' when missing (analyzer-detail style). */
    fun fmtInt(n: Double?): String {
        if (n == null || n.isNaN()) return "?"
        return NumberFormat.getIntegerInstance(Locale.US).format(n.roundToLong())
    }

    fun fmtB(n: Double?): String {
        if (n == null || n.isNaN()) return "?"
        return when {
            n >= 1e9 -> String.format(Locale.US, "%.2fB", n / 1e9)
            n >= 1e6 -> String.format(Locale.US, "%.1fM", n / 1e6)
            n >= 1e3 -> String.format(Locale.US, "%.0fk", n / 1e3)
            else -> n.roundToLong().toString()
        }
    }

    fun hours(h: Double?): String {
        if (h == null) return "?"
        return if (h % 1.0 == 0.0) h.toLong().toString() else String.format(Locale.US, "%.1f", h)
    }
}
