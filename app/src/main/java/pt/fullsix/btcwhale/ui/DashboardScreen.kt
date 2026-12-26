package pt.fullsix.btcwhale.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pt.fullsix.btcwhale.data.Snapshot
import pt.fullsix.btcwhale.data.TgMessage
import pt.fullsix.btcwhale.insights.Fmt.fmt
import pt.fullsix.btcwhale.insights.Fmt.hours
import pt.fullsix.btcwhale.insights.Money
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val DIR_LABEL = mapOf(
    "bullish" to "▲ bullish",
    "bearish" to "▼ bearish",
    "neutral" to "• neutral",
    "unavailable" to "– n/a",
)

private val FEED_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss")
private val UPDATED_FMT = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss")
private val TX_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: MainViewModel.UiState,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val w = LocalWhale.current
    val s = state.snapshot

    PullToRefreshBox(
        isRefreshing = state.loading && s != null,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize().background(w.page),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header(state, onOpenSettings) }

            if (s == null) {
                item {
                    WhaleCard {
                        Text(
                            if (state.loading) "loading…"
                            else "failed to load: ${state.error ?: "unknown error"}",
                            color = if (state.loading) w.muted else w.badText,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else {
                val money = Money(s.fx, s.currency)
                item { HeroCards(s, money) }
                if (s.ai != null) {
                    item { AiCard(s, money) }
                } else {
                    val geminiErr = s.sources["gemini"]?.takeIf { it.startsWith("error") }
                    if (geminiErr != null) item { AiErrorCard(geminiErr) }
                }
                item { SignalsCard(s) }
                item { LiveFeedCard(state, s) }
                item { WhaleTxCard(s) }
                item { WallsCard(s, money) }
                item { DerivativesCard(s, money) }
                if (s.etf != null) item { EtfCard(s, money) }
                item { Caveats(s) }
            }
        }
    }
}

@Composable
private fun Header(state: MainViewModel.UiState, onOpenSettings: () -> Unit) {
    val w = LocalWhale.current
    val s = state.snapshot
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("🐋 Bitcoin Whale Insights", color = w.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            val updated = s?.let {
                "updated " + Instant.ofEpochMilli(it.generatedAt).atZone(ZoneId.systemDefault()).format(UPDATED_FMT)
            } ?: "loading…"
            Text(updated, color = w.muted, fontSize = 12.sp)
            val bad = s?.sources?.filter { (_, v) -> !v.startsWith("ok") && !v.startsWith("skipped") }?.keys.orEmpty()
            if (bad.isNotEmpty()) {
                Text("⚠ degraded: ${bad.joinToString(", ")}", color = w.badText, fontSize = 12.sp)
            }
            WatchStatus(state)
        }
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = w.muted)
        }
    }
}

