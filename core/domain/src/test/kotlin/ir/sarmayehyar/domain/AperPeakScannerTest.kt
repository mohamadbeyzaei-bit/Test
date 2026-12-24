package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull

class AperPeakScannerTest {
    private val id = InstrumentId("12345678901234567")
    private val start = Instant.parse("2025-01-01T00:00:00Z")

    private fun history(count: Int, peakIndex: Int = 30, peakHigh: String = "110"): List<MarketCandle> =
        (0 until count).map { index ->
            val high = if (index == peakIndex) peakHigh else "101"
            val base = if (high.toBigDecimal() < BigDecimal("100")) "50" else "100"
            val low = if (base == "50") "49" else "99"
            MarketCandle(
                instrumentId = id,
                interval = CandleInterval.ONE_DAY,
                openTime = start.plusSeconds(index * 86_400L),
                closeTime = start.plusSeconds((index + 1) * 86_400L),
                open = BigDecimal(base),
                high = BigDecimal(high),
                low = BigDecimal(low),
                close = BigDecimal(base),
                volume = 1_000,
                source = "fixture"
            )
        }

    @Test fun findsConfirmedPeakWithinSevenPercentBelow() {
        val result = AperPeakScanner.evaluate(history(60), currentPrice = 105.0)
        assertNotNull(result)
        assertEquals(110.0, result.peakPrice, 1e-9)
        assertEquals(105.0, result.price, 1e-9)
        assertEquals((1.0 - 105.0 / 110.0) * 100.0, result.gapPercent, 1e-9)
    }

    @Test fun rejectsPriceAbovePeakOrMoreThanSevenPercentBelow() {
        assertNull(AperPeakScanner.evaluate(history(60), currentPrice = 111.0))
        assertNull(AperPeakScanner.evaluate(history(60), currentPrice = 102.0))
    }

    @Test fun requiresTenSessionsOnBothSidesOfPeak() {
        assertNull(AperPeakScanner.evaluate(history(20, peakIndex = 10), currentPrice = 105.0))
        assertNull(AperPeakScanner.evaluate(history(60, peakIndex = 55), currentPrice = 105.0))
    }

    @Test fun appliesTheRequestedOneYearTwoYearAndFullHistoryWindows() {
        val candles = history(620, peakIndex = 200)
        assertNull(AperPeakScanner.evaluate(candles, currentPrice = 105.0, lookback = AperLookback.ONE_YEAR))
        assertNotNull(AperPeakScanner.evaluate(candles, currentPrice = 105.0, lookback = AperLookback.TWO_YEARS))
        assertNotNull(AperPeakScanner.evaluate(candles, currentPrice = 105.0, lookback = AperLookback.FULL_HISTORY))
    }

    @Test fun adjustsHistoricalPeakUsingPreviousCloseRatio() {
        val candles = history(60, peakIndex = 30, peakHigh = "55").mapIndexed { index, candle ->
            if (index >= 40) candle.copy(
                open = BigDecimal("50"),
                high = BigDecimal("51"),
                low = BigDecimal("49"),
                close = BigDecimal("50"),
                previousClose = if (index == 40) BigDecimal("100") else null
            ) else candle.copy(
                open = BigDecimal("50"),
                high = if (index == 30) BigDecimal("55") else BigDecimal("51"),
                low = BigDecimal("49"),
                close = BigDecimal("50")
            )
        }
        val result = AperPeakScanner.evaluate(candles, currentPrice = 103.0)
        assertNotNull(result)
        assertEquals(110.0, result.peakPrice, 1e-9)
    }

    @Test fun rejectsMixedSymbolsAndIntervals() {
        val mixed = history(60).mapIndexed { index, candle ->
            if (index == 59) candle.copy(instrumentId = InstrumentId("98765432109876543")) else candle
        }
        assertNull(AperPeakScanner.evaluate(mixed, currentPrice = 105.0))
        val intraday = history(60).mapIndexed { index, candle ->
            if (index == 59) candle.copy(interval = CandleInterval.ONE_HOUR) else candle
        }
        assertNull(AperPeakScanner.evaluate(intraday, currentPrice = 105.0))
    }
}
