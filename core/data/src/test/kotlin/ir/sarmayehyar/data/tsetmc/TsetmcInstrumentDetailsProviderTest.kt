package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcInstrumentDetailsProviderTest {
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val id = InstrumentId("46348559193224090")
    private val payload = """{"instrumentInfo":{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"فولاد مباركه اصفهان","cIsin":"IRO1FOLD0009","flowTitle":"بازار بورس","flow":1,"zTitad":650000000000,"baseVol":123456789,"dEven":20261221,"eps":{"epsValue":2450.5,"sectorPE":7.2,"psr":1.1},"sector":{"lSecVal":"فلزات اساسي"},"staticThreshold":{"psGelStaMin":3000,"psGelStaMax":3300}}}"""

    private fun provider(
        body: String = payload,
        status: Int = 200,
        onRequest: (String) -> Unit = {}
    ): TsetmcInstrumentDetailsProvider {
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            onRequest(url)
            TsetmcHttpResponse(status, body, receivedAt, "application/json")
        })
        return TsetmcInstrumentDetailsProvider(client)
    }

    @Test
    fun `maps instrument metadata into neutral contract`() {
        val result = assertIs<ProviderResult.Success<InstrumentDetails>>(provider().fetchDetails(id))
        val value = result.value
        assertEquals(id, value.instrumentId)
        assertEquals("فولاد", value.symbol)
        assertEquals("IRO1FOLD0009", value.isin)
        assertEquals(1, value.marketFlow)
        assertEquals("فلزات اساسي", value.sectorName)
        assertEquals("2450.5".toBigDecimal(), value.eps)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `preserves absent optional metadata as null`() {
        val minimal = """{"instrumentInfo":{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"شرکت"}}"""
        val result = assertIs<ProviderResult.Success<InstrumentDetails>>(provider(minimal).fetchDetails(id))
        assertEquals(null, result.value.eps)
        assertEquals(null, result.value.totalShares)
        assertEquals(null, result.value.minimumPriceLimit)
    }

    @Test
    fun `rejects invalid instrument id without transport`() {
        var called = false
        val result = provider(onRequest = { called = true }).fetchDetails(InstrumentId("bad"))
        assertEquals(false, called)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }

    @Test
    fun `propagates parser failure`() {
        val result = provider("{}").fetchDetails(id)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }

    @Test
    fun `propagates transport failure`() {
        val result = provider(status = 503).fetchDetails(id)
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, assertIs<ProviderResult.Failure>(result).error.kind)
    }
}
