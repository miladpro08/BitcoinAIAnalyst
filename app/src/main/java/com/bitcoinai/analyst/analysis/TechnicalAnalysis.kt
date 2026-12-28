package com.bitcoinai.analyst.analysis

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import kotlin.math.abs
import kotlin.math.max

enum class TrendDirection(val label: String) {
    STRONG_UP("Strong uptrend"),
    UP("Uptrend"),
    SIDEWAYS("Sideways"),
    DOWN("Downtrend"),
    STRONG_DOWN("Strong downtrend");

    val biasValue: Int
        get() = when (this) {
            STRONG_UP -> 2; UP -> 1; SIDEWAYS -> 0; DOWN -> -1; STRONG_DOWN -> -2
        }
}

enum class LevelKind { SUPPORT, RESISTANCE }

data class PriceLevel(val price: Double, val kind: LevelKind, val touches: Int)

enum class VolatilityRegime(val label: String) {
    LOW("Low volatility"), NORMAL("Normal volatility"), HIGH("High volatility"), EXTREME("Extreme volatility")
}

data class TrendInfo(val direction: TrendDirection, val score: Int, val strength: Int, val reasons: List<String>)

/** Full technical picture for one timeframe. Undefined indicators are [Double.NaN]. */
data class TechnicalSnapshot(
    val timeframe: Timeframe,
    val candleCount: Int,
    val close: Double,
    val rsi: Double,
    val ema9: Double,
    val ema20: Double,
    val ema50: Double,
    val ema100: Double,
    val ema200: Double,
    val sma20: Double,
    val sma50: Double,
    val macd: Double,
    val macdSignal: Double,
    val macdHistogram: Double,
    val bbUpper: Double,
    val bbMiddle: Double,
    val bbLower: Double,
    val bandwidthPct: Double,
    val atr: Double,
    val atrPct: Double,
    val adx: Double,
    val plusDi: Double,
    val minusDi: Double,
    val stochRsiK: Double,
    val stochRsiD: Double,
    val volume: Double,
    val volumeSma20: Double,
    val volumeRatio: Double,
    val trend: TrendInfo,
    val volatilityRegime: VolatilityRegime,
    val realizedVolPct: Double,
    val supports: List<PriceLevel>,
    val resistances: List<PriceLevel>,
    // Series for chart rendering (same length as candles, NaN where undefined)
    val rsiSeries: DoubleArray,
    val macdSeries: DoubleArray,
    val macdSignalSeries: DoubleArray,
    val macdHistSeries: DoubleArray,
    val ema20Series: DoubleArray,
    val ema50Series: DoubleArray,
    val bbUpperSeries: DoubleArray,
    val bbLowerSeries: DoubleArray,
)

object TechnicalAnalysis {

    const val MIN_CANDLES = 30

    enum class Interval(val label: String, val periodsPerYear: Double) {
        MINUTE("per minute", 525_600.0),
        FIVE_MIN("per 5 minutes", 105_120.0),
        FIFTEEN_MIN("per 15 minutes", 35_040.0),
        HOUR("per hour", 8_760.0),
        FOUR_HOUR("per 4 hours", 2_190.0),
        DAY("per day", 365.0)
    }

    fun intervalFor(tf: Timeframe): Interval = when (tf) {
        Timeframe.M1 -> Interval.MINUTE
        Timeframe.M5 -> Interval.FIVE_MIN
        Timeframe.M15 -> Interval.FIFTEEN_MIN
        Timeframe.H1 -> Interval.HOUR
        Timeframe.H4 -> Interval.FOUR_HOUR
        Timeframe.D1 -> Interval.DAY
    }

