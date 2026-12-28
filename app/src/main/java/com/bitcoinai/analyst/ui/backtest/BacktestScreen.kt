package com.bitcoinai.analyst.ui.backtest

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bitcoinai.analyst.analysis.HistoricalStats
import com.bitcoinai.analyst.backtest.BacktestResult
import com.bitcoinai.analyst.backtest.SimulatedTrade
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.HistoryResult
import com.bitcoinai.analyst.ui.Fmt
import com.bitcoinai.analyst.ui.charts.EquityCurveChart
import com.bitcoinai.analyst.ui.components.BulletList
import com.bitcoinai.analyst.ui.components.MetricRow
import com.bitcoinai.analyst.ui.components.NoticeBanner
import com.bitcoinai.analyst.ui.components.Pill
import com.bitcoinai.analyst.ui.components.SectionCard
import com.bitcoinai.analyst.ui.components.SelectorRow
import com.bitcoinai.analyst.ui.theme.AppColors
import kotlin.math.min

private val RANGE_DAYS = listOf(30, 90, 180, 365)
private val RANGE_LABELS = listOf("30D", "90D", "180D", "1Y")

@Composable
fun BacktestScreen(viewModel: BacktestViewModel) {
    val state by viewModel.state.collectAsState()
    val timeframes = listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("History & backtesting", style = MaterialTheme.typography.headlineMedium, color = AppColors.TextPrimary)
            Text(
                "Inspect stored BTC candles and simulate rule-based strategies on past data.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }

        item {
            SectionCard(title = "Historical data", subtitle = "Public Binance klines (Kraken fallback). Stored locally in Room.") {
                SelectorRow(
                    options = timeframes.map { it.label },
                    selectedIndex = timeframes.indexOf(state.timeframe),
                    onSelect = { viewModel.selectTimeframe(timeframes[it]) },
                    enabled = !state.historyLoading && !state.backtestRunning,
                )
                SelectorRow(
                    options = RANGE_LABELS,
                    selectedIndex = RANGE_DAYS.indexOf(state.rangeDays).coerceAtLeast(0),
                    onSelect = { viewModel.selectRange(RANGE_DAYS[it]) },
                    enabled = !state.historyLoading && !state.backtestRunning,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { viewModel.loadHistory() }, enabled = !state.historyLoading && !state.backtestRunning) {
                        Text(if (state.history != null) "Reload range" else "Load historical data")
                    }
                    if (state.historyLoading) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                    }
                }
                state.historyNotice?.let { NoticeBanner(it, AppColors.Warning) }
                state.history?.let { HistorySummary(it) }
            }
        }

        item {
            SectionCard(title = "Strategy backtest", subtitle = "Long-only spot simulation with fees, slippage and next-candle execution") {
                Text("Strategy", style = MaterialTheme.typography.labelLarge, color = AppColors.TextSecondary)
                SelectorRow(
                    options = state.strategies,
                    selectedIndex = state.strategyIndex,
                    onSelect = { viewModel.selectStrategy(it) },
                    enabled = !state.backtestRunning,
                )
                com.bitcoinai.analyst.backtest.Strategies.all().getOrNull(state.strategyIndex)?.let {
                    Text(it.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Fee %", state.feePctText, viewModel::updateFee, Modifier.weight(1f))
                    NumberField("Slippage %", state.slippagePctText, viewModel::updateSlippage, Modifier.weight(1f))
                    NumberField("Start USD", state.capitalText, viewModel::updateCapital, Modifier.weight(1.2f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { viewModel.runBacktest() },
                        enabled = !state.backtestRunning && !state.historyLoading,
                        modifier = Modifier.weight(1f),
                    ) { Text("Run backtest") }
                    OutlinedButton(
                        onClick = { viewModel.runComparison() },
                        enabled = !state.backtestRunning && !state.historyLoading,
                        modifier = Modifier.weight(1f),
                    ) { Text("Compare all") }
                }
                if (state.backtestRunning) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                        Text("Running simulation on device…", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                    }
                }
                state.error?.let { NoticeBanner(it, AppColors.Bearish) }
            }
        }

        state.result?.let { result ->
            item { ResultCard(result) }
        }
        state.comparison?.let { results ->
            item { ComparisonCard(results) }
        }

        item {
            Text(
                "All backtest numbers are historical simulations, not predictions. Signals use candle closes and execute at the next candle open; " +
                    "fees and slippage are applied to every trade. Results do not include taxes, funding, or market impact.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = modifier,
    )
}

@Composable
private fun HistorySummary(history: HistoryResult) {
    val candles = history.candles
    if (candles.isEmpty()) {
        NoticeBanner(history.error?.let { "No historical data: ${it.take(180)}" } ?: "No candles in this range.", AppColors.Warning)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (history.live) Pill("LIVE FETCH", AppColors.Bullish) else Pill("CACHED", AppColors.Warning)
        Text(history.source ?: "unknown source", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
    }
    Text(
        "${candles.size} candles · ${Fmt.dateTimeFull(candles.first().openTime)} → ${Fmt.dateTimeFull(candles.last().openTime)}",
        style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
    )
    Text(
        "Stored locally · last successful update ${Fmt.dateTime(history.lastSuccessAt)}",
        style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
    )
    HistoricalStats.sampleStats(candles)?.let { stats ->
        MetricRow("Range return", Fmt.signedPct(stats.periodReturnPct), Fmt.changeColor(stats.periodReturnPct))
        MetricRow("Max drawdown in range", Fmt.pct(stats.maxDrawdownPct), AppColors.Warning)
        MetricRow("Positive candles", Fmt.pct(stats.positiveBarRate * 100.0, 1))
        MetricRow("Largest candle gain / loss", "${Fmt.signedPct(stats.largestGainPct)} / ${Fmt.signedPct(stats.largestLossPct)}")
    }
    Text("Recent candles (newest last)", style = MaterialTheme.typography.labelLarge, color = AppColors.TextSecondary, modifier = Modifier.padding(top = 4.dp))
    CandleTable(candles.takeLast(15))
}

@Composable
private fun CandleTable(candles: List<Candle>) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        Row(Modifier.padding(bottom = 4.dp)) {
            HeaderCell("Time", 112.dp)
            HeaderCell("Open", 76.dp)
            HeaderCell("High", 76.dp)
            HeaderCell("Low", 76.dp)
            HeaderCell("Close", 76.dp)
            HeaderCell("Volume", 72.dp)
        }
        candles.forEach { c ->
            Row {
                BodyCell(Fmt.dateTime(c.openTime), 112.dp, AppColors.TextSecondary)
                BodyCell(Fmt.num(c.open, 0), 76.dp)
                BodyCell(Fmt.num(c.high, 0), 76.dp)
                BodyCell(Fmt.num(c.low, 0), 76.dp)
                BodyCell(Fmt.num(c.close, 0), 76.dp, if (c.isUp) AppColors.Bullish else AppColors.Bearish)
                BodyCell(Fmt.compact(c.volume), 72.dp, AppColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: androidx.compose.ui.unit.Dp) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = AppColors.Primary, modifier = Modifier.width(width))
}

@Composable
private fun BodyCell(text: String, width: androidx.compose.ui.unit.Dp, color: androidx.compose.ui.graphics.Color = AppColors.TextPrimary) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.width(width).padding(vertical = 1.dp),
    )
}

