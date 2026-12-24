package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcCurrentClientTypeProviderTest {
    private val code = "46348559193224090"
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val payload = """
        {"clientType":{
          "buy_I_Volume":1200,"buy_N_Volume":800,
          "sell_I_Volume":900,"sell_N_Volume":1100,
          "buy_CountI":24,"buy_CountN":5,
          "sell_CountI":18,"sell_CountN":7
        }}
    """.trimIndent()

    private fun provider(body: String = payload): TsetmcCurrentClientTypeProvider {
        val transport = TsetmcHttpTransport { url ->
            assertEquals(TsetmcEndpoints.clientType(TsetmcInsCode(code)), url)
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        }
        return TsetmcCurrentClientTypeProvider(TsetmcRawClient(transport))
    }

    @Test
    fun `fetches and parses current client-type counters`() {
        val result = assertIs<ProviderResult.Success<TsetmcClientTypeSnapshot>>(
            provider().fetchCurrentClientType(InstrumentId(code))
        )
        assertEquals(BigDecimal("1200"), result.value.naturalBuyVolume)
        assertEquals(BigDecimal("1100"), result.value.legalSellVolume)
        assertEquals(24L, result.value.naturalBuyCount)
        assertEquals(7L, result.value.legalSellCount)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `does not invent exchange event time from receipt time`() {
        val result = assertIs<ProviderResult.Success<TsetmcClientTypeSnapshot>>(
            provider().fetchCurrentClientType(InstrumentId(code))
        )
        // The value has no event-time field; receipt time is only transport metadata.
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `rejects invalid instrument before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcCurrentClientTypeProvider(client, clock = { receivedAt })
                .fetchCurrentClientType(InstrumentId("instrument-1"))
        )
        assertEquals(false, called)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `propagates malformed payload failure`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("{}").fetchCurrentClientType(InstrumentId(code))
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `propagates upstream transport failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport {
            TsetmcHttpResponse(503, "unavailable", receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcCurrentClientTypeProvider(client)
                .fetchCurrentClientType(InstrumentId(code))
        )
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
}