    /** Returns null when fewer than [MIN_CANDLES] valid candles are available. */
    fun snapshot(timeframe: Timeframe, rawCandles: List<Candle>): TechnicalSnapshot? {
        val candles = rawCandles.filter { it.isValid() }.sortedBy { it.openTime }.distinctBy { it.openTime }
        if (candles.size < MIN_CANDLES) return null

        val closes = DoubleArray(candles.size) { candles[it].close }
        val highs = DoubleArray(candles.size) { candles[it].high }
        val lows = DoubleArray(candles.size) { candles[it].low }
        val volumes = DoubleArray(candles.size) { candles[it].volume }

        val ema9 = Indicators.ema(closes, 9)
        val ema20 = Indicators.ema(closes, 20)
        val ema50 = Indicators.ema(closes, 50)
        val ema100 = Indicators.ema(closes, 100)
        val ema200 = Indicators.ema(closes, 200)
        val sma20 = Indicators.sma(closes, 20)
        val sma50 = Indicators.sma(closes, 50)
        val rsi = Indicators.rsi(closes, 14)
        val macd = Indicators.macd(closes)
        val bb = Indicators.bollinger(closes, 20, 2.0)
        val atr = Indicators.atr(highs, lows, closes, 14)
        val adx = Indicators.adx(highs, lows, closes, 14)
        val stoch = Indicators.stochasticRsi(closes)
        val volumeSma = Indicators.sma(volumes, 20)

        val last = candles.lastIndex
        val close = closes[last]
        fun v(series: DoubleArray) = series[last]

        val atrV = v(atr)
        val atrPct = if (atrV.isFinite() && close > 0) atrV / close * 100.0 else Double.NaN
        val middle = v(bb.middle)
        val bandwidth = if (middle.isFinite() && middle > 0 && v(bb.upper).isFinite()) {
            (v(bb.upper) - v(bb.lower)) / middle * 100.0
        } else Double.NaN

        val trend = detectTrend(closes, ema20, ema50, ema200, adx.adx, last)
        val regime = classifyVolatility(atr, last, atrPct)
        val realizedVol = Indicators.realizedVolatility(closes, 30, intervalFor(timeframe).periodsPerYear)

        val levels = pivotLevels(candles, lookback = 120, window = 3)
        val supports = levels.filter { it.kind == LevelKind.SUPPORT && it.price < close }
            .sortedByDescending { it.price }.take(3)
        val resistances = levels.filter { it.kind == LevelKind.RESISTANCE && it.price > close }
            .sortedBy { it.price }.take(3)

        val vol = volumes[last]
        val volSma = v(volumeSma)
        val volumeRatio = if (volSma.isFinite() && volSma > 0) vol / volSma else Double.NaN

        return TechnicalSnapshot(
            timeframe = timeframe,
            candleCount = candles.size,
            close = close,
            rsi = v(rsi),
            ema9 = v(ema9),
            ema20 = v(ema20),
            ema50 = v(ema50),
            ema100 = v(ema100),
            ema200 = v(ema200),
            sma20 = v(sma20),
            sma50 = v(sma50),
            macd = v(macd.macd),
            macdSignal = v(macd.signal),
            macdHistogram = v(macd.histogram),
            bbUpper = v(bb.upper),
            bbMiddle = middle,
            bbLower = v(bb.lower),
            bandwidthPct = bandwidth,
            atr = atrV,
            atrPct = atrPct,
            adx = v(adx.adx),
            plusDi = v(adx.plusDi),
            minusDi = v(adx.minusDi),
            stochRsiK = v(stoch.k),
            stochRsiD = v(stoch.d),
            volume = vol,
            volumeSma20 = volSma,
            volumeRatio = volumeRatio,
            trend = trend,
            volatilityRegime = regime,
            realizedVolPct = realizedVol,
            supports = supports,
            resistances = resistances,
            rsiSeries = rsi,
            macdSeries = macd.macd,
            macdSignalSeries = macd.signal,
            macdHistSeries = macd.histogram,
            ema20Series = ema20,
            ema50Series = ema50,
            bbUpperSeries = bb.upper,
            bbLowerSeries = bb.lower,
        )
    }

    /** EMA alignment + EMA50 slope + ADX. Returns a trend with an explicit score in -4..4. */
    fun detectTrend(
        closes: DoubleArray,
        ema20: DoubleArray,
        ema50: DoubleArray,
        ema200: DoubleArray,
        adx: DoubleArray,
        last: Int = closes.lastIndex,
    ): TrendInfo {
        if (last < 0 || last >= closes.size) return TrendInfo(TrendDirection.SIDEWAYS, 0, 0, listOf("No data"))
        val price = closes[last]
        var score = 0
        val reasons = mutableListOf<String>()
        val e20 = ema20[last]; val e50 = ema50[last]; val e200 = ema200.getOrElse(last) { Double.NaN }
        // Tolerance keeps flat/equal series neutral instead of counting them as bearish.
        val eps = 1e-9
        if (e20.isFinite()) {
            when {
                price > e20 * (1 + eps) -> { score++; reasons += "Price is above EMA 20." }
                price < e20 * (1 - eps) -> { score--; reasons += "Price is below EMA 20." }
            }
        }
        if (e20.isFinite() && e50.isFinite()) {
            when {
                e20 > e50 * (1 + eps) -> { score++; reasons += "EMA 20 is above EMA 50." }
                e20 < e50 * (1 - eps) -> { score--; reasons += "EMA 20 is below EMA 50." }
            }
        }
        if (e50.isFinite() && e200.isFinite()) {
            when {
                e50 > e200 * (1 + eps) -> { score++; reasons += "EMA 50 is above EMA 200 (long-term uptrend)." }
                e50 < e200 * (1 - eps) -> { score--; reasons += "EMA 50 is below EMA 200 (long-term downtrend)." }
            }
        }
        val slopeWindow = minOf(10, last + 1).coerceAtLeast(2)
        val slope = Indicators.slope(ema50.copyOfRange(0, last + 1), slopeWindow)
        if (slope.isFinite()) {
            val slopeTolerance = e50.let { if (it.isFinite() && it > 0) it * 1e-9 else 1e-12 }
            if (slope > slopeTolerance) { score++; reasons += "EMA 50 is rising." }
            else if (slope < -slopeTolerance) { score--; reasons += "EMA 50 is falling." }
        }
        val direction = when {
            score >= 3 -> TrendDirection.STRONG_UP
            score == 2 -> TrendDirection.UP
            score <= -3 -> TrendDirection.STRONG_DOWN
            score == -2 -> TrendDirection.DOWN
            else -> TrendDirection.SIDEWAYS
        }
        val adxValue = adx.getOrElse(last) { Double.NaN }
        var strength = abs(score) * 20
        if (adxValue.isFinite()) {
            strength = when {
                adxValue >= 40 -> max(strength, 80)
                adxValue >= 25 -> max(strength, 60)
                adxValue >= 15 -> max(strength, 35)
                else -> minOf(strength, 40)
            }
        }
        return TrendInfo(direction, score, strength.coerceIn(0, 100), reasons)
    }

