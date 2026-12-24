package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcInstrumentSearchParserTest {
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcInstrumentSearchParser()

    @Test
    fun `parses Persian symbol search result and keeps optional null fields`() {
        val payload = """
            {
              "instrumentSearch": [{
                "insCode": "46348559193224090",
                "lVal18AFC": "فولاد",
                "lVal30": "فولاد مباركه اصفهان",
                "cIsin": null,
                "flowTitle": "بازار بورس",
                "unknownFutureField": 123
              }]
            }
        """.trimIndent()

        val result = assertIs<ProviderResult.Success<List<TsetmcInstrumentSearchResult>>>(
            parser.parse(payload, receivedAt)
        )
        assertEquals(1, result.value.size)
        assertEquals("46348559193224090", result.value.single().insCode.value)
        assertEquals("فولاد", result.value.single().symbol)
        assertEquals("فولاد مباركه اصفهان", result.value.single().fullName)
        assertEquals(null, result.value.single().isin)
        assertEquals("بازار بورس", result.value.single().marketTitle)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `accepts numeric InsCode without floating point rounding`() {
        val payload = """{"instrumentSearch":[{"insCode":4.634855919322409E16,"lVal18AFC":"فولاد","lVal30":"فولاد مباركه اصفهان"}]}"""
        val result = assertIs<ProviderResult.Success<List<TsetmcInstrumentSearchResult>>>(
            parser.parse(payload, receivedAt)
        )
        assertEquals("46348559193224090", result.value.single().insCode.value)
    }

    @Test
    fun `accepts valid empty search result`() {
        val result = assertIs<ProviderResult.Success<List<TsetmcInstrumentSearchResult>>>(
            parser.parse("""{"instrumentSearch":[]}""", receivedAt)
        )
        assertEquals(emptyList(), result.value)
    }

    @Test
    fun `rejects malformed JSON`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"instrumentSearch":[ """, receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing envelope key`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"items":[]}""", receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects non object search row`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"instrumentSearch":["bad"]}""", receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects malformed instrument code`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse(
                """{"instrumentSearch":[{"insCode":"bad","lVal18AFC":"فولاد","lVal30":"شرکت"}]}""",
                receivedAt
            )
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects numeric primitives in textual search fields`() {
        val numericSymbol = """{"instrumentSearch":[{"insCode":"46348559193224090","lVal18AFC":123,"lVal30":"شرکت"}]}"""
        val numericIsin = """{"instrumentSearch":[{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"شرکت","cIsin":123}]}"""
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(numericSymbol, receivedAt)).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(numericIsin, receivedAt)).error.kind)
    }

    @Test
    fun `rejects rows without symbol or full name`() {
        val missingSymbol = parser.parse(
            """{"instrumentSearch":[{"insCode":"46348559193224090","lVal30":"شرکت"}]}""",
            receivedAt
        )
        val missingName = parser.parse(
            """{"instrumentSearch":[{"insCode":"46348559193224090","lVal18AFC":"فولاد"}]}""",
            receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(missingSymbol).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(missingName).error.kind)
    }
}
