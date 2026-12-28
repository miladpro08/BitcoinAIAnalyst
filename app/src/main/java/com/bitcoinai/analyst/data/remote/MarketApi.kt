package com.bitcoinai.analyst.data.remote

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Sourced
import com.bitcoinai.analyst.core.Ticker
import com.bitcoinai.analyst.core.Timeframe

class MarketDataException(message: String) : Exception(message)

/**
 * Keyless public market-data client.
 *
 * Sources:
 *  - Binance public REST API (primary) and the official Binance public data mirror.
 *  - Kraken public OHLC as fallback for candles.
 *  - Coinbase public spot price as fallback for the price.
 *  - Alternative.me Fear & Greed Index for sentiment.
 *
 * No API keys, no account, no login.
 */
class MarketApi(
    private val fetcher: HttpFetcher = UrlFetcher(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val binanceHosts = listOf(
        "https://api.binance.com" to "Binance public API",
        "https://data-api.binance.vision" to "Binance public data mirror",
    )
    private val krakenHost = "https://api.kraken.com"
    private val coinbaseHost = "https://api.coinbase.com"
    private val fearGreedUrl = "https://api.alternative.me/fng/?limit=1"

    /** Fetch the latest [limit] candles for BTC/USDT on [timeframe]. */
    fun fetchKlines(timeframe: Timeframe, limit: Int = 500): Sourced<List<Candle>> {
        val safeLimit = limit.coerceIn(10, 1000)
        val errors = ArrayList<String>()
        for ((host, name) in binanceHosts) {
            try {
                val url = "$host/api/v3/klines?symbol=BTCUSDT&interval=${timeframe.code}&limit=$safeLimit"
                val json = fetcher.get(url)
                val now = clock()
                val candles = MarketParsers.parseBinanceKlines(json, now)
                    .filter { it.openTime <= now }
                    .takeLast(safeLimit)
                if (candles.isNotEmpty()) return Sourced(candles, name)
                errors += "$name: empty response"
            } catch (e: Exception) {
                errors += "$name: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        try {
            val candles = fetchKrakenKlines(timeframe, limit = 720, startTime = null, endTime = null)
            if (candles.isNotEmpty()) {
                return Sourced(candles.takeLast(safeLimit), "Kraken public OHLC (fallback)")
            }
            errors += "Kraken fallback: empty response"
        } catch (e: Exception) {
            errors += "Kraken fallback: ${e.message ?: e.javaClass.simpleName}"
        }
        throw MarketDataException("Candle data unavailable. " + errors.joinToString("; "))
    }

    /**
     * Fetch BTC/USDT candles between [startTime] and [endTime] (inclusive bounds), newest last.
     * Paginates in chunks of 1000. Never returns more than [maxCandles] candles (keeps the most recent).
     */
    fun fetchKlinesRange(
        timeframe: Timeframe,
        startTime: Long,
        endTime: Long,
        maxCandles: Int = 3000,
    ): Sourced<List<Candle>> {
        require(endTime > startTime) { "endTime must be after startTime" }
        var host: Pair<String, String>? = null
        val hostErrors = ArrayList<String>()
        for (candidate in binanceHosts) {
            try {
                probeHost(candidate.first, timeframe, endTime)
                host = candidate
                break
            } catch (e: Exception) {
                hostErrors += "${candidate.second}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        if (host == null) {
            // Fallback: Kraken gives up to 720 recent candles, trimmed to the requested range.
            try {
                val candles = fetchKrakenKlines(timeframe, 720, startTime, endTime)
                if (candles.isNotEmpty()) {
                    return Sourced(candles.takeLast(maxCandles), "Kraken public OHLC (fallback, limited depth)")
                }
            } catch (e: Exception) {
                hostErrors += "Kraken fallback: ${e.message ?: e.javaClass.simpleName}"
            }
            throw MarketDataException("Historical data unavailable. " + hostErrors.joinToString("; "))
        }
        val (baseUrl, sourceName) = host
        val collected = ArrayList<Candle>()
        var cursor = startTime
        var pages = 0
        val maxPages = 40
        while (cursor <= endTime && pages < maxPages) {
            val url = "$baseUrl/api/v3/klines?symbol=BTCUSDT&interval=${timeframe.code}" +
                "&startTime=$cursor&endTime=$endTime&limit=1000"
            val json = fetcher.get(url)
            val now = clock()
            val page = MarketParsers.parseBinanceKlines(json, now).filter { it.openTime <= endTime }
            pages++
            if (page.isEmpty()) break
            collected.addAll(page)
            val last = page.last().openTime
            val next = last + timeframe.millis
            if (next <= cursor || page.size < 1000) break
            cursor = next
        }
        val clean = collected
            .filter { it.openTime in startTime..endTime }
            .sortedBy { it.openTime }
            .distinctBy { it.openTime }
            .takeLast(maxCandles)
        if (clean.isEmpty()) throw MarketDataException("No candles returned for the selected range")
        return Sourced(clean, sourceName)
    }

    private fun probeHost(baseUrl: String, timeframe: Timeframe, endTime: Long) {
        val url = "$baseUrl/api/v3/klines?symbol=BTCUSDT&interval=${timeframe.code}&limit=2&endTime=$endTime"
        val json = fetcher.get(url)
        MarketParsers.parseBinanceKlines(json, clock())
    }

    private fun fetchKrakenKlines(
        timeframe: Timeframe,
        limit: Int,
        startTime: Long?,
        endTime: Long?,
    ): List<Candle> {
        val url = "$krakenHost/0/public/OHLC?pair=XBTUSD&interval=${timeframe.krakenMinutes}"
        val json = fetcher.get(url)
        val now = clock()
        val pairKey = org.json.JSONObject(json).optJSONObject("result")
            ?.keys()?.asSequence()?.firstOrNull { it != "last" } ?: "XXBTZUSD"
        val candles = MarketParsers.parseKrakenOhlc(json, pairKey, now)
            .filter { it.openTime <= now }
            .filter { startTime == null || it.openTime >= startTime }
            .filter { endTime == null || it.openTime <= endTime }
        return candles.takeLast(limit)
    }

    /** Fetch the BTC/USDT spot ticker with 24h stats. Falls back to Coinbase spot price. */
    fun fetchTicker(): Sourced<Ticker> {
        val errors = ArrayList<String>()
        val now = clock()
        for ((host, name) in binanceHosts) {
            try {
                val json = fetcher.get("$host/api/v3/ticker/24hr?symbol=BTCUSDT")
                val ticker = MarketParsers.parseBinanceTicker24h(json, name, now)
                return Sourced(ticker, name)
            } catch (e: Exception) {
                errors += "$name 24h ticker: ${e.message ?: e.javaClass.simpleName}"
                try {
                    val json = fetcher.get("$host/api/v3/ticker/price?symbol=BTCUSDT")
                    val ticker = MarketParsers.parseBinancePrice(json, "$name (price only)", now)
                    return Sourced(ticker, ticker.source)
                } catch (e2: Exception) {
                    errors += "$name price: ${e2.message ?: e2.javaClass.simpleName}"
                }
            }
        }
        try {
            val json = fetcher.get("$coinbaseHost/v2/prices/BTC-USD/spot")
            val ticker = MarketParsers.parseCoinbaseSpot(json, now)
            return Sourced(ticker, ticker.source)
        } catch (e: Exception) {
            errors += "Coinbase fallback: ${e.message ?: e.javaClass.simpleName}"
        }
        throw MarketDataException("Price data unavailable. " + errors.joinToString("; "))
    }

    /** Fetch the latest Fear & Greed reading. */
    fun fetchSentiment(): Sentiment {
        val json = fetcher.get(fearGreedUrl)
        return MarketParsers.parseFearGreed(json, clock())
    }
}
