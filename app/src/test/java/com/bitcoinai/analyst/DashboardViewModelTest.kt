package com.bitcoinai.analyst

import androidx.lifecycle.ViewModelStore
import com.bitcoinai.analyst.analysis.ResearchAssessment
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Ticker
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketDataSource
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.MarketSnapshot
import com.bitcoinai.analyst.data.live.ConnectionStatusResolver
import com.bitcoinai.analyst.data.live.MarketStreamClient
import com.bitcoinai.analyst.data.live.StreamStatus
import com.bitcoinai.analyst.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        val scheduler: TestCoroutineScheduler get() = dispatcher.scheduler
        override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
        override fun finished(description: Description) = Dispatchers.resetMain()
    }

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val scheduler get() = mainRule.scheduler
    private val hour = Timeframe.H1.millis
    private val now = 1_800_000_000_000L
    private var clockValue = now
    private val clock: () -> Long = { clockValue }

    private class FakeSource(var snapshot: MarketSnapshot) : MarketDataSource {
        var loadCount = 0
        var recalcCount = 0
        var recalcResult: ResearchAssessment? = null

        override suspend fun loadSnapshot(timeframe: Timeframe): MarketSnapshot {
            loadCount++
            val s = snapshot
            return if (s.timeframe == timeframe) s else s.copy(timeframe = timeframe)
        }

        override suspend fun recalculateAssessment(
            timeframe: Timeframe,
            primaryCandles: List<Candle>,
            sentiment: Sentiment?,
            now: Long,
        ): ResearchAssessment? {
            recalcCount++
            return recalcResult
        }
    }

    private fun baseCandles(n: Int = 40, tf: Timeframe = Timeframe.H1): List<Candle> =
        TestData.candles(
            TestData.linear(n, 50_000.0, 10.0, wiggle = 2.0),
            stepMs = tf.millis,
            startTime = now - n * tf.millis,
        )

    private fun snapshot(
        tf: Timeframe = Timeframe.H1,
        live: Boolean = true,
        candles: List<Candle> = baseCandles(40, tf),
    ): MarketSnapshot = MarketSnapshot(
        timeframe = tf,
        candles = candles,
        candlesSource = if (live) "Test REST" else "cached",
        candlesLive = live,
        candlesError = if (live) null else "offline",
        candlesLastSuccessAt = now,
        ticker = Ticker(
            price = 50_400.0,
            changePercent24h = 1.5,
            high24h = 51_000.0,
            low24h = 49_000.0,
            quoteVolume24h = 9_000.0,
            source = if (live) "Test REST ticker" else "cached",
            fetchedAt = now,
        ),
        tickerLive = live,
        tickerError = if (live) null else "offline",
        tickerLastSuccessAt = now,
        sentiment = Sentiment(55, "Greed", now, now),
        sentimentLive = live,
        sentimentError = if (live) null else "offline",
        assessment = null,
        lastUpdated = now,
        isStale = !live,
        fetchedAt = now,
    )

    private fun newVm(
        source: MarketDataSource,
        transport: FakeStreamTransport? = null,
        throttleMs: Long = 300L,
        staleAfterMs: Long = ConnectionStatusResolver.STALE_AFTER_MS,
    ): Pair<DashboardViewModel, ViewModelStore> {
        val client = transport?.let {
            MarketStreamClient(
                transport = it,
                hosts = listOf("wss://stream.test"),
                initialBackoffMs = 1_000L,
                connectTimeoutMs = 1_000L,
            )
        }
        val vm = DashboardViewModel(
            repository = source,
            streamClient = client,
            clock = clock,
            throttleMs = throttleMs,
            staleAfterMs = staleAfterMs,
        )
        val store = ViewModelStore()
        store.put("dashboard", vm)
        return vm to store
    }

    @Test
    fun liveTickerUpdatesPriceAndKeepsRest24hFields() {
        val source = FakeSource(snapshot(live = true))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport)
        scheduler.runCurrent()

        val tickerSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@ticker") }
        clockValue = now + 1_000
        tickerSocket.emit(
            StreamFixtures.tickerJson(
                price = 50_555.5,
                eventTime = now + 1_000,
                changePercent = 9.9,
                high = 60_000.0,
                low = 1.0,
                quoteVolume = 1.0,
            )
        )
        scheduler.runCurrent()

        val state = vm.state.value
        val ticker = state.snapshot!!.ticker!!
        assertEquals(50_555.5, ticker.price, 0.0)
        // 24h fields are preserved from the REST snapshot.
        assertEquals(1.5, ticker.changePercent24h!!, 0.0)
        assertEquals(51_000.0, ticker.high24h!!, 0.0)
        assertEquals(49_000.0, ticker.low24h!!, 0.0)
        assertEquals(9_000.0, ticker.quoteVolume24h!!, 0.0)
        assertTrue(ticker.source.contains("WebSocket"))
        assertTrue(state.snapshot!!.tickerLive)
        assertEquals(StreamStatus.LIVE, state.priceStatus)
        assertEquals(now + 1_000, state.lastPriceEventAt)
        // Price ticks do not poll REST and do not rerun the analysis engine.
        assertEquals(1, source.loadCount)
        assertEquals(0, source.recalcCount)
        store.clear()
    }

    @Test
    fun liveTickerFallsBackToStream24hFieldsWhenRestHasNoStats() {
        val base = snapshot(live = true).copy(
            ticker = Ticker(price = 50_400.0, changePercent24h = null, high24h = null, low24h = null, quoteVolume24h = null, source = "price only", fetchedAt = now),
        )
        val source = FakeSource(base)
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport)
        scheduler.runCurrent()
        val tickerSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@ticker") }
        clockValue = now + 1_000
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_555.5, eventTime = now + 1_000, changePercent = 2.0, high = 52_000.0, low = 47_000.0, quoteVolume = 777.0))
        scheduler.runCurrent()

        val ticker = vm.state.value.snapshot!!.ticker!!
        assertEquals(50_555.5, ticker.price, 0.0)
        assertEquals(2.0, ticker.changePercent24h!!, 0.0)
        assertEquals(52_000.0, ticker.high24h!!, 0.0)
        assertEquals(47_000.0, ticker.low24h!!, 0.0)
        assertEquals(777.0, ticker.quoteVolume24h!!, 0.0)
        store.clear()
    }

    @Test
    fun formingKlineReplacesLastCandleWithoutDuplicatesOrRecalculation() {
        val candles = baseCandles(40)
        val source = FakeSource(snapshot(candles = candles))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport)
        scheduler.runCurrent()

        val klineSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@kline_1h") }
        val last = candles.last()
        for (i in 1..50) {
            clockValue = now + 1_000 + i * 10L
            klineSocket.emit(
                StreamFixtures.klineJson(
                    openTime = last.openTime,
                    open = last.open,
                    high = last.high + 10.0,
                    low = last.low,
                    close = 50_300.0 + i,
                    volume = 200.0 + i,
                    closed = false,
                    interval = "1h",
                    eventTime = clockValue,
                )
            )
            scheduler.runCurrent()
        }
        scheduler.advanceTimeBy(400)
        scheduler.runCurrent()

        val state = vm.state.value
        val updated = state.snapshot!!.candles
        assertEquals(candles.size, updated.size)
        assertEquals(1, updated.count { it.openTime == last.openTime })
        assertEquals(last.openTime, updated.last().openTime)
        assertEquals(50_350.0, updated.last().close, 0.0)
        assertEquals(250.0, updated.last().volume, 0.0)
        assertEquals(0, source.recalcCount) // forming ticks never rerun the analysis
        assertEquals(1, source.loadCount)
        assertEquals(StreamStatus.LIVE, state.chartStatus)
        assertEquals(now + 1_500, state.lastChartEventAt)
        store.clear()
    }

    @Test
    fun candleCloseRecalculatesAndNextCandleAppendsWithinLimit() {
        val candles = baseCandles(MarketRepository.CHART_CANDLE_LIMIT)
        val source = FakeSource(snapshot(candles = candles))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport)
        scheduler.runCurrent()

        val klineSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@kline_1h") }
        val last = candles.last()

        // 1) Candle closes: same openTime, final values, closed=true.
        clockValue = now + 1_000
        klineSocket.emit(
            StreamFixtures.klineJson(
                openTime = last.openTime,
                open = last.open,
                high = maxOf(last.high, last.close + 50.0),
                low = last.low,
                close = last.close + 40.0,
                volume = last.volume + 5.0,
                closed = true,
                interval = "1h",
                eventTime = clockValue,
            )
        )
        scheduler.runCurrent()
        scheduler.advanceTimeBy(400)
        scheduler.runCurrent()
        assertEquals(1, source.recalcCount)
        assertEquals(500, vm.state.value.snapshot!!.candles.size)
        assertEquals(last.close + 40.0, vm.state.value.snapshot!!.candles.last().close, 0.0)

        // 2) Next candle starts: appended, oldest dropped.
        val nextOpen = last.openTime + hour
        clockValue += 60_000
        klineSocket.emit(
            StreamFixtures.klineJson(
                openTime = nextOpen,
                open = last.close + 40.0,
                high = last.close + 70.0,
                low = last.close + 30.0,
                close = last.close + 45.0,
                volume = 10.0,
                closed = false,
                interval = "1h",
                eventTime = clockValue,
            )
        )
        scheduler.runCurrent()
        scheduler.advanceTimeBy(400)
        scheduler.runCurrent()
        assertEquals(2, source.recalcCount)
        val afterNew = vm.state.value.snapshot!!.candles
        assertEquals(500, afterNew.size)
        assertEquals(nextOpen, afterNew.last().openTime)
        assertEquals(last.close + 40.0, afterNew[afterNew.size - 2].close, 0.0)
        assertFalse(afterNew.any { it.openTime == candles.first().openTime })

        // 3) Another forming tick on the new candle: no duplicate, no recalculation.
        clockValue += 1_000
        klineSocket.emit(
            StreamFixtures.klineJson(
                openTime = nextOpen,
                open = last.close + 40.0,
                high = last.close + 70.0,
                low = last.close + 30.0,
                close = last.close + 46.0,
                volume = 12.0,
                closed = false,
                interval = "1h",
                eventTime = clockValue,
            )
        )
        scheduler.runCurrent()
        scheduler.advanceTimeBy(400)
        scheduler.runCurrent()
        assertEquals(2, source.recalcCount)
        assertEquals(500, vm.state.value.snapshot!!.candles.size)
        assertEquals(last.close + 46.0, vm.state.value.snapshot!!.candles.last().close, 0.0)

        // 4) New candle closes: recalculation runs again.
        clockValue += 1_000
        klineSocket.emit(
            StreamFixtures.klineJson(
                openTime = nextOpen,
                open = last.close + 40.0,
                high = last.close + 75.0,
                low = last.close + 30.0,
                close = last.close + 50.0,
                volume = 20.0,
                closed = true,
                interval = "1h",
                eventTime = clockValue,
            )
        )
        scheduler.runCurrent()
        scheduler.advanceTimeBy(400)
        scheduler.runCurrent()
        assertEquals(3, source.recalcCount)
        assertEquals(last.close + 50.0, vm.state.value.snapshot!!.candles.last().close, 0.0)
        store.clear()
    }

    @Test
    fun uiEmissionsAreThrottledAndKeepLatestPrice() {
        val source = FakeSource(snapshot(live = true))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport, throttleMs = 300L)
        scheduler.runCurrent()
        val tickerSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@ticker") }

        clockValue = now + 10_000
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_001.0, eventTime = clockValue))
        scheduler.runCurrent()
        assertEquals(50_001.0, vm.state.value.snapshot!!.ticker!!.price, 0.0)

        clockValue += 50
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_002.0, eventTime = clockValue))
        scheduler.runCurrent()
        clockValue += 50
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_003.0, eventTime = clockValue))
        scheduler.runCurrent()
        clockValue += 50
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_004.0, eventTime = clockValue))
        scheduler.runCurrent()

        // Still inside the 300 ms window: UI keeps the previous value.
        assertEquals(50_001.0, vm.state.value.snapshot!!.ticker!!.price, 0.0)
        assertEquals(1, source.loadCount)

        // After the remaining window, the latest received price is shown once.
        scheduler.advanceTimeBy(249)
        scheduler.runCurrent()
        assertEquals(50_001.0, vm.state.value.snapshot!!.ticker!!.price, 0.0)
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
        assertEquals(50_004.0, vm.state.value.snapshot!!.ticker!!.price, 0.0)
        store.clear()
    }

    @Test
    fun streamedPriceBecomesStaleWithoutNewEvents() {
        val source = FakeSource(snapshot(live = true))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport, staleAfterMs = 15_000L)
        scheduler.runCurrent()
        val tickerSocket = transport.sockets.single { it.url.endsWith("/ws/btcusdt@ticker") }

        clockValue = now + 1_000
        tickerSocket.emit(StreamFixtures.tickerJson(price = 50_100.0, eventTime = clockValue))
        scheduler.runCurrent()
        assertEquals(StreamStatus.LIVE, vm.state.value.priceStatus)

        // The socket is still open, but no event arrives for longer than the stale window.
        clockValue = now + 20_000
        scheduler.advanceTimeBy(1_000)
        scheduler.runCurrent()
        assertEquals(StreamStatus.STALE, vm.state.value.priceStatus)
        assertNotEquals(StreamStatus.LIVE, vm.state.value.priceStatus)
        assertEquals(now + 1_000, vm.state.value.lastPriceEventAt) // last event time is not faked
        store.clear()
    }

    @Test
    fun streamUnavailableFallsBackToRestAndCachedDataIsNeverLive() {
        // Fresh REST snapshot, but every WebSocket connection fails.
        val liveSource = FakeSource(snapshot(live = true))
        val transport = FakeStreamTransport().apply { failUrls += "wss://stream.test" }
        val (vm, store) = newVm(liveSource, transport)
        scheduler.runCurrent()

        var state = vm.state.value
        assertNotNull(state.snapshot)
        assertEquals(50_400.0, state.snapshot!!.ticker!!.price, 0.0)
        assertTrue(state.snapshot!!.tickerLive) // REST data stays visible
        assertEquals(StreamStatus.RECONNECTING, state.priceStatus)
        assertEquals(StreamStatus.RECONNECTING, state.chartStatus)
        assertNotEquals(StreamStatus.LIVE, state.priceStatus)
        assertNotEquals(StreamStatus.LIVE, state.chartStatus)
        assertEquals(1, liveSource.loadCount)

        // Reconnects happen with backoff, but there is no REST polling per retry.
        scheduler.advanceTimeBy(120_000)
        scheduler.runCurrent()
        assertEquals(1, liveSource.loadCount)
        assertTrue(transport.sockets.size > 2)
        assertEquals(StreamStatus.RECONNECTING, vm.state.value.priceStatus)
        store.clear()

        // Cached snapshot with no stream client: clearly CACHED, never LIVE.
        val cachedSource = FakeSource(snapshot(live = false))
        val vm2 = DashboardViewModel(repository = cachedSource, streamClient = null, clock = clock)
        val store2 = ViewModelStore()
        store2.put("dashboard", vm2)
        scheduler.runCurrent()
        val cached = vm2.state.value
        assertFalse(cached.snapshot!!.tickerLive)
        assertEquals(StreamStatus.CACHED, cached.priceStatus)
        assertEquals(StreamStatus.CACHED, cached.chartStatus)
        assertTrue(cached.snapshot!!.isStale)
        store2.clear()
    }

    @Test
    fun timeframeSwitchReplacesKlineSocketAndClearingClosesAllSockets() {
        val source = FakeSource(snapshot(live = true))
        val transport = FakeStreamTransport()
        val (vm, store) = newVm(source, transport)
        scheduler.runCurrent()
        assertEquals(2, transport.sockets.size)
        assertEquals(1, transport.sockets.count { it.url.endsWith("/ws/btcusdt@kline_1h") })

        val firstKline = transport.sockets.single { it.url.endsWith("/ws/btcusdt@kline_1h") }
        vm.selectTimeframe(Timeframe.H4)
        scheduler.runCurrent()
        assertTrue(firstKline.closed)
        assertEquals(1, transport.sockets.count { it.url.endsWith("/ws/btcusdt@kline_4h") })
        assertEquals(1, transport.sockets.count { it.url.contains("@kline_") && !it.closed })
        assertEquals(Timeframe.H4, vm.state.value.snapshot!!.timeframe)

        // Clearing the ViewModel closes every socket and stops reconnects.
        store.clear()
        scheduler.runCurrent()
        assertTrue(transport.sockets.all { it.closed })
        val count = transport.sockets.size
        scheduler.advanceTimeBy(120_000)
        scheduler.runCurrent()
        assertEquals(count, transport.sockets.size)
    }
}
