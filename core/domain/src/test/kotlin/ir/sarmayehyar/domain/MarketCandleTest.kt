package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MarketCandleTest {
    private val start = Instant.parse("2026-12-22T09:00:00Z")

    private fun candle(
        open: String = "100",
        high: String = "112",
        low: String = "98",
        close: String = "108",
        volume: Long = 250_000
    ) = MarketCandle(
        instrumentId = InstrumentId("IRO1TEST0001"),
        interval = CandleInterval.ONE_DAY,
        openTime = start,
        closeTime = start.plusSeconds(86_400),
        open = BigDecimal(open),
        high = BigDecimal(high),
        low = BigDecimal(low),
        close = BigDecimal(close),
        volume = volume,
        source = "fixture"
    )

    @Test
    fun `accepts valid OHLCV bar`() {
        assertEquals(250_000L, candle().volume)
    }

    @Test
    fun `rejects inverted high and low`() {
        assertFailsWith<IllegalArgumentException> {
            candle(high = "97", low = "98")
        }
    }

    @Test
    fun `rejects close outside candle range`() {
        assertFailsWith<IllegalArgumentException> {
            candle(close = "113")
        }
    }

    @Test
    fun `rejects negative volume`() {
        assertFailsWith<IllegalArgumentException> {
            candle(volume = -1)
        }
    }

    @Test
    fun `rejects empty time interval`() {
        assertFailsWith<IllegalArgumentException> {
            MarketCandle(
                instrumentId = InstrumentId("IRO1TEST0001"),
                interval = CandleInterval.ONE_DAY,
                openTime = start,
                closeTime = start,
                open = BigDecimal("100"),
                high = BigDecimal("110"),
                low = BigDecimal("90"),
                close = BigDecimal("105"),
                volume = 10,
                source = "fixture"
            )
        }
    }
}