/** Surfaces whether the background watch is actually running on this device. */
@Composable
private fun WatchStatus(state: MainViewModel.UiState) {
    if (!state.config.watchEnabled) return
    val w = LocalWhale.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Re-read on every snapshot refresh so the line stays current.
    val key = state.snapshot?.generatedAt
    val lastRun = androidx.compose.runtime.remember(key) {
        ctx.getSharedPreferences("whale_watch", android.content.Context.MODE_PRIVATE)
            .getLong("last_run_at", 0L)
    }
    val runSummary = androidx.compose.runtime.remember(key) {
        ctx.getSharedPreferences("whale_watch", android.content.Context.MODE_PRIVATE)
            .getString("last_run_summary", null)
    }
    val notifBlocked = androidx.compose.runtime.remember(key) {
        android.os.Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    val ageMin = if (lastRun == 0L) null else (System.currentTimeMillis() - lastRun) / 60_000
    Text(
        if (ageMin == null) "watch: no background check yet"
        else "watch: checked ${ageMin}m ago · ${runSummary ?: ""}",
        color = w.muted, fontSize = 11.sp,
    )
    if (ageMin != null && ageMin > 45) {
        Text(
            "⚠ background checks stalled — tap ⚙ and allow unrestricted battery use",
            color = w.badText, fontSize = 11.sp,
        )
    }
    if (notifBlocked) {
        Text(
            "⚠ notifications blocked — enable them for Whale Insights in system settings",
            color = w.badText, fontSize = 11.sp,
        )
    }
}

// ── Hero stat cards ─────────────────────────────────────────────────────────

@Composable
private fun RowScope.HeroCell(title: String, value: String, valueColor: Color, sub: String) {
    val w = LocalWhale.current
    WhaleCard(Modifier.weight(1f)) {
        CardTitle(title)
        Spacer(Modifier.height(6.dp))
        Text(value, color = valueColor, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, color = w.muted, fontSize = 11.sp)
    }
}

@Composable
private fun HeroCards(s: Snapshot, money: Money) {
    val w = LocalWhale.current
    val sym = money.sym
    fun cv(n: Double?) = money.conv(n)
    val o = s.insights.overall

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroCell(
                "Overall bias",
                "${o.label} (${if (o.score >= 0) "+" else ""}${o.score})",
                when {
                    o.score >= 15 -> w.bull
                    o.score <= -15 -> w.bear
                    else -> w.ink
                },
                "${o.availableSignals}/${o.totalSignals} signals live · ${o.confidencePct}% data coverage",
            )
            if (s.price != null) {
                val ch = s.price.change24hPct
                HeroCell(
                    "BTC price",
                    sym + fmt(cv(s.price.price)),
                    w.ink,
                    "${if (ch >= 0) "▲" else "▼"} ${fmt(ch, 2)}% 24h · vol ${fmt(s.price.volume24hBtc)} BTC",
                )
            } else {
                HeroCell("BTC price", "—", w.ink, "")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val nf = s.whales?.netflow
            HeroCell(
                "Whale netflow (to exch.)",
                nf?.let { "${if (it.netBtc >= 0) "+" else ""}${fmt(it.netBtc)} BTC" } ?: "—",
                when {
                    nf == null -> w.ink
                    nf.netBtc > 0 -> w.bear
                    nf.netBtc < 0 -> w.bull
                    else -> w.ink
                },
                nf?.let { "in ${fmt(it.inflowBtc)} / out ${fmt(it.outflowBtc)} / unlabeled ${fmt(it.unknownBtc)} · ${hours(it.windowHours)}h" } ?: "",
            )
            val etf = s.etf
            HeroCell(
                "Spot ETF flow (latest day)",
                etf?.let { "${if (it.latest.totalM >= 0) "+" else "−"}$sym${fmt(abs(cv(it.latest.totalM) ?: 0.0))}M" } ?: "—",
                when {
                    etf == null -> w.ink
                    etf.latest.totalM > 0 -> w.bull
                    etf.latest.totalM < 0 -> w.bear
                    else -> w.ink
                },
                etf?.let { "${it.latest.date} · 7-session total ${if (it.sum7M >= 0) "+" else "−"}$sym${fmt(abs(cv(it.sum7M) ?: 0.0))}M" } ?: "",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val sc = s.stablecoins
            HeroCell(
                "Stablecoins minted (7d)",
                sc?.let { "${if (it.totalMinted7dUsd >= 0) "+" else "−"}$sym${fmt(abs(cv(it.totalMinted7dUsd) ?: 0.0) / 1e6)}M" } ?: "—",
                when {
                    sc == null -> w.ink
                    sc.totalMinted7dUsd > 0 -> w.bull
                    sc.totalMinted7dUsd < 0 -> w.bear
                    else -> w.ink
                },
                sc?.coins?.joinToString(" · ") {
                    "${it.symbol} ${if (it.minted7dUsd >= 0) "+" else "−"}$sym${fmt(abs(cv(it.minted7dUsd) ?: 0.0) / 1e6)}M"
                }?.plus(" · dry powder") ?: "",
            )
            val fg = s.fearGreed
            if (fg != null) {
                WhaleCard(Modifier.weight(1f)) {
                    CardTitle("Fear & Greed Index")
                    FearGreedGauge(
                        fg.value,
                        Modifier.fillMaxWidth().height(70.dp).padding(top = 4.dp),
                    )
                    Text(
                        "${fg.value} · ${fg.classification}",
                        color = when {
                            fg.value <= 25 -> w.badText
                            fg.value >= 75 -> w.goodText
                            else -> w.ink
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "yesterday ${fg.yesterday ?: "—"} · week ago ${fg.weekAgo ?: "—"}",
                        color = w.muted, fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ── AI analysis ─────────────────────────────────────────────────────────────

@Composable
private fun AiCard(s: Snapshot, money: Money) {
    val w = LocalWhale.current
    val ai = s.ai ?: return
    fun biasColor(b: String?) = when (b) {
        "bullish" -> w.bull
        "bearish" -> w.bear
        else -> w.muted
    }
    fun biasGlyph(b: String?) = when (b) {
        "bullish" -> "▲"
        "bearish" -> "▼"
        else -> "•"
    }
    WhaleCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("✨ AI Analysis")
            Spacer(Modifier.weight(1f))
            Text(
                "${ai.model} · ${Instant.ofEpochMilli(ai.generatedAt).atZone(ZoneId.systemDefault()).format(FEED_TIME_FMT)} · confidence ${ai.confidencePct}%",
                color = w.muted, fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(ai.headline, color = w.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(ai.summary, color = w.ink2, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        listOfNotNull(
            ai.shortTerm?.let { "short term" to it },
            ai.mediumTerm?.let { "medium term" to it },
        ).forEach { (label, o) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag("${biasGlyph(o.bias)} $label: ${o.bias}", biasColor(o.bias))
                Spacer(Modifier.width(8.dp))
                Text(o.text, color = w.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
        }
        @Composable
        fun bullets(title: String, items: List<String>) {
            if (items.isEmpty()) return
            Spacer(Modifier.height(8.dp))
            CardTitle(title)
            Spacer(Modifier.height(4.dp))
            items.forEach { Text("• $it", color = w.ink2, fontSize = 12.5.sp, modifier = Modifier.padding(bottom = 4.dp)) }
        }
        bullets("Key observations", ai.keyObservations)
        bullets("Risks", ai.risks)
        bullets("What to watch", ai.watchItems)
        if (ai.contrarianView != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Contrarian view: ${ai.contrarianView}",
                color = w.muted, fontSize = 12.sp, fontStyle = FontStyle.Italic,
            )
        }
    }
}

@Composable
private fun AiErrorCard(err: String) {
    val w = LocalWhale.current
    WhaleCard {
        SectionTitle("✨ AI Analysis")
        Spacer(Modifier.height(6.dp))
        Text("unavailable — ${err.removePrefix("error: ")}", color = w.badText, fontSize = 12.sp)
    }
}

// ── Signals ─────────────────────────────────────────────────────────────────

@Composable
private fun SignalsCard(s: Snapshot) {
    val w = LocalWhale.current
    WhaleCard {
        SectionTitle("Signals", "bar left = bearish, right = bullish · weight shown per signal")
        Spacer(Modifier.height(6.dp))
        s.insights.signals.forEachIndexed { i, sg ->
            if (i > 0) HorizontalDivider(color = w.grid, thickness = 1.dp)
            Column(Modifier.padding(vertical = 7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(sg.name, color = w.ink, fontSize = 12.5.sp)
                        Text("${sg.category} · weight ${sg.weight}", color = w.muted, fontSize = 11.sp)
                    }
                    Text(
                        DIR_LABEL[sg.direction] ?: sg.direction,
                        color = when (sg.direction) {
                            "bullish" -> w.bull
                            "bearish" -> w.bear
                            else -> w.muted
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(5.dp))
                if (sg.available) DivergingBar(sg.score, 2.0)
                Spacer(Modifier.height(4.dp))
                Text(sg.detail, color = w.ink2, fontSize = 11.5.sp)
            }
        }
    }
}

// ── Live Whale Alert feed ───────────────────────────────────────────────────

private val KIND_BADGE: Map<String, Pair<String, (WhaleColors) -> Color>> = mapOf(
    "btc-inflow" to ("→ to exchange" to { w: WhaleColors -> w.badText }),
    "btc-outflow" to ("← withdrawn" to { w: WhaleColors -> w.goodText }),
    "btc-internal" to ("↔ internal" to { w: WhaleColors -> w.muted }),
    "btc-unknown" to ("? wallet→wallet" to { w: WhaleColors -> w.muted }),
    "stable-mint" to ("mint · dry powder" to { w: WhaleColors -> w.bull }),
    "stable-burn" to ("burn" to { w: WhaleColors -> w.bear }),
    "stable-inflow" to ("dry powder → exchange" to { w: WhaleColors -> w.bull }),
)

@Composable
private fun LiveFeedCard(state: MainViewModel.UiState, s: Snapshot) {
    val w = LocalWhale.current
    WhaleCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (state.liveOn) w.goodText else w.muted)
            )
            Spacer(Modifier.width(6.dp))
            SectionTitle(
                "Live Whale Alert feed",
                s.telegram?.let { "@${it.channel} · net ${fmt(it.netflow.netBtc)} BTC to exchanges in view" } ?: "(Telegram)",
            )
        }
        Spacer(Modifier.height(6.dp))
        if (state.feed.isEmpty()) {
            Text("waiting for data…", color = w.muted, fontSize = 12.sp)
        } else {
            state.feed.take(30).forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider(color = w.grid, thickness = 1.dp)
                FeedItem(m)
            }
        }
    }
}

@Composable
private fun FeedItem(m: TgMessage) {
    val w = LocalWhale.current
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                m.time?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(FEED_TIME_FMT) } ?: "—",
                color = w.muted, fontSize = 11.5.sp,
            )
            Spacer(Modifier.width(8.dp))
            val badge = m.event?.let { KIND_BADGE[it.kind] }
            if (badge != null) Tag(badge.first, badge.second(w))
        }
        Text(m.text, color = w.ink2, fontSize = 12.5.sp)
    }
}

// ── Whale transactions ──────────────────────────────────────────────────────

@Composable
private fun WhaleTxCard(s: Snapshot) {
    val w = LocalWhale.current
    val uriHandler = LocalUriHandler.current
    val whales = s.whales
    WhaleCard {
        SectionTitle(
            "Whale transactions",
            whales?.netflow?.let {
                "≥${fmt(s.whaleMinBtc)} BTC, last ${hours(it.windowHours)}h — ${it.discoveredCount} found, top ${it.analyzedCount} analyzed"
            },
        )
        Spacer(Modifier.height(6.dp))
        if (whales == null || whales.txs.isEmpty()) {
            Text("source unavailable", color = w.muted, fontSize = 12.sp)
            return@WhaleCard
        }
        val label = mapOf(
            "inflow" to "→ to exchange",
            "outflow" to "← withdrawn",
            "internal" to "↔ internal",
            "unknown" to "? unlabeled",
        )
        whales.txs.forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider(color = w.grid, thickness = 1.dp)
            Column(
                Modifier
                    .clickable { uriHandler.openUri("https://mempool.space/tx/${t.txid}") }
                    .padding(vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t.time?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).format(TX_TIME_FMT) } ?: "—",
                        color = w.muted, fontSize = 12.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("${fmt(t.btc)} BTC", color = w.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Tag(
                        label[t.classification] ?: t.classification,
                        when (t.classification) {
                            "inflow" -> w.badText
                            "outflow" -> w.goodText
                            else -> w.muted
                        },
                    )
                }
                Row {
                    Text(
                        listOfNotNull(
                            t.exchange,
                            t.dormantYears?.takeIf { it >= s.dormantYears }?.let { "⏰ ${fmt(it, 1)}y dormant" },
                        ).joinToString(" · ").ifBlank { "—" },
                        color = w.ink2, fontSize = 11.5.sp, modifier = Modifier.weight(1f),
                    )
                    Text("${t.txid.take(10)}…", color = w.muted, fontSize = 11.5.sp)
                }
            }
        }
    }
}

