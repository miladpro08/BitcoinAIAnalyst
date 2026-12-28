package com.bitcoinai.analyst.alerts

import org.json.JSONObject
import kotlin.math.abs

/** Configurable alert types. Each has a default threshold, a valid range and a cooldown to prevent spam. */
enum class AlertType(
    val key: String,
    val title: String,
    val description: String,
    val defaultEnabled: Boolean,
    val defaultThreshold: Double,
    val thresholdLabel: String?,
    val minThreshold: Double,
    val maxThreshold: Double,
    val cooldownMs: Long,
) {
    PRICE_CHANGE(
        key = "price_change",
        title = "Large price move",
        description = "Triggers when the absolute 24h price change crosses the threshold.",
        defaultEnabled = true,
        defaultThreshold = 5.0,
        thresholdLabel = "% change in 24h",
        minThreshold = 0.5, maxThreshold = 50.0,
        cooldownMs = 60 * 60 * 1000L,
    ),
    RSI(
        key = "rsi",
        title = "RSI threshold",
        description = "Triggers when RSI(14) crosses above the threshold (overbought) or below 100 minus the threshold (oversold).",
        defaultEnabled = true,
        defaultThreshold = 70.0,
        thresholdLabel = "overbought level (oversold uses 100 - level)",
        minThreshold = 55.0, maxThreshold = 90.0,
        cooldownMs = 3 * 60 * 60 * 1000L,
    ),
    EMA_CROSS(
        key = "ema_cross",
        title = "EMA 20/50 crossover",
        description = "Triggers when EMA 20 crosses EMA 50 (golden cross or death cross).",
        defaultEnabled = false,
        defaultThreshold = 0.0,
        thresholdLabel = null,
        minThreshold = 0.0, maxThreshold = 0.0,
        cooldownMs = 4 * 60 * 60 * 1000L,
    ),
    MACD_CROSS(
        key = "macd_cross",
        title = "MACD histogram flip",
        description = "Triggers when the MACD histogram crosses zero.",
        defaultEnabled = false,
        defaultThreshold = 0.0,
        thresholdLabel = null,
        minThreshold = 0.0, maxThreshold = 0.0,
        cooldownMs = 4 * 60 * 60 * 1000L,
    ),
    VOLUME_SPIKE(
        key = "volume_spike",
        title = "Unusual volume",
        description = "Triggers when volume rises above a multiple of its 20-bar average.",
        defaultEnabled = true,
        defaultThreshold = 2.0,
        thresholdLabel = "x average volume",
        minThreshold = 1.2, maxThreshold = 20.0,
        cooldownMs = 60 * 60 * 1000L,
    ),
    VOLATILITY_SPIKE(
        key = "volatility_spike",
        title = "High volatility",
        description = "Triggers when ATR(14) as a percentage of price crosses above the threshold.",
        defaultEnabled = false,
        defaultThreshold = 4.0,
        thresholdLabel = "% ATR of price",
        minThreshold = 0.5, maxThreshold = 25.0,
        cooldownMs = 2 * 60 * 60 * 1000L,
    ),
    ASSESSMENT_CHANGE(
        key = "assessment_change",
        title = "Research assessment change",
        description = "Triggers when the overall bias changes between bullish, neutral and bearish.",
        defaultEnabled = true,
        defaultThreshold = 0.0,
        thresholdLabel = null,
        minThreshold = 0.0, maxThreshold = 0.0,
        cooldownMs = 2 * 60 * 60 * 1000L,
    );

    val hasThreshold: Boolean get() = thresholdLabel != null

    companion object {
        fun fromKey(key: String): AlertType? = entries.firstOrNull { it.key == key }
    }
}

data class AlertSetting(
    val type: AlertType,
    val enabled: Boolean,
    val threshold: Double,
    val lastTriggeredAt: Long = 0L,
)

/** The market snapshot used to detect alert conditions. Also persisted between checks. */
data class AlertState(
    val price: Double,
    val change24hPct: Double?,
    val rsi: Double,
    val ema20: Double,
    val ema50: Double,
    val macdHistogram: Double,
    val volumeRatio: Double,
    val atrPct: Double,
    val bias: String,
) {
    fun toJson(): String = JSONObject().apply {
        put("price", price)
        if (change24hPct != null) put("change24hPct", change24hPct) else put("change24hPct", JSONObject.NULL)
        put("rsi", rsi)
        put("ema20", ema20)
        put("ema50", ema50)
        put("macdHistogram", macdHistogram)
        put("volumeRatio", volumeRatio)
        put("atrPct", atrPct)
        put("bias", bias)
    }.toString()

    companion object {
        fun fromJson(json: String): AlertState? = try {
            val o = JSONObject(json)
            if (!o.has("bias")) null else AlertState(
                price = o.optDouble("price", Double.NaN),
                change24hPct = if (o.isNull("change24hPct")) null else o.optDouble("change24hPct", Double.NaN).takeIf { it.isFinite() },
                rsi = o.optDouble("rsi", Double.NaN),
                ema20 = o.optDouble("ema20", Double.NaN),
                ema50 = o.optDouble("ema50", Double.NaN),
                macdHistogram = o.optDouble("macdHistogram", Double.NaN),
                volumeRatio = o.optDouble("volumeRatio", Double.NaN),
                atrPct = o.optDouble("atrPct", Double.NaN),
                bias = o.optString("bias", "NEUTRAL"),
            )
        } catch (e: Exception) {
            null
        }
    }
}

