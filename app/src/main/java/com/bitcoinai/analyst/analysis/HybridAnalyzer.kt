package com.bitcoinai.analyst.analysis

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Timeframe
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

enum class MarketBias(val label: String) {
    BULLISH("Bullish"), NEUTRAL("Neutral"), BEARISH("Bearish")
}

enum class FactorCategory(val label: String) {
    TREND("Trend"),
    MOMENTUM("Momentum (RSI)"),
    MACD("MACD"),
    STOCHASTIC("Stochastic RSI"),
    VOLUME("Volume"),
    STRUCTURE("Price structure"),
    SENTIMENT("Market sentiment"),
    MULTI_TIMEFRAME("Multi-timeframe"),
    HISTORICAL("Historical statistics"),
}

/** One transparent input to the research score. [stance] is -1 (bearish) to +1 (bullish). */
data class FactorEvidence(
    val name: String,
    val category: FactorCategory,
    val stance: Double,
    val weight: Double,
    val evidence: String,
    val available: Boolean = true,
) {
    val contribution: Double get() = stance * weight
}

data class TimeframeConfirmation(
    val timeframe: Timeframe,
    val direction: TrendDirection,
    val stance: Double,
    val rsi: Double,
    val summary: String,
)

data class ResearchAssessment(
    val bias: MarketBias,
    val score: Int,
    val confidence: Int,
    val dataQuality: Int,
    val factors: List<FactorEvidence>,
    val supporting: List<String>,
    val contradicting: List<String>,
    val riskFactors: List<String>,
    val timeframes: List<TimeframeConfirmation>,
    val primary: TechnicalSnapshot,
    val historicalStat: HistoricalStats.ForwardStat?,
    val explanation: String,
    val generatedAt: Long,
    val method: String = METHOD,
) {
    companion object {
        const val METHOD = "Explainable rule-based hybrid engine (no machine learning)"
    }
}

data class AnalysisInput(
    val primaryTimeframe: Timeframe,
    val candlesByTimeframe: Map<Timeframe, List<Candle>>,
    val sentiment: Sentiment?,
    val now: Long,
)

/**
 * Transparent hybrid research engine.
 *
 * It combines technical indicators, price structure, volume, volatility, sentiment,
 * multi-timeframe confirmation and historical base rates into one weighted research score.
 * Every factor has an explicit weight and a readable evidence string.
 *
 * The score is a heuristic research summary, NOT a probability of profit or a trading signal.
 */
object HybridAnalyzer {

    const val WEIGHT_TREND = 22.0
    const val WEIGHT_MULTI_TIMEFRAME = 15.0
    const val WEIGHT_MACD = 12.0
    const val WEIGHT_MOMENTUM = 10.0
    const val WEIGHT_STRUCTURE = 10.0
    const val WEIGHT_VOLUME = 8.0
    const val WEIGHT_HISTORICAL = 7.0
    const val WEIGHT_SENTIMENT = 6.0
    const val WEIGHT_STOCHASTIC = 5.0

    private val mtfWeights = mapOf(
        Timeframe.D1 to 0.35,
        Timeframe.H4 to 0.30,
        Timeframe.H1 to 0.20,
        Timeframe.M15 to 0.15,
    )