@Composable
private fun ResultCard(result: BacktestResult) {
    SectionCard(
        title = "Backtest result",
        subtitle = "${result.strategy.name} · ${result.timeframe.label} · historical simulation",
        trailing = { Pill("SIMULATION", AppColors.Secondary) },
    ) {
        Text(
            "${result.candleCount} candles · ${Fmt.dateTimeFull(result.fromTime)} → ${Fmt.dateTimeFull(result.toTime)} · " +
                "fees ${Fmt.pct(result.config.feeRate * 100.0, 2)} · slippage ${Fmt.pct(result.config.slippageRate * 100.0, 2)} · " +
                "start ${Fmt.money(result.config.initialCapital)}",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
        MetricRow("Total simulated return", Fmt.signedPct(result.totalReturnPct), Fmt.changeColor(result.totalReturnPct))
        MetricRow("Buy & hold benchmark", Fmt.signedPct(result.buyHoldReturnPct), Fmt.changeColor(result.buyHoldReturnPct))
        val diff = result.totalReturnPct - result.buyHoldReturnPct
        MetricRow("Strategy vs benchmark", Fmt.signedPct(diff), Fmt.changeColor(diff))
        MetricRow("Final equity", Fmt.money(result.finalEquity), AppColors.TextPrimary)
        MetricRow("Maximum drawdown", Fmt.pct(result.maxDrawdownPct), AppColors.Warning)
        MetricRow("Simulated trades (closed)", result.tradesCount.toString())
        MetricRow("Win rate", if (result.tradesCount > 0) "${Fmt.pct(result.winRatePct, 1)} (${result.wins}W / ${result.losses}L)" else "—")
        MetricRow("Average trade", Fmt.signedPct(result.avgTradePct), Fmt.changeColor(result.avgTradePct))
        MetricRow("Best / worst trade", "${Fmt.signedPct(result.bestTradePct)} / ${Fmt.signedPct(result.worstTradePct)}")
        MetricRow(
            "Profit factor",
            if (result.profitFactor.isInfinite()) "∞" else Fmt.num(result.profitFactor, 2),
        )
        MetricRow("Fees paid (simulated)", Fmt.money(result.totalFeesQuote))
        MetricRow("Time in market", Fmt.pct(result.exposurePct, 1))
        if (result.openPosition) MetricRow("Open position at end", "Yes (valued at last close)", AppColors.Warning)

        Text("Equity curve", style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("— Strategy", style = MaterialTheme.typography.labelSmall, color = AppColors.Primary)
            Text("— Buy & hold", style = MaterialTheme.typography.labelSmall, color = AppColors.Neutral)
        }
        EquityCurveChart(result.equityCurve)

        if (result.trades.isNotEmpty()) {
            Text("Closed trades (latest ${min(8, result.trades.size)})", style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary)
            result.trades.takeLast(8).reversed().forEach { trade -> TradeRow(trade) }
        }
        if (result.warnings.isNotEmpty()) {
            Text("Notes", style = MaterialTheme.typography.titleSmall, color = AppColors.TextSecondary)
            BulletList(result.warnings, AppColors.Warning)
        }
        NoticeBanner("Historical simulation only. Past behaviour does not predict future returns.", AppColors.Secondary)
    }
}

@Composable
private fun TradeRow(trade: SimulatedTrade) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "${Fmt.dateTime(trade.entryTime)} → ${Fmt.dateTime(trade.exitTime)}",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary, fontFamily = FontFamily.Monospace,
            )
            Text(
                "Entry ${Fmt.num(trade.entryPrice, 0)} · exit ${Fmt.num(trade.exitPrice, 0)} · fee ${Fmt.money(trade.feesQuote)}",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }
        Text(
            "${Fmt.signedPct(trade.pnlPct)}  ${Fmt.signedMoney(trade.pnlQuote)}",
            style = MaterialTheme.typography.bodySmall,
            color = Fmt.changeColor(trade.pnlQuote),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ComparisonCard(results: List<BacktestResult>) {
    val first = results.firstOrNull() ?: return
    SectionCard(
        title = "Strategy comparison",
        subtitle = "${first.timeframe.label} · ${first.candleCount} candles · ${Fmt.dateTimeFull(first.fromTime)} → ${Fmt.dateTimeFull(first.toTime)}",
        trailing = { Pill("SIMULATION", AppColors.Secondary) },
    ) {
        Text(
            "Same data, fees (${Fmt.pct(first.config.feeRate * 100.0)}), slippage (${Fmt.pct(first.config.slippageRate * 100.0)}) and capital for every configuration.",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
        results.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(r.strategy.name, style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Return ${Fmt.signedPct(r.totalReturnPct)} · vs hold ${Fmt.signedPct(r.totalReturnPct - r.buyHoldReturnPct)}",
                        style = MaterialTheme.typography.bodySmall, color = Fmt.changeColor(r.totalReturnPct - r.buyHoldReturnPct),
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    "Max DD ${Fmt.pct(r.maxDrawdownPct)} · trades ${r.tradesCount} · win rate ${if (r.tradesCount > 0) Fmt.pct(r.winRatePct, 0) else "—"} · avg trade ${Fmt.signedPct(r.avgTradePct)}",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
            }
            androidx.compose.material3.HorizontalDivider(color = AppColors.Outline)
        }
        Text(
            "Configurations with more trades pay more fees and slippage. A higher past return does not mean the configuration will work again.",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
    }
}
