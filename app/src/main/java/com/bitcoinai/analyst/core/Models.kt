package com.bitcoinai.analyst.core

/**
 * Supported chart intervals. Each interval maps to the public exchange interval codes.
 */
enum class Timeframe(
    val code: String,
    val label: String,
    val millis: Long,
    val krakenMinutes: Int,
) {
    M1("1m", "1m", 60_000L, 1),
    M5("5m", "5m", 300_000L, 5),
    M15("15m", "15m", 900_000L, 15),
    H1("1h", "1H", 3_600_000L, 60),
    H4("4h", "4H", 14_400_000L, 240),
    D1("1d", "1D", 86_400_000L, 1440);

    companion object {
        fun fromCode(code: String): Timeframe? = entries.firstOrNull { it.code == code }
    }
}

/** One OHLCV candle. All values are validated before use. */
data class Candle(
    val openTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val closeTime: Long = openTime,
    val quoteVolume: Double = 0.0,
    val trades: Int = 0,
) {
    val isUp: Boolean get() = close >= open

    fun isValid(): Boolean =
        open.isFinite() && high.isFinite() && low.isFinite() && close.isFinite() && volume.isFinite() &&
            open > 0.0 && close > 0.0 && high > 0.0 && low > 0.0 &&
            high >= maxOf(open, close, low) && low <= minOf(open, close, high) &&
            volume >= 0.0 && openTime > 0L
}

/** Spot ticker snapshot. */
data class Ticker(
    val price: Double,
    val changePercent24h: Double?,
    val high24h: Double?,
    val low24h: Double?,
    val quoteVolume24h: Double?,
    val openTime: Long? = null,
    val source: String = "",
    val fetchedAt: Long = 0L,
) {
    fun isValid(): Boolean = price.isFinite() && price > 0.0
}

/** Fear & Greed Index reading from alternative.me. */
data class Sentiment(
    val value: Int,
    val label: String,
    val timestamp: Long,
    val fetchedAt: Long = 0L,
) {
    fun isValid(): Boolean = value in 0..100 && timestamp > 0L
}

/** A value that was fetched from a named public source. */
data class Sourced<T>(val value: T, val source: String)
