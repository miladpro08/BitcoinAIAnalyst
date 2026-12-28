package com.bitcoinai.analyst

import com.bitcoinai.analyst.paper.PaperTrading
import com.bitcoinai.analyst.paper.TradeSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PaperTradingTest {

    private fun assertClose(expected: Double, actual: Double, tol: Double = 1e-6) {
        assertEquals("expected $expected but was $actual", expected, actual, tol)
    }

    @Test fun newPortfolioHasVirtualStartingCash() {
        val p = PaperTrading.newPortfolio(now = 1000L)
        assertEquals(10_000.0, p.startingBalance, 0.0)
        assertEquals(10_000.0, p.cash, 0.0)
        assertEquals(0.0, p.btc, 0.0)
        assertEquals(0.0, p.avgCost, 0.0)
        assertEquals(1000L, p.createdAt)
        assertEquals(10_000.0, p.totalValue(50_000.0), 0.0)
    }

    @Test fun buyAppliesSlippageAndAddsFeeOnTop() {
        val start = PaperTrading.newPortfolio(1000L, 10_000.0)
        val exec = PaperTrading.buy(start, price = 100.0, quoteAmount = 1000.0, feeRate = 0.001, slippageRate = 0.0005, now = 2000L)
        val fill = 100.05
        val fee = 1.0
        val debit = 1001.0
        val qty = 1000.0 / fill
        assertClose(fill, exec.trade.fillPrice)
        assertClose(fee, exec.trade.fee)
        assertClose(debit, exec.trade.total)
        assertClose(qty, exec.trade.btcQty)
        assertClose(10_000.0 - debit, exec.portfolio.cash)
        assertClose(qty, exec.portfolio.btc)
        assertClose(debit / qty, exec.portfolio.avgCost)
        assertEquals(TradeSide.BUY, exec.trade.side)
        assertEquals(0.0, exec.trade.realizedPnl, 0.0)
        assertEquals(2000L, exec.portfolio.updatedAt)
        // Marking at the reference price shows the immediate cost drag.
        assertTrue(exec.portfolio.totalValue(100.0) < 10_000.0)
        assertClose(0.0, exec.portfolio.unrealizedPnl(exec.portfolio.avgCost), 1e-9)
    }

    @Test fun sellAllComputesRealisedPnlAndClosesPosition() {
        val start = PaperTrading.newPortfolio(1000L, 10_000.0)
        val bought = PaperTrading.buy(start, 100.0, 1000.0, 0.001, 0.0005, 2000L)
        val qty = bought.portfolio.btc
        val sold = PaperTrading.sell(bought.portfolio, 100.0, qty, 0.001, 0.0005, 3000L)
        val fill = 99.95
        val proceeds = qty * fill
        val fee = proceeds * 0.001
        val credit = proceeds - fee
        assertClose(fill, sold.trade.fillPrice)
        assertClose(credit, sold.trade.total)
        assertClose(fee, sold.trade.fee)
        assertClose(credit - qty * bought.portfolio.avgCost, sold.trade.realizedPnl)
        assertEquals(0.0, sold.portfolio.btc, 1e-12)
        assertEquals(0.0, sold.portfolio.avgCost, 0.0)
        assertClose(10_000.0 - 1001.0 + credit, sold.portfolio.cash)
        // Total loss equals fees and slippage only (price returned to 100).
        assertClose(10_000.0 + sold.trade.realizedPnl, sold.portfolio.cash)
        assertTrue(sold.trade.realizedPnl < 0.0)
    }

    @Test fun partialSellKeepsAverageCost() {
        val start = PaperTrading.newPortfolio(1000L)
        val b1 = PaperTrading.buy(start, 100.0, 1000.0, 0.0, 0.0, 2000L)
        val b2 = PaperTrading.buy(b1.portfolio, 200.0, 2000.0, 0.0, 0.0, 3000L)
        // Average cost = (1000 + 2000) / (10 + 10) = 150
        assertClose(150.0, b2.portfolio.avgCost)
        assertEquals(20.0, b2.portfolio.btc, 1e-9)
        val sell = PaperTrading.sell(b2.portfolio, 150.0, 5.0, 0.0, 0.0, 4000L)
        assertClose(150.0, sell.portfolio.avgCost)
        assertEquals(15.0, sell.portfolio.btc, 1e-9)
        assertClose(0.0, sell.trade.realizedPnl, 1e-9)
        assertClose(7000.0 + 750.0, sell.portfolio.cash, 1e-9)
    }

    @Test fun profitAndLossAreTrackedInStats() {
        var p = PaperTrading.newPortfolio(1000L, 10_000.0)
        val buy1 = PaperTrading.buy(p, 100.0, 1000.0, 0.0, 0.0, 2000L); p = buy1.portfolio
        val sell1 = PaperTrading.sell(p, 120.0, buy1.trade.btcQty, 0.0, 0.0, 3000L); p = sell1.portfolio
        val buy2 = PaperTrading.buy(p, 100.0, 1000.0, 0.0, 0.0, 4000L); p = buy2.portfolio
        val sell2 = PaperTrading.sell(p, 90.0, buy2.trade.btcQty, 0.0, 0.0, 5000L); p = sell2.portfolio
        assertClose(200.0, sell1.trade.realizedPnl)
        assertClose(-100.0, sell2.trade.realizedPnl)
        val stats = PaperTrading.stats(p, 90.0, listOf(buy1.trade, sell1.trade, buy2.trade, sell2.trade))
        assertEquals(4, stats.tradesCount)
        assertEquals(2, stats.closedTrades)
        assertEquals(1, stats.wins)
        assertEquals(1, stats.losses)
        assertClose(50.0, stats.winRatePct)
        assertClose(10_100.0, stats.totalValue)
        assertClose(1.0, stats.totalReturnPct)
        assertClose(100.0, stats.realizedPnl)
        assertClose(0.0, stats.unrealizedPnl)
    }

    @Test fun unrealisedPnlMovesWithPrice() {
        val start = PaperTrading.newPortfolio(1000L, 10_000.0)
        val b = PaperTrading.buy(start, 100.0, 1000.0, 0.0, 0.0, 2000L)
        assertClose(100.0, b.portfolio.unrealizedPnl(110.0))
        assertClose(-100.0, b.portfolio.unrealizedPnl(90.0))
        assertClose(10_100.0, b.portfolio.totalValue(110.0))
        assertClose(0.0, b.portfolio.realizedPnl(110.0))
        val stats = PaperTrading.stats(b.portfolio, 110.0, listOf(b.trade))
        assertClose(1.0, stats.totalReturnPct)
        assertEquals(0, stats.closedTrades)
        assertClose(0.0, stats.winRatePct)
    }

    @Test fun buysAreRejectedWhenCashIsInsufficient() {
        val p = PaperTrading.newPortfolio(1000L, 1000.0)
        try {
            PaperTrading.buy(p, 100.0, 1000.0, 0.001, 0.0, 2000L) // needs 1001
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Not enough virtual cash"))
        }
        // Spending all cash with zero fee is allowed.
        val ok = PaperTrading.buy(p, 100.0, 1000.0, 0.0, 0.0, 2000L)
        assertClose(0.0, ok.portfolio.cash)
    }

    @Test fun sellsAreRejectedWhenBtcIsInsufficient() {
        val start = PaperTrading.newPortfolio(1000L, 10_000.0)
        val b = PaperTrading.buy(start, 100.0, 1000.0, 0.0, 0.0, 2000L)
        try {
            PaperTrading.sell(b.portfolio, 100.0, 11.0, 0.0, 0.0, 3000L)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Not enough virtual BTC"))
        }
        try {
            PaperTrading.sell(start, 100.0, 1.0, 0.0, 0.0, 3000L)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Not enough virtual BTC"))
        }
    }

    @Test fun invalidInputsAreRejected() {
        val p = PaperTrading.newPortfolio(1000L, 10_000.0)
        val badBuys = listOf(
            Triple(0.0, 100.0, 0.001),
            Triple(-5.0, 100.0, 0.001),
            Triple(Double.NaN, 100.0, 0.001),
            Triple(100.0, 0.0, 0.001),
            Triple(100.0, 100.0, -0.01),
            Triple(100.0, 100.0, 0.5),
        )
        for ((price, amount, feeRate) in badBuys) {
            try {
                PaperTrading.buy(p, price, amount, feeRate, 0.0, 2000L)
                fail("expected rejection for price=$price amount=$amount fee=$feeRate")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
        for (qty in listOf(0.0, -1.0, Double.NaN)) {
            try {
                PaperTrading.sell(p, 100.0, qty, 0.0, 0.0, 2000L)
                fail("expected rejection for qty=$qty")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
        try {
            PaperTrading.newPortfolio(1000L, 1.0)
            fail("expected rejection for tiny starting balance")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Starting balance"))
        }
        try {
            PaperTrading.newPortfolio(1000L, Double.NaN)
            fail("expected rejection for NaN starting balance")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertFalse(PaperTrading.newPortfolio(1000L).cash.isNaN())
    }

    @Test fun feesAreChargedOnBothSides() {
        val start = PaperTrading.newPortfolio(1000L, 10_000.0)
        val b = PaperTrading.buy(start, 100.0, 1000.0, 0.001, 0.0, 2000L)
        assertClose(1.0, b.trade.fee)
        val s = PaperTrading.sell(b.portfolio, 100.0, b.portfolio.btc, 0.001, 0.0, 3000L)
        assertClose(b.portfolio.btc * 100.0 * 0.001, s.trade.fee)
        assertClose(-2.0, s.portfolio.cash - 10_000.0, 1e-6)
    }

    @Test fun mathIsConsistentWithApproxHelper() {
        assertTrue(PaperTrading.approxEquals(1.0, 1.0 + 1e-9))
        assertFalse(PaperTrading.approxEquals(1.0, 1.1))
    }
}
