package com.bitcoinai.analyst.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.MarketSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DashboardUiState(
    val timeframe: Timeframe = Timeframe.H1,
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val snapshot: MarketSnapshot? = null,
    val error: String? = null,
)

class DashboardViewModel(private val repository: MarketRepository) : ViewModel() {

    private val _state = MutableStateFlow(DashboardUiState())
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        // Load the timeframe represented by the initial UI state. Loading a different
        // timeframe here makes the completion guard discard the result and leaves the
        // dashboard permanently showing its loading state.
        load(_state.value.timeframe)
    }

    fun selectTimeframe(timeframe: Timeframe) {
        if (timeframe == _state.value.timeframe && _state.value.snapshot != null) return
        _state.update { it.copy(timeframe = timeframe, snapshot = null, error = null) }
        load(timeframe)
    }

    fun refresh() {
        load(_state.value.timeframe)
    }

    private fun load(timeframe: Timeframe) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val snapshot = repository.loadSnapshot(timeframe)
                if (_state.value.timeframe != timeframe) return@launch
                val fatal = snapshot.candles.isEmpty() && snapshot.ticker == null
                _state.update {
                    it.copy(
                        loading = false,
                        loadedOnce = true,
                        snapshot = snapshot,
                        error = if (fatal) {
                            snapshot.candlesError ?: snapshot.tickerError ?: "No market data available."
                        } else null,
                    )
                }
            } catch (e: Exception) {
                if (_state.value.timeframe != timeframe) return@launch
                _state.update {
                    it.copy(loading = false, loadedOnce = true, error = e.message ?: "Unable to load market data.")
                }
            }
        }
    }
}
