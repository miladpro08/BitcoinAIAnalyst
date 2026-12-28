# Bitcoin AI Analyst

A free, keyless Android research app for BTC/USDT. It combines a transparent technical/statistical analysis engine with historical backtesting, a simulated (paper) portfolio and optional local alerts. Kotlin + Jetpack Compose (Material 3) + Room + Coroutines + WorkManager.

> **Research only.** The research score is a weighted, rule-based summary. It is not a probability of profit, not a forecast, and not financial advice. The app never places real orders and needs no exchange account.

## Features

- **Live market data (no API keys):** Binance public WebSocket streams for the BTC/USDT price (`btcusdt@ticker`) and the selected chart timeframe (`btcusdt@kline_<interval>`) keep the dashboard live. The forming candle is updated in place, closed candles trigger a new indicator calculation, and the UI updates are throttled (about 300 ms, latest price always kept). Connection status is shown as LIVE, RECONNECTING, STALE or CACHED with the last update time. If streaming is unavailable, the app falls back to the existing REST snapshot and cache without relabelling them as live. REST sources: Binance public REST API as primary, the official Binance public data mirror (`data-api.binance.vision`), Kraken public OHLC as candle fallback, Coinbase spot as price fallback, and Alternative.me Fear & Greed for sentiment.
- **Intervals:** 1m, 5m, 15m, 1H, 4H, 1D (subject to source depth; Kraken fallback is limited to the latest 720 candles).
- **Dashboard:** BTC/USDT price, 24h change, candlestick chart with EMA 20/50 and Bollinger Bands, volume, RSI(14) and MACD(12,26,9) panels, sentiment gauge, research score, confidence, data quality, supporting/contradicting evidence, risk factors and a readable "how this was generated" explanation.
- **Indicators:** SMA, EMA (9/20/50/100/200), RSI(14) with Wilder smoothing, MACD + signal + histogram, Bollinger Bands (20, 2), ATR(14), ADX(14) with +DI/-DI, Stochastic RSI (14/14/3/3), volume ratio, swing-pivot support/resistance, trend detection, volatility regime and realised volatility, multi-timeframe confirmation.
- **Hybrid analysis engine:** weighted, explainable factors for trend, RSI momentum, MACD, Stochastic RSI, volume, price structure, Fear & Greed, multi-timeframe trend and historical conditional base rates. Every factor shows its stance, weight and evidence text.
- **Historical data and backtesting:** load a date range for a timeframe (30D/90D/180D/1Y presets, up to 3,000 candles per range), inspect stored candles, then backtest strategies with configurable fees, slippage and starting capital. Trades execute at the **next candle open** after a close-based signal (no look-ahead). Results include total return, buy & hold benchmark, max drawdown, win/loss statistics, average/best/worst trade, profit factor, fees paid, exposure, equity curve and closed-trade list. A "Compare all" action runs every strategy configuration on the same data.
- **Paper trading:** fully simulated spot portfolio (default 10,000 virtual USDT). Market buys/sells use the latest public reference price with a fixed fee (0.10%) and slippage (0.05%) assumption. Shows cash, BTC position, average cost, realised/unrealised P&L, win rate and transaction history. Reset with any starting balance from 10 to 10,000,000.
- **Alerts:** optional local notifications for large 24h price moves, RSI thresholds, EMA 20/50 crossovers, MACD histogram flips, unusual volume, high volatility and research-assessment changes. Each rule can be enabled/disabled, thresholds are adjustable, crossing logic plus per-type cooldowns prevent notification spam. Background checks run about every 15 minutes via WorkManager (network required; Android may delay them).
- **Reliability & privacy:** timeouts and bounded retry with backoff; cached data is always labelled **CACHED** with its timestamp and is never mixed up with live data; unavailable sources are named with the error; external JSON is validated before use. Permissions: `INTERNET` and `POST_NOTIFICATIONS` only. No accounts, no API keys, no analytics, no tracking, backups disabled, no real trading.

## Offline AI / "AI" labelling

The app is named "Bitcoin AI Analyst", but the analysis engine is deliberately **rule-based and explainable**. No machine-learning model and no cloud AI service are bundled or called. A local large-language model was investigated and rejected for this release: it cannot run fast or reliably on low-end Android 11 devices, and cloud AI would add keys, cost or accounts. The explanation text is generated from rule-based templates and real indicator values, and the UI labels it "Explainable rule-based engine (no machine learning)".

## Architecture

```
app/src/main/java/com/bitcoinai/analyst/
├── AnalystApp.kt              Application + manual DI container (AppContainer)
├── MainActivity.kt
├── core/Models.kt             Timeframe, Candle, Ticker, Sentiment, Sourced
├── data/
│   ├── remote/                Http.kt (timeouts/retry), MarketParsers.kt, MarketApi.kt
│   ├── live/                  WebSocket client (OkHttp), stream parsers, candle merge, reconnect backoff, status rules
│   ├── local/                 Room entities, DAOs, AppDatabase
│   ├── MarketRepository.kt    Network-first loader with Room cache fallback + data status
│   └── PaperRepository.kt     Room-backed simulated portfolio
├── analysis/                  Indicators.kt, TechnicalAnalysis.kt, HistoricalStats.kt, HybridAnalyzer.kt
├── backtest/Backtest.kt       Strategy specs, signals, BacktestEngine, metrics
├── paper/PaperTrading.kt      Deterministic paper-trading engine
├── alerts/                    AlertModels.kt (types, state, evaluator), AlertManager.kt, AlertWorker.kt
└── ui/
    ├── theme/, components/, charts/ (Compose Canvas charts)
    ├── dashboard/             DashboardScreen + DashboardViewModel
    ├── backtest/              BacktestScreen + BacktestViewModel (history + backtest)
    ├── paper/                 PaperScreen + PaperViewModel
    ├── alerts/                AlertsScreen + AlertsViewModel
    ├── about/                 AboutScreen + AboutViewModel (sources, cache, method, privacy)
    ├── AnalystViewModelFactory.kt, AppRoot.kt, UiFormat.kt
```

