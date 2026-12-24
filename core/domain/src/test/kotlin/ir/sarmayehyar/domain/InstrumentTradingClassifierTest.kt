package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class InstrumentTradingClassifierTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val classifier = InstrumentTradingClassifier()
    private val id = InstrumentId("46348559193224090")

    private fun evidence(
        status: ProviderInstrumentStatus = ProviderInstrumentStatus.UNKNOWN,
        count: String? = null,
        volume: String? = null,
        time: Instant? = now,
        activityTime: Instant? = null,
        statusTime: Instant? = if (status == ProviderInstrumentStatus.HALTED) now else null
    ) = InstrumentActivityEvidence(
        instrumentId = id,
        providerStatus = status,
        tradeCount = count?.let(::BigDecimal),
        tradedVolume = volume?.let(::BigDecimal),
        eventTime = time,
        source = "fixture",
        activityObservedAt = activityTime,
        statusObservedAt = statusTime
    )

    private fun assess(value: InstrumentActivityEvidence, age: Long = 60) =
        classifier.assess(value, now, age).condition

    @Test
    fun `fresh explicit halt does not require a recent trade event`() {
        assertEquals(InstrumentTradingCondition.HALTED, assess(evidence(status = ProviderInstrumentStatus.HALTED, time = null)))
    }

    @Test
    fun `stale halt status cannot override fresh zero activity`() {
        assertEquals(
            InstrumentTradingCondition.NO_TRADES,
            assess(evidence(status = ProviderInstrumentStatus.HALTED, count = "0", volume = "0",
                activityTime = now, statusTime = now.minusSeconds(61)))
        )
    }

    @Test
    fun `halt status without observation time is not trusted`() {
        assertEquals(InstrumentTradingCondition.INSUFFICIENT_DATA,
            assess(evidence(status = ProviderInstrumentStatus.HALTED, time = now, statusTime = null)))
    }

    @Test
    fun `future status observation is inconsistent`() {
        assertEquals(InstrumentTradingCondition.INCONSISTENT,
            assess(evidence(status = ProviderInstrumentStatus.HALTED, statusTime = now.plusSeconds(1))))
    }

    @Test
    fun `explicit verified provider halt is distinct from no trades`() {
        assertEquals(InstrumentTradingCondition.HALTED, assess(evidence(status = ProviderInstrumentStatus.HALTED)))
    }

    @Test
    fun `zero trade count means no trades not halted`() {
        assertEquals(InstrumentTradingCondition.NO_TRADES,
            assess(evidence(status = ProviderInstrumentStatus.ACTIVE, count = "0", volume = "0")))
    }

    @Test
    fun `zero volume alone is not classified as official halt`() {
        assertEquals(InstrumentTradingCondition.NO_TRADES, assess(evidence(volume = "0")))
    }

    @Test
    fun `positive activity is trading`() {
        assertEquals(InstrumentTradingCondition.TRADING, assess(evidence(count = "2", volume = "1500")))
    }

    @Test
    fun `missing activity and unknown status remain unknown`() {
        assertEquals(InstrumentTradingCondition.INACTIVE_OR_UNKNOWN, assess(evidence()))
    }

    @Test
    fun `active status without activity metrics is insufficient not zero`() {
        assertEquals(InstrumentTradingCondition.INSUFFICIENT_DATA, assess(evidence(status = ProviderInstrumentStatus.ACTIVE)))
    }

    @Test
    fun `old activity evidence is stale`() {
        assertEquals(InstrumentTradingCondition.STALE, assess(evidence(count = "0", time = now.minusSeconds(61))))
    }

    @Test
    fun `freshly observed zero count needs no fabricated exchange event time`() {
        assertEquals(InstrumentTradingCondition.NO_TRADES,
            assess(evidence(count = "0", time = null, activityTime = now)))
    }

    @Test
    fun `future activity observation is inconsistent`() {
        assertEquals(InstrumentTradingCondition.INCONSISTENT,
            assess(evidence(count = "1", time = null, activityTime = now.plusSeconds(1))))
    }

    @Test
    fun `future activity event time is inconsistent`() {
        assertEquals(InstrumentTradingCondition.INCONSISTENT,
            assess(evidence(count = "1", time = now.plusSeconds(1))))
    }

    @Test
    fun `contradictory activity metrics are inconsistent`() {
        assertEquals(InstrumentTradingCondition.INCONSISTENT, assess(evidence(count = "3", volume = "0")))
    }

    @Test
    fun `negative activity evidence is rejected at construction`() {
        assertFailsWith<IllegalArgumentException> { evidence(count = "-1") }
    }

    @Test
    fun `negative freshness window is rejected`() {
        assertFailsWith<IllegalArgumentException> { classifier.assess(evidence(), now, -1) }
    }
}
