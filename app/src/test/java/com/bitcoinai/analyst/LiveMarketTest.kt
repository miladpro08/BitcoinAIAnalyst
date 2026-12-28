package com.bitcoinai.analyst

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.live.ConnectionStatusResolver
import com.bitcoinai.analyst.data.live.LiveCandleMerger
import com.bitcoinai.analyst.data.live.LiveKline
import com.bitcoinai.analyst.data.live.ReconnectPolicy
import com.bitcoinai.analyst.data.live.SocketPhase
import com.bitcoinai.analyst.data.live.StreamParsers
import com.bitcoinai.analyst.data.live.StreamStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMarketTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val lastOpen = now - hour

    // ---------- WebSocket message parsing ----------

    @Test
    fun parsesTickerMessage() {
        val ticker = StreamParsers.parseTickerEvent(
            StreamFixtures.tickerJson(price = 50_123.45, eventTime = now - 500, changePercent = -1.25, high = 51_000.0, low = 48_500.0, quoteVolume = 987_654.0),
            now,
        )
        assertNotNull(ticker)
        assertEquals(50_123.45, ticker!!.price, 0.0)
        assertEquals(-1.25, ticker.changePercent24h!!, 0.0)
        assertEquals(51_000.0, ticker.high24h!!, 0.0)
        assertEquals(48_500.0, ticker.low24h!!, 0.0)
        assertEquals(987_654.0, ticker.quoteVolume24h!!, 0.0)
        assertEquals(now - 500, ticker.eventTime)
    }

    @Test
    fun parsesWrappedCombinedStreamTicker() {
        val ticker = StreamParsers.parseTickerEvent(
            StreamFixtures.tickerJson(price = 50_000.5, eventTime = now, wrapped = true),
            now,
        )
        assertNotNull(ticker)
        assertEquals(50_000.5, ticker!!.price, 0.0)
    }

    @Test
    fun malformedOrUnrelatedTickerFramesReturnNull() {
        val bad = listOf(
            "",
            "   ",
            "not json",
            "[]",
            "{}",
            """{"result":null,"id":1}""", // subscription ack
            """{"code":-1121,"msg":"Invalid symbol."}""",
            StreamFixtures.tickerJson(price = 50_000.0, eventTime = now, symbol = "ETHUSDT"),
            StreamFixtures.tickerJson(price = 0.0, eventTime = now),
            StreamFixtures.tickerJson(price = -10.0, eventTime = now),
            StreamFixtures.tickerJson(price = 50_000.0, eventTime = now + 2 * 86_400_000L), // far future
            """{"e":"24hrTicker","s":"BTCUSDT","c":"oops","E":$now}""",
            """{"e":"kline","k":{}}""",
        )
        for (raw in bad) {
            assertNull("expected null for: $raw", StreamParsers.parseTickerEvent(raw, now))
        }
    }

    @Test
    fun parsesFormingAndClosedKlineMessages() {
        val forming = StreamParsers.parseKlineEvent(
            StreamFixtures.klineJson(lastOpen, 50_000.0, 50_100.0, 49_900.0, 50_050.0, volume = 12.5, closed = false, interval = "1h", eventTime = now - 100),
            Timeframe.H1,
            now,
        )
        assertNotNull(forming)
        assertFalse(forming!!.closed)
        val c = forming.candle
        assertEquals(lastOpen, c.openTime)
        assertEquals(50_000.0, c.open, 0.0)
        assertEquals(50_100.0, c.high, 0.0)
        assertEquals(49_900.0, c.low, 0.0)
        assertEquals(50_050.0, c.close, 0.0)
        assertEquals(12.5, c.volume, 0.0)
        assertEquals(5, c.trades)
        assertEquals(1_000.0, c.quoteVolume, 0.0)
        assertTrue(c.isValid())

        val closed = StreamParsers.parseKlineEvent(
            StreamFixtures.klineJson(lastOpen, 50_000.0, 50_100.0, 49_900.0, 50_075.0, closed = true, interval = "1h", eventTime = now, wrapped = true),
            Timeframe.H1,
            now,
        )
        assertNotNull(closed)
        assertTrue(closed!!.closed)
        assertEquals(50_075.0, closed.candle.close, 0.0)
    }

    @Test
    fun klineRejectsWrongTimeframeAndBadFrames() {
        val wrongTf = StreamFixtures.klineJson(lastOpen, 50_000.0, 50_100.0, 49_900.0, 50_050.0, interval = "15m", eventTime = now)
        assertNull(StreamParsers.parseKlineEvent(wrongTf, Timeframe.H1, now))
        assertNotNull(StreamParsers.parseKlineEvent(wrongTf, Timeframe.M15, now))

        val bad = listOf(
            "",
            "not json",
            "{}",
            """{"result":null,"id":1}""",
            """{"e":"kline"}""",
            StreamFixtures.klineJson(lastOpen, 50_000.0, 49_000.0, 49_900.0, 50_050.0, interval = "1h", eventTime = now), // high < low
            StreamFixtures.klineJson(lastOpen, 0.0, 50_100.0, 49_900.0, 50_050.0, interval = "1h", eventTime = now),
            StreamFixtures.klineJson(lastOpen, 50_000.0, 50_100.0, 49_900.0, 50_050.0, interval = "1h", eventTime = now, symbol = "ETHUSDT"),
            StreamFixtures.klineJson(now + 2 * 86_400_000L, 50_000.0, 50_100.0, 49_900.0, 50_050.0, interval = "1h", eventTime = now),
            """{"e":"24hrTicker","s":"BTCUSDT","c":"50000","E":$now}""",
        )
        for (raw in bad) {
            assertNull("expected null for: $raw", StreamParsers.parseKlineEvent(raw, Timeframe.H1, now))
        }
    }

    // ---------- Candle merge ----------

    private fun baseCandles(n: Int = 40): List<Candle> =
        TestData.candles(TestData.linear(n, 50_000.0, 10.0), stepMs = hour, startTime = now - n * hour)

    private fun kline(openTime: Long, open: Double, close: Double, volume: Double = 20.0, closed: Boolean = false): LiveKline {
        val high = maxOf(open, close) + 25.0
        val low = minOf(open, close) - 25.0
        return LiveKline(
            Candle(openTime, open, high, low, close, volume, openTime + hour - 1),
            closed,
            eventTime = openTime + 1_000,
        )
    }

    @Test
    fun formingTicksReplaceLastCandleInPlaceWithoutDuplicates() {
        val base = baseCandles(40)
        var current = base
        val last = base.last()
        for (i in 1..100) {
            val result = LiveCandleMerger.merge(current, kline(last.openTime, last.open, last.close + i), limit = 500, nowMillis = now)
            assertFalse(result.ignored)
            assertFalse(result.needsRecalculation) // forming ticks never trigger indicator recalculation
            current = result.candles
            assertEquals(40, current.size)
            assertEquals(1, current.count { it.openTime == last.openTime })
        }
        assertEquals(last.close + 100, current.last().close, 0.0)
        assertEquals(last.openTime, current.last().openTime)
        // The original list is not mutated.
        assertEquals(base.last().close, base.last().close, 0.0)
        assertTrue(base.last().close != current.last().close)
    }

    @Test
    fun closedCandleIsFinalizedThenNextCandleIsAppended() {
        val base = baseCandles(40)
        val last = base.last()
        val closed = LiveCandleMerger.merge(base, kline(last.openTime, last.open, last.close + 7.0, closed = true), limit = 500, nowMillis = now)
        assertTrue(closed.needsRecalculation)
        assertEquals(40, closed.candles.size)
        assertEquals(last.close + 7.0, closed.candles.last().close, 0.0)

        val nextOpen = last.openTime + hour
        val appended = LiveCandleMerger.merge(closed.candles, kline(nextOpen, last.close + 7.0, last.close + 12.0), limit = 500, nowMillis = now + hour)
        assertTrue(appended.needsRecalculation)
        assertEquals(41, appended.candles.size)
        assertEquals(nextOpen, appended.candles.last().openTime)
        assertEquals(last.close + 7.0, appended.candles[appended.candles.size - 2].close, 0.0) // finalized candle stays
        assertEquals(last.close + 12.0, appended.candles.last().close, 0.0)

        // A tick for the new candle updates it in place: no duplicate, no recalculation.
        val tick = LiveCandleMerger.merge(appended.candles, kline(nextOpen, last.close + 7.0, last.close + 15.0), limit = 500, nowMillis = now + hour)
        assertFalse(tick.needsRecalculation)
        assertEquals(41, tick.candles.size)
        assertEquals(last.close + 15.0, tick.candles.last().close, 0.0)
    }

    @Test
    fun mergeKeepsCandlesBoundedToTheChartLimit() {
        val base = baseCandles(500)
        val last = base.last()
        val nextOpen = last.openTime + hour
        val appended = LiveCandleMerger.merge(base, kline(nextOpen, last.close, last.close + 3.0), limit = 500, nowMillis = now + hour)
        assertTrue(appended.needsRecalculation)
        assertEquals(500, appended.candles.size)
        assertEquals(base[1].openTime, appended.candles.first().openTime) // oldest candle dropped
        assertFalse(appended.candles.any { it.openTime == base.first().openTime })
        assertEquals(nextOpen, appended.candles.last().openTime)
    }

    @Test
    fun outOfOrderAndInvalidUpdatesAreIgnored() {
        val base = baseCandles(10)
        val older = kline(base[base.size - 2].openTime, 50_000.0, 50_050.0)
        val ignored = LiveCandleMerger.merge(base, older, limit = 500, nowMillis = now)
        assertTrue(ignored.ignored)
        assertFalse(ignored.needsRecalculation)
        assertEquals(base, ignored.candles)

        val invalid = LiveKline(Candle(lastOpen, 100.0, 90.0, 95.0, 98.0, 1.0), false, now)
        val ignoredInvalid = LiveCandleMerger.merge(base, invalid, limit = 500, nowMillis = now)
        assertTrue(ignoredInvalid.ignored)
        assertEquals(base, ignoredInvalid.candles)

        val future = kline(now + 2 * 86_400_000L, 50_000.0, 50_050.0)
        assertTrue(LiveCandleMerger.merge(base, future, limit = 500, nowMillis = now).ignored)
    }

    @Test
    fun mergeIntoEmptyListStartsTheChartWithTheLiveCandle() {
        val update = kline(lastOpen, 50_000.0, 50_050.0)
        val result = LiveCandleMerger.merge(emptyList(), update, limit = 500, nowMillis = now)
        assertEquals(1, result.candles.size)
        assertTrue(result.needsRecalculation)
        assertFalse(result.ignored)
    }

    // ---------- Reconnect policy ----------

    @Test
    fun reconnectBackoffIsExponentialAndCapped() {
        assertEquals(1_000L, ReconnectPolicy.delayFor(0))
        assertEquals(2_000L, ReconnectPolicy.delayFor(1))
        assertEquals(4_000L, ReconnectPolicy.delayFor(2))
        assertEquals(8_000L, ReconnectPolicy.delayFor(3))
        assertEquals(16_000L, ReconnectPolicy.delayFor(4))
        assertEquals(30_000L, ReconnectPolicy.delayFor(5))
        assertEquals(30_000L, ReconnectPolicy.delayFor(10))
        assertEquals(30_000L, ReconnectPolicy.delayFor(1000))
        assertEquals(1_000L, ReconnectPolicy.delayFor(-3))
        assertEquals(500L, ReconnectPolicy.delayFor(0, initialMs = 500L, maxMs = 1_500L))
        assertEquals(1_000L, ReconnectPolicy.delayFor(1, initialMs = 500L, maxMs = 1_500L))
        assertEquals(1_500L, ReconnectPolicy.delayFor(2, initialMs = 500L, maxMs = 1_500L))
    }

    // ---------- Connection status ----------

    @Test
    fun liveRequiresOpenSocketAndFreshEvent() {
        assertEquals(
            StreamStatus.LIVE,
            ConnectionStatusResolver.resolve(SocketPhase.OPEN, lastEventAt = now - 1_000, now = now, hasSnapshotData = true, snapshotIsLiveRest = true),
        )
        // Exactly at the freshness boundary is still LIVE, one millisecond later is STALE.
        assertEquals(
            StreamStatus.LIVE,
            ConnectionStatusResolver.resolve(SocketPhase.OPEN, lastEventAt = now - 15_000, now = now, hasSnapshotData = true),
        )
        assertEquals(
            StreamStatus.STALE,
            ConnectionStatusResolver.resolve(SocketPhase.OPEN, lastEventAt = now - 15_001, now = now, hasSnapshotData = true),
        )
    }

    @Test
    fun openSocketWithoutEventsIsStaleNeverLive() {
        assertEquals(
            StreamStatus.STALE,
            ConnectionStatusResolver.resolve(SocketPhase.OPEN, lastEventAt = null, now = now, hasSnapshotData = true, snapshotIsLiveRest = true),
        )
        assertEquals(
            StreamStatus.STALE,
            ConnectionStatusResolver.resolve(SocketPhase.OPEN, lastEventAt = null, now = now, hasSnapshotData = false),
        )
    }

    @Test
    fun reconnectingShowsCachedDataAsCachedAndRestDataAsReconnecting() {
        for (phase in listOf(SocketPhase.CONNECTING, SocketPhase.RETRY_WAIT)) {
            // Cached snapshot fallback: label CACHED, never LIVE.
            assertEquals(
                StreamStatus.CACHED,
                ConnectionStatusResolver.resolve(phase, lastEventAt = null, now = now, hasSnapshotData = true, snapshotIsLiveRest = false),
            )
            // Fresh REST data while the stream is still connecting: RECONNECTING, never LIVE.
            assertEquals(
                StreamStatus.RECONNECTING,
                ConnectionStatusResolver.resolve(phase, lastEventAt = null, now = now, hasSnapshotData = true, snapshotIsLiveRest = true),
            )
            // A stream that already delivered live data but lost the socket is RECONNECTING.
            assertEquals(
                StreamStatus.RECONNECTING,
                ConnectionStatusResolver.resolve(phase, lastEventAt = now - 1_000, now = now, hasSnapshotData = true, snapshotIsLiveRest = true),
            )
        }
    }

    @Test
    fun stoppedOrUnavailableStreamIsCached() {
        assertEquals(
            StreamStatus.CACHED,
            ConnectionStatusResolver.resolve(SocketPhase.STOPPED, lastEventAt = null, now = now, hasSnapshotData = true, snapshotIsLiveRest = true),
        )
        assertEquals(
            StreamStatus.CACHED,
            ConnectionStatusResolver.resolve(SocketPhase.STOPPED, lastEventAt = null, now = now, hasSnapshotData = false),
        )
    }
}
