package com.bitcoinai.analyst.data.live

import com.bitcoinai.analyst.core.Timeframe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Event emitted by [MarketStreamClient] for one subscription. */
sealed interface StreamUpdate {
    data class Phase(val phase: SocketPhase, val attempt: Int = 0) : StreamUpdate
    data class Text(val text: String) : StreamUpdate
}

/** Minimal handle to one open WebSocket. */
interface StreamSocket {
    fun send(text: String): Boolean
    fun close()
}

/** Transport abstraction so the reconnect logic can be tested without real network access. */
interface WebSocketTransport {
    fun open(
        url: String,
        onOpen: () -> Unit,
        onMessage: (String) -> Unit,
        onClosed: (String?) -> Unit,
        onFailure: (Throwable) -> Unit,
    ): StreamSocket
}

/** Keyless public WebSocket transport backed by OkHttp. */
class OkHttpWebSocketTransport(
    private val client: OkHttpClient = defaultClient(),
) : WebSocketTransport {
    override fun open(
        url: String,
        onOpen: () -> Unit,
        onMessage: (String) -> Unit,
        onClosed: (String?) -> Unit,
        onFailure: (Throwable) -> Unit,
    ): StreamSocket {
        val request = Request.Builder().url(url).build()
        val webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                onMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Acknowledge the server close; onClosed follows and triggers a reconnect.
                webSocket.close(code, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onClosed(reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onFailure(t)
            }
        })
        return object : StreamSocket {
            override fun send(text: String): Boolean = webSocket.send(text)
            override fun close() {
                webSocket.cancel()
            }
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // Market streams are long-lived; OkHttp pings keep the connection alive.
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/**
 * Opens keyless Binance public market-data WebSocket streams.
 *
 * - One connection per stream name at a time: a second collector waits for the first to end.
 * - The socket is closed when the collector is cancelled.
 * - A dropped or failed connection reconnects with exponential backoff and rotates hosts.
 */
class MarketStreamClient(
    private val transport: WebSocketTransport,
    private val hosts: List<String> = DEFAULT_HOSTS,
    private val initialBackoffMs: Long = ReconnectPolicy.INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = ReconnectPolicy.MAX_BACKOFF_MS,
    private val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
) {
    private val streamLocks = ConcurrentHashMap<String, Mutex>()

    fun stream(streamName: String): Flow<StreamUpdate> = channelFlow {
        val lock = streamLocks.getOrPut(streamName) { Mutex() }
        lock.withLock {
            runStream(streamName)
        }
    }

    private suspend fun ProducerScope<StreamUpdate>.runStream(streamName: String) {
        require(hosts.isNotEmpty()) { "At least one WebSocket host is required" }
        var hostIndex = 0
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            val url = hosts[hostIndex % hosts.size].trimEnd('/') + "/ws/" + streamName
            send(StreamUpdate.Phase(SocketPhase.CONNECTING, attempt))
            var opened = false
            var receivedText = false
            var socket: StreamSocket? = null
            try {
                val events = Channel<TransportEvent>(Channel.UNLIMITED)
                socket = transport.open(
                    url = url,
                    onOpen = { events.trySend(TransportEvent.Open) },
                    onMessage = { events.trySend(TransportEvent.Text(it)) },
                    onClosed = { events.trySend(TransportEvent.Closed(it)) },
                    onFailure = { events.trySend(TransportEvent.Failed(it)) },
                )
                val first = withTimeoutOrNull(connectTimeoutMs) { events.receiveCatching().getOrNull() }
                if (first != TransportEvent.Open) {
                    throw IOException("WebSocket connection did not open")
                }
                opened = true
                send(StreamUpdate.Phase(SocketPhase.OPEN, attempt))
                for (event in events) {
                    when (event) {
                        is TransportEvent.Text -> {
                            receivedText = true
                            send(StreamUpdate.Text(event.text))
                        }
                        is TransportEvent.Open -> Unit
                        is TransportEvent.Closed, is TransportEvent.Failed -> break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Connection failed or timed out: retry below with backoff.
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
            if (!currentCoroutineContext().isActive) break
            // Data received on the previous connection resets the backoff.
            if (opened && receivedText) attempt = 0
            // Rotate to the next host only when this host failed to connect.
            if (!opened) hostIndex = (hostIndex + 1) % hosts.size
            val delayMs = ReconnectPolicy.delayFor(attempt, initialBackoffMs, maxBackoffMs)
            attempt = (attempt + 1).coerceAtMost(30)
            send(StreamUpdate.Phase(SocketPhase.RETRY_WAIT, attempt))
            delay(delayMs)
        }
    }

    private sealed interface TransportEvent {
        data object Open : TransportEvent
        data class Text(val text: String) : TransportEvent
        data class Closed(val reason: String?) : TransportEvent
        data class Failed(val error: Throwable) : TransportEvent
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000L

        /** Public Binance market-data hosts, tried in order when a connection fails. */
        val DEFAULT_HOSTS = listOf(
            "wss://stream.binance.com:9443",
            "wss://data-stream.binance.vision",
            "wss://stream.binance.com:443",
        )

        fun tickerStreamName(): String = "btcusdt@ticker"

        fun klineStreamName(timeframe: Timeframe): String = "btcusdt@kline_${timeframe.code}"
    }
}
