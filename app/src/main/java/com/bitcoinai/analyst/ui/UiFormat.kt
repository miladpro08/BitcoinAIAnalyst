package com.bitcoinai.analyst.ui

import androidx.compose.ui.graphics.Color
import com.bitcoinai.analyst.analysis.MarketBias
import com.bitcoinai.analyst.ui.theme.AppColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formatting helpers shared by all screens. Non-finite values render as an em dash. */
object Fmt {
    private val dateTime = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US).withZone(ZoneId.systemDefault())
    private val dateOnly = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneId.systemDefault())
    private val dateTimeFull = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneId.systemDefault())
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())

    fun price(v: Double?): String =
        if (v == null || !v.isFinite() || v <= 0.0) "—" else String.format(Locale.US, "$%,.2f", v)

    fun signedPrice(v: Double?): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%+,.2f", v)

    fun num(v: Double?, decimals: Int = 2): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%.${decimals}f", v)

    fun signedNum(v: Double?, decimals: Int = 2): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%+.${decimals}f", v)

    fun pct(v: Double?, decimals: Int = 2): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%.${decimals}f%%", v)

    fun signedPct(v: Double?, decimals: Int = 2): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%+.${decimals}f%%", v)

    fun money(v: Double?, decimals: Int = 2): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "$%,.${decimals}f", v)

    fun signedMoney(v: Double?, decimals: Int = 2): String {
        if (v == null || !v.isFinite()) return "—"
        val sign = if (v < 0) "-" else "+"
        return sign + String.format(Locale.US, "$%,.${decimals}f", kotlin.math.abs(v))
    }

    fun btc(v: Double?): String =
        if (v == null || !v.isFinite()) "—" else String.format(Locale.US, "%.6f BTC", v)

    fun compact(v: Double?): String {
        if (v == null || !v.isFinite()) return "—"
        val a = kotlin.math.abs(v)
        return when {
            a >= 1_000_000_000 -> String.format(Locale.US, "%.2fB", v / 1_000_000_000)
            a >= 1_000_000 -> String.format(Locale.US, "%.2fM", v / 1_000_000)
            a >= 1_000 -> String.format(Locale.US, "%.2fK", v / 1_000)
            else -> String.format(Locale.US, "%.2f", v)
        }
    }

    fun dateTime(ms: Long?): String = if (ms == null || ms <= 0L) "—" else dateTime.format(Instant.ofEpochMilli(ms))

    fun date(ms: Long?): String = if (ms == null || ms <= 0L) "—" else dateOnly.format(Instant.ofEpochMilli(ms))

    fun dateTimeFull(ms: Long?): String = if (ms == null || ms <= 0L) "—" else dateTimeFull.format(Instant.ofEpochMilli(ms))

    fun time(ms: Long?): String = if (ms == null || ms <= 0L) "—" else timeOnly.format(Instant.ofEpochMilli(ms))

    fun ago(ms: Long?, now: Long = System.currentTimeMillis()): String {
        if (ms == null || ms <= 0L) return "never"
        val diff = (now - ms).coerceAtLeast(0L)
        val min = diff / 60_000
        val hours = diff / 3_600_000
        val days = diff / 86_400_000
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            hours < 24 -> "$hours h ago"
            else -> "$days d ago"
        }
    }

    fun biasColor(bias: MarketBias): Color = when (bias) {
        MarketBias.BULLISH -> AppColors.Bullish
        MarketBias.BEARISH -> AppColors.Bearish
        MarketBias.NEUTRAL -> AppColors.Neutral
    }

    fun changeColor(v: Double?): Color = when {
        v == null || !v.isFinite() || v == 0.0 -> AppColors.Neutral
        v > 0 -> AppColors.Bullish
        else -> AppColors.Bearish
    }
}
