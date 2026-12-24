package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ClientTypeHistoryQuery
import ir.sarmayehyar.data.provider.ClientTypeHistoryProvider
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.CandleHistoryProvider
import ir.sarmayehyar.data.provider.InstrumentSearchQuery
import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.MarketSnapshotProvider
import ir.sarmayehyar.data.provider.MarketWatchProvider
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.tsetmc.TsetmcCandleHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcClientTypeHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcInstrumentSearchProvider
import ir.sarmayehyar.data.tsetmc.TsetmcIntradayCandleHistoryProvider
import ir.sarmayehyar.data.tsetmc.TsetmcMarketSnapshotProvider
import ir.sarmayehyar.data.tsetmc.TsetmcMarketWatchProvider
import ir.sarmayehyar.data.tsetmc.TsetmcRawClient
import ir.sarmayehyar.data.tsetmc.TsetmcUrlConnectionTransport
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import java.time.Instant
import java.time.LocalDate
import ir.sarmayehyar.domain.MarketSnapshot
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android composition root for typed TSETMC providers.
 * All network/provider work runs off the UI thread; callbacks return on main.
 */
class TsetmcAndroidGateway(
    private val worker: ExecutorService = Executors.newFixedThreadPool(2),
    private val client: TsetmcRawClient = TsetmcRawClient(TsetmcUrlConnectionTransport()),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) : AutoCloseable, HunterScanGateway {
    private val searchProvider = TsetmcInstrumentSearchProvider(client)
    private val candleHistoryProvider: CandleHistoryProvider = TsetmcCandleHistoryProvider(client)
    private val intradayCandleHistoryProvider = TsetmcIntradayCandleHistoryProvider(client)
    private val clientTypeHistoryProvider: ClientTypeHistoryProvider = TsetmcClientTypeHistoryProvider(client)
    private val snapshotProvider: MarketSnapshotProvider = TsetmcMarketSnapshotProvider(client)
    private val marketWatchProvider: MarketWatchProvider = TsetmcMarketWatchProvider(client)
    private val closed = AtomicBoolean(false)

    fun search(text: String, callback: (ProviderResult<List<InstrumentSearchResult>>) -> Unit) =
        submit(callback) { searchProvider.search(InstrumentSearchQuery(text)) }

    override fun fetchDailyCandles(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit
    ) = submit(callback) {
        candleHistoryProvider.fetchCandles(CandleQuery(instrumentId, CandleInterval.ONE_DAY, from, until))
    }

    /** Fetches independently aggregated 5m, 1h or 3h bars from TSETMC trade history. */
    fun fetchIntradayCandles(
        instrumentId: InstrumentId,
        interval: CandleInterval,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit
    ) = submit(callback) {
        intradayCandleHistoryProvider.fetchCandles(CandleQuery(instrumentId, interval, from, until))
    }

    /** Fetches all requested intraday resolutions from one daily trade-history download. */
    override fun fetchIntradayIntervals(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        intervals: Set<CandleInterval>,
        callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit
    ) = submit(callback) {
        intradayCandleHistoryProvider.fetchIntervals(instrumentId, from, until, intervals)
    }

    override fun fetchMarketWatch(
        query: MarketWatchQuery,
        callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit
    ) = submit(callback) { marketWatchProvider.fetchMarketWatch(query) }

    fun fetchSnapshot(instrumentId: InstrumentId, callback: (ProviderResult<MarketSnapshot>) -> Unit) =
        submit(callback) { snapshotProvider.fetchSnapshot(instrumentId) }

    override fun fetchClientTypeHistory(
        instrumentId: InstrumentId,
        fromDate: LocalDate,
        throughDate: LocalDate,
        callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit
    ) = submit(callback) {
        clientTypeHistoryProvider.fetchClientTypeHistory(
            ClientTypeHistoryQuery(instrumentId, fromDate, throughDate)
        )
    }

    /**
     * Retries only explicitly retryable provider failures. Invalid payloads,
     * rejected requests and other permanent failures are never retried.
     * Every request is bounded to three attempts and reports one terminal result.
     */
    private fun <T> submit(
        callback: (ProviderResult<T>) -> Unit,
        request: () -> ProviderResult<T>
    ) {
        if (closed.get()) return
        try {
            worker.execute {
                if (closed.get()) return@execute
                val result = executeWithRetry(request)
                mainHandler.post { if (!closed.get()) callback(result) }
            }
        } catch (_: RejectedExecutionException) {
            if (!closed.get()) {
                val failure = failed<T>(
                    ProviderFailureKind.UNKNOWN,
                    "TSETMC request could not be scheduled",
                    retryable = false
                )
                mainHandler.post { if (!closed.get()) callback(failure) }
            }
        }
    }

    private fun <T> executeWithRetry(request: () -> ProviderResult<T>): ProviderResult<T> {
        for (attempt in 0..2) {
            if (closed.get() || Thread.currentThread().isInterrupted) {
                return failed(ProviderFailureKind.UNKNOWN, "TSETMC request was cancelled", false)
            }
            val result = try {
                request()
            } catch (_: Exception) {
                failed<T>(ProviderFailureKind.UNKNOWN, "TSETMC provider request failed", retryable = false)
            }
            val failure = result as? ProviderResult.Failure ?: return result
            if (!failure.error.retryable || attempt == 2) return result
            try {
                Thread.sleep(if (attempt == 0) 800L else 2_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return failed(ProviderFailureKind.UNKNOWN, "TSETMC request was interrupted", false)
            }
        }
        return failed(ProviderFailureKind.UNKNOWN, "TSETMC request failed", false)
    }

    private fun <T> failed(
        kind: ProviderFailureKind,
        message: String,
        retryable: Boolean
    ): ProviderResult<T> = ProviderResult.Failure(
        ProviderFailure(kind, message, Instant.now(), retryable)
    )

    override fun close() {
        if (closed.compareAndSet(false, true)) worker.shutdownNow()
    }
}
