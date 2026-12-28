package com.bitcoinai.analyst.ui.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.SourceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AboutUiState(
    val sources: List<SourceInfo> = emptyList(),
    val cachedCandles: Int = 0,
    val loading: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
)

class AboutViewModel(private val repository: MarketRepository) : ViewModel() {

    private val _state = MutableStateFlow(AboutUiState())
    val state: StateFlow<AboutUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null) }
            try {
                val sources = repository.dataStatus()
                val count = repository.totalCachedCandles()
                _state.update { it.copy(loading = false, sources = sources, cachedCandles = count) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, message = e.message ?: "Could not read local data status.", messageIsError = true) }
            }
        }
    }

    fun clearCache() {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null) }
            try {
                repository.clearMarketCache()
                val sources = repository.dataStatus()
                val count = repository.totalCachedCandles()
                _state.update {
                    it.copy(
                        loading = false, sources = sources, cachedCandles = count,
                        message = "Market cache cleared. Saved alerts, settings and paper portfolio were kept.",
                        messageIsError = false,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, message = e.message ?: "Could not clear the cache.", messageIsError = true) }
            }
        }
    }
}
