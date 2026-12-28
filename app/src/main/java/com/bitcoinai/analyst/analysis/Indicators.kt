package com.bitcoinai.analyst.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure technical-indicator library. Every function returns a series aligned to the input length,
 * where undefined positions (warm-up, insufficient data, invalid input) are [Double.NaN].
 * No Android dependencies: fully unit-testable on the JVM.
 */
object Indicators {

    data class Macd(val macd: DoubleArray, val signal: DoubleArray, val histogram: DoubleArray)
    data class Bollinger(val upper: DoubleArray, val middle: DoubleArray, val lower: DoubleArray)
    data class Adx(val adx: DoubleArray, val plusDi: DoubleArray, val minusDi: DoubleArray)
    data class StochRsi(val k: DoubleArray, val d: DoubleArray)

    private fun nanArray(n: Int) = DoubleArray(n) { Double.NaN }

    private fun allFinite(values: DoubleArray, from: Int, toExclusive: Int): Boolean {
        for (i in from until toExclusive) if (!values[i].isFinite()) return false
        return true
    }

    /** Simple moving average. */
    fun sma(values: DoubleArray, period: Int): DoubleArray {
        val out = nanArray(values.size)
        if (period < 1 || values.size < period) return out
        for (i in period - 1 until values.size) {
            if (!allFinite(values, i - period + 1, i + 1)) continue
            var sum = 0.0
            for (j in i - period + 1..i) sum += values[j]
            out[i] = sum / period
        }
        return out
    }

    /** Exponential moving average seeded with the SMA of the first [period] values. */
    fun ema(values: DoubleArray, period: Int): DoubleArray {
        val out = nanArray(values.size)
        if (period < 1 || values.size < period) return out
        if (!allFinite(values, 0, period)) return out
        val k = 2.0 / (period + 1)
        var current = 0.0
        for (i in 0 until period) current += values[i]
        current /= period
        out[period - 1] = current
        for (i in period until values.size) {
            val v = values[i]
            if (!v.isFinite()) { current = Double.NaN; continue }
            current = if (current.isFinite()) v * k + current * (1 - k) else Double.NaN
            out[i] = current
        }
        return out
    }

    /** Relative Strength Index using Wilder's smoothing. A flat series returns 50. */
    fun rsi(closes: DoubleArray, period: Int = 14): DoubleArray {
        val out = nanArray(closes.size)
        if (period < 1 || closes.size < period + 1) return out
        if (!allFinite(closes, 0, period + 1)) return out
        var gainSum = 0.0
        var lossSum = 0.0
        for (i in 1..period) {
            val change = closes[i] - closes[i - 1]
            if (change > 0) gainSum += change else lossSum += -change
        }
        var avgGain = gainSum / period
        var avgLoss = lossSum / period
        out[period] = rsiFromAverages(avgGain, avgLoss)
        for (i in period + 1 until closes.size) {
            val change = closes[i] - closes[i - 1]
            if (!change.isFinite()) continue
            val gain = if (change > 0) change else 0.0
            val loss = if (change < 0) -change else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
            out[i] = rsiFromAverages(avgGain, avgLoss)
        }
        return out
    }

    private fun rsiFromAverages(avgGain: Double, avgLoss: Double): Double = when {
        avgLoss == 0.0 && avgGain == 0.0 -> 50.0
        avgLoss == 0.0 -> 100.0
        avgGain == 0.0 -> 0.0
        else -> 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
    }

    /** MACD line, signal line and histogram. */
    fun macd(closes: DoubleArray, fast: Int = 12, slow: Int = 26, signalPeriod: Int = 9): Macd {
        val n = closes.size
        val macdLine = nanArray(n)
        val signal = nanArray(n)
        val hist = nanArray(n)
        if (fast < 1 || slow < 1 || fast >= slow || signalPeriod < 1 || n < slow + signalPeriod - 1) {
            return Macd(macdLine, signal, hist)
        }
        val fastEma = ema(closes, fast)
        val slowEma = ema(closes, slow)
        val first = slow - 1
        for (i in first until n) {
            if (fastEma[i].isFinite() && slowEma[i].isFinite()) macdLine[i] = fastEma[i] - slowEma[i]
        }
        if (!allFinite(macdLine, first, n)) return Macd(macdLine, signal, hist)
        val compact = DoubleArray(n - first) { macdLine[first + it] }
        val compactSignal = ema(compact, signalPeriod)
        for (i in compact.indices) {
            if (compactSignal[i].isFinite()) {
                signal[first + i] = compactSignal[i]
                hist[first + i] = compact[i] - compactSignal[i]
            }
        }
        return Macd(macdLine, signal, hist)
    }

