package com.bitcoinai.analyst.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitcoinai.analyst.analysis.ResearchAssessment
import com.bitcoinai.analyst.core.Candle
import com.bitcoinai.analyst.core.Ticker
import com.bitcoinai.analyst.core.Timeframe
import com.bitcoinai.analyst.data.MarketDataSource
import com.bitcoinai.analyst.data.MarketRepository
import com.bitcoinai.analyst.data.MarketSnapshot
import com.bitcoinai.analyst.data.live.ConnectionStatusResolver
import com.bitcoinai.analyst.data.live.LiveCandleMerger
import com.bitcoinai.analyst.data.live.LiveTicker
import com.bitcoinai.analyst.data.live.MarketStreamClient
import com.bitcoinai.analyst.data.live.SocketPhase
import com.bitcoinai.analyst.data.live.StreamParsers
import com.bitcoinai.analyst.data.live.StreamStatus
import com.bitcoinai.analyst.data.live.StreamUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DashboardUiState(
    val timeframe: Timeframe = Timeframe.H1,
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val snapshot: MarketSnapshot? = null,
    val error: String? = null,
    val priceStatus: StreamStatus = StreamStatus.CACHED,
    val chartStatus: StreamStatus = StreamStatus.CACHED,
    val lastPriceEventAt: Long? = null,
    val lastChartEventAt: Long? = null,
)

/**
 * Dashboard state holder.
 *
 * - The REST snapshot (via [MarketDataSource]) supplies history, 24h stats, sentiment and the first analysis.
 * - A ticker WebSocket updates the price only. A kline WebSocket updates the selected timeframe's candles.
 * - UI emissions are throttled; the full analysis is recomputed only when a candle closes or a new one starts.
 * - When streaming is unavailable, the REST/cached snapshot stays visible with a non-LIVE status.
 */
