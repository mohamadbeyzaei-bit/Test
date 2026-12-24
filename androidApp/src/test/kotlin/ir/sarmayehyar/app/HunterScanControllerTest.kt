package ir.sarmayehyar.app

import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HunterScanControllerTest {
    private val now = Instant.parse("2026-12-23T09:00:00Z")

    @Test
    fun scanEvaluatesAtMostEightHighestTurnoverSymbols() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success((1..12).map { quote(it, it.toLong() * 60_000_000_000L) }, now))

        assertEquals(8, gateway.candleRequests.size)
        assertEquals((12 downTo 5).map { "INS$it" }, gateway.candleRequests.map { it.value })
        assertEquals(8, gateway.flowRequests.size)
        assertEquals(12, states.last().universeCount)
        assertEquals(8, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        val provenance = states.last().candidates.first().provenance!!
        assertEquals(now, provenance.marketWatchReceivedAt)
        assertEquals(20261223, provenance.marketWatchEventDate)
        assertEquals(123045, provenance.marketWatchEventTime)
        assertEquals(now, provenance.candlesReceivedAt)
        assertEquals(now, provenance.clientFlowReceivedAt)
        assertEquals(LocalDate.parse("2026-12-23"), provenance.clientFlowTradingDate)
        assertFalse(states.last().loading)
    }

    @Test
    fun liveMarketWatchPriceIsPassedIntoHunterScoring() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L).copy(
            lastTradePrice = BigDecimal("110"), closingPrice = BigDecimal("109"),
            minimumPrice = BigDecimal("108"), maximumPrice = BigDecimal("111")
        )), now))
        assertEquals(1, gateway.candleRequests.size)
        assertTrue(states.last().candidates.isNotEmpty())
        assertEquals(110.0, states.last().candidates.first().lastPrice, 0.0001)
    }

    @Test
    fun outOfRangeLiveQuotePriceIsNotSilentlyReplacedByHistoricalPrice() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L).copy(
            lastTradePrice = BigDecimal("112"), closingPrice = BigDecimal("109"),
            minimumPrice = BigDecimal("108"), maximumPrice = BigDecimal("111")
        )), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun zeroLiveQuotePriceIsRejectedInsteadOfFallingBackToHistory() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L).copy(
            lastTradePrice = BigDecimal.ZERO, closingPrice = BigDecimal("109"),
            minimumPrice = BigDecimal("108"), maximumPrice = BigDecimal("111")
        )), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun synchronousMarketWatchExceptionEndsLoading() {
        val gateway = FakeHunterGateway().apply { throwMarketWatch = true }
        val states = mutableListOf<HunterScanUiState>()
        HunterScanController(gateway, states::add, FakeTimeoutScheduler()).scan()
        assertFalse(states.last().loading)
        assertEquals("دریافت اطلاعات بازار ناموفق بود", states.last().error)
    }

    @Test
    fun synchronousCandleExceptionSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway().apply { throwCandles = true }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
        assertTrue(gateway.flowRequests.isEmpty())
    }

    @Test
    fun synchronousClientFlowExceptionSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway().apply { throwFlow = true }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
        assertTrue(states.last().candidates.isEmpty())
    }

    @Test
    fun marketWatchFailureIsReportedWithoutStartingSymbolRequests() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Failure(
            ProviderFailure(ProviderFailureKind.NETWORK, "offline", now, retryable = true)
        ))

        assertEquals("offline", states.last().error)
        assertFalse(states.last().loading)
        assertTrue(gateway.candleRequests.isEmpty())
        assertTrue(gateway.flowRequests.isEmpty())
    }

    @Test
    fun zeroVolumeOrZeroValueQuotesAreExcludedFromShortlist() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(
            quote(1, 100, volume = 0),
            quote(2, 0),
            quote(3, 60_000_000_000L)
        ), now))

        assertEquals(listOf("INS3"), gateway.candleRequests.map { it.value })
        assertEquals(3, states.last().universeCount)
    }

    @Test
    fun emptyMarketWatchRetainsUniverseCountAndDoesNotRequestHistory() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))

        assertEquals(0, states.last().universeCount)
        assertNotNull(states.last().error)
        assertTrue(gateway.candleRequests.isEmpty())
    }

    @Test
    fun invalidateStopsLoadingAllowsRescanAndIgnoresStaleMarketWatchResponse() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val staleCallback = gateway.marketWatchCallback!!
        controller.invalidate()

        assertFalse(states.last().loading)
        assertEquals(2, states.size)

        controller.scan()
        assertEquals(2, gateway.marketWatchCalls)
        val stateCountBeforeStaleResponse = states.size
        staleCallback(ProviderResult.Success(emptyList(), now))
        assertEquals(stateCountBeforeStaleResponse, states.size)
        assertTrue(states.last().loading)

        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        assertFalse(states.last().loading)
        assertNotNull(states.last().error)
    }

    @Test
    fun repeatedScanWhileLoadingDoesNotStartAnotherMarketWatchRequest() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        controller.scan()

        assertEquals(1, gateway.marketWatchCalls)
        assertNull(states.last().error)
    }


    @Test
    fun fewerThanOneHundredTwentyOneValidCandlesAreSkippedWithoutFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id -> ProviderResult.Success(candles(id).take(120), now) }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
    }

    @Test
    fun exactlyOneHundredTwentyOneCompletedDailyCandlesReachClientFlowStage() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id -> ProviderResult.Success(candles(id).take(121), now) }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(1, gateway.flowRequests.size)
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun incompleteCurrentDayCandleDoesNotCountTowardMinimumHistory() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val incomplete = candles(id).last().copy(
                openTime = now,
                closeTime = now.plusSeconds(86_400L)
            )
            ProviderResult.Success(candles(id).take(120) + incomplete, now)
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun candleHistoryWithForeignInstrumentIsRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(history.dropLast(1) + history.last().copy(
                instrumentId = InstrumentId("OTHER")
            ), now)
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun duplicateDailyCandleTimesAreRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(
                history.dropLast(1) + history.last().copy(
                    openTime = history[68].openTime,
                    closeTime = history[68].closeTime
                ),
                now
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun overlappingDailyCandlePeriodsAreRejectedBeforeClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = { id ->
            val history = candles(id)
            ProviderResult.Success(
                history.dropLast(1) + history.last().copy(
                    openTime = history[68].closeTime.minusSeconds(3_600L)
                ),
                now
            )
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertTrue(states.last().candidates.isEmpty())
        assertFalse(states.last().loading)
    }

    @Test
    fun failedCandleRequestSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway()
        gateway.candleOverride = {
            ProviderResult.Failure(ProviderFailure(ProviderFailureKind.NETWORK, "history offline", now, retryable = true))
        }
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(gateway.flowRequests.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun unusableZeroClientFlowIsSkippedInsteadOfScored() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow().copy(
            naturalBuyVolume = BigDecimal.ZERO, naturalSellVolume = BigDecimal.ZERO,
            naturalBuyCount = 0, naturalSellCount = 0
        )), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun emptyClientFlowHistorySkipsSymbolInsteadOfScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(emptyList(), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertEquals(0, states.last().evaluatedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun latestEligibleClientFlowDayPassesActualNaturalTradeValuesIntoHunter() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(
            validFlow(LocalDate.parse("2026-12-22")).copy(
                naturalBuyValue = BigDecimal("900000"),
                naturalSellValue = BigDecimal("100000")
            ),
            validFlow(LocalDate.parse("2026-12-24")).copy(
                naturalBuyValue = BigDecimal("9000000"),
                naturalSellValue = BigDecimal.ZERO
            ),
            validFlow(LocalDate.parse("2026-12-23")).copy(
                naturalBuyValue = BigDecimal("400000"),
                naturalSellValue = BigDecimal("150000")
            )
        ), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())

        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(
            listOf(quote(1, 60_000_000_000L)), now
        ))

        val candidate = states.last().candidates.single()
        assertEquals(250_000.0, candidate.netIndividualMoneyRial, 0.0001)
        assertEquals(1, states.last().evaluatedCount)
        assertEquals(0, states.last().skippedCount)
    }

    @Test
    fun clientFlowVolumeOverflowSkipsSymbolInsteadOfScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow().copy(
            naturalBuyVolume = BigDecimal("9223372036854775808")
        )), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertEquals(0, states.last().evaluatedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun clientFlowParticipantCountOverflowSkipsSymbolInsteadOfScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow().copy(
            naturalBuyCount = Int.MAX_VALUE.toLong() + 1L
        )), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertEquals(0, states.last().evaluatedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun failedClientFlowRequestSkipsSymbolInsteadOfScoring() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Failure(
            ProviderFailure(ProviderFailureKind.NETWORK, "flow offline", now, retryable = true)
        )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
        assertEquals(0, states.last().evaluatedCount)
        assertFalse(states.last().loading)
    }

    @Test
    fun staleClientFlowHistoryIsRejected() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow(LocalDate.parse("2026-12-01"))), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun futureClientFlowHistoryIsRejected() {
        val gateway = FakeHunterGateway()
        gateway.flowOverride = ProviderResult.Success(listOf(validFlow(LocalDate.parse("2026-12-24"))), now)
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertTrue(states.last().candidates.isEmpty())
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun lateCandleResponseAfterInvalidateCannotStartClientFlowRequest() {
        val gateway = FakeHunterGateway()
        gateway.deferCandles = true
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        val stateCount = states.size

        controller.invalidate()
        assertEquals(stateCount + 1, states.size)
        assertFalse(states.last().loading)

        gateway.pendingCandleCallbacks.single()(ProviderResult.Success(candles(InstrumentId("INS1")), now))

        assertEquals(stateCount + 1, states.size)
        assertTrue(gateway.flowRequests.isEmpty())
    }


    @Test
    fun disposePreventsLateMarketWatchResponseAndFutureScans() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val stateCount = states.size

        controller.dispose()
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        controller.scan()

        assertEquals(stateCount, states.size)
        assertEquals(1, gateway.marketWatchCalls)
    }

    @Test
    fun disposePreventsLateClientFlowResponseFromPublishing() {
        val gateway = FakeHunterGateway()
        gateway.deferFlow = true
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, gateway.flowRequests.size)
        val stateCount = states.size

        controller.dispose()
        gateway.pendingFlowCallbacks.single()(ProviderResult.Success(listOf(validFlow()), now))

        assertEquals(stateCount, states.size)
    }

    @Test
    fun marketWatchTimeoutEndsLoadingAndIgnoresLateResponse() {
        val gateway = FakeHunterGateway()
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        scheduler.runNext()
        assertFalse(states.last().loading)
        assertEquals("مهلت دریافت اطلاعات بازار به پایان رسید", states.last().error)
        val stateCount = states.size
        gateway.marketWatchCallback!!(ProviderResult.Success(emptyList(), now))
        assertEquals(stateCount, states.size)
    }

    @Test
    fun candleTimeoutSkipsSymbolAndContinuesShortlist() {
        val gateway = FakeHunterGateway().apply { deferCandles = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(
            listOf(quote(1, 120_000_000_000L), quote(2, 60_000_000_000L)), now
        ))
        assertEquals(1, gateway.candleRequests.size)
        scheduler.runNext()
        assertEquals(2, gateway.candleRequests.size)
        assertEquals(0, gateway.flowRequests.size)
        assertTrue(states.last().loading)
        gateway.pendingCandleCallbacks.last()(ProviderResult.Success(candles(InstrumentId("INS2")), now))
        gateway.pendingCandleCallbacks.first()(ProviderResult.Success(candles(InstrumentId("INS1")), now))
        assertFalse(states.last().loading)
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun clientFlowTimeoutSkipsSymbolAndFinishesScan() {
        val gateway = FakeHunterGateway().apply { deferFlow = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        scheduler.runNext()
        assertFalse(states.last().loading)
        assertEquals(1, states.last().skippedCount)
        gateway.pendingFlowCallbacks.single()(ProviderResult.Success(listOf(validFlow()), now))
        assertEquals(1, states.last().skippedCount)
    }

    @Test
    fun marketWatchCallbackAndTimeoutRaceCompletesRequestOnlyOnce() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val scheduler = FakeTimeoutScheduler()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        val callback = gateway.marketWatchCallback!!
        val start = CountDownLatch(1)
        val callbackThread = Thread {
            start.await()
            callback(ProviderResult.Success(emptyList(), now))
        }
        val timeoutThread = Thread {
            start.await()
            scheduler.runNext()
        }

        callbackThread.start()
        timeoutThread.start()
        start.countDown()
        callbackThread.join()
        timeoutThread.join()

        assertEquals(2, states.size)
        assertFalse(states.last().loading)
        assertTrue(
            states.last().error == "مهلت دریافت اطلاعات بازار به پایان رسید" ||
                states.last().error == "نماد دارای معامله و ارزش معاملات معتبر پیدا نشد"
        )
        assertTrue(gateway.candleRequests.isEmpty())
    }

    @Test
    fun repeatedMarketWatchCallbackCannotRestartOrOverwriteCompletedScan() {
        val gateway = FakeHunterGateway()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        val callback = gateway.marketWatchCallback!!
        callback(ProviderResult.Success(emptyList(), now))
        val completed = states.last()

        callback(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(completed, states.last())
        assertTrue(gateway.candleRequests.isEmpty())
        assertEquals(1, gateway.marketWatchCalls)
    }

    @Test
    fun intradayIntervalsAreRequestedOnceAndReportedIndependently() {
        val gateway = FakeHunterGateway()
        val instrument = InstrumentId("INS1")
        gateway.intradayOverride = ProviderResult.Success(
            mapOf(
                CandleInterval.FIVE_MINUTES to intradayCandles(
                    instrument, CandleInterval.FIVE_MINUTES, listOf("2026-12-23"), 20
                ),
                CandleInterval.ONE_HOUR to intradayCandles(
                    instrument, CandleInterval.ONE_HOUR, listOf("2026-12-22", "2026-12-23"), 4
                ),
                CandleInterval.THREE_HOURS to intradayCandles(
                    instrument, CandleInterval.THREE_HOURS,
                    listOf("2026-12-21", "2026-12-22", "2026-12-23"), 2
                )
            ),
            now
        )
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, FakeTimeoutScheduler())
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))

        assertEquals(listOf(instrument), gateway.intradayRequests)
        val summary = states.last().intradayByInstrument.getValue("INS1")
        assertTrue(summary.getValue(CandleInterval.FIVE_MINUTES).sufficientHistory)
        assertTrue(summary.getValue(CandleInterval.ONE_HOUR).sufficientHistory)
        assertTrue(summary.getValue(CandleInterval.THREE_HOURS).sufficientHistory)
        assertNotNull(summary.getValue(CandleInterval.FIVE_MINUTES).rsi14)
        assertNull(summary.getValue(CandleInterval.ONE_HOUR).rsi14)
        assertNull(summary.getValue(CandleInterval.THREE_HOURS).ema20)
        assertEquals(1, states.last().candidates.size)
        assertFalse(states.last().loading)
    }

    @Test
    fun intradayTimeoutKeepsDailyCandidateAndMarksEachResolutionUnavailable() {
        val gateway = FakeHunterGateway().apply { deferIntraday = true }
        val scheduler = FakeTimeoutScheduler()
        val states = mutableListOf<HunterScanUiState>()
        val controller = HunterScanController(gateway, states::add, scheduler)
        controller.scan()
        gateway.marketWatchCallback!!(ProviderResult.Success(listOf(quote(1, 60_000_000_000L)), now))
        assertEquals(1, gateway.intradayRequests.size)

        scheduler.runNext()

        assertFalse(states.last().loading)
        assertEquals(1, states.last().candidates.size)
        val summaries = states.last().intradayByInstrument.getValue("INS1")
        assertTrue(summaries.values.all { !it.sufficientHistory })
        assertTrue(summaries.values.all { it.message?.contains("مهلت") == true })
        gateway.pendingIntradayCallbacks.single()(ProviderResult.Success(emptyMap(), now))
        assertEquals(1, states.last().candidates.size)
        assertTrue(states.last().intradayByInstrument.getValue("INS1").values.all { !it.sufficientHistory })
    }

    private fun intradayCandles(
        instrumentId: InstrumentId,
        interval: CandleInterval,
        dates: List<String>,
        barsPerSession: Int
    ): List<MarketCandle> {
        val minutes = when (interval) {
            CandleInterval.FIVE_MINUTES -> 5L
            CandleInterval.ONE_HOUR -> 60L
            CandleInterval.THREE_HOURS -> 180L
            else -> error("Unsupported test interval")
        }
        val zone = java.time.ZoneId.of("Asia/Tehran")
        return dates.flatMap { rawDate ->
            val date = LocalDate.parse(rawDate)
            (0 until barsPerSession).map { index ->
                val open = date.atTime(9, 0).atZone(zone).toInstant().plusSeconds(index * minutes * 60L)
                val close = open.plusSeconds(minutes * 60L)
                val price = BigDecimal.valueOf(100L + index)
                MarketCandle(
                    instrumentId, interval, open, close,
                    price, price.add(BigDecimal.ONE), price.subtract(BigDecimal.ONE),
                    price, 1_000L, "test"
                )
            }
        }
    }

    private class FakeTimeoutScheduler : HunterScanTimeoutScheduler {
        private data class Pending(val task: () -> Unit, var cancelled: Boolean = false)
        private val pending = mutableListOf<Pending>()
        override fun schedule(delayMillis: Long, task: () -> Unit): HunterScanCancellation {
            assertTrue(delayMillis > 0L)
            val entry = Pending(task)
            pending += entry
            return HunterScanCancellation { entry.cancelled = true }
        }
        fun runNext() {
            val entry = pending.firstOrNull { !it.cancelled } ?: error("No active timeout was scheduled")
            entry.cancelled = true
            entry.task()
        }
    }

    private fun validFlow(date: LocalDate = LocalDate.parse("2026-12-23")) = ClientTypeDailyActivity(
        tradingDate = date,
        naturalBuyVolume = BigDecimal("1000"), legalBuyVolume = BigDecimal.ZERO,
        naturalSellVolume = BigDecimal("500"), legalSellVolume = BigDecimal.ZERO,
        naturalBuyValue = BigDecimal("100000"), legalBuyValue = BigDecimal.ZERO,
        naturalSellValue = BigDecimal("50000"), legalSellValue = BigDecimal.ZERO,
        naturalBuyCount = 10, legalBuyCount = 0, naturalSellCount = 10, legalSellCount = 0
    )

    private fun quote(number: Int, value: Long, volume: Long = 1_000L) = MarketWatchQuote(
        instrumentId = InstrumentId("INS$number"),
        symbol = "SYM$number",
        fullName = "Symbol $number",
        marketFlow = null,
        lastTradePrice = null,
        closingPrice = null,
        previousClose = null,
        firstPrice = null,
        minimumPrice = null,
        maximumPrice = null,
        tradedVolume = BigDecimal.valueOf(volume),
        tradedValueRial = BigDecimal.valueOf(value),
        tradeCount = null,
        baseVolume = null,
        eventDate = 20261223,
        eventTime = 123045,
        receivedAt = now
    )

    private inner class FakeHunterGateway : HunterScanGateway {
        var marketWatchCalls = 0
        var marketWatchCallback: ((ProviderResult<List<MarketWatchQuote>>) -> Unit)? = null
        val candleRequests = mutableListOf<InstrumentId>()
        val flowRequests = mutableListOf<InstrumentId>()
        var deferCandles = false
        val pendingCandleCallbacks = mutableListOf<(ProviderResult<List<MarketCandle>>) -> Unit>()
        var deferFlow = false
        val pendingFlowCallbacks = mutableListOf<(ProviderResult<List<ClientTypeDailyActivity>>) -> Unit>()
        var candleOverride: ((InstrumentId) -> ProviderResult<List<MarketCandle>>)? = null
        var flowOverride: ProviderResult<List<ClientTypeDailyActivity>>? = null
        var throwMarketWatch = false
        var throwCandles = false
        var throwFlow = false
        val intradayRequests = mutableListOf<InstrumentId>()
        var intradayOverride: ProviderResult<Map<CandleInterval, List<MarketCandle>>>? = null
        var deferIntraday = false
        val pendingIntradayCallbacks = mutableListOf<(ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit>()

        override fun fetchMarketWatch(
            query: MarketWatchQuery,
            callback: (ProviderResult<List<MarketWatchQuote>>) -> Unit
        ) {
            marketWatchCalls++
            if (throwMarketWatch) throw IllegalStateException("market watch unavailable")
            marketWatchCallback = callback
        }

        override fun fetchDailyCandles(
            instrumentId: InstrumentId,
            from: Instant,
            until: Instant,
            callback: (ProviderResult<List<MarketCandle>>) -> Unit
        ) {
            candleRequests += instrumentId
            if (throwCandles) throw IllegalStateException("candle service unavailable")
            if (deferCandles) {
                pendingCandleCallbacks += callback
            } else {
                callback(candleOverride?.invoke(instrumentId) ?: ProviderResult.Success(candles(instrumentId), now))
            }
        }

        override fun fetchClientTypeHistory(
            instrumentId: InstrumentId,
            fromDate: LocalDate,
            throughDate: LocalDate,
            callback: (ProviderResult<List<ClientTypeDailyActivity>>) -> Unit
        ) {
            flowRequests += instrumentId
            if (throwFlow) throw IllegalStateException("client flow unavailable")
            if (deferFlow) pendingFlowCallbacks += callback
            else callback(flowOverride ?: ProviderResult.Success(listOf(validFlow()), now))
        }

        override fun fetchIntradayIntervals(
            instrumentId: InstrumentId,
            from: Instant,
            until: Instant,
            intervals: Set<CandleInterval>,
            callback: (ProviderResult<Map<CandleInterval, List<MarketCandle>>>) -> Unit
        ) {
            intradayRequests += instrumentId
            if (deferIntraday) pendingIntradayCallbacks += callback
            else callback(intradayOverride ?: ProviderResult.Failure(
                ProviderFailure(ProviderFailureKind.PROVIDER_UNAVAILABLE, "intraday unavailable", now, false)
            ))
        }
    }

    private fun candles(instrumentId: InstrumentId): List<MarketCandle> =
        (0 until 130).map { index ->
            val closeTime = now.minusSeconds((129L - index) * 86_400L)
            MarketCandle(
                instrumentId = instrumentId,
                interval = CandleInterval.ONE_DAY,
                openTime = closeTime.minusSeconds(1),
                closeTime = closeTime,
                open = BigDecimal("100"),
                high = BigDecimal("101"),
                low = BigDecimal("99"),
                close = BigDecimal("100"),
                volume = 1_000L,
                source = "test"
            )
        }
}
