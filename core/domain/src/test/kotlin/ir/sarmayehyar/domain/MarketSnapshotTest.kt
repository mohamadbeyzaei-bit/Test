package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class MarketSnapshotTest {
    private val instrumentId = InstrumentId("IRO1TEST0001")
    private val received = Instant.parse("2026-12-22T10:00:00Z")
    private val event = received.minusSeconds(30)

    private fun observation(
        metric: String = "last_price",
        id: InstrumentId = instrumentId,
        receivedAt: Instant = received.minusSeconds(1)
    ) = MarketObservation(
        instrumentId = id,
        metric = metric,
        value = BigDecimal.ZERO,
        unit = "IRR",
        eventTime = event,
        receivedTime = receivedAt,
        source = "fixture",
        quality = DataQuality.VALID
    )

    private fun snapshot(observations: List<MarketObservation> = listOf(observation())) =
        MarketSnapshot(
            instrumentId = instrumentId,
            snapshotTime = event,
            receivedTime = received,
            source = "fixture",
            observations = observations
        )

    @Test
    fun `accepts valid instrument and positive tick size`() {
        val instrument = MarketInstrument(
            id = instrumentId,
            symbol = "TEST",
            name = "Test Company",
            market = "TSE",
            tickSize = BigDecimal("1")
        )
        assertEquals("TEST", instrument.symbol)
    }

    @Test
    fun `rejects non-positive tick size and lot size`() {
        assertFailsWith<IllegalArgumentException> {
            MarketInstrument(instrumentId, "TEST", "Test", "TSE", tickSize = BigDecimal.ZERO)
        }
        assertFailsWith<IllegalArgumentException> {
            MarketInstrument(instrumentId, "TEST", "Test", "TSE", tickSize = BigDecimal.ONE, lotSize = 0)
        }
    }

    @Test
    fun `allows a real zero observation and retrieves it by metric`() {
        val result = snapshot()
        assertEquals(BigDecimal.ZERO, result.observation("last_price")?.value)
    }

    @Test
    fun `rejects observations for another instrument`() {
        assertFailsWith<IllegalArgumentException> {
            snapshot(listOf(observation(id = InstrumentId("OTHER"))))
        }
    }

    @Test
    fun `rejects duplicate metrics`() {
        assertFailsWith<IllegalArgumentException> {
            snapshot(listOf(observation(), observation()))
        }
    }

    @Test
    fun `rejects observation received after snapshot`() {
        assertFailsWith<IllegalArgumentException> {
            snapshot(listOf(observation(receivedAt = received.plusSeconds(1))))
        }
    }

    @Test
    fun `checks snapshot freshness without treating missing metrics as zero`() {
        val result = snapshot(listOf(
            MarketObservation(
                instrumentId = instrumentId,
                metric = "volume",
                value = null,
                unit = "shares",
                eventTime = null,
                receivedTime = received.minusSeconds(1),
                source = "fixture",
                quality = DataQuality.MISSING,
                qualityReason = "Provider did not publish volume"
            )
        ))
        assertTrue(result.isFreshAt(received, 60))
        assertFalse(result.isFreshAt(received.plusSeconds(61), 60))
        assertNull(result.observation("volume")?.value)
    }
}
