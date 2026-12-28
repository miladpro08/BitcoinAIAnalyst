package com.bitcoinai.analyst.ui.paper

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.PaperRepository
import com.bitcoinai.analyst.data.PriceQuote
import com.bitcoinai.analyst.paper.PaperPortfolio
import com.bitcoinai.analyst.paper.PaperTradeRecord
import com.bitcoinai.analyst.paper.TradeSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PaperUiState(
    val portfolio: PaperPortfolio? = null,
    val trades: List<PaperTradeRecord> = emptyList(),
    val quote: PriceQuote? = null,
    val quoteLoading: Boolean = false,
    val side: TradeSide = TradeSide.BUY,
    val buyAmountText: String = "1000",
    val sellQtyText: String = "",
    val message: String? = null,
    val messageIsError: Boolean = false,
    val resetDialog: Boolean = false,
    val resetBalanceText: String = "10000",
)

class PaperViewModel(
    private val paperRepository: PaperRepository,
    private val marketRepository: MarketRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(PaperUiState())
    val state: StateFlow<PaperUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            paperRepository.observePortfolio().collect { p -> _state.update { it.copy(portfolio = p) } }
        }
        viewModelScope.launch {
            paperRepository.observeTrades().collect { t -> _state.update { it.copy(trades = t) } }
        }
        viewModelScope.launch {
            try {
                paperRepository.ensurePortfolio()
            } catch (_: Exception) {
            }
        }
        refreshPrice()
    }

    fun refreshPrice() {
        if (_state.value.quoteLoading) return
        viewModelScope.launch {
            _state.update { it.copy(quoteLoading = true) }
            val quote = try {
                marketRepository.latestPrice()
            } catch (e: Exception) {
                null
            }
            _state.update { it.copy(quoteLoading = false, quote = quote) }
        }
    }

    fun selectSide(side: TradeSide) { _state.update { it.copy(side = side, message = null) } }
    fun updateBuyAmount(text: String) { _state.update { it.copy(buyAmountText = text) } }
    fun updateSellQty(text: String) { _state.update { it.copy(sellQtyText = text) } }
    fun showResetDialog(show: Boolean) { _state.update { it.copy(resetDialog = show, message = null) } }
    fun updateResetBalance(text: String) { _state.update { it.copy(resetBalanceText = text) } }

    fun sellAll() {
        val btc = _state.value.portfolio?.btc ?: 0.0
        if (btc <= 0.0) {
            _state.update { it.copy(message = "You hold no simulated BTC to sell.", messageIsError = true) }
            return
        }
        _state.update { it.copy(sellQtyText = String.format(java.util.Locale.US, "%.6f", btc)) }
    }

    fun executeBuy() {
        val s = _state.value
        val quote = s.quote
        if (quote == null) {
            _state.update { it.copy(message = "No price available. Refresh the price before trading.", messageIsError = true) }
            return
        }
        val amount = s.buyAmountText.trim().toDoubleOrNull()
        if (amount == null || amount <= 0.0) {
            _state.update { it.copy(message = "Enter a USDT amount greater than zero.", messageIsError = true) }
            return
        }
        viewModelScope.launch {
            try {
                val exec = paperRepository.buy(quote.price, amount)
                _state.update {
                    it.copy(
                        message = "Simulated buy: ${fmt(exec.trade.btcQty, 6)} BTC at ${fmt(exec.trade.fillPrice)} " +
                            "(fee ${fmt(exec.trade.fee, 2)} USDT, total ${fmt(exec.trade.total, 2)} USDT).",
                        messageIsError = false,
                    )
                }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(message = e.message ?: "Trade rejected.", messageIsError = true) }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Trade failed.", messageIsError = true) }
            }
        }
    }

    fun executeSell() {
        val s = _state.value
        val quote = s.quote
        if (quote == null) {
            _state.update { it.copy(message = "No price available. Refresh the price before trading.", messageIsError = true) }
            return
        }
        val qty = s.sellQtyText.trim().toDoubleOrNull()
        if (qty == null || qty <= 0.0) {
            _state.update { it.copy(message = "Enter a BTC amount greater than zero.", messageIsError = true) }
            return
        }
        viewModelScope.launch {
            try {
                val exec = paperRepository.sell(quote.price, qty)
                _state.update {
                    it.copy(
                        message = "Simulated sell: ${fmt(exec.trade.btcQty, 6)} BTC at ${fmt(exec.trade.fillPrice)} " +
                            "(net ${fmt(exec.trade.total, 2)} USDT, fee ${fmt(exec.trade.fee, 2)} USDT, realised P&L " +
                            "${FmtSigned(exec.trade.realizedPnl)} USDT).",
                        messageIsError = false,
                    )
                }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(message = e.message ?: "Trade rejected.", messageIsError = true) }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Trade failed.", messageIsError = true) }
            }
        }
    }

    fun reset() {
        val balance = _state.value.resetBalanceText.trim().toDoubleOrNull()
        if (balance == null || balance < 10.0 || balance > 10_000_000.0) {
            _state.update { it.copy(message = "Starting balance must be between 10 and 10,000,000 USDT.", messageIsError = true, resetDialog = false) }
            return
        }
        viewModelScope.launch {
            try {
                paperRepository.reset(balance)
                _state.update {
                    it.copy(
                        resetDialog = false,
                        message = "Paper portfolio reset with ${fmt(balance)} USDT virtual cash.",
                        messageIsError = false,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(resetDialog = false, message = e.message ?: "Reset failed.", messageIsError = true) }
            }
        }
    }

    private fun fmt(v: Double, decimals: Int = 2): String = String.format(java.util.Locale.US, "%,.${decimals}f", v)
    private fun FmtSigned(v: Double): String = String.format(java.util.Locale.US, "%+,.2f", v)
}
