# 🐋 Bitcoin Whale Insights — Android

Native Android port of the [`bitcoint-whale-alerts-insights`](../bitcoint-whale-alerts-insights) Node.js app: it pulls the same free public data sources **directly on the device**, detects large BTC capital movements, classifies them, reads market structure, and condenses everything into a single weighted market bias — rendered in a Jetpack Compose dashboard that mirrors the web dashboard (light/dark).

## Features (1:1 with the Node app)

| Node app | Android app |
|---|---|
| `src/http.js` fetch + retry + pool | `core/Http.kt` (HttpURLConnection + coroutines) |
| `src/config.js` `.env` loader | `core/Config.kt` (SharedPreferences + in-app Settings screen) |
| `src/whales.js` discovery → classification → dormancy | `data/WhalesRepo.kt` |
| `src/sources/*` (Blockchair, blockchain.info, mempool.space, Binance spot/futures, Farside, CoinGecko stablecoins, Fear & Greed, FX, Telegram Whale Alert, whale-alert.io) | `data/sources/*` |
| `src/insights/analyzer.js` 12 weighted signals → overall bias | `insights/Analyzer.kt` |
| `src/insights/ai.js` Gemini second opinion | `insights/Ai.kt` (key entered in Settings) |
| `public/dashboard.html` | `ui/DashboardScreen.kt` (Compose, same palette, same sections) |
| `npm run watch` + terminal alerts | `work/WatchWorker.kt` — background WorkManager polling + notifications |
| `data/exchange-addresses.json` | `assets/exchange-addresses.json` (extend freely) |

Dashboard sections: overall bias, BTC price, whale netflow, spot ETF flow, stablecoins minted, Fear & Greed gauge, optional ✨ AI analysis, the 12 signals with diverging bars, live Whale Alert Telegram feed, whale transaction list (tap → mempool.space), order-book walls, derivatives, 7-session ETF flow bars, and the caveats footer.

## Build & run

Requires JDK 17+ and the Android SDK (platform 36). `local.properties` points at the SDK.

```sh
./gradlew assembleDebug          # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # install on a connected device/emulator
```

Or open the folder in Android Studio and press Run.

## Configuration

Everything is configurable in the in-app **Settings** screen (gear icon) — same knobs and defaults as the Node app's `.env`:

- Whale minimum (100 BTC), lookback (24 h), dormant age (2 y)
- Large trade threshold ($250k), wall scan range (±5%)
- Refresh interval (120 s), Telegram channel (`whale_alert_io`) + poll (30 s)
- Display currency EUR (live-converted) or USD
- Optional **Gemini API key** → AI analysis panel (regenerated at most every "AI refresh" minutes, default 15, to protect credits); optional **Whale Alert API key** → labeled 1h feed signal
- **Background whale watch** (on by default) → ~15-minute WorkManager checks that notify about **significant whale movements** (labeled BTC transfers ≥ the "Notify threshold", default 500 BTC) and **important insights** (overall market-bias label shifts, computed from a full background snapshot without calling Gemini)

## Notes & limitations

- Blockchair rate-limits shared IPs (HTTP 430); the app falls back to scanning the last blocks via blockchain.info — shorter window, reported honestly.
- Farside sits behind Cloudflare; on Android the request usually passes with a browser User-Agent, otherwise the ETF source degrades gracefully (lowering the confidence %, never skewing the bias).
- Android's WorkManager enforces a 15-minute minimum for periodic background work — the foreground dashboard polls the Telegram feed every 30 s while open.
- This is market intelligence tooling, **not financial advice**.
