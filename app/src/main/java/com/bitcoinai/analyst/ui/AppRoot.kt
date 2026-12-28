package com.bitcoinai.analyst.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitcoinai.analyst.ui.about.AboutScreen
import com.bitcoinai.analyst.ui.about.AboutViewModel
import com.bitcoinai.analyst.ui.alerts.AlertsScreen
import com.bitcoinai.analyst.ui.alerts.AlertsViewModel
import com.bitcoinai.analyst.ui.backtest.BacktestScreen
import com.bitcoinai.analyst.ui.backtest.BacktestViewModel
import com.bitcoinai.analyst.ui.dashboard.DashboardScreen
import com.bitcoinai.analyst.ui.dashboard.DashboardViewModel
import com.bitcoinai.analyst.ui.paper.PaperScreen
import com.bitcoinai.analyst.ui.paper.PaperViewModel
import com.bitcoinai.analyst.ui.theme.AppColors
import com.bitcoinai.analyst.ui.theme.BitcoinAnalystTheme

private data class TabItem(val label: String, val icon: ImageVector)

@Composable
fun AnalystRoot(factory: AnalystViewModelFactory) {
    BitcoinAnalystTheme {
        var selectedTab by rememberSaveable { mutableIntStateOf(0) }
        val dashboardVm: DashboardViewModel = viewModel(factory = factory)
        val backtestVm: BacktestViewModel = viewModel(factory = factory)
        val paperVm: PaperViewModel = viewModel(factory = factory)
        val alertsVm: AlertsViewModel = viewModel(factory = factory)
        val aboutVm: AboutViewModel = viewModel(factory = factory)
        val tabs = remember {
            listOf(
                TabItem("Dashboard", Icons.Filled.Home),
                TabItem("Backtest", Icons.Filled.DateRange),
                TabItem("Paper", Icons.Filled.ShoppingCart),
                TabItem("Alerts", Icons.Filled.Notifications),
                TabItem("About", Icons.Filled.Info),
            )
        }
        Scaffold(
            containerColor = AppColors.Background,
            bottomBar = {
                NavigationBar(containerColor = AppColors.Surface, contentColor = AppColors.TextPrimary) {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AppColors.Primary,
                                selectedTextColor = AppColors.Primary,
                                indicatorColor = AppColors.Primary.copy(alpha = 0.16f),
                                unselectedIconColor = AppColors.TextSecondary,
                                unselectedTextColor = AppColors.TextSecondary,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (selectedTab) {
                    0 -> DashboardScreen(dashboardVm)
                    1 -> BacktestScreen(backtestVm)
                    2 -> PaperScreen(paperVm)
                    3 -> AlertsScreen(alertsVm)
                    else -> AboutScreen(aboutVm)
                }
            }
        }
    }
}
