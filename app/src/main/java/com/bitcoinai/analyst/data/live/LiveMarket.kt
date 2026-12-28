package com.bitcoinai.analyst.data.live

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import org.json.JSONObject

/** Connection state shown to the user. Cached or stale data is never marked LIVE. */
enum class StreamStatus(val label: String) {
    LIVE("LIVE"),
    RECONNECTING("RECONNECTING"),
    STALE("STALE"),
    CACHED("CACHED"),
}

/** Low-level state of one WebSocket subscription. */
enum class SocketPhase { CONNECTING, OPEN, RETRY_WAIT, STOPPED }

/** Latest BTC/USDT price received from the public WebSocket feed. */
data class LiveTicker(
    val price: Double,
    val changePercent24h: Double?,
    val high24h: Double?,
    val low24h: Double?,
    val quoteVolume24h: Double?,
    val eventTime: Long,
)

/** Latest kline (candle) update received from the public WebSocket feed. */
data class LiveKline(
    val candle: Candle,
    val closed: Boolean,
    val eventTime: Long,
)

/**
 * Parsers for WebSocket text frames (raw Binance events or combined-stream envelopes).
 * Frames that are malformed, unrelated, or invalid return null and never throw.
 */
object StreamParsers {
    private const val SYMBOL = "BTCUSDT"
    private const val MAX_FUTURE_MS = 86_400_000L

    fun parseTickerEvent(raw: String, nowMillis: Long = System.currentTimeMillis()): LiveTicker? = try {
        val obj = unwrap(raw)
        if (obj == null || obj.optString("e") != "24hrTicker") {
            null
        } else {
            val symbol = obj.optString("s")
            val price = obj.optString("c").toDoubleOrNull()
            val eventTime = obj.optLong("E", 0L).takeIf { it > 0L } ?: nowMillis
            if ((symbol.isNotEmpty() && symbol != SYMBOL) || price == null || !price.isFinite() || price <= 0.0) {
                null
            } else if (eventTime > nowMillis + MAX_FUTURE_MS) {
                null
            } else {
                LiveTicker(
                    price = price,
                    changePercent24h = obj.optString("P").toDoubleOrNull()?.takeIf { it.isFinite() },
                    high24h = obj.optString("h").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 },
                    low24h = obj.optString("l").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 },
                    quoteVolume24h = obj.optString("q").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 },
                    eventTime = eventTime,
                )
            }
        }
    } catch (e: Exception) {
        null
    }

    fun parseKlineEvent(
        raw: String,
        expectedTimeframe: Timeframe? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): LiveKline? = try {
        val obj = unwrap(raw)
        val k = if (obj != null && obj.optString("e") == "kline") obj.optJSONObject("k") else null
        if (obj == null || k == null) {
            null
        } else {
            val symbol = k.optString("s", obj.optString("s"))
            val interval = k.optString("i")
            val openTime = k.optLong("t", 0L)
            val open = k.optString("o").toDoubleOrNull()
            val high = k.optString("h").toDoubleOrNull()
            val low = k.optString("l").toDoubleOrNull()
            val close = k.optString("c").toDoubleOrNull()
            val volume = k.optString("v").toDoubleOrNull()
            val eventTime = obj.optLong("E", 0L).takeIf { it > 0L } ?: nowMillis
            when {
                symbol.isNotEmpty() && symbol != SYMBOL -> null
                openTime <= 0L || openTime > nowMillis + MAX_FUTURE_MS -> null
                expectedTimeframe != null && interval != expectedTimeframe.code -> null
                open == null || high == null || low == null || close == null || volume == null -> null
                else -> {
                    val candle = Candle(
                        openTime = openTime,
                        open = open,
                        high = high,
                        low = low,
                        close = close,
                        volume = volume,
                        closeTime = k.optLong("T", openTime),
                        quoteVolume = k.optString("q").toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0,
                        trades = k.optInt("n", 0),
                    )
                    if (candle.isValid()) LiveKline(candle, k.optBoolean("x", false), eventTime) else null
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun unwrap(raw: String): JSONObject? {
        val text = raw.trim()
        if (text.isEmpty() || text[0] != '{') return null
        val obj = JSONObject(text)
        val data = obj.optJSONObject("data")
        return if (obj.has("stream") && data != null) data else obj
    }
}

data class CandleMergeResult(
    val candles: List<Candle>,
    val needsRecalculation: Boolean,
    val ignored: Boolean = false,
)

/**
 * Pure merge of one live kline update into the chart candles.
 * The forming candle is replaced in place, so ticks never add duplicate candles.
 */
object LiveCandleMerger {
    fun merge(
        current: List<Candle>,
        update: LiveKline,
        limit: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): CandleMergeResult {
        val max = limit.coerceAtLeast(1)
        val candle = update.candle
        if (!candle.isValid() || candle.openTime > nowMillis + 86_400_000L) {
            return CandleMergeResult(current, needsRecalculation = false, ignored = true)
        }
        if (current.isEmpty()) {
            return CandleMergeResult(listOf(candle).takeLast(max), needsRecalculation = true)
        }
        val last = current.last()
        return when {
            candle.openTime == last.openTime -> {
                // Same candle: replace the last element. Only a closed candle needs new indicators.
                val merged = current.toMutableList()
                merged[merged.size - 1] = candle
                CandleMergeResult(merged, needsRecalculation = update.closed)
            }
            candle.openTime > last.openTime -> {
                // A new candle started: append it and keep the list bounded.
                val merged = current + candle
                CandleMergeResult(merged.takeLast(max), needsRecalculation = true)
            }
            else -> CandleMergeResult(current, needsRecalculation = false, ignored = true)
        }
    }
}

/** Exponential reconnect backoff: 1s, 2s, 4s ... capped at 30s by default. */
object ReconnectPolicy {
    const val INITIAL_BACKOFF_MS = 1_000L
    const val MAX_BACKOFF_MS = 30_000L

    fun delayFor(attempt: Int, initialMs: Long = INITIAL_BACKOFF_MS, maxMs: Long = MAX_BACKOFF_MS): Long {
        val base = initialMs.coerceAtLeast(1L)
        val cap = maxMs.coerceAtLeast(base)
        val exponent = attempt.coerceIn(0, 20)
        val raw = base.toDouble() * (1L shl exponent).toDouble()
        return raw.coerceAtMost(cap.toDouble()).toLong()
    }
}

/**
 * Maps the socket phase and freshness of the last stream event to a user-visible status.
 * LIVE requires an open socket and a recent event from that socket.
 */
object ConnectionStatusResolver {
    const val STALE_AFTER_MS = 15_000L

    fun resolve(
        phase: SocketPhase,
        lastEventAt: Long?,
        now: Long,
        hasSnapshotData: Boolean,
        snapshotIsLiveRest: Boolean = false,
        staleAfterMs: Long = STALE_AFTER_MS,
    ): StreamStatus = when {
        phase == SocketPhase.OPEN && lastEventAt != null && now - lastEventAt <= staleAfterMs -> StreamStatus.LIVE
        phase == SocketPhase.OPEN -> StreamStatus.STALE
        phase == SocketPhase.CONNECTING || phase == SocketPhase.RETRY_WAIT ->
            if (lastEventAt == null && hasSnapshotData && !snapshotIsLiveRest) StreamStatus.CACHED
            else StreamStatus.RECONNECTING
        else -> StreamStatus.CACHED
    }
}
