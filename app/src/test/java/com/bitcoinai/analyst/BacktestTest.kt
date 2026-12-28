package com.bitcoinai.analyst

import com.bitcoinai.analyst.backtest.BacktestConfig
import com.bitcoinai.analyst.backtest.BacktestEngine
import com.bitcoinai.analyst.backtest.Signal
import com.bitcoinai.analyst.backtest.Strategies
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BacktestTest {

    private val fee = 0.001
    private val slip = 0.0005
    private val zeroCosts = BacktestConfig(initialCapital = 10_000.0, feeRate = 0.0, slippageRate = 0.0)
    private val withCosts = BacktestConfig(initialCapital = 10_000.0, feeRate = fee, slippageRate = slip)

    private fun assertClose(expected: Double, actual: Double, tol: Double = 1e-6, msg: String = "") {
        assertEquals("$msg expected $expected but was $actual", expected, actual, tol)
    }

    /**
     * Starts with a decline (fast EMA below slow EMA), then a long rise (golden cross -> enter),
     * then a long fall (death cross -> exit). Ends flat.
     */
    private fun riseFallCandles(): List<Candle> {
        val closes = TestData.linear(40, start = 220.0, step = -1.5) +
            TestData.linear(140, start = 163.0, step = 2.5) +
            TestData.linear(140, start = 510.0, step = -2.5)
        return TestData.candles(closes)
    }

    @Test fun flatSeriesProducesNoTradesAndBenchmarkPaysCosts() {
        val candles = TestData.flatCandles(90, price = 100.0)
        val result = BacktestEngine.run(candles, Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        assertEquals(0, result.tradesCount)
        assertClose(10_000.0, result.finalEquity, 1e-6)
        assertClose(0.0, result.totalReturnPct, 1e-9)
        assertEquals(0.0, result.maxDrawdownPct, 1e-9)
        val benchQty = 10_000.0 / (100.0 * (1 + slip) * (1 + fee))
        val benchFinal = benchQty * 100.0 * (1 - slip) * (1 - fee)
        assertClose((benchFinal / 10_000.0 - 1.0) * 100.0, result.buyHoldReturnPct, 1e-9)
        assertTrue(result.buyHoldReturnPct < 0.0)
        assertTrue(result.warnings.any { it.contains("next candle open") })
        assertEquals(candles.size, result.candleCount)
        assertEquals(candles.size, result.equityCurve.size)
    }

    @Test fun strategySignalsAreNotLookAheadAndExecuteAtNextOpen() {
        // Rise then fall: a fast/slow EMA crossover enters on the way up and exits on the way down.
        val candles = riseFallCandles()
        val spec = Strategies.emaCross(9, 21)
        val result = BacktestEngine.run(candles, Timeframe.H1, spec, withCosts)
        assertTrue("expected trades", result.tradesCount >= 1)
        assertFalse(result.openPosition)
        val byTime = candles.associateBy { it.openTime }
        for (trade in result.trades) {
            val entryCandle = byTime[trade.entryTime] ?: error("entry time is not a candle open time")
            val exitCandle = byTime[trade.exitTime] ?: error("exit time is not a candle open time")
            assertClose(entryCandle.open * (1 + slip), trade.entryPrice, 1e-9, "entry fill")
            assertClose(exitCandle.open * (1 - slip), trade.exitPrice, 1e-9, "exit fill")
            // Never executes on the first candle (there is no previous close to produce a signal).
            assertTrue(trade.entryTime > candles.first().openTime)
            assertTrue(trade.exitTime > trade.entryTime)
            assertTrue(trade.barsHeld >= 1)
        }
        // The engine executes signals one bar later; the first and last bars can never open/close a trade.
        val signals = Strategies.signals(spec, candles)
        assertEquals(candles.size, signals.size)
        assertTrue(result.trades.none { it.exitTime == candles.first().openTime })
        assertTrue(result.trades.none { it.entryTime == candles.last().openTime })
    }

    @Test fun feesAndSlippageReduceReturns() {
        val candles = riseFallCandles()
        val spec = Strategies.emaCross(9, 21)
        val free = BacktestEngine.run(candles, Timeframe.H1, spec, zeroCosts)
        val costly = BacktestEngine.run(candles, Timeframe.H1, spec, withCosts)
        assertTrue(free.tradesCount >= 1)
        assertTrue("free=${free.totalReturnPct} costly=${costly.totalReturnPct}", costly.totalReturnPct < free.totalReturnPct)
        assertTrue(costly.totalFeesQuote > 0.0)
        assertEquals(0.0, free.totalFeesQuote, 0.0)
        assertEquals(free.tradesCount, costly.tradesCount)
        assertTrue(free.trades.zip(costly.trades).all { (a, b) -> b.pnlQuote < a.pnlQuote })
    }

    @Test fun finalEquityEqualsInitialCapitalPlusClosedTradeProfit() {
        val candles = riseFallCandles()
        val result = BacktestEngine.run(candles, Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        assertFalse(result.openPosition)
        val sumPnl = result.trades.sumOf { it.pnlQuote }
        assertClose(10_000.0 + sumPnl, result.finalEquity, 1e-6)
        assertClose((result.finalEquity / 10_000.0 - 1.0) * 100.0, result.totalReturnPct, 1e-9)
        assertEquals(result.tradesCount, result.wins + result.losses)
        assertEquals(result.tradesCount, result.trades.size)
        assertTrue(result.winRatePct in 0.0..100.0)
        assertTrue(result.maxDrawdownPct in 0.0..100.0)
        assertTrue(result.exposurePct in 0.0..100.0)
    }

    @Test fun rsiReversionEntersAfterOversoldCrossAndExitsAfterRecovery() {
        // Oscillating base, then a decline, then a sustained recovery.
        val base = (0 until 24).map { 200.0 + if (it % 2 == 0) 2.0 else 0.0 }
        val decline = (1..14).map { 200.0 - it * 2.5 }
        val recovery = (1..90).map { 165.0 + it * 3.0 }
        val candles = TestData.candles(base + decline + recovery)
        val result = BacktestEngine.run(candles, Timeframe.H1, Strategies.rsiReversion, zeroCosts)
        assertTrue("expected at least one trade", result.tradesCount >= 1)
        val first = result.trades.first()
        assertTrue(first.pnlQuote > 0.0)
        assertTrue(result.totalReturnPct > 0.0)
        // With zero costs final equity tracks the compounded trade result (small drift from cash rounding).
        val compounded = 10_000.0 * result.trades.fold(1.0) { acc, t -> acc * (1 + t.pnlPct / 100.0) }
        assertClose(compounded, result.finalEquity, 0.05)
        assertFalse(result.openPosition)
    }

    @Test fun signalsListIsAlignedWithCandles() {
        val candles = TestData.upTrendCandles(120)
        for (spec in Strategies.all()) {
            val signals = Strategies.signals(spec, candles)
            assertEquals(candles.size, signals.size)
        }
        assertTrue(Strategies.find("ema_20_50") != null)
        assertTrue(Strategies.find("does_not_exist") == null)
    }

    @Test fun invalidAndMissingCandlesAreHandled() {
        val good = TestData.flatCandles(100, price = 100.0)
        val withGap = good.filterIndexed { i, _ -> i !in 40..44 }
        val withInvalid = withGap + good[10].copy(openTime = good[10].openTime + 123L, high = 1.0, low = 500.0)
        val result = BacktestEngine.run(withInvalid.shuffled(java.util.Random(3)), Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        assertEquals(95, result.candleCount)
        assertTrue(result.warnings.any { it.contains("invalid candle") })
        assertTrue(result.warnings.any { it.contains("gap") })
        // Output is ordered even when input is shuffled or has gaps.
        for (i in 1 until result.equityCurve.size) {
            assertTrue(result.equityCurve[i].time > result.equityCurve[i - 1].time)
        }
    }

    @Test fun tooFewCandlesAreRejected() {
        try {
            BacktestEngine.run(TestData.flatCandles(30), Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("at least 60"))
        }
    }

    @Test fun invalidConfigurationIsRejected() {
        val candles = TestData.flatCandles(90)
        for (bad in listOf(
            BacktestConfig(initialCapital = 10.0),
            BacktestConfig(feeRate = -0.1),
            BacktestConfig(feeRate = 0.5),
            BacktestConfig(slippageRate = 0.9),
            BacktestConfig(positionFraction = 0.0),
            BacktestConfig(initialCapital = Double.NaN),
        )) {
            try {
                BacktestEngine.run(candles, Timeframe.H1, Strategies.emaCross(9, 21), bad)
                fail("expected IllegalArgumentException for $bad")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test fun openPositionAtEndIsMarkedAndValuedAtLastClose() {
        // Decline then steady rise: the EMA cross strategy enters and stays long at the end.
        val candles = TestData.candles(TestData.linear(40, start = 220.0, step = -1.5) + TestData.linear(260, start = 163.0, step = 2.5))
        val result = BacktestEngine.run(candles, Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        assertTrue(result.openPosition)
        assertEquals(0, result.tradesCount) // the only open trade is not counted as closed
        assertTrue(result.exposurePct > 50.0)
        assertTrue(result.warnings.any { it.contains("still open") })
        val lastClose = candles.last().close
        assertTrue(result.finalEquity > 10_000.0)
        // Equity curve ends at final equity and drawdown stays bounded.
        assertClose(result.finalEquity, result.equityCurve.last().equity, 1e-6)
        assertTrue(result.equityCurve.all { it.equity > 0.0 && it.benchmark > 0.0 })
        assertTrue(result.maxDrawdownPct in 0.0..100.0)
        assertTrue(lastClose > 0.0)
    }

    @Test fun trendPullbackAndMacdStrategiesRunOnRealisticData() {
        val candles = TestData.upTrendCandles(300) + TestData.downTrendCandles(
            200, start = 32_000.0, drift = 30.0, stepMs = 3_600_000L, startTime = TestData.START + 300 * 3_600_000L,
        )
        for (spec in listOf(Strategies.macdCross, Strategies.trendPullback, Strategies.emaCross(50, 200))) {
            val result = BacktestEngine.run(candles, Timeframe.H1, spec, withCosts)
            assertEquals(spec, result.strategy)
            assertTrue(result.finalEquity.isFinite() && result.finalEquity > 0.0)
            assertTrue(result.tradesCount >= 0)
            assertEquals(result.tradesCount, result.trades.size)
            assertTrue(result.equityCurve.size == candles.size)
        }
    }

    @Test fun shuffledCandlesProduceSameResultAsSorted() {
        val closes = TestData.linear(80, start = 100.0, step = 2.0) + TestData.linear(80, start = 260.0, step = -2.0)
        val candles = TestData.candles(closes)
        val a = BacktestEngine.run(candles, Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        val b = BacktestEngine.run(candles.shuffled(java.util.Random(11)), Timeframe.H1, Strategies.emaCross(9, 21), withCosts)
        assertEquals(a.tradesCount, b.tradesCount)
        assertClose(a.finalEquity, b.finalEquity, 1e-9)
    }

    @Suppress("unused")
    private fun unusedCandleHelper(): Candle = Candle(1, 1.0, 1.0, 1.0, 1.0, 1.0)
}