    /** Bollinger Bands with population standard deviation. */
    fun bollinger(closes: DoubleArray, period: Int = 20, multiplier: Double = 2.0): Bollinger {
        val n = closes.size
        val middle = sma(closes, period)
        val upper = nanArray(n)
        val lower = nanArray(n)
        if (period < 2 || n < period) return Bollinger(upper, middle, lower)
        for (i in period - 1 until n) {
            val mean = middle[i]
            if (!mean.isFinite()) continue
            var variance = 0.0
            for (j in i - period + 1..i) {
                val d = closes[j] - mean
                variance += d * d
            }
            val sd = sqrt(variance / period)
            upper[i] = mean + multiplier * sd
            lower[i] = mean - multiplier * sd
        }
        return Bollinger(upper, middle, lower)
    }

    /** True Range series. The first bar uses high - low. */
    fun trueRange(highs: DoubleArray, lows: DoubleArray, closes: DoubleArray): DoubleArray {
        val n = minOf(highs.size, lows.size, closes.size)
        val out = DoubleArray(n) { Double.NaN }
        if (n == 0) return out
        for (i in 0 until n) {
            val h = highs[i]; val l = lows[i]; val c = closes[i]
            if (!h.isFinite() || !l.isFinite() || !c.isFinite() || h < l) continue
            out[i] = if (i == 0) h - l else max(h - l, max(abs(h - closes[i - 1]), abs(l - closes[i - 1])))
        }
        return out
    }

    /** Average True Range using Wilder's smoothing. */
    fun atr(highs: DoubleArray, lows: DoubleArray, closes: DoubleArray, period: Int = 14): DoubleArray {
        val tr = trueRange(highs, lows, closes)
        val out = nanArray(tr.size)
        if (period < 1 || tr.size < period) return out
        if (!allFinite(tr, 0, period)) return out
        var current = 0.0
        for (i in 0 until period) current += tr[i]
        current /= period
        out[period - 1] = current
        for (i in period until tr.size) {
            if (!tr[i].isFinite()) continue
            current = (current * (period - 1) + tr[i]) / period
            out[i] = current
        }
        return out
    }

    /**
     * Average Directional Index with +DI and -DI (Wilder).
     * Needs at least 2 * period bars for the first ADX value.
     */
    fun adx(highs: DoubleArray, lows: DoubleArray, closes: DoubleArray, period: Int = 14): Adx {
        val n = minOf(highs.size, lows.size, closes.size)
        val adxOut = nanArray(n)
        val plusDi = nanArray(n)
        val minusDi = nanArray(n)
        if (period < 1 || n < period * 2) return Adx(adxOut, plusDi, minusDi)

        val tr = trueRange(highs, lows, closes)
        val plusDm = DoubleArray(n) { Double.NaN }
        val minusDm = DoubleArray(n) { Double.NaN }
        plusDm[0] = 0.0
        minusDm[0] = 0.0
        for (i in 1 until n) {
            val upMove = highs[i] - highs[i - 1]
            val downMove = lows[i - 1] - lows[i]
            if (!upMove.isFinite() || !downMove.isFinite()) continue
            plusDm[i] = if (upMove > downMove && upMove > 0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0) downMove else 0.0
        }

        var trSum = 0.0
        var plusSum = 0.0
        var minusSum = 0.0
        for (i in 1..period) {
            if (!tr[i].isFinite() || !plusDm[i].isFinite() || !minusDm[i].isFinite()) {
                trSum = Double.NaN; break
            }
            trSum += tr[i]; plusSum += plusDm[i]; minusSum += minusDm[i]
        }
        if (!trSum.isFinite()) return Adx(adxOut, plusDi, minusDi)

        val dx = DoubleArray(n) { Double.NaN }
        fun record(i: Int, trS: Double, pS: Double, mS: Double) {
            if (trS <= 0.0) return
            val pdi = 100.0 * pS / trS
            val mdi = 100.0 * mS / trS
            plusDi[i] = pdi
            minusDi[i] = mdi
            val sum = pdi + mdi
            dx[i] = if (sum == 0.0) 0.0 else 100.0 * abs(pdi - mdi) / sum
        }
        record(period, trSum, plusSum, minusSum)
        for (i in period + 1 until n) {
            if (!tr[i].isFinite() || !plusDm[i].isFinite() || !minusDm[i].isFinite()) continue
            trSum = trSum - trSum / period + tr[i]
            plusSum = plusSum - plusSum / period + plusDm[i]
            minusSum = minusSum - minusSum / period + minusDm[i]
            record(i, trSum, plusSum, minusSum)
        }

        val firstAdx = 2 * period - 1
        if (firstAdx >= n || !allFinite(dx, period, firstAdx + 1)) return Adx(adxOut, plusDi, minusDi)
        var dxSum = 0.0
        for (i in period..firstAdx) dxSum += dx[i]
        var current = dxSum / period
        adxOut[firstAdx] = current
        for (i in firstAdx + 1 until n) {
            if (!dx[i].isFinite()) continue
            current = (current * (period - 1) + dx[i]) / period
            adxOut[i] = current
        }
        return Adx(adxOut, plusDi, minusDi)
    }

