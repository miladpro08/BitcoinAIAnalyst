# Bitcoin AI Analyst

Android research dashboard for BTC/USDT using free public market-data endpoints. Kotlin + Jetpack Compose; RSI(14), EMA(20/50/200), MACD and explainable indicator scoring; optional Fear & Greed context. No API keys, cloud service, exchange credentials, or live trading.

This is an early development baseline, not a validated trading system. Scores are heuristic indicators, not probabilities or trading instructions. Fees, slippage, liquidity, funding, market regimes and data quality are not yet modeled. Treat BUY/SELL/HOLD labels as educational research labels only.

Build: `gradle assembleDebug` (JDK 17 + Android SDK). GitHub Actions builds a debug APK on pushes to main.