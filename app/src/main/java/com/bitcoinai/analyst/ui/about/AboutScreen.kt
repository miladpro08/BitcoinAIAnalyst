package com.bitcoinai.analyst.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.bitcoinai.analyst.BuildConfig
import com.bitcoinai.analyst.data.SourceInfo
import com.bitcoinai.analyst.ui.Fmt
import com.bitcoinai.analyst.ui.components.BulletList
import com.bitcoinai.analyst.ui.components.NoticeBanner
import com.bitcoinai.analyst.ui.components.Pill
import com.bitcoinai.analyst.ui.components.SectionCard
import com.bitcoinai.analyst.ui.theme.AppColors

@Composable
fun AboutScreen(viewModel: AboutViewModel) {
    val state by viewModel.state.collectAsState()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Data & about", style = MaterialTheme.typography.headlineMedium, color = AppColors.TextPrimary)
            Text(
                "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · Android 8.0+ (optimised for Android 11 and newer)",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }

        item {
            SectionCard(
                title = "Data sources & cache",
                subtitle = "Keyless public endpoints. Cached data is stored in a local Room database.",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                        OutlinedButton(onClick = { viewModel.refresh() }, enabled = !state.loading) { Text("Refresh") }
                    }
                },
            ) {
                Text("Cached candles: ${state.cachedCandles}", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = AppColors.TextPrimary)
                if (state.sources.isEmpty()) {
                    Text("No source has succeeded yet. Load the dashboard with an internet connection.", style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary)
                }
                state.sources.forEach { SourceRow(it) }
                state.message?.let { NoticeBanner(it, if (state.messageIsError) AppColors.Bearish else AppColors.Bullish) }
                OutlinedButton(onClick = { viewModel.clearCache() }, enabled = !state.loading && state.cachedCandles > 0) {
                    Text("Clear market cache")
                }
                Text(
                    "Clearing the cache removes stored candles and timestamps. Alert rules and the paper portfolio stay on this device.",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
            }
        }

        item {
            SectionCard(title = "Free public endpoints used") {
                BulletList(
                    listOf(
                        "Binance public REST API (api.binance.com): BTC/USDT ticker and klines. No API key.",
                        "Binance public data mirror (data-api.binance.vision): automatic fallback when the main host is blocked or rate-limited.",
                        "Kraken public OHLC (api.kraken.com): candle fallback with limited depth (up to 720 candles).",
                        "Coinbase spot price (api.coinbase.com): price fallback when Binance ticker endpoints fail.",
                        "Alternative.me Fear & Greed Index (api.alternative.me): daily sentiment reading.",
                    ),
                    AppColors.Primary,
                )
                Text(
                    "All requests have connect/read timeouts and bounded retry with backoff. HTTP 429 rate-limit replies are retried only a limited number of times, then the app falls back or shows cached data with its timestamp.",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
            }
        }

        item {
            SectionCard(title = "How the analysis works", subtitle = "Explainable, rule-based, on-device") {
                Text(
                    "The analysis engine combines RSI, EMA/SMA, MACD, Bollinger Bands, ATR, ADX, Stochastic RSI, volume analysis, support/resistance pivots, " +
                        "trend detection, volatility regime, multi-timeframe confirmation, Fear & Greed sentiment and historical base rates. " +
                        "Every factor has a fixed weight and a readable evidence sentence. The weighted sum becomes the research score (0-100, 50 = balanced).",
                    style = MaterialTheme.typography.bodyMedium, color = AppColors.TextPrimary,
                )
                Text(
                    "No machine-learning model is bundled. The app deliberately does not use paid or cloud AI APIs, so the app works offline for analysis of cached data. " +
                        "A local large-language model was not integrated because no free model can run reliably and quickly on low-resource Android devices. " +
                        "Explanations are generated from rule-based templates and indicator values, and are labelled as such. The research score is not a probability of profit.",
                    style = MaterialTheme.typography.bodyMedium, color = AppColors.TextPrimary,
                )
            }
        }

        item {
            SectionCard(title = "Privacy, security & limits") {
                BulletList(
                    listOf(
                        "Permissions: INTERNET (public market data) and POST_NOTIFICATIONS (optional alerts only).",
                        "No accounts, no login, no exchange credentials, no API keys in the app or the source code.",
                        "No analytics, tracking, advertising or third-party SDKs. No personal data is collected or sent.",
                        "Candles, alert rules, alert history and the simulated portfolio are stored only in a local database on this device. Backups are disabled.",
                        "The app cannot place real orders. Paper trading and backtests are simulations.",
                        "External JSON is validated (ranges, ordering, finite values) before use; invalid rows are rejected and never shown as live data.",
                    ),
                    AppColors.Secondary,
                )
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("RESEARCH ONLY", AppColors.Warning)
                Text("Not financial advice.", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun SourceRow(info: SourceInfo) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(info.label, style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
            if (info.lastSuccessAt != null && info.lastSuccessAt > 0L) {
                Pill("OK", AppColors.Bullish)
            } else {
                Pill("NO DATA", AppColors.Neutral)
            }
        }
        Text(
            "Last success: ${Fmt.dateTimeFull(info.lastSuccessAt)}" +
                (info.source?.takeIf { it.isNotBlank() }?.let { " · source: $it" } ?: "") +
                (info.candleCount?.let { " · cached candles: $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
        )
        if (!info.lastError.isNullOrBlank()) {
            Text(
                "Last error: ${info.lastError.take(220)}",
                style = MaterialTheme.typography.bodySmall, color = AppColors.Warning,
            )
        }
    }
}
