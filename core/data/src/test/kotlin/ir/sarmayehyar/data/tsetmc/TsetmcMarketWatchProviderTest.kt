package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class TsetmcMarketWatchProviderTest {
    private val receivedAt = Instant.parse("2026-12-23T10:00:00Z")
    private val row = """{
        "insCode":"46348559193224090",
        "lva":"فولاد",
        "lvc":"فولاد مباركه اصفهان",
        "flow":1,
        "pdv":3210,
        "pcl":3200,
        "py":3150,
        "pf":3160,
        "pmn":3100,
        "pmx":3250,
        "qtj":1250000,
        "qtc":4000000000,
        "ztt":850,
        "bv":5000000,
        "hEven":123045
    }"""

    private fun provider(body: String = """{"marketwatch":[$row]}"""): TsetmcMarketWatchProvider {
        val expectedUrl = TsetmcEndpoints.marketWatch()
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            assertEquals(expectedUrl, url)
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        })
        return TsetmcMarketWatchProvider(client)
    }

    @Test
    fun `maps full market quote and keeps traded value separate from volume`() {
        val result = assertIs<ProviderResult.Success<*>>(
            provider().fetchMarketWatch(MarketWatchQuery())
        )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("فولاد", quote.symbol)
        assertEquals("46348559193224090", quote.instrumentId.value)
        assertEquals(BigDecimal("4000000000"), quote.tradedValueRial)
        assertEquals(BigDecimal("1250000"), quote.tradedVolume)
        assertEquals(850L, quote.tradeCount)
        assertEquals(123045, quote.eventTime)
        assertNull(quote.eventDate)
        assertEquals(receivedAt, quote.receivedAt)
    }

    @Test
    fun `preserves precision when InsCode is returned as a JSON number`() {
        val numericInsCode = row.replace(
            "\"insCode\":\"46348559193224090\"",
            "\"insCode\":46348559193224090"
        )
        val result = assertIs<ProviderResult.Success<*>>(
            provider("""{"marketwatch":[$numericInsCode]}""").fetchMarketWatch(MarketWatchQuery())
        )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote
        assertEquals("46348559193224090", quote.instrumentId.value)
    }

    @Test
    fun `rejects fractional numeric InsCode instead of rounding it`() {
        val fractionalInsCode = row.replace(
            "\"insCode\":\"46348559193224090\"",
            "\"insCode\":46348559193224090.5"
        )
        val result = provider("""{"marketwatch":[$fractionalInsCode]}""")
            .fetchMarketWatch(MarketWatchQuery())
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(result).error.kind
        )
    }

    @Test
    fun `accepts an empty market watch result`() {
        val result = assertIs<ProviderResult.Success<*>>(
            provider("""{"marketwatch":[]}""").fetchMarketWatch(MarketWatchQuery())
        )
        assertEquals(0, (result.value as List<*>).size)
    }

    @Test
    fun `rejects missing marketwatch envelope`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("{}").fetchMarketWatch(MarketWatchQuery())
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects duplicate instrument identifiers`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("""{"marketwatch":[$row,$row]}""").fetchMarketWatch(MarketWatchQuery())
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects negative trading values and inverted daily price limits`() {
        val negativeValue = provider("""{"marketwatch":[${row.replace("\"qtc\":4000000000", "\"qtc\":-1")}]}""")
            .fetchMarketWatch(MarketWatchQuery())
        val invertedLimits = provider("""{"marketwatch":[${row.replace("\"pmn\":3100", "\"pmn\":3300")}]}""")
            .fetchMarketWatch(MarketWatchQuery())
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negativeValue).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(invertedLimits).error.kind)
    }

    @Test
    fun `rejects impossible market watch event dates from the raw TSETMC payload`() {
        val invalidDate = row.replace("\"hEven\":123045", "\"dEven\":20260230, \"hEven\":123045")
        val result = provider("""{"marketwatch":[$invalidDate]}""")
            .fetchMarketWatch(MarketWatchQuery())

        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }

    @Test
    fun `rejects impossible market watch event times from the raw TSETMC payload`() {
        val invalidTime = row.replace("\"hEven\":123045", "\"hEven\":126060")
        val result = provider("""{"marketwatch":[$invalidTime]}""")
            .fetchMarketWatch(MarketWatchQuery())

        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }

    @Test
    fun `maps valid event date and compact time from TSETMC payload`() {
        val validEvent = row.replace("\"hEven\":123045", "\"dEven\":20261224, \"hEven\":93000")
        val result = assertIs<ProviderResult.Success<*>>(
            provider("""{"marketwatch":[$validEvent]}""").fetchMarketWatch(MarketWatchQuery())
        )
        val quote = (result.value as List<*>).single() as ir.sarmayehyar.data.provider.MarketWatchQuote

        assertEquals(20261224, quote.eventDate)
        assertEquals(93000, quote.eventTime)
    }

    @Test
    fun `endpoint query is fixed and URL validation rejects arbitrary query strings`() {
        val allowed = TsetmcEndpoints.marketWatch()
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            assertEquals(allowed, url)
            TsetmcHttpResponse(200, """{"marketwatch":[]}""", receivedAt, "application/json")
        })
        assertIs<ProviderResult.Success<*>>(client.get(allowed))
        assertIs<ProviderResult.Failure>(client.get(allowed + "&unexpected=true"))
    }
}
