package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcInstrumentInfoParserTest {
    private val code = TsetmcInsCode("46348559193224090")
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcInstrumentInfoParser()

    @Test
    fun `parses nested instrument info with EPS sector and thresholds`() {
        val payload = """
            {"instrumentInfo":{
              "insCode":"46348559193224090",
              "lVal18AFC":"فولاد",
              "lVal30":"فولاد مباركه اصفهان",
              "cIsin":"IRO1FOLD0009",
              "flowTitle":"بازار بورس",
              "flow":1,
              "zTitad":650000000000,
              "baseVol":123456789,
              "dEven":20261221,
              "eps":{"epsValue":2450.5,"sectorPE":7.2,"psr":1.1},
              "sector":{"lSecVal":"فلزات اساسي"},
              "staticThreshold":{"psGelStaMin":3000,"psGelStaMax":3300}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcInstrumentInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals("فولاد", result.value.symbol)
        assertEquals("IRO1FOLD0009", result.value.isin)
        assertEquals(BigDecimal("2450.5"), result.value.eps)
        assertEquals(BigDecimal("7.2"), result.value.sectorPe)
        assertEquals("فلزات اساسي", result.value.sectorName)
        assertEquals(BigDecimal("3000"), result.value.minimumPriceLimit)
        assertEquals(BigDecimal("3300"), result.value.maximumPriceLimit)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `keeps absent optional fields null`() {
        val payload = """
            {"instrumentInfo":{
              "insCode":"46348559193224090",
              "lVal18AFC":"فولاد",
              "lVal30":"فولاد مباركه اصفهان",
              "eps":{"epsValue":null},
              "sector":null,
              "staticThreshold":null
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcInstrumentInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(null, result.value.eps)
        assertEquals(null, result.value.sectorName)
        assertEquals(null, result.value.minimumPriceLimit)
        assertEquals(null, result.value.totalShares)
    }

    @Test
    fun `rejects another instrument code`() {
        val payload = """
            {"instrumentInfo":{
              "insCode":"12345678901234567",
              "lVal18AFC":"نماد",
              "lVal30":"شرکت"
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing symbol and malformed optional decimal`() {
        val missingSymbol = parser.parse(
            """{"instrumentInfo":{"insCode":"46348559193224090","lVal30":"شرکت"}}""",
            code, receivedAt
        )
        val malformedDecimal = parser.parse(
            """{"instrumentInfo":{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"شرکت","zTitad":"many"}}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(missingSymbol).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformedDecimal).error.kind)
    }

    @Test
    fun `rejects quoted numeric metadata and numeric text fields`() {
        val quotedNumber = """{"instrumentInfo":{"insCode":"46348559193224090","lVal18AFC":"فولاد","lVal30":"شرکت","zTitad":"650000"}}"""
        val numericSymbol = """{"instrumentInfo":{"insCode":"46348559193224090","lVal18AFC":123,"lVal30":"شرکت"}}"""
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(quotedNumber, code, receivedAt)).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(numericSymbol, code, receivedAt)).error.kind)
    }

    @Test
    fun `rejects impossible instrument metadata date`() {
        val invalidDate = """
            {"instrumentInfo":{
              "insCode":"46348559193224090",
              "lVal18AFC":"فولاد",
              "lVal30":"فولاد مباركه اصفهان",
              "dEven":20261340
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(invalidDate, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects instrument metadata date after receipt date in Tehran`() {
        val futureDate = """
            {"instrumentInfo":{
              "insCode":"46348559193224090",
              "lVal18AFC":"فولاد",
              "lVal30":"فولاد مباركه اصفهان",
              "dEven":20261223
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(futureDate, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing envelope`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"data":{}}""", code, receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
