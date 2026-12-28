package com.bitcoinai.analyst.analysis

import com.bitcoinai.analyst.core.Candle
import kotlin.math.sqrt

/**
 * Historical statistics computed only from past candles (no future data at evaluation time).
 */
object HistoricalStats {

    data class ForwardStat(
        val conditionLabel: String,
        val horizonBars: Int,
        val sampleSize: Int,
        val upRate: Double,
        val medianReturnPct: Double,
        val averageReturnPct: Double,
    )

    /** RSI zone labels used to condition historical forward returns. */
    fun rsiZone(rsi: Double): String = when {
        !rsi.isFinite() -> "unknown"
        rsi < 30.0 -> "oversold (RSI < 30)"
        rsi < 45.0 -> "weak (RSI 30-45)"
        rsi <= 55.0 -> "neutral (RSI 45-55)"
        rsi <= 70.0 -> "strong (RSI 55-70)"
        else -> "overbought (RSI > 70)"
    }

    /**
     * For every historical bar whose RSI(14) was in the same zone as [currentRsi],
     * measure the return over the following [horizonBars] bars.
     * Only cases whose full horizon lies inside the supplied history are counted.
     */
    fun conditionalForward(candles: List<Candle>, currentRsi: Double, horizonBars: Int = 10): ForwardStat {
        val clean = candles.filter { it.isValid() }.sortedBy { it.openTime }
        val zone = rsiZone(currentRsi)
        val label = "RSI $zone, $horizonBars bars later"
        val horizon = horizonBars.coerceAtLeast(1)
        if (clean.size < 20 + horizon + 1 || !currentRsi.isFinite()) {
            return ForwardStat(label, horizon, 0, Double.NaN, Double.NaN, Double.NaN)
        }
        val closes = DoubleArray(clean.size) { clean[it].close }
        val rsi = Indicators.rsi(closes, 14)
        val returns = ArrayList<Double>()
        for (i in 14 until clean.size - horizon) {
            if (!rsi[i].isFinite()) continue
            if (rsiZone(rsi[i]) != zone) continue
            val entry = closes[i]
            val exit = closes[i + horizon]
            if (entry <= 0.0 || exit <= 0.0) continue
            returns += (exit / entry - 1.0) * 100.0
        }
        if (returns.isEmpty()) return ForwardStat(label, horizon, 0, Double.NaN, Double.NaN, Double.NaN)
        val ups = returns.count { it > 0.0 }
        val sorted = returns.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        val avg = returns.average()
        return ForwardStat(label, horizon, returns.size, ups.toDouble() / returns.size, median, avg)
    }

    data class SampleStats(
        val bars: Int,
        val periodReturnPct: Double,
        val maxDrawdownPct: Double,
        val annualizedVolatilityPct: Double,
        val positiveBarRate: Double,
        val largestGainPct: Double,
        val largestLossPct: Double,
    )

    /** Summary statistics of a candle sample. */
    fun sampleStats(candles: List<Candle>): SampleStats? {
        val clean = candles.filter { it.isValid() }.sortedBy { it.openTime }
        if (clean.size < 2) return null
        val first = clean.first().open
        val last = clean.last().close
        if (first <= 0.0) return null
        var peak = clean.first().high
        var maxDd = 0.0
        for (c in clean) {
            if (c.high > peak) peak = c.high
            if (peak > 0) {
                val dd = (peak - c.low) / peak * 100.0
                if (dd > maxDd) maxDd = dd
            }
        }
        val barReturns = ArrayList<Double>()
        for (i in 1 until clean.size) {
            val prev = clean[i - 1].close
            if (prev > 0) barReturns += clean[i].close / prev - 1.0
        }
        val mean = barReturns.average()
        val variance = barReturns.sumOf { (it - mean) * (it - mean) } / (barReturns.size - 1).coerceAtLeast(1)
        return SampleStats(
            bars = clean.size,
            periodReturnPct = (last / first - 1.0) * 100.0,
            maxDrawdownPct = maxDd,
            annualizedVolatilityPct = sqrt(variance),
            positiveBarRate = barReturns.count { it > 0 }.toDouble() / barReturns.size,
            largestGainPct = barReturns.maxOrNull()?.times(100.0) ?: 0.0,
            largestLossPct = barReturns.minOrNull()?.times(100.0) ?: 0.0,
        )
    }
}
