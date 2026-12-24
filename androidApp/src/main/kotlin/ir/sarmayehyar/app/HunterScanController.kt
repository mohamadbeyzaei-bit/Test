package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.domain.HunterFlow
import ir.sarmayehyar.domain.HunterDataProvenance
import ir.sarmayehyar.domain.HunterHorizon
import ir.sarmayehyar.domain.HunterMode
import ir.sarmayehyar.domain.HunterRisk
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.StockHunterCandidate
import ir.sarmayehyar.domain.StockHunterScoring
import ir.sarmayehyar.domain.TechnicalIndicators
import ir.sarmayehyar.domain.HunterInput
import ir.sarmayehyar.domain.InstrumentId
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.os.Handler
import android.os.Looper


/** Schedules a callback on the Android main thread and can cancel it. */
fun interface HunterScanCancellation {
    fun cancel()
}

fun interface HunterScanTimeoutScheduler {
    fun schedule(delayMillis: Long, task: () -> Unit): HunterScanCancellation
}

private class MainThreadHunterScanTimeoutScheduler : HunterScanTimeoutScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun schedule(delayMillis: Long, task: () -> Unit): HunterScanCancellation {
        val runnable = Runnable(task)
        handler.postDelayed(runnable, delayMillis)
        return HunterScanCancellation { handler.removeCallbacks(runnable) }
    }
}

interface HunterScanGateway {
    fun fetchMarketWatch(
        query: MarketWatchQuery = MarketWatchQuery(),
        callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit
    )
    fun fetchDailyCandles(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        callback: (ProviderResult<List<MarketCandle>>) -> Unit
    )
    fun fetchClientTypeHistory(
        instrumentId: InstrumentId,
        fromDate: LocalDate,
        throughDate: LocalDate,
        callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit
    )
    fun fetchIntradayIntervals(
        instrumentId: InstrumentId,
        from: Instant,
        until: Instant,
        intervals: Set<CandleInterval>,
        callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit
    ) {
        callback(ProviderResult.Failure(ProviderFailure(
            ProviderFailureKind.PROVIDER_UNAVAILABLE,
            "Intraday history is not supported by this gateway",
            Instant.now(),
            false
        )))
    }
}

data class HunterIntradayIntervalSummary(
    val interval: CandleInterval,
    val candleCount: Int,
    val tradingSessionCount: Int,
    val requiredTradingSessions: Int,
    val sufficientHistory: Boolean,
    val latestClose: BigDecimal?,
    val rsi14: Double?,
    val ema20: Double?,
    val vwap20: Double?,
    val receivedAt: Instant?,
    val message: String?
)

data class HunterScanUiState(
    val loading: Boolean = false,
    val candidates: List<StockHunterCandidate> = emptyList(),
    val intradayByInstrument: Map<String, Map<CandleInterval, HunterIntradayIntervalSummary>> = emptyMap(),
    val universeCount: Int = 0,
    val evaluatedCount: Int = 0,
    val skippedCount: Int = 0,
    val error: String? = null,
    val receivedAt: Instant? = null
)

/**
 * Bounded two-stage hunter scan. A single bulk market-watch request selects
 * at most eight liquid symbols; history and client-flow requests are then
 * made sequentially, never fanned out across the full market.
 */
