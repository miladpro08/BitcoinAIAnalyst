package com.bitcoinai.analyst.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bitcoinai.analyst.R
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.MetaKeys
import com.bitcoinai.analyst.data.local.AlertEventEntity
import com.bitcoinai.analyst.data.local.AlertSettingEntity
import com.bitcoinai.analyst.data.local.AppDatabase
import com.bitcoinai.analyst.data.local.MetaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

interface AlertNotifier {
    fun ensureChannel()
    fun notify(event: AlertEvent)
}

class AndroidAlertNotifier(private val context: Context) : AlertNotifier {
    override fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Market alerts",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Optional alerts for price moves, RSI, EMA/MACD crosses, volume, volatility and assessment changes."
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    override fun notify(event: AlertEvent) {
        ensureChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(event.title)
            .setContentText(event.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(event.message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_BASE_ID + event.type.ordinal, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the call: skip silently.
        }
    }

    companion object {
        const val CHANNEL_ID = "market_alerts"
        private const val NOTIFICATION_BASE_ID = 4100
    }
}

data class AlertCheckOutcome(
    val events: List<AlertEvent>,
    val state: AlertState?,
    val error: String?,
)

/**
 * Coordinates alert evaluation: loads market data, compares with the previous snapshot,
 * stores triggered events and posts at most one notification per alert type (cooldown-limited).
 */
class AlertManager(
    private val db: AppDatabase,
    private val repository: MarketRepository,
    private val notifier: AlertNotifier,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val alertDao = db.alertDao()
    private val metaDao = db.metaDao()

    suspend fun ensureDefaults() = withContext(Dispatchers.IO) {
        val existing = alertDao.allSettings().map { it.key }.toSet()
        val now = clock()
        for (type in AlertType.entries) {
            if (type.key !in existing) {
                alertDao.upsertSetting(
                    AlertSettingEntity(
                        key = type.key,
                        enabled = type.defaultEnabled,
                        threshold = type.defaultThreshold,
                        lastTriggeredAt = 0L,
                        updatedAt = now,
                    )
                )
            }
        }
    }

    suspend fun settings(): List<AlertSetting> = withContext(Dispatchers.IO) {
        ensureDefaults()
        val byKey = alertDao.allSettings().associateBy { it.key }
        AlertType.entries.mapNotNull { type ->
            val row = byKey[type.key] ?: return@mapNotNull null
            AlertSetting(type, row.enabled, row.threshold.coerceIn(type.minThreshold, type.maxThreshold), row.lastTriggeredAt)
        }
    }

    fun observeSettings(): Flow<List<AlertSetting>> = alertDao.observeSettings().map { rows ->
        val byKey = rows.associateBy { it.key }
        AlertType.entries.map { type ->
            val row = byKey[type.key]
            AlertSetting(
                type = type,
                enabled = row?.enabled ?: type.defaultEnabled,
                threshold = (row?.threshold ?: type.defaultThreshold).coerceIn(type.minThreshold, type.maxThreshold),
                lastTriggeredAt = row?.lastTriggeredAt ?: 0L,
            )
        }
    }

    suspend fun updateSetting(type: AlertType, enabled: Boolean, threshold: Double) = withContext(Dispatchers.IO) {
        ensureDefaults()
        val current = alertDao.setting(type.key)
        val safeThreshold = if (type.hasThreshold) threshold.coerceIn(type.minThreshold, type.maxThreshold) else 0.0
        alertDao.upsertSetting(
            AlertSettingEntity(
                key = type.key,
                enabled = enabled,
                threshold = safeThreshold,
                lastTriggeredAt = current?.lastTriggeredAt ?: 0L,
                updatedAt = clock(),
            )
        )
    }

    fun observeEvents(limit: Int = 30): Flow<List<AlertEventEntity>> = alertDao.observeRecentEvents(limit)

    suspend fun clearEvents() = withContext(Dispatchers.IO) { alertDao.clearEvents() }

    /**
     * Refresh data, evaluate alert rules and notify. Returns which events fired.
     * The first check after install only stores a baseline snapshot and fires nothing.
     */
    suspend fun runCheck(): AlertCheckOutcome = withContext(Dispatchers.IO) {
        ensureDefaults()
        val now = clock()
        val snapshot = repository.loadSnapshot(Timeframe.H1)
        val assessment = snapshot.assessment
        val primary = assessment?.primary
        if (assessment == null || primary == null) {
            return@withContext AlertCheckOutcome(
                emptyList(), null,
                snapshot.candlesError ?: "Not enough market data to evaluate alerts yet.",
            )
        }
        val price = snapshot.ticker?.price ?: primary.close
        if (!price.isFinite() || price <= 0.0) {
            return@withContext AlertCheckOutcome(emptyList(), null, "No valid price available.")
        }
        val current = AlertState(
            price = price,
            change24hPct = snapshot.ticker?.change24hPercent(),
            rsi = primary.rsi,
            ema20 = primary.ema20,
            ema50 = primary.ema50,
            macdHistogram = primary.macdHistogram,
            volumeRatio = primary.volumeRatio,
            atrPct = primary.atrPct,
            bias = assessment.bias.name,
        )
        val prevMeta = metaDao.get(MetaKeys.ALERT_STATE)
        val previous = prevMeta?.payload?.takeIf { it.isNotBlank() }?.let { AlertState.fromJson(it) }
        val currentSettings = settings()
        val events = AlertEvaluator.evaluate(previous, current, currentSettings, now)
        val rows = alertDao.allSettings().associateBy { it.key }
        for (event in events) {
            alertDao.insertEvent(
                AlertEventEntity(
                    type = event.type.key,
                    title = event.title,
                    message = event.message,
                    triggeredAt = event.triggeredAt,
                )
            )
            val row = rows[event.type.key]
            if (row != null) alertDao.upsertSetting(row.copy(lastTriggeredAt = now))
            try {
                notifier.notify(event)
            } catch (e: Exception) {
                // A notification failure must not break the check or crash the worker.
            }
        }
        metaDao.upsert(MetaEntity(MetaKeys.ALERT_STATE, now, "internal", current.toJson(), ""))
        AlertCheckOutcome(events, current, null)
    }
}

private fun com.bitcoinai.analyst.core.Ticker.change24hPercent(): Double? =
    changePercent24h?.takeIf { it.isFinite() }