    /**
     * Stochastic RSI. The stochastic value is 50 when the RSI range is zero (flat market).
     * K is smoothed with SMA(kSmooth), D with SMA(dSmooth).
     */
    fun stochasticRsi(
        closes: DoubleArray,
        rsiPeriod: Int = 14,
        stochPeriod: Int = 14,
        kSmooth: Int = 3,
        dSmooth: Int = 3,
    ): StochRsi {
        val n = closes.size
        val kOut = nanArray(n)
        val dOut = nanArray(n)
        val r = rsi(closes, rsiPeriod)
        val raw = nanArray(n)
        val start = rsiPeriod + stochPeriod - 1
        if (n <= start || kSmooth < 1 || dSmooth < 1) return StochRsi(kOut, dOut)
        for (i in start until n) {
            if (!allFinite(r, i - stochPeriod + 1, i + 1)) continue
            var lo = Double.POSITIVE_INFINITY
            var hi = Double.NEGATIVE_INFINITY
            for (j in i - stochPeriod + 1..i) {
                lo = min(lo, r[j]); hi = max(hi, r[j])
            }
            raw[i] = if (hi - lo == 0.0) 50.0 else (r[i] - lo) / (hi - lo) * 100.0
        }
        val kCompactStart = start
        val rawCompact = raw.copyOfRange(kCompactStart, n)
        val kCompact = sma(rawCompact, kSmooth)
        for (i in kCompact.indices) if (kCompact[i].isFinite()) kOut[kCompactStart + i] = kCompact[i]
        val firstK = kCompact.indexOfFirst { it.isFinite() }
        if (firstK >= 0) {
            val dCompact = sma(kCompact.copyOfRange(firstK, kCompact.size), dSmooth)
            for (i in dCompact.indices) if (dCompact[i].isFinite()) dOut[kCompactStart + firstK + i] = dCompact[i]
        }
        return StochRsi(kOut, dOut)
    }

    /** Rolling standard deviation (population). */
    fun rollingStdDev(values: DoubleArray, period: Int): DoubleArray {
        val out = nanArray(values.size)
        if (period < 1 || values.size < period) return out
        for (i in period - 1 until values.size) {
            if (!allFinite(values, i - period + 1, i + 1)) continue
            var mean = 0.0
            for (j in i - period + 1..i) mean += values[j]
            mean /= period
            var v = 0.0
            for (j in i - period + 1..i) { val d = values[j] - mean; v += d * d }
            out[i] = sqrt(v / period)
        }
        return out
    }

    /** Annualised realised volatility from log returns over the last [period] bars. NaN if insufficient. */
    fun realizedVolatility(closes: DoubleArray, period: Int = 30, periodsPerYear: Double): Double {
        if (period < 2 || closes.size < period + 1) return Double.NaN
        val returns = DoubleArray(period)
        for (i in 0 until period) {
            val prev = closes[closes.size - period - 1 + i]
            val cur = closes[closes.size - period + i]
            if (prev <= 0.0 || cur <= 0.0 || !prev.isFinite() || !cur.isFinite()) return Double.NaN
            returns[i] = kotlin.math.ln(cur / prev)
        }
        var mean = 0.0
        for (r in returns) mean += r
        mean /= period
        var variance = 0.0
        for (r in returns) { val d = r - mean; variance += d * d }
        val sd = sqrt(variance / (period - 1))
        return sd * sqrt(periodsPerYear) * 100.0
    }

    /** Least-squares slope per bar over the last [period] values. NaN if insufficient. */
    fun slope(values: DoubleArray, period: Int): Double {
        if (period < 2 || values.size < period) return Double.NaN
        val start = values.size - period
        var sumX = 0.0; var sumY = 0.0; var sumXY = 0.0; var sumXX = 0.0
        for (k in 0 until period) {
            val y = values[start + k]
            if (!y.isFinite()) return Double.NaN
            sumX += k; sumY += y; sumXY += k * y; sumXX += k * k.toDouble()
        }
        val denom = period * sumXX - sumX * sumX
        if (denom == 0.0) return Double.NaN
        return (period * sumXY - sumX * sumY) / denom
    }

    /** Fraction of finite observations in [values] that are <= [value]. */
    fun percentileRank(values: DoubleArray, value: Double): Double {
        var count = 0; var below = 0
        for (v in values) {
            if (!v.isFinite()) continue
            count++
            if (v <= value) below++
        }
        return if (count == 0) Double.NaN else below.toDouble() / count
    }

    /** Last finite value in the series, or null. */
    fun lastValid(series: DoubleArray): Double? {
        for (i in series.indices.reversed()) if (series[i].isFinite()) return series[i]
        return null
    }
}
