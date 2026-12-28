package com.bitcoinai.analyst.paper

import kotlin.math.abs

/** Simulated spot portfolio. All values are virtual: no exchange, no real money. */
data class PaperPortfolio(
    val startingBalance: Double,
    val cash: Double,
    val btc: Double,
    val avgCost: Double,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun btcValue(price: Double): Double = btc * price
    fun totalValue(price: Double): Double = cash + btc * price
    fun totalReturnPct(price: Double): Double =
        if (startingBalance > 0) (totalValue(price) / startingBalance - 1.0) * 100.0 else 0.0
    fun unrealizedPnl(price: Double): Double = if (btc > 0.0) btc * (price - avgCost) else 0.0
    fun realizedPnl(price: Double): Double = totalValue(price) - startingBalance - unrealizedPnl(price)
}

enum class TradeSide { BUY, SELL }

data class PaperTradeRecord(
    val side: TradeSide,
    val btcQty: Double,
    val referencePrice: Double,
    val fillPrice: Double,
    val fee: Double,
    val total: Double,
    val realizedPnl: Double,
    val timestamp: Long,
)

data class PaperExecution(val portfolio: PaperPortfolio, val trade: PaperTradeRecord)

data class PaperStats(
    val totalValue: Double,
    val totalReturnPct: Double,
    val unrealizedPnl: Double,
    val realizedPnl: Double,
    val tradesCount: Int,
    val closedTrades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
)

/**
 * Deterministic paper-trading engine. Pure functions, fully unit-testable.
 * Fees are added on top of buy amounts and deducted from sell proceeds; slippage moves the fill price.
 */
object PaperTrading {
    const val DEFAULT_STARTING_BALANCE = 10_000.0
    const val DEFAULT_FEE_RATE = 0.001
    const val DEFAULT_SLIPPAGE_RATE = 0.0005
    const val MAX_STARTING_BALANCE = 10_000_000.0

    fun newPortfolio(now: Long, startingBalance: Double = DEFAULT_STARTING_BALANCE): PaperPortfolio {
        require(startingBalance.isFinite() && startingBalance in 10.0..MAX_STARTING_BALANCE) {
            "Starting balance must be between 10 and 10,000,000"
        }
        return PaperPortfolio(
            startingBalance = startingBalance,
            cash = startingBalance,
            btc = 0.0,
            avgCost = 0.0,
            createdAt = now,
            updatedAt = now,
        )
    }

    /** Buy BTC with [quoteAmount] USDT (fee is added on top). */
    fun buy(
        portfolio: PaperPortfolio,
        price: Double,
        quoteAmount: Double,
        feeRate: Double = DEFAULT_FEE_RATE,
        slippageRate: Double = DEFAULT_SLIPPAGE_RATE,
        now: Long,
    ): PaperExecution {
        validatePriceAndCosts(price, feeRate, slippageRate)
        if (!quoteAmount.isFinite() || quoteAmount <= 0.0) throw IllegalArgumentException("Buy amount must be greater than zero")
        val fill = price * (1.0 + slippageRate)
        val fee = quoteAmount * feeRate
        val debit = quoteAmount + fee
        if (debit > portfolio.cash + 1e-9) {
            throw IllegalArgumentException("Not enough virtual cash. Available: ${fmt(portfolio.cash)} USDT, needed: ${fmt(debit)} USDT")
        }
        val qty = quoteAmount / fill
        val newBtc = portfolio.btc + qty
        val newAvg = if (newBtc > 0) (portfolio.btc * portfolio.avgCost + debit) / newBtc else 0.0
        val updated = portfolio.copy(
            cash = (portfolio.cash - debit).coerceAtLeast(0.0),
            btc = newBtc,
            avgCost = newAvg,
            updatedAt = now,
        )
        return PaperExecution(
            updated,
            PaperTradeRecord(TradeSide.BUY, qty, price, fill, fee, debit, 0.0, now),
        )
    }

    /** Sell [btcQty] BTC at the simulated price. */
    fun sell(
        portfolio: PaperPortfolio,
        price: Double,
        btcQty: Double,
        feeRate: Double = DEFAULT_FEE_RATE,
        slippageRate: Double = DEFAULT_SLIPPAGE_RATE,
        now: Long,
    ): PaperExecution {
        validatePriceAndCosts(price, feeRate, slippageRate)
        if (!btcQty.isFinite() || btcQty <= 0.0) throw IllegalArgumentException("Sell amount must be greater than zero")
        if (btcQty > portfolio.btc + 1e-12) {
            throw IllegalArgumentException("Not enough virtual BTC. Available: ${fmt(portfolio.btc, 6)} BTC")
        }
        val qty = btcQty.coerceAtMost(portfolio.btc)
        val fill = price * (1.0 - slippageRate)
        val proceeds = qty * fill
        val fee = proceeds * feeRate
        val credit = proceeds - fee
        val realized = credit - qty * portfolio.avgCost
        val remaining = portfolio.btc - qty
        val updated = portfolio.copy(
            cash = portfolio.cash + credit,
            btc = if (remaining <= 1e-12) 0.0 else remaining,
            avgCost = if (remaining <= 1e-12) 0.0 else portfolio.avgCost,
            updatedAt = now,
        )
        return PaperExecution(
            updated,
            PaperTradeRecord(TradeSide.SELL, qty, price, fill, fee, credit, realized, now),
        )
    }

    fun stats(portfolio: PaperPortfolio, price: Double, trades: List<PaperTradeRecord>): PaperStats {
        val sells = trades.filter { it.side == TradeSide.SELL }
        val wins = sells.count { it.realizedPnl > 0 }
        val losses = sells.count { it.realizedPnl <= 0 }
        val safePrice = if (price.isFinite() && price > 0) price else portfolio.avgCost
        return PaperStats(
            totalValue = portfolio.totalValue(safePrice),
            totalReturnPct = portfolio.totalReturnPct(safePrice),
            unrealizedPnl = portfolio.unrealizedPnl(safePrice),
            realizedPnl = portfolio.realizedPnl(safePrice),
            tradesCount = trades.size,
            closedTrades = sells.size,
            wins = wins,
            losses = losses,
            winRatePct = if (sells.isNotEmpty()) wins.toDouble() / sells.size * 100.0 else 0.0,
        )
    }

    private fun validatePriceAndCosts(price: Double, feeRate: Double, slippageRate: Double) {
        if (!price.isFinite() || price <= 0.0) throw IllegalArgumentException("Price must be a positive number")
        if (!feeRate.isFinite() || feeRate !in 0.0..0.05) throw IllegalArgumentException("Fee rate must be between 0% and 5%")
        if (!slippageRate.isFinite() || slippageRate !in 0.0..0.05) throw IllegalArgumentException("Slippage must be between 0% and 5%")
    }

    private fun fmt(v: Double, decimals: Int = 2): String =
        String.format(java.util.Locale.US, "%.${decimals}f", v)

    /** Compare against a tolerance, used by tests and guards. */
    fun approxEquals(a: Double, b: Double, tolerance: Double = 1e-6): Boolean = abs(a - b) <= tolerance
}
