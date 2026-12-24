package ir.sarmayehyar.domain

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith

class AccuracySignalEvaluatorTest {
    private val created = OffsetDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.ofHoursMinutes(3, 30))

    private fun signal(
        takeProfit: Double? = 110.0,
        stopLoss: Double? = 90.0,
        maxSessions: Int? = 5,
        unit: SignalPriceUnit = SignalPriceUnit.IRT,
    ) = AccuracySignal(
        id = "s-1",
        createdAt = created,
        symbol = "TEST",
        strategy = SignalStrategy.HUNT,
        source = SignalSource.SCANNER,
        entryPrice = 100.0,
        priceUnit = unit,
        takeProfit = takeProfit,
        stopLoss = stopLoss,
        maxHoldingSessions = maxSessions,
    )

    private fun candle(
        day: Int = 2,
        high: Double = 105.0,
        low: Double = 95.0,
        close: Double = 102.0,
        unit: SignalPriceUnit = SignalPriceUnit.IRT,
        symbol: String = "TEST",
    ) = DailyOhlc(symbol, LocalDate.of(2026, 12, day), 100.0, high, low, close, unit)

    @Test fun missingPricesRemainPending() {
        val result = AccuracySignalEvaluator.evaluate(signal(), emptyList())
        assertEquals(SignalOutcome.PENDING, result.outcome)
        assertEquals(0, result.sessionsChecked)
        assertNull(result.returnPct)
    }

    @Test fun takeProfitIsWin() {
        assertEquals(SignalOutcome.WIN, AccuracySignalEvaluator.evaluate(signal(), listOf(candle(high = 111.0))).outcome)
    }

    @Test fun stopLossIsLoss() {
        assertEquals(SignalOutcome.LOSS, AccuracySignalEvaluator.evaluate(signal(), listOf(candle(low = 89.0))).outcome)
    }

    @Test fun bothLevelsInOneDailyCandleAreAmbiguous() {
        assertEquals(
            SignalOutcome.AMBIGUOUS,
            AccuracySignalEvaluator.evaluate(signal(), listOf(candle(high = 112.0, low = 88.0))).outcome,
        )
    }

    @Test fun currencyMismatchIsIgnored() {
        val result = AccuracySignalEvaluator.evaluate(signal(), listOf(candle(unit = SignalPriceUnit.IRR)))
        assertEquals(SignalOutcome.PENDING, result.outcome)
    }

    @Test fun preSignalPricesAreIgnored() {
        val result = AccuracySignalEvaluator.evaluate(signal(), listOf(candle(day = 1, high = 120.0)))
        assertEquals(SignalOutcome.PENDING, result.outcome)
    }

    @Test fun expiryIsNotCountedAsLoss() {
        val candles = (2..6).map { candle(day = it) }
        assertEquals(SignalOutcome.EXPIRED, AccuracySignalEvaluator.evaluate(signal(), candles).outcome)
    }

    @Test fun summaryWinRateUsesOnlyDecidedTrades() {
        val results = listOf(
            AccuracySignalEvaluator.evaluate(signal(), listOf(candle(high = 111.0))),
            AccuracySignalEvaluator.evaluate(signal().copy(id = "s-2"), listOf(candle(low = 89.0))),
            AccuracySignalEvaluator.evaluate(signal().copy(id = "s-3"), emptyList()),
        )
        val summary = AccuracySignalEvaluator.summarize(results)
        assertEquals(50.0, summary.winRatePct)
        assertEquals(1, summary.pending)
        assertEquals(3, summary.signals)
    }

    @Test fun duplicateSignalIdsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            AccuracySignalEvaluator.evaluateAll(listOf(signal(), signal()), emptyList())
        }
    }

    @Test fun duplicateDailyCandlesAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            AccuracySignalEvaluator.evaluate(signal(), listOf(candle(), candle()))
        }
    }
}