Analysis, backtest, paper and alert-evaluation logic are pure Kotlin with no Android dependencies, so they are unit-tested on the JVM. Room, repository caching and alert persistence are tested with Robolectric.

## Requirements

- JDK 17
- Android SDK with Platform 35 and Build-Tools 35.0.0 (`ANDROID_HOME` set, or `sdk.dir` in `local.properties`)
- Android device/emulator with Android 8.0 (API 26) or newer; optimised for Android 11+

## Build

```bash
./gradlew assembleDebug          # debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # JVM unit tests (JUnit4 + Robolectric)
./gradlew assembleDebug testDebugUnitTest
```

The Gradle wrapper (`./gradlew`) pins Gradle 8.11.1. The first build downloads dependencies from Google Maven and Maven Central.

## Test coverage

`app/src/test/java/com/bitcoinai/analyst/` contains (version 2.0.2 adds live-stream and dashboard tests):

| File | Covers |
| --- | --- |
| `IndicatorsTest.kt` | SMA, EMA, RSI (Wilder, edge cases), MACD, Bollinger, ATR, ADX, Stochastic RSI, volatility, slope, percentile, pivot levels, trend detection, snapshot validation |
| `HybridAnalyzerTest.kt` | Bullish/bearish/neutral outcomes, sentiment effect, missing/stale data quality, bounded scores, weighted-score reconstruction, historical forward statistics |
| `MarketParsersTest.kt` | Binance klines/ticker, Coinbase spot, Kraken OHLC, Fear & Greed parsing; invalid, truncated, empty, future and error payloads |
| `MarketApiTest.kt` | Primary host → mirror → Kraken fallback chain, ticker fallbacks, error messages, range fetch bounds |
| `LiveMarketTest.kt` | WebSocket ticker/kline message parsing (raw, wrapped, malformed, wrong symbol/timeframe), in-place forming-candle merge, closed-candle finalisation, chart-limit trimming, ignored out-of-order data, exponential reconnect backoff, LIVE/STALE/RECONNECTING/CACHED status rules |
| `MarketStreamClientTest.kt` | Connect and message delivery, socket close on cancel, exponential reconnect backoff with reset after data, host rotation, connect timeout, no duplicate connections per stream, malformed frames |
| `DashboardViewModelTest.kt` | Live price updates with REST 24h fields kept, throttled UI emissions, forming-candle updates without recalculation, recalculation on candle close, append within limit, STALE detection, REST/cache fallback that is never labelled LIVE, timeframe switch and socket cleanup on ViewModel clear |
| `BacktestTest.kt` | No look-ahead execution (next-open fills), fees/slippage impact, equity vs trades consistency, RSI reversion on a V-shaped series, gaps/invalid candles, bad configs |
| `PaperTradingTest.kt` | Buy/sell math with fees and slippage, average cost, realised/unrealised P&L, stats, rejection of invalid or unaffordable orders |
| `AlertEvaluatorTest.kt` | Crossing logic for each alert type, cooldowns, disabled rules, NaN handling, threshold clamping, state JSON round-trip |
| `DatabaseTest.kt` (Robolectric) | Room CRUD/pruning, paper repository, alert settings/events, live market load and persistence, cache fallback without faking live data, offline/empty-source handling, history cache fallback, cache clearing, alert manager defaults/baseline |
| `AppSmokeTest.kt` (Robolectric + Compose UI test) | Starts the real `MainActivity` and `AnalystApp` container, checks the dashboard header renders and visits every bottom-navigation tab (Dashboard, Backtest, Paper, Alerts, About) without crashing |

## Limitations and notes

- **No release APK is committed.** A release build needs a private signing key; the repository ships the debug APK in GitHub Releases and CI builds the debug APK on every push. To build a signed release, add your own keystore via `signingConfigs` and keep it out of version control.
- **Binance availability depends on region.** Some regions block `api.binance.com` or `stream.binance.com`; the REST client then uses the official public data mirror, then Kraken/Coinbase fallbacks. The WebSocket client tries `stream.binance.com:9443`, then `data-stream.binance.vision`, then `stream.binance.com:443`, and reconnects with exponential backoff. When streaming is unavailable, REST and cached data stay visible and are never marked LIVE. When everything is unreachable, cached data is shown clearly marked as cached with its timestamp.
- **History depth is capped** at 3,000 candles per loaded range and 6,000 stored candles per timeframe to stay light on low-resource devices. The Kraken fallback returns at most 720 candles.
- **Backtests are simplified:** long-only spot, all-in (or fixed fraction) sizing, next-open fills, no order-book impact, no funding, no taxes, no partial fills. Gaps and open positions at the end are reported.
- **Paper fills are simulated** from the last public reference price, not from exchange execution. The paper price can be cached when offline and is labelled as such.
- **Alerts depend on Android background scheduling.** WorkManager periodic work is 15 minutes minimum, needs network, and can be delayed by battery optimisation. Alerts are crossing-based and cooldown-limited by design.
- **No on-device LLM.** See the "Offline AI" section above.

## Disclaimer

This application is for education and research. Cryptocurrency markets are volatile. Nothing in this app is financial advice. Do not trade with money you cannot afford to lose.