class HunterScanController(
    private val gateway: HunterScanGateway,
    private val onState: (HunterScanUiState) -> Unit,
    private val timeoutScheduler: HunterScanTimeoutScheduler = MainThreadHunterScanTimeoutScheduler()
) {
    private data class RawCandidate(
        val quote: MarketWatchQuote,
        val candles: List<MarketCandle>,
        val flow: HunterFlow,
        val candlesReceivedAt: Instant,
        val flowReceivedAt: Instant,
        val flowTradingDate: LocalDate
    )

    private var generation = 0
    private var state = HunterScanUiState()
    private var disposed = false
    private var activeTimeout: HunterScanCancellation? = null

    fun scan() {
        if (disposed || state.loading) return
        val token = ++generation
        publish(HunterScanUiState(loading = true))
        val finishMarketWatch = armRequestTimeout(token) {
            publish(HunterScanUiState(error = "مهلت دریافت اطلاعات بازار به پایان رسید"))
        }
        try {
            gateway.fetchMarketWatch { result ->
            if (!finishMarketWatch()) return@fetchMarketWatch
            if (token != generation) return@fetchMarketWatch
            when (result) {
                is ProviderResult.Failure -> publish(HunterScanUiState(error = result.error.message))
                is ProviderResult.Success -> {
                    val shortlist = result.value.asSequence()
                        .filter { (it.tradedVolume ?: BigDecimal.ZERO).signum() > 0 }
                        .filter { (it.tradedValueRial ?: BigDecimal.ZERO).signum() > 0 }
                        .sortedByDescending { it.tradedValueRial }
                        .take(MAX_SYMBOLS)
                        .toList()
                    if (shortlist.isEmpty()) {
                        publish(HunterScanUiState(
                            universeCount = result.value.size,
                            error = "نماد دارای معامله و ارزش معاملات معتبر پیدا نشد"
                        ))
                    } else {
                        val raw = mutableListOf<RawCandidate>()
                        val intradayByInstrument = linkedMapOf<String, Map<CandleInterval, HunterIntradayIntervalSummary>>()
                        var skipped = 0
                        val now = result.receivedAt
                        fun next(index: Int) {
                            if (token != generation) return
                            if (index >= shortlist.size) {
                                val scored = raw.mapNotNull { item ->
                                    val turnover = item.quote.tradedValueRial?.toDouble() ?: return@mapNotNull null
                                    val quotePrice = item.quote.lastTradePrice ?: item.quote.closingPrice
                                    val currentMarketPrice = quotePrice?.let { price ->
                                        val outsideSessionRange =
                                            item.quote.minimumPrice?.let { price < it } == true ||
                                                item.quote.maximumPrice?.let { price > it } == true
                                        if (price.signum() <= 0 || outsideSessionRange) return@mapNotNull null
                                        price.toDouble().takeIf { it.isFinite() && it > 0.0 }
                                            ?: return@mapNotNull null
                                    }
                                    val candidate = StockHunterScoring.evaluate(
                                        HunterInput(
                                            instrumentId = item.quote.instrumentId,
                                            symbol = item.quote.symbol,
                                            candles = item.candles,
                                            flow = item.flow,
                                            turnoverRial = turnover,
                                            currentMarketPrice = currentMarketPrice,
                                            // Derive the baseline from qTotCap on the 20 latest completed sessions.
                                            // The scorer keeps turnover neutral if any session value is missing.
                                            averageDailyTurnoverRial20 = null,
                                            marketAverageOneMonthReturnPercent = null,
                                            horizon = HunterHorizon.SWING,
                                            risk = HunterRisk.HIGH,
                                            mode = HunterMode.ALL
                                        )
                                    ) ?: return@mapNotNull null
                                    candidate.copy(
                                        provenance = HunterDataProvenance(
                                            marketWatchReceivedAt = item.quote.receivedAt,
                                            marketWatchEventDate = item.quote.eventDate,
                                            marketWatchEventTime = item.quote.eventTime,
                                            candlesReceivedAt = item.candlesReceivedAt,
                                            clientFlowReceivedAt = item.flowReceivedAt,
                                            clientFlowTradingDate = item.flowTradingDate
                                        )
                                    )
                                }.sortedWith(
                                    compareByDescending<StockHunterCandidate> { it.score }
                                        .thenByDescending { it.turnoverRial }
                                )
                                publish(
                                    HunterScanUiState(
                                        candidates = scored,
                                        intradayByInstrument = intradayByInstrument.toMap(),
                                        universeCount = result.value.size,
                                        evaluatedCount = raw.size,
                                        skippedCount = skipped + raw.size - scored.size,
                                        error = if (scored.isEmpty())
                                            "اطلاعات معتبر کافی برای امتیازدهی نمادهای منتخب دریافت نشد"
                                        else null,
                                        receivedAt = now
                                    )
                                )
                                return
                            }
                            val quote = shortlist[index]
                            val from = now.minus(500, ChronoUnit.DAYS)
                            val finishCandles = armRequestTimeout(token) {
                                skipped++
                                next(index + 1)
                            }
                            try { gateway.fetchDailyCandles(quote.instrumentId, from, now) candleResult@{ candleResult ->
                                if (!finishCandles()) return@candleResult
                                if (token != generation) return@candleResult
                                if (candleResult !is ProviderResult.Success) {
                                    skipped++
                                    next(index + 1)
                                    return@candleResult
                                }
                                // A daily bar is complete only after its Tehran-local
                                // session boundary; never count today's partial bar as history.
                                val completedCandles = candleResult.value
                                    .filter { !it.closeTime.isAfter(now) }
                                    .sortedBy { it.closeTime }
                                val containsInvalidSeries = completedCandles.any {
                                    it.instrumentId != quote.instrumentId ||
                                        it.interval != CandleInterval.ONE_DAY
                                }
                                val containsDuplicateTimes = completedCandles.zipWithNext().any { (previous, current) ->
                                    !current.closeTime.isAfter(previous.closeTime)
                                }
                                val containsOverlappingPeriods = completedCandles.zipWithNext().any { (previous, current) ->
                                    current.openTime.isBefore(previous.closeTime)
                                }
                                if (containsInvalidSeries || containsDuplicateTimes || containsOverlappingPeriods ||
                                    completedCandles.count { it.volume > 0 } < MIN_RETURN_HISTORY_SESSIONS
                                ) {
                                    skipped++
                                    next(index + 1)
                                    return@candleResult
                                }
                                val throughDate = now.atZone(TEHRAN_ZONE).toLocalDate()
                                val fromDate = throughDate.minusDays(FLOW_HISTORY_LOOKBACK_DAYS)
                                val finishFlow = armRequestTimeout(token) {
                                    skipped++
                                    next(index + 1)
                                }
                                try { gateway.fetchClientTypeHistory(quote.instrumentId, fromDate, throughDate) flowResult@{ flowResult ->
                                    if (!finishFlow()) return@flowResult
                                    if (token != generation) return@flowResult
                                    if (flowResult is ProviderResult.Success) {
                                        val latestFlowDay = flowResult.value.asSequence()
                                            .filter { !it.tradingDate.isAfter(throughDate) }
                                            .filter { !it.tradingDate.isBefore(throughDate.minusDays(MAX_FLOW_AGE_DAYS)) }
                                            .maxByOrNull { it.tradingDate }
                                        val flow = latestFlowDay?.toHunterFlow()
                                        if (flow != null && latestFlowDay != null) {
                                            raw += RawCandidate(
                                                quote = quote,
                                                candles = completedCandles,
                                                flow = flow,
                                                candlesReceivedAt = candleResult.receivedAt,
                                                flowReceivedAt = flowResult.receivedAt,
                                                flowTradingDate = latestFlowDay.tradingDate
                                            )
                                            val intradayFrom = now.atZone(TEHRAN_ZONE).toLocalDate()
                                                .minusDays(INTRADAY_CALENDAR_LOOKBACK_DAYS - 1)
                                                .atStartOfDay(TEHRAN_ZONE).toInstant()
                                            val intradayIntervals = setOf(
                                                CandleInterval.FIVE_MINUTES,
                                                CandleInterval.ONE_HOUR,
                                                CandleInterval.THREE_HOURS
                                            )
                                            val finishIntraday = armRequestTimeout(token) {
                                                intradayByInstrument[quote.instrumentId.value] =
                                                    unavailableIntraday(intradayIntervals, now, "مهلت دریافت داده درون‌روزی پایان یافت")
                                                next(index + 1)
                                            }
                                            try {
                                                gateway.fetchIntradayIntervals(
                                                    quote.instrumentId, intradayFrom, now, intradayIntervals
                                                ) intradayResult@{ intradayResult ->
                                                    if (!finishIntraday()) return@intradayResult
                                                    if (token != generation) return@intradayResult
                                                    intradayByInstrument[quote.instrumentId.value] = when (intradayResult) {
                                                        is ProviderResult.Success -> summarizeIntraday(
                                                            quote.instrumentId, intradayResult.value, intradayResult.receivedAt, now
                                                        )
                                                        is ProviderResult.Failure -> unavailableIntraday(
                                                            intradayIntervals, intradayResult.error.occurredAt, intradayResult.error.message
                                                        )
                                                    }
                                                    next(index + 1)
                                                }
                                            } catch (_: Exception) {
                                                if (finishIntraday()) {
                                                    intradayByInstrument[quote.instrumentId.value] =
                                                        unavailableIntraday(intradayIntervals, now, "دریافت تاریخچه درون‌روزی ناموفق بود")
                                                    next(index + 1)
                                                }
                                            }
                                            return@flowResult
                                        } else skipped++
                                    } else skipped++
                                    next(index + 1)
                                } } catch (_: Exception) { if (finishFlow()) { skipped++; next(index + 1) } }
                            } } catch (_: Exception) { if (finishCandles()) { skipped++; next(index + 1) } }
                        }
                        next(0)
                    }
                }
            }
            }
        } catch (_: Exception) {
            if (finishMarketWatch()) publish(HunterScanUiState(error = "دریافت اطلاعات بازار ناموفق بود"))
        }
    }

    fun invalidate() {
        if (!disposed) {
            generation++
            cancelActiveTimeout()
            if (state.loading) publish(state.copy(loading = false))
        }
    }

    /**
     * Terminal lifecycle operation. Invalidates every in-flight callback and
     * prevents future scans without emitting state into a disposed Compose UI.
     */
    fun dispose() {
        if (disposed) return
        disposed = true
        generation++
        cancelActiveTimeout()
    }

    /**
     * Gives every asynchronous gateway stage a bounded lifetime. The returned
     * completion function is single-use, so a late callback cannot advance the
     * scan twice after its timeout has already fired.
     */
    private fun armRequestTimeout(token: Int, onTimeout: () -> Unit): () -> Boolean {
        val completed = AtomicBoolean(false)
        lateinit var cancellation: HunterScanCancellation
        cancellation = timeoutScheduler.schedule(REQUEST_TIMEOUT_MILLIS) {
            if (disposed || token != generation || !completed.compareAndSet(false, true)) {
                return@schedule
            }
            if (activeTimeout === cancellation) activeTimeout = null
            onTimeout()
        }
        activeTimeout = cancellation
        return {
            if (!completed.compareAndSet(false, true)) {
                false
            } else {
                cancellation.cancel()
                if (activeTimeout === cancellation) activeTimeout = null
                true
            }
        }
    }

    private fun cancelActiveTimeout() {
        activeTimeout?.cancel()
        activeTimeout = null
    }

    private fun publish(next: HunterScanUiState) {
        if (disposed) return
        state = next
        onState(next)
    }

    private fun summarizeIntraday(
        instrumentId: InstrumentId,
        data: Map<CandleInterval, List<MarketCandle>>,
        receivedAt: Instant,
        now: Instant
    ): Map<CandleInterval, HunterIntradayIntervalSummary> {
        val requirements = mapOf(
            CandleInterval.FIVE_MINUTES to 1,
            CandleInterval.ONE_HOUR to 2,
            CandleInterval.THREE_HOURS to 3
        )
        return requirements.mapValues { (interval, requiredSessions) ->
            val series = data[interval].orEmpty().filter { !it.closeTime.isAfter(now) }.sortedBy { it.closeTime }
            val invalid = series.any { it.instrumentId != instrumentId || it.interval != interval } ||
                series.zipWithNext().any { (a, b) ->
                    !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
                }
            val sessionDates = series.map { it.openTime.atZone(TEHRAN_ZONE).toLocalDate() }.distinct()
            val sufficient = !invalid && sessionDates.size >= requiredSessions
            val selectedDates = sessionDates.takeLast(requiredSessions).toSet()
            val selected = series.filter { it.openTime.atZone(TEHRAN_ZONE).toLocalDate() in selectedDates }
            val closes = selected.map { it.close.toDouble() }
            HunterIntradayIntervalSummary(
                interval = interval,
                candleCount = selected.size,
                tradingSessionCount = minOf(sessionDates.size, requiredSessions),
                requiredTradingSessions = requiredSessions,
                sufficientHistory = sufficient,
                latestClose = selected.lastOrNull()?.close,
                rsi14 = TechnicalIndicators.rsi(closes),
                ema20 = TechnicalIndicators.ema(closes, 20),
                vwap20 = TechnicalIndicators.vwap(selected, 20),
                receivedAt = receivedAt,
                message = when {
                    invalid -> "داده تکراری، هم‌پوشان یا متعلق به نماد دیگر"
                    !sufficient -> "تاریخچه کافی نیست"
                    else -> null
                }
            )
        }
    }

    private fun unavailableIntraday(
        intervals: Set<CandleInterval>,
        receivedAt: Instant,
        message: String
    ): Map<CandleInterval, HunterIntradayIntervalSummary> =
        intervals.associateWith { interval ->
            HunterIntradayIntervalSummary(
                interval, 0, 0,
                when (interval) {
                    CandleInterval.FIVE_MINUTES -> 1
                    CandleInterval.ONE_HOUR -> 2
                    CandleInterval.THREE_HOURS -> 3
                    else -> 0
                },
                false, null, null, null, null, receivedAt, message
            )
        }

    private fun ClientTypeDailyActivity.toHunterFlow(): HunterFlow? =
        try {
            HunterFlow(
                individualBuyVolume = naturalBuyVolume.longValueExact(),
                individualSellVolume = naturalSellVolume.longValueExact(),
                individualBuyCount = naturalBuyCount.toIntExact(),
                individualSellCount = naturalSellCount.toIntExact(),
                individualBuyValueRial = naturalBuyValue,
                individualSellValueRial = naturalSellValue
            ).takeIf { it.isUsableObservation() }
        } catch (_: ArithmeticException) {
            null
        }

    private fun Long.toIntExact(): Int {
        if (this < 0L || this > Int.MAX_VALUE) throw ArithmeticException("Count outside Int range")
        return toInt()
    }

    private companion object {
        const val MAX_SYMBOLS = 8
        // 120 prior sessions plus the current session are required for a six-month return.
        const val MIN_RETURN_HISTORY_SESSIONS = 121
        const val REQUEST_TIMEOUT_MILLIS = 25_000L
        const val FLOW_HISTORY_LOOKBACK_DAYS = 14L
        const val MAX_FLOW_AGE_DAYS = 10L
        const val INTRADAY_CALENDAR_LOOKBACK_DAYS = 10L
        val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")
    }
}
