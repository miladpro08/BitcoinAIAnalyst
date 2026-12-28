package com.bitcoinai.analyst.data

import androidx.room.withTransaction
import com.bitcoinai.analyst.data.local.AppDatabase
import com.bitcoinai.analyst.data.local.PaperPortfolioEntity
import com.bitcoinai.analyst.data.local.PaperTradeEntity
import com.bitcoinai.analyst.paper.PaperExecution
import com.bitcoinai.analyst.paper.PaperPortfolio
import com.bitcoinai.analyst.paper.PaperTradeRecord
import com.bitcoinai.analyst.paper.PaperTrading
import com.bitcoinai.analyst.paper.TradeSide
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Persists the simulated (paper) portfolio in Room. No exchange connection exists. */
class PaperRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.paperDao()

    fun observePortfolio(): Flow<PaperPortfolio?> = dao.observePortfolio().map { it?.toModel() }

    fun observeTrades(): Flow<List<PaperTradeRecord>> = dao.observeTrades().map { list -> list.map { it.toRecord() } }

    suspend fun ensurePortfolio(): PaperPortfolio {
        val existing = dao.portfolio()
        if (existing != null) return existing.toModel()
        val fresh = PaperTrading.newPortfolio(clock())
        dao.upsertPortfolio(fresh.toEntity())
        return fresh
    }

    suspend fun buy(
        price: Double,
        quoteAmount: Double,
        feeRate: Double = PaperTrading.DEFAULT_FEE_RATE,
        slippageRate: Double = PaperTrading.DEFAULT_SLIPPAGE_RATE,
    ): PaperExecution = db.withTransaction {
        val current = dao.portfolio()?.toModel() ?: PaperTrading.newPortfolio(clock())
        val result = PaperTrading.buy(current, price, quoteAmount, feeRate, slippageRate, clock())
        dao.upsertPortfolio(result.portfolio.toEntity())
        dao.insertTrade(result.trade.toEntity())
        result
    }

    suspend fun sell(
        price: Double,
        btcQty: Double,
        feeRate: Double = PaperTrading.DEFAULT_FEE_RATE,
        slippageRate: Double = PaperTrading.DEFAULT_SLIPPAGE_RATE,
    ): PaperExecution = db.withTransaction {
        val current = dao.portfolio()?.toModel() ?: PaperTrading.newPortfolio(clock())
        val result = PaperTrading.sell(current, price, btcQty, feeRate, slippageRate, clock())
        dao.upsertPortfolio(result.portfolio.toEntity())
        dao.insertTrade(result.trade.toEntity())
        result
    }

    suspend fun reset(startingBalance: Double = PaperTrading.DEFAULT_STARTING_BALANCE): PaperPortfolio = db.withTransaction {
        val fresh = PaperTrading.newPortfolio(clock(), startingBalance)
        dao.clearTrades()
        dao.upsertPortfolio(fresh.toEntity())
        fresh
    }

    suspend fun tradesSnapshot(): List<PaperTradeRecord> = dao.trades().map { it.toRecord() }

    private fun PaperPortfolio.toEntity() = PaperPortfolioEntity(
        id = 1, startingBalance = startingBalance, cash = cash, btc = btc, avgCost = avgCost,
        createdAt = createdAt, updatedAt = updatedAt,
    )

    private fun PaperPortfolioEntity.toModel() = PaperPortfolio(
        startingBalance = startingBalance, cash = cash, btc = btc, avgCost = avgCost,
        createdAt = createdAt, updatedAt = updatedAt,
    )

    private fun PaperTradeRecord.toEntity() = PaperTradeEntity(
        side = side.name, btcQty = btcQty, referencePrice = referencePrice, fillPrice = fillPrice,
        fee = fee, total = total, realizedPnl = realizedPnl, timestamp = timestamp,
    )

    private fun PaperTradeEntity.toRecord() = PaperTradeRecord(
        side = if (side == TradeSide.SELL.name) TradeSide.SELL else TradeSide.BUY,
        btcQty = btcQty, referencePrice = referencePrice, fillPrice = fillPrice, fee = fee,
        total = total, realizedPnl = realizedPnl, timestamp = timestamp,
    )
}
