package com.bitcoinai.analyst

import android.app.Application
import com.bitcoinai.analyst.alerts.AlertManager
import com.bitcoinai.analyst.alerts.AlertScheduler
import com.bitcoinai.analyst.alerts.AndroidAlertNotifier
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.PaperRepository
import com.bitcoinai.analyst.data.live.MarketStreamClient
import com.bitcoinai.analyst.data.live.OkHttpWebSocketTransport
import com.bitcoinai.analyst.data.local.AppDatabase
import com.bitcoinai.analyst.data.remote.MarketApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual dependency container. Keeps the app free of DI frameworks. */
class AppContainer(app: Application) {
    val database: AppDatabase = AppDatabase.build(app)
    val api: MarketApi = MarketApi()
    val notifier: AndroidAlertNotifier = AndroidAlertNotifier(app)
    val marketRepository: MarketRepository = MarketRepository(api, database)
    val streamClient: MarketStreamClient by lazy {
        MarketStreamClient(OkHttpWebSocketTransport(OkHttpWebSocketTransport.defaultClient()))
    }
    val paperRepository: PaperRepository = PaperRepository(database)
    val alertManager: AlertManager = AlertManager(database, marketRepository, notifier)

    init {
        notifier.ensureChannel()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                alertManager.ensureDefaults()
                paperRepository.ensurePortfolio()
            } catch (_: Exception) {
                // Defaults are also created lazily by the screens.
            }
        }
        AlertScheduler.schedule(app)
    }
}

class AnalystApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
