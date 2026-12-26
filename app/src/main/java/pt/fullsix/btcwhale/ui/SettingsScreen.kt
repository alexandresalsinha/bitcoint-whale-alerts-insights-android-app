package pt.fullsix.btcwhale.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pt.fullsix.btcwhale.core.Config

@Composable
fun SettingsScreen(
    config: Config,
    onSave: (Config) -> Unit,
    onBack: () -> Unit,
) {
    val w = LocalWhale.current

    var whaleMinBtc by remember { mutableStateOf(config.whaleMinBtc.toString()) }
    var lookbackHours by remember { mutableStateOf(config.lookbackHours.toString()) }
    var dormantYears by remember { mutableStateOf(config.dormantYears.toString()) }
    var largeTradeUsd by remember { mutableStateOf(config.largeTradeUsd.toString()) }
    var wallRangePct by remember { mutableStateOf(config.wallRangePct.toString()) }
    var refreshSec by remember { mutableStateOf(config.refreshSec.toString()) }
    var telegramChannel by remember { mutableStateOf(config.telegramChannel) }
    var telegramPollSec by remember { mutableStateOf(config.telegramPollSec.toString()) }
    var geminiKey by remember { mutableStateOf(config.geminiKey) }
    var geminiModel by remember { mutableStateOf(config.geminiModel) }
    var aiRefreshMin by remember { mutableStateOf(config.aiRefreshMin.toString()) }
    var whaleAlertKey by remember { mutableStateOf(config.whaleAlertKey) }
    var displayEur by remember { mutableStateOf(config.currency == "EUR") }
    var watchEnabled by remember { mutableStateOf(config.watchEnabled) }
    var watchMinBtc by remember { mutableStateOf(config.watchMinBtc.toString()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (!granted) watchEnabled = false }

    Column(
        Modifier
            .fillMaxSize()
            .background(w.page)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Settings", color = w.ink, fontSize = 18.sp)

        @Composable
        fun numField(label: String, value: String, onChange: (String) -> Unit) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        CardTitle("Whale discovery")
        numField("Whale minimum (BTC)", whaleMinBtc) { whaleMinBtc = it }
        numField("Lookback window (hours)", lookbackHours) { lookbackHours = it }
        numField("Dormant age (years)", dormantYears) { dormantYears = it }

        CardTitle("Market structure")
        numField("Large trade threshold (USD)", largeTradeUsd) { largeTradeUsd = it }
        numField("Wall scan range (% from mid)", wallRangePct) { wallRangePct = it }

        CardTitle("Runtime")
        numField("Dashboard refresh (seconds)", refreshSec) { refreshSec = it }
        OutlinedTextField(
            value = telegramChannel, onValueChange = { telegramChannel = it },
            label = { Text("Telegram channel") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        numField("Telegram poll (seconds)", telegramPollSec) { telegramPollSec = it }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Display in EUR", color = w.ink, fontSize = 14.sp)
                Text("Converted from USD at the live rate", color = w.muted, fontSize = 11.sp)
            }
            Switch(checked = displayEur, onCheckedChange = { displayEur = it })
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Background whale watch", color = w.ink, fontSize = 14.sp)
                Text(
                    "Notify on significant transfers and market-bias shifts (~15 min checks)",
                    color = w.muted, fontSize = 11.sp,
                )
            }
            Switch(
                checked = watchEnabled,
                onCheckedChange = { on ->
                    watchEnabled = on
                    if (on && Build.VERSION.SDK_INT >= 33) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            )
        }
        numField("Notify threshold (BTC per transfer)", watchMinBtc) { watchMinBtc = it }

        // Many OEMs kill periodic background work unless the app is exempted
        // from battery optimization — without this, no notifications arrive.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val batteryExempt = remember {
            ctx.getSystemService(android.os.PowerManager::class.java)
                .isIgnoringBatteryOptimizations(ctx.packageName)
        }
        if (!batteryExempt) {
            Button(onClick = {
                ctx.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:${ctx.packageName}"),
                    )
                )
            }) { Text("Allow unrestricted battery use") }
            Text(
                "Recommended: without this, many phones silently kill the 15-minute background whale checks.",
                color = w.muted, fontSize = 11.sp,
            )
        }

        CardTitle("Optional API keys")
        OutlinedTextField(
            value = geminiKey, onValueChange = { geminiKey = it },
            label = { Text("Gemini API key (AI insights)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = geminiModel, onValueChange = { geminiModel = it },
            label = { Text("Gemini model") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        numField("AI refresh (minutes between Gemini calls)", aiRefreshMin) { aiRefreshMin = it }
        OutlinedTextField(
            value = whaleAlertKey, onValueChange = { whaleAlertKey = it },
            label = { Text("Whale Alert API key") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                val d = Config()
                onSave(
                    Config(
                        whaleMinBtc = whaleMinBtc.toDoubleOrNull()?.takeIf { it > 0 } ?: d.whaleMinBtc,
                        lookbackHours = lookbackHours.toDoubleOrNull()?.takeIf { it > 0 } ?: d.lookbackHours,
                        dormantYears = dormantYears.toDoubleOrNull()?.takeIf { it > 0 } ?: d.dormantYears,
                        largeTradeUsd = largeTradeUsd.toDoubleOrNull()?.takeIf { it > 0 } ?: d.largeTradeUsd,
                        wallRangePct = wallRangePct.toDoubleOrNull()?.takeIf { it > 0 } ?: d.wallRangePct,
                        refreshSec = refreshSec.toIntOrNull()?.takeIf { it > 0 } ?: d.refreshSec,
                        currency = if (displayEur) "EUR" else "USD",
                        telegramChannel = telegramChannel.ifBlank { d.telegramChannel },
                        telegramPollSec = telegramPollSec.toIntOrNull()?.takeIf { it > 0 } ?: d.telegramPollSec,
                        geminiKey = geminiKey.trim(),
                        geminiModel = geminiModel.ifBlank { d.geminiModel },
                        aiRefreshMin = aiRefreshMin.toIntOrNull()?.takeIf { it > 0 } ?: d.aiRefreshMin,
                        whaleAlertKey = whaleAlertKey.trim(),
                        watchEnabled = watchEnabled,
                        watchMinBtc = watchMinBtc.toDoubleOrNull()?.takeIf { it > 0 } ?: d.watchMinBtc,
                    )
                )
            }) { Text("Save") }
            TextButton(onClick = onBack) { Text("Cancel") }
        }
    }
}
