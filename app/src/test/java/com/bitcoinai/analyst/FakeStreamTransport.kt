package com.bitcoinai.analyst

import com.bitcoinai.analyst.data.live.StreamSocket
import com.bitcoinai.analyst.data.live.WebSocketTransport
import java.io.IOException

/** Test double for [WebSocketTransport]. Records every opened socket and lets tests drive callbacks. */
class FakeStreamTransport : WebSocketTransport {
    inner class FakeSocket(
        val url: String,
        private val openCallback: () -> Unit,
        private val messageCallback: (String) -> Unit,
        private val closedCallback: (String?) -> Unit,
        private val failureCallback: (Throwable) -> Unit,
    ) : StreamSocket {
        var closedCount = 0
        val closed: Boolean get() = closedCount > 0

        override fun send(text: String): Boolean = true
        override fun close() {
            closedCount++
        }

        fun openNow() = openCallback()
        fun emit(text: String) = messageCallback(text)
        fun serverClose(reason: String? = "closed") = closedCallback(reason)
        fun fail(error: Throwable = IOException("socket failure")) = failureCallback(error)
    }

    val sockets = ArrayList<FakeSocket>()
    val urls: List<String> get() = sockets.map { it.url }

    /** URLs that fail immediately when a connection is attempted. */
    val failUrls = HashSet<String>()

    /** When false, sockets stay closed until the test calls [FakeSocket.openNow]. */
    var autoOpen = true

    override fun open(
        url: String,
        onOpen: () -> Unit,
        onMessage: (String) -> Unit,
        onClosed: (String?) -> Unit,
        onFailure: (Throwable) -> Unit,
    ): StreamSocket {
        val socket = FakeSocket(url, onOpen, onMessage, onClosed, onFailure)
        sockets += socket
        when {
            failUrls.any { url.startsWith(it) } -> onFailure(IOException("connect failed: $url"))
            autoOpen -> onOpen()
        }
        return socket
    }
}

/** Builders for Binance WebSocket event JSON used by tests. */
object StreamFixtures {
    fun tickerJson(
        price: Double,
        eventTime: Long,
        symbol: String = "BTCUSDT",
        changePercent: Double = 2.5,
        high: Double = 51_000.0,
        low: Double = 49_000.0,
        quoteVolume: Double = 12_345.0,
        wrapped: Boolean = false,
    ): String {
        val inner = """{"e":"24hrTicker","E":$eventTime,"s":"$symbol","p":"1.0","P":"$changePercent","w":"50000",""" +
            """"x":"50000","c":"$price","Q":"0.1","b":"$price","B":"1","a":"$price","A":"1","o":"49000",""" +
            """"h":"$high","l":"$low","v":"100","q":"$quoteVolume","O":${eventTime - 86_400_000},""" +
            """"C":${eventTime - 1_000},"F":1,"L":2,"n":3}"""
        return if (wrapped) """{"stream":"btcusdt@ticker","data":$inner}""" else inner
    }

    fun klineJson(
        openTime: Long,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 10.0,
        closed: Boolean = false,
        interval: String = "1h",
        eventTime: Long = openTime + 1_000,
        symbol: String = "BTCUSDT",
        wrapped: Boolean = false,
    ): String {
        val inner = """{"e":"kline","E":$eventTime,"s":"$symbol","k":{"t":$openTime,"T":${openTime + 3_599_999},""" +
            """"s":"$symbol","i":"$interval","f":1,"L":2,"o":"$open","c":"$close","h":"$high","l":"$low",""" +
            """"v":"$volume","n":5,"x":$closed,"q":"1000","V":"10","Q":"100"}}"""
        return if (wrapped) """{"stream":"btcusdt@kline_$interval","data":$inner}""" else inner
    }
}
