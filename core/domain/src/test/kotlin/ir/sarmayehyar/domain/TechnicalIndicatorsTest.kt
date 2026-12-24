package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TechnicalIndicatorsTest {
    private val id = InstrumentId("12345678901234567")

    private fun candles(count: Int): List<MarketCandle> {
        val start = Instant.parse("2026-01-01T00:00:00Z")
        return (0 until count).map { i ->
            MarketCandle(
                instrumentId = id,
                interval = CandleInterval.ONE_DAY,
                openTime = start.plusSeconds(i * 86_400L),
                closeTime = start.plusSeconds((i + 1) * 86_400L),
                open = BigDecimal("100"),
                high = BigDecimal("102"),
                low = BigDecimal("98"),
                close = BigDecimal("100"),
                volume = 1_000,
                source = "fixture"
            )
        }
    }

    @Test fun emaSeedsWithSmaThenUsesExponentialWeighting() {
        assertEquals(2.0, TechnicalIndicators.ema(listOf(1.0, 2.0, 3.0), 3)!!, 1e-9)
        assertEquals(3.5, TechnicalIndicators.ema(listOf(1.0, 2.0, 3.0, 5.0), 3)!!, 1e-9)
    }

    @Test fun emaRejectsInsufficientAndInvalidInput() {
        assertNull(TechnicalIndicators.ema(listOf(1.0, 2.0), 3))
        assertNull(TechnicalIndicators.ema(listOf(1.0, Double.NaN, 3.0), 2))
        assertNull(TechnicalIndicators.ema(listOf(1.0, 2.0), 0))
    }

    @Test fun rsiHandlesFlatRisingAndFallingSeries() {
        assertEquals(50.0, TechnicalIndicators.rsi(List(15) { 100.0 })!!, 1e-9)
        assertEquals(100.0, TechnicalIndicators.rsi((1..15).map { it.toDouble() })!!, 1e-9)
        assertEquals(0.0, TechnicalIndicators.rsi((15 downTo 1).map { it.toDouble() })!!, 1e-9)
    }

    @Test fun rsiUsesWilderSmoothingAndRejectsInvalidHistory() {
        val values = listOf(44.0, 44.5, 43.7, 44.2, 45.0, 44.8, 45.5, 46.0, 45.6, 46.2, 47.0, 46.5, 47.2, 47.8, 47.5)
        val result = TechnicalIndicators.rsi(values, 14)
        assertNotNull(result)
        kotlin.test.assertTrue(result in 0.0..100.0)
        assertNull(TechnicalIndicators.rsi(List(14) { 10.0 }, 14))
        assertNull(TechnicalIndicators.rsi(listOf(1.0, Double.NaN, 3.0), 2))
    }

    @Test fun onBalanceVolumeTracksDirectionAndIgnoresUnchangedCloses() {
        assertEquals(50.0, TechnicalIndicators.onBalanceVolume(
            listOf(10.0, 11.0, 11.0, 9.0), listOf(10.0, 100.0, 50.0, 50.0)
        )!!, 1e-9)
    }

    @Test fun onBalanceVolumeRejectsMismatchedOrInvalidInputs() {
        assertNull(TechnicalIndicators.onBalanceVolume(listOf(10.0), listOf(1.0)))
        assertNull(TechnicalIndicators.onBalanceVolume(listOf(10.0, 11.0), listOf(1.0)))
        assertNull(TechnicalIndicators.onBalanceVolume(listOf(10.0, 11.0), listOf(1.0, Double.NaN)))
    }

    @Test fun vwapUsesTypicalPriceWeightedByVolume() {
        val sample = candles(2).mapIndexed { index, candle ->
            if (index == 0) candle.copy(
                high = BigDecimal("12"), low = BigDecimal("6"), open = BigDecimal("9"), close = BigDecimal("9"), volume = 100
            ) else candle.copy(
                high = BigDecimal("24"), low = BigDecimal("18"), open = BigDecimal("21"), close = BigDecimal("21"), volume = 300
            )
        }
        assertEquals(18.0, TechnicalIndicators.vwap(sample, 2)!!, 1e-9)
    }

    @Test fun vwapRejectsZeroVolumeMixedSymbolsAndInsufficientHistory() {
        assertNull(TechnicalIndicators.vwap(candles(2).map { it.copy(volume = 0) }, 2))
        val mixed = candles(2).mapIndexed { index, candle ->
            if (index == 1) candle.copy(instrumentId = InstrumentId("98765432109876543")) else candle
        }
        assertNull(TechnicalIndicators.vwap(mixed, 2))
        assertNull(TechnicalIndicators.vwap(candles(1), 2))
    }

    @Test fun macdReturnsLineSignalAndHistogram() {
        val result = TechnicalIndicators.macd((1..40).map { it.toDouble() })
        assertNotNull(result)
        kotlin.test.assertTrue(result.line > 0.0)
        kotlin.test.assertTrue(result.signal > 0.0)
        assertEquals(result.line - result.signal, result.histogram, 1e-9)
    }

    @Test fun macdRejectsInsufficientAndInvalidHistory() {
        assertNull(TechnicalIndicators.macd((1..33).map { it.toDouble() }))
        assertNull(TechnicalIndicators.macd((1..40).map { if (it == 30) Double.POSITIVE_INFINITY else it.toDouble() }))
        assertNull(TechnicalIndicators.macd((1..40).map { it.toDouble() }, fastPeriod = 26, slowPeriod = 12))
    }

    @Test fun bollingerBandsCollapseForConstantPrices() {
        val result = TechnicalIndicators.bollingerBands(List(20) { 50.0 })
        assertNotNull(result)
        assertEquals(50.0, result.middle, 1e-9)
        assertEquals(50.0, result.upper, 1e-9)
        assertEquals(50.0, result.lower, 1e-9)
    }

    @Test fun bollingerBandsAreSymmetricAroundPopulationMean() {
        val result = TechnicalIndicators.bollingerBands((1..20).map { it.toDouble() })
        assertNotNull(result)
        assertEquals(result.middle - result.lower, result.upper - result.middle, 1e-9)
    }

    @Test fun bollingerBandsRejectInvalidParametersAndInsufficientHistory() {
        assertNull(TechnicalIndicators.bollingerBands(List(19) { 10.0 }))
        assertNull(TechnicalIndicators.bollingerBands(List(20) { 10.0 }, standardDeviations = -1.0))
        assertNull(TechnicalIndicators.bollingerBands(List(20) { 10.0 }, standardDeviations = Double.NaN))
    }

    @Test fun atrUsesWilderSmoothingForConstantRange() {
        val result = TechnicalIndicators.averageTrueRange(candles(15), 14)
        assertNotNull(result)
        assertEquals(4.0, result, 1e-9)
    }

    @Test fun atrRequiresPeriodPlusOneCandles() {
        assertNull(TechnicalIndicators.averageTrueRange(candles(14), 14))
    }

    @Test fun atrRejectsMixedInstrumentsAndOverlappingCandles() {
        val base = candles(16)
        val mixed = base.dropLast(1) + base.last().copy(instrumentId = InstrumentId("98765432109876543"))
        assertNull(TechnicalIndicators.averageTrueRange(mixed, 14))
        val overlap = base.dropLast(1) + base.last().copy(openTime = base[3].closeTime.minusSeconds(1))
        assertNull(TechnicalIndicators.averageTrueRange(overlap, 14))
    }
}
