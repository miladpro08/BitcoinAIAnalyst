package com.bitcoinai.analyst.alerts

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bitcoinai.analyst.AnalystApp
import java.util.concurrent.TimeUnit

/** Periodic background check (about every 15 minutes when the network is available). */
class AlertWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? AnalystApp ?: return Result.success()
        return try {
            app.container.alertManager.runCheck()
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        const val WORK_NAME = "market_alerts_periodic"
    }
}

object AlertScheduler {
    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        try {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(AlertWorker.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: IllegalStateException) {
            // WorkManager is initialised by the AndroidX Startup provider on devices. If it is not
            // available (for example in a stripped test environment), the manual check still works.
        }
    }
}
