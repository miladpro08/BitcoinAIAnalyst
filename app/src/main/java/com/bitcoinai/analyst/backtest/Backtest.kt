package com.bitcoinai.analyst.backtest

import com.bitcoinai.analyst.analysis.Indicators
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import kotlin.math.max

enum class Signal { HOLD, ENTER_LONG, EXIT_LONG }

/** A strategy definition with human-readable metadata. */
data class StrategySpec(
    val id: String,
    val name: String,
    val description: String,
    val params: Map<String, Int> = emptyMap(),
)

data class BacktestConfig(
    val initialCapital: Double = 10_000.0,
    val feeRate: Double = 0.001,
    val slippageRate: Double = 0.0005,
    val positionFraction: Double = 1.0,
) {
    fun validate(): BacktestConfig {
        require(initialCapital.isFinite() && initialCapital >= 100.0) { "Initial capital must be at least 100" }
        require(feeRate.isFinite() && feeRate in 0.0..0.05) { "Fee rate must be between 0% and 5%" }
        require(slippageRate.isFinite() && slippageRate in 0.0..0.05) { "Slippage must be between 0% and 5%" }
        require(positionFraction.isFinite() && positionFraction in 0.05..1.0) { "Position fraction must be between 5% and 100%" }
        return this
    }
}

data class SimulatedTrade(
    val entryTime: Long,
    val exitTime: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val pnlQuote: Double,
    val pnlPct: Double,
    val feesQuote: Double,
    val barsHeld: Int,
)

data class EquityPoint(
    val time: Long,
    val equity: Double,
    val benchmark: Double,
    val drawdownPct: Double,
)

data class BacktestResult(
    val strategy: StrategySpec,
    val timeframe: Timeframe,
    val fromTime: Long,
    val toTime: Long,
    val candleCount: Int,
    val config: BacktestConfig,
    val finalEquity: Double,
    val totalReturnPct: Double,
    val buyHoldReturnPct: Double,
    val maxDrawdownPct: Double,
    val tradesCount: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val avgTradePct: Double,
    val bestTradePct: Double,
    val worstTradePct: Double,
    val profitFactor: Double,
    val totalFeesQuote: Double,
    val exposurePct: Double,
    val openPosition: Boolean,
    val equityCurve: List<EquityPoint>,
    val trades: List<SimulatedTrade>,
    val warnings: List<String>,
)

object Strategies {

    fun emaCross(fast: Int, slow: Int): StrategySpec = StrategySpec(
        id = "ema_${fast}_$slow",
        name = "EMA $fast/$slow crossover",
        description = "Enter long when EMA $fast crosses above EMA $slow; exit when it crosses back below.",
        params = mapOf("fast" to fast, "slow" to slow),
    )

    val emaPresets: List<StrategySpec> = listOf(emaCross(9, 21), emaCross(20, 50), emaCross(50, 200))

    val macdCross = StrategySpec(
        id = "macd_cross",
        name = "MACD crossover",
        description = "Enter long when MACD crosses above its signal line; exit when it crosses below.",
    )

    val rsiReversion = StrategySpec(
        id = "rsi_reversion",
        name = "RSI mean reversion",
        description = "Enter long when RSI(14) drops below 30; exit when RSI(14) rises above 55.",
    )

    val trendPullback = StrategySpec(
        id = "trend_pullback",
        name = "EMA 50 trend + RSI pullback",
        description = "In an uptrend (close above EMA 50), enter when RSI(14) falls below 40; exit when RSI rises above 60 or price closes below EMA 50.",
    )

    fun all(): List<StrategySpec> = emaPresets + listOf(macdCross, rsiReversion, trendPullback)

    fun find(id: String): StrategySpec? = all().firstOrNull { it.id == id }

