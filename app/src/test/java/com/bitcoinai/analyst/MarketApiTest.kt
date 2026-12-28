package com.bitcoinai.analyst

import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.remote.HttpFetcher
import com.bitcoinai.analyst.data.remote.HttpStatusException
import com.bitcoinai.analyst.data.remote.MarketApi
import com.bitcoinai.analyst.data.remote.MarketDataException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class MarketApiTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun klineJson(time: Long, close: Double, volume: Double = 10.0): String =
        """[$time,"${close - 1}","${close + 1}","${close - 2}","$close","$volume",${time + hour - 1},"1000",10,"1","100","0"]"""

    private fun ticker24h(price: Double = 50_000.0, change: Double = 1.5): String =
        """{"symbol":"BTCUSDT","priceChangePercent":"$change","lastPrice":"$price","highPrice":"51000","lowPrice":"49000","quoteVolume":"999999","openTime":${now - 86_400_000}}"""

    private fun fakeFetcher(handler: (String) -> String) = HttpFetcher { url -> handler(url) }

    @Test fun primaryBinanceHostIsUsedWhenAvailable() {
        val api = MarketApi(fakeFetcher { url ->
            when {
                url.startsWith("https://api.binance.com/api/v3/klines") -> "[${klineJson(now - 2 * hour, 50000.0)},${klineJson(now - hour, 50100.0)}]"
                else -> throw IOException("unexpected $url")
            }
        }, { now })
        val result = api.fetchKlines(Timeframe.H1, 500)
        assertEquals("Binance public API", result.source)
        assertEquals(2, result.value.size)
    }

    @Test fun mirrorIsUsedWhenPrimaryFails() {
        val api = MarketApi(fakeFetcher { url ->
            when {
                url.startsWith("https://api.binance.com") -> throw HttpStatusException(451, "HTTP 451 restricted location")
                url.startsWith("https://data-api.binance.vision/api/v3/klines") -> "[${klineJson(now - hour, 50200.0)}]"
                else -> throw IOException("unexpected $url")
            }
        }, { now })
        val result = api.fetchKlines(Timeframe.H1, 500)
        assertEquals("Binance public data mirror", result.source)
        assertEquals(50200.0, result.value.last().close, 0.0)
    }

    @Test fun krakenIsUsedWhenBothBinanceHostsFail() {
        val api = MarketApi(fakeFetcher { url ->
            when {
                url.startsWith("https://api.binance.com") || url.startsWith("https://data-api.binance.vision") ->
                    throw HttpStatusException(429, "HTTP 429 rate limited")
                url.startsWith("https://api.kraken.com/0/public/OHLC") ->
                    """{"error":[],"result":{"XXBTZUSD":[[${(now - 7200_000) / 1000},"100.0","110.0","95.0","105.0","102.0","12.5",30],[${(now - 3600_000) / 1000},"105.0","115.0","104.0","112.0","109.0","20.0",44]],"last":1}}"""
                else -> throw IOException("unexpected $url")
            }
        }, { now })
        val result = api.fetchKlines(Timeframe.H1, 500)
        assertTrue(result.source.contains("Kraken"))
        assertEquals(2, result.value.size)
        assertEquals(112.0, result.value.last().close, 0.0)
    }

    @Test fun allCandleSourcesFailingThrowsInformativeError() {
        val api = MarketApi(fakeFetcher { url -> throw IOException("network down for $url") }, { now })
        try {
            api.fetchKlines(Timeframe.H1, 500)
            fail("expected MarketDataException")
        } catch (e: MarketDataException) {
            val msg = e.message ?: ""
            assertTrue(msg.contains("Binance public API"))
            assertTrue(msg.contains("Kraken fallback"))
            assertTrue(msg.contains("network down"))
        }
    }

    @Test fun tickerFallsBackToCoinbaseWhenBinanceFails() {
        val api = MarketApi(fakeFetcher { url ->
            when {
                url.startsWith("https://api.coinbase.com/v2/prices/BTC-USD/spot") ->
                    """{"data":{"amount":"48691.86","base":"BTC","currency":"USD"}}"""
                url.contains("binance") -> throw HttpStatusException(451, "restricted")
                else -> throw IOException("unexpected $url")
            }
        }, { now })
        val result = api.fetchTicker()
        assertEquals(48691.86, result.value.price, 0.0)
        assertTrue(result.source.contains("Coinbase"))
    }

    @Test fun tickerFallsBackToPriceEndpointWhen24hFails() {
        val api = MarketApi(fakeFetcher { url ->
            when {
                url.endsWith("/api/v3/ticker/24hr?symbol=BTCUSDT") -> throw HttpStatusException(500, "HTTP 500")
                url.endsWith("/api/v3/ticker/price?symbol=BTCUSDT") -> """{"symbol":"BTCUSDT","price":"50001.5"}"""
                else -> throw IOException("unexpected $url")
            }
        }, { now })
        val result = api.fetchTicker()
        assertEquals(50001.5, result.value.price, 0.0)
        assertTrue(result.source.contains("price only"))
    }

    @Test fun tickerThrowsWhenEverySourceFails() {
        val api = MarketApi(fakeFetcher { throw IOException("offline") }, { now })
        try {
            api.fetchTicker()
            fail("expected MarketDataException")
        } catch (e: MarketDataException) {
            assertTrue((e.message ?: "").contains("Price data unavailable"))
        }
    }

    @Test fun sentimentIsParsedFromAlternativeMe() {
        val api = MarketApi(fakeFetcher { url ->
            if (url.startsWith("https://api.alternative.me/fng/")) {
                """{"data":[{"value":"13","value_classification":"Extreme Fear","timestamp":"${(now - 86_400_000) / 1000}"}]}"""
            } else throw IOException("unexpected $url")
        }, { now })
        val s = api.fetchSentiment()
        assertEquals(13, s.value)
        assertEquals("Extreme Fear", s.label)
    }

    @Test fun rangeFetchPaginatesThroughAllPages() {
        val start = now - 5 * hour
        val end = now
        val all = (0 until 5).map { klineJson(start + it * hour, 50000.0 + it) }
        val api = MarketApi(fakeFetcher { url ->
            val startParam = Regex("startTime=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val endParam = Regex("endTime=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: now
            assertTrue(url.startsWith("https://api.binance.com"))
            val page = all.filter { row ->
                val t = Regex("^\\[(\\d+)").find(row)!!.groupValues[1].toLong()
                t >= startParam && t <= endParam
            }
            "[" + page.joinToString(",") + "]"
        }, { now })
        val result = api.fetchKlinesRange(Timeframe.H1, start, end, maxCandles = 100)
        assertEquals(5, result.value.size)
        assertEquals(start, result.value.first().openTime)
        assertEquals(start + 4 * hour, result.value.last().openTime)
        assertTrue(result.value.all { it.openTime in start..end })
        assertEquals("Binance public API", result.source)
    }
}
