package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockHunterScoringTest {
    private val id = InstrumentId("12345678901234567")

    private fun input(
        mode: HunterMode = HunterMode.BELOW_PEAK_ZONE,
        turnover: Double = 60_000_000_000.0,
        buyVolume: Long = 2_000,
        sellVolume: Long = 1_000
    ): HunterInput {
        val start = Instant.parse("2026-01-01T00:00:00Z")
        val candles = (0 until 130).map { index ->
            val last = index == 129
            val close = if (last) 95.0 else 98.0
            val high = if (last) 96.0 else 100.0
            MarketCandle(
                instrumentId = id,
                interval = CandleInterval.ONE_DAY,
                openTime = start.plusSeconds(index * 86_400L),
                closeTime = start.plusSeconds((index + 1) * 86_400L),
                open = BigDecimal.valueOf(close - 1.0),
                high = BigDecimal.valueOf(high),
                low = BigDecimal.valueOf(close - 2.0),
                close = BigDecimal.valueOf(close),
                volume = if (last) 2_000 else 1_000,
                source = "TSETMC"
            )
        }
        return HunterInput(
            instrumentId = id,
            symbol = "فولاد",
            candles = candles,
            flow = HunterFlow(
                buyVolume, sellVolume, 10, 10,
                individualBuyValueRial = BigDecimal("200000"),
                individualSellValueRial = BigDecimal("100000")
            ),
            turnoverRial = turnover,
            averageDailyTurnoverRial20 = 50_000_000_000.0,
            marketAverageOneMonthReturnPercent = 1.0,
            horizon = HunterHorizon.SWING,
            risk = HunterRisk.HIGH,
            mode = mode
        )
    }

    private fun withClosingPrices(base: HunterInput, priceAt: (Int) -> Double): HunterInput =
        base.copy(candles = base.candles.mapIndexed { index, candle ->
            val close = priceAt(index)
            candle.copy(
                open = BigDecimal.valueOf(close - 1.0),
                high = BigDecimal.valueOf(close + 2.0),
                low = BigDecimal.valueOf(close - 2.0),
                close = BigDecimal.valueOf(close)
            )
        })

    @Test
    fun liveMarketPriceOverridesLastCompletedCandleForCurrentSignalsAndReturns() {
        val base = input(mode = HunterMode.ALL)
        val live = StockHunterScoring.evaluate(base.copy(currentMarketPrice = 110.0))
        val historical = StockHunterScoring.evaluate(base)
        assertNotNull(live)
        assertNotNull(historical)
        assertEquals(110.0, live.lastPrice, 0.0001)
        assertEquals(95.0, historical.lastPrice, 0.0001)
        assertTrue(live.gapToPeakPercent < historical.gapToPeakPercent)
    }

    @Test
    fun rejectsInvalidLiveMarketPriceInsteadOfSilentlyFallingBack() {
        assertNull(StockHunterScoring.evaluate(input().copy(currentMarketPrice = Double.NaN)))
        assertNull(StockHunterScoring.evaluate(input().copy(currentMarketPrice = 0.0)))
    }

    @Test
    fun derivesTurnoverScoreFromExactlyTwentyPreviousSessions() {
        val base = input().copy(averageDailyTurnoverRial20 = null)
        val candles = base.candles.mapIndexed { index, candle ->
            if (index >= base.candles.size - 20) candle.copy(
                tradedValueRial = BigDecimal("40000000000")
            ) else candle
        }
        val result = StockHunterScoring.evaluate(base.copy(candles = candles))
        assertNotNull(result)
        assertEquals(62.5, result.breakdown.turnover, 0.0001)
    }

    @Test
    fun missingOneOfTwentyHistoricalTurnoverValuesKeepsTurnoverScoreNeutral() {
        val base = input().copy(averageDailyTurnoverRial20 = null)
        val candles = base.candles.mapIndexed { index, candle ->
            if (index >= base.candles.size - 20 && index != base.candles.size - 7) {
                candle.copy(tradedValueRial = BigDecimal("40000000000"))
            } else candle
        }
        val result = StockHunterScoring.evaluate(base.copy(candles = candles))
        assertNotNull(result)
        assertEquals(50.0, result.breakdown.turnover, 0.0001)
    }

    @Test
    fun scoresAccuracyComponentsWithExpectedWeights() {
        val result = StockHunterScoring.evaluate(input())
        assertNotNull(result)
        assertTrue(result.score in 0..100)
        assertEquals(2.0, result.buyerPower!!, 0.0001)
        assertTrue(result.gapToPeakPercent in 0.0..7.0)
        assertEquals(50.0, result.breakdown.fundamentalNeutral)
        assertTrue(result.breakdown.flow > 50.0)
        assertTrue(result.breakdown.volume > 50.0)
    }

    @Test
    fun latestReportedTradePriceOverridesClosingPriceForLiveMetrics() {
        val base = input()
        val lastCandle = base.candles.last().copy(lastTradePrice = BigDecimal("96"))
        val result = StockHunterScoring.evaluate(
            base.copy(candles = base.candles.dropLast(1) + lastCandle)
        )
        assertNotNull(result)
        assertEquals(96.0, result.lastPrice, 0.0001)
        assertEquals(4.0, result.gapToPeakPercent, 0.0001)
        assertEquals((96.0 / 98.0 - 1.0) * 100.0, result.returnOneWeekPercent!!, 0.0001)
    }

    @Test
    fun latestReportedTradePriceCanConfirmBreakoutWithoutChangingHistoricalClose() {
        val base = input(mode = HunterMode.ALL)
        val lastCandle = base.candles.last().copy(
            high = BigDecimal("102"),
            lastTradePrice = BigDecimal("102")
        )
        val result = StockHunterScoring.evaluate(
            base.copy(candles = base.candles.dropLast(1) + lastCandle)
        )
        assertNotNull(result)
        assertEquals(95.0, base.candles.last().close.toDouble(), 0.0001)
        assertEquals(102.0, result.lastPrice, 0.0001)
        assertTrue(result.breakoutConfirmed)
        assertTrue(result.validSignal)
    }

    @Test
    fun reportedTradePriceOutsideDailyRangeIsRejected() {
        val base = input()
        val lastCandle = base.candles.last().copy(lastTradePrice = BigDecimal("97"))
        assertNull(StockHunterScoring.evaluate(
            base.copy(candles = base.candles.dropLast(1) + lastCandle)
        ))
    }

    @Test
    fun nonPositiveReportedTradePriceFallsBackToClosingPrice() {
        val base = input()
        val lastCandle = base.candles.last().copy(lastTradePrice = BigDecimal.ZERO)
        val result = StockHunterScoring.evaluate(
            base.copy(candles = base.candles.dropLast(1) + lastCandle)
        )
        assertNotNull(result)
        assertEquals(95.0, result.lastPrice, 0.0001)
    }

    @Test
    fun flatDailyPricesProduceNeutralRsi() {
        val result = StockHunterScoring.evaluate(withClosingPrices(input()) { 98.0 })
        assertNotNull(result)
        assertEquals(50.0, result.rsi14, 0.0001)
    }

    @Test
    fun steadilyRisingDailyPricesProduceMaximumRsi() {
        val result = StockHunterScoring.evaluate(withClosingPrices(input()) { 90.0 + it * 0.05 })
        assertNotNull(result)
        assertEquals(100.0, result.rsi14, 0.0001)
    }

    @Test
    fun steadilyFallingDailyPricesProduceMinimumRsi() {
        val result = StockHunterScoring.evaluate(withClosingPrices(input()) { 110.0 - it * 0.1 })
        assertNotNull(result)
        assertEquals(0.0, result.rsi14, 0.0001)
    }

    @Test
    fun missingMarketBenchmarkKeepsRelativeStrengthNeutral() {
        val result = StockHunterScoring.evaluate(input().copy(marketAverageOneMonthReturnPercent = null))
        assertNotNull(result)
        assertEquals(50.0, result.breakdown.relativeStrength, 0.0001)
    }

    @Test
    fun belowPeakModeRejectsCandidateOutsideZone() {
        val candles = input().candles.dropLast(1) + input().candles.last().copy(
            high = BigDecimal("103"),
            close = BigDecimal("102")
        )
        val changed = input().copy(candles = candles)
        assertNull(StockHunterScoring.evaluate(changed))
    }

    @Test
    fun insufficientHistoryIsRejected() {
        assertNull(StockHunterScoring.evaluate(input().copy(candles = input().candles.take(40))))
    }

    @Test
    fun oneHundredTwentySessionsAreRejectedBecauseSixMonthReturnCannotBeCalculated() {
        assertNull(StockHunterScoring.evaluate(input().copy(candles = input().candles.take(120))))
    }

    @Test
    fun zeroVolumePlaceholderCandlesDoNotCountTowardReturnHistory() {
        val base = input()
        val candles = base.candles.mapIndexed { index, candle ->
            if (index >= 120) candle.copy(volume = 0L) else candle
        }

        assertNull(StockHunterScoring.evaluate(base.copy(candles = candles)))
    }

    @Test
    fun exactlyOneHundredTwentyOneSessionsProduceSixMonthReturn() {
        val result = StockHunterScoring.evaluate(input().copy(candles = input().candles.take(121)))
        assertNotNull(result)
        assertNotNull(result.returnSixMonthsPercent)
    }


    @Test
    fun rejectsOverlappingCandlePeriodsEvenWhenCloseTimesAreUnique() {
        val base = input()
        val candles = base.candles.dropLast(1) + base.candles.last().copy(
            openTime = base.candles[68].closeTime.minusSeconds(1L)
        )
        assertNull(StockHunterScoring.evaluate(base.copy(candles = candles)))
    }

    @Test
    fun rejectsClientFlowWhenBothVolumesAreZero() {
        assertNull(StockHunterScoring.evaluate(input().copy(
            flow = HunterFlow(0, 0, 0, 0)
        )))
    }

    @Test
    fun rejectsClientFlowWhenVolumeAndParticipantCountsDisagree() {
        assertNull(StockHunterScoring.evaluate(input().copy(
            flow = HunterFlow(2_000, 1_000, 0, 10)
        )))
        assertNull(StockHunterScoring.evaluate(input().copy(
            flow = HunterFlow(2_000, 1_000, 10, 0)
        )))
    }

    @Test
    fun acceptsConsistentOneSidedClientFlowWithoutInventingBuyerPower() {
        val result = StockHunterScoring.evaluate(input().copy(
            flow = HunterFlow(
                2_000, 0, 10, 0,
                individualBuyValueRial = BigDecimal("200000"),
                individualSellValueRial = BigDecimal.ZERO
            )
        ))
        assertNotNull(result)
        assertEquals(null, result.buyerPower)
        assertTrue(result.breakdown.flow > 50.0)
    }

    @Test
    fun netIndividualMoneyAndFlowScoreUseActualNaturalTradeValues() {
        val result = StockHunterScoring.evaluate(input().copy(
            flow = HunterFlow(
                individualBuyVolume = 2_000,
                individualSellVolume = 1_000,
                individualBuyCount = 10,
                individualSellCount = 10,
                individualBuyValueRial = BigDecimal("100000"),
                individualSellValueRial = BigDecimal("300000")
            )
        ))
        assertNotNull(result)
        assertEquals(-200_000.0, result.netIndividualMoneyRial, 0.0001)
        assertEquals(2.0, result.buyerPower!!, 0.0001)
        assertTrue(result.breakdown.flow < 50.0)
    }

    @Test
    fun exitAndShareholderPercentageAreNotInputsToHunterScore() {
        val fields = HunterInput::class.java.declaredFields.map { it.name }
        assertTrue(fields.none { it.contains("exit", ignoreCase = true) })
        assertTrue(fields.none { it.contains("shareholder", ignoreCase = true) })
        assertTrue(fields.none { it.contains("ownership", ignoreCase = true) })
    }
    @Test
    fun weightedScoreUsesAccuracyRoundingRatherThanTruncation() {
        val breakdown = HunterScoreBreakdown(
            flow = 50.9,
            volume = 50.9,
            relativeStrength = 50.9,
            breakout = 50.9,
            rsiMacd = 50.9,
            ichimoku = 50.9,
            turnover = 50.9,
            fundamentalNeutral = 50.9
        )
        assertEquals(51, breakdown.weightedTotal())
    }

    @Test
    fun rejectsNonFiniteTurnoverAndBenchmarkInputs() {
        assertNull(StockHunterScoring.evaluate(input().copy(turnoverRial = Double.NaN)))
        assertNull(StockHunterScoring.evaluate(input().copy(turnoverRial = Double.POSITIVE_INFINITY)))
        assertNull(StockHunterScoring.evaluate(input().copy(
            marketAverageOneMonthReturnPercent = Double.NaN
        )))
    }

    @Test
    fun marketCandleRejectsHighBelowCloseAtConstruction() {
        val template = input().candles.last()
        assertFailsWith<IllegalArgumentException> {
            template.copy(high = BigDecimal("94"))
        }
    }

    @Test
    fun rejectsPricesThatOverflowDoubleDuringScoring() {
        val malformed = input().candles.dropLast(1) + input().candles.last().copy(
            open = BigDecimal("1E10000"),
            high = BigDecimal("1E10000"),
            low = BigDecimal("1"),
            close = BigDecimal("1E10000")
        )
        assertNull(StockHunterScoring.evaluate(input().copy(candles = malformed)))
    }

    @Test
    fun rejectsDerivedMetricsThatOverflowDouble() {
        val base = input(mode = HunterMode.ALL)
        val extreme = base.candles.dropLast(1) + base.candles.last().copy(
            open = BigDecimal("1E308"),
            high = BigDecimal("1E308"),
            low = BigDecimal("1E308"),
            close = BigDecimal("1E308")
        )
        assertNull(StockHunterScoring.evaluate(base.copy(candles = extreme)))
        assertNull(StockHunterScoring.evaluate(
            input().copy(averageDailyTurnoverRial20 = Double.MIN_VALUE)
        ))
    }

    @Test
    fun rejectsNonFiniteRawScoreExpressionsBeforeClamping() {
        val extremeBenchmark = input().copy(
            marketAverageOneMonthReturnPercent = Double.MAX_VALUE
        )
        assertNull(StockHunterScoring.evaluate(extremeBenchmark))
    }

    @Test
    fun multipleCorporateActionsDoNotDistortReturnsAcrossLookbackWindows() {
        val template = input().candles.first()
        val candles = (0 until 130).map { index ->
            val price = when {
                index < 40 -> 98.0
                index < 80 -> 50.0
                else -> 25.0
            }
            template.copy(
                openTime = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(index * 86_400L),
                closeTime = Instant.parse("2026-01-01T00:00:00Z").plusSeconds((index + 1) * 86_400L),
                open = BigDecimal.valueOf(price),
                high = BigDecimal.valueOf(price + 1.0),
                low = BigDecimal.valueOf(price - 1.0),
                close = BigDecimal.valueOf(price),
                previousClose = BigDecimal.valueOf(price),
                volume = if (index == 129) 2_000 else 1_000
            )
        }

        val result = StockHunterScoring.evaluate(input().copy(candles = candles))

        assertNotNull(result)
        assertEquals(0.0, result.returnOneMonthPercent!!, 0.0001)
        assertEquals(0.0, result.returnThreeMonthsPercent!!, 0.0001)
        assertEquals(0.0, result.returnSixMonthsPercent!!, 0.0001)
    }

    @Test
    fun corporateActionAdjustmentDoesNotCreateAnArtificialRsiLoss() {
        val base = withClosingPrices(input()) { 98.0 }
        val rawLast = base.candles.last().copy(
            open = BigDecimal("49"),
            high = BigDecimal("51"),
            low = BigDecimal("48"),
            close = BigDecimal("50"),
            previousClose = BigDecimal("50")
        )

        val result = StockHunterScoring.evaluate(
            base.copy(candles = base.candles.dropLast(1) + rawLast)
        )

        assertNotNull(result)
        assertEquals(50.0, result.rsi14, 0.0001)
        assertEquals(0.0, result.returnOneMonthPercent!!, 0.0001)
    }

    @Test
    fun adjustsHistoricalOhlcAndOneMonthReturnUsingPreviousCloseRatios() {
        val base = input()
        val rawLast = base.candles.last().copy(
            open = BigDecimal("50"),
            high = BigDecimal("51"),
            low = BigDecimal("49"),
            close = BigDecimal("50"),
            previousClose = BigDecimal("50")
        )
        val adjusted = StockHunterScoring.evaluate(base.copy(candles = base.candles.dropLast(1) + rawLast))
        assertNotNull(adjusted)
        assertTrue(adjusted.gapToPeakPercent in 0.0..7.0)
        assertEquals((1.0 - 50.0 / (100.0 * 50.0 / 98.0)) * 100.0, adjusted.gapToPeakPercent, 0.0001)
        // A 50-to-98 corporate-action ratio must not appear as a one-month loss.
        assertEquals(0.0, adjusted.returnOneMonthPercent!!, 0.0001)
    }

}
