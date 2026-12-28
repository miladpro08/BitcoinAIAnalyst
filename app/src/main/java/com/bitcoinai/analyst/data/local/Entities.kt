package com.bitcoinai.analyst.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "candles", primaryKeys = ["timeframe", "openTime"])
data class CandleEntity(
    val timeframe: String,
    val openTime: Long,
    val closeTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val quoteVolume: Double,
    val trades: Int,
)

@Entity(tableName = "sentiment")
data class SentimentEntity(
    @PrimaryKey val timestamp: Long,
    val value: Int,
    val label: String,
    val fetchedAt: Long,
)

@Entity(tableName = "fetch_meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val lastSuccessAt: Long,
    val source: String,
    val payload: String = "",
    val lastError: String = "",
)

@Entity(tableName = "alert_settings")
data class AlertSettingEntity(
    @PrimaryKey val key: String,
    val enabled: Boolean,
    val threshold: Double,
    val lastTriggeredAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "alert_events")
data class AlertEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val title: String,
    val message: String,
    val triggeredAt: Long,
)

@Entity(tableName = "paper_portfolio")
data class PaperPortfolioEntity(
    @PrimaryKey val id: Int = 1,
    val startingBalance: Double,
    val cash: Double,
    val btc: Double,
    val avgCost: Double,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "paper_trades")
data class PaperTradeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val side: String,
    val btcQty: Double,
    val referencePrice: Double,
    val fillPrice: Double,
    val fee: Double,
    val total: Double,
    val realizedPnl: Double,
    val timestamp: Long,
)

data class TimeframeCount(val timeframe: String, val cnt: Int)