    /** Returns null when the primary timeframe has fewer than [TechnicalAnalysis.MIN_CANDLES] valid candles. */
    fun analyze(input: AnalysisInput): ResearchAssessment? {
        val primaryCandles = input.candlesByTimeframe[input.primaryTimeframe]
            ?.filter { it.isValid() }?.sortedBy { it.openTime }?.distinctBy { it.openTime }
            ?: return null
        val snap = TechnicalAnalysis.snapshot(input.primaryTimeframe, primaryCandles) ?: return null
        val dataNotes = ArrayList<String>()
        var quality = 100

        // --- Multi-timeframe confirmation ---
        val confirmations = ArrayList<TimeframeConfirmation>()
        val mtfTfs = LinkedHashSet<Timeframe>().apply {
            addAll(listOf(Timeframe.D1, Timeframe.H4, Timeframe.H1, Timeframe.M15))
            if (input.primaryTimeframe !in this) add(input.primaryTimeframe)
        }
        for (tf in mtfTfs) {
            val candles = input.candlesByTimeframe[tf]?.filter { it.isValid() }?.sortedBy { it.openTime }?.distinctBy { it.openTime }
            val tfSnap = if (candles == null || candles.size < TechnicalAnalysis.MIN_CANDLES) null
            else TechnicalAnalysis.snapshot(tf, candles)
            if (tfSnap == null) {
                val penalty = when (tf) { Timeframe.D1 -> 15; Timeframe.H4 -> 10; Timeframe.H1 -> 10; else -> 5 }
                quality -= penalty
                dataNotes += "No ${tf.label} data available for multi-timeframe confirmation."
                continue
            }
            val stance = tfSnap.trend.score / 4.0
            val rsiText = if (tfSnap.rsi.isFinite()) "RSI ${fmt(tfSnap.rsi, 1)}" else "RSI n/a"
            confirmations += TimeframeConfirmation(
                timeframe = tf,
                direction = tfSnap.trend.direction,
                stance = stance,
                rsi = tfSnap.rsi,
                summary = "${tf.label}: ${tfSnap.trend.direction.label} ($rsiText)",
            )
        }
        // Confirmation needs at least one timeframe other than the primary one.
        val availableMtf = confirmations.filter { it.timeframe in mtfWeights && it.timeframe != input.primaryTimeframe }
        val mtfRegex = if (availableMtf.isEmpty()) Double.NaN else {
            var wSum = 0.0; var sSum = 0.0
            for (c in availableMtf) { val w = mtfWeights.getValue(c.timeframe); wSum += w; sSum += w * c.stance }
            sSum / wSum
        }

        // --- Primary data quality ---
        if (primaryCandles.size < 200) {
            quality -= 15
            dataNotes += "Only ${primaryCandles.size} ${input.primaryTimeframe.label} candles: EMA 200 and long-term structure are limited."
        }
        if (primaryCandles.size < 60) quality -= 15
        val freshness = input.now - primaryCandles.last().openTime
        if (freshness > input.primaryTimeframe.millis * 3) {
            quality -= 15
            dataNotes += "Latest ${input.primaryTimeframe.label} candle is older than expected (cached data)."
        }
        if (input.sentiment == null) {
            quality -= 10
            dataNotes += "Fear & Greed sentiment is unavailable; the sentiment factor was left out."
        }
        quality = quality.coerceIn(0, 100)

        val factors = ArrayList<FactorEvidence>()
        val closes = DoubleArray(primaryCandles.size) { primaryCandles[it].close }

        // 1. Trend (EMA alignment, long-term EMA, EMA50 slope)
        val trendStance = (snap.trend.score / 4.0).coerceIn(-1.0, 1.0)
        factors += FactorEvidence(
            name = "Trend structure",
            category = FactorCategory.TREND,
            stance = trendStance,
            weight = WEIGHT_TREND,
            evidence = buildString {
                append(snap.trend.direction.label)
                append(". ")
                append(snap.trend.reasons.joinToString(" "))
                if (snap.adx.isFinite()) append(" ADX is ${fmt(snap.adx, 1)}.")
            }.trim(),
        )

        // 2. RSI momentum
        if (snap.rsi.isFinite()) {
            val r = snap.rsi
            val stance: Double
            val text: String
            when {
                r >= 70.0 -> { stance = -0.25; text = "RSI is ${fmt(r, 1)} (overbought). Trend followers see strength, but the risk of a pullback is elevated." }
                r >= 55.0 -> { stance = 0.55; text = "RSI is ${fmt(r, 1)}, above the midline and below overbought: momentum leans positive without being stretched." }
                r > 45.0 -> { stance = 0.0; text = "RSI is ${fmt(r, 1)}, near the middle of its range: no directional edge from RSI." }
                r > 30.0 -> { stance = -0.55; text = "RSI is ${fmt(r, 1)}, below the midline but above oversold: momentum leans negative." }
                else -> { stance = 0.25; text = "RSI is ${fmt(r, 1)} (oversold). A rebound is possible, but it is not confirmed by price yet." }
            }
            factors += FactorEvidence("RSI momentum", FactorCategory.MOMENTUM, stance, WEIGHT_MOMENTUM, text)
        } else {
            factors += FactorEvidence("RSI momentum", FactorCategory.MOMENTUM, 0.0, WEIGHT_MOMENTUM, "RSI is not available (insufficient data).", available = false)
        }

        // 3. MACD
        if (snap.macd.isFinite() && snap.macdSignal.isFinite() && snap.macdHistogram.isFinite()) {
            val hist = snap.macdHistogram
            val prevHist = prevValid(snap.macdHistSeries, snap.macdHistSeries.lastIndex - 1)
            val histChange = if (prevHist != null) hist - prevHist else 0.0
            val stance = (0.45 * sign(hist) + 0.25 * sign(histChange) + 0.30 * sign(snap.macd)).coerceIn(-1.0, 1.0)
            val text = "MACD (${fmt(snap.macd, 1)}) is ${if (snap.macd > snap.macdSignal) "above" else "below"} its signal " +
                "(${fmt(snap.macdSignal, 1)}), the histogram is ${if (hist >= 0) "positive" else "negative"} " +
                "and ${if (abs(histChange) < 1e-9) "flat" else if (sign(histChange) == sign(hist)) "expanding" else "contracting"}."
            factors += FactorEvidence("MACD momentum", FactorCategory.MACD, stance, WEIGHT_MACD, text)
        } else {
            factors += FactorEvidence("MACD momentum", FactorCategory.MACD, 0.0, WEIGHT_MACD, "MACD is not available (insufficient data).", available = false)
        }

        // 4. Stochastic RSI (short-term timing, small weight)
        if (snap.stochRsiK.isFinite()) {
            val k = snap.stochRsiK
            val d = snap.stochRsiD
            val stance: Double
            val text: String
            when {
                k >= 80.0 -> { stance = -0.55; text = "Stochastic RSI K is ${fmt(k, 1)} (overbought zone): short-term timing risk to the downside." }
                k <= 20.0 -> { stance = 0.55; text = "Stochastic RSI K is ${fmt(k, 1)} (oversold zone): short-term bounce potential." }
                d.isFinite() -> {
                    stance = (((k - 50.0) / 50.0 * 0.4) + ((k - d) / 20.0) * 0.3).coerceIn(-1.0, 1.0)
                    text = "Stochastic RSI K is ${fmt(k, 1)} and ${if (k > d) "above" else "below"} D (${fmt(d, 1)}), inside the neutral band."
                }
                else -> { stance = 0.0; text = "Stochastic RSI K is ${fmt(k, 1)}; D is not available." }
            }
            factors += FactorEvidence("Stochastic RSI timing", FactorCategory.STOCHASTIC, stance, WEIGHT_STOCHASTIC, text)
        } else {
            factors += FactorEvidence("Stochastic RSI timing", FactorCategory.STOCHASTIC, 0.0, WEIGHT_STOCHASTIC, "Stochastic RSI is not available (insufficient data).", available = false)
        }

        // 5. Volume confirmation
        if (snap.volumeRatio.isFinite() && primaryCandles.size >= 4) {
            val ratio = snap.volumeRatio
            val change = closes.last() / closes[closes.size - 4] - 1.0
            val dir = if (abs(change) < 0.0005) 0.0 else sign(change)
            val stance: Double
            val text: String
            when {
                ratio >= 1.5 && dir != 0.0 -> {
                    stance = dir * min(1.0, 0.35 + (ratio - 1.0) * 0.35)
                    text = "Volume is ${fmt(ratio, 2)}x its 20-bar average and the last 3 candles moved ${fmt(change * 100, 2)}%: volume confirms the move."
                }
                ratio < 0.6 -> {
                    stance = 0.0
                    text = "Volume is ${fmt(ratio, 2)}x its 20-bar average: low participation, so price moves are weakly confirmed."
                }
                else -> {
                    stance = dir * 0.15
                    text = "Volume is ${fmt(ratio, 2)}x its 20-bar average: normal participation, mild confirmation only."
                }
            }
            factors += FactorEvidence("Volume confirmation", FactorCategory.VOLUME, stance, WEIGHT_VOLUME, text)
        } else {
            factors += FactorEvidence("Volume confirmation", FactorCategory.VOLUME, 0.0, WEIGHT_VOLUME, "Volume ratio is not available (insufficient data).", available = false)
        }

        // 6. Price structure (range position, breakouts)
        if (primaryCandles.size >= 25) {
            val window = primaryCandles.takeLast(50)
            val hi = window.maxOf { it.high }
            val lo = window.minOf { it.low }
            val close = snap.close
            val position = if (hi > lo) ((close - lo) / (hi - lo)).coerceIn(0.0, 1.0) else 0.5
            val prior = primaryCandles.dropLast(1).takeLast(20)
            var breakout = 0.0
            var breakoutText = ""
            if (prior.size >= 10) {
                val priorHigh = prior.maxOf { it.high }
                val priorLow = prior.minOf { it.low }
                if (close > priorHigh) { breakout = 0.6; breakoutText = " Price closed above the prior 20-bar high." }
                else if (close < priorLow) { breakout = -0.6; breakoutText = " Price closed below the prior 20-bar low." }
            }
            val stance = (0.6 * ((position - 0.5) * 2.0) + 0.4 * breakout).coerceIn(-1.0, 1.0)
            val text = "Close sits at the ${ordinal((position * 100).roundToInt())} percentile of the last 50-bar range " +
                "(low ${fmt(lo, 2)}, high ${fmt(hi, 2)}).$breakoutText"
            factors += FactorEvidence("Price structure", FactorCategory.STRUCTURE, stance, WEIGHT_STRUCTURE, text)
        } else {
            factors += FactorEvidence("Price structure", FactorCategory.STRUCTURE, 0.0, WEIGHT_STRUCTURE, "Not enough candles for range analysis.", available = false)
        }

        // 7. Sentiment (contrarian at extremes)
        val sentiment = input.sentiment
        if (sentiment != null && sentiment.value in 0..100) {
            val v = sentiment.value
            val stance: Double
            val text: String
            when {
                v < 25 -> { stance = 0.30; text = "Fear & Greed is $v (${sentiment.label}): extreme fear is historically a contrarian accumulation zone, but it is not a timing signal." }
                v < 45 -> { stance = 0.10; text = "Fear & Greed is $v (${sentiment.label}): cautious crowd mood, slightly contrarian-positive." }
                v <= 55 -> { stance = 0.0; text = "Fear & Greed is $v (${sentiment.label}): neutral crowd mood." }
                v <= 75 -> { stance = -0.10; text = "Fear & Greed is $v (${sentiment.label}): optimistic crowd mood, slightly contrarian-negative." }
                else -> { stance = -0.40; text = "Fear & Greed is $v (${sentiment.label}): extreme greed is historically a contrarian risk zone." }
            }
            factors += FactorEvidence("Market sentiment", FactorCategory.SENTIMENT, stance, WEIGHT_SENTIMENT, text)
        } else {
            factors += FactorEvidence("Market sentiment", FactorCategory.SENTIMENT, 0.0, WEIGHT_SENTIMENT, "Fear & Greed Index is unavailable.", available = false)
        }

        // 8. Multi-timeframe confirmation
        if (mtfRegex.isFinite()) {
            val aligned = availableMtf.count { c -> if (mtfRegex >= 0) c.stance > 0 else c.stance < 0 }
            val text = "Timeframes: " + confirmations.joinToString("; ") { it.summary } + ". " +
                "$aligned of ${availableMtf.size} weighted timeframes lean the same way."
            factors += FactorEvidence("Multi-timeframe confirmation", FactorCategory.MULTI_TIMEFRAME, mtfRegex.coerceIn(-1.0, 1.0), WEIGHT_MULTI_TIMEFRAME, text)
        } else {
            factors += FactorEvidence("Multi-timeframe confirmation", FactorCategory.MULTI_TIMEFRAME, 0.0, WEIGHT_MULTI_TIMEFRAME, "No other timeframe data available.", available = false)
        }

        // 9. Historical conditional statistics
        val histStat = if (snap.rsi.isFinite()) HistoricalStats.conditionalForward(primaryCandles, snap.rsi, horizonBars = 10) else null
        if (histStat != null && histStat.sampleSize >= 20 && histStat.upRate.isFinite()) {
            val stance = ((histStat.upRate - 0.5) * 2.0 * min(1.0, histStat.sampleSize / 100.0)).coerceIn(-1.0, 1.0)
            val text = "In this ${input.primaryTimeframe.label} history, after ${histStat.conditionLabel}, price was higher in " +
                "${fmt(histStat.upRate * 100, 0)}% of ${histStat.sampleSize} cases (median ${fmtSigned(histStat.medianReturnPct, 2)}%). " +
                "This is a historical base rate, not a forecast."
            factors += FactorEvidence("Historical base rate", FactorCategory.HISTORICAL, stance, WEIGHT_HISTORICAL, text)
        } else {
            factors += FactorEvidence(
                "Historical base rate", FactorCategory.HISTORICAL, 0.0, WEIGHT_HISTORICAL,
                "Not enough historical cases with a similar RSI zone (need at least 20).", available = false,
            )
        }

        val available = factors.filter { it.available }
        val totalWeight = available.sumOf { it.weight }
        val weighted = available.sumOf { it.contribution }
        val normalized = if (totalWeight > 0) (weighted / totalWeight).coerceIn(-1.0, 1.0) else 0.0
        val score = (50.0 + 50.0 * normalized).roundToInt().coerceIn(0, 100)
        val bias = when {
            score >= 60 -> MarketBias.BULLISH
            score <= 40 -> MarketBias.BEARISH
            else -> MarketBias.NEUTRAL
        }
        val agreement = if (totalWeight > 0) abs(weighted) / totalWeight else 0.0
        val confidence = (35.0 + 45.0 * agreement + 20.0 * quality / 100.0).roundToInt().coerceIn(5, 95)

        val leanSign = when (bias) {
            MarketBias.BULLISH -> 1
            MarketBias.BEARISH -> -1
            MarketBias.NEUTRAL -> if (score >= 50) 1 else -1
        }
        val sortedByContribution = available.sortedByDescending { it.contribution }
        val supporting = sortedByContribution.filter { it.contribution * leanSign > 0.05 }
            .map { "${it.name}: ${it.evidence}" }
        val contradicting = sortedByContribution.filter { it.contribution * leanSign < -0.05 }
            .sortedBy { it.contribution }.map { "${it.name}: ${it.evidence}" }

        // --- Risk factors ---
        val risks = ArrayList<String>()
        if (snap.atrPct.isFinite()) {
            val level = when {
                snap.atrPct >= 4.0 -> "very high"
                snap.atrPct >= 2.0 -> "elevated"
                snap.atrPct <= 0.5 -> "low"
                else -> "moderate"
            }
            risks += "Volatility is $level: ATR(14) is ${fmt(snap.atrPct, 2)}% of price (${snap.volatilityRegime.label.lowercase()})."
        }
        if (snap.rsi.isFinite() && snap.rsi >= 70.0) risks += "RSI ${fmt(snap.rsi, 1)} is overbought: chasing an extended move carries pullback risk."
        if (snap.rsi.isFinite() && snap.rsi <= 30.0) risks += "RSI ${fmt(snap.rsi, 1)} is oversold: strong selling pressure, and a rebound is not confirmed."
        if (snap.adx.isFinite() && snap.adx < 20.0) risks += "ADX ${fmt(snap.adx, 1)} is below 20: trend strength is weak and range breakouts can fail."
        snap.resistances.firstOrNull()?.let { r ->
            val dist = (r.price / snap.close - 1.0) * 100.0
            if (dist <= 1.5) risks += "Nearest resistance (${fmt(r.price, 2)}, ${r.touches} touches) is only ${fmt(dist, 1)}% above price."
        }
        snap.supports.firstOrNull()?.let { s ->
            val dist = (1.0 - s.price / snap.close) * 100.0
            if (dist <= 1.5) risks += "Nearest support (${fmt(s.price, 2)}, ${s.touches} touches) is only ${fmt(dist, 1)}% below price."
        }
        if (contradicting.isNotEmpty()) risks += "${contradicting.size} factor(s) contradict the overall bias; the evidence is not one-sided."
        if (quality < 80) risks += "Data quality is limited (${quality}/100). Review the data notes before relying on this assessment."
        sentiment?.let { if (it.value >= 75) risks += "Crowd sentiment is extremely greedy (${it.value}); sentiment extremes can reverse sharply." }
        if (risks.isEmpty()) risks += "No unusual indicator risk flags, but crypto markets can gap and liquidity can vanish."
        if (dataNotes.isNotEmpty()) risks += "Data notes: " + dataNotes.joinToString(" ")

        // --- Explanation ---
        val explanation = buildString {
            append("Method: rule-based hybrid scoring of technical, structural, volume, sentiment, multi-timeframe and historical factors. No machine-learning model is used. ")
            append("The research score is a weighted summary from 0 to 100 where 50 is balanced; it is not a probability of profit and not a forecast.\n\n")
            append("Result: ${bias.label} with a research score of $score/100 and confidence $confidence% (data quality $quality/100). ")
            if (available.isNotEmpty()) {
                val top = available.sortedByDescending { abs(it.contribution) }.first()
                append("The strongest single factor is ${top.name.lowercase()} (${if (top.contribution >= 0) "positive" else "negative"} contribution ${fmtSigned(top.contribution, 1)}).")
            }
            append("\n\nWhat supports this view:\n")
            if (supporting.isEmpty()) append("• No factor gives a clear supporting signal.\n")
            else supporting.take(4).forEach { append("• $it\n") }
            append("\nWhat argues against it:\n")
            if (contradicting.isEmpty()) append("• No contradicting factor stood out.\n")
            else contradicting.take(4).forEach { append("• $it\n") }
            append("\nMain risks:\n")
            risks.take(4).forEach { append("• $it\n") }
            append("\nData quality: $quality/100.")
            if (dataNotes.isNotEmpty()) append(" Limitations: " + dataNotes.joinToString(" "))
            append("\nThis is educational market research, not financial advice. Fees, slippage and market impact are not included in this score.")
        }

        return ResearchAssessment(
            bias = bias,
            score = score,
            confidence = confidence,
            dataQuality = quality,
            factors = factors,
            supporting = supporting,
            contradicting = contradicting,
            riskFactors = risks,
            timeframes = confirmations,
            primary = snap,
            historicalStat = histStat,
            explanation = explanation,
            generatedAt = input.now,
        )
    }

    private fun prevValid(series: DoubleArray, from: Int): Double? {
        var i = min(from, series.lastIndex)
        while (i >= 0) {
            if (series[i].isFinite()) return series[i]
            i--
        }
        return null
    }

    private fun fmt(v: Double, decimals: Int): String {
        if (!v.isFinite()) return "n/a"
        return String.format(java.util.Locale.US, "%.${decimals}f", v)
    }

    private fun ordinal(n: Int): String {
        val mod100 = n % 100
        val suffix = if (mod100 in 11..13) "th" else when (n % 10) {
            1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th"
        }
        return "$n$suffix"
    }

    private fun fmtSigned(v: Double, decimals: Int): String {
        if (!v.isFinite()) return "n/a"
        return String.format(java.util.Locale.US, "%+.${decimals}f", v)
    }
}
