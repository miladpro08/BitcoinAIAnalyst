package com.bitcoinai.analyst

import com.bitcoinai.analyst.analysis.Indicators
import com.bitcoinai.analyst.analysis.LevelKind
import com.bitcoinai.analyst.analysis.TechnicalAnalysis
import com.bitcoinai.analyst.analysis.TrendDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorsTest {

    private fun assertClose(expected: Double, actual: Double, tol: Double = 1e-6) {
        assertEquals("expected $expected but was $actual", expected, actual, tol)
    }

    @Test fun smaBasicsAndWarmup() {
        val out = Indicators.sma(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0), 3)
        assertTrue(out[0].isNaN())
        assertTrue(out[1].isNaN())
        assertClose(2.0, out[2])
        assertClose(3.0, out[3])
        assertClose(4.0, out[4])
    }

    @Test fun smaInsufficientDataReturnsNaN() {
        val out = Indicators.sma(doubleArrayOf(1.0, 2.0), 5)
        assertTrue(out.all { it.isNaN() })
        assertTrue(Indicators.sma(DoubleArray(0), 5).isEmpty())
        assertTrue(Indicators.sma(doubleArrayOf(1.0, 2.0, 3.0), 0).all { it.isNaN() })
    }

    @Test fun smaWithInvalidValueSkipsWindow() {
        val out = Indicators.sma(doubleArrayOf(1.0, Double.NaN, 3.0, 4.0), 2)
        assertTrue(out[1].isNaN())
        assertTrue(out[2].isNaN())
        assertClose(3.5, out[3])
    }

    @Test fun emaBasics() {
        val out = Indicators.ema(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0), 3)
        assertTrue(out[1].isNaN())
        assertClose(2.0, out[2]) // seed = SMA(1,2,3)
        assertClose(3.0, out[3]) // 4 * 0.5 + 2 * 0.5
        assertClose(4.0, out[4])
    }

    @Test fun emaPeriodOneReturnsInput() {
        val values = doubleArrayOf(3.0, 1.0, 4.0, 1.5)
        val out = Indicators.ema(values, 1)
        for (i in values.indices) assertClose(values[i], out[i])
    }

    @Test fun emaInsufficientDataReturnsNaN() {
        val out = Indicators.ema(doubleArrayOf(1.0, 2.0), 5)
        assertTrue(out.all { it.isNaN() })
    }

    @Test fun rsiAllGainsIs100() {
        val closes = DoubleArray(20) { 1.0 + it }
        val rsi = Indicators.rsi(closes, 14)
        assertTrue(rsi[13].isNaN())
        assertClose(100.0, rsi[14])
        assertClose(100.0, rsi[19])
    }

    @Test fun rsiAllLossesIs0() {
        val closes = DoubleArray(20) { 100.0 - it }
        val rsi = Indicators.rsi(closes, 14)
        assertClose(0.0, rsi[14])
    }

    @Test fun rsiFlatSeriesIs50() {
        val rsi = Indicators.rsi(DoubleArray(30) { 42.0 }, 14)
        assertClose(50.0, rsi[14])
        assertClose(50.0, rsi[29])
    }

    @Test fun rsiWilderSmoothingExactExample() {
        // period 2: closes 1,2,3,2,3 -> RSI values 100, 50, 75
        val rsi = Indicators.rsi(doubleArrayOf(1.0, 2.0, 3.0, 2.0, 3.0), 2)
        assertClose(100.0, rsi[2])
        assertClose(50.0, rsi[3])
        assertClose(75.0, rsi[4])
    }

    @Test fun rsiInsufficientDataReturnsNaN() {
        val rsi = Indicators.rsi(DoubleArray(10) { it.toDouble() + 1.0 }, 14)
        assertTrue(rsi.all { it.isNaN() })
    }

    @Test fun macdOnRisingSeriesIsPositiveAndConsistent() {
        val closes = DoubleArray(100) { 100.0 + it * 2.0 }
        val macd = Indicators.macd(closes)
        assertTrue(macd.macd[24].isNaN())
        assertClose(macd.macd[40], macd.signal[40] + macd.histogram[40], 1e-9)
        assertTrue(macd.macd[99] > 0.0)
        assertTrue(macd.signal[99] > 0.0)
    }

    @Test fun macdInsufficientDataReturnsNaN() {
        val macd = Indicators.macd(DoubleArray(20) { it + 1.0 })
        assertTrue(macd.macd.all { it.isNaN() })
        assertTrue(macd.signal.all { it.isNaN() })
        assertTrue(macd.histogram.all { it.isNaN() })
    }

    @Test fun bollingerConstantSeriesCollapsesToMean() {
        val bb = Indicators.bollinger(DoubleArray(25) { 10.0 }, 20, 2.0)
        assertClose(10.0, bb.middle[19])
        assertClose(10.0, bb.upper[19])
        assertClose(10.0, bb.lower[19])
        assertTrue(bb.upper[18].isNaN())
    }

    @Test fun bollingerLinearSeriesUsesPopulationStdDev() {
        val closes = DoubleArray(20) { (it + 1).toDouble() } // 1..20, mean 10.5, sd sqrt(33.25)
        val bb = Indicators.bollinger(closes, 20, 2.0)
        val sd = kotlin.math.sqrt(33.25)
        assertClose(10.5, bb.middle[19])
        assertClose(10.5 + 2 * sd, bb.upper[19], 1e-9)
        assertClose(10.5 - 2 * sd, bb.lower[19], 1e-9)
    }

    @Test fun atrConstantRange() {
        val n = 20
        val highs = DoubleArray(n) { 12.0 }
        val lows = DoubleArray(n) { 10.0 }
        val closes = DoubleArray(n) { 11.0 }
        val atr = Indicators.atr(highs, lows, closes, 14)
        assertTrue(atr[12].isNaN())
        assertClose(2.0, atr[13])
        assertClose(2.0, atr[19])
    }

    @Test fun atrHandlesGaps() {
        val tr = Indicators.trueRange(
            doubleArrayOf(12.0, 15.0, 12.0),
            doubleArrayOf(10.0, 10.0, 10.0),
            doubleArrayOf(11.0, 14.0, 11.0),
        )
        assertClose(2.0, tr[0])
        assertClose(5.0, tr[1]) // gap up from close 11 to high 15
        assertClose(4.0, tr[2]) // previous close 14, low 10 -> 4
    }

    @Test fun atrInsufficientDataReturnsNaN() {
        val atr = Indicators.atr(DoubleArray(5) { 2.0 }, DoubleArray(5) { 1.0 }, DoubleArray(5) { 1.5 }, 14)
        assertTrue(atr.all { it.isNaN() })
    }

    @Test fun adxStrongUptrendIsHigh() {
        val n = 80
        val highs = DoubleArray(n) { 100.0 + it }
        val lows = DoubleArray(n) { 99.0 + it }
        val closes = DoubleArray(n) { 99.5 + it }
        val adx = Indicators.adx(highs, lows, closes, 14)
        assertTrue(adx.adx[26].isNaN())
        assertTrue(adx.adx[27].isFinite())
        // TR = 1.5, +DM = 1, -DM = 0 -> +DI = 66.67, -DI = 0, DX = 100, ADX = 100
        assertClose(100.0 / 1.5, adx.plusDi[40], 1e-6)
        assertClose(0.0, adx.minusDi[40], 1e-6)
        assertClose(100.0, adx.adx[40], 1e-6)
    }

    @Test fun adxFlatSeriesIsUndefinedOrZero() {
        val n = 60
        val flat = DoubleArray(n) { 10.0 }
        val adx = Indicators.adx(flat, flat, flat, 14)
        // Zero true range -> directional indicators and ADX cannot be computed.
        assertTrue(adx.adx.all { it.isNaN() })
        assertTrue(adx.plusDi.all { it.isNaN() })
    }

    @Test fun adxInsufficientDataReturnsNaN() {
        val n = 20
        val highs = DoubleArray(n) { 12.0 + it }
        val lows = DoubleArray(n) { 10.0 + it }
        val closes = DoubleArray(n) { 11.0 + it }
        val adx = Indicators.adx(highs, lows, closes, 14)
        assertTrue(adx.adx.all { it.isNaN() })
    }

    @Test fun stochasticRsiOnFlatRsiIs50() {
        val closes = DoubleArray(60) { 100.0 + it }
        val stoch = Indicators.stochasticRsi(closes)
        assertTrue(stoch.k[19].isNaN())
        val k = Indicators.lastValid(stoch.k)
        val d = Indicators.lastValid(stoch.d)
        assertNotNull(k)
        assertNotNull(d)
        assertClose(50.0, k!!, 1e-6)
        assertClose(50.0, d!!, 1e-6)
    }

    @Test fun stochasticRsiBoundedAndDefinedForOscillatingSeries() {
        val closes = DoubleArray(120) { 100.0 + 10.0 * kotlin.math.sin(it / 3.0) }
        val stoch = Indicators.stochasticRsi(closes)
        val k = Indicators.lastValid(stoch.k)
        val d = Indicators.lastValid(stoch.d)
        assertNotNull(k)
        assertNotNull(d)
        assertTrue(k!! in 0.0..100.0)
        assertTrue(d!! in 0.0..100.0)
    }

    @Test fun stochasticRsiInsufficientDataReturnsNaN() {
        val stoch = Indicators.stochasticRsi(DoubleArray(20) { it + 1.0 })
        assertTrue(stoch.k.all { it.isNaN() })
        assertTrue(stoch.d.all { it.isNaN() })
    }

    @Test fun realizedVolatilityAndSlope() {
        val flat = DoubleArray(40) { 100.0 }
        assertClose(0.0, Indicators.realizedVolatility(flat, 30, 8760.0), 1e-9)
        assertClose(0.0, Indicators.slope(flat, 10), 1e-9)
        val rising = DoubleArray(40) { 100.0 + 2.0 * it }
        assertClose(2.0, Indicators.slope(rising, 10), 1e-9)
        assertTrue(Indicators.realizedVolatility(rising, 30, 8760.0) > 0.0)
        assertTrue(Indicators.realizedVolatility(DoubleArray(5) { 100.0 + it }, 30, 8760.0).isNaN())
        assertTrue(Indicators.slope(DoubleArray(5) { 1.0 }, 10).isNaN())
    }

    @Test fun percentileRankIgnoresNaN() {
        val values = doubleArrayOf(1.0, 2.0, Double.NaN, 3.0, 4.0)
        assertClose(0.5, Indicators.percentileRank(values, 2.0))
        assertClose(1.0, Indicators.percentileRank(values, 100.0))
        assertTrue(Indicators.percentileRank(doubleArrayOf(Double.NaN), 1.0).isNaN())
    }

    @Test fun lastValidSkipsTrailingNaNs() {
        assertClose(2.0, Indicators.lastValid(doubleArrayOf(1.0, 2.0, Double.NaN))!!)
        assertNull(Indicators.lastValid(doubleArrayOf(Double.NaN)))
    }

    @Test fun pivotLevelsDetectSwingHighAndLow() {
        // Base around 100 with a clear peak at index 40 (130) and trough at index 70 (80).
        val closes = (0 until 120).map { i ->
            when {
                i in 30..39 -> 100.0 + (i - 29) * 3.0
                i in 40..49 -> 130.0 - (i - 39) * 3.0
                i in 50..59 -> 100.0
                i in 60..69 -> 100.0 - (i - 59) * 2.0
                i in 70..79 -> 80.0 + (i - 69) * 2.0
                else -> 100.0
            }
        }
        val candles = TestData.candles(closes)
        val levels = TechnicalAnalysis.pivotLevels(candles, lookback = 120, window = 3)
        assertTrue(levels.any { it.kind == LevelKind.RESISTANCE && kotlin.math.abs(it.price - 130.0) < 2.0 })
        assertTrue(levels.any { it.kind == LevelKind.SUPPORT && kotlin.math.abs(it.price - 80.0) < 2.0 })
        // the peak must not be flagged as support or the trough as resistance
        assertFalse(levels.any { it.kind == LevelKind.SUPPORT && it.price > 120.0 })
        assertFalse(levels.any { it.kind == LevelKind.RESISTANCE && it.price < 90.0 })
    }

    @Test fun pivotLevelsNeedEnoughCandles() {
        assertTrue(TechnicalAnalysis.pivotLevels(TestData.flatCandles(5)).isEmpty())
    }

    @Test fun trendDetectionDirection() {
        val up = TestData.upTrendCandles(260)
        val upSnap = TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, up)!!
        assertTrue(upSnap.trend.direction == TrendDirection.UP || upSnap.trend.direction == TrendDirection.STRONG_UP)
        assertTrue(upSnap.trend.score > 0)

        val down = TestData.downTrendCandles(260)
        val downSnap = TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, down)!!
        assertTrue(downSnap.trend.direction == TrendDirection.DOWN || downSnap.trend.direction == TrendDirection.STRONG_DOWN)
        assertTrue(downSnap.trend.score < 0)

        val flat = TestData.flatCandles(260)
        val flatSnap = TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, flat)!!
        assertEquals(TrendDirection.SIDEWAYS, flatSnap.trend.direction)
        assertEquals(0, flatSnap.trend.score)
    }

    @Test fun snapshotNeedsMinimumCandlesAndComputesAllFields() {
        assertNull(TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, TestData.candles(TestData.linear(29))))
        val snap = TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, TestData.upTrendCandles(260))!!
        assertTrue(snap.rsi.isFinite() && snap.rsi in 0.0..100.0)
        assertTrue(snap.ema20.isFinite() && snap.ema50.isFinite() && snap.ema200.isFinite())
        assertTrue(snap.macd.isFinite() && snap.macdSignal.isFinite() && snap.macdHistogram.isFinite())
        assertTrue(snap.bbUpper.isFinite() && snap.bbLower.isFinite() && snap.atr.isFinite())
        assertTrue(snap.adx.isFinite() && snap.stochRsiK.isFinite())
        assertTrue(snap.volumeRatio.isFinite() && snap.volumeRatio > 0.0)
        assertTrue(snap.atrPct.isFinite() && snap.atrPct > 0.0)
        assertEquals(260, snap.rsiSeries.size)
        assertEquals(260, snap.macdSeries.size)
        // support levels are below price and resistance above price
        snap.supports.forEach { assertTrue(it.price < snap.close) }
        snap.resistances.forEach { assertTrue(it.price > snap.close) }
    }

    @Test fun snapshotIgnoresInvalidCandles() {
        val good = TestData.upTrendCandles(80)
        val bad = good.toMutableList()
        bad.add(20, good[10].copy(high = 1.0, low = 999.0)) // invalid high/low
        val snap = TechnicalAnalysis.snapshot(com.bitcoinai.analyst.core.Timeframe.H1, bad)!!
        assertEquals(80, snap.candleCount)
    }
}
