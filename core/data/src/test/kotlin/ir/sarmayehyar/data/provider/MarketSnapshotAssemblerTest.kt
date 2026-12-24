package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.DataQuality
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketObservation
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketSnapshotAssemblerTest {
    private val id = InstrumentId("instrument-1")
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val received = now
    private val assembler = MarketSnapshotAssembler()

    private fun observation(
        metric: String = "last_price",
        value: BigDecimal? = BigDecimal("125"),
        eventTime: Instant? = now.minusSeconds(10),
        quality: DataQuality = DataQuality.VALID,
        reason: String? = null,
        instrumentId: InstrumentId = id,
        receivedTime: Instant = received
    ) = MarketObservation(
        instrumentId = instrumentId,
        metric = metric,
        value = value,
        unit = "IRR",
        eventTime = eventTime,
        receivedTime = receivedTime,
        source = "TSETMC",
        quality = quality,
        qualityReason = reason
    )

    private fun assemble(vararg observations: MarketObservation) =
        assembler.assemble(
            instrumentId = id,
            snapshotTime = now,
            receivedAt = received,
            source = "market-aggregate",
            observations = observations.toList(),
            now = now,
            maxAgeSeconds = 60
        )

    @Test
    fun `assembles normalized observations without changing valid values`() {
        val result = assertIs<ProviderResult.Success<*>>(assemble(observation()))
        val snapshot = result.value as ir.sarmayehyar.domain.MarketSnapshot
        assertEquals(id, snapshot.instrumentId)
        assertEquals(BigDecimal("125"), snapshot.observation("last_price")?.value)
        assertEquals(DataQuality.VALID, snapshot.observation("last_price")?.quality)
    }

    @Test
    fun `marks old valid observations stale without dropping their value`() {
        val old = observation(eventTime = now.minusSeconds(61))
        val result = assertIs<ProviderResult.Success<*>>(
            assembler.assemble(id, now, received, "aggregate", listOf(old), now, 60)
        )
        val snapshot = result.value as ir.sarmayehyar.domain.MarketSnapshot
        val metric = snapshot.observation("last_price")!!
        assertEquals(DataQuality.STALE, metric.quality)
        assertEquals(BigDecimal("125"), metric.value)
        assertEquals("Observation exceeded the configured freshness window", metric.qualityReason)
    }

    @Test
    fun `preserves missing invalid and already stale qualities`() {
        val missing = observation("missing", null, null, DataQuality.MISSING, "not supplied")
        val invalid = observation("invalid", null, null, DataQuality.INVALID, "bad payload")
        val stale = observation("stale", BigDecimal("7"), now.minusSeconds(5), DataQuality.STALE, "provider stale")
        val result = assertIs<ProviderResult.Success<*>>(
            assembler.assemble(id, now, received, "aggregate", listOf(missing, invalid, stale), now, 60)
        )
        val snapshot = result.value as ir.sarmayehyar.domain.MarketSnapshot
        assertEquals(DataQuality.MISSING, snapshot.observation("missing")?.quality)
        assertEquals(DataQuality.INVALID, snapshot.observation("invalid")?.quality)
        assertEquals("provider stale", snapshot.observation("stale")?.qualityReason)
    }

    @Test
    fun `rejects duplicate metrics and mixed instruments`() {
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(assemble(observation(), observation())).error.kind
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(
                assemble(observation(instrumentId = InstrumentId("other")))
            ).error.kind
        )
    }

    @Test
    fun `rejects empty snapshots future event times and observations received later`() {
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(
                assembler.assemble(id, now, received, "aggregate", emptyList(), now, 60)
            ).error.kind
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(
                assemble(observation(eventTime = now.plusSeconds(1)))
            ).error.kind
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(
                assemble(observation(receivedTime = now.plusSeconds(1)))
            ).error.kind
        )
    }
}
