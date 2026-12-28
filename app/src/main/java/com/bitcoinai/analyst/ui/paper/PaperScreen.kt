package com.bitcoinai.analyst.ui.paper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bitcoinai.analyst.paper.PaperPortfolio
import com.bitcoinai.analyst.paper.PaperStats
import com.bitcoinai.analyst.paper.PaperTradeRecord
import com.bitcoinai.analyst.paper.PaperTrading
import com.bitcoinai.analyst.paper.TradeSide
import com.bitcoinai.analyst.ui.Fmt
import com.bitcoinai.analyst.ui.components.MetricRow
import com.bitcoinai.analyst.ui.components.NoticeBanner
import com.bitcoinai.analyst.ui.components.Pill
import com.bitcoinai.analyst.ui.components.SectionCard
import com.bitcoinai.analyst.ui.components.SelectorRow
import com.bitcoinai.analyst.ui.theme.AppColors

@Composable
fun PaperScreen(viewModel: PaperViewModel) {
    val state by viewModel.state.collectAsState()
    val portfolio = state.portfolio
    val quote = state.quote
    val price = quote?.price
    val stats: PaperStats? = remember(portfolio, state.trades, price) {
        if (portfolio == null) null else PaperTrading.stats(portfolio, price ?: portfolio.avgCost, state.trades)
    }

    if (state.resetDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.showResetDialog(false) },
            title = { Text("Reset paper portfolio?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This clears all simulated trades and sets a new virtual starting balance. It cannot be undone.")
                    OutlinedTextField(
                        value = state.resetBalanceText,
                        onValueChange = viewModel::updateResetBalance,
                        label = { Text("Starting balance (USDT)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.reset() }) { Text("Reset portfolio") } },
            dismissButton = { TextButton(onClick = { viewModel.showResetDialog(false) }) { Text("Cancel") } },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Paper trading", style = MaterialTheme.typography.headlineMedium, color = AppColors.TextPrimary)
            Text(
                "A fully simulated spot portfolio. No exchange connection, deposits, withdrawals or real orders.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }

        item {
            SectionCard(
                title = "Simulated portfolio",
                subtitle = "Virtual USDT and BTC · fees ${Fmt.pct(PaperTrading.DEFAULT_FEE_RATE * 100.0)} · slippage ${Fmt.pct(PaperTrading.DEFAULT_SLIPPAGE_RATE * 100.0)}",
                trailing = { Pill("PAPER", AppColors.Secondary, filled = true) },
            ) {
                if (portfolio == null || stats == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                        Text("Loading simulated portfolio…", color = AppColors.TextSecondary)
                    }
                } else {
                    PortfolioSummary(portfolio, stats, state.trades, price)
                }
            }
        }

        item {
            SectionCard(
                title = "Simulated fill price",
                subtitle = "Used for paper buys and sells (reference price before slippage)",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.quoteLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                        TextButton(onClick = { viewModel.refreshPrice() }, enabled = !state.quoteLoading) { Text("Refresh") }
                    }
                },
            ) {
                if (quote == null) {
                    NoticeBanner("Price unavailable. Connect to the internet and refresh to use paper trading.", AppColors.Warning)
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Fmt.price(quote.price), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, color = AppColors.TextPrimary)
                        Spacer(Modifier.width(10.dp))
                        if (quote.changePercent24h != null) {
                            Text(Fmt.signedPct(quote.changePercent24h), style = MaterialTheme.typography.titleSmall, color = Fmt.changeColor(quote.changePercent24h))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (quote.live) Pill("LIVE", AppColors.Bullish) else Pill("CACHED", AppColors.Warning)
                        Text("${quote.source} · ${Fmt.dateTime(quote.fetchedAt)}", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                    }
                    if (!quote.live) {
                        NoticeBanner(
                            "Using the last cached price from ${Fmt.dateTime(quote.fetchedAt)}. Live price unavailable" +
                                (quote.error?.let { ": ${it.take(120)}" } ?: "") + ".",
                            AppColors.Warning,
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "Simulated order") {
                val sideIndex = if (state.side == TradeSide.BUY) 0 else 1
                SelectorRow(
                    options = listOf("Buy BTC", "Sell BTC"),
                    selectedIndex = sideIndex,
                    onSelect = { viewModel.selectSide(if (it == 0) TradeSide.BUY else TradeSide.SELL) },
                )
                if (state.side == TradeSide.BUY) {
                    OutlinedTextField(
                        value = state.buyAmountText,
                        onValueChange = viewModel::updateBuyAmount,
                        label = { Text("Amount to spend (USDT)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val amount = state.buyAmountText.trim().toDoubleOrNull()
                    if (amount != null && amount > 0 && price != null) {
                        val fill = price * (1.0 + PaperTrading.DEFAULT_SLIPPAGE_RATE)
                        val fee = amount * PaperTrading.DEFAULT_FEE_RATE
                        MetricRow("Estimated fill price", Fmt.price(fill))
                        MetricRow("Estimated BTC received", Fmt.btc(amount / fill))
                        MetricRow("Estimated fee", "${Fmt.money(fee)} USDT")
                        MetricRow("Total debit", "${Fmt.money(amount + fee)} USDT")
                    }
                    Button(
                        onClick = { viewModel.executeBuy() },
                        enabled = quote != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Execute simulated buy") }
                } else {
                    OutlinedTextField(
                        value = state.sellQtyText,
                        onValueChange = viewModel::updateSellQty,
                        label = { Text("Amount of BTC to sell") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val qty = state.sellQtyText.trim().toDoubleOrNull()
                    if (qty != null && qty > 0 && price != null) {
                        val fill = price * (1.0 - PaperTrading.DEFAULT_SLIPPAGE_RATE)
                        val gross = qty * fill
                        val fee = gross * PaperTrading.DEFAULT_FEE_RATE
                        MetricRow("Estimated fill price", Fmt.price(fill))
                        MetricRow("Estimated gross proceeds", "${Fmt.money(gross)} USDT")
                        MetricRow("Estimated fee", "${Fmt.money(fee)} USDT")
                        MetricRow("Estimated net credit", "${Fmt.money(gross - fee)} USDT")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { viewModel.sellAll() }, enabled = (portfolio?.btc ?: 0.0) > 0.0) { Text("Sell all") }
                        Text("Holding ${Fmt.btc(portfolio?.btc)}", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                    }
                    Button(
                        onClick = { viewModel.executeSell() },
                        enabled = quote != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Execute simulated sell") }
                }
                state.message?.let { msg ->
                    NoticeBanner(msg, if (state.messageIsError) AppColors.Bearish else AppColors.Bullish)
                }
                TextButton(onClick = { viewModel.showResetDialog(true) }) { Text("Reset portfolio…") }
            }
        }

        item {
            SectionCard(title = "Performance statistics", subtitle = "Based on closed simulated sells and the current mark price") {
                if (stats == null) {
                    Text("Loading…", color = AppColors.TextSecondary)
                } else {
                    MetricRow("Total simulated trades", stats.tradesCount.toString())
                    MetricRow("Closed (sell) trades", stats.closedTrades.toString())
                    MetricRow("Winning / losing sells", "${stats.wins} / ${stats.losses}")
                    MetricRow("Win rate", if (stats.closedTrades > 0) Fmt.pct(stats.winRatePct, 1) else "—")
                    MetricRow("Realised P&L", Fmt.signedMoney(stats.realizedPnl), Fmt.changeColor(stats.realizedPnl))
                    MetricRow("Unrealised P&L", Fmt.signedMoney(stats.unrealizedPnl), Fmt.changeColor(stats.unrealizedPnl))
                    MetricRow("Total return", Fmt.signedPct(stats.totalReturnPct), Fmt.changeColor(stats.totalReturnPct))
                }
            }
        }

        item {
            SectionCard(title = "Transaction history", subtitle = "Newest first · stored only on this device") {
                if (state.trades.isEmpty()) {
                    Text("No simulated trades yet. Use the order form above to place one.", style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary)
                } else {
                    state.trades.take(40).forEach { TradeItem(it) }
                    if (state.trades.size > 40) {
                        Text("Showing the latest 40 of ${state.trades.size} trades.", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                    }
                }
            }
        }

        item {
            Text(
                "Paper trading is a simulation. Fills use the last public reference price with a fixed slippage and fee assumption; " +
                    "they are not exchange executions. Nothing here can move real funds.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun PortfolioSummary(portfolio: PaperPortfolio, stats: PaperStats, trades: List<PaperTradeRecord>, price: Double?) {
    Text(
        Fmt.money(stats.totalValue),
        style = MaterialTheme.typography.headlineLarge,
        fontFamily = FontFamily.Monospace,
        color = AppColors.TextPrimary,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${Fmt.signedPct(stats.totalReturnPct)} since start",
            style = MaterialTheme.typography.titleSmall,
            color = Fmt.changeColor(stats.totalReturnPct),
        )
        Pill("TOTAL VALUE", AppColors.Secondary)
    }
    MetricRow("Virtual cash", "${Fmt.money(portfolio.cash)} USDT")
    MetricRow("BTC position", Fmt.btc(portfolio.btc))
    MetricRow("BTC market value", Fmt.money(if (price != null) portfolio.btcValue(price) else 0.0) + if (price == null) " (no price)" else "")
    MetricRow("Average cost per BTC", if (portfolio.btc > 0) Fmt.money(portfolio.avgCost) else "—")
    MetricRow("Starting balance", "${Fmt.money(portfolio.startingBalance)} USDT")
    MetricRow("Mark price used", if (price != null) Fmt.price(price) else "average cost")
    Text(
        "Started ${Fmt.dateTime(portfolio.createdAt)} · last trade/update ${Fmt.dateTime(portfolio.updatedAt)} · ${trades.size} trades",
        style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
    )
}

@Composable
private fun TradeItem(trade: PaperTradeRecord) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Pill(if (trade.side == TradeSide.BUY) "BUY" else "SELL", if (trade.side == TradeSide.BUY) AppColors.Bullish else AppColors.Bearish)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${Fmt.btc(trade.btcQty)} @ ${Fmt.price(trade.fillPrice)}",
                style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = AppColors.TextPrimary,
            )
            Text(
                "${Fmt.dateTimeFull(trade.timestamp)} · fee ${Fmt.money(trade.fee)} · " +
                    (if (trade.side == TradeSide.BUY) "spent ${Fmt.money(trade.total)} USDT" else "net ${Fmt.money(trade.total)} USDT"),
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
            if (trade.side == TradeSide.SELL) {
                Text(
                    "Realised P&L ${Fmt.signedMoney(trade.realizedPnl)} USDT",
                    style = MaterialTheme.typography.bodySmall, color = Fmt.changeColor(trade.realizedPnl),
                )
            }
        }
    }
}
