package com.bitcoinai.analyst

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bitcoinai.analyst.alerts.AlertEvent
import com.bitcoinai.analyst.alerts.AlertManager
import com.bitcoinai.analyst.alerts.AlertNotifier
import com.bitcoinai.analyst.alerts.AlertType
import com.bitcoinai.analyst.analysis.MarketBias
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.PaperRepository
import com.bitcoinai.analyst.data.local.AppDatabase
import com.bitcoinai.analyst.data.local.CandleEntity
import com.bitcoinai.analyst.data.remote.HttpFetcher
import com.bitcoinai.analyst.data.remote.MarketApi
import com.bitcoinai.analyst.paper.PaperTrading
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DatabaseTest {

    private lateinit var db: AppDatabase
    private val now = 1_800_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun entity(i: Int, tf: String = "1h"): CandleEntity = CandleEntity(
        timeframe = tf, openTime = 1000L + i * 3_600_000L, closeTime = 1000L + (i + 1) * 3_600_000L - 1,
        open = 100.0 + i, high = 101.0 + i, low = 99.0 + i, close = 100.5 + i, volume = 10.0, quoteVolume = 1000.0, trades = 5,
    )

    @Test
    fun candleDaoStoresQueriesPrunesAndClears() = runBlocking {
        val dao = db.candleDao()
        dao.upsertAll((0 until 10).map { entity(it) })
        dao.upsertAll((0 until 5).map { entity(it, "1d") })
        assertEquals(10, dao.count("1h"))
        assertEquals(5, dao.count("1d"))
        val recent = dao.recentDesc("1h", 3)
        assertEquals(3, recent.size)
        assertEquals(1000L + 9 * 3_600_000L, recent.first().openTime) // newest first
        val range = dao.inRange("1h", 1000L + 2 * 3_600_000L, 1000L + 4 * 3_600_000L)
        assertEquals(3, range.size)
        assertEquals(1000L + 2 * 3_600_000L, range.first().openTime)
        assertEquals(1000L + 9 * 3_600_000L, dao.latestOpenTime("1h"))
        assertNull(dao.latestOpenTime("4h"))
        val counts = dao.countsByTimeframe().associate { it.timeframe to it.cnt }
        assertEquals(10, counts["1h"])
        assertEquals(5, counts["1d"])

        // REPLACE semantics: updated values overwrite the same primary key.
        dao.upsertAll(listOf(entity(9).copy(close = 999.0)))
        assertEquals(10, dao.count("1h"))
        assertEquals(999.0, dao.recentDesc("1h", 1).first().close, 0.0)

        dao.prune("1h", keep = 4)
        assertEquals(4, dao.count("1h"))
        assertEquals(1000L + 9 * 3_600_000L, dao.latestOpenTime("1h"))
        assertEquals(5, dao.count("1d"))

        dao.clear("1h")
        assertEquals(0, dao.count("1h"))
        dao.clearAll()
        assertEquals(0, dao.count("1d"))
    }

    @Test
    fun sentimentAndMetaDaosWork() = runBlocking {
        val sentimentDao = db.sentimentDao()
        val metaDao = db.metaDao()
        sentimentDao.upsert(com.bitcoinai.analyst.data.local.SentimentEntity(1000L, 40, "Fear", 2000L))
        sentimentDao.upsert(com.bitcoinai.analyst.data.local.SentimentEntity(3000L, 55, "Greed", 4000L))
        val latest = sentimentDao.latest()!!
        assertEquals(3000L, latest.timestamp)
        assertEquals(55, latest.value)
        sentimentDao.upsert(com.bitcoinai.analyst.data.local.SentimentEntity(3000L, 60, "Greed", 5000L))
        assertEquals(60, sentimentDao.latest()!!.value)

        metaDao.upsert(com.bitcoinai.analyst.data.local.MetaEntity("a", 100L, "src", "payload", "err"))
        metaDao.upsert(com.bitcoinai.analyst.data.local.MetaEntity("a", 200L, "src2", "", ""))
        assertEquals(200L, metaDao.get("a")!!.lastSuccessAt)
        assertEquals("src2", metaDao.get("a")!!.source)
        assertEquals(1, metaDao.all().size)
        metaDao.clear()
        assertNull(metaDao.get("a"))
    }

    @Test
    fun paperRepositoryPersistsPortfolioTradesAndReset() = runBlocking {
        var clock = 1_000L
        val repo = PaperRepository(db) { clock }
        val initial = repo.ensurePortfolio()
        assertEquals(10_000.0, initial.cash, 0.0)
        assertEquals(0, repo.tradesSnapshot().size)

        clock = 2_000L
        val buy = repo.buy(price = 100.0, quoteAmount = 1_000.0)
        assertEquals(1_000.0 / 100.05, buy.trade.btcQty, 1e-9)
        val afterBuy = repo.observePortfolio().first()!!
        assertEquals(10_000.0 - 1_001.0, afterBuy.cash, 1e-9)
        assertEquals(1, repo.observeTrades().first().size)

        clock = 3_000L
        val sell = repo.sell(price = 110.0, btcQty = buy.trade.btcQty)
        assertTrue(sell.trade.realizedPnl > 0.0)
        val trades = repo.tradesSnapshot()
        assertEquals(2, trades.size)
        assertEquals(com.bitcoinai.analyst.paper.TradeSide.SELL, trades.first().side) // newest first
        assertEquals(0.0, repo.observePortfolio().first()!!.btc, 1e-12)

        // Rejected trade does not change state or add a trade.
        try {
            repo.buy(price = 100.0, quoteAmount = 1_000_000.0)
            error("expected rejection")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(2, repo.tradesSnapshot().size)

        clock = 4_000L
        val reset = repo.reset(5_000.0)
        assertEquals(5_000.0, reset.cash, 0.0)
        assertEquals(0.0, reset.btc, 0.0)
        assertEquals(0, repo.tradesSnapshot().size)
        assertEquals(5_000.0, repo.observePortfolio().first()!!.startingBalance, 0.0)
        assertFalse(repo.observeTrades().first().isNotEmpty())
    }

    @Test
    fun alertDaoSettingsAndEvents() = runBlocking {
        val dao = db.alertDao()
        dao.upsertSetting(com.bitcoinai.analyst.data.local.AlertSettingEntity("rsi", true, 70.0, 0L, 100L))
        dao.upsertSetting(com.bitcoinai.analyst.data.local.AlertSettingEntity("rsi", false, 75.0, 500L, 200L))
        val row = dao.setting("rsi")!!
        assertFalse(row.enabled)
        assertEquals(75.0, row.threshold, 0.0)
        assertEquals(500L, row.lastTriggeredAt)
        assertEquals(1, dao.observeSettings().first().size)

        val id = dao.insertEvent(com.bitcoinai.analyst.data.local.AlertEventEntity(type = "rsi", title = "RSI", message = "m", triggeredAt = 1000L))
        dao.insertEvent(com.bitcoinai.analyst.data.local.AlertEventEntity(type = "price_change", title = "Price", message = "m2", triggeredAt = 2000L))
        assertTrue(id > 0)
        val events = dao.observeRecentEvents(10).first()
        assertEquals(2, events.size)
        assertEquals("price_change", events.first().type) // newest first
        dao.clearEvents()
        assertEquals(0, dao.recentEvents(10).size)
    }

    // ---------- Market API / repository integration (fake transport, real Room) ----------

    private fun makeCandles(tf: Timeframe, n: Int, startClose: Double = 20_000.0, drift: Double = 30.0): List<Candle> {
        val lastOpen = now - tf.millis
        return (0 until n).map { i ->
            val wiggle = if (i % 7 == 5) -drift * 1.8 else if (i % 7 == 6) -drift * 0.6 else 0.0
            val close = startClose + drift * i + wiggle
            val open = if (i == 0) close else startClose + drift * (i - 1) + (if ((i - 1) % 7 == 5) -drift * 1.8 else if ((i - 1) % 7 == 6) -drift * 0.6 else 0.0)
            val openTime = lastOpen - (n - 1 - i) * tf.millis
            Candle(
                openTime = openTime, open = open, high = maxOf(open, close) * 1.001, low = minOf(open, close) * 0.999,
                close = close, volume = if (i % 9 == 0) 250.0 else 100.0, closeTime = openTime + tf.millis - 1,
            )
        }
    }

    private fun klineJson(candles: List<Candle>): String = candles.joinToString(",", "[", "]") { c ->
        "[${c.openTime},\"${c.open}\",\"${c.high}\",\"${c.low}\",\"${c.close}\",\"${c.volume}\",${c.closeTime},\"1000\",10,\"1\",\"100\",\"0\"]"
    }

    private fun liveFetcher(): HttpFetcher = HttpFetcher { url ->
        when {
            url.contains("/api/v3/klines") -> {
                val tf = Regex("interval=([a-z0-9]+)").find(url)!!.groupValues[1]
                val timeframe = Timeframe.fromCode(tf)!!
                val limit = Regex("limit=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 500
                klineJson(makeCandles(timeframe, limit.coerceAtMost(500)))
            }
            url.contains("/api/v3/ticker/24hr") ->
                """{"symbol":"BTCUSDT","priceChangePercent":"1.75","lastPrice":"29150.25","highPrice":"29500","lowPrice":"28000","quoteVolume":"500000000","openTime":${now - 86_400_000}}"""
            url.contains("alternative.me/fng") ->
                """{"data":[{"value":"55","value_classification":"Greed","timestamp":"${(now - 3_600_000) / 1000}"}]}"""
            else -> throw IOException("unexpected url $url")
        }
    }

    private val failingFetcher = HttpFetcher { url -> throw IOException("offline: $url") }

    @Test
    fun repositoryLoadsLiveDataAndPersistsIt() = runBlocking {
        val repo = MarketRepository(MarketApi(liveFetcher(), { now }), db) { now }
        val snap = repo.loadSnapshot(Timeframe.H1)
        assertTrue(snap.candlesLive)
        assertTrue(snap.tickerLive)
        assertTrue(snap.sentimentLive)
        assertFalse(snap.isStale)
        assertNull(snap.candlesError)
        assertNull(snap.tickerError)
        assertNull(snap.sentimentError)
        assertEquals(500, snap.candles.size)
        assertEquals(29150.25, snap.ticker!!.price, 1e-9)
        assertEquals(1.75, snap.ticker!!.changePercent24h!!, 1e-9)
        assertEquals(55, snap.sentiment!!.value)
        assertEquals(now, snap.lastUpdated)
        val assessment = snap.assessment!!
        assertEquals(MarketBias.BULLISH, assessment.bias)
        assertTrue(assessment.score >= 60)
        assertEquals(4, db.candleDao().countsByTimeframe().size) // H1 (primary) + M15 + H4 + D1
        assertNotNull(db.metaDao().get("ticker"))
        assertNotNull(db.sentimentDao().latest())
        assertTrue(repo.totalCachedCandles() >= 1700) // 500 primary + 3 x 400 secondary

        val status = repo.dataStatus()
        assertTrue(status.any { it.name == "ticker" && it.lastSuccessAt == now && it.lastError == null })
        assertTrue(status.any { it.name == "sentiment" })
        assertTrue(status.any { it.name == "candles_1h" && it.candleCount == 500 })

        val quote = repo.latestPrice()!!
        assertTrue(quote.live)
        assertEquals(29150.25, quote.price, 1e-9)
    }

    @Test
    fun repositoryFallsBackToCacheWhenNetworkFailsAndNeverMarksItLive() = runBlocking {
        val clockRef = longArrayOf(now)
        var online = true
        val conditionalFetcher = HttpFetcher { url ->
            if (!online) throw IOException("offline")
            liveFetcher().get(url)
        }
        val repo = MarketRepository(MarketApi(conditionalFetcher, { clockRef[0] }), db) { clockRef[0] }
        val live = repo.loadSnapshot(Timeframe.H1)
        assertFalse(live.isStale)
        val cachedCount = repo.totalCachedCandles()

        online = false
        clockRef[0] = now + 60_000L
        val offline = repo.loadSnapshot(Timeframe.H1)
        assertFalse(offline.candlesLive)
        assertFalse(offline.tickerLive)
        assertFalse(offline.sentimentLive)
        assertTrue(offline.isStale)
        assertNotNull(offline.candlesError)
        assertNotNull(offline.tickerError)
        assertNotNull(offline.sentimentError)
        assertEquals(live.candles.size, offline.candles.size)
        assertEquals(live.candles.last().close, offline.candles.last().close, 0.0)
        assertEquals("29150.25", String.format(java.util.Locale.US, "%.2f", offline.ticker!!.price))
        assertEquals(55, offline.sentiment!!.value)
        assertEquals(live.lastUpdated, offline.lastUpdated) // timestamp is not faked
        assertNotNull(offline.assessment)
        assertEquals(MarketBias.BULLISH, offline.assessment!!.bias)
        assertEquals(cachedCount, repo.totalCachedCandles())
        // The ticker meta row records the error but keeps the old success timestamp.
        val tickerMeta = db.metaDao().get("ticker")!!
        assertEquals(now, tickerMeta.lastSuccessAt)
        assertTrue(tickerMeta.lastError.contains("offline"))

        // Price quote also falls back to the cached price and is marked as cached.
        clockRef[0] = now + 120_000L
        val quote = repo.latestPrice()!!
        assertFalse(quote.live)
        assertTrue(quote.source.contains("cached"))
        assertEquals(29150.25, quote.price, 1e-9)
        assertNotNull(quote.error)
        // Cached timestamp is the original fetch time, not "now".
        assertEquals(now, quote.fetchedAt)
    }

    @Test
    fun repositoryWithNoCacheAndNoNetworkReportsUnavailableSources() = runBlocking {
        val repo = MarketRepository(MarketApi(failingFetcher, { now }), db) { now }
        val snap = repo.loadSnapshot(Timeframe.H1)
        assertTrue(snap.candles.isEmpty())
        assertNull(snap.ticker)
        assertNull(snap.sentiment)
        assertNull(snap.assessment)
        assertNull(snap.lastUpdated)
        assertTrue(snap.isStale)
        assertFalse(snap.candlesLive)
        assertNotNull(snap.candlesError)
        assertNotNull(snap.tickerError)
        assertNull(repo.latestPrice())
        assertTrue(repo.dataStatus().isEmpty())
    }

    @Test
    fun repositoryHistoryFetchesThenFallsBackToCachedRange() = runBlocking {
        var online = true
        val clockRef = longArrayOf(now)
        val fetcher = HttpFetcher { url ->
            if (!online) throw IOException("offline")
            val tf = Timeframe.fromCode(Regex("interval=([a-z0-9]+)").find(url)!!.groupValues[1])!!
            val start = Regex("startTime=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val end = Regex("endTime=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: now
            val all = makeCandles(tf, 400).filter { it.openTime in start..end }
            klineJson(all)
        }
        val repo = MarketRepository(MarketApi(fetcher, { clockRef[0] }), db) { clockRef[0] }
        val start = now - 300 * Timeframe.H1.millis
        val live = repo.loadHistory(Timeframe.H1, start, now, maxCandles = 3000)
        assertTrue(live.live)
        assertNull(live.error)
        assertTrue(live.candles.isNotEmpty())
        assertEquals(now, live.lastSuccessAt)
        assertTrue(live.candles.all { it.openTime in start..now })
        val stored = db.candleDao().count("1h")
        assertEquals(live.candles.size, stored)

        online = false
        clockRef[0] = now + 60_000L
        val cached = repo.loadHistory(Timeframe.H1, start, now, maxCandles = 3000)
        assertFalse(cached.live)
        assertNotNull(cached.error)
        assertEquals(live.candles.size, cached.candles.size)
        assertEquals(live.lastSuccessAt, cached.lastSuccessAt)
        assertEquals(live.source, cached.source)
        assertEquals(live.candles.first().openTime, cached.candles.first().openTime)
    }

    @Test
    fun clearMarketCacheRemovesCandlesAndTimestampsButKeepsPaperPortfolio() = runBlocking {
        val repo = MarketRepository(MarketApi(liveFetcher(), { now }), db) { now }
        repo.loadSnapshot(Timeframe.H1)
        assertTrue(repo.totalCachedCandles() > 0)

        val paper = PaperRepository(db) { now }
        paper.buy(price = 29_000.0, quoteAmount = 500.0)
        assertEquals(1, paper.tradesSnapshot().size)

        repo.clearMarketCache()
        assertEquals(0, repo.totalCachedCandles())
        assertNull(db.metaDao().get("ticker"))
        assertNull(db.sentimentDao().latest())
        assertTrue(repo.dataStatus().isEmpty())
        // Paper portfolio is untouched.
        assertEquals(1, paper.tradesSnapshot().size)
        assertTrue(paper.observePortfolio().first()!!.btc > 0.0)
    }

    // ---------- AlertManager ----------

    private class FakeNotifier : AlertNotifier {
        val events = ArrayList<AlertEvent>()
        override fun ensureChannel() {}
        override fun notify(event: AlertEvent) { events += event }
    }

    @Test
    fun alertManagerCreatesDefaultsClampsThresholdsAndStoresBaseline() = runBlocking {
        val notifier = FakeNotifier()
        val repo = MarketRepository(MarketApi(liveFetcher(), { now }), db) { now }
        val manager = AlertManager(db, repo, notifier) { now }
        val defaults = manager.settings()
        assertEquals(AlertType.entries.size, defaults.size)
        assertTrue(defaults.first { it.type == AlertType.PRICE_CHANGE }.enabled)
        assertFalse(defaults.first { it.type == AlertType.EMA_CROSS }.enabled)

        manager.updateSetting(AlertType.RSI, enabled = true, threshold = 999.0)
        assertEquals(90.0, manager.settings().first { it.type == AlertType.RSI }.threshold, 0.0)
        manager.updateSetting(AlertType.RSI, enabled = false, threshold = 10.0)
        val updated = manager.settings().first { it.type == AlertType.RSI }
        assertEquals(55.0, updated.threshold, 0.0)
        assertFalse(updated.enabled)

        // First check only stores the baseline state; no alerts are fired.
        val first = manager.runCheck()
        assertNull(first.error)
        assertNotNull(first.state)
        assertTrue(first.events.isEmpty())
        assertTrue(notifier.events.isEmpty())
        val saved = db.metaDao().get("alert_state")!!.payload
        assertTrue(saved.contains("BULLISH"))

        // Immediate second check with identical data: no crossing, no alerts.
        val second = manager.runCheck()
        assertTrue(second.events.isEmpty())
        assertTrue(manager.observeEvents(10).first().isEmpty())
    }

    @Test
    fun alertManagerFailsGracefullyWhenDataUnavailable() = runBlocking {
        val notifier = FakeNotifier()
        val repo = MarketRepository(MarketApi(failingFetcher, { now }), db) { now }
        val manager = AlertManager(db, repo, notifier) { now }
        val outcome = manager.runCheck()
        assertNotNull(outcome.error)
        assertNull(outcome.state)
        assertTrue(outcome.events.isEmpty())
        assertNull(db.metaDao().get("alert_state"))
    }

    @Test
    fun paperDefaultConstantsMatchSpec() {
        assertEquals(10_000.0, PaperTrading.DEFAULT_STARTING_BALANCE, 0.0)
        assertEquals(0.001, PaperTrading.DEFAULT_FEE_RATE, 0.0)
    }
}
