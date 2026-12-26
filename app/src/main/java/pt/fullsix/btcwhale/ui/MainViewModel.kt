package pt.fullsix.btcwhale.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pt.fullsix.btcwhale.core.Config
import pt.fullsix.btcwhale.data.Collect
import pt.fullsix.btcwhale.data.Snapshot
import pt.fullsix.btcwhale.data.TgMessage
import pt.fullsix.btcwhale.data.sources.Telegram

class MainViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val snapshot: Snapshot? = null,
        val loading: Boolean = true,
        val error: String? = null,
        val feed: List<TgMessage> = emptyList(),  // newest first, max 60 (like the dashboard)
        val liveOn: Boolean = false,
        val config: Config,
    )

    private val _state = MutableStateFlow(UiState(config = Config.load(app)))
    val state: StateFlow<UiState> = _state

    private var refreshJob: Job? = null
    private var pollJob: Job? = null

    init {
        start()
    }

    /** (Re)start the refresh + live-poll loops with the current configuration. */
    fun start() {
        refreshJob?.cancel()
        pollJob?.cancel()
        val cfg = Config.load(getApplication())
        _state.update { it.copy(config = cfg) }

        refreshJob = viewModelScope.launch {
            while (isActive) {
                refreshOnce(cfg)
                delay(cfg.refreshSec * 1000L)
            }
        }
        // Live feed poll — the dashboard's SSE equivalent.
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(cfg.telegramPollSec * 1000L)
                try {
                    val feed = Telegram.getFeed(cfg.telegramChannel)
                    mergeFeed(feed.messages)
                    _state.update { it.copy(liveOn = true) }
                } catch (_: Exception) {
                    _state.update { it.copy(liveOn = false) }
                }
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch { refreshOnce(_state.value.config) }
    }

    private suspend fun refreshOnce(cfg: Config) {
        _state.update { it.copy(loading = true) }
        try {
            val snap = Collect.collectSnapshot(getApplication(), cfg, _state.value.snapshot?.ai)
            snap.telegram?.let { mergeFeed(it.messages) }
            _state.update { it.copy(snapshot = snap, loading = false, error = null) }
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
        }
    }

    private fun mergeFeed(messages: List<TgMessage>) {
        _state.update { st ->
            val byId = (st.feed + messages).associateBy { it.id }
            st.copy(feed = byId.values.sortedByDescending { it.id }.take(60))
        }
    }
}
