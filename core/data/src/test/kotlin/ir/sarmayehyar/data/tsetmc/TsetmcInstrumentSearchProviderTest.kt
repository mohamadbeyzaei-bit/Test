package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.InstrumentSearchQuery
import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith

class TsetmcInstrumentSearchProviderTest {
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val payload = """{"instrumentSearch":[{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"فولاد مباركه اصفهان","cIsin":"IRO1FOLD0009","flowTitle":"بازار بورس"}]}"""

    private fun provider(body: String = payload): TsetmcInstrumentSearchProvider {
        val transport = TsetmcHttpTransport { url ->
            assertEquals(TsetmcEndpoints.instrumentSearch("فولاد"), url)
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        }
        return TsetmcInstrumentSearchProvider(TsetmcRawClient(transport))
    }

    @Test fun `maps search results into neutral contract`() {
        val result = assertIs<ProviderResult.Success<List<InstrumentSearchResult>>>(
            provider().search(InstrumentSearchQuery(" فولاد ")))
        assertEquals(1, result.value.size)
        assertEquals("46348559193224090", result.value.single().instrumentId.value)
        assertEquals("فولاد", result.value.single().symbol)
        assertEquals("IRO1FOLD0009", result.value.single().isin)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test fun `accepts an empty search result`() {
        val result = assertIs<ProviderResult.Success<List<InstrumentSearchResult>>>(
            provider("""{"instrumentSearch":[]}""").search(InstrumentSearchQuery("فولاد")))
        assertEquals(emptyList(), result.value)
    }

    @Test fun `query contract rejects blank text before provider invocation`() {
        assertFailsWith<IllegalArgumentException> {
            InstrumentSearchQuery("  ")
        }
    }

    @Test fun `propagates parser failure`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("{}").search(InstrumentSearchQuery("فولاد")))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test fun `propagates transport failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { TsetmcHttpResponse(503, "unavailable", receivedAt) })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcInstrumentSearchProvider(client).search(InstrumentSearchQuery("فولاد")))
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
}
