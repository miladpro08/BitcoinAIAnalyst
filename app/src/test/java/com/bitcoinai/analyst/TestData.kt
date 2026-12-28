package com.bitcoinai.analyst

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe

/** Deterministic synthetic market data for tests. */
object TestData {
    const val START = 1_700_000_000_000L

    fun candles(
        closes: List<Double>,
        stepMs: Long = 3_600_000L,
        startTime: Long = START,
        volume: (Int) -> Double = { 100.0 },
    ): List<Candle> {
        var prev = closes.firstOrNull() ?: 100.0
        return closes.mapIndexed { i, c ->
            val open = prev
            val high = maxOf(open, c) * 1.002
            val low = minOf(open, c) * 0.998
            prev = c
            Candle(
                openTime = startTime + i * stepMs,
                open = open, high = high, low = low, close = c, volume = volume(i),
                closeTime = startTime + (i + 1) * stepMs - 1,
            )
        }
    }

    fun linear(n: Int, start: Double = 100.0, step: Double = 1.0, wiggle: Double = 0.0): List<Double> =
        (0 until n).map { i -> start + step * i + if (wiggle > 0 && i % 4 == 2) wiggle else 0.0 }

    /** Realistic uptrend with small pullbacks so RSI is not pinned at 100. */
    fun upTrendCandles(
        n: Int = 300,
        start: Double = 20_000.0,
        drift: Double = 40.0,
        stepMs: Long = 3_600_000L,
        startTime: Long = START,
    ): List<Candle> {
        val closes = (0 until n).map { i ->
            val pullback = if (i % 7 == 5) -drift * 1.8 else if (i % 7 == 6) -drift * 0.6 else 0.0
            start + drift * i + pullback
        }
        return candles(closes, stepMs = stepMs, startTime = startTime, volume = { i -> if (i % 11 == 0) 260.0 else 100.0 })
    }

    fun downTrendCandles(
        n: Int = 300,
        start: Double = 80_000.0,
        drift: Double = 40.0,
        stepMs: Long = 3_600_000L,
        startTime: Long = START,
    ): List<Candle> {
        val closes = (0 until n).map { i ->
            val bounce = if (i % 7 == 5) drift * 1.8 else if (i % 7 == 6) drift * 0.6 else 0.0
            start - drift * i + bounce
        }
        return candles(closes, stepMs = stepMs, startTime = startTime, volume = { 100.0 })
    }

    fun flatCandles(n: Int = 300, price: Double = 50_000.0, stepMs: Long = 3_600_000L, startTime: Long = START): List<Candle> =
        (0 until n).map { i ->
            Candle(
                openTime = startTime + i * stepMs, open = price, high = price, low = price, close = price,
                volume = 100.0, closeTime = startTime + (i + 1) * stepMs - 1,
            )
        }

    fun timeframeMap(primary: Timeframe, primaryCandles: List<Candle>, trend: String = "up"): Map<Timeframe, List<Candle>> {
        val map = HashMap<Timeframe, List<Candle>>()
        map[primary] = primaryCandles
        for (tf in listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1)) {
            if (tf == primary) continue
            map[tf] = when (trend) {
                "up" -> upTrendCandles(260, stepMs = tf.millis)
                "down" -> downTrendCandles(260, stepMs = tf.millis)
                else -> flatCandles(260, stepMs = tf.millis)
            }
        }
        return map
    }
}
