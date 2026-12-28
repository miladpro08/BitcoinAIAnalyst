package com.bitcoinai.analyst

import com.bitcoinai.analyst.analysis.AnalysisInput
import com.bitcoinai.analyst.analysis.FactorCategory
import com.bitcoinai.analyst.analysis.HistoricalStats
import com.bitcoinai.analyst.analysis.HybridAnalyzer
import com.bitcoinai.analyst.analysis.MarketBias
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridAnalyzerTest {

    private val now = TestData.START + 100_000L * 3_600_000L // far after the synthetic candles

    private fun sentiment(value: Int) = Sentiment(value, if (value < 50) "Fear" else "Greed", TestData.START)

    @Test fun uptrendWithNeutralSentimentIsBullish() {
        val primary = TestData.upTrendCandles(300)
        val input = AnalysisInput(
            primaryTimeframe = Timeframe.H1,
            candlesByTimeframe = TestData.timeframeMap(Timeframe.H1, primary, "up"),
            sentiment = sentiment(50),
            now = primary.last().closeTime + 60_000L,
        )
        val result = HybridAnalyzer.analyze(input)
        assertNotNull(result)
        result!!
        assertTrue("score was ${result.score}", result.score >= 60)
        assertEquals(MarketBias.BULLISH, result.bias)
        assertTrue(result.confidence in 5..95)
        assertTrue(result.dataQuality in 0..100)
        assertTrue(result.factors.size >= 8)
        assertTrue(result.supporting.isNotEmpty())
        assertTrue(result.riskFactors.isNotEmpty())
        assertTrue(result.timeframes.isNotEmpty())
        assertTrue(result.explanation.contains("not a probability of profit", ignoreCase = true))
        assertTrue(result.explanation.contains("BULLISH", ignoreCase = true))
        assertTrue(result.method.contains("no machine learning", ignoreCase = true))
        assertFalse(result.method.contains("neural", ignoreCase = true))
    }

    @Test fun downtrendIsBearish() {
        val primary = TestData.downTrendCandles(300)
        val input = AnalysisInput(
            primaryTimeframe = Timeframe.H1,
            candlesByTimeframe = TestData.timeframeMap(Timeframe.H1, primary, "down"),
            sentiment = sentiment(50),
            now = primary.last().closeTime + 60_000L,
        )
        val result = HybridAnalyzer.analyze(input)!!
        assertTrue("score was ${result.score}", result.score <= 40)
        assertEquals(MarketBias.BEARISH, result.bias)
        assertTrue(result.contradicting.isNotEmpty())
    }

    @Test fun flatMarketIsNeutral() {
        val primary = TestData.flatCandles(300)
        val input = AnalysisInput(
            primaryTimeframe = Timeframe.H1,
            candlesByTimeframe = TestData.timeframeMap(Timeframe.H1, primary, "flat"),
            sentiment = sentiment(50),
            now = primary.last().closeTime + 60_000L,
        )
        val result = HybridAnalyzer.analyze(input)!!
        assertTrue("score was ${result.score}", result.score in 40..60)
        assertEquals(MarketBias.NEUTRAL, result.bias)
    }

    @Test fun extremeGreedPullsScoreDownVersusExtremeFear() {
        val primary = TestData.upTrendCandles(300)
        val base = TestData.timeframeMap(Timeframe.H1, primary, "up")
        val nowMs = primary.last().closeTime + 60_000L
        val fear = HybridAnalyzer.analyze(AnalysisInput(Timeframe.H1, base, sentiment(10), nowMs))!!
        val greed = HybridAnalyzer.analyze(AnalysisInput(Timeframe.H1, base, sentiment(90), nowMs))!!
        assertTrue("fear=${fear.score} greed=${greed.score}", fear.score > greed.score)
        val sentimentFactorGreed = greed.factors.first { it.category == FactorCategory.SENTIMENT }
        assertTrue(sentimentFactorGreed.stance < 0.0)
        val sentimentFactorFear = fear.factors.first { it.category == FactorCategory.SENTIMENT }
        assertTrue(sentimentFactorFear.stance > 0.0)
    }

    @Test fun missingDataLowersQualityAndListsDataNotes() {
        val primary = TestData.upTrendCandles(120) // < 200 candles, no EMA 200
        val input = AnalysisInput(
            primaryTimeframe = Timeframe.H1,
            candlesByTimeframe = mapOf(Timeframe.H1 to primary),
            sentiment = null,
            now = primary.last().closeTime + 60_000L,
        )
        val result = HybridAnalyzer.analyze(input)!!
        assertTrue(result.dataQuality < 70)
        assertTrue(result.riskFactors.any { it.contains("Data notes", ignoreCase = true) })
        assertTrue(result.riskFactors.any { it.contains("EMA 200", ignoreCase = true) })
        assertTrue(result.factors.any { it.category == FactorCategory.SENTIMENT && !it.available })
        assertTrue(result.factors.any { it.category == FactorCategory.MULTI_TIMEFRAME && !it.available })
        assertTrue(result.explanation.contains("unavailable", ignoreCase = true))
    }

    @Test fun staleCandlesReduceDataQuality() {
        val primary = TestData.upTrendCandles(300)
        val fresh = HybridAnalyzer.analyze(
            AnalysisInput(Timeframe.H1, TestData.timeframeMap(Timeframe.H1, primary, "up"), sentiment(50), primary.last().openTime + 3_600_000L)
        )!!
        val stale = HybridAnalyzer.analyze(
            AnalysisInput(Timeframe.H1, TestData.timeframeMap(Timeframe.H1, primary, "up"), sentiment(50), primary.last().openTime + 10 * 3_600_000L)
        )!!
        assertTrue("fresh=${fresh.dataQuality} stale=${stale.dataQuality}", stale.dataQuality < fresh.dataQuality)
        assertTrue(stale.riskFactors.any { it.contains("Data notes") })
    }

    @Test fun insufficientCandlesReturnNull() {
        val input = AnalysisInput(Timeframe.H1, mapOf(Timeframe.H1 to TestData.candles(TestData.linear(10))), null, now)
        assertNull(HybridAnalyzer.analyze(input))
        val empty = AnalysisInput(Timeframe.H1, emptyMap(), null, now)
        assertNull(HybridAnalyzer.analyze(empty))
    }

    @Test fun scoreIsBoundedAndFactorsHaveWeights() {
        val random = java.util.Random(7)
        val closes = (0 until 400).map { 30_000.0 + 5_000.0 * kotlin.math.sin(it / 9.0) + random.nextDouble() * 400.0 }
        val primary = TestData.candles(closes)
        for (i in 0..24) {
            val subset = primary.take(30 + i * 15)
            val result = HybridAnalyzer.analyze(
                AnalysisInput(Timeframe.H1, mapOf(Timeframe.H1 to subset), sentiment((i * 4).coerceAtMost(100)), subset.last().openTime + 1000L)
            )!!
            assertTrue(result.score in 0..100)
            assertTrue(result.confidence in 5..95)
            assertTrue(result.factors.all { it.weight > 0.0 && it.stance in -1.0..1.0 })
            // weighted sum reconstructs the score
            val available = result.factors.filter { it.available }
            val w = available.sumOf { it.weight }
            val s = available.sumOf { it.stance * it.weight }
            val expected = Math.round(50.0 + 50.0 * (s / w)).toInt().coerceIn(0, 100)
            assertEquals(expected, result.score)
        }
    }

    @Test fun historicalForwardStatsAreConsistent() {
        val candles = TestData.upTrendCandles(300)
        val currentRsi = com.bitcoinai.analyst.analysis.Indicators.rsi(DoubleArray(candles.size) { candles[it].close }, 14).last()
        assertTrue(currentRsi.isFinite())
        val stat = HistoricalStats.conditionalForward(candles, currentRsi, horizonBars = 10)
        assertTrue("no cases in zone ${HistoricalStats.rsiZone(currentRsi)}", stat.sampleSize > 0)
        assertTrue(stat.upRate in 0.0..1.0)
        assertTrue(stat.conditionLabel.contains("10 bars later"))
        // insufficient history -> zero sample
        val tiny = HistoricalStats.conditionalForward(candles.take(25), 60.0, 10)
        assertEquals(0, tiny.sampleSize)
        assertTrue(tiny.upRate.isNaN())
    }

    @Test fun rsiZoneLabels() {
        assertEquals("oversold (RSI < 30)", HistoricalStats.rsiZone(20.0))
        assertEquals("neutral (RSI 45-55)", HistoricalStats.rsiZone(50.0))
        assertEquals("overbought (RSI > 70)", HistoricalStats.rsiZone(75.0))
        assertEquals("unknown", HistoricalStats.rsiZone(Double.NaN))
    }

    @Test fun sampleStatsAreComputedFromCandles() {
        val candles = TestData.candles(listOf(100.0, 110.0, 105.0, 120.0))
        val stats = HistoricalStats.sampleStats(candles)!!
        assertEquals(4, stats.bars)
        // open of first candle = 100 (prev = first), last close = 120
        assertEquals(20.0, stats.periodReturnPct, 1e-9)
        assertTrue(stats.maxDrawdownPct > 0.0)
        assertTrue(stats.positiveBarRate in 0.0..1.0)
        assertNull(HistoricalStats.sampleStats(emptyList()))
    }
}
