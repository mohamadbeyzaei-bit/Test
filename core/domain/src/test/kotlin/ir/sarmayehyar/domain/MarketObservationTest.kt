package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class MarketObservationTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")

    @Test
    fun `valid zero is distinct from missing data`() {
        val zero = MarketObservation(
            InstrumentId("IRO1TEST0001"),
            "last_price",
            BigDecimal.ZERO,
            "IRR",
            now,
            now,
            "fixture",
            DataQuality.VALID
        )
        assertTrue(zero.usableAt(now, 60))
    }

    @Test
    fun `missing value cannot be represented as zero or valid`() {
        assertFailsWith<IllegalArgumentException> {
            MarketObservation(
                InstrumentId("IRO1TEST0001"),
                "last_price",
                BigDecimal.ZERO,
                "IRR",
                now,
                now,
                "fixture",
                DataQuality.MISSING,
                "Provider omitted the field"
            )
        }
    }

    @Test
    fun `missing observation is explicit and unusable`() {
        val missing = MarketObservation(
            InstrumentId("IRO1TEST0001"),
            "last_price",
            null,
            "IRR",
            null,
            now,
            "fixture",
            DataQuality.MISSING,
            "Provider omitted the field"
        )
        assertFalse(missing.usableAt(now, 60))
    }

    @Test
    fun `stale observation is not usable`() {
        val stale = MarketObservation(
            InstrumentId("IRO1TEST0001"),
            "last_price",
            BigDecimal("1250"),
            "IRR",
            now.minusSeconds(600),
            now,
            "fixture",
            DataQuality.VALID
        )
        assertFalse(stale.usableAt(now, 60))
    }

    @Test
    fun `stale observation preserves its value but remains unusable`() {
        val stale = MarketObservation(
            InstrumentId("IRO1TEST0001"),
            "last_price",
            BigDecimal("1250"),
            "IRR",
            now.minusSeconds(600),
            now,
            "fixture",
            DataQuality.STALE,
            "Older than the allowed freshness window"
        )
        assertEquals(BigDecimal("1250"), stale.value)
        assertFalse(stale.usableAt(now, 60))
    }

    @Test
    fun `future event timestamp is rejected for use`() {
        val future = MarketObservation(
            InstrumentId("IRO1TEST0001"),
            "last_price",
            BigDecimal("1250"),
            "IRR",
            now.plusSeconds(5),
            now,
            "fixture",
            DataQuality.VALID
        )
        assertFalse(future.usableAt(now, 60))
    }
}
