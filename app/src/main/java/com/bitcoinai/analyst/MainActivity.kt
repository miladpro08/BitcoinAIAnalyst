package com.bitcoinai.analyst

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

data class Candle(val close: Double, val time: Long)
data class Analysis(val score: Int, val rsi: Double, val ema20: Double, val ema50: Double, val ema200: Double, val macd: Double, val reasons: List<String>) {
    val label: String get() = if (score >= 68) "BULLISH" else if (score <= 32) "BEARISH" else "NEUTRAL"
}
data class Market(val price: Double, val candles: List<Candle>, val sentiment: Int?, val analysis: Analysis)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Dashboard() }
    }
}

@Composable
fun Dashboard() {
    var market by remember { mutableStateOf<Market?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        busy = true
        error = null
        try { market = withContext(Dispatchers.IO) { MarketData.load() } }
        catch (e: Exception) { error = e.message ?: "Unable to load public market data" }
        finally { busy = false }
    }
    LaunchedEffect(Unit) { load() }
    MaterialTheme {
        Scaffold { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Text("BITCOIN AI ANALYST", style = MaterialTheme.typography.headlineSmall)
                    Text("BTC/USDT · Research dashboard")
                }
                item {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text("Bitcoin spot price", style = MaterialTheme.typography.titleMedium)
                            Text(market?.let { "$" + "%,.2f".format(it.price) } ?: "Waiting for data", style = MaterialTheme.typography.headlineLarge)
                            Text("Public market data · refreshed on demand")
                        }
                    }
                }
                item {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Market assessment", style = MaterialTheme.typography.titleLarge)
                            Text(market?.analysis?.label ?: "—", style = MaterialTheme.typography.headlineMedium)
                            Text(market?.let { "Indicator score: " + it.analysis.score + " / 100" } ?: "Analysis appears after data loads")
                            Text("Educational indicator summary only; not a forecast or trading instruction.")
                        }
                    }
                }
                item {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Technical indicators", style = MaterialTheme.typography.titleLarge)
                            val a = market?.analysis
                            Metric("RSI (14)", a?.let { "%.1f".format(it.rsi) } ?: "—")
                            Metric("EMA 20", a?.let { "%.2f".format(it.ema20) } ?: "—")
                            Metric("EMA 50", a?.let { "%.2f".format(it.ema50) } ?: "—")
                            Metric("EMA 200", a?.let { "%.2f".format(it.ema200) } ?: "—")
                            Metric("MACD", a?.let { "%.2f".format(it.macd) } ?: "—")
                        }
                    }
                }
                item {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Analysis notes", style = MaterialTheme.typography.titleLarge)
                            (market?.analysis?.reasons ?: listOf("Waiting for enough market data.")).forEach { Text("• " + it) }
                        }
                    }
                }
                item {
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text("Market sentiment", style = MaterialTheme.typography.titleLarge)
                            Text(market?.sentiment?.let { "Fear & Greed index: " + it + " / 100" } ?: "Sentiment feed unavailable")
                        }
                    }
                }
                item {
                    Button(onClick = { scope.launch { load() } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Refreshing…" else "Refresh market data")
                    }
                    error?.let { Text("Data error: " + it, color = MaterialTheme.colorScheme.error) }
                    Text("No API key, account, cloud backend, or trading function is used.", style = MaterialTheme.typography.bodySmall)
                    Text("Signals can be wrong or delayed. This app does not execute trades.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}

object MarketData {
    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 12000
        try {
            if (c.responseCode !in 200..299) error("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
    fun load(): Market {
        val rows = JSONArray(get("https://api.binance.com/api/v3/klines?symbol=BTCUSDT&interval=1h&limit=500"))
        val candles = (0 until rows.length()).map { i ->
            val row = rows.getJSONArray(i)
            Candle(row.getString(4).toDouble(), row.getLong(0))
        }
        val ticker = JSONObject(get("https://api.binance.com/api/v3/ticker/price?symbol=BTCUSDT"))
        val sentiment = try {
            JSONObject(get("https://api.alternative.me/fng/?limit=1")).getJSONArray("data").getJSONObject(0).getString("value").toInt()
        } catch (_: Exception) { null }
        return Market(ticker.getString("price").toDouble(), candles, sentiment, Indicators.analyze(candles))
    }
}

object Indicators {
    private fun ema(values: List<Double>, period: Int): Double {
        require(values.size >= period)
        val k = 2.0 / (period + 1)
        var current = values.take(period).average()
        for (v in values.drop(period)) current = v * k + current * (1 - k)
        return current
    }
    private fun rsi(values: List<Double>): Double {
        val changes = values.zipWithNext { a, b -> b - a }
        val period = 14
        var gain = changes.take(period).map { max(it, 0.0) }.average()
        var loss = changes.take(period).map { max(-it, 0.0) }.average()
        for (d in changes.drop(period)) {
            gain = (gain * 13 + max(d, 0.0)) / 14
            loss = (loss * 13 + max(-d, 0.0)) / 14
        }
        if (loss == 0.0) return 100.0
        return 100.0 - 100.0 / (1.0 + gain / loss)
    }
    fun analyze(candles: List<Candle>): Analysis {
        val closes = candles.map { it.close }
        require(closes.size >= 220) { "Not enough candles for analysis" }
        val e20 = ema(closes, 20)
        val e50 = ema(closes, 50)
        val e200 = ema(closes, 200)
        val r = rsi(closes)
        val macdValues = (26 until closes.size).map { i ->
            ema(closes.take(i + 1), 12) - ema(closes.take(i + 1), 26)
        }
        val macd = macdValues.last()
        val signal = ema(macdValues, 9)
        var score = 50
        val notes = mutableListOf<String>()
        if (e20 > e50) { score += 10; notes += "EMA 20 is above EMA 50." } else { score -= 10; notes += "EMA 20 is below EMA 50." }
        if (e50 > e200) { score += 15; notes += "EMA 50 is above EMA 200." } else { score -= 15; notes += "EMA 50 is below EMA 200." }
        if (macd > signal) { score += 10; notes += "MACD is above its signal line." } else { score -= 10; notes += "MACD is below its signal line." }
        if (r in 45.0..65.0) { score += 5; notes += "RSI is in a neutral-to-positive range." }
        else if (r > 70.0) { score -= 8; notes += "RSI is elevated." }
        else if (r < 30.0) { score += 3; notes += "RSI is low; a rebound is unconfirmed." }
        else notes += "RSI gives no strong directional confirmation."
        notes += "The score is heuristic, not a probability of profit."
        return Analysis(score.coerceIn(0, 100), r, e20, e50, e200, macd, notes)
    }
}
