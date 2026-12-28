package com.bitcoinai.analyst.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bitcoinai.analyst.analysis.FactorCategory
import com.bitcoinai.analyst.analysis.MarketBias
import com.bitcoinai.analyst.analysis.ResearchAssessment
import com.bitcoinai.analyst.analysis.TrendDirection
import com.bitcoinai.analyst.analysis.VolatilityRegime
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketSnapshot
import com.bitcoinai.analyst.data.live.StreamStatus
import com.bitcoinai.analyst.ui.Fmt
import com.bitcoinai.analyst.ui.charts.MacdChart
import com.bitcoinai.analyst.ui.charts.PriceChart
import com.bitcoinai.analyst.ui.charts.RsiChart
import com.bitcoinai.analyst.ui.charts.VolumeChart
import com.bitcoinai.analyst.ui.components.BulletList
import com.bitcoinai.analyst.ui.components.MetricRow
import com.bitcoinai.analyst.ui.components.NoticeBanner
import com.bitcoinai.analyst.ui.components.Pill
import com.bitcoinai.analyst.ui.components.SectionCard
import com.bitcoinai.analyst.ui.components.SelectorRow
import com.bitcoinai.analyst.ui.theme.AppColors
import kotlin.math.min

@Composable
fun DashboardScreen(viewModel: DashboardViewModel) {
    val state by viewModel.state.collectAsState()
    val timeframes = Timeframe.entries
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Bitcoin AI Analyst", style = MaterialTheme.typography.headlineMedium, color = AppColors.TextPrimary)
                    Text("BTC/USDT spot · explainable market research", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                }
                if (state.loading) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                    Spacer(Modifier.width(8.dp))
                }
                IconButton(onClick = { viewModel.refresh() }, enabled = !state.loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh market data", tint = AppColors.Primary)
                }
            }
        }

        item {
            SelectorRow(
                options = timeframes.map { it.label },
                selectedIndex = timeframes.indexOf(state.timeframe),
                onSelect = { viewModel.selectTimeframe(timeframes[it]) },
                enabled = !state.loading,
            )
        }

        val snapshot = state.snapshot
        if (snapshot == null) {
            item {
                if (state.error != null) {
                    SectionCard(title = "Market data unavailable") {
                        Text(state.error ?: "", color = AppColors.Bearish, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Check the internet connection and try again. No fabricated data is shown.",
                            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                        )
                    }
                } else {
                    SectionCard(title = "Loading market data") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                            Text("Fetching public BTC/USDT data and computing indicators…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        } else {
            item { PriceCard(snapshot, state) }
            snapshot.candlesError?.takeIf { snapshot.candles.isNotEmpty() }?.let { err ->
                item { NoticeBanner("Live candles are unavailable (${err.take(140)}). Charts show cached candles from ${Fmt.dateTime(snapshot.candlesLastSuccessAt)}.", AppColors.Warning) }
            }
            item { ChartCard(snapshot, state.chartStatus) }
            item { ResearchCard(snapshot.assessment, snapshot.isStale) }
            item { ExplanationCard(snapshot.assessment) }
            item { RiskCard(snapshot.assessment) }
            item { TimeframeCard(snapshot.assessment) }
            item { SentimentCard(snapshot, state.loadedOnce) }
            item { IndicatorCard(snapshot.assessment) }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Educational research tool. No API keys, accounts, or real trading. " +
                        "Heuristic scores are not probabilities of profit and not financial advice.",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
                Text(
                    "Data: Binance public API and mirror, Kraken fallback, Coinbase fallback price, Alternative.me Fear & Greed.",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun PriceCard(snapshot: MarketSnapshot, state: DashboardUiState) {
    val ticker = snapshot.ticker
    val status = state.priceStatus
    SectionCard(title = "BTC/USDT spot price") {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                Fmt.price(ticker?.price),
                style = MaterialTheme.typography.headlineLarge,
                fontFamily = FontFamily.Monospace,
                color = AppColors.TextPrimary,
            )
            if (ticker?.changePercent24h != null) {
                Spacer(Modifier.width(10.dp))
                Text(
                    Fmt.signedPct(ticker.changePercent24h),
                    style = MaterialTheme.typography.titleMedium,
                    color = Fmt.changeColor(ticker.changePercent24h),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(status)
            Text(
                "${ticker?.source?.ifBlank { "public source" } ?: "no source"} · 24h",
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary,
                modifier = Modifier.weight(1f),
            )
        }
        val lastUpdate = state.lastPriceEventAt ?: snapshot.lastUpdated
        Text(
            "Last update: ${Fmt.dateTime(lastUpdate)} (${Fmt.time(lastUpdate)})" +
                if (state.lastPriceEventAt == null) " (${Fmt.ago(snapshot.lastUpdated, snapshot.fetchedAt)})" else "",
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextSecondary,
        )
        when {
            status == StreamStatus.CACHED && !snapshot.tickerLive -> NoticeBanner(
                "Live price is unavailable" + (snapshot.tickerError?.let { ": ${it.take(140)}" } ?: "") +
                    ". Showing the last cached price from ${Fmt.dateTime(snapshot.tickerLastSuccessAt)}.",
                AppColors.Warning,
            )
            status == StreamStatus.STALE || status == StreamStatus.RECONNECTING -> NoticeBanner(
                "Live price stream is ${status.label.lowercase()}. Showing the last received price" +
                    (state.lastPriceEventAt?.let { " from ${Fmt.time(it)}" } ?: "") + ".",
                AppColors.Warning,
            )
        }
        if (ticker != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MiniStat("24h high", Fmt.price(ticker.high24h), Modifier.weight(1f))
                MiniStat("24h low", Fmt.price(ticker.low24h), Modifier.weight(1f))
                MiniStat("24h volume", Fmt.compact(ticker.quoteVolume24h), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatusPill(status: StreamStatus) {
    val color = when (status) {
        StreamStatus.LIVE -> AppColors.Bullish
        StreamStatus.RECONNECTING -> AppColors.Primary
        StreamStatus.STALE -> AppColors.Warning
        StreamStatus.CACHED -> AppColors.Warning
    }
    Pill(status.label, color)
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = AppColors.TextSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = AppColors.TextPrimary)
    }
}

@Composable
private fun ChartCard(snapshot: MarketSnapshot, chartStatus: StreamStatus) {
    val assessment = snapshot.assessment
    val primary = assessment?.primary
    val candles = snapshot.candles
    SectionCard(
        title = "Price chart · ${snapshot.timeframe.label}",
        subtitle = if (snapshot.candlesSource != null) {
            "${candles.size} candles · ${snapshot.candlesSource} · last candle ${Fmt.dateTime(candles.lastOrNull()?.openTime)}"
        } else "Candles unavailable",
        trailing = { StatusPill(chartStatus) },
    ) {
        if (primary == null || candles.isEmpty()) {
            NoticeBanner(
                "Not enough candles for a full chart and analysis (need at least 30). " +
                    (snapshot.candlesError?.let { "Error: ${it.take(140)}" } ?: ""),
                AppColors.Warning,
            )
            return@SectionCard
        }
        val total = candles.size
        // While indicators recalculate after a new candle, the series can be shorter than the candles.
        val seriesTotal = minOf(
            total,
            primary.ema20Series.size,
            primary.ema50Series.size,
            primary.bbUpperSeries.size,
            primary.bbLowerSeries.size,
            primary.rsiSeries.size,
            primary.macdSeries.size,
            primary.macdSignalSeries.size,
            primary.macdHistSeries.size,
        )
        if (seriesTotal <= 0) {
            NoticeBanner("Indicator series are not available yet.", AppColors.Warning)
            return@SectionCard
        }
        val take = min(120, seriesTotal)
        val from = seriesTotal - take
        val slice = candles.subList(total - take, total)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendDot("EMA 20", AppColors.Primary)
            LegendDot("EMA 50", AppColors.Secondary)
            LegendDot("BB 20,2", AppColors.Neutral)
        }
        PriceChart(
            candles = slice,
            ema20 = primary.ema20Series.copyOfRange(from, seriesTotal),
            ema50 = primary.ema50Series.copyOfRange(from, seriesTotal),
            bbUpper = primary.bbUpperSeries.copyOfRange(from, seriesTotal),
            bbLower = primary.bbLowerSeries.copyOfRange(from, seriesTotal),
        )
        Text("Volume", style = MaterialTheme.typography.labelMedium, color = AppColors.TextSecondary)
        VolumeChart(slice)
        Text(
            "RSI (14) · ${Fmt.num(primary.rsi, 1)}",
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.TextSecondary,
        )
        RsiChart(primary.rsiSeries.copyOfRange(from, seriesTotal))
        Text(
            "MACD (12, 26, 9) · ${Fmt.num(primary.macd, 1)} / signal ${Fmt.num(primary.macdSignal, 1)}",
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.TextSecondary,
        )
        MacdChart(
            macd = primary.macdSeries.copyOfRange(from, seriesTotal),
            signal = primary.macdSignalSeries.copyOfRange(from, seriesTotal),
            histogram = primary.macdHistSeries.copyOfRange(from, seriesTotal),
        )
    }
}

@Composable
private fun LegendDot(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(8.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = AppColors.TextSecondary)
    }
}

@Composable
private fun ResearchCard(assessment: ResearchAssessment?, isStale: Boolean) {
    if (assessment == null) {
        SectionCard(title = "Research assessment") {
            Text("Analysis appears when enough candles have loaded.", color = AppColors.TextSecondary)
        }
        return
    }
    val biasColor = Fmt.biasColor(assessment.bias)
    SectionCard(
        title = "Research assessment",
        subtitle = "Explainable rule-based engine · no machine learning",
        trailing = { Pill(assessment.bias.label.uppercase(), biasColor, filled = true) },
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                assessment.score.toString(),
                style = MaterialTheme.typography.headlineLarge,
                fontFamily = FontFamily.Monospace,
                color = biasColor,
            )
            Spacer(Modifier.width(6.dp))
            Text("/ 100 research score", style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary, modifier = Modifier.padding(bottom = 4.dp))
        }
        LinearProgressIndicator(
            progress = { assessment.score / 100f },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)),
            color = biasColor,
            trackColor = AppColors.SurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 · Bearish", style = MaterialTheme.typography.labelSmall, color = AppColors.Bearish)
            Text("50 · Neutral", style = MaterialTheme.typography.labelSmall, color = AppColors.Neutral)
            Text("100 · Bullish", style = MaterialTheme.typography.labelSmall, color = AppColors.Bullish)
        }
        MetricRow("Confidence (factor agreement × data quality)", "${assessment.confidence}%")
        MetricRow("Data quality", "${assessment.dataQuality} / 100")
        if (isStale) {
            NoticeBanner("Some inputs are cached or older than expected. Check the update timestamps above.", AppColors.Warning)
        }
        Text(
            "The score is a weighted summary of rule-based factors. It is not a probability of profit or a trading instruction.",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
        if (assessment.supporting.isNotEmpty()) {
            Text("Supporting evidence", style = MaterialTheme.typography.titleSmall, color = AppColors.Bullish)
            BulletList(assessment.supporting.take(3), AppColors.Bullish)
        }
        if (assessment.contradicting.isNotEmpty()) {
            Text("Contradicting evidence", style = MaterialTheme.typography.titleSmall, color = AppColors.Bearish)
            BulletList(assessment.contradicting.take(3), AppColors.Bearish)
        }
    }
}

@Composable
private fun ExplanationCard(assessment: ResearchAssessment?) {
    if (assessment == null) return
    SectionCard(title = "How this was generated", subtitle = ResearchAssessment.METHOD) {
        Text(assessment.explanation, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextPrimary)
        Text("Generated ${Fmt.dateTimeFull(assessment.generatedAt)}", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
    }
}

@Composable
private fun RiskCard(assessment: ResearchAssessment?) {
    if (assessment == null) return
    SectionCard(title = "Risk factors") {
        BulletList(assessment.riskFactors, AppColors.Warning)
    }
}

@Composable
private fun TimeframeCard(assessment: ResearchAssessment?) {
    if (assessment == null) return
    SectionCard(title = "Multi-timeframe confirmation", subtitle = "Trend direction per timeframe from EMA alignment and slope") {
        if (assessment.timeframes.isEmpty()) {
            Text("No additional timeframe data available.", color = AppColors.TextSecondary)
        }
        assessment.timeframes.forEach { tf ->
            val color = when (tf.direction) {
                TrendDirection.STRONG_UP, TrendDirection.UP -> AppColors.Bullish
                TrendDirection.DOWN, TrendDirection.STRONG_DOWN -> AppColors.Bearish
                TrendDirection.SIDEWAYS -> AppColors.Neutral
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tf.timeframe.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(40.dp), color = AppColors.TextPrimary)
                Text(tf.direction.label, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
                Text("RSI ${Fmt.num(tf.rsi, 1)}", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary, fontFamily = FontFamily.Monospace)
            }
        }
        Text(
            "Timeframes use the most recent cached or live candles for 15m, 1H, 4H and 1D.",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
    }
}

@Composable
private fun SentimentCard(snapshot: MarketSnapshot, loadedOnce: Boolean) {
    val s = snapshot.sentiment
    SectionCard(
        title = "Market sentiment",
        subtitle = "Alternative.me Fear & Greed Index (0 = extreme fear, 100 = extreme greed)",
        trailing = {
            when {
                s == null -> Pill("UNAVAILABLE", AppColors.Neutral)
                snapshot.sentimentLive -> Pill("LIVE", AppColors.Bullish)
                else -> Pill("CACHED", AppColors.Warning)
            }
        },
    ) {
        if (s == null) {
            Text(
                "Sentiment feed unavailable" + (snapshot.sentimentError?.let { ": ${it.take(140)}" } ?: "") + ".",
                style = MaterialTheme.typography.bodyMedium, color = AppColors.Warning,
            )
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(s.value.toString(), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, color = sentimentColor(s.value))
            Spacer(Modifier.width(10.dp))
            Text(s.label, style = MaterialTheme.typography.titleMedium, color = AppColors.TextPrimary)
        }
        LinearProgressIndicator(
            progress = { s.value / 100f },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)),
            color = sentimentColor(s.value),
            trackColor = AppColors.SurfaceVariant,
        )
        Text(
            "Reading time: ${Fmt.dateTimeFull(s.timestamp)} · fetched ${Fmt.dateTime(s.fetchedAt)}" +
                (if (!snapshot.sentimentLive) " (cached)" else ""),
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
        Text(
            "Sentiment is used as contrarian context at extremes and has a small weight in the research score.",
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
    }
}

private fun sentimentColor(value: Int) = when {
    value < 25 -> AppColors.Bearish
    value < 45 -> AppColors.Warning
    value <= 55 -> AppColors.Neutral
    value <= 75 -> AppColors.Bullish
    else -> AppColors.Primary
}

@Composable
private fun IndicatorCard(assessment: ResearchAssessment?) {
    val p = assessment?.primary ?: return
    SectionCard(title = "Technical indicators · ${p.timeframe.label}", subtitle = "${p.candleCount} candles analysed") {
        IndicatorGroup("Trend & volatility")
        MetricRow("Trend", p.trend.direction.label, trendColor(p.trend.direction))
        MetricRow("Trend score", "${p.trend.score} / 4 (strength ${p.trend.strength})")
        MetricRow("ADX (14)", Fmt.num(p.adx, 1))
        MetricRow("+DI / -DI", "${Fmt.num(p.plusDi, 1)} / ${Fmt.num(p.minusDi, 1)}")
        MetricRow("ATR (14)", Fmt.num(p.atr, 2))
        MetricRow("ATR % of price", Fmt.pct(p.atrPct))
        MetricRow("Volatility regime", p.volatilityRegime.label)
        MetricRow("Realised volatility (annualised)", Fmt.pct(p.realizedVolPct, 1))
        MetricRow("Bollinger bandwidth", Fmt.pct(p.bandwidthPct))
        IndicatorGroup("Momentum")
        MetricRow("RSI (14)", Fmt.num(p.rsi, 1))
        MetricRow("Stochastic RSI K / D", "${Fmt.num(p.stochRsiK, 1)} / ${Fmt.num(p.stochRsiD, 1)}")
        MetricRow("MACD (12, 26, 9)", Fmt.num(p.macd, 1))
        MetricRow("MACD signal", Fmt.num(p.macdSignal, 1))
        MetricRow("MACD histogram", Fmt.signedNum(p.macdHistogram, 1), Fmt.changeColor(p.macdHistogram))
        IndicatorGroup("Moving averages")
        MetricRow("EMA 9 / 20", "${Fmt.num(p.ema9, 0)} / ${Fmt.num(p.ema20, 0)}")
        MetricRow("EMA 50 / 100", "${Fmt.num(p.ema50, 0)} / ${Fmt.num(p.ema100, 0)}")
        MetricRow("EMA 200", Fmt.num(p.ema200, 0))
        MetricRow("SMA 20 / 50", "${Fmt.num(p.sma20, 0)} / ${Fmt.num(p.sma50, 0)}")
        IndicatorGroup("Bollinger Bands (20, 2)")
        MetricRow("Upper / Middle", "${Fmt.num(p.bbUpper, 0)} / ${Fmt.num(p.bbMiddle, 0)}")
        MetricRow("Lower", Fmt.num(p.bbLower, 0))
        IndicatorGroup("Volume")
        MetricRow("Last candle volume", Fmt.compact(p.volume))
        MetricRow("20-bar average volume", Fmt.compact(p.volumeSma20))
        MetricRow("Volume ratio", Fmt.num(p.volumeRatio, 2) + "x", if (p.volumeRatio.isFinite() && p.volumeRatio >= 1.5) AppColors.Primary else AppColors.TextPrimary)
        IndicatorGroup("Support & resistance (swing pivots)")
        if (p.resistances.isEmpty() && p.supports.isEmpty()) {
            Text("No confirmed pivot levels near price.", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
        }
        p.resistances.reversed().forEach { level ->
            MetricRow("Resistance", "${Fmt.num(level.price, 0)} (${level.touches} touches)", AppColors.Bearish)
        }
        p.supports.forEach { level ->
            MetricRow("Support", "${Fmt.num(level.price, 0)} (${level.touches} touches)", AppColors.Bullish)
        }
    }
}

@Composable
private fun IndicatorGroup(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = AppColors.Primary, modifier = Modifier.padding(top = 6.dp))
}

private fun trendColor(direction: TrendDirection) = when (direction) {
    TrendDirection.STRONG_UP, TrendDirection.UP -> AppColors.Bullish
    TrendDirection.DOWN, TrendDirection.STRONG_DOWN -> AppColors.Bearish
    TrendDirection.SIDEWAYS -> AppColors.Neutral
}