    /**
     * Signals evaluated at each candle close. A signal at index i is executed by the engine at the
     * OPEN of candle i + 1, which prevents look-ahead bias.
     */
    fun signals(spec: StrategySpec, candles: List<Candle>): List<Signal> {
        val n = candles.size
        val out = MutableList(n) { Signal.HOLD }
        if (n < 3) return out
        val closes = DoubleArray(n) { candles[it].close }
        when (spec.id) {
            "macd_cross" -> {
                val macd = Indicators.macd(closes)
                for (i in 1 until n) {
                    val mPrev = macd.macd[i - 1]; val sPrev = macd.signal[i - 1]
                    val m = macd.macd[i]; val s = macd.signal[i]
                    if (!(mPrev.isFinite() && sPrev.isFinite() && m.isFinite() && s.isFinite())) continue
                    if (mPrev <= sPrev && m > s) out[i] = Signal.ENTER_LONG
                    else if (mPrev >= sPrev && m < s) out[i] = Signal.EXIT_LONG
                }
            }
            "rsi_reversion" -> {
                val rsi = Indicators.rsi(closes, 14)
                for (i in 1 until n) {
                    if (!rsi[i].isFinite() || !rsi[i - 1].isFinite()) continue
                    if (rsi[i - 1] >= 30.0 && rsi[i] < 30.0) out[i] = Signal.ENTER_LONG
                    else if (rsi[i] > 55.0) out[i] = Signal.EXIT_LONG
                }
            }
            "trend_pullback" -> {
                val rsi = Indicators.rsi(closes, 14)
                val ema50 = Indicators.ema(closes, 50)
                for (i in 1 until n) {
                    if (!rsi[i].isFinite() || !rsi[i - 1].isFinite() || !ema50[i].isFinite()) continue
                    val upTrend = closes[i] > ema50[i]
                    if (upTrend && rsi[i - 1] >= 40.0 && rsi[i] < 40.0) out[i] = Signal.ENTER_LONG
                    else if (rsi[i] > 60.0 || closes[i] < ema50[i]) out[i] = Signal.EXIT_LONG
                }
            }
            else -> {
                val fast = spec.params["fast"] ?: 20
                val slow = spec.params["slow"] ?: 50
                val fastEma = Indicators.ema(closes, fast)
                val slowEma = Indicators.ema(closes, slow)
                for (i in 1 until n) {
                    val fPrev = fastEma[i - 1]; val sPrev = slowEma[i - 1]
                    val f = fastEma[i]; val s = slowEma[i]
                    if (!(fPrev.isFinite() && sPrev.isFinite() && f.isFinite() && s.isFinite())) continue
                    if (fPrev <= sPrev && f > s) out[i] = Signal.ENTER_LONG
                    else if (fPrev >= sPrev && f < s) out[i] = Signal.EXIT_LONG
                }
            }
        }
        return out
    }
}

/**
 * Long-only spot backtester.
 *
 * Rules:
 *  - Signals use data up to the close of bar i and execute at the open of bar i + 1.
 *  - Buys pay slippage (open * (1 + slippage)) and a fee on the traded notional.
 *  - Sells receive slippage (open * (1 - slippage)) and pay a fee on the proceeds.
 *  - Equity is marked to market at every candle close; an open position at the end is valued at the last close.
 *  - Invalid candles are dropped; large time gaps are reported as warnings.
 */
object BacktestEngine {

    const val MIN_CANDLES = 60