class DashboardViewModel(
    private val repository: MarketDataSource,
    private val streamClient: MarketStreamClient? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
    private val staleAfterMs: Long = ConnectionStatusResolver.STALE_AFTER_MS,
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardUiState())
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var tickerJob: Job? = null
    private var klineJob: Job? = null
    private var flushJob: Job? = null
    private var recalcJob: Job? = null
    private var statusJob: Job? = null
    private var recalcQueued = false

    private var tickerPhase = SocketPhase.STOPPED
    private var klinePhase = SocketPhase.STOPPED
    private var liveTicker: LiveTicker? = null
    private var lastTickerEventAt: Long? = null
    private var lastKlineEventAt: Long? = null
    private var liveTimeframe: Timeframe? = null
    private var liveCandles: List<Candle>? = null
    private var liveAssessment: ResearchAssessment? = null
    private var klineGeneration = 0
    private var lastEmitAt = 0L

    init {
        // Load the timeframe represented by the initial UI state. Loading a different
        // timeframe here makes the completion guard discard the result and leaves the
        // dashboard permanently showing its loading state.
        load(_state.value.timeframe)
        startTickerStream()
        restartKlineStream(_state.value.timeframe)
        if (streamClient != null) startStatusWatchdog()
    }

    fun selectTimeframe(timeframe: Timeframe) {
        if (timeframe == _state.value.timeframe && _state.value.snapshot != null) return
        flushJob?.cancel()
        flushJob = null
        _state.update {
            it.copy(
                timeframe = timeframe,
                snapshot = null,
                error = null,
                chartStatus = StreamStatus.CACHED,
                lastChartEventAt = null,
            )
        }
        load(timeframe)
        restartKlineStream(timeframe)
    }

    fun refresh() {
        load(_state.value.timeframe)
    }

    private fun load(timeframe: Timeframe) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val snapshot = repository.loadSnapshot(timeframe)
                if (_state.value.timeframe != timeframe) return@launch
                val fatal = snapshot.candles.isEmpty() && snapshot.ticker == null
                _state.update {
                    it.copy(
                        loading = false,
                        loadedOnce = true,
                        snapshot = snapshot,
                        error = if (fatal) {
                            snapshot.candlesError ?: snapshot.tickerError ?: "No market data available."
                        } else null,
                    )
                }
                // Overlay any live events that arrived while the REST snapshot was loading.
                publishNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_state.value.timeframe != timeframe) return@launch
                _state.update {
                    it.copy(loading = false, loadedOnce = true, error = e.message ?: "Unable to load market data.")
                }
                publishNow()
            }
        }
    }

    // ---------- WebSocket subscriptions ----------

    private fun startTickerStream() {
        tickerJob?.cancel()
        val client = streamClient
        if (client == null) {
            tickerPhase = SocketPhase.STOPPED
            return
        }
        tickerPhase = SocketPhase.CONNECTING
        tickerJob = viewModelScope.launch {
            try {
                client.stream(MarketStreamClient.tickerStreamName()).collect { update ->
                    when (update) {
                        is StreamUpdate.Phase -> {
                            tickerPhase = update.phase
                            publishNow()
                        }
                        is StreamUpdate.Text -> handleTickerText(update.text)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tickerPhase = SocketPhase.STOPPED
                publishNow()
            }
        }
    }

    private fun restartKlineStream(timeframe: Timeframe) {
        klineGeneration++
        val generation = klineGeneration
        klineJob?.cancel()
        klineJob = null
        liveTimeframe = timeframe
        liveCandles = null
        liveAssessment = null
        lastKlineEventAt = null
        klinePhase = SocketPhase.STOPPED
        val client = streamClient ?: return
        klinePhase = SocketPhase.CONNECTING
        klineJob = viewModelScope.launch {
            try {
                client.stream(MarketStreamClient.klineStreamName(timeframe)).collect { update ->
                    if (generation != klineGeneration) return@collect
                    when (update) {
                        is StreamUpdate.Phase -> {
                            klinePhase = update.phase
                            publishNow()
                        }
                        is StreamUpdate.Text -> handleKlineText(update.text, timeframe)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == klineGeneration) {
                    klinePhase = SocketPhase.STOPPED
                    publishNow()
                }
            }
        }
    }

    private fun handleTickerText(text: String) {
        val ticker = StreamParsers.parseTickerEvent(text, clock()) ?: return
        liveTicker = ticker
        lastTickerEventAt = clock()
        requestPublish()
    }

    private fun handleKlineText(text: String, timeframe: Timeframe) {
        val snapshot = _state.value.snapshot ?: return
        if (snapshot.timeframe != timeframe) return
        val kline = StreamParsers.parseKlineEvent(text, timeframe, clock()) ?: return
        val base = liveCandles ?: snapshot.candles
        if (base.isEmpty()) return
        val now = clock()
        val result = LiveCandleMerger.merge(base, kline, MarketRepository.CHART_CANDLE_LIMIT, now)
        if (result.ignored) return
        liveCandles = result.candles
        liveTimeframe = timeframe
        lastKlineEventAt = now
        if (result.needsRecalculation) requestRecalculation()
        requestPublish()
    }

    /** Turns a silent open stream into STALE without polling any REST endpoint. */
    private fun startStatusWatchdog() {
        statusJob?.cancel()
        statusJob = viewModelScope.launch {
            while (isActive) {
                delay(STATUS_WATCH_MS)
                val current = _state.value
                val snapshot = current.snapshot ?: continue
                val now = clock()
                val priceStatus = ConnectionStatusResolver.resolve(
                    phase = tickerPhase,
                    lastEventAt = lastTickerEventAt,
                    now = now,
                    hasSnapshotData = snapshot.ticker != null,
                    snapshotIsLiveRest = snapshot.tickerLive,
                    staleAfterMs = staleAfterMs,
                )
                val chartStatus = ConnectionStatusResolver.resolve(
                    phase = klinePhase,
                    lastEventAt = lastKlineEventAt,
                    now = now,
                    hasSnapshotData = snapshot.candles.isNotEmpty(),
                    snapshotIsLiveRest = snapshot.candlesLive,
                    staleAfterMs = staleAfterMs,
                )
                if (priceStatus != current.priceStatus || chartStatus != current.chartStatus) {
                    publishNow()
                }
            }
        }
    }

    // ---------- Analysis ----------

    private fun requestRecalculation() {
        if (recalcJob?.isActive == true) {
            recalcQueued = true
            return
        }
        recalcJob = viewModelScope.launch {
            while (true) {
                val timeframe = liveTimeframe ?: return@launch
                val candles = liveCandles ?: return@launch
                val sentiment = _state.value.snapshot?.sentiment
                val assessment = try {
                    repository.recalculateAssessment(timeframe, candles, sentiment, clock())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (liveTimeframe == timeframe) {
                    liveAssessment = assessment
                    publishNow()
                }
                if (!recalcQueued) break
                recalcQueued = false
            }
        }
    }

    // ---------- Throttled UI emission ----------

    private fun requestPublish() {
        val now = clock()
        val elapsed = now - lastEmitAt
        val remaining = throttleMs - elapsed
        if (remaining <= 0L) {
            flushJob?.cancel()
            flushJob = null
            publishNow()
        } else if (flushJob?.isActive != true) {
            flushJob = viewModelScope.launch {
                delay(remaining)
                flushJob = null
                publishNow()
            }
        }
    }

    private fun publishNow() {
        val now = clock()
        lastEmitAt = now
        val current = _state.value
        val snapshot = current.snapshot
        var newSnapshot = snapshot
        if (snapshot != null) {
            var s = snapshot
            val live = liveTicker
            if (live != null) {
                val base = snapshot.ticker
                // Price comes from the stream. REST 24h stats are kept when present.
                val merged = Ticker(
                    price = live.price,
                    changePercent24h = base?.changePercent24h ?: live.changePercent24h,
                    high24h = base?.high24h ?: live.high24h,
                    low24h = base?.low24h ?: live.low24h,
                    quoteVolume24h = base?.quoteVolume24h ?: live.quoteVolume24h,
                    openTime = base?.openTime,
                    source = TICKER_SOURCE,
                    fetchedAt = live.eventTime.takeIf { it > 0L } ?: now,
                )
                s = s.copy(ticker = merged, tickerLive = true, tickerError = null)
            }
            val candles = liveCandles
            if (candles != null && liveTimeframe == snapshot.timeframe) {
                val restLast = snapshot.candles.lastOrNull()?.openTime
                val liveLast = candles.lastOrNull()?.openTime
                if (restLast == null || (liveLast != null && liveLast >= restLast)) {
                    s = s.copy(
                        candles = candles,
                        candlesLive = true,
                        candlesError = null,
                        assessment = liveAssessment ?: s.assessment,
                    )
                }
            }
            newSnapshot = s
        }
        val priceStatus = ConnectionStatusResolver.resolve(
            phase = tickerPhase,
            lastEventAt = lastTickerEventAt,
            now = now,
            hasSnapshotData = newSnapshot?.ticker != null,
            snapshotIsLiveRest = newSnapshot?.tickerLive == true,
            staleAfterMs = staleAfterMs,
        )
        val chartStatus = ConnectionStatusResolver.resolve(
            phase = klinePhase,
            lastEventAt = lastKlineEventAt,
            now = now,
            hasSnapshotData = newSnapshot?.candles?.isNotEmpty() == true,
            snapshotIsLiveRest = newSnapshot?.candlesLive == true,
            staleAfterMs = staleAfterMs,
        )
        if (newSnapshot != null && priceStatus == StreamStatus.LIVE && chartStatus == StreamStatus.LIVE) {
            newSnapshot = newSnapshot.copy(isStale = false)
        }
        _state.value = current.copy(
            snapshot = newSnapshot,
            priceStatus = priceStatus,
            chartStatus = chartStatus,
            lastPriceEventAt = lastTickerEventAt,
            lastChartEventAt = lastKlineEventAt,
        )
    }

    companion object {
        /** UI update interval; the newest received price is always kept. */
        const val DEFAULT_THROTTLE_MS = 300L
        private const val STATUS_WATCH_MS = 1_000L
        private const val TICKER_SOURCE = "Binance WebSocket (btcusdt@ticker)"
    }
}