data class AlertEvent(
    val type: AlertType,
    val title: String,
    val message: String,
    val triggeredAt: Long,
)

/** Evaluates alert conditions by comparing the previous snapshot with the current one (crossing logic). */
object AlertEvaluator {

    fun evaluate(
        previous: AlertState?,
        current: AlertState,
        settings: List<AlertSetting>,
        now: Long,
    ): List<AlertEvent> {
        val events = ArrayList<AlertEvent>()
        for (setting in settings) {
            if (!setting.enabled) continue
            if (previous == null) continue // first snapshot only establishes the baseline
            if (setting.lastTriggeredAt > 0 && now - setting.lastTriggeredAt < setting.type.cooldownMs) continue
            val event = check(setting, previous, current, now) ?: continue
            events += event
        }
        return events
    }

    private fun check(setting: AlertSetting, prev: AlertState, cur: AlertState, now: Long): AlertEvent? {
        val type = setting.type
        val priceText = String.format(java.util.Locale.US, "%,.2f", cur.price)
        return when (type) {
            AlertType.PRICE_CHANGE -> {
                val c = cur.change24hPct ?: return null
                val p = prev.change24hPct ?: return null
                val threshold = setting.threshold.coerceIn(type.minThreshold, type.maxThreshold)
                if (abs(c) >= threshold && abs(p) < threshold) {
                    val dir = if (c > 0) "up" else "down"
                    AlertEvent(type, "Bitcoin moved ${fmtPct(c)} in 24h", "BTC/USDT is $dir ${fmtPct(abs(c))} over 24 hours at $priceText.", now)
                } else null
            }
            AlertType.RSI -> {
                if (!cur.rsi.isFinite() || !prev.rsi.isFinite()) return null
                val overbought = setting.threshold.coerceIn(type.minThreshold, type.maxThreshold)
                val oversold = 100.0 - overbought
                when {
                    prev.rsi < overbought && cur.rsi >= overbought ->
                        AlertEvent(type, "RSI entered overbought", "RSI(14) rose to ${fmt(cur.rsi, 1)} (threshold $overbought) at $priceText. Overbought conditions can precede a pullback.", now)
                    prev.rsi > oversold && cur.rsi <= oversold ->
                        AlertEvent(type, "RSI entered oversold", "RSI(14) fell to ${fmt(cur.rsi, 1)} (threshold $oversold) at $priceText. Oversold conditions can precede a bounce, but selling pressure may continue.", now)
                    else -> null
                }
            }
            AlertType.EMA_CROSS -> {
                if (!(cur.ema20.isFinite() && cur.ema50.isFinite() && prev.ema20.isFinite() && prev.ema50.isFinite())) return null
                val before = prev.ema20 - prev.ema50
                val after = cur.ema20 - cur.ema50
                when {
                    before <= 0.0 && after > 0.0 ->
                        AlertEvent(type, "EMA 20 crossed above EMA 50", "Short-term trend confirmation (golden cross on the 1H chart) at $priceText.", now)
                    before >= 0.0 && after < 0.0 ->
                        AlertEvent(type, "EMA 20 crossed below EMA 50", "Short-term trend weakness (death cross on the 1H chart) at $priceText.", now)
                    else -> null
                }
            }
            AlertType.MACD_CROSS -> {
                if (!cur.macdHistogram.isFinite() || !prev.macdHistogram.isFinite()) return null
                when {
                    prev.macdHistogram <= 0.0 && cur.macdHistogram > 0.0 ->
                        AlertEvent(type, "MACD turned positive", "The MACD histogram crossed above zero at $priceText.", now)
                    prev.macdHistogram >= 0.0 && cur.macdHistogram < 0.0 ->
                        AlertEvent(type, "MACD turned negative", "The MACD histogram crossed below zero at $priceText.", now)
                    else -> null
                }
            }
            AlertType.VOLUME_SPIKE -> {
                if (!cur.volumeRatio.isFinite() || !prev.volumeRatio.isFinite()) return null
                val threshold = setting.threshold.coerceIn(type.minThreshold, type.maxThreshold)
                if (prev.volumeRatio < threshold && cur.volumeRatio >= threshold) {
                    AlertEvent(type, "Unusual trading volume", "Volume is ${fmt(cur.volumeRatio, 2)}x its 20-bar average (threshold ${fmt(threshold, 1)}x) at $priceText.", now)
                } else null
            }
            AlertType.VOLATILITY_SPIKE -> {
                if (!cur.atrPct.isFinite() || !prev.atrPct.isFinite()) return null
                val threshold = setting.threshold.coerceIn(type.minThreshold, type.maxThreshold)
                if (prev.atrPct < threshold && cur.atrPct >= threshold) {
                    AlertEvent(type, "Volatility is rising", "ATR(14) reached ${fmt(cur.atrPct, 2)}% of price (threshold ${fmt(threshold, 1)}%) at $priceText. Expect larger price swings.", now)
                } else null
            }
            AlertType.ASSESSMENT_CHANGE -> {
                if (cur.bias != prev.bias && cur.bias.isNotBlank() && prev.bias.isNotBlank()) {
                    AlertEvent(type, "Research assessment changed", "Overall bias changed from ${prev.bias.lowercase()} to ${cur.bias.lowercase()} at $priceText. Open the app for the full explanation.", now)
                } else null
            }
        }
    }

    private fun fmt(v: Double, decimals: Int): String = String.format(java.util.Locale.US, "%.${decimals}f", v)
    private fun fmtPct(v: Double): String = String.format(java.util.Locale.US, "%.2f%%", v)
}
