package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcBestLimitsProviderTest {
    private val code = "46348559193224090"
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val payload = """
        {"bestLimits":[{
          "number":1,"zOrdMeDem":12,"zOrdMeOf":8,
          "pMeDem":3150,"pMeOf":3160,"qTitMeDem":250000,"qTitMeOf":180000
        }]}
    """.trimIndent()

    private fun provider(body: String = payload): TsetmcBestLimitsProvider {
        val transport = TsetmcHttpTransport { url ->
            assertEquals(TsetmcEndpoints.bestLimits(TsetmcInsCode(code)), url)
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        }
        return TsetmcBestLimitsProvider(TsetmcRawClient(transport))
    }

    @Test
    fun `fetches validated raw updates and retains requested instrument identity`() {
        val result = assertIs<ProviderResult.Success<TsetmcBestLimitsFeed>>(
            provider().fetchBestLimits(InstrumentId(code))
        )
        assertEquals(InstrumentId(code), result.value.instrumentId)
        assertEquals(1, result.value.updates.size)
        assertEquals(3150.toBigDecimal(), result.value.updates.single().buyPrice)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `preserves valid empty feed`() {
        val result = assertIs<ProviderResult.Success<TsetmcBestLimitsFeed>>(
            provider("""{"bestLimits":[]}""").fetchBestLimits(InstrumentId(code))
        )
        assertEquals(emptyList(), result.value.updates)
    }

    @Test
    fun `rejects invalid instrument before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcBestLimitsProvider(client, clock = { receivedAt })
                .fetchBestLimits(InstrumentId("instrument-1"))
        )
        assertEquals(false, called)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `propagates malformed feed failure`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("{}").fetchBestLimits(InstrumentId(code))
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `propagates transport failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport {
            TsetmcHttpResponse(503, "unavailable", receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcBestLimitsProvider(client).fetchBestLimits(InstrumentId(code))
        )
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
}
