package com.bitcoinai.analyst

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.data.remote.DataParseException
import com.bitcoinai.analyst.data.remote.MarketParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketParsersTest {

    private val now = 1_800_000_000_000L

    private fun kline(openTime: Long, o: String, h: String, l: String, c: String, v: String = "10.5") =
        """[$openTime,"$o","$h","$l","$c","$v",${openTime + 3_599_999},"12345.6",42,"5.0","6000","0"]"""

    @Test fun parsesValidBinanceKlines() {
        val json = "[${kline(1_700_000_000_000, "100.0", "110.0", "95.0", "105.0")}," +
            "${kline(1_700_003_600_000, "105.0", "115.0", "104.0", "112.0", "20.0")}]"
        val candles = MarketParsers.parseBinanceKlines(json, now)
        assertEquals(2, candles.size)
        val first = candles[0]
        assertEquals(1_700_000_000_000L, first.openTime)
        assertEquals(100.0, first.open, 0.0)
        assertEquals(110.0, first.high, 0.0)
        assertEquals(95.0, first.low, 0.0)
        assertEquals(105.0, first.close, 0.0)
        assertEquals(10.5, first.volume, 0.0)
        assertEquals(12345.6, first.quoteVolume, 1e-9)
        assertEquals(42, first.trades)
        assertTrue(candles[1].isUp)
    }

    @Test fun klinesAreSortedAndDeduplicated() {
        val json = "[${kline(1_700_007_200_000, "105.0", "115.0", "104.0", "112.0")}," +
            "${kline(1_700_000_000_000, "100.0", "110.0", "95.0", "105.0")}," +
            "${kline(1_700_000_000_000, "100.0", "110.0", "95.0", "106.0")}]"
        val candles = MarketParsers.parseBinanceKlines(json, now)
        assertEquals(2, candles.size)
        assertEquals(1_700_000_000_000L, candles[0].openTime)
        assertEquals(106.0, candles[0].close, 0.0)
    }

    @Test fun invalidKlineRowsAreDropped() {
        val json = "[" +
            kline(1_700_000_000_000, "100.0", "90.0", "95.0", "98.0") + "," + // high below low -> invalid
            kline(1_700_003_600_000, "-5.0", "110.0", "95.0", "105.0") + "," + // negative price -> invalid
            kline(1_700_007_200_000, "100.0", "110.0", "105.0", "112.0") + "," + // close above high -> invalid
            kline(1_700_010_800_000, "NaN", "110.0", "95.0", "105.0") + "," + // non-numeric -> invalid
            kline(1_700_014_400_000, "100.0", "110.0", "95.0", "105.0", "-1.0") + "," + // negative volume -> invalid
            "[\"bad\",\"row\"]," +
            kline(1_700_018_000_000, "100.0", "110.0", "95.0", "105.0") + // valid
            "]"
        val candles = MarketParsers.parseBinanceKlines(json, now)
        assertEquals(1, candles.size)
        assertEquals(1_700_018_000_000L, candles[0].openTime)
    }

    @Test fun futureCandlesAreDropped() {
        val json = "[${kline(now + 2 * 86_400_000L, "100.0", "110.0", "95.0", "105.0")}," +
            "${kline(now - 3_600_000L, "100.0", "110.0", "95.0", "105.0")}]"
        val candles = MarketParsers.parseBinanceKlines(json, now)
        assertEquals(1, candles.size)
        assertEquals(now - 3_600_000L, candles[0].openTime)
    }

    @Test(expected = DataParseException::class)
    fun emptyKlineArrayThrows() {
        MarketParsers.parseBinanceKlines("[]", now)
    }

    @Test(expected = DataParseException::class)
    fun nonArrayKlineResponseThrows() {
        MarketParsers.parseBinanceKlines("{\"code\":-1121,\"msg\":\"Invalid symbol.\"}", now)
    }

    @Test(expected = DataParseException::class)
    fun allInvalidKlineRowsThrow() {
        MarketParsers.parseBinanceKlines("[${kline(1_700_000_000_000, "0", "0", "0", "0")}]", now)
    }

    @Test
    fun truncatedKlineRowIsSkippedNotCrashing() {
        val candles = MarketParsers.parseBinanceKlines(
            "[${kline(1_700_000_000_000, "100.0", "110.0", "95.0", "105.0")},[1700003600000,\"100.0\"],[],[null,null,null,null,null,null]]", now
        )
        assertEquals(1, candles.size)
        assertEquals(1_700_000_000_000L, candles[0].openTime)
    }

    @Test fun parsesBinance24hTicker() {
        val json = """{"symbol":"BTCUSDT","priceChangePercent":"-2.50","lastPrice":"48750.12000000","highPrice":"50000.00","lowPrice":"48000.00","quoteVolume":"1234567890.5","openTime":1798400000000}"""
        val t = MarketParsers.parseBinanceTicker24h(json, "Binance public API", now)
        assertEquals(48750.12, t.price, 0.0)
        assertEquals(-2.5, t.changePercent24h!!, 0.0)
        assertEquals(50000.0, t.high24h!!, 0.0)
        assertEquals(48000.0, t.low24h!!, 0.0)
        assertEquals(1234567890.5, t.quoteVolume24h!!, 0.0)
        assertEquals("Binance public API", t.source)
        assertTrue(t.isValid())
    }

    @Test(expected = DataParseException::class)
    fun tickerErrorObjectThrows() {
        MarketParsers.parseBinanceTicker24h("""{"code":-1121,"msg":"Invalid symbol."}""", "x", now)
    }

    @Test(expected = DataParseException::class)
    fun tickerWithZeroPriceThrows() {
        MarketParsers.parseBinanceTicker24h("""{"lastPrice":"0.0","priceChangePercent":"1.0"}""", "x", now)
    }

    @Test(expected = DataParseException::class)
    fun tickerWithMissingPriceThrows() {
        MarketParsers.parseBinanceTicker24h("""{"priceChangePercent":"1.0"}""", "x", now)
    }

    @Test fun tickerWithMissingOptionalFieldsIsAccepted() {
        val t = MarketParsers.parseBinancePrice("""{"symbol":"BTCUSDT","price":"48600.00"}""", "Binance price", now)
        assertEquals(48600.0, t.price, 0.0)
        assertNull(t.changePercent24h)
        assertNull(t.high24h)
    }

    @Test fun parsesCoinbaseSpot() {
        val t = MarketParsers.parseCoinbaseSpot("""{"data":{"amount":"48691.86","base":"BTC","currency":"USD"}}""", now)
        assertEquals(48691.86, t.price, 0.0)
        assertTrue(t.source.contains("Coinbase"))
        assertTrue(t.isValid())
    }

    @Test(expected = DataParseException::class)
    fun coinbaseBadShapeThrows() {
        MarketParsers.parseCoinbaseSpot("""{"data":{"currency":"USD"}}""", now)
    }

    @Test fun parsesKrakenOhlc() {
        val json = """{"error":[],"result":{"XXBTZUSD":[[1700000000,"100.0","110.0","95.0","105.0","102.0","12.5",30],[1700003600,"105.0","115.0","104.0","112.0","109.0","20.0",44]],"last":1700003600}}"""
        val candles = MarketParsers.parseKrakenOhlc(json, "XXBTZUSD", now)
        assertEquals(2, candles.size)
        assertEquals(1_700_000_000_000L, candles[0].openTime)
        assertEquals(105.0, candles[0].close, 0.0)
        assertEquals(12.5, candles[0].volume, 0.0)
        assertEquals(30, candles[0].trades)
    }

    @Test(expected = DataParseException::class)
    fun krakenErrorArrayThrows() {
        MarketParsers.parseKrakenOhlc("""{"error":["EQuery:Unknown asset pair"],"result":{}}""", "XXBTZUSD", now)
    }

    @Test(expected = DataParseException::class)
    fun krakenMissingPairThrows() {
        MarketParsers.parseKrakenOhlc("""{"error":[],"result":{"last":1}}""", "XXBTZUSD", now)
    }

    @Test fun parsesFearGreed() {
        val json = """{"name":"Fear and Greed Index","data":[{"value":"13","value_classification":"Extreme Fear","timestamp":"1798416000"}],"metadata":{}}"""
        val s = MarketParsers.parseFearGreed(json, now)
        assertEquals(13, s.value)
        assertEquals("Extreme Fear", s.label)
        assertEquals(1_798_416_000_000L, s.timestamp)
        assertTrue(s.isValid())
    }

    @Test(expected = DataParseException::class)
    fun fearGreedOutOfRangeThrows() {
        MarketParsers.parseFearGreed("""{"data":[{"value":"150","value_classification":"Greed","timestamp":"1798416000"}]}""", now)
    }

    @Test(expected = DataParseException::class)
    fun fearGreedEmptyDataThrows() {
        MarketParsers.parseFearGreed("""{"data":[]}""", now)
    }

    @Test(expected = DataParseException::class)
    fun fearGreedMissingTimestampThrows() {
        MarketParsers.parseFearGreed("""{"data":[{"value":"50","value_classification":"Neutral"}]}""", now)
    }

    @Test fun candleValidationRejectsInconsistentValues() {
        val ok = Candle(1000L, 10.0, 12.0, 9.0, 11.0, 5.0)
        assertTrue(ok.isValid())
        assertFalse(ok.copy(high = 10.5).isValid())
        assertFalse(ok.copy(low = 11.5).isValid())
        assertFalse(ok.copy(close = Double.NaN).isValid())
        assertFalse(ok.copy(volume = -1.0).isValid())
        assertFalse(ok.copy(openTime = 0L).isValid())
        assertNotNull(MarketParsers.parseFearGreed("""{"data":[{"value":"50","value_classification":"Neutral","timestamp":"1700000000"}]}""", now))
    }
}
