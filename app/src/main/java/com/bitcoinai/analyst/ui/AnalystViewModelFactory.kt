package com.bitcoinai.analyst.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.bitcoinai.analyst.AppContainer
import com.bitcoinai.analyst.ui.about.AboutViewModel
import com.bitcoinai.analyst.ui.alerts.AlertsViewModel
import com.bitcoinai.analyst.ui.backtest.BacktestViewModel
import com.bitcoinai.analyst.ui.dashboard.DashboardViewModel
import com.bitcoinai.analyst.ui.paper.PaperViewModel

/** Manual ViewModel factory backed by [AppContainer]. */
class AnalystViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val vm: ViewModel = when {
            modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(container.marketRepository, container.streamClient)
            modelClass.isAssignableFrom(BacktestViewModel::class.java) -> BacktestViewModel(container.marketRepository)
            modelClass.isAssignableFrom(PaperViewModel::class.java) -> PaperViewModel(container.paperRepository, container.marketRepository)
            modelClass.isAssignableFrom(AlertsViewModel::class.java) -> AlertsViewModel(container.alertManager)
            modelClass.isAssignableFrom(AboutViewModel::class.java) -> AboutViewModel(container.marketRepository)
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
        return vm as T
    }
}
