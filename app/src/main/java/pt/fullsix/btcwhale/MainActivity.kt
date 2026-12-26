package pt.fullsix.btcwhale

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.ui.DashboardScreen
import pt.fullsix.btcwhale.ui.LocalWhale
import pt.fullsix.btcwhale.ui.MainViewModel
import pt.fullsix.btcwhale.ui.SettingsScreen
import pt.fullsix.btcwhale.ui.WhaleTheme
import pt.fullsix.btcwhale.work.WatchWorker

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WhaleTheme {
                App()
            }
        }
    }
}

@Composable
private fun App(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    val w = LocalWhale.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    // Watch notifications are on by default — ask for the permission up front.
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) {}
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            permLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Surface(Modifier.fillMaxSize().background(w.page).safeDrawingPadding(), color = w.page) {
        if (showSettings) {
            SettingsScreen(
                config = state.config,
                onSave = { cfg ->
                    Config.save(ctx, cfg)
                    if (cfg.watchEnabled) WatchWorker.schedule(ctx) else WatchWorker.cancel(ctx)
                    vm.start()
                    showSettings = false
                },
                onBack = { showSettings = false },
            )
        } else {
            DashboardScreen(
                state = state,
                onRefresh = { vm.refreshNow() },
                onOpenSettings = { showSettings = true },
            )
        }
    }
}