    private fun classifyVolatility(atrSeries: DoubleArray, last: Int, atrPct: Double): VolatilityRegime {
        if (!atrPct.isFinite()) return VolatilityRegime.NORMAL
        val closesStart = max(0, last - 200)
        val recent = atrSeries.copyOfRange(closesStart, last + 1).filter { it.isFinite() }
        if (recent.size < 30) {
            return when {
                atrPct >= 4.0 -> VolatilityRegime.HIGH
                atrPct <= 0.6 -> VolatilityRegime.LOW
                else -> VolatilityRegime.NORMAL
            }
        }
        val atrNow = atrSeries[last]
        val ratios = DoubleArray(recent.size) { recent[it] / atrNow }
        // Compare current ATR to its own recent history using relative ATR percentages.
        val pct = Indicators.percentileRank(ratios, 1.0)
        return when {
            !pct.isFinite() -> VolatilityRegime.NORMAL
            pct >= 0.93 -> VolatilityRegime.EXTREME
            pct >= 0.70 -> VolatilityRegime.HIGH
            pct <= 0.25 -> VolatilityRegime.LOW
            else -> VolatilityRegime.NORMAL
        }
    }

    /**
     * Estimate support and resistance from confirmed swing pivots.
     * Pivots need [window] bars on both sides, so the most recent bars do not create repainting levels.
     */
    fun pivotLevels(
        candles: List<Candle>,
        lookback: Int = 120,
        window: Int = 3,
        tolerancePct: Double = 0.0075,
    ): List<PriceLevel> {
        if (candles.size < window * 2 + 3) return emptyList()
        val start = max(window, candles.size - lookback)
        val end = candles.size - window - 1
        val rawHighs = ArrayList<Double>()
        val rawLows = ArrayList<Double>()
        for (i in start..end) {
            var isHigh = true
            var isLow = true
            for (j in i - window..i + window) {
                if (j == i) continue
                if (candles[j].high > candles[i].high) isHigh = false
                if (candles[j].low < candles[i].low) isLow = false
            }
            // Tie-break with the left side only, so a flat top does not produce duplicate pivots.
            var validHigh = isHigh
            for (j in i - window until i) if (candles[j].high >= candles[i].high) validHigh = false
            var validLow = isLow
            for (j in i - window until i) if (candles[j].low <= candles[i].low) validLow = false
            if (validHigh) rawHighs += candles[i].high
            if (validLow) rawLows += candles[i].low
        }
        val levels = ArrayList<PriceLevel>()
        levels += cluster(rawHighs, tolerancePct, LevelKind.RESISTANCE)
        levels += cluster(rawLows, tolerancePct, LevelKind.SUPPORT)
        return levels.sortedByDescending { it.touches }
    }

    private fun cluster(prices: List<Double>, tolerancePct: Double, kind: LevelKind): List<PriceLevel> {
        if (prices.isEmpty()) return emptyList()
        val sorted = prices.sorted()
        val out = ArrayList<PriceLevel>()
        var sum = 0.0
        var count = 0
        var anchor = Double.NaN
        fun flush() {
            if (count > 0) out += PriceLevel(sum / count, kind, count)
            sum = 0.0; count = 0
        }
        for (p in sorted) {
            if (count == 0) { anchor = p; sum = p; count = 1; continue }
            val mean = sum / count
            if (abs(p - mean) / mean <= tolerancePct) {
                sum += p; count++
            } else {
                flush(); anchor = p; sum = p; count = 1
            }
        }
        flush()
        return out
    }
}
