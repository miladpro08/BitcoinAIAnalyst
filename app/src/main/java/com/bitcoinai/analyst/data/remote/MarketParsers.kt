package com.bitcoinai.analyst.data.remote

import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Sentiment
import com.bitcoinai.analyst.core.Ticker
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class DataParseException(message: String) : Exception(message)

/**
 * Pure JSON parsers for the public market-data endpoints.
 * Every parser validates shape and numeric ranges and throws [DataParseException] on bad data.
 */
object MarketParsers {

    /** Binance klines: [[openTime, open, high, low, close, volume, closeTime, quoteVolume, trades, ...], ...] */
    fun parseBinanceKlines(json: String, nowMillis: Long = System.currentTimeMillis()): List<Candle> {
        val rows: JSONArray = try {
            JSONArray(json)
        } catch (e: JSONException) {
            throw DataParseException("Kline response is not a JSON array")
        }
        if (rows.length() == 0) throw DataParseException("Kline response is empty")
        val out = ArrayList<Candle>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            if (row.length() < 6) continue
            val candle = try {
                Candle(
                    openTime = row.getLong(0),
                    open = row.getString(1).toDouble(),
                    high = row.getString(2).toDouble(),
                    low = row.getString(3).toDouble(),
                    close = row.getString(4).toDouble(),
                    volume = row.getString(5).toDouble(),
                    closeTime = if (row.length() > 6) row.optLong(6, row.getLong(0)) else row.getLong(0),
                    quoteVolume = if (row.length() > 7) row.optString(7, "0").toDoubleOrNull() ?: 0.0 else 0.0,
                    trades = if (row.length() > 8) row.optInt(8, 0) else 0,
                )
            } catch (e: Exception) {
                continue
            }
            if (!candle.isValid()) continue
            // Reject candles whose open time is unreasonably far in the future.
            if (candle.openTime > nowMillis + 86_400_000L) continue
            out.add(candle)
        }
        if (out.isEmpty()) throw DataParseException("Kline response contained no valid candles")
        // Sort by time and keep the last occurrence of duplicate timestamps (latest value wins).
        return out.sortedBy { it.openTime }.reversed().distinctBy { it.openTime }.reversed()
    }

    /** Binance 24h ticker: {"lastPrice":"...", "priceChangePercent":"...", ...} */
    fun parseBinanceTicker24h(json: String, source: String, nowMillis: Long): Ticker {
        val obj = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw DataParseException("Ticker response is not a JSON object")
        }
        if (obj.has("code") && !obj.has("lastPrice")) {
            throw DataParseException("Ticker endpoint returned an error object")
        }
        val price = obj.optString("lastPrice").toDoubleOrNull()
            ?: throw DataParseException("Ticker price is missing")
        if (!price.isFinite() || price <= 0.0) throw DataParseException("Ticker price is invalid")
        val ticker = Ticker(
            price = price,
            changePercent24h = obj.optString("priceChangePercent").toDoubleOrNull()?.takeIf { it.isFinite() },
            high24h = obj.optString("highPrice").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 },
            low24h = obj.optString("lowPrice").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 },
            quoteVolume24h = obj.optString("quoteVolume").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 },
            openTime = obj.optLong("openTime", 0L).takeIf { it > 0L && it <= nowMillis + 86_400_000L },
            source = source,
            fetchedAt = nowMillis,
        )
        return ticker
    }

    /** Binance simple price ticker: {"symbol":"BTCUSDT","price":"..."} */
    fun parseBinancePrice(json: String, source: String, nowMillis: Long): Ticker {
        val obj = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw DataParseException("Price response is not a JSON object")
        }
        val price = obj.optString("price").toDoubleOrNull()
            ?: throw DataParseException("Price is missing")
        if (!price.isFinite() || price <= 0.0) throw DataParseException("Price is invalid")
        return Ticker(price = price, changePercent24h = null, high24h = null, low24h = null,
            quoteVolume24h = null, source = source, fetchedAt = nowMillis)
    }

    /** Coinbase spot price: {"data":{"amount":"...","base":"BTC","currency":"USD"}} */
    fun parseCoinbaseSpot(json: String, nowMillis: Long): Ticker {
        val obj = try {
            JSONObject(json).getJSONObject("data")
        } catch (e: JSONException) {
            throw DataParseException("Coinbase response shape is invalid")
        }
        val price = obj.optString("amount").toDoubleOrNull()
            ?: throw DataParseException("Coinbase price is missing")
        if (!price.isFinite() || price <= 0.0) throw DataParseException("Coinbase price is invalid")
        return Ticker(price = price, changePercent24h = null, high24h = null, low24h = null,
            quoteVolume24h = null, source = "Coinbase spot (fallback)", fetchedAt = nowMillis)
    }

    /** Kraken OHLC: {"error":[],"result":{"XXBTZUSD":[[time, open, high, low, close, vwap, volume, count],...],"last":...}} */
    fun parseKrakenOhlc(json: String, pairKey: String = "XXBTZUSD", nowMillis: Long = System.currentTimeMillis()): List<Candle> {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw DataParseException("Kraken response is not a JSON object")
        }
        val errors = root.optJSONArray("error")
        if (errors != null && errors.length() > 0) {
            throw DataParseException("Kraken error: ${errors.optString(0)}")
        }
        val result = root.optJSONObject("result") ?: throw DataParseException("Kraken result is missing")
        val rows = result.optJSONArray(pairKey) ?: throw DataParseException("Kraken pair data is missing")
        val out = ArrayList<Candle>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            if (row.length() < 7) continue
            val openTime = row.optLong(0, 0L) * 1000L
            val open = row.optString(1).toDoubleOrNull() ?: continue
            val high = row.optString(2).toDoubleOrNull() ?: continue
            val low = row.optString(3).toDoubleOrNull() ?: continue
            val close = row.optString(4).toDoubleOrNull() ?: continue
            val volume = row.optString(6).toDoubleOrNull() ?: continue
            val trades = row.optInt(7, 0)
            val candle = Candle(openTime, open, high, low, close, volume, openTime, 0.0, trades)
            if (!candle.isValid() || openTime <= 0L || openTime > nowMillis + 86_400_000L) continue
            out.add(candle)
        }
        if (out.isEmpty()) throw DataParseException("Kraken response contained no valid candles")
        return out.sortedBy { it.openTime }.distinctBy { it.openTime }
    }

    /** alternative.me Fear & Greed: {"data":[{"value":"54","value_classification":"Neutral","timestamp":"1700000000",...}]} */
    fun parseFearGreed(json: String, nowMillis: Long = System.currentTimeMillis()): Sentiment {
        val data = try {
            JSONObject(json).getJSONArray("data")
        } catch (e: JSONException) {
            throw DataParseException("Fear & Greed response shape is invalid")
        }
        if (data.length() == 0) throw DataParseException("Fear & Greed response is empty")
        val first = data.optJSONObject(0) ?: throw DataParseException("Fear & Greed entry is missing")
        val value = first.optString("value").toIntOrNull() ?: throw DataParseException("Fear & Greed value is missing")
        if (value !in 0..100) throw DataParseException("Fear & Greed value out of range")
        val tsSeconds = first.optString("timestamp").toLongOrNull() ?: throw DataParseException("Fear & Greed timestamp is missing")
        val ts = tsSeconds * 1000L
        if (ts <= 0L || ts > nowMillis + 86_400_000L) throw DataParseException("Fear & Greed timestamp is invalid")
        val label = first.optString("value_classification", "Unknown").ifBlank { "Unknown" }
        return Sentiment(value = value, label = label, timestamp = ts, fetchedAt = nowMillis)
    }
}
