package com.bitcoinai.analyst.data

import com.bitcoinai.analyst.analysis.AnalysisInput
import com.bitcoinai.analyst.analysis.HybridAnalyzer
import com.bitcoinai.analyst.analysis.ResearchAssessment
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Ticker
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.local.AlertSettingEntity
import com.bitcoinai.analyst.data.local.AppDatabase
import com.bitcoinai.analyst.data.local.CandleEntity
import com.bitcoinai.analyst.data.local.MetaEntity
import com.bitcoinai.analyst.data.local.SentimentEntity
import com.bitcoinai.analyst.data.remote.MarketApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object MetaKeys {
    const val TICKER = "ticker"
    const val SENTIMENT = "sentiment"
    const val ALERT_STATE = "alert_state"
    fun candles(tf: Timeframe) = "candles:${tf.code}"
}

/** Data used by the dashboard for one loaded timeframe. */
data class MarketSnapshot(
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val candlesSource: String?,
    val candlesLive: Boolean,
    val candlesError: String?,
    val candlesLastSuccessAt: Long?,
    val ticker: Ticker?,
    val tickerLive: Boolean,
    val tickerError: String?,
    val tickerLastSuccessAt: Long?,
    val sentiment: Sentiment?,
    val sentimentLive: Boolean,
    val sentimentError: String?,
    val assessment: ResearchAssessment?,
    val lastUpdated: Long?,
    val isStale: Boolean,
    val fetchedAt: Long,
)

data class PriceQuote(
    val price: Double,
    val source: String,
    val live: Boolean,
    val fetchedAt: Long,
    val changePercent24h: Double?,
    val error: String?,
)

data class HistoryResult(
    val candles: List<Candle>,
    val source: String?,
    val live: Boolean,
    val lastSuccessAt: Long?,
    val error: String?,
)

data class SourceInfo(
    val name: String,
    val label: String,
    val lastSuccessAt: Long?,
    val source: String?,
    val lastError: String?,
    val candleCount: Int? = null,
)

/** Data source used by the dashboard for REST snapshots and live-candle analysis. */
interface MarketDataSource {
    suspend fun loadSnapshot(timeframe: Timeframe): MarketSnapshot

    suspend fun recalculateAssessment(
        timeframe: Timeframe,
        primaryCandles: List<Candle>,
        sentiment: Sentiment?,
        now: Long,
    ): ResearchAssessment?
}

/**
 * Single access point for market data: network first, Room cache as fallback.
 * Cached data is always marked as cached (never shown as live).
 */
