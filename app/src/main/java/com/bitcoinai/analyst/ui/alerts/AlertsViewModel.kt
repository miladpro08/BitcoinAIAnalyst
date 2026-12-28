package com.bitcoinai.analyst.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.alerts.AlertManager
import com.bitcoinai.analyst.alerts.AlertSetting
import com.bitcoinai.analyst.alerts.AlertType
import com.bitcoinai.analyst.data.local.AlertEventEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlertsUiState(
    val settings: List<AlertSetting> = AlertType.entries.map { AlertSetting(it, it.defaultEnabled, it.defaultThreshold) },
    val events: List<AlertEventEntity> = emptyList(),
    val checking: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
)

class AlertsViewModel(private val alertManager: AlertManager) : ViewModel() {

    private val _state = MutableStateFlow(AlertsUiState())
    val state: StateFlow<AlertsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                alertManager.ensureDefaults()
            } catch (_: Exception) {
            }
        }
        viewModelScope.launch {
            alertManager.observeSettings().collect { rows -> _state.update { it.copy(settings = rows) } }
        }
        viewModelScope.launch {
            alertManager.observeEvents(30).collect { rows -> _state.update { it.copy(events = rows) } }
        }
    }

    fun setEnabled(type: AlertType, enabled: Boolean) {
        viewModelScope.launch {
            val current = _state.value.settings.firstOrNull { it.type == type } ?: return@launch
            try {
                alertManager.updateSetting(type, enabled, current.threshold)
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Could not save alert setting.", messageIsError = true) }
            }
        }
    }

    fun setThreshold(type: AlertType, threshold: Double) {
        viewModelScope.launch {
            val current = _state.value.settings.firstOrNull { it.type == type } ?: return@launch
            try {
                alertManager.updateSetting(type, current.enabled, threshold)
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Could not save alert threshold.", messageIsError = true) }
            }
        }
    }

    fun runCheckNow() {
        if (_state.value.checking) return
        viewModelScope.launch {
            _state.update { it.copy(checking = true, message = null, messageIsError = false) }
            try {
                val outcome = alertManager.runCheck()
                val msg = when {
                    outcome.error != null -> outcome.error
                    outcome.events.isEmpty() -> "Check complete at ${com.bitcoinai.analyst.ui.Fmt.time(System.currentTimeMillis())}. No alert conditions crossed."
                    else -> "${outcome.events.size} alert(s) triggered: " + outcome.events.joinToString("; ") { it.title } + "."
                }
                _state.update { it.copy(checking = false, message = msg, messageIsError = outcome.error != null) }
            } catch (e: Exception) {
                _state.update { it.copy(checking = false, message = e.message ?: "Alert check failed.", messageIsError = true) }
            }
        }
    }

    fun clearEvents() {
        viewModelScope.launch {
            try {
                alertManager.clearEvents()
                _state.update { it.copy(message = "Alert history cleared.", messageIsError = false) }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Could not clear alert history.", messageIsError = true) }
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null) }
    }
}
