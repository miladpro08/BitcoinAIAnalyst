package com.bitcoinai.analyst

import com.bitcoinai.analyst.data.live.MarketStreamClient
import com.bitcoinai.analyst.data.live.SocketPhase
import com.bitcoinai.analyst.data.live.StreamUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarketStreamClientTest {

    private fun TestScope.collect(
        client: MarketStreamClient,
        stream: String,
        updates: MutableList<StreamUpdate>,
    ): Job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        client.stream(stream).collect { updates += it }
    }

    private fun phases(updates: List<StreamUpdate>): List<SocketPhase> =
        updates.filterIsInstance<StreamUpdate.Phase>().map { it.phase }

    @Test
    fun connectsDeliversMessagesAndClosesSocketOnCancel() = runTest {
        val transport = FakeStreamTransport()
        val client = MarketStreamClient(transport, hosts = listOf("wss://a.test"), connectTimeoutMs = 1_000)
        val updates = mutableListOf<StreamUpdate>()
        val job = collect(client, "btcusdt@ticker", updates)
        runCurrent()

        assertEquals(listOf("wss://a.test/ws/btcusdt@ticker"), transport.urls)
        assertEquals(SocketPhase.OPEN, (updates.last() as StreamUpdate.Phase).phase)
        assertEquals(0, transport.sockets[0].closedCount)

        transport.sockets[0].emit("""{"e":"24hrTicker"}""")
        runCurrent()
        assertEquals(StreamUpdate.Text("""{"e":"24hrTicker"}"""), updates.last())

        job.cancel()
        runCurrent()
        assertEquals(1, transport.sockets[0].closedCount)

        // No reconnect after cancellation.
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(1, transport.sockets.size)
    }

    @Test
    fun reconnectsWithExponentialBackoffAndResetsAfterData() = runTest {
        val transport = FakeStreamTransport()
        val client = MarketStreamClient(
            transport,
            hosts = listOf("wss://a.test"),
            initialBackoffMs = 1_000,
            maxBackoffMs = 30_000,
            connectTimeoutMs = 1_000,
        )
        val updates = mutableListOf<StreamUpdate>()
        collect(client, "btcusdt@ticker", updates)
        runCurrent()
        assertEquals(1, transport.sockets.size)

        // First drop without data: wait 1s.
        transport.sockets[0].serverClose()
        runCurrent()
        assertEquals(SocketPhase.RETRY_WAIT, (updates.last() as StreamUpdate.Phase).phase)
        advanceTimeBy(999)
        runCurrent()
        assertEquals(1, transport.sockets.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, transport.sockets.size)

        // Second drop: wait 2s.
        transport.sockets[1].serverClose()
        runCurrent()
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(2, transport.sockets.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, transport.sockets.size)

        // Third drop: wait 4s.
        transport.sockets[2].serverClose()
        runCurrent()
        advanceTimeBy(3_999)
        runCurrent()
        assertEquals(3, transport.sockets.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(4, transport.sockets.size)

        // Receiving data resets the backoff: the next drop waits 1s again.
        transport.sockets[3].emit("tick")
        runCurrent()
        transport.sockets[3].serverClose()
        runCurrent()
        advanceTimeBy(999)
        runCurrent()
        assertEquals(4, transport.sockets.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(5, transport.sockets.size)
        assertEquals(SocketPhase.OPEN, phases(updates).last())
        assertTrue(phases(updates).count { it == SocketPhase.RETRY_WAIT } >= 4)
    }

    @Test
    fun rotatesToNextHostWhenConnectionFails() = runTest {
        val transport = FakeStreamTransport().apply { failUrls += "wss://a.test" }
        val client = MarketStreamClient(
            transport,
            hosts = listOf("wss://a.test", "wss://b.test"),
            initialBackoffMs = 1_000,
            connectTimeoutMs = 1_000,
        )
        val updates = mutableListOf<StreamUpdate>()
        collect(client, "btcusdt@ticker", updates)
        runCurrent()
        assertEquals(listOf("wss://a.test/ws/btcusdt@ticker"), transport.urls)
        assertTrue(transport.sockets[0].closed)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(
            listOf("wss://a.test/ws/btcusdt@ticker", "wss://b.test/ws/btcusdt@ticker"),
            transport.urls,
        )
        assertEquals(SocketPhase.OPEN, phases(updates).last())
    }

    @Test
    fun silentConnectionTimesOutAndRetries() = runTest {
        val transport = FakeStreamTransport().apply { autoOpen = false }
        val client = MarketStreamClient(
            transport,
            hosts = listOf("wss://a.test"),
            initialBackoffMs = 1_000,
            connectTimeoutMs = 500,
        )
        val updates = mutableListOf<StreamUpdate>()
        collect(client, "btcusdt@ticker", updates)
        runCurrent()
        assertEquals(1, transport.sockets.size)
        assertEquals(SocketPhase.CONNECTING, phases(updates).last())

        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, transport.sockets[0].closedCount)
        assertEquals(SocketPhase.RETRY_WAIT, phases(updates).last())

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, transport.sockets.size)
        assertEquals(SocketPhase.CONNECTING, phases(updates).last())
        // When the second socket opens, the client reports OPEN.
        transport.sockets[1].openNow()
        runCurrent()
        assertEquals(SocketPhase.OPEN, phases(updates).last())
    }

    @Test
    fun oneConnectionPerStreamAndNewCollectorWaitsForOldOne() = runTest {
        val transport = FakeStreamTransport()
        val client = MarketStreamClient(transport, hosts = listOf("wss://a.test"), connectTimeoutMs = 1_000)
        val first = mutableListOf<StreamUpdate>()
        val second = mutableListOf<StreamUpdate>()
        val job1 = collect(client, "btcusdt@kline_1h", first)
        runCurrent()
        assertEquals(1, transport.sockets.size)

        // A second collector for the same stream must wait: no duplicate socket.
        val job2 = collect(client, "btcusdt@kline_1h", second)
        runCurrent()
        assertEquals(1, transport.sockets.size)
        assertTrue(second.isEmpty())

        // Cancelling the first closes its socket, then the second opens exactly one.
        job1.cancel()
        runCurrent()
        assertEquals(1, transport.sockets[0].closedCount)
        assertEquals(2, transport.sockets.size)
        assertEquals(SocketPhase.OPEN, phases(second).last())

        // A different stream name can run at the same time.
        val tickerUpdates = mutableListOf<StreamUpdate>()
        collect(client, "btcusdt@ticker", tickerUpdates)
        runCurrent()
        assertEquals(3, transport.sockets.size)
        assertEquals("wss://a.test/ws/btcusdt@ticker", transport.sockets[2].url)

        job2.cancel()
        runCurrent()
        assertEquals(1, transport.sockets[1].closedCount)
    }

    @Test
    fun malformedFramesAreDeliveredSafelyAndDoNotBreakTheSocket() = runTest {
        val transport = FakeStreamTransport()
        val client = MarketStreamClient(transport, hosts = listOf("wss://a.test"), connectTimeoutMs = 1_000)
        val updates = mutableListOf<StreamUpdate>()
        collect(client, "btcusdt@ticker", updates)
        runCurrent()

        transport.sockets[0].emit("not-json-at-all")
        transport.sockets[0].emit("")
        transport.sockets[0].emit(StreamFixtures.tickerJson(price = 50_000.0, eventTime = 1_799_999_999_000L))
        runCurrent()

        val texts = updates.filterIsInstance<StreamUpdate.Text>().map { it.text }
        assertEquals(3, texts.size)
        assertEquals(1, transport.sockets.size) // same socket, no reconnect
        assertEquals(0, transport.sockets[0].closedCount)
    }

    @Test
    fun failureEventTriggersReconnect() = runTest {
        val transport = FakeStreamTransport()
        val client = MarketStreamClient(
            transport,
            hosts = listOf("wss://a.test"),
            initialBackoffMs = 1_000,
            connectTimeoutMs = 1_000,
        )
        collect(client, "btcusdt@ticker", mutableListOf())
        runCurrent()
        assertEquals(1, transport.sockets.size)

        transport.sockets[0].fail()
        runCurrent()
        assertEquals(1, transport.sockets[0].closedCount)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, transport.sockets.size)
        assertEquals(0, transport.sockets[1].closedCount)
    }
}