    fun run(
        rawCandles: List<Candle>,
        timeframe: Timeframe,
        strategy: StrategySpec,
        config: BacktestConfig = BacktestConfig(),
    ): BacktestResult {
        config.validate()
        val warnings = ArrayList<String>()
        val valid = rawCandles.filter { it.isValid() }
        if (valid.size != rawCandles.size) warnings += "${rawCandles.size - valid.size} invalid candle(s) were ignored."
        val candles = valid.sortedBy { it.openTime }.distinctBy { it.openTime }
        require(candles.size >= MIN_CANDLES) { "Need at least $MIN_CANDLES candles for a backtest (have ${candles.size})" }

        var gaps = 0
        for (i in 1 until candles.size) {
            if (candles[i].openTime - candles[i - 1].openTime > timeframe.millis * 3 / 2) gaps++
        }
        if (gaps > 0) warnings += "$gaps gap(s) found in the candle series. Missing bars are skipped, so trades can span gaps."

        val signals = Strategies.signals(strategy, candles)
        val n = candles.size
        val startCapital = config.initialCapital
        var cash = startCapital
        var qty = 0.0
        var entryPriceGross = 0.0
        var entryCost = 0.0
        var entryTime = 0L
        var entryBar = -1
        var feesTotal = 0.0
        var barsInMarket = 0
        val trades = ArrayList<SimulatedTrade>()
        val curve = ArrayList<EquityPoint>(n)

        // Benchmark: buy at the first bar's open with the same costs, hold to the last close.
        val benchEntryFill = candles[0].open * (1.0 + config.slippageRate)
        val benchQty = startCapital / (benchEntryFill * (1.0 + config.feeRate))
        val benchCash = startCapital - benchQty * benchEntryFill * (1.0 + config.feeRate)
        val benchFees = benchQty * benchEntryFill * config.feeRate
        val benchExitFill = candles[n - 1].close * (1.0 - config.slippageRate)
        val benchFinal = benchCash + benchQty * benchExitFill * (1.0 - config.feeRate)
        val benchReturn = (benchFinal / startCapital - 1.0) * 100.0
        var benchPeak = startCapital

        fun benchmarkAt(price: Double): Double = benchCash + benchQty * price * (1.0 - config.feeRate)

        var peakEquity = startCapital
        var maxDrawdown = 0.0

        // Index 0 is the starting point (no look-ahead: no signal can execute before bar 1).
        curve += EquityPoint(candles[0].openTime, startCapital, benchmarkAt(candles[0].close), 0.0)

        for (i in 1 until n) {
            val open = candles[i].open
            val close = candles[i].close
            // Execute the signal from the previous close at this bar's open.
            when (signals[i - 1]) {
                Signal.ENTER_LONG -> if (qty == 0.0) {
                    val fill = open * (1.0 + config.slippageRate)
                    val budget = cash * config.positionFraction
                    val buyQty = budget / (fill * (1.0 + config.feeRate))
                    val notional = buyQty * fill
                    val fee = notional * config.feeRate
                    if (buyQty > 0.0) {
                        cash -= notional + fee
                        feesTotal += fee
                        qty = buyQty
                        entryPriceGross = fill
                        entryCost = notional + fee
                        entryTime = candles[i].openTime
                        entryBar = i
                    }
                }
                Signal.EXIT_LONG -> if (qty > 0.0) {
                    val fill = open * (1.0 - config.slippageRate)
                    val proceeds = qty * fill
                    val fee = proceeds * config.feeRate
                    cash += proceeds - fee
                    feesTotal += fee
                    val pnl = proceeds - fee - entryCost
                    trades += SimulatedTrade(
                        entryTime = entryTime,
                        exitTime = candles[i].openTime,
                        entryPrice = entryPriceGross,
                        exitPrice = fill,
                        quantity = qty,
                        pnlQuote = pnl,
                        pnlPct = if (entryCost > 0) pnl / entryCost * 100.0 else 0.0,
                        feesQuote = fee,
                        barsHeld = i - entryBar,
                    )
                    qty = 0.0
                    entryPriceGross = 0.0
                    entryCost = 0.0
                }
                Signal.HOLD -> Unit
            }
            if (qty > 0.0) barsInMarket++
            val equity = cash + qty * close
            if (equity > peakEquity) peakEquity = equity
            val dd = if (peakEquity > 0) (peakEquity - equity) / peakEquity * 100.0 else 0.0
            if (dd > maxDrawdown) maxDrawdown = dd
            val bench = benchmarkAt(close)
            if (bench > benchPeak) benchPeak = bench
            curve += EquityPoint(candles[i].openTime, equity, bench, dd)
        }

        val lastClose = candles[n - 1].close
        val openPosition = qty > 0.0
        val finalEquity = cash + qty * lastClose
        if (openPosition) warnings += "A position is still open at the end of the test; it is valued at the last close (${fmt(lastClose)})."
        warnings += "Signals are computed on candle close and executed at the next candle open."

        val wins = trades.count { it.pnlQuote > 0 }
        val losses = trades.count { it.pnlQuote <= 0 }
        val grossProfit = trades.filter { it.pnlQuote > 0 }.sumOf { it.pnlQuote }
        val grossLoss = -trades.filter { it.pnlQuote < 0 }.sumOf { it.pnlQuote }
        val profitFactor = when {
            grossLoss > 0 -> grossProfit / grossLoss
            grossProfit > 0 -> Double.POSITIVE_INFINITY
            else -> 0.0
        }
        val avgTrade = if (trades.isNotEmpty()) trades.sumOf { it.pnlPct } / trades.size else 0.0
        val totalReturn = (finalEquity / startCapital - 1.0) * 100.0

        return BacktestResult(
            strategy = strategy,
            timeframe = timeframe,
            fromTime = candles.first().openTime,
            toTime = candles.last().openTime,
            candleCount = n,
            config = config,
            finalEquity = finalEquity,
            totalReturnPct = totalReturn,
            buyHoldReturnPct = benchReturn,
            maxDrawdownPct = maxDrawdown,
            tradesCount = trades.size,
            wins = wins,
            losses = losses,
            winRatePct = if (trades.isNotEmpty()) wins.toDouble() / trades.size * 100.0 else 0.0,
            avgTradePct = avgTrade,
            bestTradePct = trades.maxOfOrNull { it.pnlPct } ?: 0.0,
            worstTradePct = trades.minOfOrNull { it.pnlPct } ?: 0.0,
            profitFactor = profitFactor,
            totalFeesQuote = feesTotal,
            exposurePct = barsInMarket.toDouble() / (n - 1).coerceAtLeast(1) * 100.0,
            openPosition = openPosition,
            equityCurve = curve,
            trades = trades,
            warnings = warnings,
        )
    }

    private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}