class MarketRepository(
    private val api: MarketApi,
    private val db: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : MarketDataSource {
    private val candleDao = db.candleDao()
    private val metaDao = db.metaDao()
    private val sentimentDao = db.sentimentDao()

    private val secondaryFreshWindowMs = 5 * 60 * 1000L
    private val primaryLimit = CHART_CANDLE_LIMIT
    private val secondaryLimit = 400

    override suspend fun loadSnapshot(timeframe: Timeframe): MarketSnapshot = withContext(Dispatchers.IO) {
        val now = clock()
        val mtfTimeframes = listOf(Timeframe.D1, Timeframe.H4, Timeframe.H1, Timeframe.M15)
        val needed = (listOf(timeframe) + mtfTimeframes).distinct()

        // --- Ticker ---
        var ticker: Ticker? = null
        var tickerLive = false
        var tickerError: String? = null
        var tickerMeta = metaDao.get(MetaKeys.TICKER)
        try {
            val sourced = api.fetchTicker()
            ticker = sourced.value
            tickerLive = true
            tickerMeta = MetaEntity(MetaKeys.TICKER, now, sourced.source, tickerToJson(sourced.value), "")
            metaDao.upsert(tickerMeta)
        } catch (e: Exception) {
            tickerError = e.message ?: "Price data unavailable"
            ticker = tickerMeta?.payload?.let { tickerFromJson(it) }
            if (tickerMeta != null) {
                tickerMeta = tickerMeta.copy(lastError = tickerError)
                metaDao.upsert(tickerMeta)
            }
        }

        // --- Candles ---
        var candlesLive = false
        var candlesError: String? = null
        val candlesByTf = HashMap<Timeframe, List<Candle>>()
        for (tf in needed) {
            val isPrimary = tf == timeframe
            val key = MetaKeys.candles(tf)
            var meta = metaDao.get(key)
            val cacheIsFresh = meta != null && now - meta.lastSuccessAt < secondaryFreshWindowMs
            val cached = readCachedCandles(tf, if (isPrimary) primaryLimit else secondaryLimit)
            val shouldFetch = isPrimary || !cacheIsFresh || cached.size < 60
            if (shouldFetch) {
                try {
                    val sourced = api.fetchKlines(tf, if (isPrimary) primaryLimit else secondaryLimit)
                    val fetched = sourced.value
                    if (fetched.isEmpty()) throw IllegalStateException("Empty candle response")
                    saveCandles(tf, fetched, keep = 5000)
                    meta = MetaEntity(key, now, sourced.source, "", "")
                    metaDao.upsert(meta)
                    candlesByTf[tf] = fetched
                    if (isPrimary) candlesLive = true
                } catch (e: Exception) {
                    val message = e.message ?: "Candle data unavailable"
                    if (isPrimary) candlesError = message
                    if (meta != null) {
                        meta = meta.copy(lastError = message)
                        metaDao.upsert(meta)
                    }
                    candlesByTf[tf] = cached
                }
            } else {
                candlesByTf[tf] = cached
            }
        }
        val primaryCandles = candlesByTf[timeframe].orEmpty()
        val primaryMeta = metaDao.get(MetaKeys.candles(timeframe))

        // --- Sentiment ---
        var sentiment: Sentiment? = null
        var sentimentLive = false
        var sentimentError: String? = null
        var sentimentMeta = metaDao.get(MetaKeys.SENTIMENT)
        try {
            val s = api.fetchSentiment()
            sentiment = s
            sentimentLive = true
            sentimentDao.upsert(SentimentEntity(s.timestamp, s.value, s.label, now))
            sentimentMeta = MetaEntity(MetaKeys.SENTIMENT, now, "Alternative.me Fear & Greed", "", "")
            metaDao.upsert(sentimentMeta)
        } catch (e: Exception) {
            sentimentError = e.message ?: "Sentiment unavailable"
            sentiment = sentimentDao.latest()?.let { Sentiment(it.value, it.label, it.timestamp, it.fetchedAt) }
            if (sentimentMeta != null) {
                sentimentMeta = sentimentMeta.copy(lastError = sentimentError)
                metaDao.upsert(sentimentMeta)
            }
        }

        // --- Assessment ---
        val assessment = if (primaryCandles.size >= 30) {
            HybridAnalyzer.analyze(
                AnalysisInput(
                    primaryTimeframe = timeframe,
                    candlesByTimeframe = candlesByTf,
                    sentiment = sentiment,
                    now = now,
                )
            )
        } else null

        val lastCandleOpen = primaryCandles.lastOrNull()?.openTime
        val candleFresh = lastCandleOpen != null && now - lastCandleOpen <= timeframe.millis * 3
        val lastUpdated = listOfNotNull(tickerMeta?.lastSuccessAt, primaryMeta?.lastSuccessAt).maxOrNull()
        val isStale = !tickerLive || !candlesLive || !candleFresh

        MarketSnapshot(
            timeframe = timeframe,
            candles = primaryCandles,
            candlesSource = primaryMeta?.source?.ifBlank { null },
            candlesLive = candlesLive,
            candlesError = candlesError,
            candlesLastSuccessAt = primaryMeta?.lastSuccessAt,
            ticker = ticker,
            tickerLive = tickerLive,
            tickerError = tickerError,
            tickerLastSuccessAt = tickerMeta?.lastSuccessAt,
            sentiment = sentiment,
            sentimentLive = sentimentLive,
            sentimentError = sentimentError,
            assessment = assessment,
            lastUpdated = lastUpdated,
            isStale = isStale,
            fetchedAt = now,
        )
    }

    /**
     * Re-run the explainable analysis on live-updated primary candles.
     * Other timeframes come from the Room cache, so no extra network request is made per tick.
     * Call this only when a candle closes or a new candle starts, not for every price tick.
     */
    override suspend fun recalculateAssessment(
        timeframe: Timeframe,
        primaryCandles: List<Candle>,
        sentiment: Sentiment?,
        now: Long,
    ): ResearchAssessment? = withContext(Dispatchers.Default) {
        if (primaryCandles.size < 30) return@withContext null
        val mtfTimeframes = listOf(Timeframe.D1, Timeframe.H4, Timeframe.H1, Timeframe.M15)
        val candlesByTf = HashMap<Timeframe, List<Candle>>()
        candlesByTf[timeframe] = primaryCandles
        for (tf in mtfTimeframes) {
            if (tf == timeframe) continue
            candlesByTf[tf] = withContext(Dispatchers.IO) { readCachedCandles(tf, secondaryLimit) }
        }
        HybridAnalyzer.analyze(
            AnalysisInput(
                primaryTimeframe = timeframe,
                candlesByTimeframe = candlesByTf,
                sentiment = sentiment,
                now = now,
            )
        )
    }

    /** Fetch a historical range from the network, or return cached candles when offline. */
    suspend fun loadHistory(
        timeframe: Timeframe,
        startTime: Long,
        endTime: Long,
        maxCandles: Int = 3000,
    ): HistoryResult = withContext(Dispatchers.IO) {
        val now = clock()
        val key = MetaKeys.candles(timeframe)
        try {
            val sourced = api.fetchKlinesRange(timeframe, startTime, endTime, maxCandles)
            saveCandles(timeframe, sourced.value, keep = 6000)
            metaDao.upsert(MetaEntity(key, now, sourced.source, "", ""))
            HistoryResult(sourced.value, sourced.source, live = true, lastSuccessAt = now, error = null)
        } catch (e: Exception) {
            val message = e.message ?: "Historical data unavailable"
            val cached = candleDao.inRange(timeframe.code, startTime, endTime).map { it.toCandle() }
            val meta = metaDao.get(key)
            if (meta != null) metaDao.upsert(meta.copy(lastError = message))
            HistoryResult(
                candles = cached.takeLast(maxCandles),
                source = meta?.source,
                live = false,
                lastSuccessAt = meta?.lastSuccessAt,
                error = message,
            )
        }
    }

    /**
     * Latest BTC price for screens that do not need the full snapshot (paper trading).
     * Returns null only when no live price and no cached price exists.
     */
    suspend fun latestPrice(): PriceQuote? = withContext(Dispatchers.IO) {
        val now = clock()
        try {
            val sourced = api.fetchTicker()
            metaDao.upsert(MetaEntity(MetaKeys.TICKER, now, sourced.source, tickerToJson(sourced.value), ""))
            PriceQuote(sourced.value.price, sourced.source, live = true, fetchedAt = now, changePercent24h = sourced.value.changePercent24h, error = null)
        } catch (e: Exception) {
            val message = e.message ?: "Price data unavailable"
            val meta = metaDao.get(MetaKeys.TICKER)
            val cached = meta?.payload?.let { tickerFromJson(it) }
            if (meta != null) metaDao.upsert(meta.copy(lastError = message))
            if (cached == null) null else PriceQuote(
                price = cached.price,
                source = cached.source + " (cached)",
                live = false,
                fetchedAt = cached.fetchedAt.takeIf { it > 0 } ?: (meta?.lastSuccessAt ?: 0L),
                changePercent24h = cached.changePercent24h,
                error = message,
            )
        }
    }

    suspend fun dataStatus(): List<SourceInfo> = withContext(Dispatchers.IO) {
        val metas = metaDao.all().associateBy { it.key }
        val counts = candleDao.countsByTimeframe().associate { it.timeframe to it.cnt }
        val list = ArrayList<SourceInfo>()
        metas[MetaKeys.TICKER]?.let {
            list += SourceInfo("ticker", "BTC/USDT price (Binance / Coinbase fallback)", it.lastSuccessAt, it.source, it.lastError.ifBlank { null })
        }
        metas[MetaKeys.SENTIMENT]?.let {
            list += SourceInfo("sentiment", "Fear & Greed Index (alternative.me)", it.lastSuccessAt, it.source, it.lastError.ifBlank { null })
        }
        for (tf in Timeframe.entries) {
            val meta = metas[MetaKeys.candles(tf)] ?: continue
            list += SourceInfo(
                "candles_${tf.code}", "BTC/USDT ${tf.label} candles", meta.lastSuccessAt, meta.source,
                meta.lastError.ifBlank { null }, candleCount = counts[tf.code] ?: 0,
            )
        }
        list
    }

    suspend fun totalCachedCandles(): Int = withContext(Dispatchers.IO) {
        candleDao.countsByTimeframe().sumOf { it.cnt }
    }

    /** Clears cached candles, sentiment and fetch metadata. Settings and paper trades are kept. */
    suspend fun clearMarketCache() = withContext(Dispatchers.IO) {
        candleDao.clearAll()
        sentimentDao.clear()
        metaDao.clear()
    }

    private suspend fun readCachedCandles(tf: Timeframe, limit: Int): List<Candle> =
        candleDao.recentDesc(tf.code, limit).map { it.toCandle() }.sortedBy { it.openTime }

    private suspend fun saveCandles(tf: Timeframe, candles: List<Candle>, keep: Int) {
        if (candles.isEmpty()) return
        candleDao.upsertAll(candles.map { it.toEntity(tf) })
        candleDao.prune(tf.code, keep)
    }

    companion object {
        /** Number of candles kept in the dashboard chart (same limit as the REST snapshot). */
        const val CHART_CANDLE_LIMIT = 500

        fun tickerToJson(t: Ticker): String = JSONObject().apply {
            put("price", t.price)
            put("changePercent24h", t.changePercent24h ?: JSONObject.NULL)
            put("high24h", t.high24h ?: JSONObject.NULL)
            put("low24h", t.low24h ?: JSONObject.NULL)
            put("quoteVolume24h", t.quoteVolume24h ?: JSONObject.NULL)
            put("openTime", t.openTime ?: JSONObject.NULL)
            put("source", t.source)
            put("fetchedAt", t.fetchedAt)
        }.toString()

        fun tickerFromJson(json: String): Ticker? = try {
            val o = JSONObject(json)
            val price = o.optDouble("price", Double.NaN)
            if (!price.isFinite() || price <= 0.0) null else Ticker(
                price = price,
                changePercent24h = o.optNullableDouble("changePercent24h"),
                high24h = o.optNullableDouble("high24h"),
                low24h = o.optNullableDouble("low24h"),
                quoteVolume24h = o.optNullableDouble("quoteVolume24h"),
                openTime = if (o.isNull("openTime")) null else o.optLong("openTime").takeIf { it > 0 },
                source = o.optString("source", "cached"),
                fetchedAt = o.optLong("fetchedAt", 0L),
            )
        } catch (e: Exception) {
            null
        }

        private fun JSONObject.optNullableDouble(key: String): Double? =
            if (!has(key) || isNull(key)) null else optDouble(key, Double.NaN).takeIf { it.isFinite() }

        fun Candle.toEntity(tf: Timeframe) = CandleEntity(
            timeframe = tf.code, openTime = openTime, closeTime = closeTime, open = open, high = high,
            low = low, close = close, volume = volume, quoteVolume = quoteVolume, trades = trades,
        )

        fun CandleEntity.toCandle() = Candle(openTime, open, high, low, close, volume, closeTime, quoteVolume, trades)

        fun AlertSettingEntity.toModel(): com.bitcoinai.analyst.alerts.AlertSetting? {
            val type = com.bitcoinai.analyst.alerts.AlertType.fromKey(key) ?: return null
            return com.bitcoinai.analyst.alerts.AlertSetting(type, enabled, threshold, lastTriggeredAt)
        }
    }
}