// ── Order-book walls ────────────────────────────────────────────────────────

@Composable
private fun WallsCard(s: Snapshot, money: Money) {
    val w = LocalWhale.current
    val ob = s.orderBook
    val sym = money.sym
    fun cv(n: Double?) = money.conv(n)
    WhaleCard {
        SectionTitle(
            "Order-book walls",
            ob?.let { "mid $sym${fmt(cv(it.midPrice))} · ±2% depth ${fmt(it.bidDepth2PctBtc)} / ${fmt(it.askDepth2PctBtc)} BTC" },
        )
        Spacer(Modifier.height(6.dp))
        if (ob == null) {
            Text("source unavailable", color = w.muted, fontSize = 12.sp)
            return@WhaleCard
        }
        val rows = ob.buyWalls.map { it to "Buy" } + ob.sellWalls.map { it to "Sell" }
        if (rows.isEmpty()) {
            Text("No walls above threshold detected", color = w.muted, fontSize = 12.sp)
        } else {
            rows.forEachIndexed { i, (wall, side) ->
                if (i > 0) HorizontalDivider(color = w.grid, thickness = 1.dp)
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        side,
                        color = if (side == "Buy") w.goodText else w.badText,
                        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(36.dp),
                    )
                    Text("$sym${fmt(cv(wall.price))}", color = w.ink, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    Text("${fmt(wall.btc, 1)} BTC", color = w.ink, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    Text("≈$sym${fmt((cv(wall.usd) ?: 0.0) / 1e6, 1)}M", color = w.ink2, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    Text(
                        "${if (wall.distPct >= 0) "+" else ""}${fmt(wall.distPct, 2)}%",
                        color = w.muted, fontSize = 12.5.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Walls can be spoofed — weakest evidence tier.", color = w.muted, fontSize = 11.sp)
    }
}

// ── Derivatives ─────────────────────────────────────────────────────────────

@Composable
private fun DerivativesCard(s: Snapshot, money: Money) {
    val w = LocalWhale.current
    val d = s.derivatives
    WhaleCard {
        SectionTitle("Derivatives (Binance futures)")
        Spacer(Modifier.height(6.dp))
        if (d == null) {
            Text("source unavailable", color = w.muted, fontSize = 12.sp)
            return@WhaleCard
        }
        val rows = listOf(
            "Funding rate (8h)" to (d.fundingRatePct?.let { "${fmt(it, 4)}%" } ?: "—"),
            "Funding 7d avg" to (d.fundingAvg7dPct?.let { "${fmt(it, 4)}%" } ?: "—"),
            "Open interest" to (d.oiBtc?.let {
                "${fmt(it)} BTC (${if ((d.oiChange24hPct ?: 0.0) >= 0) "+" else ""}${fmt(d.oiChange24hPct, 1)}% 24h)"
            } ?: "—"),
            "Top-trader ratio (positions)" to fmt(d.topPositionRatio, 2),
            "Top-trader ratio (accounts)" to fmt(d.topAccountRatio, 2),
            "Global account ratio" to fmt(d.globalAccountRatio, 2),
            "Taker buy/sell (12h avg)" to fmt(d.takerBuySellRatio12h, 3),
        )
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) HorizontalDivider(color = w.grid, thickness = 1.dp)
            Row(Modifier.padding(vertical = 6.dp)) {
                Text(k, color = w.ink2, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Text(v, color = w.ink, fontSize = 12.5.sp)
            }
        }
    }
}

// ── Spot ETF flows ──────────────────────────────────────────────────────────

@Composable
private fun EtfCard(s: Snapshot, money: Money) {
    val w = LocalWhale.current
    val etf = s.etf ?: return
    val sym = money.sym
    fun cv(n: Double?) = money.conv(n)
    val isEur = sym == "€"
    WhaleCard {
        SectionTitle(
            "Spot ETF net flows — last 7 sessions",
            if (isEur) "€ millions, converted from US$ · Farside" else "US$ millions · Farside",
        )
        Spacer(Modifier.height(6.dp))
        val max = maxOf(etf.last7.maxOfOrNull { abs(it.totalM) } ?: 1.0, 1.0)
        etf.last7.forEach { r ->
            Row(
                Modifier.padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(r.date.take(6), color = w.muted, fontSize = 12.sp, modifier = Modifier.width(62.dp))
                DivergingBar(r.totalM, max, Modifier.weight(1f), height = 12.dp)
                Text(
                    "${if (r.totalM >= 0) "+" else "−"}$sym${fmt(abs(cv(r.totalM) ?: 0.0))}M",
                    color = when {
                        r.totalM > 0 -> w.bull
                        r.totalM < 0 -> w.bear
                        else -> w.muted
                    },
                    fontSize = 12.sp,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(78.dp),
                )
            }
        }
    }
}

// ── Footer ──────────────────────────────────────────────────────────────────

@Composable
private fun Caveats(s: Snapshot) {
    val w = LocalWhale.current
    Column {
        s.insights.caveats.forEach {
            Text("• $it", color = w.muted, fontSize = 11.5.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}
