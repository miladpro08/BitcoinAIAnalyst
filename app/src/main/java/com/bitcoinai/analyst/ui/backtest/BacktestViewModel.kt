package com.bitcoinai.analyst.ui.backtest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.backtest.BacktestConfig
import com.bitcoinai.analyst.backtest.BacktestEngine
import com.bitcoinai.analyst.backtest.BacktestResult
import com.bitcoinai.analyst.backtest.Strategies
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.HistoryResult
import com.bitcoinai.analyst.data.MarketRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BacktestUiState(
    val timeframe: Timeframe = Timeframe.H1,
    val rangeDays: Int = 90,
    val strategies: List<String> = Strategies.all().map { it.name },
    val strategyIndex: Int = 1,
    val feePctText: String = "0.10",
    val slippagePctText: String = "0.05",
    val capitalText: String = "10000",
    val historyLoading: Boolean = false,
    val history: HistoryResult? = null,
    val historyNotice: String? = null,
    val backtestRunning: Boolean = false,
    val result: BacktestResult? = null,
    val comparison: List<BacktestResult>? = null,
    val error: String? = null,
)

class BacktestViewModel(
    private val repository: MarketRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(BacktestUiState())
    val state: StateFlow<BacktestUiState> = _state.asStateFlow()

    fun selectTimeframe(tf: Timeframe) {
        if (tf == _state.value.timeframe) return
        _state.update {
            it.copy(timeframe = tf, history = null, historyNotice = null, result = null, comparison = null, error = null)
        }
    }

    fun selectRange(days: Int) {
        if (days == _state.value.rangeDays) return
        _state.update {
            it.copy(rangeDays = days, history = null, historyNotice = null, result = null, comparison = null, error = null)
        }
    }

    fun selectStrategy(index: Int) {
        if (index in _state.value.strategies.indices) _state.update { it.copy(strategyIndex = index, result = null, error = null) }
    }

    fun updateFee(text: String) { _state.update { it.copy(feePctText = text) } }
    fun updateSlippage(text: String) { _state.update { it.copy(slippagePctText = text) } }
    fun updateCapital(text: String) { _state.update { it.copy(capitalText = text) } }

    fun loadHistory() {
        if (_state.value.historyLoading) return
        viewModelScope.launch {
            _state.update { it.copy(historyLoading = true, error = null, result = null, comparison = null, historyNotice = null) }
            try {
                val tf = _state.value.timeframe
                val days = _state.value.rangeDays
                val result = fetchHistory(tf, days)
                if (_state.value.timeframe != tf || _state.value.rangeDays != days) return@launch
                _state.update {
                    it.copy(
                        historyLoading = false,
                        history = result,
                        historyNotice = historyNotice(tf, days, result),
                        error = if (result.candles.isEmpty()) result.error ?: "No historical data available." else null,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(historyLoading = false, error = e.message ?: "Unable to load historical data.") }
            }
        }
    }

    fun runBacktest() {
        if (_state.value.historyLoading || _state.value.backtestRunning) return
        viewModelScope.launch {
            val config = parseConfig() ?: return@launch
            val tf = _state.value.timeframe
            val days = _state.value.rangeDays
            var history = _state.value.history
            if (history == null) {
                _state.update { it.copy(historyLoading = true, error = null, result = null, comparison = null, historyNotice = null) }
                history = try {
                    fetchHistory(tf, days)
                } catch (e: Exception) {
                    _state.update { it.copy(historyLoading = false, error = e.message ?: "Unable to load historical data.") }
                    return@launch
                }
                if (_state.value.timeframe != tf || _state.value.rangeDays != days) return@launch
                _state.update {
                    it.copy(
                        historyLoading = false,
                        history = history,
                        historyNotice = historyNotice(tf, days, history),
                        error = if (history.candles.isEmpty()) history.error ?: "No historical data available." else null,
                    )
                }
            }
            if (history.candles.isEmpty()) {
                _state.update { it.copy(error = history.error ?: "No historical data available. Load a range first.") }
                return@launch
            }
            val spec = Strategies.all().getOrNull(_state.value.strategyIndex) ?: Strategies.emaCross(20, 50)
            _state.update { it.copy(backtestRunning = true, error = null, comparison = null) }
            try {
                val result = withContext(Dispatchers.Default) { BacktestEngine.run(history.candles, tf, spec, config) }
                _state.update { it.copy(backtestRunning = false, result = result) }
            } catch (e: Exception) {
                _state.update { it.copy(backtestRunning = false, error = e.message ?: "Backtest failed.") }
            }
        }
    }

    fun runComparison() {
        if (_state.value.historyLoading || _state.value.backtestRunning) return
        viewModelScope.launch {
            val config = parseConfig() ?: return@launch
            val tf = _state.value.timeframe
            val days = _state.value.rangeDays
            var history = _state.value.history
            if (history == null) {
                _state.update { it.copy(historyLoading = true, error = null, result = null, comparison = null, historyNotice = null) }
                history = try {
                    fetchHistory(tf, days)
                } catch (e: Exception) {
                    _state.update { it.copy(historyLoading = false, error = e.message ?: "Unable to load historical data.") }
                    return@launch
                }
                if (_state.value.timeframe != tf || _state.value.rangeDays != days) return@launch
                _state.update {
                    it.copy(
                        historyLoading = false,
                        history = history,
                        historyNotice = historyNotice(tf, days, history),
                        error = if (history.candles.isEmpty()) history.error ?: "No historical data available." else null,
                    )
                }
            }
            if (history.candles.isEmpty()) {
                _state.update { it.copy(error = history.error ?: "No historical data available. Load a range first.") }
                return@launch
            }
            _state.update { it.copy(backtestRunning = true, error = null, result = null) }
            try {
                val results = withContext(Dispatchers.Default) {
                    Strategies.all().map { spec -> BacktestEngine.run(history.candles, tf, spec, config) }
                }
                _state.update { it.copy(backtestRunning = false, comparison = results) }
            } catch (e: Exception) {
                _state.update { it.copy(backtestRunning = false, error = e.message ?: "Comparison failed.") }
            }
        }
    }

    private suspend fun fetchHistory(tf: Timeframe, days: Int): HistoryResult {
        val now = clock()
        val end = now
        val start = now - days * 86_400_000L
        return repository.loadHistory(tf, start, end, maxCandles = MAX_CANDLES)
    }

    private fun historyNotice(tf: Timeframe, days: Int, result: HistoryResult): String? {
        if (result.candles.isEmpty()) return null
        val expected = (days * 86_400_000L / tf.millis).toInt()
        val capped = expected > MAX_CANDLES
        val parts = ArrayList<String>()
        if (capped) parts += "The API is queried in pages, and this app keeps the most recent $MAX_CANDLES candles per range for speed and memory."
        if (!result.live) parts += "Network unavailable: showing cached candles instead (last update ${com.bitcoinai.analyst.ui.Fmt.dateTime(result.lastSuccessAt)})."
        if (result.candles.size < expected.coerceAtMost(MAX_CANDLES) * 0.8 && result.live) {
            parts += "Only ${result.candles.size} candles were returned for this range."
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun parseConfig(): BacktestConfig? {
        val s = _state.value
        val feePct = s.feePctText.trim().toDoubleOrNull()
        val slipPct = s.slippagePctText.trim().toDoubleOrNull()
        val capital = s.capitalText.trim().toDoubleOrNull()
        if (feePct == null || feePct < 0.0 || feePct > 5.0) {
            _state.update { it.copy(error = "Trading fee must be a number between 0% and 5%.") }
            return null
        }
        if (slipPct == null || slipPct < 0.0 || slipPct > 5.0) {
            _state.update { it.copy(error = "Slippage must be a number between 0% and 5%.") }
            return null
        }
        if (capital == null || capital < 100.0 || capital > 100_000_000.0) {
            _state.update { it.copy(error = "Starting capital must be a number between 100 and 100,000,000.") }
            return null
        }
        return BacktestConfig(initialCapital = capital, feeRate = feePct / 100.0, slippageRate = slipPct / 100.0)
    }

    companion object {
        const val MAX_CANDLES = 3000
    }
}
