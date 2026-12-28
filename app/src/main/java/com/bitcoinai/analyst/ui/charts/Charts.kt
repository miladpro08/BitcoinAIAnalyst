package com.bitcoinai.analyst.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.bitcoinai.analyst.backtest.EquityPoint
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.ui.theme.AppColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private fun DrawScope.drawSeriesLine(
    series: DoubleArray,
    color: Color,
    strokeWidth: Float,
    yOf: (Double) -> Float,
) {
    if (series.isEmpty()) return
    val path = Path()
    var started = false
    val n = series.size
    for (i in series.indices) {
        val v = series[i]
        if (!v.isFinite()) { started = false; continue }
        val cx = ((i + 0.5f) / n) * size.width
        val cy = yOf(v)
        if (!started) { path.moveTo(cx, cy); started = true } else path.lineTo(cx, cy)
    }
    drawPath(path, color, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Candlestick chart with optional EMA and Bollinger overlays. All arrays must match [candles] length. */
@Composable
fun PriceChart(
    candles: List<Candle>,
    ema20: DoubleArray?,
    ema50: DoubleArray?,
    bbUpper: DoubleArray?,
    bbLower: DoubleArray?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxWidth().height(260.dp)) {
        if (candles.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val top = 6.dp.toPx()
        val bottom = h - 6.dp.toPx()
        var minP = Double.POSITIVE_INFINITY
        var maxP = Double.NEGATIVE_INFINITY
        for (c in candles) { minP = min(minP, c.low); maxP = max(maxP, c.high) }
        for (series in listOfNotNull(ema20, ema50, bbUpper, bbLower)) {
            for (v in series) if (v.isFinite()) { minP = min(minP, v); maxP = max(maxP, v) }
        }
        if (!minP.isFinite() || !maxP.isFinite()) return@Canvas
        val range = (maxP - minP).let { if (it <= 0.0) 1.0 else it }
        val pad = range * 0.03
        minP -= pad; maxP += pad
        val fullRange = maxP - minP
        fun yOf(p: Double): Float = (top + ((maxP - p) / fullRange) * (bottom - top)).toFloat()

        // Horizontal grid
        for (g in 0..3) {
            val gy = top + (bottom - top) * g / 3f
            drawLine(AppColors.Outline.copy(alpha = 0.35f), Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
        }

        // Bollinger bands (soft lines)
        drawSeriesLine(bbUpper ?: DoubleArray(0), AppColors.Secondary.copy(alpha = 0.45f), 1.2.dp.toPx()) { yOf(it) }
        drawSeriesLine(bbLower ?: DoubleArray(0), AppColors.Secondary.copy(alpha = 0.45f), 1.2.dp.toPx()) { yOf(it) }

        val step = w / candles.size
        val bodyW = max(1.5f, step * 0.62f)
        val wickW = max(1f, bodyW * 0.16f)
        candles.forEachIndexed { i, c ->
            val cx = (i + 0.5f) * step
            val color = if (c.close >= c.open) AppColors.Bullish else AppColors.Bearish
            drawLine(color, Offset(cx, yOf(c.high)), Offset(cx, yOf(c.low)), strokeWidth = wickW)
            val yo = yOf(c.open)
            val yc = yOf(c.close)
            val topY = min(yo, yc)
            val bodyH = max(abs(yc - yo), 1.2f)
            drawRect(color = color, topLeft = Offset(cx - bodyW / 2f, topY), size = Size(bodyW, bodyH))
        }

        // EMAs
        drawSeriesLine(ema20 ?: DoubleArray(0), AppColors.Primary, 1.6.dp.toPx()) { yOf(it) }
        drawSeriesLine(ema50 ?: DoubleArray(0), AppColors.Secondary, 1.6.dp.toPx()) { yOf(it) }
    }
}

/** Volume bars coloured by candle direction. */
@Composable
fun VolumeChart(candles: List<Candle>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        if (candles.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val maxVol = candles.maxOf { it.volume }
        if (maxVol <= 0.0) return@Canvas
        val step = w / candles.size
        val barW = max(1.5f, step * 0.62f)
        candles.forEachIndexed { i, c ->
            val cx = (i + 0.5f) * step
            val bh = ((c.volume / maxVol) * (h - 4.dp.toPx())).toFloat().coerceAtLeast(1f)
            val color = if (c.close >= c.open) AppColors.Bullish else AppColors.Bearish
            drawRect(color.copy(alpha = 0.55f), Offset(cx - barW / 2f, h - bh), Size(barW, bh))
        }
    }
}

/** RSI line on a fixed 0-100 scale with 30/70 guide lines. */
@Composable
fun RsiChart(rsi: DoubleArray, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(86.dp)) {
        val w = size.width
        val h = size.height
        val top = 4.dp.toPx()
        val bottom = h - 4.dp.toPx()
        fun yOf(v: Double): Float = (top + ((100.0 - v.coerceIn(0.0, 100.0)) / 100.0) * (bottom - top)).toFloat()
        // Shaded overbought/oversold zones
        drawRect(AppColors.Bearish.copy(alpha = 0.08f), Offset(0f, yOf(100.0)), Size(w, yOf(70.0) - yOf(100.0)))
        drawRect(AppColors.Bullish.copy(alpha = 0.08f), Offset(0f, yOf(30.0)), Size(w, yOf(0.0) - yOf(30.0)))
        for (level in listOf(30.0, 50.0, 70.0)) {
            val color = when (level) { 50.0 -> AppColors.Outline.copy(alpha = 0.5f); else -> AppColors.Outline }
            drawLine(color, Offset(0f, yOf(level)), Offset(w, yOf(level)), strokeWidth = 1f)
        }
        drawSeriesLine(rsi, AppColors.Primary, 1.8.dp.toPx()) { yOf(it) }
    }
}

/** MACD histogram with MACD and signal lines. */
@Composable
fun MacdChart(macd: DoubleArray, signal: DoubleArray, histogram: DoubleArray, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(86.dp)) {
        val w = size.width
        val h = size.height
        if (macd.isEmpty()) return@Canvas
        var maxAbs = 0.0
        for (v in macd) if (v.isFinite()) maxAbs = max(maxAbs, abs(v))
        for (v in signal) if (v.isFinite()) maxAbs = max(maxAbs, abs(v))
        for (v in histogram) if (v.isFinite()) maxAbs = max(maxAbs, abs(v))
        if (maxAbs <= 0.0) return@Canvas
        val top = 4.dp.toPx()
        val bottom = h - 4.dp.toPx()
        val mid = (top + bottom) / 2f
        val half = (bottom - top) / 2f
        fun yOf(v: Double): Float = (mid - (v / maxAbs) * half * 0.92).toFloat()
        drawLine(AppColors.Outline, Offset(0f, mid), Offset(w, mid), strokeWidth = 1f)
        val n = histogram.size
        val step = w / n
        val barW = max(1.2f, step * 0.55f)
        for (i in histogram.indices) {
            val v = histogram[i]
            if (!v.isFinite()) continue
            val cx = (i + 0.5f) * step
            val y = yOf(v)
            val color = if (v >= 0) AppColors.Bullish.copy(alpha = 0.55f) else AppColors.Bearish.copy(alpha = 0.55f)
            drawRect(color, Offset(cx - barW / 2f, min(y, mid)), Size(barW, max(abs(y - mid), 1f)))
        }
        drawSeriesLine(macd, AppColors.Primary, 1.6.dp.toPx()) { yOf(it) }
        drawSeriesLine(signal, AppColors.Secondary, 1.6.dp.toPx()) { yOf(it) }
    }
}

/** Equity curve of a backtest with the buy-and-hold benchmark. */
@Composable
fun EquityCurveChart(curve: List<EquityPoint>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(180.dp)) {
        if (curve.size < 2) return@Canvas
        val w = size.width
        val h = size.height
        val top = 6.dp.toPx()
        val bottom = h - 6.dp.toPx()
        var minV = Double.POSITIVE_INFINITY
        var maxV = Double.NEGATIVE_INFINITY
        for (p in curve) {
            if (p.equity.isFinite()) { minV = min(minV, p.equity); maxV = max(maxV, p.equity) }
            if (p.benchmark.isFinite()) { minV = min(minV, p.benchmark); maxV = max(maxV, p.benchmark) }
        }
        if (!minV.isFinite() || !maxV.isFinite()) return@Canvas
        if (maxV - minV <= 0.0) { maxV += 1.0; minV -= 1.0 }
        val range = maxV - minV
        minV -= range * 0.05
        maxV += range * 0.05
        val full = maxV - minV
        fun yOf(v: Double): Float = (top + ((maxV - v) / full) * (bottom - top)).toFloat()
        for (g in 0..3) {
            val gy = top + (bottom - top) * g / 3f
            drawLine(AppColors.Outline.copy(alpha = 0.35f), Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
        }
        val n = curve.size
        fun xOf(i: Int): Float = (i.toFloat() / (n - 1)) * w
        val benchPath = Path()
        val stratPath = Path()
        curve.forEachIndexed { i, p ->
            val x = xOf(i)
            if (p.benchmark.isFinite()) { if (i == 0) benchPath.moveTo(x, yOf(p.benchmark)) else benchPath.lineTo(x, yOf(p.benchmark)) }
            if (p.equity.isFinite()) { if (i == 0) stratPath.moveTo(x, yOf(p.equity)) else stratPath.lineTo(x, yOf(p.equity)) }
        }
        drawPath(benchPath, AppColors.Neutral.copy(alpha = 0.8f), style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round))
        drawPath(stratPath, AppColors.Primary, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
